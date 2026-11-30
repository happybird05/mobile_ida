package com.mobileasm.disasm

import androidx.annotation.Keep

/**
 * One decoded instruction. Constructed from native code by signature
 * `(JI[BLjava/lang/String;Ljava/lang/String;)V` - do not change the constructor
 * without updating mobileasm.cpp and proguard-rules.pro.
 */
@Keep
class Instruction(
    val address: Long,
    val size: Int,
    val bytes: ByteArray,
    val mnemonic: String,
    val operands: String,
) {
    val hexBytes: String
        get() = buildString(bytes.size * 3) {
            for ((i, b) in bytes.withIndex()) {
                if (i > 0) append(' ')
                val v = b.toInt() and 0xff
                append(HEX[v ushr 4]).append(HEX[v and 0xf])
            }
        }

    private companion object {
        const val HEX = "0123456789abcdef"
    }
}
