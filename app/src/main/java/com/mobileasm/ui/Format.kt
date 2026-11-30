package com.mobileasm.ui

import java.util.Locale

/** Lower-case hex, zero-padded to [width] digits (two's complement for negative values). */
fun Long.toHex(width: Int = 0): String =
    if (width > 0) String.format(Locale.ROOT, "%0${width}x", this) else String.format(Locale.ROOT, "%x", this)

fun formatAddress(address: Long, is64: Boolean): String = "0x" + address.toHex(if (is64) 16 else 8)

fun formatSize(bytes: Long): String = when {
    bytes < 0 -> "$bytes B"
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0)
    else -> String.format(Locale.ROOT, "%.1f MiB", bytes / (1024.0 * 1024.0))
}
