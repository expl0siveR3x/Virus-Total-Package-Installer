package com.vtinstaller.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vtinstaller.app.install.Installer
import com.vtinstaller.app.install.ShizukuSupport
import com.vtinstaller.app.ui.AppRoot
import com.vtinstaller.app.ui.VtTheme

class MainActivity : ComponentActivity() {

    private val vm: ScanViewModel by viewModels()
    private var intentConsumed = false

    private val pickApk = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { vm.load(listOf(it)) }
    }

    private val androidSettings = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { vm.onReturnedFromSettings() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        setContent {
            val state by vm.ui.collectAsStateWithLifecycle()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val shizuku by ShizukuSupport.status.collectAsStateWithLifecycle()

            VtTheme {
                AppRoot(
                    state = state,
                    settings = settings,
                    shizuku = shizuku,
                    onPickApk = {
                        pickApk.launch(
                            arrayOf(
                                "application/vnd.android.package-archive",
                                "application/octet-stream",
                            ),
                        )
                    },
                    onInstall = vm::installNow,
                    onUpload = vm::uploadNow,
                    onRetry = vm::retryScan,
                    onReset = vm::clearFile,
                    onSaveSettings = vm::saveSettings,
                    onTestKey = vm::testKey,
                    onClearCache = vm::clearCache,
                    onRequestShizuku = { ShizukuSupport.requestPermission() },
                    onOpenShizuku = { ShizukuSupport.openManager(this) },
                    onOpenUnknownSources = ::openUnknownSourcesSettings,
                    onConsumeSnackbar = vm::consumeSnackbar,
                    onConsumeInstallPermission = vm::consumeInstallPermission,
                )
            }
        }

        if (savedInstanceState != null) {
            intentConsumed = savedInstanceState.getBoolean(KEY_INTENT_CONSUMED, false)
        }
        if (!intentConsumed) handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intentConsumed = false
        handleIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_INTENT_CONSUMED, intentConsumed)
    }

    override fun onResume() {
        super.onResume()
        ShizukuSupport.refresh()
    }

    private fun openUnknownSourcesSettings() {
        try {
            androidSettings.launch(Installer.settingsIntent(this))
        } catch (_: ActivityNotFoundException) {
            try {
                androidSettings.launch(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                vm.consumeInstallPermission()
            }
        }
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val uris = extractUris(intent)
        if (uris.isEmpty()) return
        intentConsumed = true
        vm.load(uris)
    }

    private fun extractUris(intent: Intent): List<Uri> {
        val direct = when (intent.action) {
            Intent.ACTION_VIEW, Intent.ACTION_INSTALL_PACKAGE -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java),
            )
            Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(
                intent,
                Intent.EXTRA_STREAM,
                Uri::class.java,
            ).orEmpty()
            else -> emptyList()
        }
        if (direct.isNotEmpty()) return direct

        val clip = intent.clipData ?: return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
    }

    private companion object {
        const val KEY_INTENT_CONSUMED = "intent_consumed"
    }
}
