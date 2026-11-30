package com.mobileasm.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mobileasm.elf.ElfFile
import com.mobileasm.elf.ElfNames

@Composable
fun InfoScreen(
    elf: ElfFile,
    capstoneVersion: String?,
    onDisassembleEntry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val h = elf.header
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            InfoCard("File") {
                KeyValue("Name", elf.name)
                KeyValue("Size", "${formatSize(elf.data.size.toLong())} (${elf.data.size} bytes)")
                KeyValue("Class", if (h.is64) "ELF64" else "ELF32")
                KeyValue("Endianness", if (h.bigEndian) "Big-endian" else "Little-endian")
                KeyValue("Type", ElfNames.elfType(h.type))
                KeyValue("Machine", ElfNames.machine(h.machine))
                KeyValue("OS/ABI", ElfNames.osAbi(h.osAbi))
                KeyValue("Flags", "0x" + h.flags.toHex())
                KeyValue("Entry", formatAddress(h.entry, h.is64))
                if (capstoneVersion != null) KeyValue("Capstone", capstoneVersion)
            }
        }
        item {
            Button(onClick = onDisassembleEntry, modifier = Modifier.fillMaxWidth()) {
                Text("Disassemble entry point")
            }
        }
        if (elf.warnings.isNotEmpty()) {
            item {
                InfoCard("Warnings") {
                    elf.warnings.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
        item {
            InfoCard("Contents") {
                KeyValue("Sections", elf.sections.size.toString())
                KeyValue("Segments", elf.segments.size.toString())
                KeyValue("Symbols", elf.symbols.size.toString())
            }
        }
        if (elf.segments.isNotEmpty()) {
            item {
                InfoCard("Program headers") {
                    elf.segments.forEach { p ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(
                                "${ElfNames.segmentType(p.type)}  ${p.flagString}",
                                style = MaterialTheme.typography.labelLarge,
                                fontFamily = FontFamily.Monospace,
                            )
                            Text(
                                "vaddr ${formatAddress(p.vaddr, h.is64)}  off 0x${p.offset.toHex()}\n" +
                                    "filesz 0x${p.fileSize.toHex()}  memsz 0x${p.memSize.toHex()}",
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun KeyValue(key: String, value: String) {
    Row {
        Text(
            key,
            modifier = Modifier.width(96.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
    }
}
