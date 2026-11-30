package com.mobileasm

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import com.mobileasm.ui.AppViewModel
import com.mobileasm.ui.MobileAsmApp
import com.mobileasm.ui.MobileAsmTheme

class MainActivity : ComponentActivity() {
    private val viewModel: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MobileAsmTheme {
                MobileAsmApp(viewModel)
            }
        }
        // Only the first launch: after a rotation the ViewModel already holds the file.
        if (savedInstanceState == null) handleViewIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    private fun handleViewIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { viewModel.openFile(it) }
        }
    }
}
