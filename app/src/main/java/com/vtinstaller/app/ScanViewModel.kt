package com.vtinstaller.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.vtinstaller.app.core.ApkMeta
import com.vtinstaller.app.core.ApkReader
import com.vtinstaller.app.core.LocalApk
import com.vtinstaller.app.core.Prefs
import com.vtinstaller.app.core.ScanCache
import com.vtinstaller.app.core.Settings
import com.vtinstaller.app.core.Verdict
import com.vtinstaller.app.core.VtClient
import com.vtinstaller.app.core.VtException
import com.vtinstaller.app.core.VtReport
import com.vtinstaller.app.install.Installer
import com.vtinstaller.app.install.ShizukuSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class Stage { PICK, READING, SCANNING, UPLOADING, INSTALLING, RESULT }

data class ScanUi(
    val stage: Stage = Stage.PICK,
    val apk: LocalApk? = null,
    val splits: List<LocalApk> = emptyList(),
    val meta: ApkMeta? = null,
    val report: VtReport? = null,
    val verdict: Verdict = Verdict.UNKNOWN,
    val unknownFile: Boolean = false,
    val apiKeyMissing: Boolean = false,
    val uploadProgress: Float? = null,
    val fileError: String? = null,
    val scanError: String? = null,
    val usedCache: Boolean = false,
    val needsInstallPermission: Boolean = false,
    val snackbar: String? = null,
    val snackbarIsError: Boolean = false,
    val installHint: String = "",
) {
    val busy: Boolean
        get() = stage == Stage.READING || stage == Stage.SCANNING ||
            stage == Stage.UPLOADING || stage == Stage.INSTALLING
}

class ScanViewModel(app: Application) : AndroidViewModel(app) {

    private val _ui = MutableStateFlow(ScanUi())
    val ui: StateFlow<ScanUi> = _ui.asStateFlow()

    private val _settings = MutableStateFlow(Settings.load(app))
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    private var work: Job? = null
    private var pendingInstallAfterPermission = false

    init {
        viewModelScope.launch {
            ShizukuSupport.status.collect { refreshInstallHint() }
        }
        refreshInstallHint()
    }

    fun load(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val context = getApplication<Application>()
        work?.cancel()
        _ui.value = ScanUi(stage = Stage.READING)
        refreshInstallHint()
        work = viewModelScope.launch {
            try {
                val imported = ApkReader.import(context, uris)
                if (imported.isEmpty()) throw IOException("No APK was provided")
                val base = imported.maxByOrNull { it.size } ?: imported.first()
                val meta = withContext(Dispatchers.IO) { ApkReader.meta(context, base) }
                    ?: throw IOException("This file doesn't contain an Android app manifest.")

                _ui.update { it.copy(apk = base, splits = imported, meta = meta) }

                val cached = withContext(Dispatchers.IO) { ScanCache.get(context, base.sha256) }
                if (cached != null) {
                    applyReport(cached.report, fromCache = true)
                } else {
                    _ui.update { it.copy(stage = Stage.SCANNING) }
                    fetchReport(base)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _ui.update {
                    it.copy(stage = Stage.RESULT, fileError = t.message ?: "Could not read this file")
                }
            }
        }
    }

    fun retryScan() {
        val apk = _ui.value.apk ?: return
        work?.cancel()
        work = viewModelScope.launch {
            _ui.update {
                it.copy(
                    stage = Stage.SCANNING,
                    unknownFile = false,
                    scanError = null,
                    fileError = null,
                    apiKeyMissing = false,
                )
            }
            fetchReport(apk)
        }
    }

    private suspend fun fetchReport(apk: LocalApk) {
        val context = getApplication<Application>()
        val key = _settings.value.apiKey
        if (key.isBlank()) {
            _ui.update { it.copy(stage = Stage.RESULT, apiKeyMissing = true, verdict = Verdict.UNKNOWN) }
            return
        }

        _ui.update { it.copy(stage = Stage.SCANNING, scanError = null) }
        try {
            val report = VtClient(key).lookup(apk.sha256)
            if (report == null) {
                _ui.update {
                    it.copy(
                        stage = Stage.RESULT,
                        unknownFile = true,
                        verdict = Verdict.UNKNOWN,
                        report = null,
                    )
                }
                if (_settings.value.autoUpload) uploadNow()
            } else {
                withContext(Dispatchers.IO) { ScanCache.put(context, apk.sha256, report) }
                applyReport(report, fromCache = false)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: VtException) {
            val message = when (e.httpCode) {
                401, 403 -> "VirusTotal rejected the API key. Check it in Settings."
                429 -> "The free-tier limit is used up. Try again in ${e.retryAfterSeconds.coerceAtLeast(30)} seconds."
                else -> e.message ?: "VirusTotal lookup failed"
            }
            _ui.update {
                it.copy(
                    stage = Stage.RESULT,
                    scanError = message,
                    apiKeyMissing = e.httpCode == 401 || e.httpCode == 403,
                )
            }
        } catch (e: Exception) {
            _ui.update {
                it.copy(
                    stage = Stage.RESULT,
                    scanError = "Couldn't reach VirusTotal: ${e.message ?: "network error"}",
                )
            }
        }
    }

    fun uploadNow() {
        val context = getApplication<Application>()
        val apk = _ui.value.apk ?: return
        if (_ui.value.stage == Stage.UPLOADING) return
        val key = _settings.value.apiKey
        if (key.isBlank()) {
            _ui.update { it.copy(apiKeyMissing = true, stage = Stage.RESULT) }
            return
        }

        work?.cancel()
        work = viewModelScope.launch {
            _ui.update {
                it.copy(stage = Stage.UPLOADING, uploadProgress = 0f, scanError = null, unknownFile = false)
            }
            try {
                val analysisId = VtClient(key).upload(apk.file) { progress ->
                    _ui.update { it.copy(uploadProgress = progress) }
                }
                _ui.update { it.copy(uploadProgress = null) }

                val client = VtClient(key)
                var attempts = 0
                var report: VtReport? = null
                var completedWithoutReport = false
                while (attempts < 20 && report == null && !completedWithoutReport) {
                    attempts++
                    delay(if (attempts == 1) 8_000L else 15_000L)
                    try {
                        val analysis = client.analysis(analysisId)
                        if (analysis.completed) {
                            report = client.lookup(apk.sha256)
                            if (report == null) {
                                delay(3_000L)
                                report = client.lookup(apk.sha256)
                            }
                            if (report == null) completedWithoutReport = true
                        }
                    } catch (e: VtException) {
                        if (e.httpCode == 429) {
                            delay(e.retryAfterSeconds.coerceAtLeast(20) * 1000L)
                        } else {
                            throw e
                        }
                    }
                }

                val result = report
                if (result != null) {
                    withContext(Dispatchers.IO) { ScanCache.put(context, apk.sha256, result) }
                    applyReport(result, fromCache = false)
                } else {
                    _ui.update {
                        it.copy(
                            stage = Stage.RESULT,
                            unknownFile = true,
                            scanError = "VirusTotal is still analysing the file. Tap “Check again” in a minute.",
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: VtException) {
                _ui.update {
                    it.copy(stage = Stage.RESULT, unknownFile = true, scanError = e.message, uploadProgress = null)
                }
            } catch (e: Exception) {
                _ui.update {
                    it.copy(
                        stage = Stage.RESULT,
                        unknownFile = true,
                        scanError = "Upload failed: ${e.message ?: "network error"}",
                        uploadProgress = null,
                    )
                }
            }
        }
    }

    fun installNow() {
        val context = getApplication<Application>()
        val state = _ui.value
        val apks = state.splits.ifEmpty { listOfNotNull(state.apk) }
        if (apks.isEmpty() || state.busy) return
        val files = apks.map { it.file }
        val packageName = state.meta?.packageName

        viewModelScope.launch {
            when (val method = resolveInstallMethod()) {
                Prefs.METHOD_SHIZUKU -> {
                    if (!ShizukuSupport.status.value.ready) {
                        _ui.update {
                            it.copy(snackbar = "Shizuku isn't ready — open Settings and grant it permission.", snackbarIsError = true)
                        }
                        return@launch
                    }
                    _ui.update { it.copy(stage = Stage.INSTALLING) }
                    val outcome = ShizukuSupport.install(context, files)
                    _ui.update {
                        it.copy(stage = Stage.RESULT, snackbar = outcome.message, snackbarIsError = !outcome.ok)
                    }
                }

                Prefs.METHOD_ROOT -> {
                    _ui.update { it.copy(stage = Stage.INSTALLING) }
                    val outcome = withContext(Dispatchers.IO) { Installer.rootInstall(files) }
                    _ui.update {
                        it.copy(stage = Stage.RESULT, snackbar = outcome.message, snackbarIsError = !outcome.ok)
                    }
                }

                else -> {
                    if (!Installer.canInstallPackages(context)) {
                        pendingInstallAfterPermission = true
                        _ui.update { it.copy(needsInstallPermission = true) }
                        return@launch
                    }
                    runCatching { Installer.startSessionInstall(context, files, packageName) }
                        .onSuccess {
                            _ui.update {
                                it.copy(snackbar = "Confirm the install in the Android dialog", snackbarIsError = false)
                            }
                        }
                        .onFailure { error ->
                            _ui.update {
                                it.copy(
                                    snackbar = "Could not start the installer: ${error.message ?: "unknown error"}",
                                    snackbarIsError = true,
                                )
                            }
                        }
                }
            }
        }
    }

    private suspend fun resolveInstallMethod(): String {
        val configured = _settings.value.installMethod
        if (configured != Prefs.METHOD_AUTO) return configured
        if (ShizukuSupport.status.value.ready) return Prefs.METHOD_SHIZUKU
        val hasRoot = withContext(Dispatchers.IO) { Installer.rootAvailable() }
        return if (hasRoot) Prefs.METHOD_ROOT else Prefs.METHOD_SYSTEM
    }

    fun onReturnedFromSettings() {
        ShizukuSupport.refresh()
        _ui.update { it.copy(needsInstallPermission = false) }
        if (pendingInstallAfterPermission) {
            pendingInstallAfterPermission = false
            if (Installer.canInstallPackages(getApplication())) installNow()
        }
        refreshInstallHint()
    }

    fun saveSettings(settings: Settings) {
        settings.save(getApplication())
        _settings.value = settings
        refreshInstallHint()
    }

    fun testKey(key: String, onResult: (Boolean, String) -> Unit) {
        if (key.isBlank()) {
            onResult(false, "Enter an API key first.")
            return
        }
        viewModelScope.launch {
            runCatching { VtClient(key.trim()).testKey() }
                .onSuccess {
                    Prefs.setLastTestOk(getApplication(), true)
                    onResult(true, "The key works — VirusTotal answered.")
                }
                .onFailure {
                    Prefs.setLastTestOk(getApplication(), false)
                    onResult(false, it.message ?: "The key test failed.")
                }
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            val context = getApplication<Application>()
            withContext(Dispatchers.IO) {
                ScanCache.clear(context)
                ApkReader.clearCache(context)
            }
            _ui.update { it.copy(snackbar = "Cache cleared", snackbarIsError = false) }
        }
    }

    fun clearFile() {
        work?.cancel()
        _ui.value = ScanUi()
        refreshInstallHint()
    }

    fun consumeSnackbar() = _ui.update { it.copy(snackbar = null) }

    fun consumeInstallPermission() = _ui.update { it.copy(needsInstallPermission = false) }

    private fun applyReport(report: VtReport, fromCache: Boolean) {
        _ui.update {
            it.copy(
                stage = Stage.RESULT,
                report = report,
                verdict = report.verdict,
                unknownFile = false,
                apiKeyMissing = false,
                fileError = null,
                scanError = null,
                uploadProgress = null,
                usedCache = fromCache,
            )
        }
        if (_settings.value.autoInstallWhenClean && report.verdict == Verdict.CLEAN) {
            installNow()
        }
    }

    private fun refreshInstallHint() {
        val method = _settings.value.installMethod
        val shizuku = ShizukuSupport.status.value
        val hint = when (method) {
            Prefs.METHOD_SYSTEM -> "Android will ask you to confirm the install"
            Prefs.METHOD_SHIZUKU ->
                if (shizuku.ready) "Silent install through Shizuku"
                else "Shizuku isn't ready — set it up in Settings"
            Prefs.METHOD_ROOT -> "Silent install through root"
            else ->
                if (shizuku.ready) "Automatic: silent install through Shizuku"
                else "Automatic: Android asks to confirm (root is used if available)"
        }
        _ui.update { it.copy(installHint = hint) }
    }
}
