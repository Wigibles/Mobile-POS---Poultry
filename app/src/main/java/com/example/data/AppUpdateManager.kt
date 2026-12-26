package com.example.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Downloads, SHA-256-verifies, and launches Android's system Package Installer for
 * an APK hosted in the private Supabase Storage bucket `app-releases`.
 */
class AppUpdateManager(private val context: Context) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    /** Remove old cached APKs so cacheDir doesn't accumulate installers. */
    fun cleanOldApks(keepVersionCode: Int? = null) {
        val dir = File(context.cacheDir, "updates")
        if (!dir.exists()) return
        dir.listFiles()?.forEach { file ->
            val keep = keepVersionCode != null && file.name == apkFileName(keepVersionCode)
            if (!keep) file.delete()
        }
    }

    private fun apkFileName(versionCode: Int): String = "alynpos-update-$versionCode.apk"

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun createInstallPermissionIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /**
     * Downloads the APK from [signedUrl] and verifies its SHA-256 checksum matches
     * [release.sha256]. Throws on network, HTTP, or checksum failure and deletes partial files.
     */
    suspend fun downloadAndVerify(
        signedUrl: String,
        release: AppRelease,
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.IO) {
        cleanOldApks()
        val destFile = File(updatesDir, apkFileName(release.versionCode))
        val partFile = File(updatesDir, "${apkFileName(release.versionCode)}.part")
        if (partFile.exists()) partFile.delete()

        val request = Request.Builder().url(signedUrl).build()
        val response = client.newCall(request).execute()
        response.use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Download failed (HTTP ${resp.code}).")
            }
            val body = resp.body ?: throw IllegalStateException("Empty download response.")
            val totalBytes = body.contentLength().takeIf { it > 0L } ?: release.fileSizeBytes ?: -1L
            val digest = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L

            body.byteStream().use { input ->
                FileOutputStream(partFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                    output.flush()
                }
            }

            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actualSha.equals(release.sha256.trim(), ignoreCase = true)) {
                partFile.delete()
                throw SecurityException(
                    "Downloaded APK failed SHA-256 verification. Please try again or contact the owner."
                )
            }

            if (destFile.exists()) destFile.delete()
            if (!partFile.renameTo(destFile)) {
                partFile.copyTo(destFile, overwrite = true)
                partFile.delete()
            }
            verifyApkArchive(destFile, release)
            onProgress(1f)
            destFile
        }
    }

    /**
     * Reads the downloaded APK's manifest metadata before launching the system installer.
     * Prevents update loops when a release row in Supabase declares a higher versionCode
     * than the APK file actually contains, or when the wrong app package was uploaded.
     */
    private fun verifyApkArchive(apkFile: File, expectedRelease: AppRelease? = null) {
        val archiveInfo = context.packageManager.getPackageArchiveInfo(apkFile.path, 0)
        if (archiveInfo == null) {
            apkFile.delete()
            throw IllegalStateException(
                "Downloaded file is not a valid Android APK. Please ask the owner to re-upload it."
            )
        }
        if (archiveInfo.packageName != context.packageName) {
            apkFile.delete()
            throw SecurityException(
                "Downloaded APK belongs to '${archiveInfo.packageName}', not this app. Update cancelled."
            )
        }
        val actualVersionCode = PackageInfoCompat.getLongVersionCode(archiveInfo)
        val installedVersionCode = BuildConfig.VERSION_CODE.toLong()
        if (actualVersionCode <= installedVersionCode) {
            apkFile.delete()
            throw IllegalStateException(
                "Downloaded APK (build $actualVersionCode) is not newer than the installed app " +
                    "(build $installedVersionCode). Ask the owner to replace the release in the web portal."
            )
        }
        if (expectedRelease != null && actualVersionCode != expectedRelease.versionCode.toLong()) {
            apkFile.delete()
            throw IllegalStateException(
                "Downloaded APK (build $actualVersionCode) doesn't match the published release " +
                    "(build ${expectedRelease.versionCode}). Ask the owner to re-upload the matching APK."
            )
        }
    }

    /** Launches Android's built-in Package Installer confirmation for [apkFile]. */
    fun launchInstaller(apkFile: File) {
        verifyApkArchive(apkFile)
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }
}
