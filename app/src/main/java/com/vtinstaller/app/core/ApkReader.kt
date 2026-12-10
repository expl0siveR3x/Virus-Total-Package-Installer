package com.vtinstaller.app.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

object ApkReader {
    private const val MAX_BYTES = 700L * 1024 * 1024
    private const val STALE_AFTER_MS = 12L * 60 * 60 * 1000

    /**
     * Copies the incoming URIs into our cache (content URIs are often only valid for a
     * moment) and computes the SHA-256 while streaming. Old copies are swept out.
     */
    suspend fun import(context: Context, uris: List<Uri>): List<LocalApk> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) throw IOException("No file was handed to the installer")
        val dir = File(context.cacheDir, "apks").apply { mkdirs() }
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { f ->
            if (f.name.startsWith("in-") && now - f.lastModified() > 30 * 60 * 1000) f.delete()
            if (f.name.endsWith(".apk") && now - f.lastModified() > STALE_AFTER_MS) f.delete()
        }
        uris.mapIndexed { index, uri -> copyOne(context, uri, index, dir) }
    }

    private fun copyOne(context: Context, uri: Uri, index: Int, dir: File): LocalApk {
        val displayName = queryDisplayName(context, uri)
            ?: uri.lastPathSegment?.substringAfterLast('/')
            ?: "package-$index.apk"

        val tmp = File(dir, "in-${System.nanoTime()}-$index.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IOException("The file provider did not give us access to $displayName")
            input.use { raw ->
                val buffer = ByteArray(256 * 1024)
                tmp.outputStream().use { out ->
                    while (true) {
                        val n = raw.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("This file is too large to scan")
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            }
        } catch (t: Throwable) {
            tmp.delete()
            throw t
        }

        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        val target = File(dir, "$sha.apk")
        if (target.exists() && target.length() == total) {
            tmp.delete()
        } else {
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
        return LocalApk(target, displayName, sha, total)
    }

    fun clearCache(context: Context) {
        File(context.cacheDir, "apks").deleteRecursively()
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Reads package metadata straight out of the APK archive, without installing it. */
    fun meta(context: Context, apk: LocalApk): ApkMeta? {
        val pm = context.packageManager
        val flags = PackageManager.GET_PERMISSIONS or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else 0

        val info: PackageInfo = pm.getPackageArchiveInfo(apk.file.absolutePath, flags) ?: return null
        val app = info.applicationInfo ?: return null
        app.sourceDir = apk.file.absolutePath
        app.publicSourceDir = apk.file.absolutePath

        val label = runCatching { app.loadLabel(pm).toString() }
            .getOrDefault(info.packageName ?: apk.displayName)
        val icon: Drawable? = runCatching { app.loadIcon(pm) }.getOrNull()

        val requested = info.requestedPermissions ?: emptyArray()
        val dangerous = requested.filter { permission ->
            runCatching {
                (pm.getPermissionInfo(permission, 0).protectionLevel and PermissionInfo.PROTECTION_DANGEROUS) != 0
            }.getOrDefault(false)
        }

        val signatures: Array<android.content.pm.Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners
        } else {
            @Suppress("DEPRECATION")
            info.signatures
        }
        val certBytes = signatures?.firstOrNull()?.toByteArray()
        val signerSha = certBytes?.let {
            MessageDigest.getInstance("SHA-256").digest(it).joinToString("") { b -> "%02x".format(b) }
        }
        val signerSubject = certBytes?.let {
            runCatching {
                (CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(it)) as X509Certificate).subjectDN.name
            }.getOrNull()
        }

        val installed = runCatching {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(info.packageName ?: "", 0).let {
                if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
            }
        }.getOrNull()

        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else {
            @Suppress("DEPRECATION") info.versionCode.toLong()
        }

        return ApkMeta(
            packageName = info.packageName ?: "unknown",
            label = label,
            versionName = info.versionName,
            versionCode = versionCode,
            minSdk = app.minSdkVersion,
            targetSdk = app.targetSdkVersion,
            icon = icon,
            dangerousPermissions = dangerous,
            permissionCount = requested.size,
            signerSha256 = signerSha,
            signerSubject = signerSubject,
            debuggable = (app.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0,
            installedVersionCode = installed,
        )
    }
}
