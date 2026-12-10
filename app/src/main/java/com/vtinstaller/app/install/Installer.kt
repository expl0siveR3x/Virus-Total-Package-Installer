package com.vtinstaller.app.install

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.content.pm.PackageInstaller
import com.vtinstaller.app.InstallResultReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

data class InstallOutcome(val ok: Boolean, val message: String)

object Installer {
    const val ACTION_INSTALL_RESULT = "com.vtinstaller.app.INSTALL_RESULT"
    const val EXTRA_PACKAGE = "package_name"

    fun canInstallPackages(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /**
     * The path a normal app has to take: hand the APK to the system installer.
     * Android will show its own "install this app?" screen before it runs.
     */
    fun startSessionInstall(context: Context, apks: List<File>, packageName: String?) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(
            PackageInstaller.SessionParams.MODE_FULL_INSTALL,
        ).apply {
            setAppPackageName(packageName)
            setSize(apks.sumOf { it.length() })
        }

        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                apks.forEachIndexed { index, apk ->
                    val streamName = when {
                        apks.size == 1 -> "base.apk"
                        apk.name.endsWith(".apk", ignoreCase = true) -> apk.name
                        else -> "split_$index.apk"
                    }
                    session.openWrite(streamName, 0, apk.length()).use { out ->
                        apk.inputStream().use { input -> input.copyTo(out) }
                        out.flush()
                        session.fsync(out)
                    }
                }

                val callback = Intent(context, InstallResultReceiver::class.java).apply {
                    action = ACTION_INSTALL_RESULT
                    putExtra(EXTRA_PACKAGE, packageName)
                }
                val pending = android.app.PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    callback,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_MUTABLE,
                )
                session.commit(pending.intentSender)
            }
        } catch (t: Throwable) {
            runCatching { installer.abandonSession(sessionId) }
            throw t
        }
    }

    fun settingsIntent(context: Context): Intent {
        val uri = Uri.parse("package:${context.packageName}")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri)
        } else {
            Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    fun rootAvailable(): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
        val finished = process.waitFor(4, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            return@runCatching false
        }
        process.inputStream.bufferedReader().readText().contains("uid=0")
    }.getOrDefault(false)

    fun rootInstall(apks: List<File>): InstallOutcome = runCatching {
        val command = buildString {
            if (apks.size == 1) {
                append("pm install -r -t ")
            } else {
                append("pm install-multiple -r -t ")
            }
            append(apks.joinToString(" ") { shellQuote(it.absolutePath) })
        }
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        val code = process.waitFor()
        if (code == 0 && output.contains("Success", ignoreCase = true)) {
            InstallOutcome(true, "Installed")
        } else {
            val reason = output.lineSequence()
                .firstOrNull { it.contains("Failure") || it.contains("Exception", ignoreCase = true) }
                ?.trim()
                ?: "Root install failed (pm exited with $code)"
            InstallOutcome(false, reason)
        }
    }.getOrElse { InstallOutcome(false, it.message ?: "Root install failed") }

    private fun shellQuote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    suspend fun installedVersion(context: Context, packageName: String): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val info = context.packageManager.getPackageInfo(packageName, 0)
            if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
                @Suppress("DEPRECATION") info.versionCode.toLong()
            }
        }.getOrNull()
    }
}
