package com.vtinstaller.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.vtinstaller.app.core.Prefs
import com.vtinstaller.app.core.ScanCache
import com.vtinstaller.app.core.Settings
import com.vtinstaller.app.install.ShizukuSupport

@Composable
fun SettingsScreen(
    settings: Settings,
    shizuku: ShizukuSupport.Status,
    onSave: (Settings) -> Unit,
    onTestKey: (String, (Boolean, String) -> Unit) -> Unit,
    onClearCache: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var key by remember(settings.apiKey) { mutableStateOf(settings.apiKey) }
    var showKey by remember { mutableStateOf(false) }
    var autoUpload by remember(settings.autoUpload) { mutableStateOf(settings.autoUpload) }
    var autoInstall by remember(settings.autoInstallWhenClean) { mutableStateOf(settings.autoInstallWhenClean) }
    var method by remember(settings.installMethod) { mutableStateOf(settings.installMethod) }
    var testing by remember { mutableStateOf(false) }
    var testMessage by remember { mutableStateOf<String?>(null) }
    var testOk by remember { mutableStateOf(false) }
    var cacheSize by remember { mutableStateOf(ScanCache.sizeBytes(context)) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SectionTitle("VirusTotal")

        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            label = { Text("API key") },
            singleLine = true,
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
                TextButton(onClick = { showKey = !showKey }) {
                    Text(if (showKey) "Hide" else "Show", style = MaterialTheme.typography.labelSmall)
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    onSave(settings.copy(apiKey = key))
                    testMessage = "Key saved."
                    testOk = true
                },
            ) { Text("Save key") }
            OutlinedButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    testMessage = null
                    onTestKey(key) { ok, message ->
                        testing = false
                        testOk = ok
                        testMessage = message
                    }
                },
            ) { Text(if (testing) "Testing…" else "Test key") }
        }

        testMessage?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = if (testOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }

        Text(
            "Get a free key at virustotal.com → your profile → API key. " +
                "The free tier allows 4 lookups a minute and 500 a day.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Upload unknown APKs automatically")
                Text(
                    "Off by default: you're asked before anything is uploaded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = autoUpload,
                onCheckedChange = {
                    autoUpload = it
                    onSave(settings.copy(autoUpload = it))
                },
            )
        }
        Text(
            "Uploaded files are stored by VirusTotal and shared with their partners. " +
                "Lookups by hash never upload anything.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("How it installs")

        Column(Modifier.selectableGroup()) {
            MethodRow(
                label = "Automatic",
                detail = "Shizuku if ready, otherwise root, otherwise the Android dialog.",
                selected = method == Prefs.METHOD_AUTO,
                onSelect = {
                    method = Prefs.METHOD_AUTO
                    onSave(settings.copy(installMethod = Prefs.METHOD_AUTO))
                },
            )
            MethodRow(
                label = "Android installer",
                detail = "No setup. Android always shows one confirmation.",
                selected = method == Prefs.METHOD_SYSTEM,
                onSelect = {
                    method = Prefs.METHOD_SYSTEM
                    onSave(settings.copy(installMethod = Prefs.METHOD_SYSTEM))
                },
            )
            MethodRow(
                label = "Shizuku",
                detail = "Silent install, no dialog. Needs the Shizuku app.",
                selected = method == Prefs.METHOD_SHIZUKU,
                onSelect = {
                    method = Prefs.METHOD_SHIZUKU
                    onSave(settings.copy(installMethod = Prefs.METHOD_SHIZUKU))
                },
            )
            MethodRow(
                label = "Root",
                detail = "Silent install through su. Only on rooted devices.",
                selected = method == Prefs.METHOD_ROOT,
                onSelect = {
                    method = Prefs.METHOD_ROOT
                    onSave(settings.copy(installMethod = Prefs.METHOD_ROOT))
                },
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Install automatically when the scan is clean")
                Text(
                    "Skips the Install tap on this screen. Android's own confirmation still appears " +
                        "unless Shizuku or root is used.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = autoInstall,
                onCheckedChange = {
                    autoInstall = it
                    onSave(settings.copy(autoInstallWhenClean = it))
                },
            )
        }

        val statusText = when {
            !shizuku.installed -> "Not installed"
            !shizuku.running -> "Not running"
            !shizuku.granted -> "Permission needed"
            else -> "Ready"
        }
        val statusColor = when {
            shizuku.ready -> MaterialTheme.colorScheme.primary
            !shizuku.installed -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.error
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Shizuku", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.weight(1f))
                    Text(statusText, style = MaterialTheme.typography.labelMedium, color = statusColor)
                }
                Text(
                    "Shizuku grants shell-level rights through wireless debugging — no root. " +
                        "Start it once, grant this app permission, and installs become silent.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (shizuku.installed && shizuku.running && !shizuku.granted) {
                        Button(onClick = onRequestShizuku) { Text("Grant permission") }
                    }
                    if (shizuku.installed) {
                        TextButton(onClick = onOpenShizuku) { Text("Open Shizuku") }
                    }
                    if (!shizuku.installed) {
                        Text(
                            "Install Shizuku from the Play Store or GitHub first.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Text(
            "Root is detected automatically when an install starts.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("Storage")

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Cached scan reports")
                Text(
                    "Repeat installs of the same file are instant and don't use up the API limit.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(formatBytes(cacheSize), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton(
            onClick = {
                onClearCache()
                cacheSize = 0
            },
        ) { Text("Clear cache") }

        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        SectionTitle("About")
        Text(
            "VT Installer 1.0",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            "Scans come from the public VirusTotal API. A clean result means no engine has flagged " +
                "the file — it is not a guarantee. Installers are a common way to spread malware, " +
                "so stay sceptical of APKs from outside your usual sources.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.padding(bottom = 16.dp))
    }
}

@Composable
private fun MethodRow(
    label: String,
    detail: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
