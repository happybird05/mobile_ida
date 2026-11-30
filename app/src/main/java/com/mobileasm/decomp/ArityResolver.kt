package com.mobileasm.decomp

import com.mobileasm.disasm.Arch
import com.mobileasm.disasm.Disassembler
import com.mobileasm.disasm.Instruction
import com.mobileasm.disasm.Syntax
import com.mobileasm.elf.CodeRegion
import com.mobileasm.elf.ElfFile

/** Decodes a whole [CodeRegion] as x86-64 (Intel syntax) through the native Capstone bridge. */
object FunctionDecoder {
    fun decode(elf: ElfFile, region: CodeRegion, maxInstructions: Int = Decompiler.MAX_INSTRUCTIONS): List<Instruction> {
        val out = ArrayList<Instruction>()
        var consumed = 0L
        while (out.size < maxInstructions) {
            val chunk = Disassembler.disassemble(
                elf.data, region, consumed, Arch.X86_64, elf.header.bigEndian, Syntax.DEFAULT, 2_000,
            )
            if (chunk.instructions.isEmpty()) break
            out += chunk.instructions
            consumed += chunk.consumedBytes
            if (!chunk.hasMore) break
        }
        return out
    }
}

/**
 * Estimates how many integer arguments an internal function takes by lifting it and counting
 * the argument registers it reads before writing. Results are cached per address.
 */
class ArityResolver(
    private val elf: ElfFile,
    private val decode: (CodeRegion) -> List<Instruction>,
) : (Long) -> Int? {
    private val cache = HashMap<Long, Int?>()

    override fun invoke(address: Long): Int? {
        if (cache.containsKey(address)) return cache[address]
        val result = try {
            compute(address)
        } catch (e: Exception) {
            null
        }
        cache[address] = result
        return result
    }

    private fun compute(address: Long): Int? {
        val label = elf.labels[address] ?: return null
        if (label.endsWith("@plt")) return null
        val region = elf.functionRegionAt(address, label) ?: return null
        val insns = decode(region)
        if (insns.isEmpty() || insns.size > MAX_ANALYZED) return null
        return X86Lifter(elf, insns).lift().intArgCount
    }

    private companion object {
        const val MAX_ANALYZED = 3_000
    }
}
