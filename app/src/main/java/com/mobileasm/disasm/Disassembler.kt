package com.mobileasm.disasm

import com.mobileasm.elf.CodeRegion

data class DisasmChunk(
    val instructions: List<Instruction>,
    /** Bytes of the region consumed by [instructions]. */
    val consumedBytes: Long,
    val hasMore: Boolean,
)

/** Pages through a [CodeRegion], decoding a bounded number of instructions at a time. */
object Disassembler {
    /**
     * Decode up to [maxCount] instructions of [region], starting [consumed] bytes into it.
     * [fileData] is the whole ELF file; [region] must lie inside it.
     */
    fun disassemble(
        fileData: ByteArray,
        region: CodeRegion,
        consumed: Long,
        arch: Arch,
        bigEndian: Boolean,
        syntax: Syntax,
        maxCount: Int,
    ): DisasmChunk {
        val remaining = region.size - consumed
        if (remaining <= 0 || maxCount <= 0) return DisasmChunk(emptyList(), 0L, hasMore = false)

        val start = region.fileOffset + consumed
        require(start >= 0 && start < fileData.size) { "Region starts outside the file" }

        // Only hand the native side as many bytes as `maxCount` instructions can need.
        val window = minOf(
            remaining,
            maxCount.toLong() * arch.maxInsnSize,
            fileData.size - start,
        ).toInt()
        val code = fileData.copyOfRange(start.toInt(), start.toInt() + window)

        val address = region.vaddr + consumed
        val decoded = NativeDisassembler.disassemble(
            arch.id, bigEndian, syntax.id, code, address, maxCount,
        )
        if (decoded.isEmpty()) return DisasmChunk(emptyList(), 0L, hasMore = false)

        val last = decoded.last()
        val used = last.address + last.size - address
        return DisasmChunk(
            instructions = decoded.asList(),
            consumedBytes = used,
            hasMore = used < remaining,
        )
    }
}
