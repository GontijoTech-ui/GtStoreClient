package com.gontijotech.gtstore.client.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class GitHubReleaseInfo(
    val tagName: String,
    val releaseName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

data class UpdateCheckResult(
    val currentVersion: String,
    val latestRelease: GitHubReleaseInfo?
)

class GitHubUpdateChecker(private val context: Context) {

    companion object {
        const val GITHUB_RELEASES_API_URL =
            "https://api.github.com/repos/GontijoTech-ui/JE4/releases/latest"
        const val GITHUB_RELEASES_HTML_URL =
            "https://github.com/GontijoTech-ui/JE4/releases/latest"
        private const val USER_AGENT = "GTSTORE-Client-Android"

        fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
            val remoteParts = parseVersionParts(remoteTag)
            val currentParts = parseVersionParts(currentVersion)
            if (remoteParts.isEmpty() || currentParts.isEmpty()) return false

            val maxLen = maxOf(remoteParts.size, currentParts.size)
            for (i in 0 until maxLen) {
                val r = remoteParts.getOrElse(i) { 0 }
                val c = currentParts.getOrElse(i) { 0 }
                if (r > c) return true
                if (r < c) return false
            }
            return false
        }

        private fun parseVersionParts(raw: String): List<Int> {
            val cleaned = raw.trim()
                .removePrefix("v")
                .removePrefix("V")
                .substringBefore("-")
                .substringBefore("+")
                .trim()
            if (cleaned.isBlank()) return emptyList()
            return cleaned.split(".")
                .mapNotNull { segment ->
                    segment.takeWhile { it.isDigit() }.toIntOrNull()
                }
        }
    }

    private val apiClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    private val downloadClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    fun getInstalledVersionName(): String {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName.orEmpty().ifBlank { "1.0" }
        }.getOrDefault("1.0")
    }

    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    suspend fun checkLatestRelease(): UpdateCheckResult? = withContext(Dispatchers.IO) {
        val currentVersion = getInstalledVersionName()
        runCatching {
            val request = Request.Builder()
                .url(GITHUB_RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", USER_AGENT)
                .header("Cache-Control", "no-store")
                .get()
                .build()

            apiClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@runCatching null
                val body = response.body?.string().orEmpty().trim()
                if (body.isBlank() || !body.startsWith("{")) return@runCatching null

                val json = JSONObject(body)
                if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                    return@runCatching UpdateCheckResult(currentVersion, null)
                }

                val tagName = json.optString("tag_name").trim()
                if (tagName.isBlank() || !isNewerVersion(tagName, currentVersion)) {
                    cleanupOldUpdates()
                    return@runCatching UpdateCheckResult(currentVersion, null)
                }

                var apkUrl = ""
                var apkSize = 0L
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val assetName = asset.optString("name").trim()
                        val downloadUrl = asset.optString("browser_download_url").trim()
                        if (assetName.endsWith(".apk", ignoreCase = true) && downloadUrl.isNotBlank()) {
                            apkUrl = downloadUrl
                            apkSize = asset.optLong("size", 0L)
                            break
                        }
                    }
                }

                val htmlUrl = json.optString("html_url").trim()
                    .ifBlank { GITHUB_RELEASES_HTML_URL }
                val releaseName = json.optString("name").trim()
                    .ifBlank { "Versão $tagName" }
                val releaseNotes = json.optString("body").trim()

                UpdateCheckResult(
                    currentVersion = currentVersion,
                    latestRelease = GitHubReleaseInfo(
                        tagName = tagName,
                        releaseName = releaseName,
                        releaseNotes = releaseNotes,
                        htmlUrl = htmlUrl,
                        apkDownloadUrl = apkUrl,
                        apkSizeBytes = apkSize
                    )
                )
            }
        }.getOrNull()
    }

    suspend fun downloadApk(
        apkUrl: String,
        expectedSizeBytes: Long,
        onProgress: (Float) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val targetFile = File(updatesDir, "gtstore-update.apk")
        val partFile = File(updatesDir, "gtstore-update.apk.part")

        runCatching {
            if (partFile.exists()) partFile.delete()
            if (targetFile.exists()) targetFile.delete()

            val request = Request.Builder()
                .url(apkUrl)
                .header("Accept", "application/octet-stream")
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            downloadClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Falha HTTP ${response.code} ao baixar a atualização.")
                }
                val body = response.body
                    ?: throw IllegalStateException("Resposta vazia ao baixar o APK.")
                val totalBytes = body.contentLength().takeIf { it > 0L }
                    ?: expectedSizeBytes.takeIf { it > 0L }
                    ?: -1L

                body.byteStream().use { input ->
                    FileOutputStream(partFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var downloaded = 0L
                        var lastReportedPct = -1

                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read

                            if (totalBytes > 0L) {
                                val fraction = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                                val pct = (fraction * 100).toInt()
                                if (pct != lastReportedPct) {
                                    lastReportedPct = pct
                                    onProgress(fraction)
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (!partFile.exists() || partFile.length() <= 0L) {
                throw IllegalStateException("Arquivo APK baixado está vazio ou corrompido.")
            }

            if (!partFile.renameTo(targetFile)) {
                partFile.copyTo(targetFile, overwrite = true)
                partFile.delete()
            }
            onProgress(1f)
            targetFile
        }.onFailure {
            runCatching { partFile.delete() }
        }
    }

    private fun cleanupOldUpdates() {
        runCatching {
            val updatesDir = File(context.cacheDir, "updates")
            if (updatesDir.exists()) {
                updatesDir.listFiles()?.forEach { it.delete() }
            }
        }
    }
}
