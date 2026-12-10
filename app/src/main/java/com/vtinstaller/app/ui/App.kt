package com.vtinstaller.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.vtinstaller.app.ScanUi
import com.vtinstaller.app.Stage
import com.vtinstaller.app.core.Settings
import com.vtinstaller.app.core.Verdict
import com.vtinstaller.app.core.VtClient
import com.vtinstaller.app.core.VtReport
import com.vtinstaller.app.install.ShizukuSupport

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppRoot(
    state: ScanUi,
    settings: Settings,
    shizuku: ShizukuSupport.Status,
    onPickApk: () -> Unit,
    onInstall: () -> Unit,
    onUpload: () -> Unit,
    onRetry: () -> Unit,
    onReset: () -> Unit,
    onSaveSettings: (Settings) -> Unit,
    onTestKey: (String, (Boolean, String) -> Unit) -> Unit,
    onClearCache: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onOpenUnknownSources: () -> Unit,
    onConsumeSnackbar: () -> Unit,
    onConsumeInstallPermission: () -> Unit,
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showUploadDialog by remember { mutableStateOf(false) }
    val snackbarHost = remember { SnackbarHostState() }
    val view = LocalView.current

    // Keep the screen awake while a hashing/upload/poll cycle is running.
    DisposableEffect(state.busy) {
        view.keepScreenOn = state.busy
        onDispose { view.keepScreenOn = false }
    }

    LaunchedEffect(state.snackbar) {
        val message = state.snackbar ?: return@LaunchedEffect
        snackbarHost.showSnackbar(message)
        onConsumeSnackbar()
    }

    LaunchedEffect(state.needsInstallPermission) {
        if (state.needsInstallPermission) {
            onOpenUnknownSources()
            onConsumeInstallPermission()
        }
    }

    BackHandler(enabled = showSettings) { showSettings = false }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text(if (showSettings) "Settings" else "VT Installer") },
                navigationIcon = {
                    if (showSettings) {
                        IconButton(onClick = { showSettings = false }) {
                            Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (!showSettings) {
                        IconButton(onClick = { showSettings = true }) {
                            Icon(Icons.Filled.Settings, contentDescription = "Settings")
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        if (showSettings) {
            SettingsScreen(
                settings = settings,
                shizuku = shizuku,
                onSave = onSaveSettings,
                onTestKey = onTestKey,
                onClearCache = onClearCache,
                onRequestShizuku = onRequestShizuku,
                onOpenShizuku = onOpenShizuku,
                modifier = Modifier.padding(padding),
            )
        } else {
            ScanScreen(
                state = state,
                settings = settings,
                onPickApk = onPickApk,
                onInstall = onInstall,
                onRequestUpload = { showUploadDialog = true },
                onRetry = onRetry,
                onReset = onReset,
                onOpenSettings = { showSettings = true },
                modifier = Modifier.padding(padding),
            )
        }
    }

    if (showUploadDialog) {
        AlertDialog(
            onDismissRequest = { showUploadDialog = false },
            title = { Text("Upload this APK to VirusTotal?") },
            text = {
                Text(
                    "VirusTotal has never seen this exact file. Uploading it lets about 70 engines scan it, " +
                        "but the file is then stored by VirusTotal and shared with their partners. " +
                        "Only upload APKs you're comfortable sharing.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showUploadDialog = false
                    onUpload()
                }) { Text("Upload & scan") }
            },
            dismissButton = {
                TextButton(onClick = { showUploadDialog = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun ScanScreen(
    state: ScanUi,
    settings: Settings,
    onPickApk: () -> Unit,
    onInstall: () -> Unit,
    onRequestUpload: () -> Unit,
    onRetry: () -> Unit,
    onReset: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.apk == null) {
            EmptyState(
                hasKey = settings.apiKey.isNotBlank(),
                onPickApk = onPickApk,
                onOpenSettings = onOpenSettings,
            )
        } else {
            ApkSummaryCard(state)
            StatusCard(
                state = state,
                settings = settings,
                onRequestUpload = onRequestUpload,
                onRetry = onRetry,
                onOpenSettings = onOpenSettings,
            )

            Spacer(Modifier.height(2.dp))
            InstallButton(state = state, onInstall = onInstall)

            Text(
                text = state.installHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(onClick = onReset, modifier = Modifier.fillMaxWidth()) {
                Text("Choose a different APK")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun EmptyState(hasKey: Boolean, onPickApk: () -> Unit, onOpenSettings: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.Start,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text("Scan before you install", style = MaterialTheme.typography.titleLarge)
            }
            Text(
                "VT Installer fingerprints the APK, checks that fingerprint against VirusTotal, " +
                    "shows you the verdict — and only then hands it to Android to install.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = onPickApk, modifier = Modifier.fillMaxWidth()) {
                Text("Choose an APK")
            }
            if (!hasKey) {
                OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                    Text("Add a VirusTotal API key")
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

            Text("Make it the default", style = MaterialTheme.typography.titleSmall)
            Text(
                "When you tap an APK, choose “Scan with VirusTotal” and tap Always. " +
                    "From then on every APK goes through this screen first.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Android itself always shows one confirmation before installing. " +
                    "Shizuku or root can remove even that, but they're optional.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusCard(
    state: ScanUi,
    settings: Settings,
    onRequestUpload: () -> Unit,
    onRetry: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    when (state.stage) {
        Stage.READING, Stage.SCANNING, Stage.UPLOADING, Stage.INSTALLING -> BusyCard(state)
        else -> when {
            state.fileError != null -> ErrorCard(
                title = "Can't read this APK",
                message = state.fileError,
                actionLabel = "Choose another",
                onAction = onRetry,
            )
            state.apiKeyMissing -> MissingKeyCard(onOpenSettings)
            state.unknownFile -> UnknownCard(state, onRequestUpload, onRetry)
            state.report != null -> VerdictCard(state.report, onRetry)
            state.scanError != null -> ErrorCard(
                title = "Scan failed",
                message = state.scanError,
                actionLabel = "Try again",
                onAction = onRetry,
            )
        }
    }
}

@Composable
private fun BusyCard(state: ScanUi) {
    val title = when (state.stage) {
        Stage.READING -> "Reading the APK…"
        Stage.SCANNING -> "Checking VirusTotal…"
        Stage.UPLOADING -> "Uploading to VirusTotal…"
        Stage.INSTALLING -> "Installing…"
        else -> ""
    }
    val subtitle = when (state.stage) {
        Stage.READING -> "Copying the file and computing its SHA-256."
        Stage.SCANNING -> "Looking up the file's fingerprint. No file upload happens here."
        Stage.UPLOADING -> "VirusTotal is scanning the file with about 70 engines. Usually under a minute."
        Stage.INSTALLING -> "Waiting for the install to finish."
        else -> ""
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(12.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            if (state.stage == Stage.UPLOADING) {
                val progress = state.uploadProgress
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        "${(progress * 100).toInt()}% uploaded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun MissingKeyCard(onOpenSettings: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("No VirusTotal API key", style = MaterialTheme.typography.titleMedium)
            Text(
                "Add a free API key and the scan happens automatically. Without one you can still install, " +
                    "but the APK goes unchecked.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onOpenSettings) { Text("Open settings") }
        }
    }
}

@Composable
private fun UnknownCard(state: ScanUi, onRequestUpload: () -> Unit, onRetry: () -> Unit) {
    val tooBig = (state.apk?.size ?: 0L) > VtClient.FREE_UPLOAD_LIMIT
    val warning = warningPalette()
    Card(
        colors = CardDefaults.cardColors(containerColor = warning.container),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = warning.accent)
                Spacer(Modifier.width(8.dp))
                Text("Unknown file", style = MaterialTheme.typography.titleMedium, color = warning.accent)
            }
            Text(
                "VirusTotal has never seen this exact file. That can mean it's brand new, " +
                    "privately built, or simply never submitted — it isn't proof of anything either way.",
                style = MaterialTheme.typography.bodySmall,
            )
            state.scanError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onRequestUpload, enabled = !tooBig) { Text("Upload & scan") }
                TextButton(onClick = onRetry) { Text("Check again") }
            }
            if (tooBig) {
                Text(
                    "Too large for the free API's 32 MB upload limit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "Uploading shares the APK with VirusTotal and its partners.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ErrorCard(title: String, message: String, actionLabel: String, onAction: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            TextButton(onClick = onAction) {
                Text(actionLabel, color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }
    }
}

@Composable
private fun VerdictCard(report: VtReport, onRetry: () -> Unit) {
    val palette = verdictPalette(report.verdict)
    var expanded by remember(report) { mutableStateOf(report.verdict == Verdict.MALICIOUS) }
    val stats = report.stats
    val title = when (report.verdict) {
        Verdict.CLEAN -> "Clean"
        Verdict.SUSPICIOUS -> "Suspicious"
        Verdict.MALICIOUS -> "Flagged as malicious"
        Verdict.UNKNOWN -> "No verdict"
    }
    val icon = if (report.verdict == Verdict.CLEAN) Icons.Filled.CheckCircle else Icons.Filled.Warning

    Card(
        colors = CardDefaults.cardColors(containerColor = palette.container),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = palette.accent)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = palette.accent)
                    Text(
                        if (stats.flagged == 0) "0 of ${stats.total} engines flagged this file"
                        else "${stats.flagged} of ${stats.total} engines flagged this file",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatBox("${stats.malicious}", "malicious", Modifier.weight(1f), palette.accent)
                StatBox("${stats.suspicious}", "suspicious", Modifier.weight(1f), palette.accent)
                StatBox("${stats.clean}", "clean", Modifier.weight(1f))
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Last analysed ${relativeTime(report.lastAnalysisDate)}" +
                        if (report.timesSubmitted > 0) " · seen ${report.timesSubmitted}×" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) {
                    Text("Re-check", color = palette.accent)
                }
            }

            if (report.detections.isNotEmpty()) {
                TextButton(
                    onClick = { expanded = !expanded },
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
                ) {
                    Text(
                        if (expanded) "Hide engines" else "Show ${report.detections.size} flagged engine(s)",
                        color = palette.accent,
                    )
                }
                if (expanded) {
                    report.detections.take(24).forEach { detection ->
                        Row(Modifier.fillMaxWidth()) {
                            Text(
                                detection.engine,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.width(120.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                detection.result ?: detection.category,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.accent,
                                modifier = Modifier.weight(1f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatBox(value: String, label: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.45f),
    ) {
        Column(
            Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                color = valueColor ?: MaterialTheme.colorScheme.onSurface,
            )
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun InstallButton(state: ScanUi, onInstall: () -> Unit) {
    val malicious = state.verdict == Verdict.MALICIOUS
    val label = when {
        state.stage == Stage.INSTALLING -> "Installing…"
        malicious -> "Install anyway"
        state.unknownFile || state.scanError != null || state.apiKeyMissing -> "Install without scanning"
        else -> "Install"
    }
    Button(
        onClick = onInstall,
        enabled = !state.busy && state.fileError == null,
        shape = RoundedCornerShape(14.dp),
        colors = if (malicious) {
            androidx.compose.material3.ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
        } else {
            androidx.compose.material3.ButtonDefaults.buttonColors()
        },
        modifier = Modifier.fillMaxWidth().height(52.dp),
    ) {
        Icon(
            if (malicious) Icons.Filled.Warning else Icons.Filled.CheckCircle,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

private data class Palette(val accent: Color, val container: Color)

@Composable
private fun verdictPalette(verdict: Verdict): Palette {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    return when (verdict) {
        Verdict.CLEAN -> if (dark) Palette(Color(0xFF7CE38B), Color(0xFF10251A))
        else Palette(Color(0xFF17692F), Color(0xFFE0F4E5))
        Verdict.SUSPICIOUS -> if (dark) Palette(Color(0xFFFFD166), Color(0xFF2E2409))
        else Palette(Color(0xFF7A5800), Color(0xFFFFF1CE))
        Verdict.MALICIOUS -> if (dark) Palette(Color(0xFFFF9A92), Color(0xFF3A1212))
        else Palette(Color(0xFFB3261E), Color(0xFFFADAD7))
        Verdict.UNKNOWN -> if (dark) Palette(Color(0xFFBCC9C6), Color(0xFF1A2423))
        else Palette(Color(0xFF3F4947), Color(0xFFDAE5E2))
    }
}

@Composable
private fun warningPalette(): Palette {
    val dark = androidx.compose.foundation.isSystemInDarkTheme()
    return if (dark) Palette(Color(0xFFFFD166), Color(0xFF2E2409))
    else Palette(Color(0xFF7A5800), Color(0xFFFFF1CE))
}
