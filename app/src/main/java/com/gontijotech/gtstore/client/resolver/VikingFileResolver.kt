package com.gontijotech.gtstore.client.resolver

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

object VikingFileResolver {

    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val HTTP_TIMEOUT_MS = 15_000
    private const val CHECK_FILE_API = "https://vikingfile.com/api/check-file"

    private val NON_PKG_EXTENSIONS = setOf(
        "rar", "zip", "7z", "tar", "gz", "bz2", "xz", "tgz", "tbz2",
        "iso", "img", "nrg", "mds", "cue", "ccd",
        "txt", "nfo", "pdf", "doc", "docx", "rtf", "md",
        "exe", "msi", "bat", "cmd", "sh", "apk", "ipa", "dmg",
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg",
        "mp3", "wav", "flac", "ogg", "mp4", "mkv", "avi", "mov",
        "html", "htm", "url", "lnk", "torrent", "sfv", "md5", "sha1", "par2",
        "z01", "z02", "r00", "r01", "r02", "part", "tmp"
    )

    sealed class PrecheckResult {
        data class SingleFile(
            val id: String,
            val fileName: String,
            val sizeBytes: Long,
            val isPkg: Boolean
        ) : PrecheckResult()

        data class Unavailable(val reason: String) : PrecheckResult()
    }

    data class MirrorResolution(
        val resolvedUrl: String,
        val mirrorHost: String
    )

    val PROBE_VIKING_JS = """
        (function() {
            const locHost = (location.hostname || '').toLowerCase();
            if (locHost.includes('superpsx')) {
                return 'REDIRECTED_ORIGIN';
            }
            const titleLower = (document.title || '').toLowerCase();
            const bodyText = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim();
            const lower = bodyText.toLowerCase();
            if (titleLower.includes('404') ||
                lower.includes('file not found') ||
                lower.includes('has been deleted') ||
                lower.includes('file does not exist')) {
                return 'UNAVAILABLE';
            }
            const dl = document.getElementById('download-link');
            if (dl) {
                const href = (dl.getAttribute('href') || '').trim();
                const lowerHref = href.toLowerCase();
                const txt = (dl.innerText || dl.textContent || '').replace(/\s+/g, ' ').trim();
                const lowerTxt = txt.toLowerCase();
                if (href &&
                    (lowerHref.startsWith('http://') || lowerHref.startsWith('https://')) &&
                    !lowerHref.includes('/fast-download/') &&
                    !lowerHref.includes('hyperdownloadmanager')) {
                    return 'READY_URL|' + href;
                }
                if (!dl.classList.contains('hidden')) {
                    if (lowerTxt.startsWith('error')) {
                        return 'CAPTCHA_ERROR|' + txt;
                    }
                    if (lowerTxt.includes('generating download link')) {
                        return 'GENERATING';
                    }
                }
            }
            if (document.querySelector('#captcha iframe[src*="challenges.cloudflare.com"], iframe[src*="challenges.cloudflare.com"]') ||
                document.getElementById('captcha')) {
                return 'NEED_VERIFY';
            }
            return 'WAITING';
        })();
    """.trimIndent()

    fun isVikingUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url.trim()).host?.lowercase() }.getOrNull().orEmpty()
        if (host.isBlank()) return false
        return host == "vikingfile.com" ||
            host.endsWith(".vikingfile.com") ||
            host == "vik1ngf1le.online" ||
            host.endsWith(".vik1ngf1le.online") ||
            host.contains("vikingfile") ||
            host.contains("vik1ngf1le")
    }

    fun extractVikingId(url: String): String? {
        if (!isVikingUrl(url)) return null
        val segments = runCatching { Uri.parse(url.trim()).pathSegments.filter { it.isNotBlank() } }
            .getOrDefault(emptyList())
        if (segments.isEmpty()) return null
        val routePrefixes = setOf("f", "d", "download", "embed")
        val prefixIdx = segments.indexOfFirst { it.lowercase() in routePrefixes }
        if (prefixIdx >= 0 && prefixIdx + 1 < segments.size) {
            return segments[prefixIdx + 1].trim().takeIf { it.isNotBlank() }
        }
        return segments.firstOrNull {
            val lower = it.lowercase()
            lower !in routePrefixes &&
                lower != "api" &&
                lower != "fast-download"
        }?.trim()?.takeIf { it.isNotBlank() }
    }

    fun canonicalUrl(url: String): String {
        val id = extractVikingId(url)
        return if (!id.isNullOrBlank()) "https://vikingfile.com/f/$id" else url.trim()
    }

    fun hasNonPkgExtension(nameOrUrl: String?): Boolean {
        val raw = nameOrUrl?.trim().orEmpty()
        if (raw.isBlank()) return false
        val clean = raw.substringBefore('?').substringBefore('#').trim().lowercase()
        if (clean.endsWith(".pkg")) return false
        val lastSegment = clean.substringAfterLast('/')
        if (!lastSegment.contains('.')) return false
        val ext = lastSegment.substringAfterLast('.')
        return ext in NON_PKG_EXTENSIONS || Regex("^r\\d{2}$").matches(ext) || Regex("^z\\d{2}$").matches(ext)
    }

    suspend fun inspectFile(url: String): PrecheckResult? = withContext(Dispatchers.IO) {
        val id = extractVikingId(url) ?: return@withContext null

        // 1. Consulta rápida oficial via POST /api/check-file (sem precisar abrir WebView)
        val apiResult = runCatching {
            val formBody = "${URLEncoder.encode("hash[]", "UTF-8")}=${URLEncoder.encode(id, "UTF-8")}"
                .toByteArray(Charsets.UTF_8)
            val conn = (URL(CHECK_FILE_API).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Accept", "application/json")
            }
            try {
                conn.outputStream.use { it.write(formBody) }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                    val arr = JSONArray(body)
                    if (arr.length() > 0) {
                        val obj = arr.getJSONObject(0)
                        val exists = obj.optBoolean("exist", false)
                        if (!exists) {
                            return@runCatching PrecheckResult.Unavailable("arquivo removido/inexistente na origem (id=$id, exist=false)")
                        }
                        val name = obj.optString("name", "").trim()
                        val size = obj.optLong("size", 0L)
                        val isPkg = name.isBlank() || !hasNonPkgExtension(name)
                        return@runCatching PrecheckResult.SingleFile(
                            id = id,
                            fileName = name,
                            sizeBytes = size,
                            isPkg = isPkg
                        )
                    }
                }
                null
            } finally {
                conn.disconnect()
            }
        }.getOrNull()

        if (apiResult != null) return@withContext apiResult

        // 2. Fallback caso /api/check-file esteja indisponível: GET sem Referer no espelho ativo
        runCatching {
            val mirror = resolveMirrorNoRefererInternal(canonicalUrl(url))
            val conn = (URL(mirror.resolvedUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = HTTP_TIMEOUT_MS
                readTimeout = HTTP_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            }
            try {
                val code = conn.responseCode
                if (code == 404 || code == 410) {
                    return@runCatching PrecheckResult.Unavailable("arquivo não encontrado (id=$id, HTTP $code)")
                }
                if (code !in 200..299) return@runCatching null
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                val doc = Jsoup.parse(html)
                val fileName = doc.selectFirst("#filename")?.text()?.trim().orEmpty()
                    .ifBlank { doc.title().trim() }
                val lowerTitle = fileName.lowercase()
                if (lowerTitle.contains("404") ||
                    lowerTitle.contains("file not found") ||
                    html.lowercase().contains("file not found")
                ) {
                    return@runCatching PrecheckResult.Unavailable("arquivo não encontrado (id=$id, File not found)")
                }
                val isPkg = fileName.isBlank() || !hasNonPkgExtension(fileName)
                PrecheckResult.SingleFile(
                    id = id,
                    fileName = fileName,
                    sizeBytes = 0L,
                    isPkg = isPkg
                )
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun resolveMirrorNoReferer(url: String): MirrorResolution = withContext(Dispatchers.IO) {
        resolveMirrorNoRefererInternal(url)
    }

    private fun resolveMirrorNoRefererInternal(url: String): MirrorResolution {
        var current = canonicalUrl(url)
        repeat(4) {
            val nextLoc = runCatching {
                val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                }
                try {
                    val code = conn.responseCode
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (code in 300..399 && loc.isNotBlank()) {
                        val resolved = URL(URL(current), loc).toString()
                        val resolvedHost = runCatching { Uri.parse(resolved).host?.lowercase() }.getOrNull().orEmpty()
                        if (!resolvedHost.contains("superpsx")) resolved else ""
                    } else {
                        ""
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault("")
            if (nextLoc.isBlank() || nextLoc == current) return@repeat
            current = nextLoc
        }
        val host = runCatching { Uri.parse(current).host?.lowercase() }.getOrNull().orEmpty()
        return MirrorResolution(resolvedUrl = current, mirrorHost = host)
    }
}
