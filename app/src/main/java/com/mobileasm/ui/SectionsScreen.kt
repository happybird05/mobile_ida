package com.mobileasm.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.mobileasm.elf.ElfConst
import com.mobileasm.elf.ElfFile
import com.mobileasm.elf.ElfNames
import com.mobileasm.elf.ElfSection

@Composable
fun SectionsScreen(
    elf: ElfFile,
    onDisassemble: (ElfSection) -> Unit,
    modifier: Modifier = Modifier,
) {
    val sections = elf.sections.filter { it.type != ElfConst.SHT_NULL }
    if (sections.isEmpty()) {
        EmptyNote("No section headers (stripped binary). Use the entry point or Go to address.", modifier)
        return
    }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(sections, key = { it.index }) { s ->
            val code = s.hasCode
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = code) { onDisassemble(s) },
                colors = CardDefaults.cardColors(
                    containerColor = if (code) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ),
            ) {
                Column(Modifier.padding(12.dp)) {
                    Text(
                        "[${s.index}] ${s.name.ifEmpty { "(unnamed)" }}",
                        style = MaterialTheme.typography.titleSmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        "${ElfNames.sectionType(s.type)}  flags ${s.flagString}\n" +
                            "addr ${formatAddress(s.addr, elf.header.is64)}  off 0x${s.offset.toHex()}\n" +
                            "size 0x${s.size.toHex()} (${formatSize(s.size)})",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                    )
                    if (code) {
                        Text(
                            "Tap to disassemble",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Box(
        modifier = modifier.fillMaxWidth().padding(24.dp),
        contentAlignment = androidx.compose.ui.Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
