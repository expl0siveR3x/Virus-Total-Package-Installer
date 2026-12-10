package com.vtinstaller.app.install

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.vtinstaller.app.BuildConfig
import com.vtinstaller.app.IUserService
import com.vtinstaller.app.UserService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.File

/**
 * Optional silent installs through Shizuku (https://shizuku.rikka.app).
 *
 * Shizuku gives apps a shell-level binder after a one-time wireless-debugging
 * pairing, which is what lets us run `pm install` without Android's confirm
 * dialog — no root required.
 */
object ShizukuSupport {
    const val MANAGER_PACKAGE = "moe.shizuku.privileged.api"
    private const val PERMISSION_REQUEST_CODE = 4201
    private const val SERVICE_VERSION = 1

    data class Status(
        val installed: Boolean = false,
        val running: Boolean = false,
        val granted: Boolean = false,
    ) {
        val ready: Boolean get() = running && granted
    }

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private var appContext: Context? = null
    private val lock = java.lang.Object()
    private var service: IUserService? = null

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            synchronized(lock) {
                service = binder?.let { IUserService.Stub.asInterface(it) }
                lock.notifyAll()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            synchronized(lock) {
                service = null
                lock.notifyAll()
            }
        }
    }

    fun initialize(context: Context) {
        appContext = context.applicationContext
        runCatching {
            Shizuku.addBinderReceivedListenerSticky { refresh() }
            Shizuku.addBinderDeadListener { refresh() }
            Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        }
        refresh()
    }

    fun refresh() {
        val context = appContext ?: return
        val installed = runCatching {
            context.packageManager.getPackageInfo(MANAGER_PACKAGE, 0)
            true
        }.getOrDefault(false)
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        _status.value = Status(installed, running, granted)
    }

    fun requestPermission() {
        runCatching { Shizuku.requestPermission(PERMISSION_REQUEST_CODE) }
    }

    fun openManager(context: Context) {
        runCatching {
            val intent = context.packageManager.getLaunchIntentForPackage(MANAGER_PACKAGE)
                ?: return@runCatching
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    suspend fun install(context: Context, apks: List<File>): InstallOutcome = withContext(Dispatchers.IO) {
        if (!_status.value.ready) {
            return@withContext InstallOutcome(false, "Shizuku isn't running or permission wasn't granted.")
        }
        val userService = obtainService(context)
            ?: return@withContext InstallOutcome(false, "Could not start the Shizuku helper service.")

        val command = if (apks.size == 1) {
            arrayOf("/system/bin/pm", "install", "-r", "-t", apks[0].absolutePath)
        } else {
            arrayOf("/system/bin/pm", "install-multiple", "-r", "-t") +
                apks.map { it.absolutePath }
        }

        val raw = runCatching { userService.exec(command) }.getOrElse {
            return@withContext InstallOutcome(false, it.message ?: "Shizuku call failed.")
        }
        parsePmOutput(raw)
    }

    private fun obtainService(context: Context): IUserService? {
        synchronized(lock) {
            service?.let { return it }
        }
        val args = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, UserService::class.java.name),
        )
            .daemon(false)
            .processNameSuffix("installer")
            .version(SERVICE_VERSION)
            .debuggable(BuildConfig.DEBUG)

        if (!runCatching { Shizuku.bindUserService(args, connection) }.isSuccess) return null

        synchronized(lock) {
            val deadline = System.currentTimeMillis() + 10_000
            while (service == null) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                runCatching { lock.wait(remaining.coerceAtMost(250)) }
            }
            return service
        }
    }

    private fun parsePmOutput(raw: String): InstallOutcome {
        val exit = Regex("exit:(-?\\d+)").find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: -1
        val text = raw.replace(Regex("^exit:-?\\d+\\n?"), "").trim()
        return if (exit == 0 && text.contains("Success", ignoreCase = true)) {
            InstallOutcome(true, "Installed")
        } else {
            val reason = text.lineSequence()
                .firstOrNull { it.contains("Failure") || it.contains("Exception", ignoreCase = true) }
                ?.trim()
                ?: text.lines().firstOrNull().orEmpty()
            InstallOutcome(false, reason.ifBlank { "Install failed (pm exited with $exit)" })
        }
    }
}
