package com.mobileasm.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mobileasm.disasm.NativeDisassembler

private fun Tab.icon(): ImageVector = when (this) {
    Tab.Info -> Icons.Default.Info
    Tab.Sections -> Icons.AutoMirrored.Filled.List
    Tab.Symbols -> Icons.Default.Search
    Tab.Disasm -> Icons.Default.Build
    Tab.Decompile -> Icons.Default.Create
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileAsmApp(vm: AppViewModel) {
    val state by vm.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openFile(uri)
    }
    val openPicker = { picker.launch(arrayOf("*/*")) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }

    val elf = state.elf
    // Resolved once; the native library may be missing in odd environments.
    val capstoneVersion = remember {
        if (NativeDisassembler.isAvailable) {
            try {
                NativeDisassembler.capstoneVersion()
            } catch (_: UnsatisfiedLinkError) {
                null
            }
        } else {
            null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("MobileASM")
                        if (elf != null) {
                            Text(
                                elf.name,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                },
                actions = { TextButton(onClick = { openPicker() }) { Text("Open ELF") } },
            )
        },
        bottomBar = {
            if (elf != null) {
                NavigationBar {
                    Tab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = state.tab == tab,
                            onClick = { vm.selectTab(tab) },
                            icon = { Icon(tab.icon(), contentDescription = tab.label) },
                            label = { Text(tab.label) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val body = Modifier.padding(padding).fillMaxSize()
        when {
            state.loading -> Box(body, contentAlignment = Alignment.Center) { CircularProgressIndicator() }

            elf == null -> StartScreen(state.error, onOpen = { openPicker() }, modifier = body)

            else -> when (state.tab) {
                Tab.Info -> InfoScreen(elf, capstoneVersion, vm::disassembleEntry, body)
                Tab.Sections -> SectionsScreen(elf, vm::disassembleSection, body)
                Tab.Symbols -> SymbolsScreen(elf, vm::disassembleSymbol, vm::decompileSymbol, body)
                Tab.Disasm -> DisasmScreen(
                    state = state,
                    elf = elf,
                    onGoTo = vm::goTo,
                    onArch = vm::setArch,
                    onSyntax = vm::setSyntax,
                    onLoadMore = vm::loadMore,
                    onDecompile = vm::decompileDisasmRegion,
                    modifier = body,
                )
                Tab.Decompile -> DecompileScreen(
                    state = state,
                    elf = elf,
                    onGoTo = vm::decompileGoTo,
                    modifier = body,
                )
            }
        }
    }
}

@Composable
private fun StartScreen(error: String?, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("MobileASM", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            "ELF disassembler powered by Capstone.\nOpen a binary or shared library to begin.",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onOpen) { Text("Open ELF file") }
        if (error != null) {
            Spacer(Modifier.height(16.dp))
            Text(error, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
    }
}
