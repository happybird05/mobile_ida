package com.mobileasm.ui

import android.app.Application
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.mobileasm.decomp.ArityResolver
import com.mobileasm.decomp.Decompiler
import com.mobileasm.decomp.FunctionDecoder
import com.mobileasm.disasm.Arch
import com.mobileasm.disasm.Demangler
import com.mobileasm.disasm.Disassembler
import com.mobileasm.disasm.Instruction
import com.mobileasm.disasm.Syntax
import com.mobileasm.disasm.archFor
import com.mobileasm.elf.CodeRegion
import com.mobileasm.elf.ElfConst
import com.mobileasm.elf.ElfFile
import com.mobileasm.elf.ElfParser
import com.mobileasm.elf.ElfSection
import com.mobileasm.elf.ElfSymbol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

enum class Tab(val label: String) {
    Info("Info"),
    Sections("Sections"),
    Symbols("Symbols"),
    Disasm("Disasm"),
    Decompile("Decompile"),
}

data class DecompState(
    val title: String = "",
    val address: Long = 0,
    val code: String? = null,
    val warnings: List<String> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
)

data class DisasmState(
    val region: CodeRegion? = null,
    /** Bumped every time a new region is shown, so the list can reset its scroll position. */
    val generation: Int = 0,
    val instructions: List<Instruction> = emptyList(),
    val consumed: Long = 0,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    /** True when [MAX_INSTRUCTIONS] was reached before the region ended. */
    val truncated: Boolean = false,
    val error: String? = null,
)

data class UiState(
    val loading: Boolean = false,
    /** Fatal load error, shown on the empty screen. */
    val error: String? = null,
    /** One-shot message for a snackbar. */
    val message: String? = null,
    val elf: ElfFile? = null,
    val tab: Tab = Tab.Info,
    val arch: Arch? = null,
    val syntax: Syntax = Syntax.DEFAULT,
    val disasm: DisasmState = DisasmState(),
    val decomp: DecompState = DecompState(),
)

private const val CHUNK_SIZE = 1_500
private const val MAX_INSTRUCTIONS = 100_000
private const val MAX_FILE_SIZE = 96 * 1024 * 1024

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var disasmJob: Job? = null
    private var decompJob: Job? = null

    /** Caches callee argument counts for the currently opened file. */
    private var arityResolver: ArityResolver? = null

    // ---- file loading ----------------------------------------------------

    fun openFile(uri: Uri) {
        disasmJob?.cancel()
        decompJob?.cancel()
        arityResolver = null
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { loadElf(uri) } }
            result
                .onSuccess { elf ->
                    _state.update {
                        UiState(elf = elf, arch = elf.archFor(elf.entryAddress), syntax = it.syntax)
                    }
                }
                .onFailure { e ->
                    val text = describe(e)
                    _state.update { it.copy(loading = false, error = text, message = text) }
                }
        }
    }

    private fun loadElf(uri: Uri): ElfFile {
        val resolver = getApplication<Application>().contentResolver
        val (name, size) = queryNameAndSize(resolver, uri)
        if (size > MAX_FILE_SIZE) throw IOException("File too large (limit ${MAX_FILE_SIZE / 1024 / 1024} MB)")
        val bytes = resolver.openInputStream(uri)?.use { readAll(it, size) }
            ?: throw IOException("Cannot open file")
        return ElfParser.parse(name ?: uri.lastPathSegment ?: "file", bytes)
    }

    private fun queryNameAndSize(resolver: ContentResolver, uri: Uri): Pair<String?, Long> {
        var name: String? = null
        var size = -1L
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) {
                        val n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val s = c.getColumnIndex(OpenableColumns.SIZE)
                        if (n >= 0 && !c.isNull(n)) name = c.getString(n)
                        if (s >= 0 && !c.isNull(s)) size = c.getLong(s)
                    }
                }
        } catch (_: Exception) {
            // Not every provider supports the query; fall back to defaults.
        }
        return name to size
    }

    private fun readAll(input: InputStream, expectedSize: Long): ByteArray {
        if (expectedSize in 1..MAX_FILE_SIZE.toLong()) {
            // Size is known: read straight into an exactly-sized array (no 2x peak memory).
            val out = ByteArray(expectedSize.toInt())
            var off = 0
            while (off < out.size) {
                val n = input.read(out, off, out.size - off)
                if (n < 0) break
                off += n
            }
            return if (off == out.size) out else out.copyOf(off)
        }
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > MAX_FILE_SIZE) throw IOException("File too large (limit ${MAX_FILE_SIZE / 1024 / 1024} MB)")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun describe(e: Throwable): String = when (e) {
        is OutOfMemoryError -> "Out of memory while reading the file"
        else -> e.message ?: e.javaClass.simpleName
    }

    // ---- navigation ------------------------------------------------------

    fun selectTab(tab: Tab) = _state.update { it.copy(tab = tab) }

    fun consumeMessage() = _state.update { it.copy(message = null) }

    private fun postMessage(text: String) = _state.update { it.copy(message = text) }

    // ---- disassembly entry points ---------------------------------------

    fun disassembleSection(section: ElfSection) {
        val elf = _state.value.elf ?: return
        val region = elf.regionForSection(section)
        if (region == null) {
            postMessage("Section ${section.name} has no file data")
            return
        }
        showRegion(region)
    }

    fun disassembleSymbol(symbol: ElfSymbol) {
        val elf = _state.value.elf ?: return
        val region = elf.regionForSymbol(symbol)
        if (region == null) {
            postMessage("${symbol.name} has no code bytes in this file")
            return
        }
        // On ARM, function symbols encode the instruction set in bit 0.
        val override = if (elf.header.machine == ElfConst.EM_ARM && symbol.isFunction) {
            if (symbol.value and 1L != 0L) Arch.THUMB else Arch.ARM
        } else {
            null
        }
        showRegion(region, override)
    }

    fun disassembleEntry() {
        val elf = _state.value.elf ?: return
        val region = elf.regionForAddress(elf.entryAddress, "entry point")
        if (region == null) {
            postMessage("Entry point 0x%x is not backed by file data".format(elf.header.entry))
            return
        }
        showRegion(region, if (elf.header.machine == ElfConst.EM_ARM) elf.armArchAtEntry() else null)
    }

    private fun ElfFile.armArchAtEntry(): Arch =
        if (header.entry and 1L != 0L) Arch.THUMB else (archFor(entryAddress) ?: Arch.ARM)

    /** Go to a symbol name or a hexadecimal address. */
    fun goTo(query: String) {
        val elf = _state.value.elf ?: return
        val q = query.trim()
        if (q.isEmpty()) return

        elf.findSymbol(q)?.let { disassembleSymbol(it); return }

        val hex = q.removePrefix("0x").removePrefix("0X")
        val address = try {
            java.lang.Long.parseUnsignedLong(hex, 16)
        } catch (_: NumberFormatException) {
            postMessage("'$q' is neither a symbol nor a hex address")
            return
        }
        val clean = if (elf.header.machine == ElfConst.EM_ARM) address and 1L.inv() else address
        val region = elf.regionForAddress(clean, "0x%x".format(clean))
        if (region == null) {
            postMessage("0x%x is not backed by file data".format(address))
            return
        }
        val override = if (elf.header.machine == ElfConst.EM_ARM && address and 1L != 0L) Arch.THUMB else null
        showRegion(region, override)
    }

    private fun showRegion(region: CodeRegion, archOverride: Arch? = null) {
        val s = _state.value
        val elf = s.elf ?: return
        val arch = archOverride ?: elf.archFor(region.vaddr) ?: s.arch
        _state.update { it.copy(tab = Tab.Disasm) }
        startDisassembly(region, arch)
    }

    fun setArch(arch: Arch) {
        val region = _state.value.disasm.region
        _state.update { it.copy(arch = arch) }
        if (region != null) startDisassembly(region, arch)
    }

    fun setSyntax(syntax: Syntax) {
        val s = _state.value
        _state.update { it.copy(syntax = syntax) }
        val region = s.disasm.region
        if (region != null && s.arch != null) startDisassembly(region, s.arch)
    }

    // ---- decompilation ---------------------------------------------------

    fun decompileSymbol(symbol: ElfSymbol) {
        val elf = _state.value.elf ?: return
        val region = elf.regionForFunction(symbol)
        if (region == null) {
            postMessage("${symbol.name} has no code bytes in this file")
            return
        }
        startDecompile(region, symbol.name)
    }

    /** Decompile whatever the Disasm tab is showing. */
    fun decompileDisasmRegion() {
        val region = _state.value.disasm.region
        if (region == null) {
            postMessage("Nothing to decompile yet; open a function in Disasm first")
            return
        }
        startDecompile(region, region.title)
    }

    /** Decompile the function named [query], or the one starting at a hexadecimal address. */
    fun decompileGoTo(query: String) {
        val elf = _state.value.elf ?: return
        val q = query.trim()
        if (q.isEmpty()) return
        elf.findSymbol(q)?.let { decompileSymbol(it); return }
        val address = try {
            java.lang.Long.parseUnsignedLong(q.removePrefix("0x").removePrefix("0X"), 16)
        } catch (_: NumberFormatException) {
            postMessage("'$q' is neither a symbol nor a hex address")
            return
        }
        val region = elf.functionRegionAt(address, "sub_%x".format(address))
        if (region == null) {
            postMessage("0x%x is not backed by file data".format(address))
            return
        }
        startDecompile(region, elf.labels[address] ?: "sub_%x".format(address))
    }

    private fun startDecompile(region: CodeRegion, rawName: String) {
        val elf = _state.value.elf ?: return
        if (elf.header.machine != ElfConst.EM_X86_64 || !elf.header.is64) {
            postMessage("Decompilation currently supports x86-64 ELF files only")
            return
        }
        decompJob?.cancel()
        val name = Demangler.demangle(rawName).substringBefore('(').trim().ifEmpty { "sub_%x".format(region.vaddr) }
        _state.update {
            it.copy(tab = Tab.Decompile, decomp = DecompState(title = name, address = region.vaddr, loading = true))
        }
        decompJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    val instructions = FunctionDecoder.decode(elf, region)
                    if (instructions.isEmpty()) error("Nothing could be disassembled at this address")
                    val resolver = arityResolver ?: ArityResolver(elf) { FunctionDecoder.decode(elf, it, 4_000) }
                        .also { arityResolver = it }
                    Decompiler.decompile(elf, name, instructions, resolver)
                }
            }
            result
                .onSuccess { r ->
                    _state.update {
                        it.copy(decomp = it.decomp.copy(code = r.code, warnings = r.warnings, loading = false, error = null))
                    }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(decomp = it.decomp.copy(code = null, loading = false, error = "Decompilation failed: " + describe(e)))
                    }
                }
        }
    }

    // ---- paging ----------------------------------------------------------

    private fun startDisassembly(region: CodeRegion, arch: Arch?) {
        disasmJob?.cancel()
        val generation = _state.value.disasm.generation + 1
        if (arch == null) {
            _state.update {
                it.copy(
                    arch = null,
                    disasm = DisasmState(
                        region = region,
                        generation = generation,
                        error = "Unsupported machine type. Choose an architecture above.",
                    ),
                )
            }
            return
        }
        _state.update {
            it.copy(arch = arch, disasm = DisasmState(region = region, generation = generation, loading = true))
        }
        launchDecode(consumed = 0L, existing = emptyList())
    }

    fun loadMore() {
        val d = _state.value.disasm
        if (!d.hasMore || d.loading) return
        _state.update { it.copy(disasm = it.disasm.copy(loading = true)) }
        launchDecode(d.consumed, d.instructions)
    }

    private fun launchDecode(consumed: Long, existing: List<Instruction>) {
        val s = _state.value
        val elf = s.elf ?: return
        val region = s.disasm.region ?: return
        val arch = s.arch ?: return
        val syntax = s.syntax

        disasmJob?.cancel()
        disasmJob = viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                runCatching {
                    Disassembler.disassemble(
                        elf.data, region, consumed, arch, elf.header.bigEndian, syntax, CHUNK_SIZE,
                    )
                }
            }
            result
                .onSuccess { chunk ->
                    val all = if (existing.isEmpty()) chunk.instructions else existing + chunk.instructions
                    val capped = all.size >= MAX_INSTRUCTIONS
                    _state.update {
                        it.copy(
                            disasm = it.disasm.copy(
                                instructions = all,
                                consumed = consumed + chunk.consumedBytes,
                                hasMore = chunk.hasMore && !capped,
                                truncated = chunk.hasMore && capped,
                                loading = false,
                                error = null,
                            ),
                        )
                    }
                }
                .onFailure { e ->
                    _state.update {
                        it.copy(disasm = it.disasm.copy(loading = false, hasMore = false, error = describe(e)))
                    }
                }
        }
    }
}
