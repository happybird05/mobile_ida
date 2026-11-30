package com.mobileasm.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DecompileScreen(
    state: UiState,
    elf: com.mobileasm.elf.ElfFile,
    onGoTo: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val d = state.decomp
    var goText by rememberSaveable { mutableStateOf("") }

    Column(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            if (d.title.isNotEmpty()) {
                Text(
                    d.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatAddress(d.address, elf.header.is64) + " · pseudo-C (x86-64)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
                    label = { Text("Function name or address") },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { onGoTo(goText) }),
                )
                Button(onClick = { onGoTo(goText) }) { Text("Go") }
            }
        }
        HorizontalDivider()

        when {
            d.loading -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
            d.error != null -> EmptyNote(d.error, Modifier.fillMaxSize())
            d.code == null -> EmptyNote(
                "Tap Decompile on a function in Symbols or Disasm, or enter a name or address above.",
                Modifier.fillMaxSize(),
            )
            else -> CodeView(d.code, d.warnings)
        }
    }
}

private class CodePalette(
    val keyword: Color,
    val type: Color,
    val string: Color,
    val number: Color,
    val comment: Color,
    val call: Color,
)

@Composable
private fun CodeView(code: String, warnings: List<String>) {
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) {
        CodePalette(
            keyword = scheme.primary,
            type = scheme.tertiary,
            string = Color(0xFF2E9E5B),
            number = scheme.secondary,
            comment = scheme.outline,
            call = scheme.onSurface,
        )
    }
    val lines = remember(code) { code.trimEnd('\n').split('\n') }
    val highlighted = remember(code, palette) { lines.map { highlightC(it, palette) } }
    val hScroll = rememberScrollState()
    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val contentWidth = maxOf((lines.maxOfOrNull { it.length } ?: 0) * 8 + 32, screenWidth.value.toInt()).dp

    SelectionContainer {
        Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(Modifier.width(contentWidth)) {
                if (warnings.isNotEmpty()) {
                    item(key = "warnings") {
                        Text(
                            warnings.joinToString("\n") { "note: $it" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }
                itemsIndexed(highlighted, key = { i, _ -> i }) { _, line ->
                    Text(
                        line,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )
                }
            }
        }
    }
}

private val C_KEYWORDS = setOf(
    "if", "else", "while", "do", "for", "switch", "case", "default", "return", "break", "continue", "goto",
)
private val C_TYPES = Regex("^(u?int(8|16|32|64)_t|double|float|void)$")

/** Tiny single-line C tokenizer for syntax colouring. */
private fun highlightC(line: String, p: CodePalette): AnnotatedString = buildAnnotatedString {
    if (line.isEmpty()) {
        append(" ")
        return@buildAnnotatedString
    }
    var i = 0
    while (i < line.length) {
        val c = line[i]
        when {
            line.startsWith("//", i) -> {
                withStyle(SpanStyle(color = p.comment)) { append(line.substring(i)) }
                i = line.length
            }
            line.startsWith("/*", i) -> {
                val end = line.indexOf("*/", i + 2).let { if (it < 0) line.length else it + 2 }
                withStyle(SpanStyle(color = p.comment)) { append(line.substring(i, end)) }
                i = end
            }
            c == '"' -> {
                var j = i + 1
                while (j < line.length && line[j] != '"') j += if (line[j] == '\\') 2 else 1
                val end = minOf(j + 1, line.length)
                withStyle(SpanStyle(color = p.string)) { append(line.substring(i, end)) }
                i = end
            }
            c.isDigit() -> {
                var j = i + 1
                while (j < line.length && (line[j].isLetterOrDigit())) j++
                withStyle(SpanStyle(color = p.number)) { append(line.substring(i, j)) }
                i = j
            }
            c.isLetter() || c == '_' -> {
                var j = i + 1
                while (j < line.length && (line[j].isLetterOrDigit() || line[j] == '_' || line[j] == '.')) j++
                val word = line.substring(i, j)
                when {
                    word in C_KEYWORDS -> withStyle(SpanStyle(color = p.keyword, fontWeight = FontWeight.SemiBold)) { append(word) }
                    C_TYPES.matches(word) -> withStyle(SpanStyle(color = p.type)) { append(word) }
                    j < line.length && line[j] == '(' -> withStyle(SpanStyle(color = p.call, fontWeight = FontWeight.Bold)) { append(word) }
                    else -> append(word)
                }
                i = j
            }
            else -> {
                append(c)
                i++
            }
        }
    }
}
