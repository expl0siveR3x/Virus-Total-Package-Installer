package com.vtinstaller.app.core

import android.graphics.drawable.Drawable
import java.io.File

/** A copied, hashed APK sitting in the app's private cache. */
data class LocalApk(
    val file: File,
    val displayName: String,
    val sha256: String,
    val size: Long,
)

/** Everything we can learn about an APK without installing it. */
data class ApkMeta(
    val packageName: String,
    val label: String,
    val versionName: String?,
    val versionCode: Long,
    val minSdk: Int,
    val targetSdk: Int,
    val icon: Drawable?,
    val dangerousPermissions: List<String>,
    val permissionCount: Int,
    val signerSha256: String?,
    val signerSubject: String?,
    val debuggable: Boolean,
    val installedVersionCode: Long?,
)

data class VtStats(
    val malicious: Int = 0,
    val suspicious: Int = 0,
    val undetected: Int = 0,
    val harmless: Int = 0,
    val timeout: Int = 0,
    val failure: Int = 0,
) {
    val total: Int get() = malicious + suspicious + undetected + harmless + timeout + failure
    val flagged: Int get() = malicious + suspicious
    val clean: Int get() = undetected + harmless
}

data class VtDetection(
    val engine: String,
    val category: String,
    val result: String?,
)

data class VtReport(
    val stats: VtStats,
    val detections: List<VtDetection>,
    /** Epoch millis of VirusTotal's last analysis, if it has one. */
    val lastAnalysisDate: Long?,
    val reputation: Int,
    val submittedName: String?,
    val timesSubmitted: Int,
    val typeDescription: String?,
) {
    val verdict: Verdict
        get() = when {
            stats.malicious > 0 -> Verdict.MALICIOUS
            stats.suspicious > 0 -> Verdict.SUSPICIOUS
            stats.total == 0 -> Verdict.UNKNOWN
            stats.clean > 0 -> Verdict.CLEAN
            else -> Verdict.UNKNOWN
        }
}

enum class Verdict { CLEAN, SUSPICIOUS, MALICIOUS, UNKNOWN }
