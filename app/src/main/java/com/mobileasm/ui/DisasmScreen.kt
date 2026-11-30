package com.mobileasm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobileasm.disasm.Arch
import com.mobileasm.disasm.Demangler
import com.mobileasm.disasm.InsnClassifier
import com.mobileasm.disasm.InsnKind
import com.mobileasm.disasm.Instruction
import com.mobileasm.disasm.Syntax
import com.mobileasm.elf.ElfFile

private val BRANCH_TARGET = Regex("(?:^|[\\s,#])0x([0-9a-fA-F]{1,16})$")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisasmScreen(
    state: UiState,
    elf: ElfFile,
    onGoTo: (String) -> Unit,
    onArch: (Arch) -> Unit,
    onSyntax: (Syntax) -> Unit,
    onLoadMore: () -> Unit,
    onDecompile: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val d = state.disasm
    val arch = state.arch
    var goText by rememberSaveable { mutableStateOf("") }
    var showBytes by rememberSaveable { mutableStateOf(true) }
    var archMenu by remember { mutableStateOf(false) }
    val is64 = elf.header.is64

    Column(modifier.fillMaxSize()) {
        // ---- header ------------------------------------------------------
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            val region = d.region
            if (region != null) {
                Text(
                    region.title.ifEmpty { "(unnamed)" }.let { Demangler.demangle(it) },
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${formatAddress(region.vaddr, is64)} + ${formatSize(region.size)}" +
                        " · ${d.instructions.size} insns",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box {
                    OutlinedButton(onClick = { archMenu = true }) { Text(arch?.label ?: "Architecture") }
                    DropdownMenu(expanded = archMenu, onDismissRequest = { archMenu = false }) {
                        Arch.entries.forEach { a ->
                            DropdownMenuItem(
                                text = { Text(a.label) },
                                onClick = {
                                    archMenu = false
                                    onArch(a)
                                },
                            )
                        }
                    }
                }
                if (arch?.isX86 == true) {
                    FilterChip(
                        selected = state.syntax == Syntax.ATT,
                        onClick = { onSyntax(if (state.syntax == Syntax.ATT) Syntax.DEFAULT else Syntax.ATT) },
                        label = { Text("AT&T") },
                    )
                }
                FilterChip(selected = showBytes, onClick = { showBytes = !showBytes }, label = { Text("Bytes") })
                if (arch == Arch.X86_64 && d.region != null) {
                    OutlinedButton(onClick = onDecompile) { Text("Decompile") }
                }
            }
            Row(
                Modifier.padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = goText,
                    onValueChange = { goText = it },
                    singleLine = true,
                    label = { Text("Go to address or symbol") },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onGoTo(goText) }),
                )
                Button(onClick = { onGoTo(goText) }) { Text("Go") }
            }
        }
        HorizontalDivider()

        // ---- body --------------------------------------------------------
        when {
            d.region == null -> EmptyNote(
                "Pick a section or symbol, or use \"Go to\", to start disassembling.",
                Modifier.fillMaxSize(),
            )

            d.error != null && d.instructions.isEmpty() -> EmptyNote(d.error, Modifier.fillMaxSize())

            d.loading && d.instructions.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                CircularProgressIndicator()
            }

            else -> Listing(state, elf, showBytes, onLoadMore)
        }
    }
}

@Composable
private fun Listing(state: UiState, elf: ElfFile, showBytes: Boolean, onLoadMore: () -> Unit) {
    val d = state.disasm
    val arch = state.arch ?: return
    val listState = rememberLazyListState()
    val addrWidth = if (elf.header.is64) 16 else 8

    // A new region (or architecture) starts at the top.
    LaunchedEffect(d.generation) { listState.scrollToItem(0) }

    // Page in more instructions as the end of the list scrolls into view.
    val nearEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= info.totalItemsCount - 20
        }
    }
    LaunchedEffect(nearEnd, d.instructions.size, d.hasMore, d.loading) {
        if (nearEnd && d.hasMore && !d.loading) onLoadMore()
    }

    SelectionContainer {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(d.instructions, key = { i, _ -> i }) { _, insn ->
                InsnRow(insn, arch, elf, addrWidth, showBytes)
            }
            item(key = "footer") {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    when {
                        d.error != null -> Text(d.error, color = MaterialTheme.colorScheme.error)
                        d.loading || d.hasMore -> CircularProgressIndicator(Modifier.size(24.dp))
                        d.truncated -> Text(
                            "Listing capped at 100,000 instructions. Use Go to continue elsewhere.",
                            style = MaterialTheme.typography.labelSmall,
                        )
                        else -> Text("End of region", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun InsnRow(insn: Instruction, arch: Arch, elf: ElfFile, addrWidth: Int, showBytes: Boolean) {
    val colors = MaterialTheme.colorScheme
    val kind = remember(insn) { InsnClassifier.classify(insn.mnemonic, insn.operands, arch) }
    val label = elf.labels[insn.address]
    val target = remember(insn, kind) {
        if (kind == InsnKind.Call || kind == InsnKind.Jump) branchTargetName(insn.operands, elf) else null
    }

    val mnemonicColor: Color = when (kind) {
        InsnKind.Call -> Color(0xFF2E9E5B)
        InsnKind.Jump -> colors.primary
        InsnKind.Return -> colors.error
        InsnKind.Nop, InsnKind.Data -> colors.outline
        InsnKind.Other -> colors.onSurface
    }
    val muted = colors.onSurfaceVariant

    Column(Modifier.fillMaxWidth()) {
        if (label != null) {
            Text(
                Demangler.demangle(label) + ":",
                modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 2.dp),
                style = MaterialTheme.typography.labelLarge,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = colors.tertiary,
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 1.dp)) {
            Text(
                insn.address.toHex(addrWidth),
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = muted,
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = mnemonicColor, fontWeight = FontWeight.SemiBold)) {
                            append(insn.mnemonic.padEnd(7))
                        }
                        append(' ')
                        append(insn.operands)
                        if (target != null) {
                            withStyle(SpanStyle(color = muted)) { append("  ; $target") }
                        }
                    },
                    fontFamily = FontFamily.Monospace,
                    fontSize = 13.sp,
                )
                if (showBytes) {
                    Text(insn.hexBytes, fontFamily = FontFamily.Monospace, fontSize = 10.sp, color = muted)
                }
            }
        }
    }
}

/** If [operands] ends in an immediate address that has a symbol, return its demangled name. */
private fun branchTargetName(operands: String, elf: ElfFile): String? {
    val m = BRANCH_TARGET.find(operands) ?: return null
    val address = m.groupValues[1].toULongOrNull(16)?.toLong() ?: return null
    val name = elf.labels[address] ?: return null
    return Demangler.demangle(name)
}
