package com.offpolice.eporner.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.offpolice.eporner.model.GitHubAsset
import com.offpolice.eporner.model.GitHubRelease
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

sealed class UpdateCheckResult {
    data object NoRepoConfigured : UpdateCheckResult()
    data class UpToDate(val currentVersion: String) : UpdateCheckResult()
    data class UpdateAvailable(
        val release: GitHubRelease,
        val displayVersion: String,
        val apkAsset: GitHubAsset?
    ) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

data class ParsedVersion(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String?
) : Comparable<ParsedVersion> {
    override fun compareTo(other: ParsedVersion): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        return when {
            preRelease == null && other.preRelease == null -> 0
            preRelease == null -> 1
            other.preRelease == null -> -1
            else -> preRelease.compareTo(other.preRelease, ignoreCase = true)
        }
    }
}

object AppUpdateManager {

    private val moshi: Moshi by lazy {
        Moshi.Builder()
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun formatDisplayVersion(rawVersion: String): String {
        val cleaned = rawVersion.trim().removePrefix("v").removePrefix("V").trim()
        return if (cleaned.isEmpty()) "v1.0.0" else "v$cleaned"
    }

    fun parseVersion(rawVersion: String): ParsedVersion {
        val cleaned = rawVersion.trim().removePrefix("v").removePrefix("V").trim()
        val dashIndex = cleaned.indexOf('-')
        val numericPart = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
        val preRelease = if (dashIndex >= 0) cleaned.substring(dashIndex + 1).takeIf { it.isNotBlank() } else null

        val parts = numericPart.split(".")
        val major = parts.getOrNull(0)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val minor = parts.getOrNull(1)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        val patch = parts.getOrNull(2)?.filter { it.isDigit() }?.toIntOrNull() ?: 0
        return ParsedVersion(major, minor, patch, preRelease)
    }

    fun isNewerVersion(remoteTag: String, currentVersionName: String): Boolean {
        if (remoteTag.isBlank()) return false
        return parseVersion(remoteTag) > parseVersion(currentVersionName)
    }

    fun selectApkAsset(release: GitHubRelease): GitHubAsset? {
        val apkAssets = release.assets.filter {
            it.name.endsWith(".apk", ignoreCase = true) && it.browserDownloadUrl.isNotBlank()
        }
        if (apkAssets.isEmpty()) return null
        val nonDebugAssets = apkAssets.filter { !it.name.contains("debug", ignoreCase = true) }
        return nonDebugAssets.firstOrNull {
            it.name.contains("release", ignoreCase = true) ||
                it.name.contains("eporner", ignoreCase = true)
        } ?: nonDebugAssets.firstOrNull() ?: apkAssets.first()
    }

    suspend fun checkForUpdate(
        githubRepo: String,
        currentVersionName: String
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val normalizedRepo = githubRepo.trim().removePrefix("https://github.com/").trim('/')
        if (normalizedRepo.isBlank() || !normalizedRepo.contains("/")) {
            return@withContext UpdateCheckResult.NoRepoConfigured
        }

        val apiUrl = "https://api.github.com/repos/$normalizedRepo/releases/latest"
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "EPORNER-Android/$currentVersionName")
            .get()
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@withContext UpdateCheckResult.UpToDate(formatDisplayVersion(currentVersionName))
                }
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("HTTP ${response.code}")
                }
                val body = response.body?.string().orEmpty()
                if (body.isBlank()) {
                    return@withContext UpdateCheckResult.Error("Empty response")
                }

                val adapter = moshi.adapter(GitHubRelease::class.java)
                val release = adapter.fromJson(body)
                    ?: return@withContext UpdateCheckResult.Error("Invalid release JSON")

                if (release.draft) {
                    return@withContext UpdateCheckResult.UpToDate(formatDisplayVersion(currentVersionName))
                }

                val remoteTag = release.tagName.ifBlank { release.name.orEmpty() }
                if (isNewerVersion(remoteTag, currentVersionName)) {
                    UpdateCheckResult.UpdateAvailable(
                        release = release,
                        displayVersion = formatDisplayVersion(remoteTag),
                        apkAsset = selectApkAsset(release)
                    )
                } else {
                    UpdateCheckResult.UpToDate(formatDisplayVersion(currentVersionName))
                }
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "Network error")
        }
    }

    suspend fun downloadApk(
        context: Context,
        asset: GitHubAsset,
        onProgress: (downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        try {
            val updatesDir = File(context.cacheDir, "updates").apply {
                if (!exists()) mkdirs()
            }
            updatesDir.listFiles()?.forEach { old ->
                if (old.isFile) old.delete()
            }

            val safeName = asset.name.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .ifBlank { "eporner-update.apk" }
            val targetFile = File(updatesDir, safeName)
            val tempFile = File(updatesDir, "$safeName.part")
            if (tempFile.exists()) tempFile.delete()

            val request = Request.Builder()
                .url(asset.browserDownloadUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", "EPORNER-Android")
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IllegalStateException("HTTP ${response.code}"))
                }
                val responseBody = response.body
                    ?: return@withContext Result.failure(IllegalStateException("Empty body"))

                val totalBytes = if (responseBody.contentLength() > 0L) {
                    responseBody.contentLength()
                } else {
                    asset.size
                }

                var downloadedBytes = 0L
                var lastReportedPercent = -1

                responseBody.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloadedBytes += read

                            val percent = if (totalBytes > 0L) {
                                ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                            } else {
                                -1
                            }
                            if (percent != lastReportedPercent || downloadedBytes == totalBytes) {
                                lastReportedPercent = percent
                                onProgress(downloadedBytes, totalBytes, percent)
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            Result.success(targetFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun buildUnknownSourcesSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            )
        } else {
            Intent(Settings.ACTION_SECURITY_SETTINGS)
        }
    }

    fun buildInstallApkIntent(context: Context, apkFile: File): Intent {
        val apkUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
    }

    fun sanitizeReleaseNotes(rawBody: String?): String {
        if (rawBody.isNullOrBlank()) return ""
        val lines = rawBody.lines()
            .mapNotNull { line ->
                val trimmed = line.trim()
                if (trimmed.contains("Full Changelog", ignoreCase = true)) {
                    return@mapNotNull null
                }
                var cleaned = trimmed
                    .replace(Regex("\\[([^\\]]+)]\\(https?://[^)]+\\)"), "$1")
                    .replace(Regex("\\s+in\\s+https?://\\S+"), "")
                    .replace(Regex("https?://\\S+"), "")
                    .replace("**", "")
                    .trim()
                if (cleaned == "*" || cleaned == "-") {
                    return@mapNotNull null
                }
                cleaned
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return lines
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
