package com.vtinstaller.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.vtinstaller.app.install.InstallEvent
import com.vtinstaller.app.install.InstallEvents
import com.vtinstaller.app.install.Installer

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Installer.ACTION_INSTALL_RESULT) return

        val status = intent.getIntExtra(
            android.content.pm.PackageInstaller.EXTRA_STATUS,
            android.content.pm.PackageInstaller.STATUS_FAILURE,
        )

        if (status == android.content.pm.PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(confirm) }
            }
            return
        }

        val packageName = intent.getStringExtra(Installer.EXTRA_PACKAGE)
        val event = if (status == android.content.pm.PackageInstaller.STATUS_SUCCESS) {
            InstallEvent(true, "Installed${packageName?.let { " $it" } ?: ""}")
        } else {
            val message = intent.getStringExtra(android.content.pm.PackageInstaller.EXTRA_STATUS_MESSAGE)
            InstallEvent(false, "Install failed: ${friendly(status, message)}")
        }

        InstallEvents.emit(event)
        if (!InstallEvents.hasSubscribers) {
            Toast.makeText(context, event.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun friendly(status: Int, message: String?): String = when (status) {
        android.content.pm.PackageInstaller.STATUS_FAILURE_ABORTED -> "aborted"
        android.content.pm.PackageInstaller.STATUS_FAILURE_BLOCKED -> "blocked by the device"
        android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT -> "it conflicts with the installed version"
        android.content.pm.PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "it isn't compatible with this Android version"
        android.content.pm.PackageInstaller.STATUS_FAILURE_INVALID -> "the APK is invalid"
        android.content.pm.PackageInstaller.STATUS_FAILURE_STORAGE -> "there isn't enough storage"
        else -> message ?: "unknown error"
    }
}
