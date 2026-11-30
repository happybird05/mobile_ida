package com.mobileasm.disasm

/** JNI entry points implemented in `mobileasm.cpp` on top of Capstone. */
object NativeDisassembler {
    /** False if `libmobileasm.so` could not be loaded (e.g. in JVM unit tests). */
    val isAvailable: Boolean = try {
        System.loadLibrary("mobileasm")
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    }

    /**
     * Decode up to [maxCount] instructions from [code], which is mapped at [address].
     * Undecodable bytes are returned as `.byte` pseudo-instructions rather than aborting.
     */
    external fun disassemble(
        arch: Int,
        bigEndian: Boolean,
        syntax: Int,
        code: ByteArray,
        address: Long,
        maxCount: Int,
    ): Array<Instruction>

    external fun capstoneVersion(): String

    /** Itanium C++ ABI demangling; null if [symbol] is not a mangled name. */
    external fun demangle(symbol: String): String?
}

/** Demangle C++ symbols for display, falling back to the raw name. */
object Demangler {
    fun demangle(name: String): String {
        if (!NativeDisassembler.isAvailable || !name.startsWith("_Z")) return name
        return try {
            NativeDisassembler.demangle(name) ?: name
        } catch (e: UnsatisfiedLinkError) {
            name
        }
    }
}
