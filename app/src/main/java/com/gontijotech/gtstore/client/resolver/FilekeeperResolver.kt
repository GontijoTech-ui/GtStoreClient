package com.gontijotech.gtstore.client.resolver

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.LinkedHashMap
import java.util.LinkedHashSet

object FilekeeperResolver {

    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val HTTP_TIMEOUT_MS = 18_000
    private const val MAX_FOLDER_PAGES = 20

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

    data class FolderFileEntry(
        val id: String,
        val fileName: String,
        val url: String,
        val sizeText: String,
        val isPkg: Boolean
    )

    sealed class PrecheckResult {
        data class SingleFile(
            val id: String,
            val fileName: String,
            val isPkg: Boolean,
            val hasPassword: Boolean,
            val hasCaptcha: Boolean,
            val countdownSeconds: Int
        ) : PrecheckResult()

        data class Folder(
            val folderId: String,
            val folderTitle: String,
            val totalFiles: Int,
            val pkgEntries: List<FolderFileEntry>,
            val skippedNonPkgCount: Int
        ) : PrecheckResult()

        data class Unavailable(val reason: String) : PrecheckResult()
    }

    sealed class DirectResolveResult {
        data class Success(
            val directUrl: String,
            val fileName: String
        ) : DirectResolveResult()

        data class NonPkg(val fileName: String) : DirectResolveResult()
        data class Unavailable(val reason: String) : DirectResolveResult()
        data class NeedsWebView(val reason: String) : DirectResolveResult()
    }

    private data class HttpPageResponse(
        val code: Int,
        val finalUrl: String,
        val body: String,
        val cookies: LinkedHashMap<String, String>
    )

    private data class CountdownMeta(
        val fileName: String,
        val countdownSeconds: Int,
        val code: String,
        val referer: String,
        val rand: String,
        val method: String,
        val hasPassword: Boolean,
        val hasCaptcha: Boolean
    )

    fun isFilekeeperUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url.trim()).host?.lowercase() }.getOrNull().orEmpty()
        return host == "filekeeper.net" || host.endsWith(".filekeeper.net")
    }

    fun isFilekeeperFolderUrl(url: String): Boolean {
        if (!isFilekeeperUrl(url)) return false
        val segments = runCatching { Uri.parse(url.trim()).pathSegments.filter { it.isNotBlank() } }
            .getOrDefault(emptyList())
        return segments.size >= 2 && segments[0].equals("f", ignoreCase = true)
    }

    fun extractFilekeeperId(url: String): String? {
        if (!isFilekeeperUrl(url)) return null
        val segments = runCatching { Uri.parse(url.trim()).pathSegments.filter { it.isNotBlank() } }
            .getOrDefault(emptyList())
        if (segments.isEmpty()) return null
        if (segments[0].equals("f", ignoreCase = true)) {
            return segments.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        }
        return segments.firstOrNull {
            !it.equals("download", ignoreCase = true) &&
                !it.equals("premium", ignoreCase = true) &&
                !it.equals("images", ignoreCase = true)
        }?.trim()?.takeIf { it.isNotBlank() }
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

    private fun sanitizeUrl(rawUrl: String): String {
        return rawUrl.trim()
            .replace("[", "%5B")
            .replace("]", "%5D")
            .replace(" ", "%20")
    }

    private fun buildFolderPageUrl(folderUrl: String, page: Int): String {
        val uri = runCatching { Uri.parse(folderUrl.trim()) }.getOrNull() ?: return folderUrl.trim()
        val builder = uri.buildUpon().clearQuery()
        for (name in uri.queryParameterNames) {
            if (name.equals("per_page", ignoreCase = true) || name.equals("page", ignoreCase = true)) continue
            uri.getQueryParameters(name).forEach { value ->
                builder.appendQueryParameter(name, value)
            }
        }
        builder.appendQueryParameter("per_page", "200")
        if (page > 1) {
            builder.appendQueryParameter("page", page.toString())
        }
        return builder.build().toString()
    }

    private fun parseCookies(headers: Map<String, List<String>>, jar: LinkedHashMap<String, String>) {
        val rawCookies = headers.entries
            .filter { it.key != null && it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
        for (header in rawCookies) {
            val pair = header.substringBefore(';').trim()
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (name.isNotBlank()) jar[name] = value
            }
        }
    }

    private fun formatCookieHeader(jar: Map<String, String>): String {
        return jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun fetchGetFollowingRedirects(
        startUrl: String,
        referer: String?
    ): HttpPageResponse? {
        val cookies = LinkedHashMap<String, String>()
        var current = sanitizeUrl(startUrl)
        var currentReferer = referer?.takeIf { it.isNotBlank() }

        repeat(6) {
            val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = HTTP_TIMEOUT_MS
                readTimeout = HTTP_TIMEOUT_MS
                requestMethod = "GET"
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                if (!currentReferer.isNullOrBlank()) setRequestProperty("Referer", currentReferer)
                if (cookies.isNotEmpty()) setRequestProperty("Cookie", formatCookieHeader(cookies))
            }
            try {
                val code = conn.responseCode
                parseCookies(conn.headerFields, cookies)
                val location = conn.getHeaderField("Location")?.trim().orEmpty()
                if (code in 300..399 && location.isNotBlank()) {
                    currentReferer = current
                    current = sanitizeUrl(URL(URL(current), location).toString())
                } else {
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    return HttpPageResponse(code = code, finalUrl = current, body = body, cookies = cookies)
                }
            } finally {
                conn.disconnect()
            }
        }
        return null
    }

    private fun parseCountdownMeta(html: String, fallbackId: String): CountdownMeta? {
        val doc = Jsoup.parse(html)
        val el = doc.selectFirst("#download-countdown") ?: return null
        val fileName = doc.selectFirst("#dl-filename")?.text()?.trim().orEmpty()
        val countdown = el.attr("data-countdown").trim().toIntOrNull()?.coerceAtLeast(0) ?: 5
        val code = el.attr("data-code").trim().ifBlank { fallbackId }
        val referer = el.attr("data-referer").trim()
        val rand = el.attr("data-rand").trim()
        val method = el.attr("data-method").trim().ifBlank { "Free download" }
        val hasPassword = el.attr("data-has-password").trim().equals("true", ignoreCase = true)
        val hasCaptcha = el.attr("data-has-captcha").trim().equals("true", ignoreCase = true)
        return CountdownMeta(
            fileName = fileName,
            countdownSeconds = countdown,
            code = code,
            referer = referer,
            rand = rand,
            method = method,
            hasPassword = hasPassword,
            hasCaptcha = hasCaptcha
        )
    }

    private fun looksUnavailableHtml(code: Int, html: String): String? {
        if (code == 404 || code == 410) return "HTTP $code"
        val lower = html.lowercase()
        return when {
            lower.contains("file not found") -> "arquivo não encontrado"
            lower.contains("file was deleted") || lower.contains("has been deleted") -> "arquivo removido"
            lower.contains("link unavailable") || lower.contains("file is unavailable") -> "link indisponível"
            else -> null
        }
    }

    suspend fun inspectShare(url: String, referer: String? = null): PrecheckResult? = withContext(Dispatchers.IO) {
        if (!isFilekeeperUrl(url)) return@withContext null

        if (isFilekeeperFolderUrl(url)) {
            return@withContext inspectFolder(url, referer)
        }

        val id = extractFilekeeperId(url).orEmpty()
        runCatching {
            val resp = fetchGetFollowingRedirects(url, referer) ?: return@withContext null
            looksUnavailableHtml(resp.code, resp.body)?.let { reason ->
                return@withContext PrecheckResult.Unavailable(reason)
            }
            if (resp.code !in 200..299) return@withContext null

            val meta = parseCountdownMeta(resp.body, id)
                ?: return@withContext PrecheckResult.Unavailable("página de download sem metadados")

            val fallbackName = runCatching {
                Uri.parse(url).lastPathSegment?.takeIf { it.contains('.') }.orEmpty()
            }.getOrDefault("")
            val resolvedName = meta.fileName.ifBlank { fallbackName }
            val isPkg = resolvedName.isBlank() || !hasNonPkgExtension(resolvedName)

            PrecheckResult.SingleFile(
                id = meta.code.ifBlank { id },
                fileName = resolvedName,
                isPkg = isPkg,
                hasPassword = meta.hasPassword,
                hasCaptcha = meta.hasCaptcha,
                countdownSeconds = meta.countdownSeconds
            )
        }.getOrNull()
    }

    private suspend fun inspectFolder(folderUrl: String, referer: String?): PrecheckResult? {
        val folderId = extractFilekeeperId(folderUrl).orEmpty()
        return runCatching {
            val seenIds = LinkedHashSet<String>()
            val allEntries = ArrayList<FolderFileEntry>()
            var folderTitle = "Pasta Filekeeper"
            var totalPages = 1

            for (page in 1..MAX_FOLDER_PAGES) {
                currentCoroutineContext().ensureActive()
                if (page > totalPages) break

                val pageUrl = buildFolderPageUrl(folderUrl, page)
                val resp = fetchGetFollowingRedirects(pageUrl, referer) ?: break
                if (resp.code == 404 || resp.code == 410) {
                    if (page == 1) return@runCatching PrecheckResult.Unavailable("HTTP ${resp.code}")
                    break
                }
                if (resp.code !in 200..299) break

                val doc = Jsoup.parse(resp.body, pageUrl)
                if (page == 1) {
                    val heading = doc.selectFirst("h1, h2")?.text()?.trim().orEmpty()
                    val title = doc.title()
                        .replace(Regex("^Files of [^:]+:\\s*", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("\\s+folder$", RegexOption.IGNORE_CASE), "")
                        .trim()
                    folderTitle = title.ifBlank { heading }.ifBlank { "Pasta Filekeeper" }

                    val maxAttr = doc.selectFirst("input[data-pager-input=publicPager]")
                        ?.attr("max")?.trim()?.toIntOrNull()
                    if (maxAttr != null && maxAttr >= 1) {
                        totalPages = maxAttr.coerceAtMost(MAX_FOLDER_PAGES)
                    } else {
                        val countText = doc.selectFirst(".pager-row__count")?.text().orEmpty()
                        val totalCount = Regex("from\\s+(\\d+)", RegexOption.IGNORE_CASE)
                            .find(countText)?.groupValues?.get(1)?.toIntOrNull()
                        if (totalCount != null && totalCount > 0) {
                            totalPages = ((totalCount + 199) / 200).coerceIn(1, MAX_FOLDER_PAGES)
                        }
                    }
                }

                val rows = doc.select("#files_list_public .fk-file-row")
                if (rows.isEmpty()) {
                    if (page == 1) {
                        return@runCatching PrecheckResult.Unavailable("pasta vazia ou indisponível")
                    }
                    break
                }

                for (row in rows) {
                    val mainLink = row.selectFirst("a.fk-file-main[href], a.fk-dl-btn[href]")
                    val rawHref = mainLink?.absUrl("href")?.trim().orEmpty()
                        .ifBlank { row.selectFirst("button.fk-copy-btn[data-link]")?.attr("data-link")?.trim().orEmpty() }
                    if (rawHref.isBlank() || !isFilekeeperUrl(rawHref)) continue

                    val fileId = extractFilekeeperId(rawHref).orEmpty()
                    val dedupKey = fileId.ifBlank { rawHref }
                    if (!seenIds.add(dedupKey)) continue

                    val name = row.selectFirst(".fk-file-name")?.text()?.trim().orEmpty()
                        .ifBlank { mainLink?.attr("title")?.trim().orEmpty() }
                        .ifBlank { Uri.parse(rawHref).lastPathSegment?.trim().orEmpty() }
                    if (name.isBlank()) continue

                    val sizeText = row.selectFirst(".fk-size")?.text()?.trim().orEmpty()
                    val isPkg = name.lowercase().endsWith(".pkg") || !hasNonPkgExtension(name) && rawHref.lowercase().contains(".pkg")
                    allEntries.add(
                        FolderFileEntry(
                            id = fileId,
                            fileName = name,
                            url = rawHref,
                            sizeText = sizeText,
                            isPkg = isPkg
                        )
                    )
                }
            }

            if (allEntries.isEmpty()) {
                return@runCatching PrecheckResult.Unavailable("pasta vazia ou indisponível")
            }

            val pkgEntries = allEntries.filter { it.isPkg }
            PrecheckResult.Folder(
                folderId = folderId,
                folderTitle = folderTitle,
                totalFiles = allEntries.size,
                pkgEntries = pkgEntries,
                skippedNonPkgCount = (allEntries.size - pkgEntries.size).coerceAtLeast(0)
            )
        }.getOrNull()
    }

    suspend fun resolveDirectHttp(fileUrl: String, referer: String? = null): DirectResolveResult = withContext(Dispatchers.IO) {
        if (!isFilekeeperUrl(fileUrl)) {
            return@withContext DirectResolveResult.NeedsWebView("URL fora do Filekeeper")
        }

        val id = extractFilekeeperId(fileUrl).orEmpty()
        try {
            val pageResp = fetchGetFollowingRedirects(fileUrl, referer)
                ?: return@withContext DirectResolveResult.NeedsWebView("Falha no GET inicial")

            looksUnavailableHtml(pageResp.code, pageResp.body)?.let { reason ->
                return@withContext DirectResolveResult.Unavailable(reason)
            }
            if (pageResp.code !in 200..299) {
                return@withContext DirectResolveResult.NeedsWebView("HTTP ${pageResp.code}")
            }

            val meta = parseCountdownMeta(pageResp.body, id)
                ?: return@withContext DirectResolveResult.NeedsWebView("Elemento #download-countdown ausente (possível Cloudflare)")

            val fallbackName = runCatching {
                Uri.parse(fileUrl).lastPathSegment?.takeIf { it.contains('.') }.orEmpty()
            }.getOrDefault("")
            val resolvedName = meta.fileName.ifBlank { fallbackName }

            if (resolvedName.isNotBlank() && hasNonPkgExtension(resolvedName)) {
                return@withContext DirectResolveResult.NonPkg(resolvedName)
            }
            if (meta.hasPassword) {
                return@withContext DirectResolveResult.Unavailable("protegido por senha")
            }
            if (meta.hasCaptcha) {
                return@withContext DirectResolveResult.NeedsWebView("Filekeeper solicitou captcha")
            }

            val formParams = linkedMapOf(
                "op" to "download2",
                "id" to meta.code,
                "rand" to meta.rand,
                "referer" to meta.referer,
                "method_free" to meta.method,
                "down_direct" to "1"
            )
            val encodedBody = formParams.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }.toByteArray(Charsets.UTF_8)

            val postConn = (URL(pageResp.finalUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = HTTP_TIMEOUT_MS
                readTimeout = HTTP_TIMEOUT_MS
                requestMethod = "POST"
                doOutput = true
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                setRequestProperty("Origin", "https://filekeeper.net")
                setRequestProperty("Referer", pageResp.finalUrl)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                if (pageResp.cookies.isNotEmpty()) {
                    setRequestProperty("Cookie", formatCookieHeader(pageResp.cookies))
                }
            }

            try {
                postConn.outputStream.use { it.write(encodedBody) }
                val postCode = postConn.responseCode
                val loc = postConn.getHeaderField("Location")?.trim().orEmpty()
                if (postCode in 300..399 && loc.startsWith("http", ignoreCase = true) && !isFilekeeperUrl(loc)) {
                    val cdnName = probeCdnFilename(loc, pageResp.finalUrl)
                    val finalName = cdnName.ifBlank { resolvedName }.ifBlank { "download.pkg" }
                    if (hasNonPkgExtension(finalName) || hasNonPkgExtension(loc)) {
                        return@withContext DirectResolveResult.NonPkg(finalName)
                    }
                    return@withContext DirectResolveResult.Success(directUrl = loc, fileName = finalName)
                }

                val postBody = (if (postCode in 200..299) postConn.inputStream else postConn.errorStream)
                    ?.bufferedReader()?.use { it.readText() }.orEmpty()
                looksUnavailableHtml(postCode, postBody)?.let { reason ->
                    return@withContext DirectResolveResult.Unavailable(reason)
                }

                val pkgHref = Regex("https?://[^\\s\"'<>]+\\.pkg[^\\s\"'<>]*", RegexOption.IGNORE_CASE)
                    .find(postBody)?.value?.trim().orEmpty()
                if (pkgHref.isNotBlank() && !isFilekeeperUrl(pkgHref)) {
                    return@withContext DirectResolveResult.Success(
                        directUrl = pkgHref,
                        fileName = resolvedName.ifBlank { "download.pkg" }
                    )
                }

                DirectResolveResult.NeedsWebView("POST /download retornou HTTP $postCode sem Location direto")
            } finally {
                postConn.disconnect()
            }
        } catch (e: Exception) {
            DirectResolveResult.NeedsWebView(e.message ?: "erro HTTP Filekeeper")
        }
    }

    private fun probeCdnFilename(cdnUrl: String, referer: String): String {
        return runCatching {
            val conn = (URL(sanitizeUrl(cdnUrl)).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 8_000
                readTimeout = 8_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Range", "bytes=0-0")
                setRequestProperty("Referer", referer)
            }
            try {
                val disp = conn.getHeaderField("Content-Disposition").orEmpty()
                val match = Regex("filename\\*?=(?:UTF-8''|\"?)([^\";]+)", RegexOption.IGNORE_CASE).find(disp)
                match?.groupValues?.get(1)?.trim()?.trim('"').orEmpty()
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")
    }
}
