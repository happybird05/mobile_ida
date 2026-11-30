package com.mobileasm.disasm

enum class InsnKind { Call, Jump, Return, Nop, Data, Other }

/**
 * Coarse mnemonic classification used only for syntax colouring and branch-target
 * annotation. It is a heuristic over Capstone's mnemonic text, not a semantic analysis.
 */
object InsnClassifier {
    private const val ARM_CC = "(eq|ne|cs|hs|cc|lo|mi|pl|vs|vc|hi|ls|ge|lt|gt|le|al)?"

    private val armJump = Regex("^(b$ARM_CC|bx$ARM_CC|bxj$ARM_CC|cbz|cbnz|tbb|tbh)$")
    private val armCall = Regex("^(bl$ARM_CC|blx$ARM_CC)$")

    private val a64Jump = Regex("^(b|b\\.[a-z]{2}|br|braa|brab|braaz|brabz|cbz|cbnz|tbz|tbnz)$")
    private val a64Call = Regex("^(bl|blr|blraa|blrab|blraaz|blrabz)$")
    private val a64Ret = Regex("^(ret|retaa|retab|eret|eretaa|eretab)$")

    private val mipsCall = setOf("jal", "jalr", "bal", "balc", "jalr.hb", "bgezal", "bltzal", "jialc")
    private val mipsJump = setOf(
        "j", "jr", "b", "beq", "bne", "beqz", "bnez", "bgez", "bgtz", "blez", "bltz",
        "beql", "bnel", "bgezl", "bgtzl", "blezl", "bltzl", "bc1t", "bc1f", "jic", "bc",
    )

    private val ppcCall = setOf("bl", "bla", "blrl", "bctrl", "bcl", "bcla")
    private val ppcJump = Regex("^(b|ba|bctr|bc|bca|bd.*|beq|bne|blt|bgt|ble|bge|bso|bns)(\\+|-)?$")

    private val riscvJump = setOf(
        "j", "jr", "beq", "bne", "blt", "bge", "bltu", "bgeu", "beqz", "bnez", "bltz", "bgez",
        "blez", "bgtz", "c.j", "c.jr", "c.beqz", "c.bnez",
    )

    fun classify(mnemonic: String, operands: String, arch: Arch): InsnKind {
        val mn = mnemonic.lowercase()
        if (mn.startsWith(".")) return InsnKind.Data
        // x86 prefixes are folded into the mnemonic ("bnd jmp", "repz ret").
        val core = mn.substringAfterLast(' ')
        val ops = operands.lowercase()

        return when (arch) {
            Arch.X86, Arch.X86_64 -> when {
                core == "call" || core == "lcall" -> InsnKind.Call
                core == "ret" || core == "retf" || core == "retn" || core.startsWith("iret") -> InsnKind.Return
                core.startsWith("j") || core.startsWith("loop") || core == "ljmp" -> InsnKind.Jump
                core.startsWith("nop") || core == "fnop" -> InsnKind.Nop
                else -> InsnKind.Other
            }

            Arch.ARM, Arch.THUMB -> {
                val base = core.removeSuffix(".w").removeSuffix(".n")
                when {
                    base == "nop" -> InsnKind.Nop
                    armCall.matches(base) -> InsnKind.Call
                    base.startsWith("bx") && ops == "lr" -> InsnKind.Return
                    (base.startsWith("pop") || base.startsWith("ldm")) && "pc" in ops -> InsnKind.Return
                    armJump.matches(base) -> InsnKind.Jump
                    else -> InsnKind.Other
                }
            }

            Arch.ARM64 -> when {
                core == "nop" -> InsnKind.Nop
                a64Ret.matches(core) -> InsnKind.Return
                a64Call.matches(core) -> InsnKind.Call
                a64Jump.matches(core) -> InsnKind.Jump
                else -> InsnKind.Other
            }

            Arch.MIPS32, Arch.MIPS64 -> when {
                core == "nop" || core == "ssnop" -> InsnKind.Nop
                core == "jr" && ops.contains("ra") -> InsnKind.Return
                core in mipsCall -> InsnKind.Call
                core in mipsJump -> InsnKind.Jump
                else -> InsnKind.Other
            }

            Arch.PPC32, Arch.PPC64 -> when {
                core == "nop" -> InsnKind.Nop
                core == "blr" -> InsnKind.Return
                core in ppcCall -> InsnKind.Call
                ppcJump.matches(core) -> InsnKind.Jump
                else -> InsnKind.Other
            }

            Arch.RISCV32, Arch.RISCV64 -> when {
                core == "nop" || core == "c.nop" -> InsnKind.Nop
                core == "ret" || core == "mret" || core == "sret" || core == "c.ret" -> InsnKind.Return
                core == "jal" || core == "jalr" || core == "c.jal" || core == "c.jalr" ->
                    if (ops.startsWith("zero")) InsnKind.Jump else InsnKind.Call
                core in riscvJump -> InsnKind.Jump
                else -> InsnKind.Other
            }
        }
    }
}
