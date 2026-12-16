package com.gontijotech.gtstore.client.resolver

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.gontijotech.gtstore.client.GTStoreFileLogger
import com.gontijotech.gtstore.client.security.GtSecurityVault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

object OnDemandLinkRenewer {
    private const val TAG = "GTStore-Renewer"
    private const val BROWSER_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    @Volatile
    var activeWebViewUserAgent: String = BROWSER_USER_AGENT
        private set

    private const val INITIAL_PRE_CLICK_DELAY_MS = 5_000L
    private const val MOCHA_PRE_CLICK_DELAY_MS = 10_000L
    private const val CONSECUTIVE_CLICK_COUNT = 3
    private const val CONSECUTIVE_CLICK_INTERVAL_MS = 2_500L
    private const val POST_CLICKS_WAIT_MS = 22_000L
    private const val FOLDER_POST_CLICKS_WAIT_MS = 35_000L
    private const val MAX_EXTRA_RECOVERY_CLICKS = 2
    private const val AKIRA_WAIT_TIMEOUT_MS = 45_000L
    private const val VIKING_WAIT_TIMEOUT_MS = 45_000L
    private const val FILEKEEPER_WAIT_TIMEOUT_MS = 35_000L

    private val renewalMutex = Mutex()

    data class RenewRequest(
        val currentUrl: String,
        val sourceUrl: String,
        val catalogIndex: String,
        val title: String,
        val contentId: String,
        val cusa: String,
        val type: String,
        val version: String,
        val fileName: String
    )

    data class RenewResult(
        val success: Boolean,
        val newUrl: String = "",
        val hostUsed: String = "",
        val detectedFileName: String = "",
        val refererUrl: String = "",
        val error: String = ""
    )

    private enum class FileKind { GAME, UPDATE, DLC }

    private enum class RegionRank(val weight: Int) {
        PT_BR(0), USA(1), EUR(2), OTHER(3)
    }

    private data class CandidateFileRow(
        val name: String,
        val note: String,
        val kind: FileKind,
        val regionRank: RegionRank,
        val versionTitle: String,
        val filekeeperUrl: String?,
        val vikingUrl: String?,
        val akiraUrl: String?,
        val mochaUrl: String?
    )

    private sealed class HosterOutcome {
        data class Captured(val url: String, val contentDisposition: String?) : HosterOutcome()
        data class NonPkg(val nameOrUrl: String) : HosterOutcome()
        data class Unavailable(val reason: String) : HosterOutcome()
        object RateLimited : HosterOutcome()
    }

    private sealed class MochaUrlResolution {
        data class Resolved(val url: String) : MochaUrlResolution()
        data class RateLimited(val reason: String) : MochaUrlResolution()
        data class Unavailable(val reason: String) : MochaUrlResolution()
        object Unresolved : MochaUrlResolution()
    }

    private sealed class MochaPrecheck {
        data class SingleFile(
            val fileName: String,
            val isPkg: Boolean,
            val resolvedUrl: String
        ) : MochaPrecheck()

        data class Folder(val resolvedUrl: String) : MochaPrecheck()
        data class RateLimited(val reason: String) : MochaPrecheck()
        data class Unavailable(val reason: String) : MochaPrecheck()
    }

    private sealed class AkiraPrecheck {
        object SingleFile : AkiraPrecheck()
        object Folder : AkiraPrecheck()
        data class Unavailable(val reason: String) : AkiraPrecheck()
    }

    private fun logInfo(context: Context, msg: String) {
        GTStoreFileLogger.log(context, TAG, msg)
    }

    private fun logWarn(context: Context, msg: String) {
        GTStoreFileLogger.log(context, TAG, "WARN: $msg")
    }

    fun renewLinkBlocking(context: Context, req: RenewRequest): RenewResult {
        return runBlocking {
            renewalMutex.withLock {
                renewLinkSuspend(context, req)
            }
        }
    }

    private suspend fun renewLinkSuspend(context: Context, req: RenewRequest): RenewResult {
        val origin = req.sourceUrl.trim()
        if (origin.isBlank() || !isHttpOrHttps(origin)) {
            return RenewResult(
                success = false,
                error = "Pacote sem sourceUrl configurado para renovação automática."
            )
        }

        logInfo(context, "Renovando sob demanda [#${req.catalogIndex}] | origem=$origin | tipo=${req.type} | arquivo=${req.fileName}")

        // 1. Se sourceUrl já apontar diretamente para um dos 4 hosters
        if (isSupportedHosterUrl(origin)) {
            val directRow = CandidateFileRow(
                name = req.fileName.ifBlank { req.title },
                note = req.version,
                kind = parseRequestedKind(req.type),
                regionRank = RegionRank.OTHER,
                versionTitle = "",
                filekeeperUrl = origin.takeIf { isFilekeeperLike(it) },
                vikingUrl = origin.takeIf { isVikingLike(it) },
                akiraUrl = origin.takeIf { isAkiraLike(it) },
                mochaUrl = origin.takeIf { isMochaLike(it) }
            )
            val resolved = resolveRowMirrors(context, origin, directRow, req)
            if (resolved.success) {
                patchFirebaseCatalogUrlAsync(context, req.catalogIndex, resolved.newUrl, req.cusa, req.fileName)
            }
            return resolved
        }

        // 2. Extrai os espelhos da página de origem (ex: SuperPSX)
        val (originPageUrl, candidateRows) = withContext(Dispatchers.IO) {
            extractCandidateRowsFromOrigin(context, origin)
        }

        if (candidateRows.isEmpty()) {
            logWarn(context, "Nenhum espelho compatível encontrado em $originPageUrl")
            return RenewResult(
                success = false,
                error = "Nenhum servidor compatível encontrado na página de origem."
            )
        }

        val rankedRows = rankRowsForRequest(candidateRows, req)
        logInfo(context, "${rankedRows.size} linha(s) encontrada(s). Melhor: '${rankedRows.first().name}' (${rankedRows.first().versionTitle})")

        var lastError = "Todos os espelhos falharam ao gerar o link PKG."
        for (row in rankedRows.take(2)) {
            val attempt = resolveRowMirrors(context, originPageUrl, row, req)
            if (attempt.success) {
                patchFirebaseCatalogUrlAsync(context, req.catalogIndex, attempt.newUrl, req.cusa, req.fileName)
                return attempt
            }
            if (attempt.error.isNotBlank()) lastError = attempt.error
        }

        return RenewResult(success = false, error = lastError)
    }

    private suspend fun resolveRowMirrors(
        context: Context,
        originUrl: String,
        row: CandidateFileRow,
        req: RenewRequest
    ): RenewResult {
        var lastError = ""

        row.filekeeperUrl?.let { fkUrl ->
            logInfo(context, "Tentando Filekeeper: $fkUrl")
            val res = resolveFilekeeper(context, fkUrl, originUrl, req)
            if (res.success) return res
            if (res.error.isNotBlank()) lastError = res.error
        }

        row.akiraUrl?.let { akUrl ->
            logInfo(context, "Tentando AkiraBox: $akUrl")
            val res = resolveAkira(context, akUrl, originUrl)
            if (res.success) return res
            if (res.error.isNotBlank()) lastError = res.error
        }

        row.vikingUrl?.let { vkUrl ->
            logInfo(context, "Tentando VikingFile: $vkUrl")
            val res = resolveViking(context, vkUrl, req)
            if (res.success) return res
            if (res.error.isNotBlank()) lastError = res.error
        }

        row.mochaUrl?.let { mcUrl ->
            logInfo(context, "Tentando Mocha: $mcUrl")
            val res = resolveMocha(context, mcUrl, originUrl, req)
            if (res.success) return res
            if (res.error.isNotBlank()) lastError = res.error
        }

        return RenewResult(
            success = false,
            error = lastError.ifBlank { "Nenhum espelho conseguiu renovar o link." }
        )
    }

    // ==================== PARSING DA PÁGINA DE ORIGEM ====================

    private fun extractCandidateRowsFromOrigin(
        context: Context,
        originUrl: String
    ): Pair<String, List<CandidateFileRow>> {
        val postResp = fetchHtml(originUrl, null) ?: return originUrl to emptyList()
        var currentPageUrl = postResp.first
        var html = postResp.second

        val dllUrl = extractDownloadPageUrl(html, currentPageUrl)
        if (!dllUrl.isNullOrBlank() && !dllUrl.equals(currentPageUrl, ignoreCase = true)) {
            val dllResp = fetchHtml(dllUrl, currentPageUrl)
            if (dllResp != null) {
                currentPageUrl = dllResp.first
                html = dllResp.second
            }
        }

        val doc = Jsoup.parse(html, currentPageUrl)
        val rows = ArrayList<CandidateFileRow>()

        val versionBlocks = doc.select(".spsx-ver")
        if (versionBlocks.isNotEmpty()) {
            for (verEl in versionBlocks) {
                val verTitle = verEl.selectFirst(".spsx-ver-t")?.text()?.trim().orEmpty()
                    .ifBlank { verEl.selectFirst("h3, h4, strong")?.text()?.trim().orEmpty() }
                    .ifBlank { "Versão" }
                val rank = classifyRegion(verTitle)
                rows.addAll(parseFilesInContainer(verEl, verTitle, rank))
            }
        } else {
            rows.addAll(parseFilesInContainer(doc.body(), "Versão Única", RegionRank.OTHER))
        }

        if (rows.isEmpty()) {
            rows.addAll(extractDirectPostHostEntries(doc))
        }

        logInfo(context, "Extraídas ${rows.size} entradas de arquivo da página $currentPageUrl")
        return currentPageUrl to rows
    }

    private fun fetchHtml(url: String, referer: String?): Pair<String, String>? {
        return runCatching {
            var current = url.trim()
            var ref = referer
            repeat(5) {
                val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 15_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    if (!ref.isNullOrBlank()) setRequestProperty("Referer", ref)
                }
                try {
                    val code = conn.responseCode
                    val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                    if (code in 300..399 && loc.isNotBlank()) {
                        ref = current
                        current = URL(URL(current), loc).toString()
                    } else if (code in 200..299) {
                        val body = conn.inputStream.bufferedReader().use { it.readText() }
                        return@runCatching current to body
                    } else {
                        return@runCatching null
                    }
                } finally {
                    conn.disconnect()
                }
            }
            null
        }.getOrNull()
    }

    private fun extractDownloadPageUrl(postHtml: String, postUrl: String): String? {
        val doc = Jsoup.parse(postHtml, postUrl)
        val dllLink = doc.select("a[href]")
            .map { it to it.absUrl("href").trim() }
            .firstOrNull { (el, href) ->
                if (href.isBlank() || href == postUrl || isSupportedHosterUrl(href)) return@firstOrNull false
                if (href.contains("/category/", ignoreCase = true) || href.contains("/tag/", ignoreCase = true)) {
                    return@firstOrNull false
                }
                href.contains("superpsx.com/dll-", ignoreCase = true) ||
                    (href.contains("superpsx.com/", ignoreCase = true) &&
                        el.text().trim().equals("Download", ignoreCase = true))
            }?.second
        if (!dllLink.isNullOrBlank()) return dllLink
        if (doc.select(".spsx-ver, .spsx-file").isNotEmpty()) return postUrl
        return null
    }

    private fun parseFilesInContainer(
        container: Element?,
        versionTitle: String,
        regionRank: RegionRank
    ): List<CandidateFileRow> {
        if (container == null) return emptyList()
        val files = ArrayList<CandidateFileRow>()
        for (row in container.select(".spsx-file")) {
            val name = row.selectFirst(".spsx-file-name")?.text()?.trim().orEmpty()
                .ifBlank { row.selectFirst("strong, b")?.text()?.trim().orEmpty() }
                .ifBlank { "Arquivo PS4" }
            val note = row.selectFirst(".spsx-file-note")?.text()?.trim().orEmpty()

            var mochaUrl: String? = null
            var akiraUrl: String? = null
            var filekeeperUrl: String? = null
            var vikingUrl: String? = null

            for (a in row.select(".spsx-file-hosts a[href], a[href]")) {
                val href = a.absUrl("href").trim().ifBlank { a.attr("href").trim() }
                if (!isHttpOrHttps(href)) continue
                val label = a.text().trim().lowercase()
                val lowerHref = href.lowercase()
                if (lowerHref.contains("keeplinks.") || lowerHref.contains("filecrypt.")) continue

                when {
                    filekeeperUrl == null && (isFilekeeperLike(lowerHref) || label == "filek" || label.contains("filekeeper")) ->
                        filekeeperUrl = href
                    vikingUrl == null && (isVikingLike(lowerHref) || label.contains("viking")) ->
                        vikingUrl = href
                    mochaUrl == null && (isMochaLike(lowerHref) || label.contains("mocha")) ->
                        mochaUrl = href
                    akiraUrl == null && (isAkiraLike(lowerHref) || label.contains("akira")) ->
                        akiraUrl = href
                }
            }

            if (filekeeperUrl != null || vikingUrl != null || akiraUrl != null || mochaUrl != null) {
                files.add(
                    CandidateFileRow(
                        name = name,
                        note = note,
                        kind = classifyFileKind(name, note),
                        regionRank = regionRank,
                        versionTitle = versionTitle,
                        filekeeperUrl = filekeeperUrl,
                        vikingUrl = vikingUrl,
                        akiraUrl = akiraUrl,
                        mochaUrl = mochaUrl
                    )
                )
            }
        }
        return files
    }

    private fun extractDirectPostHostEntries(doc: Document): List<CandidateFileRow> {
        val candidateAnchors = doc.select(
            "a.spsx-cta[href], a.spsx-btn[href], a.spsx-host[href], " +
                ".spsx-ph-act a[href], .entry-content a[href], article a[href]"
        )
        var mochaUrl: String? = null
        var akiraUrl: String? = null
        var filekeeperUrl: String? = null
        var vikingUrl: String? = null

        for (a in candidateAnchors) {
            if (a.closest("header, nav, footer, aside, #sidebar, .penci-sidebar-content, .penci-related-posts, .post-share-box, .spsx-hdr") != null) {
                continue
            }
            val href = a.absUrl("href").trim().ifBlank { a.attr("href").trim() }
            if (!isHttpOrHttps(href)) continue
            val lowerHref = href.lowercase()
            if (lowerHref.contains("keeplinks.") || lowerHref.contains("filecrypt.")) continue

            when {
                filekeeperUrl == null && isFilekeeperLike(lowerHref) -> filekeeperUrl = href
                vikingUrl == null && isVikingLike(lowerHref) -> vikingUrl = href
                mochaUrl == null && isMochaLike(lowerHref) -> mochaUrl = href
                akiraUrl == null && isAkiraLike(lowerHref) -> akiraUrl = href
            }
        }

        if (filekeeperUrl == null && vikingUrl == null && akiraUrl == null && mochaUrl == null) {
            return emptyList()
        }

        return listOf(
            CandidateFileRow(
                name = "Game",
                note = "Post Direto",
                kind = FileKind.GAME,
                regionRank = RegionRank.OTHER,
                versionTitle = "Post Direto",
                filekeeperUrl = filekeeperUrl,
                vikingUrl = vikingUrl,
                akiraUrl = akiraUrl,
                mochaUrl = mochaUrl
            )
        )
    }

    private fun rankRowsForRequest(rows: List<CandidateFileRow>, req: RenewRequest): List<CandidateFileRow> {
        val wantedKind = parseRequestedKind(req.type)
        val wantedCusa = req.cusa.trim().uppercase()
        val wantedFile = req.fileName.trim().lowercase()
        val wantedVer = req.version.trim().lowercase().removePrefix("v")

        return rows.sortedWith(
            compareByDescending<CandidateFileRow> { row ->
                var score = 0
                val rowText = "${row.name} ${row.note} ${row.versionTitle}".lowercase()
                if (row.kind == wantedKind) score += 50 else score -= 40
                if (wantedCusa.isNotBlank() && rowText.contains(wantedCusa.lowercase())) score += 35
                if (wantedVer.isNotBlank() && rowText.contains(wantedVer)) score += 25
                if (wantedFile.isNotBlank()) {
                    val base = wantedFile.substringBeforeLast('.').trim()
                    if (rowText.contains(wantedFile) || (base.length >= 4 && rowText.contains(base))) {
                        score += 60
                    }
                }
                score - (row.regionRank.weight * 5)
            }
        )
    }

    private fun parseRequestedKind(typeStr: String): FileKind {
        return when (typeStr.trim().uppercase()) {
            "UPDATE", "PATCH" -> FileKind.UPDATE
            "DLC", "ADDCONT" -> FileKind.DLC
            else -> FileKind.GAME
        }
    }

    private fun classifyRegion(versionTitle: String): RegionRank {
        val upper = versionTitle.uppercase()
        return when {
            Regex("\\b(BRAZIL|BRAZILIAN|BRASIL|BRASILEIR[AO]|PORTUGUESE|PORTUGUES|PT-?BR|PT_?BR|PTBR)\\b").containsMatchIn(upper) ->
                RegionRank.PT_BR
            Regex("\\b(USA|US|NTSC-U|ENGLISH|INGLES)\\b").containsMatchIn(upper) ->
                RegionRank.USA
            Regex("\\b(EUR|EU|PAL)\\b").containsMatchIn(upper) ->
                RegionRank.EUR
            else -> RegionRank.OTHER
        }
    }

    private fun classifyFileKind(name: String, note: String): FileKind {
        val lowerName = name.trim().lowercase()
        if (lowerName == "game" || Regex("^game\\s+v?\\d").containsMatchIn(lowerName)) {
            return FileKind.GAME
        }
        val combined = "$name $note".lowercase()
        return when {
            combined.contains("dlc") ||
                combined.contains("unlocker") ||
                combined.contains("addon") ||
                combined.contains("add-on") ||
                combined.contains("pack") -> FileKind.DLC
            combined.contains("update") ||
                combined.contains("patch") ||
                Regex("\\bv\\d+\\.\\d+").containsMatchIn(lowerName) -> FileKind.UPDATE
            else -> FileKind.GAME
        }
    }

    // ==================== RESOLVEDOR 1: FILEKEEPER ====================

    private suspend fun resolveFilekeeper(
        context: Context,
        fkUrl: String,
        originUrl: String,
        req: RenewRequest
    ): RenewResult {
        var targetFileUrl = fkUrl
        val precheck = FilekeeperResolver.inspectShare(fkUrl, originUrl)
        if (precheck is FilekeeperResolver.PrecheckResult.Unavailable) {
            return RenewResult(success = false, error = "Filekeeper indisponível (${precheck.reason})")
        }
        if (precheck is FilekeeperResolver.PrecheckResult.Folder) {
            val matched = pickBestFolderEntry(precheck.pkgEntries, req)
                ?: return RenewResult(success = false, error = "Arquivo PKG não encontrado na pasta Filekeeper.")
            targetFileUrl = matched.url
            logInfo(context, "Pasta Filekeeper -> selecionado '${matched.fileName}'")
        }

        return when (val direct = FilekeeperResolver.resolveDirectHttp(targetFileUrl, originUrl)) {
            is FilekeeperResolver.DirectResolveResult.Success -> {
                logInfo(context, "Filekeeper HTTP direto OK: ${direct.directUrl}")
                RenewResult(
                    success = true,
                    newUrl = direct.directUrl,
                    hostUsed = "Filekeeper",
                    detectedFileName = direct.fileName
                )
            }
            is FilekeeperResolver.DirectResolveResult.Unavailable -> {
                RenewResult(success = false, error = "Filekeeper: ${direct.reason}")
            }
            is FilekeeperResolver.DirectResolveResult.NonPkg -> {
                RenewResult(success = false, error = "Filekeeper não é PKG (${direct.fileName})")
            }
            is FilekeeperResolver.DirectResolveResult.NeedsWebView -> {
                logInfo(context, "Filekeeper pediu WebView (${direct.reason}); abrindo fallback...")
                resolveFilekeeperInWebView(context, targetFileUrl, originUrl)
            }
        }
    }

    private fun pickBestFolderEntry(
        entries: List<FilekeeperResolver.FolderFileEntry>,
        req: RenewRequest
    ): FilekeeperResolver.FolderFileEntry? {
        if (entries.isEmpty()) return null
        val wantedFile = req.fileName.trim().lowercase()
        val wantedCusa = req.cusa.trim().lowercase()
        val wantedType = req.type.trim().uppercase()
        val wantedVer = req.version.trim().lowercase().removePrefix("v")

        return entries.maxByOrNull { entry ->
            val lower = entry.fileName.lowercase()
            var score = 0
            if (wantedFile.isNotBlank() && lower == wantedFile) score += 100
            if (wantedFile.isNotBlank() && lower.contains(wantedFile.substringBeforeLast('.'))) score += 60
            if (wantedCusa.isNotBlank() && lower.contains(wantedCusa)) score += 35
            if (wantedVer.isNotBlank() && lower.contains(wantedVer)) score += 20
            val isUpdate = lower.contains("-a010") || lower.contains("update") || lower.contains("patch")
            val isDlc = lower.contains("dlc") || lower.contains("unlocker")
            when (wantedType) {
                "UPDATE" -> if (isUpdate) score += 30 else score -= 20
                "DLC" -> if (isDlc) score += 30 else score -= 20
                else -> if (!isUpdate && !isDlc) score += 30 else score -= 20
            }
            score
        }
    }

    // ==================== RESOLVEDOR 2: AKIRABOX ====================

    private suspend fun resolveAkira(
        context: Context,
        akiraUrl: String,
        originUrl: String
    ): RenewResult {
        val check = inspectAkiraShare(akiraUrl)
        if (check is AkiraPrecheck.Unavailable) {
            return RenewResult(success = false, error = "AkiraBox indisponível (${check.reason})")
        }
        return resolveAkiraInWebView(context, akiraUrl, originUrl)
    }

    private fun extractJsonSegmentAfter(text: String, prefix: String, openCh: Char, closeCh: Char): String? {
        val startIdx = text.indexOf(prefix)
        if (startIdx < 0) return null
        val jsonStart = startIdx + prefix.length - 1
        var depth = 0
        var inString = false
        var escaped = false
        for (i in jsonStart until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\') {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == openCh) depth++
                else if (ch == closeCh) {
                    depth--
                    if (depth == 0) return text.substring(jsonStart, i + 1)
                }
            }
        }
        return null
    }

    private suspend fun inspectAkiraShare(akiraUrl: String): AkiraPrecheck? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(akiraUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
            }
            val html: String = try {
                val code = conn.responseCode
                if (code in 400..499) return@withContext AkiraPrecheck.Unavailable("HTTP $code")
                if (code !in 200..299) return@withContext null
                conn.inputStream.bufferedReader().use { it.readText() }
            } finally {
                conn.disconnect()
            }

            val normalized = html.replace("\\\"", "\"")
            if (normalized.contains("\"password\":true", ignoreCase = true) ||
                normalized.contains("enter password to access", ignoreCase = true)
            ) {
                return@withContext AkiraPrecheck.Unavailable("protegido por senha")
            }

            val itemsJson = extractJsonSegmentAfter(normalized, "\"items\":[", '[', ']')
            if (!itemsJson.isNullOrBlank()) {
                val arr = runCatching { JSONArray(itemsJson) }.getOrNull()
                if (arr != null) return@withContext AkiraPrecheck.Folder
            }

            val fileJson = extractJsonSegmentAfter(normalized, "\"file\":{", '{', '}')
            if (!fileJson.isNullOrBlank()) {
                return@withContext AkiraPrecheck.SingleFile
            }

            val doc = runCatching { Jsoup.parse(html) }.getOrNull()
            val titleLower = doc?.title()?.lowercase().orEmpty()
            val bodyLower = doc?.body()?.text()?.lowercase().orEmpty()
            if (titleLower == "not found" ||
                titleLower.contains("404") ||
                titleLower.contains("file not found") ||
                titleLower.contains("page not found") ||
                titleLower.contains("not found - akira") ||
                titleLower.contains("not found | akira") ||
                bodyLower.contains("this file is unavailable") ||
                bodyLower.contains("file was removed") ||
                bodyLower.contains("has been deleted") ||
                bodyLower.contains("file does not exist") ||
                bodyLower.contains("this folder is unavailable")
            ) {
                return@withContext AkiraPrecheck.Unavailable("link indisponível")
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    // ==================== RESOLVEDOR 3: VIKINGFILE ====================

    private suspend fun resolveViking(
        context: Context,
        vikingUrl: String,
        req: RenewRequest
    ): RenewResult {
        val check = VikingFileResolver.inspectFile(vikingUrl)
        if (check is VikingFileResolver.PrecheckResult.Unavailable) {
            return RenewResult(success = false, error = "VikingFile indisponível (${check.reason})")
        }
        if (check is VikingFileResolver.PrecheckResult.SingleFile && !check.isPkg) {
            return RenewResult(success = false, error = "VikingFile não é PKG (${check.fileName})")
        }
        val fallbackName = (check as? VikingFileResolver.PrecheckResult.SingleFile)?.fileName
            ?.takeIf { it.isNotBlank() }
            ?: req.fileName
        val mirror = VikingFileResolver.resolveMirrorNoReferer(vikingUrl)
        return resolveVikingInWebView(context, mirror.resolvedUrl, fallbackName)
    }

    // ==================== RESOLVEDOR 4: MOCHA ====================

    private suspend fun resolveMocha(
        context: Context,
        mochaUrl: String,
        originUrl: String,
        req: RenewRequest
    ): RenewResult {
        val check = checkMochaShare(mochaUrl, originUrl)
        if (check is MochaPrecheck.RateLimited) {
            return RenewResult(success = false, error = "Mocha atingiu limite temporário (${check.reason}).")
        }
        if (check is MochaPrecheck.Unavailable) {
            return RenewResult(success = false, error = "Mocha indisponível (${check.reason})")
        }
        if (check is MochaPrecheck.SingleFile && !check.isPkg) {
            return RenewResult(success = false, error = "Mocha não é PKG (${check.fileName})")
        }

        val targetMochaUrl = when (check) {
            is MochaPrecheck.Folder -> check.resolvedUrl
            is MochaPrecheck.SingleFile -> check.resolvedUrl
            null -> {
                when (val directRes = resolveMochaShareUrl(mochaUrl, originUrl)) {
                    is MochaUrlResolution.Resolved -> directRes.url
                    is MochaUrlResolution.RateLimited ->
                        return RenewResult(success = false, error = "Mocha atingiu limite temporário (${directRes.reason}).")
                    is MochaUrlResolution.Unavailable ->
                        return RenewResult(success = false, error = "Mocha indisponível (${directRes.reason})")
                    MochaUrlResolution.Unresolved -> mochaUrl
                }
            }
        }

        return if (check is MochaPrecheck.Folder) {
            resolveMochaFolderInWebView(context, targetMochaUrl, originUrl, req)
        } else {
            resolveMochaSingleInWebView(context, targetMochaUrl, originUrl)
        }
    }

    private suspend fun resolveMochaShareUrl(
        rawUrl: String,
        referer: String?
    ): MochaUrlResolution = withContext(Dispatchers.IO) {
        val initialHost = runCatching { Uri.parse(rawUrl).host?.lowercase().orEmpty() }.getOrDefault("")
        if (initialHost.contains("mocha")) {
            return@withContext MochaUrlResolution.Resolved(rawUrl)
        }

        var current = rawUrl
        var retriedAfter429 = false
        var hop = 0
        while (hop < 4) {
            currentCoroutineContext().ensureActive()
            val currentHost = runCatching { Uri.parse(current).host?.lowercase().orEmpty() }.getOrDefault("")
            if (currentHost.contains("mocha")) {
                return@withContext MochaUrlResolution.Resolved(current)
            }

            var retryDelayMs = 0L
            val result: MochaUrlResolution? = try {
                val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 10_000
                    readTimeout = 10_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9,pt-BR;q=0.8")
                    if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                }
                try {
                    val code = conn.responseCode
                    if (code == 429) {
                        val retryAfterSec = conn.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                        val waitMs = ((retryAfterSec ?: 5L) * 1_000L).coerceIn(3_000L, 12_000L)
                        if (!retriedAfter429) {
                            retriedAfter429 = true
                            retryDelayMs = waitMs
                            null
                        } else {
                            MochaUrlResolution.RateLimited("HTTP 429 no redirecionador (/go/mocha)")
                        }
                    } else if (code in 300..399) {
                        val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                        if (loc.isBlank()) {
                            MochaUrlResolution.Unresolved
                        } else {
                            current = URL(URL(current), loc).toString()
                            hop++
                            null
                        }
                    } else if (code in 400..499) {
                        MochaUrlResolution.Unavailable("HTTP $code no redirecionador")
                    } else {
                        MochaUrlResolution.Unresolved
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                MochaUrlResolution.Unresolved
            }

            if (retryDelayMs > 0L) {
                delay(retryDelayMs)
                continue
            }
            if (result != null) return@withContext result
        }

        val finalHost = runCatching { Uri.parse(current).host?.lowercase().orEmpty() }.getOrDefault("")
        if (finalHost.contains("mocha")) {
            MochaUrlResolution.Resolved(current)
        } else {
            MochaUrlResolution.Unresolved
        }
    }

    private fun extractMochaToken(url: String): String? {
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        val segments = uri.pathSegments.filter { it.isNotBlank() }
        if (host.contains("mocha")) {
            val shareIdx = segments.indexOfFirst { it.equals("share", ignoreCase = true) }
            return if (shareIdx >= 0 && shareIdx + 1 < segments.size) segments[shareIdx + 1] else segments.lastOrNull()
        }
        val goMochaIdx = segments.indexOfFirst { it.equals("mocha", ignoreCase = true) }
        if (goMochaIdx >= 0 && goMochaIdx + 1 < segments.size) {
            return segments[goMochaIdx + 1]
        }
        return null
    }

    private suspend fun checkMochaShare(mochaUrl: String, referer: String?): MochaPrecheck? = withContext(Dispatchers.IO) {
        val resolvedUrl = when (val res = resolveMochaShareUrl(mochaUrl, referer)) {
            is MochaUrlResolution.Resolved -> res.url
            is MochaUrlResolution.RateLimited -> return@withContext MochaPrecheck.RateLimited(res.reason)
            is MochaUrlResolution.Unavailable -> return@withContext MochaPrecheck.Unavailable(res.reason)
            MochaUrlResolution.Unresolved -> return@withContext null
        }
        val token = extractMochaToken(resolvedUrl) ?: return@withContext null
        try {
            val conn = (URL("https://mocha.my/api/shares/$token").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", BROWSER_USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                if (code == 429) return@withContext MochaPrecheck.RateLimited("HTTP 429")
                if (code in 400..499) return@withContext MochaPrecheck.Unavailable("HTTP $code")
                if (code !in 200..299) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(body)
                val share = root.optJSONObject("publicShare") ?: root.optJSONObject("share") ?: root
                if (share.optBoolean("dmcaLocked", false)) return@withContext MochaPrecheck.Unavailable("DMCA")
                if (share.optBoolean("passwordProtected", false)) return@withContext MochaPrecheck.Unavailable("senha")
                if (share.has("isActive") && !share.optBoolean("isActive", true)) {
                    return@withContext MochaPrecheck.Unavailable("inativo")
                }
                if (share.optBoolean("isFolder", false)) return@withContext MochaPrecheck.Folder(resolvedUrl)
                if (share.optString("status", "").equals("failed", ignoreCase = true)) {
                    return@withContext MochaPrecheck.Unavailable("status=failed")
                }
                val originalName = share.optString("originalName", "").trim()
                val isPkg = originalName.isBlank() || !FilekeeperResolver.hasNonPkgExtension(originalName)
                MochaPrecheck.SingleFile(originalName, isPkg, resolvedUrl)
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            null
        }
    }

    // ==================== MOTOR WEBVIEW UNIFICADO ====================

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(fallbackContext: Context): WebView {
        val hostContainer = HosterWebHost.acquireHostContainer()
        val webContext = hostContainer?.context ?: fallbackContext
        val webView = WebView(webContext)

        if (hostContainer != null) {
            hostContainer.removeAllViews()
            hostContainer.addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
        } else {
            val dm = webContext.resources.displayMetrics
            val w = dm.widthPixels.coerceAtLeast(1080)
            val h = dm.heightPixels.coerceAtLeast(1920)
            webView.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
            )
            webView.layout(0, 0, w, h)
        }

        webView.isVerticalScrollBarEnabled = true
        webView.isHorizontalScrollBarEnabled = false
        webView.isFocusable = false
        webView.isFocusableInTouchMode = false
        val defaultUa = webView.settings.userAgentString
        val effectiveUa = defaultUa
            .replace("; wv", "")
            .replace("Version/4.0 ", "")
        activeWebViewUserAgent = effectiveUa
        webView.settings.apply {
            userAgentString = effectiveUa
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = true
            allowFileAccess = true
            useWideViewPort = true
            loadWithOverviewMode = true
            mediaPlaybackRequiresUserGesture = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        return webView
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun handleSilentPopupWindow(
        webContext: Context,
        resultMsg: Message?,
        originHost: String = "",
        sessionAllowedHosts: Set<String> = emptySet(),
        blockSuperPsx: Boolean = false,
        onUrlCaptured: (String, String?) -> Unit
    ): Boolean {
        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
        val popup = WebView(webContext)
        popup.settings.javaScriptEnabled = false
        val destroyed = AtomicBoolean(false)

        fun destroyPopupSoon() {
            if (!destroyed.compareAndSet(false, true)) return
            popup.post { runCatching { popup.stopLoading(); popup.destroy() } }
        }

        popup.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            val safeUrl = url.orEmpty().trim()
            if (safeUrl.isNotBlank() &&
                !safeUrl.contains("hyperdownloadmanager", ignoreCase = true) &&
                (
                    isNonPkgDownload(safeUrl, contentDisposition) ||
                        looksLikePkgUrl(safeUrl, contentDisposition) ||
                        safeUrl.contains("/download", ignoreCase = true) ||
                        safeUrl.contains("fetchio", ignoreCase = true) ||
                        mimeType.orEmpty().contains("octet-stream", ignoreCase = true)
                    )
            ) {
                onUrlCaptured(safeUrl, contentDisposition)
            }
            destroyPopupSoon()
        }

        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString()?.trim().orEmpty()
                if (url.contains("hyperdownloadmanager", ignoreCase = true)) {
                    destroyPopupSoon()
                    return true
                }
                if (url.isNotBlank() && (isNonPkgDownload(url) || looksLikePkgUrl(url))) {
                    onUrlCaptured(url, null)
                    destroyPopupSoon()
                    return true
                }
                if (blockSuperPsx && url.contains("superpsx", ignoreCase = true)) {
                    destroyPopupSoon()
                    return true
                }
                if (url.isNotBlank() && isDomainPermitted(url, originHost, sessionAllowedHosts)) {
                    return false
                }
                destroyPopupSoon()
                return true
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val safeUrl = url.orEmpty().trim()
                if (safeUrl.contains("hyperdownloadmanager", ignoreCase = true)) {
                    destroyPopupSoon()
                    return
                }
                if (safeUrl.isNotBlank() && (isNonPkgDownload(safeUrl) || looksLikePkgUrl(safeUrl))) {
                    onUrlCaptured(safeUrl, null)
                    destroyPopupSoon()
                    return
                }
                if (blockSuperPsx && safeUrl.contains("superpsx", ignoreCase = true)) {
                    destroyPopupSoon()
                    return
                }
                if (safeUrl.isNotBlank() && !isDomainPermitted(safeUrl, originHost, sessionAllowedHosts)) {
                    destroyPopupSoon()
                }
            }
        }
        popup.postDelayed({ destroyPopupSoon() }, 12_000L)
        transport.webView = popup
        resultMsg.sendToTarget()
        return true
    }

    private suspend fun runHosterWebViewSession(
        context: Context,
        targetUrl: String,
        originUrl: String,
        hostLabel: String,
        blockSuperPsx: Boolean = false,
        allowFilekeeperIntermediate: Boolean = false,
        fallbackName: String = "download.pkg",
        driver: suspend (
            webView: WebView,
            pageLoading: AtomicBoolean,
            outcomeDeferred: CompletableDeferred<HosterOutcome>,
            completeDownload: (String, String?) -> Unit
        ) -> Unit
    ): RenewResult = withContext(Dispatchers.Main) {
        val outcomeDeferred = CompletableDeferred<HosterOutcome>()
        val pageLoading = AtomicBoolean(true)
        val hasOriginHopped = AtomicBoolean(false)
        val originHost = runCatching { Uri.parse(originUrl).host?.lowercase() }.getOrNull().orEmpty()
        val targetHost = runCatching { Uri.parse(targetUrl).host?.lowercase() }.getOrNull().orEmpty()
        val normalizedOrigin = originUrl.trim().trimEnd('/')
        val shouldHop = normalizedOrigin.startsWith("http") &&
            !normalizedOrigin.equals(targetUrl.trim().trimEnd('/'), ignoreCase = true)
        var currentPageUrl = targetUrl
        val sessionAllowedHosts = setOfNotNull(
            originHost.takeIf { it.isNotBlank() },
            targetHost.takeIf { it.isNotBlank() }
        )

        val webView = createConfiguredWebView(context)
        val webContext = webView.context
        fun completeDownload(url: String, contentDisposition: String? = null) {
            if (outcomeDeferred.isCompleted) return
            val clean = url.trim()
            if (!isHttpOrHttps(clean) ||
                clean.contains("probe=1", ignoreCase = true) ||
                clean.contains("hyperdownloadmanager", ignoreCase = true)
            ) return
            if (isNonPkgDownload(clean, contentDisposition)) {
                outcomeDeferred.complete(HosterOutcome.NonPkg(clean))
                return
            }
            outcomeDeferred.complete(HosterOutcome.Captured(clean, contentDisposition))
        }

        try {
            webView.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message?
                ): Boolean = handleSilentPopupWindow(
                    webContext = webContext,
                    resultMsg = resultMsg,
                    originHost = originHost,
                    sessionAllowedHosts = sessionAllowedHosts,
                    blockSuperPsx = blockSuperPsx
                ) { url, disp -> completeDownload(url, disp) }
            }
            webView.setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                if (url.isNullOrBlank() || url.contains("hyperdownloadmanager", ignoreCase = true)) return@setDownloadListener
                if (isNonPkgDownload(url, contentDisposition) ||
                    looksLikePkgUrl(url, contentDisposition) ||
                    url.contains("/download", ignoreCase = true) ||
                    url.contains("fetchio", ignoreCase = true) ||
                    mimeType.orEmpty().contains("octet-stream", ignoreCase = true)
                ) {
                    completeDownload(url, contentDisposition)
                }
            }
            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                    val reqUrl = request?.url?.toString()?.trim().orEmpty()
                    if (request?.isForMainFrame == false && isSilentBlockedMediaUrl(reqUrl)) {
                        return WebResourceResponse(
                            "text/plain",
                            "UTF-8",
                            204,
                            "No Content",
                            mapOf("Cache-Control" to "no-store"),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                    if (shouldHop &&
                        request?.isForMainFrame == true &&
                        !hasOriginHopped.get() &&
                        reqUrl.trimEnd('/').equals(normalizedOrigin, ignoreCase = true)
                    ) {
                        val safeHref = Entities.escape(targetUrl)
                        val hopHtml = """
                            <!DOCTYPE html>
                            <html>
                            <head><meta name="referrer" content="no-referrer-when-downgrade"></head>
                            <body data-gt-hop="1"><a id="gt_hop" href="$safeHref">Download</a></body>
                            </html>
                        """.trimIndent()
                        return WebResourceResponse(
                            "text/html",
                            "UTF-8",
                            200,
                            "OK",
                            mapOf("Cache-Control" to "no-store"),
                            ByteArrayInputStream(hopHtml.toByteArray(Charsets.UTF_8))
                        )
                    }
                    return super.shouldInterceptRequest(view, request)
                }

                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val urlString = request?.url?.toString()?.trim().orEmpty()
                    if (urlString.isBlank()) return false
                    if (urlString.contains("hyperdownloadmanager", ignoreCase = true)) return true
                    if (isNonPkgDownload(urlString) || looksLikePkgUrl(urlString)) {
                        completeDownload(urlString)
                        return true
                    }
                    if (request?.isForMainFrame == false) return false
                    if (allowFilekeeperIntermediate && urlString.contains("filekeeper.net", ignoreCase = true)) return false
                    if (blockSuperPsx && urlString.contains("superpsx", ignoreCase = true)) return true
                    return !isDomainPermitted(urlString, originHost, sessionAllowedHosts)
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    super.onPageStarted(view, url, favicon)
                    pageLoading.set(true)
                    val safeUrl = url.orEmpty()
                    if (safeUrl.contains("hyperdownloadmanager", ignoreCase = true)) {
                        view?.stopLoading()
                        return
                    }
                    if (isNonPkgDownload(safeUrl) || looksLikePkgUrl(safeUrl)) {
                        completeDownload(safeUrl)
                        view?.stopLoading()
                        return
                    }
                    val isFk = allowFilekeeperIntermediate && safeUrl.contains("filekeeper.net", ignoreCase = true)
                    val blockedSuperPsx = blockSuperPsx && safeUrl.contains("superpsx", ignoreCase = true)
                    if (safeUrl.isNotBlank() && !isFk && (blockedSuperPsx || !isDomainPermitted(safeUrl, originHost, sessionAllowedHosts))) {
                        view?.stopLoading()
                        if (currentPageUrl.isNotBlank() && view?.url != currentPageUrl) view?.loadUrl(currentPageUrl)
                    }
                    view?.evaluateJavascript(SILENCE_MEDIA_JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    val safeUrl = url.orEmpty()
                    view?.evaluateJavascript(SILENCE_MEDIA_JS, null)
                    if (shouldHop &&
                        !hasOriginHopped.get() &&
                        safeUrl.trimEnd('/').equals(normalizedOrigin, ignoreCase = true)
                    ) {
                        hasOriginHopped.set(true)
                        pageLoading.set(true)
                        view?.evaluateJavascript("(function(){ var a=document.getElementById('gt_hop'); if(a){ a.click(); } })();", null)
                        return
                    }
                    pageLoading.set(false)
                    if (safeUrl.isNotBlank() &&
                        !looksLikePkgUrl(safeUrl) &&
                        !safeUrl.trimEnd('/').endsWith("/downloads", ignoreCase = true) &&
                        !(blockSuperPsx && safeUrl.contains("superpsx", ignoreCase = true)) &&
                        isDomainPermitted(safeUrl, originHost, sessionAllowedHosts)
                    ) {
                        currentPageUrl = safeUrl
                    }
                    view?.evaluateJavascript(
                        "(function(){try{window.dispatchEvent(new Event('resize'));window.dispatchEvent(new Event('scroll'));}catch(e){}})();",
                        null
                    )
                }

                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true) pageLoading.set(false)
                }
            }

            if (shouldHop) {
                webView.loadUrl(originUrl)
            } else {
                hasOriginHopped.set(true)
                webView.loadUrl(targetUrl)
            }

            var waitLoadMs = 0L
            while ((pageLoading.get() || !hasOriginHopped.get()) && waitLoadMs < 25_000L && !outcomeDeferred.isCompleted) {
                currentCoroutineContext().ensureActive()
                delay(300L)
                waitLoadMs += 300L
            }

            if (!outcomeDeferred.isCompleted) {
                driver(webView, pageLoading, outcomeDeferred, ::completeDownload)
            }

            val outcome = if (outcomeDeferred.isCompleted) outcomeDeferred.await() else null
            val effectiveReferer = if (blockSuperPsx) {
                ""
            } else {
                currentPageUrl.takeUnless { it.contains("superpsx", ignoreCase = true) }.orEmpty()
            }
            return@withContext finalizeOutcome(
                outcome = outcome,
                refererUrl = effectiveReferer,
                hostUsed = hostLabel,
                fallbackName = fallbackName
            )
        } finally {
            withContext(NonCancellable) {
                runCatching {
                    webView.stopLoading()
                    (webView.parent as? FrameLayout)?.removeView(webView)
                    webView.destroy()
                }
            }
        }
    }

    private suspend fun resolveFilekeeperInWebView(
        context: Context,
        filekeeperUrl: String,
        originUrl: String
    ): RenewResult = runHosterWebViewSession(
        context = context,
        targetUrl = filekeeperUrl,
        originUrl = originUrl,
        hostLabel = "Filekeeper"
    ) { webView, _, outcomeDeferred, _ ->
        var elapsed = 0L
        var clickCount = 0
        var lastClickElapsed = -3_000L
        while (elapsed < FILEKEEPER_WAIT_TIMEOUT_MS && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            when (evaluateJsResult(webView, PROBE_FILEKEEPER_JS)) {
                "UNAVAILABLE" -> {
                    outcomeDeferred.complete(HosterOutcome.Unavailable("Filekeeper indisponível"))
                    break
                }
                "READY" -> {
                    if (clickCount < 3 && (elapsed - lastClickElapsed) >= 3_000L) {
                        lastClickElapsed = elapsed
                        clickCount++
                        evaluateJsResult(webView, CLICK_FILEKEEPER_JS)
                    }
                }
                "NEED_VERIFY" -> {
                    if (elapsed == 8_000L || elapsed == 20_000L) {
                        val coords = evaluateJsResult(webView, GET_AKIRA_TURNSTILE_TAP_COORDS_JS)
                        if (coords.isNotBlank()) dispatchNativeTapOnWebView(webView, coords)
                    }
                }
            }
            delay(500L)
            elapsed += 500L
        }
    }

    private suspend fun resolveVikingInWebView(
        context: Context,
        vikingUrl: String,
        fallbackFileName: String
    ): RenewResult = runHosterWebViewSession(
        context = context,
        targetUrl = vikingUrl,
        originUrl = "",
        hostLabel = "VikingFile",
        blockSuperPsx = true,
        fallbackName = fallbackFileName
    ) { webView, pageLoading, outcomeDeferred, completeDownload ->
        var elapsed = 0L
        var captchaErrorRetries = 0
        while (elapsed < VIKING_WAIT_TIMEOUT_MS && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            val probe = evaluateJsResult(webView, VikingFileResolver.PROBE_VIKING_JS)
            when {
                probe == "REDIRECTED_ORIGIN" -> {
                    outcomeDeferred.complete(HosterOutcome.Unavailable("VikingFile redirecionou por Referer"))
                    break
                }
                probe == "UNAVAILABLE" -> {
                    outcomeDeferred.complete(HosterOutcome.Unavailable("VikingFile indisponível"))
                    break
                }
                probe.startsWith("READY_URL|") -> {
                    completeDownload(probe.removePrefix("READY_URL|").trim(), null)
                    break
                }
                probe.startsWith("CAPTCHA_ERROR|") -> {
                    val errTxt = probe.removePrefix("CAPTCHA_ERROR|").trim()
                    if (captchaErrorRetries < 2) {
                        captchaErrorRetries++
                        logInfo(context, "VikingFile $errTxt — recarregando desafio Turnstile ($captchaErrorRetries/2)...")
                        pageLoading.set(true)
                        webView.loadUrl(vikingUrl)
                        var reloadWaitMs = 0L
                        while (pageLoading.get() && reloadWaitMs < 12_000L && !outcomeDeferred.isCompleted) {
                            currentCoroutineContext().ensureActive()
                            delay(300L)
                            reloadWaitMs += 300L
                        }
                        continue
                    }
                    outcomeDeferred.complete(HosterOutcome.Unavailable(errTxt))
                    break
                }
                probe == "NEED_VERIFY" -> {
                    if (elapsed == 8_000L || elapsed == 20_000L) {
                        val coords = evaluateJsResult(webView, GET_VIKING_TURNSTILE_TAP_COORDS_JS)
                        if (coords.isNotBlank()) {
                            delay(100L)
                            val settledCoords = evaluateJsResult(webView, GET_VIKING_TURNSTILE_TAP_COORDS_JS).ifBlank { coords }
                            dispatchNativeTapOnWebView(webView, settledCoords)
                            delay(450L)
                            if (!outcomeDeferred.isCompleted &&
                                evaluateJsResult(webView, VikingFileResolver.PROBE_VIKING_JS) == "NEED_VERIFY"
                            ) {
                                val retryCoords = evaluateJsResult(webView, GET_VIKING_TURNSTILE_TAP_COORDS_JS).ifBlank { settledCoords }
                                dispatchNativeTapOnWebView(webView, retryCoords)
                            }
                        }
                    }
                }
            }
            delay(500L)
            elapsed += 500L
        }
    }

    private suspend fun resolveAkiraInWebView(
        context: Context,
        akiraUrl: String,
        originUrl: String
    ): RenewResult = runHosterWebViewSession(
        context = context,
        targetUrl = akiraUrl,
        originUrl = originUrl,
        hostLabel = "AkiraBox"
    ) { webView, pageLoading, outcomeDeferred, completeDownload ->
        var elapsed = 0L
        var clickedReadyOnce = false
        var sawCountdown = false
        var noWidgetElapsedMs = 0L
        var reloadCount = 0

        while (elapsed < AKIRA_WAIT_TIMEOUT_MS && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            val probe = evaluateJsResult(webView, PROBE_AKIRA_JS)
            when {
                probe == "RATE_LIMITED" -> {
                    outcomeDeferred.complete(HosterOutcome.RateLimited)
                    break
                }
                probe == "UNAVAILABLE" -> {
                    outcomeDeferred.complete(HosterOutcome.Unavailable("Arquivo AkiraBox indisponível"))
                    break
                }
                probe.startsWith("READY_URL|") -> {
                    completeDownload(probe.removePrefix("READY_URL|").trim(), null)
                    break
                }
                probe == "READY_CLICK" && !clickedReadyOnce -> {
                    noWidgetElapsedMs = 0L
                    clickedReadyOnce = true
                    evaluateJsResult(webView, CLICK_AKIRA_DOWNLOAD_JS)
                }
                probe.startsWith("ALERT|") -> {
                    noWidgetElapsedMs = 0L
                    val alertMsg = probe.removePrefix("ALERT|").trim()
                    val lowerAlert = alertMsg.lowercase()
                    if (lowerAlert.contains("unavailable") ||
                        lowerAlert.contains("not found") ||
                        lowerAlert.contains("deleted") ||
                        lowerAlert.contains("expired")
                    ) {
                        outcomeDeferred.complete(HosterOutcome.Unavailable(alertMsg))
                        break
                    }
                }
                probe == "NEED_VERIFY" -> {
                    noWidgetElapsedMs = 0L
                    if (elapsed == 8_000L || elapsed == 20_000L) {
                        val coords = evaluateJsResult(webView, GET_AKIRA_TURNSTILE_TAP_COORDS_JS)
                        if (coords.isNotBlank()) {
                            delay(100L)
                            val settledCoords = evaluateJsResult(webView, GET_AKIRA_TURNSTILE_TAP_COORDS_JS).ifBlank { coords }
                            dispatchNativeTapOnWebView(webView, settledCoords)
                            delay(450L)
                            if (!outcomeDeferred.isCompleted && evaluateJsResult(webView, PROBE_AKIRA_JS) == "NEED_VERIFY") {
                                val retryCoords = evaluateJsResult(webView, GET_AKIRA_TURNSTILE_TAP_COORDS_JS).ifBlank { settledCoords }
                                dispatchNativeTapOnWebView(webView, retryCoords)
                            }
                        }
                    }
                }
                probe == "NEED_VERIFY_NO_WIDGET" -> {
                    noWidgetElapsedMs += 500L
                    if (reloadCount < 1 &&
                        (noWidgetElapsedMs >= 10_000L || (sawCountdown && noWidgetElapsedMs >= 4_000L))
                    ) {
                        reloadCount++
                        noWidgetElapsedMs = 0L
                        sawCountdown = false
                        clickedReadyOnce = false
                        logInfo(context, "AkiraBox: widget Turnstile ausente/resetado; recarregando...")
                        pageLoading.set(true)
                        webView.loadUrl(akiraUrl)
                        var reloadWaitMs = 0L
                        while (pageLoading.get() && reloadWaitMs < 15_000L && !outcomeDeferred.isCompleted) {
                            currentCoroutineContext().ensureActive()
                            delay(300L)
                            reloadWaitMs += 300L
                        }
                        continue
                    }
                }
                probe == "COUNTDOWN" -> {
                    sawCountdown = true
                    noWidgetElapsedMs = 0L
                }
                else -> {
                    noWidgetElapsedMs = 0L
                }
            }
            delay(500L)
            elapsed += 500L
        }
    }

    private suspend fun resolveMochaSingleInWebView(
        context: Context,
        mochaUrl: String,
        originUrl: String
    ): RenewResult = runHosterWebViewSession(
        context = context,
        targetUrl = mochaUrl,
        originUrl = originUrl,
        hostLabel = "Mocha",
        allowFilekeeperIntermediate = true
    ) { webView, _, outcomeDeferred, _ ->
        var readyWaitMs = 0L
        var turnstileOpen = false
        while (readyWaitMs < 20_000L && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            when (evaluateJsResult(webView, PROBE_HOSTER_BUTTON_JS)) {
                "READY" -> break
                "RATE_LIMITED" -> {
                    outcomeDeferred.complete(HosterOutcome.RateLimited)
                    return@runHosterWebViewSession
                }
                "TURNSTILE_OPEN" -> {
                    turnstileOpen = true
                    break
                }
                "UNAVAILABLE" -> {
                    outcomeDeferred.complete(HosterOutcome.Unavailable("Link Mocha indisponível"))
                    return@runHosterWebViewSession
                }
            }
            delay(400L)
            readyWaitMs += 400L
        }

        suspend fun triggerMochaClick(): String {
            val initialProbe = evaluateJsResult(webView, GET_HOSTER_BUTTON_TAP_COORDS_JS)
            if (initialProbe == "TURNSTILE_ALREADY_OPEN") return "TURNSTILE_ALREADY_OPEN"
            if (initialProbe.contains('|')) {
                delay(120L)
                val settled = evaluateJsResult(webView, GET_HOSTER_BUTTON_TAP_COORDS_JS)
                if (settled == "TURNSTILE_ALREADY_OPEN") return "TURNSTILE_ALREADY_OPEN"
                val target = if (settled.contains('|')) settled else initialProbe
                val label = target.substringBefore('|').ifBlank { "btn" }
                val coords = target.substringAfter('|').trim()
                if (coords.contains(',')) {
                    dispatchNativeTapOnWebView(webView, coords)
                    return "TAPPED_${label}_$coords"
                }
            }
            return evaluateJsResult(webView, CLICK_HOSTER_BUTTON_JS)
        }

        if (!outcomeDeferred.isCompleted && !turnstileOpen) {
            val early = withTimeoutOrNull(MOCHA_PRE_CLICK_DELAY_MS) { outcomeDeferred.await() }
            if (early == null) {
                for (clickIdx in 1..CONSECUTIVE_CLICK_COUNT) {
                    if (outcomeDeferred.isCompleted) break
                    val res = triggerMochaClick()
                    if (res == "TURNSTILE_ALREADY_OPEN") break
                    if (clickIdx < CONSECUTIVE_CLICK_COUNT) {
                        val hit = withTimeoutOrNull(CONSECUTIVE_CLICK_INTERVAL_MS) { outcomeDeferred.await() }
                        if (hit != null) break
                    }
                }
            }
        }

        var elapsed = 0L
        var recovery = 0
        while (elapsed < POST_CLICKS_WAIT_MS && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            delay(500L)
            elapsed += 500L
            if (elapsed % 2_500L == 0L) {
                when (evaluateJsResult(webView, PROBE_HOSTER_BUTTON_JS)) {
                    "RATE_LIMITED" -> {
                        outcomeDeferred.complete(HosterOutcome.RateLimited)
                        break
                    }
                    "TURNSTILE_OPEN" -> if (elapsed == 7_500L || elapsed == 15_000L) {
                        val coords = evaluateJsResult(webView, GET_MOCHA_TURNSTILE_TAP_COORDS_JS)
                        if (coords.isNotBlank()) dispatchNativeTapOnWebView(webView, coords)
                    }
                    "TURNSTILE_ERR" -> break
                    "READY" -> if ((elapsed == 7_500L || elapsed == 15_000L) && recovery < MAX_EXTRA_RECOVERY_CLICKS) {
                        recovery++
                        triggerMochaClick()
                    }
                }
            }
        }
    }

    private suspend fun resolveMochaFolderInWebView(
        context: Context,
        mochaUrl: String,
        originUrl: String,
        req: RenewRequest
    ): RenewResult = runHosterWebViewSession(
        context = context,
        targetUrl = mochaUrl,
        originUrl = originUrl,
        hostLabel = "Mocha Pasta",
        fallbackName = req.fileName
    ) { webView, _, outcomeDeferred, _ ->
        var readyWaitMs = 0L
        var ready = false
        while (readyWaitMs < 20_000L && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            when (evaluateJsResult(webView, PROBE_FOLDER_READY_JS)) {
                "RATE_LIMITED" -> {
                    outcomeDeferred.complete(HosterOutcome.RateLimited)
                    return@runHosterWebViewSession
                }
                "UNAVAILABLE" -> {
                    outcomeDeferred.complete(HosterOutcome.Unavailable("Pasta Mocha indisponível"))
                    return@runHosterWebViewSession
                }
                "READY", "NEED_EXPAND" -> {
                    ready = true
                    break
                }
            }
            delay(400L)
            readyWaitMs += 400L
        }
        if (!ready || outcomeDeferred.isCompleted) return@runHosterWebViewSession

        repeat(4) {
            val expanded = evaluateJsResult(webView, EXPAND_ALL_FOLDERS_JS).toIntOrNull() ?: 0
            if (expanded <= 0) return@repeat
            delay(350L)
        }

        val tapCoordsScript = buildGetBestMochaFolderEntryTapCoordsJs(req)
        val clickScript = buildClickBestMochaFolderEntryJs(req)

        suspend fun triggerFolderEntryClick(): String {
            val initialProbe = evaluateJsResult(webView, tapCoordsScript)
            if (initialProbe == "TURNSTILE_ALREADY_OPEN" ||
                initialProbe == "ENTRY_NOT_FOUND" ||
                initialProbe == "ENTRY_DISABLED"
            ) {
                return initialProbe
            }
            if (initialProbe.startsWith("TAP|")) {
                delay(120L)
                val settled = evaluateJsResult(webView, tapCoordsScript)
                if (settled == "TURNSTILE_ALREADY_OPEN" ||
                    settled == "ENTRY_NOT_FOUND" ||
                    settled == "ENTRY_DISABLED"
                ) {
                    return settled
                }
                val target = if (settled.startsWith("TAP|")) settled else initialProbe
                val coords = target.removePrefix("TAP|").trim()
                if (coords.contains(',')) {
                    dispatchNativeTapOnWebView(webView, coords)
                    return "TAPPED_FOLDER_ENTRY_$coords"
                }
            }
            return evaluateJsResult(webView, clickScript)
        }

        val preWait = withTimeoutOrNull(MOCHA_PRE_CLICK_DELAY_MS) { outcomeDeferred.await() }
        if (preWait == null) {
            for (clickIdx in 1..CONSECUTIVE_CLICK_COUNT) {
                if (outcomeDeferred.isCompleted) break
                val res = triggerFolderEntryClick()
                if (res == "TURNSTILE_ALREADY_OPEN" || res == "ENTRY_NOT_FOUND") break
                if (clickIdx < CONSECUTIVE_CLICK_COUNT) {
                    val hit = withTimeoutOrNull(CONSECUTIVE_CLICK_INTERVAL_MS) { outcomeDeferred.await() }
                    if (hit != null) break
                }
            }
        }

        var elapsed = 0L
        var recovery = 0
        while (elapsed < FOLDER_POST_CLICKS_WAIT_MS && !outcomeDeferred.isCompleted) {
            currentCoroutineContext().ensureActive()
            delay(500L)
            elapsed += 500L
            if (elapsed % 2_500L == 0L) {
                when (evaluateJsResult(webView, PROBE_FOLDER_READY_JS)) {
                    "RATE_LIMITED" -> {
                        outcomeDeferred.complete(HosterOutcome.RateLimited)
                        break
                    }
                    "TURNSTILE_OPEN" -> if (elapsed == 7_500L || elapsed == 15_000L) {
                        val coords = evaluateJsResult(webView, GET_MOCHA_TURNSTILE_TAP_COORDS_JS)
                        if (coords.isNotBlank()) dispatchNativeTapOnWebView(webView, coords)
                    }
                    "TURNSTILE_ERR" -> break
                    "READY" -> if ((elapsed == 7_500L || elapsed == 15_000L) && recovery < MAX_EXTRA_RECOVERY_CLICKS) {
                        recovery++
                        triggerFolderEntryClick()
                    }
                }
            }
        }
    }

    private suspend fun evaluateJsResult(webView: WebView, script: String): String {
        val deferred = CompletableDeferred<String>()
        webView.evaluateJavascript(script) { value ->
            val unquoted = runCatching {
                if (value == null || value == "null") "" else JSONObject("{\"v\":$value}").optString("v", "")
            }.getOrElse { value?.trim('"').orEmpty() }
            deferred.complete(unquoted)
        }
        return withTimeoutOrNull(3_000L) { deferred.await() } ?: "TIMEOUT"
    }

    private fun dispatchNativeTapOnWebView(webView: WebView, coordsCsv: String) {
        val parts = coordsCsv.split(',')
        if (parts.size != 2) return
        val x = parts[0].trim().toFloatOrNull() ?: return
        val y = parts[1].trim().toFloatOrNull() ?: return
        if (x <= 0f || y <= 0f) return
        val w = webView.width.takeIf { it >= 100 }?.toFloat() ?: 1080f
        val h = webView.height.takeIf { it >= 100 }?.toFloat() ?: 1920f
        val clampedX = x.coerceIn(4f, w - 4f)
        val clampedY = y.coerceIn(4f, h - 4f)
        val downTime = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, clampedX, clampedY, 0)
        val up = MotionEvent.obtain(downTime, downTime + 45L, MotionEvent.ACTION_UP, clampedX, clampedY, 0)
        try {
            webView.dispatchTouchEvent(down)
            webView.dispatchTouchEvent(up)
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private suspend fun finalizeOutcome(
        outcome: HosterOutcome?,
        refererUrl: String,
        hostUsed: String,
        fallbackName: String = "download.pkg"
    ): RenewResult {
        return when (outcome) {
            null -> RenewResult(success = false, error = "Tempo esgotado no servidor $hostUsed.")
            is HosterOutcome.RateLimited -> RenewResult(success = false, error = "$hostUsed atingiu limite temporário de downloads.")
            is HosterOutcome.Unavailable -> RenewResult(success = false, error = outcome.reason)
            is HosterOutcome.NonPkg -> RenewResult(success = false, error = "Arquivo capturado não é PKG (${outcome.nameOrUrl}).")
            is HosterOutcome.Captured -> {
                runCatching { CookieManager.getInstance().flush() }
                val resolvedUrl = resolveDirectRedirectUrl(outcome.url, refererUrl)
                val dispName = extractFilenameFromDisposition(outcome.contentDisposition)
                val guessed = URLUtil.guessFileName(resolvedUrl, outcome.contentDisposition, null).trim()
                val fileName = dispName.takeIf { it.isNotBlank() }
                    ?: guessed.takeIf { it.isNotBlank() && it != "download.bin" }
                    ?: Uri.parse(resolvedUrl).lastPathSegment?.substringBefore('?')?.takeIf { it.isNotBlank() }
                    ?: fallbackName.ifBlank { "download.pkg" }
                if (FilekeeperResolver.hasNonPkgExtension(fileName) || FilekeeperResolver.hasNonPkgExtension(resolvedUrl)) {
                    RenewResult(success = false, error = "Arquivo capturado não é PKG ($fileName).")
                } else {
                    RenewResult(
                        success = true,
                        newUrl = resolvedUrl,
                        hostUsed = hostUsed,
                        detectedFileName = fileName,
                        refererUrl = refererUrl
                    )
                }
            }
        }
    }

    private suspend fun resolveDirectRedirectUrl(downloadUrl: String, referer: String): String {
        if (looksLikePkgUrl(downloadUrl)) return downloadUrl
        return withContext(Dispatchers.IO) {
            runCatching {
                var current = downloadUrl
                repeat(4) {
                    val conn = (URL(current).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 8_000
                        readTimeout = 8_000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", activeWebViewUserAgent)
                        setRequestProperty("Range", "bytes=0-0")
                        if (referer.isNotBlank()) setRequestProperty("Referer", referer)
                        runCatching { CookieManager.getInstance().getCookie(current) }
                            .getOrNull()?.takeIf { it.isNotBlank() }
                            ?.let { setRequestProperty("Cookie", it) }
                    }
                    try {
                        val code = conn.responseCode
                        val loc = conn.getHeaderField("Location")?.trim().orEmpty()
                        if (code in 300..399 && loc.isNotBlank()) {
                            val next = URL(URL(current), loc).toString()
                            current = next
                            if (looksLikePkgUrl(next) || FilekeeperResolver.hasNonPkgExtension(next)) return@runCatching next
                        } else {
                            return@runCatching current
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
                current
            }.getOrDefault(downloadUrl)
        }
    }

    // ==================== API WORKER RENEW PATCH ====================

    private fun patchFirebaseCatalogUrlAsync(
        context: Context,
        catalogIndex: String,
        newUrl: String,
        cusa: String = "",
        fileName: String = ""
    ) {
        val cleanIdx = catalogIndex.trim()
        if (cleanIdx.isBlank() || newUrl.isBlank()) return
        Thread {
            runCatching {
                val payload = JSONObject()
                    .put("url", newUrl)
                    .apply { if (cusa.isNotBlank()) put("cusa", cusa.trim().uppercase()) }
                    .apply { if (fileName.isNotBlank()) put("fileName", fileName.trim()) }
                    .toString()
                val url = "${GtSecurityVault.API_BASE_URL}/renew/$cleanIdx"
                val reqBuilder = Request.Builder()
                    .url(url)
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                GtSecurityVault.signRequestHeaders(context, reqBuilder, "POST", url)
                GtSecurityVault.getApiHttpClient().newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        logInfo(context, "API Worker /renew/$cleanIdx atualizado com o novo link.")
                    } else {
                        logWarn(context, "API Worker /renew/$cleanIdx retornou HTTP ${resp.code}.")
                    }
                }
            }.onFailure { e ->
                logWarn(context, "Falha ao enviar renovação à API: ${e.message}")
            }
        }.start()
    }

    // ==================== UTILITÁRIOS DE DOMÍNIO & JS ====================

    private fun isHttpOrHttps(url: String): Boolean =
        url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)

    private fun isFilekeeperLike(url: String): Boolean =
        url.contains("filekeeper.net", ignoreCase = true) || url.contains("/go/filek", ignoreCase = true)

    private fun isVikingLike(url: String): Boolean =
        url.contains("vikingfile.", ignoreCase = true) || url.contains("vik1ngf1le.", ignoreCase = true) || url.contains("/go/viki", ignoreCase = true)

    private fun isAkiraLike(url: String): Boolean =
        url.contains("akirabox.", ignoreCase = true) || url.contains("/go/akira", ignoreCase = true)

    private fun isMochaLike(url: String): Boolean =
        url.contains("mocha.my", ignoreCase = true) || url.contains("/go/mocha", ignoreCase = true)

    private fun isSupportedHosterUrl(url: String): Boolean =
        isFilekeeperLike(url) || isVikingLike(url) || isAkiraLike(url) || isMochaLike(url)

    private fun isDomainPermitted(url: String, sourceHost: String, sessionAllowedHosts: Set<String>): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull().orEmpty()
        if (host.isBlank()) return true
        val isSource = sourceHost.isNotEmpty() && (host.contains(sourceHost) || sourceHost.contains(host))
        val isSession = sessionAllowedHosts.any { allowed -> host.contains(allowed) || allowed.contains(host) }
        val isKnownCdn = host.contains("superpsx") ||
            host.contains("filekeeper") ||
            host.contains("vikingfile") ||
            host.contains("vik1ngf1le") ||
            host.contains("fetchio") ||
            host.contains("dlproxy") ||
            host.contains("akirabox") ||
            host.contains("mocha") ||
            host.contains("matchaup") ||
            host.contains("zeppla") ||
            host.contains("cloudflare") ||
            host.contains("challenges.cloudflare") ||
            host.contains("hcaptcha")
        return isSource || isSession || isKnownCdn
    }

    private fun extractFilenameFromDisposition(contentDisposition: String?): String {
        val raw = contentDisposition.orEmpty()
        if (raw.isBlank()) return ""
        val starMatch = Regex("filename\\*=UTF-8''([^;\\r\\n]+)", RegexOption.IGNORE_CASE).find(raw)
        if (starMatch != null) {
            return runCatching { Uri.decode(starMatch.groupValues[1].trim().trim('"')) }
                .getOrDefault(starMatch.groupValues[1].trim().trim('"'))
        }
        val plainMatch = Regex("filename=\"?([^\";\\r\\n]+)\"?", RegexOption.IGNORE_CASE).find(raw)
        return plainMatch?.groupValues?.get(1)?.trim().orEmpty()
    }

    private fun isNonPkgDownload(url: String, contentDisposition: String? = null): Boolean {
        val dispName = extractFilenameFromDisposition(contentDisposition)
        if (dispName.isNotBlank() && FilekeeperResolver.hasNonPkgExtension(dispName)) return true
        return FilekeeperResolver.hasNonPkgExtension(url)
    }

    private fun looksLikePkgUrl(url: String, contentDisposition: String? = null): Boolean {
        if (!isHttpOrHttps(url)) return false
        val clean = url.substringBefore("?").lowercase()
        val lower = url.lowercase()
        val disp = contentDisposition.orEmpty().lowercase()
        return clean.endsWith(".pkg") || lower.contains(".pkg?") || lower.contains("%2epkg") || disp.contains(".pkg")
    }

    private fun buildBestMochaFolderEntryFinderJs(req: RenewRequest): String {
        val qFile = JSONObject.quote(req.fileName.trim().lowercase())
        val qCusa = JSONObject.quote(req.cusa.trim().lowercase())
        val qVer = JSONObject.quote(req.version.trim().lowercase().removePrefix("v"))
        val qType = JSONObject.quote(req.type.trim().uppercase())
        return """
            const targetFile = $qFile;
            const targetCusa = $qCusa;
            const targetVer = $qVer;
            const targetType = $qType;
            const downloadBtns = Array.from(document.querySelectorAll('button[title="Download"]'));
            let chosen = null;
            let bestScore = -9999;
            for (const btn of downloadBtns) {
                const row = btn.closest('div.flex.items-center') || btn.parentElement;
                if (!row) continue;
                const nameEl = row.querySelector('span.flex-1') || row.querySelector('span.truncate');
                const rowName = ((nameEl && (nameEl.innerText || nameEl.textContent)) || '').replace(/\s+/g, ' ').trim().toLowerCase();
                if (!rowName || !rowName.endsWith('.pkg')) continue;
                let score = 0;
                if (targetFile && rowName === targetFile) score += 200;
                if (targetFile && rowName.includes(targetFile.replace(/\.pkg$/, ''))) score += 80;
                if (targetCusa && rowName.includes(targetCusa)) score += 40;
                if (targetVer && rowName.includes(targetVer)) score += 20;
                const isUpd = rowName.includes('-a010') || rowName.includes('update') || rowName.includes('patch');
                const isDlc = rowName.includes('dlc') || rowName.includes('unlocker');
                if (targetType === 'UPDATE') score += (isUpd ? 30 : -20);
                else if (targetType === 'DLC') score += (isDlc ? 30 : -20);
                else score += ((!isUpd && !isDlc) ? 30 : -20);
                if (score > bestScore) { bestScore = score; chosen = btn; }
            }
        """.trimIndent()
    }

    private fun buildGetBestMochaFolderEntryTapCoordsJs(req: RenewRequest): String {
        val finder = buildBestMochaFolderEntryFinderJs(req)
        return """
            (function() {
                const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
                if (bodyText.includes('protected by cloudflare turnstile') ||
                    document.querySelector('iframe[src*="challenges.cloudflare.com"]')) {
                    return 'TURNSTILE_ALREADY_OPEN';
                }
                $finder
                if (!chosen) return 'ENTRY_NOT_FOUND';
                if (chosen.disabled) return 'ENTRY_DISABLED';
                try { chosen.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
                const r = chosen.getBoundingClientRect();
                if (r.width <= 4 || r.height <= 4) return 'OFFSCREEN';
                const dpr = window.devicePixelRatio || 1;
                const x = Math.round((r.left + r.width * 0.5) * dpr);
                const y = Math.round((r.top + r.height * 0.5) * dpr);
                return 'TAP|' + x + ',' + y;
            })();
        """.trimIndent()
    }

    private fun buildClickBestMochaFolderEntryJs(req: RenewRequest): String {
        val finder = buildBestMochaFolderEntryFinderJs(req)
        return """
            (function() {
                const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
                if (bodyText.includes('protected by cloudflare turnstile') ||
                    document.querySelector('iframe[src*="challenges.cloudflare.com"]')) {
                    return 'TURNSTILE_ALREADY_OPEN';
                }
                $finder
                if (!chosen) return 'ENTRY_NOT_FOUND';
                if (chosen.disabled) return 'ENTRY_DISABLED';
                try { chosen.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
                try { chosen.focus(); } catch (e) {}
                try {
                    const rect = chosen.getBoundingClientRect();
                    const cx = rect.left + rect.width / 2;
                    const cy = rect.top + rect.height / 2;
                    ['pointerdown', 'mousedown', 'mouseup', 'pointerup'].forEach(evt => {
                        chosen.dispatchEvent(new MouseEvent(evt, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy }));
                    });
                } catch (e) {}
                try { chosen.click(); return 'CLICKED_FOLDER_ENTRY'; } catch (e) {}
                return 'CLICK_ERR';
            })();
        """.trimIndent()
    }

    private val PROBE_HOSTER_BUTTON_JS = """
        (function() {
            if ((document.body && document.body.getAttribute('data-gt-hop') === '1') || document.getElementById('gt_hop')) return 'WAITING';
            const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
            if (bodyText.includes('slow down a little') || bodyText.includes('too many download links from your connection')) return 'RATE_LIMITED';
            const hasTurnstileModal = bodyText.includes('protected by cloudflare turnstile') || !!document.querySelector('iframe[src*="challenges.cloudflare.com"]');
            if (hasTurnstileModal) {
                if (bodyText.includes('verification failed') || bodyText.includes('verification error')) return 'TURNSTILE_ERR';
                return 'TURNSTILE_OPEN';
            }
            if (bodyText.includes('link unavailable') || bodyText.includes('share not found')) return 'UNAVAILABLE';
            function isVisible(el) {
                if (!el) return false;
                const style = window.getComputedStyle(el);
                if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
                const r = el.getBoundingClientRect();
                return r.width > 0 && r.height > 0;
            }
            const candidates = Array.from(document.querySelectorAll('a, button, [role="button"], input[type="button"], input[type="submit"]')).filter(el => el.id !== 'gt_hop' && isVisible(el));
            const exactBtn = candidates.find(el => {
                const txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                return txt === 'download file' || txt === 'download' || txt === 'free download' || txt === 'start download' || txt === 'download now' || txt === 'baixar';
            });
            if (exactBtn) return 'READY';
            const looseBtn = candidates.find(el => {
                const txt = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                const href = (el.getAttribute('href') || '').toLowerCase();
                const title = (el.getAttribute('title') || '').toLowerCase();
                if (title.includes('download manager') || title.includes('direct link') || href.includes('hyperdownloadmanager')) return false;
                return txt.includes('download') || txt.includes('baixar') || href.includes('.pkg') || href.includes('/download');
            });
            return looseBtn ? 'READY' : 'WAITING';
        })();
    """.trimIndent()

    private val GET_HOSTER_BUTTON_TAP_COORDS_JS = """
        (function() {
            if ((document.body && document.body.getAttribute('data-gt-hop') === '1') || document.getElementById('gt_hop')) return '';
            const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
            if (bodyText.includes('protected by cloudflare turnstile') ||
                document.querySelector('iframe[src*="challenges.cloudflare.com"]')) {
                return 'TURNSTILE_ALREADY_OPEN';
            }
            function isVisible(el) {
                if (!el) return false;
                const style = window.getComputedStyle(el);
                if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
                const r = el.getBoundingClientRect();
                return r.width > 0 && r.height > 0;
            }
            function findTarget() {
                const all = Array.from(document.querySelectorAll('a, button, [role="button"], input[type="button"], input[type="submit"], [onclick]'))
                    .filter(el => el.id !== 'gt_hop' && isVisible(el));
                const exactPriority = ['download file', 'start download', 'free download', 'download now', 'download', 'baixar'];
                for (const wanted of exactPriority) {
                    const match = all.find(el => (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase() === wanted);
                    if (match) return [match, wanted];
                }
                const byHref = all.find(el => {
                    const h = (el.getAttribute('href') || '').toLowerCase();
                    return !h.includes('hyperdownloadmanager') && (h.includes('.pkg') || h.includes('/download'));
                });
                if (byHref) return [byHref, 'href'];
                const byText = all.find(el => {
                    const t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                    const title = (el.getAttribute('title') || '').toLowerCase();
                    const href = (el.getAttribute('href') || '').toLowerCase();
                    if (title.includes('download manager') || title.includes('direct link') || href.includes('hyperdownloadmanager')) return false;
                    return t.includes('download') || t.includes('baixar') || t.includes('continue');
                });
                if (byText) return [byText, 'text'];
                return null;
            }
            const found = findTarget();
            if (!found) return '';
            const el = found[0];
            const label = found[1];
            try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            const r = el.getBoundingClientRect();
            if (r.width <= 4 || r.height <= 4) return '';
            const dpr = window.devicePixelRatio || 1;
            const x = Math.round((r.left + r.width * 0.5) * dpr);
            const y = Math.round((r.top + r.height * 0.5) * dpr);
            return label + '|' + x + ',' + y;
        })();
    """.trimIndent()

    private val CLICK_HOSTER_BUTTON_JS = """
        (function() {
            if ((document.body && document.body.getAttribute('data-gt-hop') === '1') || document.getElementById('gt_hop')) return 'NOT_FOUND';
            const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
            if (bodyText.includes('protected by cloudflare turnstile') || document.querySelector('iframe[src*="challenges.cloudflare.com"]')) return 'TURNSTILE_ALREADY_OPEN';
            function isVisible(el) {
                if (!el) return false;
                const style = window.getComputedStyle(el);
                if (!style || style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
                const r = el.getBoundingClientRect();
                return r.width > 0 && r.height > 0;
            }
            function fireClick(el, label) {
                const target = (el.getAttribute('target') || '').toLowerCase();
                if (target === '_blank' || target === '_new') try { el.removeAttribute('target'); } catch (e) {}
                try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
                try { el.focus(); } catch (e) {}
                try {
                    const rect = el.getBoundingClientRect();
                    const cx = rect.left + rect.width / 2;
                    const cy = rect.top + rect.height / 2;
                    ['pointerdown', 'mousedown', 'mouseup', 'pointerup'].forEach(evt => {
                        el.dispatchEvent(new MouseEvent(evt, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy }));
                    });
                } catch (e) {}
                try { el.click(); return 'CLICKED_' + label; } catch (e) {}
                return 'CLICK_ERR';
            }
            const all = Array.from(document.querySelectorAll('a, button, [role="button"], input[type="button"], input[type="submit"], [onclick]')).filter(el => el.id !== 'gt_hop' && isVisible(el));
            const exactPriority = ['download file', 'start download', 'free download', 'download now', 'download', 'baixar'];
            for (const wanted of exactPriority) {
                const match = all.find(el => (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase() === wanted);
                if (match) return fireClick(match, wanted);
            }
            const byHref = all.find(el => {
                const h = (el.getAttribute('href') || '').toLowerCase();
                return !h.includes('hyperdownloadmanager') && (h.includes('.pkg') || h.includes('/download'));
            });
            if (byHref) return fireClick(byHref, 'href');
            const byText = all.find(el => {
                const t = (el.innerText || el.textContent || el.value || '').replace(/\s+/g, ' ').trim().toLowerCase();
                const title = (el.getAttribute('title') || '').toLowerCase();
                const href = (el.getAttribute('href') || '').toLowerCase();
                if (title.includes('download manager') || title.includes('direct link') || href.includes('hyperdownloadmanager')) return false;
                return t.includes('download') || t.includes('baixar') || t.includes('continue');
            });
            if (byText) return fireClick(byText, 'text');
            return 'NOT_FOUND';
        })();
    """.trimIndent()

    private val PROBE_FOLDER_READY_JS = """
        (function() {
            if ((document.body && document.body.getAttribute('data-gt-hop') === '1') || document.getElementById('gt_hop')) return 'WAITING';
            const bodyText = ((document.body && document.body.innerText) || '').toLowerCase();
            if (bodyText.includes('slow down a little') ||
                bodyText.includes('too many download links from your connection') ||
                bodyText.includes('too many requests')) return 'RATE_LIMITED';
            const hasTurnstileModal = bodyText.includes('protected by cloudflare turnstile') || !!document.querySelector('iframe[src*="challenges.cloudflare.com"]');
            if (hasTurnstileModal) {
                if (bodyText.includes('verification failed') || bodyText.includes('verification error')) return 'TURNSTILE_ERR';
                return 'TURNSTILE_OPEN';
            }
            if (bodyText.includes('link unavailable') ||
                bodyText.includes('share not found') ||
                bodyText.includes('share expired') ||
                bodyText.includes('this folder is empty')) return 'UNAVAILABLE';
            if (bodyText.includes('loading folder contents')) return 'LOADING';
            if (document.querySelectorAll('button[title="Download"]').length > 0) return 'READY';
            return document.querySelectorAll('button[type="button"]:not([title])').length > 0 ? 'NEED_EXPAND' : 'WAITING';
        })();
    """.trimIndent()

    private val GET_MOCHA_TURNSTILE_TAP_COORDS_JS = """
        (function() {
            const dpr = window.devicePixelRatio || 1;
            const iframe = document.querySelector('iframe[src*="challenges.cloudflare.com"]');
            if (!iframe) return '';
            try { iframe.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            const r = iframe.getBoundingClientRect();
            if (r.width > 20 && r.height > 20) {
                const x = Math.round((r.left + Math.min(34, r.width * 0.14)) * dpr);
                const y = Math.round((r.top + r.height * 0.5) * dpr);
                return x + ',' + y;
            }
            return '';
        })();
    """.trimIndent()

    private val PROBE_AKIRA_JS = """
        (function() {
            if ((document.body && document.body.getAttribute('data-gt-hop') === '1') || document.getElementById('gt_hop')) return 'WAITING';
            const bodyText = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim();
            const lower = bodyText.toLowerCase();
            const titleLower = (document.title || '').toLowerCase();
            if (lower.includes('slow down a little') ||
                lower.includes('too many download links from your connection') ||
                lower.includes('too many download links')) {
                return 'RATE_LIMITED';
            }
            if (lower.includes('this file is unavailable') ||
                lower.includes('file was removed') ||
                lower.includes('has been deleted') ||
                lower.includes('file not found') ||
                lower.includes('file does not exist') ||
                lower.includes('404 not found') ||
                titleLower === 'not found' ||
                titleLower.includes('404') ||
                titleLower.includes('file not found') ||
                titleLower.includes('page not found') ||
                titleLower.includes('not found - akira') ||
                titleLower.includes('not found | akira')) {
                return 'UNAVAILABLE';
            }

            const box = document.getElementById('download-button');
            const dl = document.getElementById('download') || document.querySelector('a.download-button');
            if (box) {
                try { box.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            } else if (dl) {
                try { dl.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            }

            if (dl) {
                const href = (dl.getAttribute('href') || '').trim();
                const hrefLower = href.toLowerCase();
                const ariaDisabled = (dl.getAttribute('aria-disabled') || '').toLowerCase();
                const isReadyClass = dl.classList && dl.classList.contains('download-ready');
                if (hrefLower.startsWith('http') &&
                    !hrefLower.includes('hyperdownloadmanager') &&
                    (isReadyClass || ariaDisabled !== 'true')) {
                    return 'READY_URL|' + href;
                }
            }

            const alertEl = document.getElementById('download-alert');
            if (alertEl) {
                const alertTxt = (alertEl.innerText || alertEl.textContent || '').replace(/\s+/g, ' ').trim();
                const alertLower = alertTxt.toLowerCase();
                if (alertLower.includes('tick the box') || alertLower.includes('verify') || alertLower.includes('captcha')) {
                    const hasWidget = !!document.querySelector('#download-button iframe[src*="challenges.cloudflare.com"], iframe[src*="challenges.cloudflare.com"]');
                    return hasWidget ? 'NEED_VERIFY' : 'NEED_VERIFY_NO_WIDGET';
                }
                if (alertLower.includes('generating link') || alertLower.includes('preparing')) {
                    return 'COUNTDOWN';
                }
                if (alertTxt.length > 0) {
                    return 'ALERT|' + alertTxt.slice(0, 180);
                }
            }

            const hasTurnstileIframe = !!document.querySelector('#download-button iframe[src*="challenges.cloudflare.com"], iframe[src*="challenges.cloudflare.com"]');
            if (dl) {
                const dlTxt = (dl.innerText || dl.textContent || '').replace(/\s+/g, ' ').trim().toLowerCase();
                const ariaDisabled = (dl.getAttribute('aria-disabled') || '').toLowerCase();
                if (dlTxt.includes('generating link') || dlTxt.includes('preparing')) return 'COUNTDOWN';
                if (hasTurnstileIframe) return 'NEED_VERIFY';
                if (dlTxt.includes('tick the box') || dlTxt.includes('verify') || dlTxt.includes('captcha')) return 'NEED_VERIFY_NO_WIDGET';
                if (ariaDisabled !== 'true' && (dlTxt === 'download' || dlTxt === 'download file')) return 'READY_CLICK';
            }

            if (hasTurnstileIframe) return 'NEED_VERIFY';
            if (lower.includes('tick the box above first')) return 'NEED_VERIFY_NO_WIDGET';
            if (lower.includes('generating link') || lower.includes('preparing')) return 'COUNTDOWN';
            return 'WAITING';
        })();
    """.trimIndent()

    private val CLICK_AKIRA_DOWNLOAD_JS = """
        (function() {
            const dl = document.getElementById('download') || document.querySelector('a.download-ready, a.download-button');
            if (!dl) return 'NOT_FOUND';
            const href = (dl.getAttribute('href') || '').trim();
            if (href.toLowerCase().includes('hyperdownloadmanager')) return 'BLOCKED_BANNER';
            try { dl.removeAttribute('target'); } catch (e) {}
            try { dl.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            try {
                const r = dl.getBoundingClientRect();
                const cx = r.left + r.width / 2;
                const cy = r.top + r.height / 2;
                ['pointerdown', 'mousedown', 'mouseup', 'pointerup'].forEach(evt => {
                    dl.dispatchEvent(new MouseEvent(evt, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy }));
                });
            } catch (e) {}
            try { dl.click(); return 'CLICKED_AKIRA'; } catch (e) {}
            return 'CLICK_ERR';
        })();
    """.trimIndent()

    private val GET_AKIRA_TURNSTILE_TAP_COORDS_JS = """
        (function() {
            const dpr = window.devicePixelRatio || 1;
            const iframe = document.querySelector('#download-button iframe[src*="challenges.cloudflare.com"], iframe[src*="challenges.cloudflare.com"]');
            if (iframe) {
                try { iframe.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
                const r = iframe.getBoundingClientRect();
                if (r.width > 20 && r.height > 20) {
                    const x = Math.round((r.left + Math.min(34, r.width * 0.14)) * dpr);
                    const y = Math.round((r.top + r.height * 0.5) * dpr);
                    return x + ',' + y;
                }
            }
            return '';
        })();
    """.trimIndent()

    private val PROBE_FILEKEEPER_JS = """
        (function() {
            if ((document.body && document.body.getAttribute('data-gt-hop') === '1') || document.getElementById('gt_hop')) return 'WAITING';
            const bodyText = ((document.body && document.body.innerText) || '').replace(/\s+/g, ' ').trim();
            const lower = bodyText.toLowerCase();
            const titleLower = (document.title || '').toLowerCase();
            if (lower.includes('file not found') || lower.includes('file was deleted') || lower.includes('has been deleted') || lower.includes('link unavailable') || lower.includes('file is unavailable') || titleLower.includes('404')) return 'UNAVAILABLE';
            const cd = document.getElementById('download-countdown');
            if (cd && (cd.getAttribute('data-has-password') || '').toLowerCase() === 'true') return 'UNAVAILABLE';
            const dlBtn = document.getElementById('download-button');
            if (dlBtn) {
                const style = window.getComputedStyle(dlBtn);
                const r = dlBtn.getBoundingClientRect();
                if (style && style.display !== 'none' && style.visibility !== 'hidden' && r.width > 0 && r.height > 0) return 'READY';
            }
            const dlLink = document.getElementById('download-link');
            if (dlLink) {
                const style = window.getComputedStyle(dlLink);
                const r = dlLink.getBoundingClientRect();
                if (style && style.display !== 'none' && style.visibility !== 'hidden' && r.width > 0 && r.height > 0) return 'READY';
            }
            if (document.querySelector('iframe[src*="challenges.cloudflare.com"]')) return 'NEED_VERIFY';
            if (document.getElementById('countdown-number') || lower.includes('preparing your download')) return 'COUNTDOWN';
            return 'WAITING';
        })();
    """.trimIndent()

    private val CLICK_FILEKEEPER_JS = """
        (function() {
            const el = document.getElementById('download-button') || document.getElementById('download-link');
            if (!el) return 'NOT_FOUND';
            try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            try {
                const r = el.getBoundingClientRect();
                const cx = r.left + r.width / 2;
                const cy = r.top + r.height / 2;
                ['pointerdown', 'mousedown', 'mouseup', 'pointerup'].forEach(evt => {
                    el.dispatchEvent(new MouseEvent(evt, { bubbles: true, cancelable: true, view: window, clientX: cx, clientY: cy }));
                });
            } catch (e) {}
            try { el.click(); return 'CLICKED_FILEKEEPER'; } catch (e) {}
            return 'CLICK_ERR';
        })();
    """.trimIndent()

    private val GET_VIKING_TURNSTILE_TAP_COORDS_JS = """
        (function() {
            const dpr = window.devicePixelRatio || 1;
            const el = document.querySelector('#captcha iframe[src*="challenges.cloudflare.com"]') ||
                document.querySelector('iframe[src*="challenges.cloudflare.com"]') ||
                document.getElementById('captcha');
            if (!el) return '';
            try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
            const r = el.getBoundingClientRect();
            if (r.width > 20 && r.height > 20) {
                const x = Math.round((r.left + Math.min(34, r.width * 0.14)) * dpr);
                const y = Math.round((r.top + r.height * 0.5) * dpr);
                return x + ',' + y;
            }
            return '';
        })();
    """.trimIndent()

    private fun isSilentBlockedMediaUrl(url: String): Boolean {
        val clean = url.substringBefore('?').substringBefore('#').lowercase()
        if (clean.endsWith(".pkg")) return false
        return clean.endsWith(".mp3") ||
            clean.endsWith(".mp4") ||
            clean.endsWith(".webm") ||
            clean.endsWith(".ogg") ||
            clean.endsWith(".wav") ||
            clean.endsWith(".m4a") ||
            clean.endsWith(".aac") ||
            clean.endsWith(".flac") ||
            clean.endsWith(".m3u8") ||
            clean.endsWith(".ts")
    }

    private val SILENCE_MEDIA_JS = """
        (function() {
            try {
                const silenceEl = function(el) {
                    if (!el) return;
                    try { el.muted = true; } catch (e) {}
                    try { el.volume = 0; } catch (e) {}
                    try { el.autoplay = false; } catch (e) {}
                    try { if (typeof el.pause === 'function') el.pause(); } catch (e) {}
                };
                document.querySelectorAll('audio, video').forEach(silenceEl);
                if (!window.__gtAudioSilenced) {
                    window.__gtAudioSilenced = true;
                    if (window.HTMLMediaElement && HTMLMediaElement.prototype) {
                        HTMLMediaElement.prototype.play = function() {
                            silenceEl(this);
                            return Promise.resolve();
                        };
                    }
                    window.Audio = function() {
                        return { play: function() { return Promise.resolve(); }, pause: function() {}, muted: true, volume: 0 };
                    };
                    const NoopCtx = function() {
                        return {
                            state: 'suspended',
                            destination: {},
                            createGain: function() { return { gain: { value: 0 }, connect: function() {} }; },
                            createOscillator: function() { return { connect: function() {}, start: function() {}, stop: function() {} }; },
                            resume: function() { return Promise.resolve(); },
                            suspend: function() { return Promise.resolve(); },
                            close: function() { return Promise.resolve(); }
                        };
                    };
                    if (window.AudioContext) window.AudioContext = NoopCtx;
                    if (window.webkitAudioContext) window.webkitAudioContext = NoopCtx;
                    const origCreate = document.createElement.bind(document);
                    document.createElement = function(tag) {
                        const el = origCreate(tag);
                        if (String(tag || '').toLowerCase() === 'audio' || String(tag || '').toLowerCase() === 'video') {
                            silenceEl(el);
                        }
                        return el;
                    };
                }
            } catch (e) {}
        })();
    """.trimIndent()

    private val EXPAND_ALL_FOLDERS_JS = """
        (function() {
            let clicked = 0;
            const btns = Array.from(document.querySelectorAll('button[type="button"]:not([title])'));
            for (const b of btns) {
                const span = b.querySelector('span');
                if (!span) continue;
                const inlineTransform = (span.style && span.style.transform) || '';
                const comp = window.getComputedStyle(span).transform || 'none';
                const isExpanded = inlineTransform.includes('90deg') || (comp !== 'none' && !comp.startsWith('matrix(1,'));
                if (!isExpanded) try { b.click(); clicked++; } catch (e) {}
            }
            return String(clicked);
        })();
    """.trimIndent()
}
