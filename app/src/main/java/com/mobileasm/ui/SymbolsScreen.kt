package com.mobileasm.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mobileasm.disasm.Demangler
import com.mobileasm.elf.ElfFile
import com.mobileasm.elf.ElfNames
import com.mobileasm.elf.ElfSymbol

private enum class SymbolFilter(val label: String) {
    Functions("Functions"),
    Objects("Objects"),
    All("All"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SymbolsScreen(
    elf: ElfFile,
    onSymbol: (ElfSymbol) -> Unit,
    onDecompile: (ElfSymbol) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (elf.symbols.isEmpty()) {
        EmptyNote("No symbol table (stripped binary).", modifier)
        return
    }

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(SymbolFilter.Functions) }

    val shown = remember(elf, query, filter) {
        elf.symbols.filter { s ->
            val typeOk = when (filter) {
                SymbolFilter.Functions -> s.isFunction
                SymbolFilter.Objects -> s.isObject
                SymbolFilter.All -> true
            }
            typeOk && (query.isEmpty() || s.name.contains(query, ignoreCase = true))
        }
    }

    Column(modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            singleLine = true,
            label = { Text("Filter symbols") },
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp),
        )
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SymbolFilter.entries.forEach { f ->
                FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text(f.label) })
            }
        }
        Text(
            "${shown.size} of ${elf.symbols.size} symbols",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
            itemsIndexed(shown, key = { i, _ -> i }) { _, s ->
                SymbolRow(elf, s, onClick = { onSymbol(s) }, onDecompile = { onDecompile(s) })
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun SymbolRow(elf: ElfFile, s: ElfSymbol, onClick: () -> Unit, onDecompile: () -> Unit) {
    val display = remember(s.name) { Demangler.demangle(s.name) }
    val section = if (s.isDefined) elf.sections.getOrNull(s.sectionIndex)?.name.orEmpty() else "UND"
    // Decompilation currently targets x86-64 only.
    val canDecompile = s.isFunction && s.isDefined && elf.header.machine == com.mobileasm.elf.ElfConst.EM_X86_64
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = if (canDecompile) 4.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                display.ifEmpty { "(no name)" },
                style = MaterialTheme.typography.bodyMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${formatAddress(s.value, elf.header.is64)}  size ${s.size}  " +
                    "${ElfNames.symbolType(s.type)} ${ElfNames.symbolBind(s.bind)}  " +
                    section + if (s.isDynamic) "  (dynsym)" else "",
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (canDecompile) TextButton(onClick = onDecompile) { Text("C") }
    }
}
