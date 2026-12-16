package com.gontijotech.gtstore.client.server

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import com.gontijotech.gtstore.client.GTStoreFileLogger
import com.gontijotech.gtstore.client.network.Ps4Payloader
import com.gontijotech.gtstore.client.resolver.OnDemandLinkRenewer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response as OkHttpResponse
import okhttp3.TlsVersion
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

object LocalStreamRegistry {
    data class StreamEntry(
        val remoteUrl: String,
        val originPkgUrl: String = "",
        val refererUrl: String = ""
    )

    private val entryCache = ConcurrentHashMap<String, StreamEntry>()

    fun put(catalogIndex: String, remoteUrl: String) {
        putEntry(catalogIndex, StreamEntry(remoteUrl = remoteUrl))
    }

    fun putEntry(catalogIndex: String, entry: StreamEntry) {
        entryCache[catalogIndex] = entry
    }

    fun get(catalogIndex: String): String? = entryCache[catalogIndex]?.remoteUrl

    fun getEntry(catalogIndex: String): StreamEntry? = entryCache[catalogIndex]
}

class PackageInjectionEngine(
    private val context: Context,
    private val localServerPort: Int = 8080
) {
    companion object {
        private const val TAG = "GTStore-Bridge"
        private const val MAX_BGFT_URL_LENGTH = 220
        const val PS4_USER_AGENT = "Mozilla/5.0 (PlayStation 4 11.50) AppleWebKit/605.1.15"
        const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)
        private val PROXY_REQUIRED_HOST_KEYWORDS = listOf(
            "akirabox",
            "mocha",
            "matchaup",
            "zeppla",
            "filekeeper",
            "fetchio",
            "dlproxy",
            "vikingfile",
            "vik1ngf1le",
            "cloudflare"
        )
    }

    data class InjectInput(
        val ps4Ip: String,
        val packageUrl: String,
        val sourceUrl: String,
        val catalogIndex: String,
        val title: String,
        val contentId: String,
        val category: String,
        val type: String,
        val cusa: String,
        val version: String,
        val fileName: String,
        val size: Long,
        val iconUrl: String,
        val forceProxy: Boolean = false
    )

    data class InjectOutput(
        val success: Boolean,
        val method: String = "",
        val reason: String = "",
        val renewed: Boolean = false,
        val renewedHost: String = "",
        val catalogIndex: String = "",
        val packageUrl: String = "",
        val error: String = "",
        val isGatewayFailure: Boolean = false
    )

    private data class ProbeResult(
        val success: Boolean,
        val finalUrl: String,
        val fileSize: Long,
        val statusCode: Int,
        val contentType: String,
        val sslFailed: Boolean = false,
        val ps4TlsCompatible: Boolean = false,
        val tlsSummary: String = "",
        val error: String? = null
    )

    private data class DeliveryDecision(
        val useDirect: Boolean,
        val targetUrl: String,
        val resolvedRemoteUrl: String,
        val detectedFileSize: Long,
        val reason: String
    )

    private val webViewCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
            val urlStr = url.toString()
            for (cookie in cookies) {
                runCatching { cm.setCookie(urlStr, cookie.toString()) }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val raw = runCatching { CookieManager.getInstance().getCookie(url.toString()) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return emptyList()

            return raw.split(";").mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = part.substring(0, idx).trim()
                val value = part.substring(idx + 1).trim()
                if (name.isBlank()) return@mapNotNull null
                runCatching {
                    Cookie.Builder()
                        .name(name)
                        .value(value)
                        .domain(url.host)
                        .build()
                }.getOrNull()
            }
        }
    }

    private val tls12Spec = ConnectionSpec.Builder(ConnectionSpec.COMPATIBLE_TLS)
        .tlsVersions(TlsVersion.TLS_1_2)
        .build()

    private val tls12ProbeClient = OkHttpClient.Builder()
        .cookieJar(webViewCookieJar)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .connectionSpecs(listOf(tls12Spec, ConnectionSpec.CLEARTEXT))
        .protocols(listOf(Protocol.HTTP_1_1))
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val fullTlsProbeClient = OkHttpClient.Builder()
        .cookieJar(webViewCookieJar)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val iconClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val payloader = Ps4Payloader(context)

    private fun fileLog(message: String) {
        Log.i(TAG, message)
        GTStoreFileLogger.log(context, TAG, message)
    }

    private fun fileWarn(message: String) {
        Log.w(TAG, message)
        GTStoreFileLogger.log(context, TAG, "WARN: $message")
    }

    private fun fileError(message: String, throwable: Throwable? = null) {
        Log.e(TAG, message, throwable)
        GTStoreFileLogger.log(
            context,
            TAG,
            "ERROR: $message" + (throwable?.message?.let { " | $it" } ?: "")
        )
    }

    suspend fun inject(input: InjectInput): InjectOutput = withContext(Dispatchers.IO) {
        val ps4Ip = input.ps4Ip.trim()
        if (ps4Ip.isEmpty()) {
            return@withContext InjectOutput(
                success = false,
                error = "O campo 'ps4Ip' é obrigatório."
            )
        }

        val localIp = getLocalWifiAddress()
        if (localIp == null) {
            return@withContext InjectOutput(
                success = false,
                error = "O aparelho não está conectado ao Wi-Fi local."
            )
        }

        val rawPkgUrl = input.packageUrl.trim()
        val sourceUrl = input.sourceUrl.trim()
        if (rawPkgUrl.isEmpty() && sourceUrl.isEmpty()) {
            return@withContext InjectOutput(
                success = false,
                error = "URL direta do pacote e sourceUrl não encontrados."
            )
        }

        fileLog("========================================")
        fileLog("INÍCIO DA SOLICITAÇÃO DE INJEÇÃO [${input.catalogIndex}] | ${input.title}")

        val rawCategory = input.category.trim().ifBlank { "gd" }
        val bgftCategory = if (rawCategory.startsWith("PS4", ignoreCase = true)) {
            rawCategory.uppercase()
        } else {
            "PS4${rawCategory.uppercase()}"
        }

        val contentId = input.contentId.trim().uppercase()
        val normalizedCatalogIndex = input.catalogIndex.trim()
            .filter { it.isDigit() }
            .toLongOrNull()
            ?.toString()
            ?: input.catalogIndex.trim().ifBlank { "1" }

        val iconBytes = resolveIconBytes(input.iconUrl.trim())

        var activePkgUrl = if (rawPkgUrl.isNotBlank()) normalizePkgUrl(rawPkgUrl) else ""
        val initialReferer = if (activePkgUrl.isNotBlank()) deriveRefererForUrl(activePkgUrl, activePkgUrl) else ""
        var tls12Probe: ProbeResult? = if (activePkgUrl.isNotBlank() && !input.forceProxy) {
            probeUrl(tls12ProbeClient, activePkgUrl, PS4_USER_AGENT, initialReferer)
        } else {
            null
        }
        var fullProbe: ProbeResult? = if (activePkgUrl.isNotBlank() && (input.forceProxy || tls12Probe?.success != true)) {
            probeUrl(fullTlsProbeClient, activePkgUrl, OnDemandLinkRenewer.activeWebViewUserAgent, initialReferer)
        } else {
            null
        }

        var renewed = false
        var renewedHost = ""
        var renewedReferer = ""
        val currentWorks = (tls12Probe?.success == true) || (fullProbe?.success == true)

        if (!currentWorks) {
            if (sourceUrl.isNotBlank()) {
                fileWarn("Link atual falhou ou está vazio (TLS1.2=${tls12Probe?.error}, Full=${fullProbe?.error}). Tentando renovar via sourceUrl...")
                val renewRes = OnDemandLinkRenewer.renewLinkBlocking(
                    context = context,
                    req = OnDemandLinkRenewer.RenewRequest(
                        currentUrl = activePkgUrl,
                        sourceUrl = sourceUrl,
                        catalogIndex = normalizedCatalogIndex,
                        title = input.title.trim().ifBlank { "Jogo PS4" },
                        contentId = contentId,
                        cusa = input.cusa.trim().uppercase(),
                        type = input.type.trim().uppercase(),
                        version = input.version.trim(),
                        fileName = input.fileName.trim()
                    )
                )

                if (renewRes.success && renewRes.newUrl.isNotBlank()) {
                    renewed = true
                    renewedHost = renewRes.hostUsed
                    activePkgUrl = normalizePkgUrl(renewRes.newUrl)
                    renewedReferer = renewRes.refererUrl.ifBlank {
                        deriveRefererForUrl(activePkgUrl, activePkgUrl, renewedHost)
                    }
                    fileLog("Link renovado com sucesso via $renewedHost: $activePkgUrl")
                    tls12Probe = if (!input.forceProxy) {
                        probeUrl(tls12ProbeClient, activePkgUrl, PS4_USER_AGENT, renewedReferer)
                    } else {
                        null
                    }
                    fullProbe = if (input.forceProxy || tls12Probe?.success != true) {
                        probeUrl(fullTlsProbeClient, activePkgUrl, OnDemandLinkRenewer.activeWebViewUserAgent, renewedReferer)
                    } else {
                        null
                    }
                } else {
                    val isDeadOriginal = activePkgUrl.isBlank() ||
                        (tls12Probe != null && isDefinitiveDeadLink(tls12Probe)) ||
                        (fullProbe != null && isDefinitiveDeadLink(fullProbe))
                    if (isDeadOriginal) {
                        val reason = renewRes.error.ifBlank { "Não foi possível obter um novo link." }
                        return@withContext InjectOutput(
                            success = false,
                            error = "O link expirou e a renovação automática falhou: $reason",
                            isGatewayFailure = true
                        )
                    }
                    fileWarn("Renovação falhou (${renewRes.error}), mas probe original não deu 4xx definitivo; tentando entrega com link atual.")
                }
            } else if (activePkgUrl.isBlank() ||
                (tls12Probe != null && isDefinitiveDeadLink(tls12Probe)) ||
                (fullProbe != null && isDefinitiveDeadLink(fullProbe))
            ) {
                return@withContext InjectOutput(
                    success = false,
                    error = "O link está expirado ou indisponível no servidor (${fullProbe?.error ?: tls12Probe?.error ?: "sem URL"}).",
                    isGatewayFailure = true
                )
            }
        }

        val decision = decideDeliveryRouteFromProbes(
            rawUrl = activePkgUrl,
            localIp = localIp,
            catalogIndex = normalizedCatalogIndex,
            forceProxy = input.forceProxy,
            tls12Probe = tls12Probe,
            fullProbe = fullProbe
        )

        val usedMethod: String
        val targetDownloadUrl = decision.targetUrl

        if (decision.useDirect) {
            usedMethod = "DIRECT_PAYLOAD"
            fileLog("Envio DIRETO (9090): ${decision.reason} | URL: $targetDownloadUrl")
        } else {
            usedMethod = "LOCAL_PROXY_PAYLOAD"
            val effectiveReferer = renewedReferer.ifBlank {
                deriveRefererForUrl(activePkgUrl, decision.resolvedRemoteUrl, renewedHost)
            }
            LocalStreamRegistry.putEntry(
                normalizedCatalogIndex,
                LocalStreamRegistry.StreamEntry(
                    remoteUrl = decision.resolvedRemoteUrl,
                    originPkgUrl = activePkgUrl,
                    refererUrl = effectiveReferer
                )
            )
            fileLog("Envio via PROXY LOCAL: ${decision.reason} | Stream: $targetDownloadUrl -> ${decision.resolvedRemoteUrl}")
        }

        val effectiveFileSize = when {
            input.size > 0L -> input.size
            decision.detectedFileSize > 0L -> decision.detectedFileSize
            else -> 1024L
        }

        var errorMessage = ""
        val successFlag = try {
            val result = payloader.injectDpiPayload(
                ps4Ip = ps4Ip,
                localIp = localIp,
                downloadUrl = targetDownloadUrl,
                itemTitle = input.title.trim().ifBlank { "Jogo PS4" },
                contentId = contentId.ifBlank { "EP0000-CUSA00000_00-0000000000000000" },
                category = bgftCategory,
                fileSize = effectiveFileSize,
                iconBytes = iconBytes
            )
            if (result.isFailure) {
                errorMessage = result.exceptionOrNull()?.message.orEmpty()
            }
            result.isSuccess
        } catch (e: Exception) {
            errorMessage = e.message.orEmpty()
            false
        }

        fileLog("Fim do processo de injeção. Sucesso=$successFlag | Método=$usedMethod")
        fileLog("========================================")

        InjectOutput(
            success = successFlag,
            method = usedMethod,
            reason = decision.reason,
            renewed = renewed,
            renewedHost = renewedHost,
            catalogIndex = normalizedCatalogIndex,
            packageUrl = decision.resolvedRemoteUrl,
            error = errorMessage
        )
    }

    private fun resolveIconBytes(iconStr: String): ByteArray? {
        if (iconStr.isBlank()) return null
        return try {
            when {
                iconStr.contains("base64,") -> {
                    Base64.decode(iconStr.substringAfter("base64,"), Base64.DEFAULT)
                }
                iconStr.startsWith("iVBORw0KGgo") || iconStr.startsWith("/9j/") -> {
                    Base64.decode(iconStr, Base64.DEFAULT)
                }
                iconStr.startsWith("http://", ignoreCase = true) ||
                    iconStr.startsWith("https://", ignoreCase = true) -> {
                    val req = Request.Builder()
                        .url(iconStr)
                        .addHeader("User-Agent", BROWSER_USER_AGENT)
                        .build()
                    iconClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) {
                            val bytes = resp.body?.bytes()
                            if (bytes != null && bytes.size <= 512 * 1024) bytes else null
                        } else {
                            null
                        }
                    }
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun normalizePkgUrl(rawUrl: String): String {
        var url = rawUrl.trim()
        if (url.startsWith("Https://", ignoreCase = false)) {
            url = "https://" + url.removePrefix("Https://")
        } else if (url.startsWith("Http://", ignoreCase = false)) {
            url = "http://" + url.removePrefix("Http://")
        }
        return url
            .replace("[", "%5B")
            .replace("]", "%5D")
            .replace(" ", "%20")
    }

    private fun hasStoredCookies(url: String): Boolean {
        return !runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull()
            .isNullOrBlank()
    }

    private fun probeUrl(
        client: OkHttpClient,
        url: String,
        userAgent: String,
        refererUrl: String = ""
    ): ProbeResult {
        return try {
            val rangeReqBuilder = Request.Builder()
                .url(url)
                .get()
                .addHeader("Range", "bytes=0-0")
                .addHeader("Accept-Encoding", "identity")
                .addHeader("User-Agent", userAgent)
            if (refererUrl.isNotBlank()) {
                rangeReqBuilder.addHeader("Referer", refererUrl)
            }

            var needsHeadFallback = false
            val rangeResult = client.newCall(rangeReqBuilder.build()).execute().use { resp ->
                if (resp.code == 405 || resp.code == 416 || resp.code == 501) {
                    needsHeadFallback = true
                    null
                } else {
                    parseProbeResponse(resp, url)
                }
            }
            if (!needsHeadFallback && rangeResult != null) {
                return rangeResult
            }

            val headReqBuilder = Request.Builder()
                .url(url)
                .head()
                .addHeader("Accept-Encoding", "identity")
                .addHeader("User-Agent", userAgent)
            if (refererUrl.isNotBlank()) {
                headReqBuilder.addHeader("Referer", refererUrl)
            }

            client.newCall(headReqBuilder.build()).execute().use { headResp ->
                parseProbeResponse(headResp, url)
            }
        } catch (e: SSLException) {
            ProbeResult(
                success = false,
                finalUrl = url,
                fileSize = 0L,
                statusCode = -1,
                contentType = "",
                sslFailed = true,
                error = e.message
            )
        } catch (e: Exception) {
            ProbeResult(
                success = false,
                finalUrl = url,
                fileSize = 0L,
                statusCode = -1,
                contentType = "",
                sslFailed = false,
                error = e.message
            )
        }
    }

    private fun parseProbeResponse(resp: OkHttpResponse, fallbackUrl: String): ProbeResult {
        val finalUrl = resp.request.url.toString().ifBlank { fallbackUrl }
        val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
        val isHtml = contentType.contains("text/html") || contentType.contains("application/xhtml")
        val contentRange = resp.header("Content-Range").orEmpty()
        val totalFromRange = CONTENT_RANGE_TOTAL_REGEX.find(contentRange)
            ?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val contentLength = resp.header("Content-Length")?.toLongOrNull() ?: 0L
        val detectedSize = when {
            totalFromRange > 0L -> totalFromRange
            resp.code == 200 && contentLength > 0L -> contentLength
            else -> 0L
        }

        val handshake = resp.handshake
        val cipherName = handshake?.cipherSuite?.javaName.orEmpty()
        val leafCert = handshake?.peerCertificates?.firstOrNull() as? X509Certificate
        val issuerDn = leafCert?.issuerX500Principal?.name.orEmpty()
        val isHttps = finalUrl.startsWith("https://", ignoreCase = true)

        val isModernIncompatibleTls = isHttps && (
            cipherName.contains("ECDSA", ignoreCase = true) ||
                cipherName.contains("CHACHA20", ignoreCase = true) ||
                issuerDn.contains("Google Trust Services", ignoreCase = true) ||
                issuerDn.contains("CN=WE1", ignoreCase = true) ||
                issuerDn.contains("CN=WR", ignoreCase = true) ||
                issuerDn.contains("Cloudflare", ignoreCase = true)
            )
        val ps4TlsOk = !isHttps || (handshake?.tlsVersion == TlsVersion.TLS_1_2 && !isModernIncompatibleTls)
        val tlsInfo = if (isHttps) "cipher=$cipherName issuer=$issuerDn" else "HTTP"

        val ok = (resp.code == 200 || resp.code == 206) && !isHtml
        return ProbeResult(
            success = ok,
            finalUrl = finalUrl,
            fileSize = detectedSize,
            statusCode = resp.code,
            contentType = contentType,
            sslFailed = false,
            ps4TlsCompatible = ps4TlsOk,
            tlsSummary = tlsInfo,
            error = if (ok) null else "HTTP ${resp.code} ($contentType)"
        )
    }

    private fun isDefinitiveDeadLink(probe: ProbeResult): Boolean {
        if (probe.success) return false
        if (probe.contentType.contains("text/html") || probe.contentType.contains("application/xhtml")) return true
        return probe.statusCode in listOf(400, 401, 403, 404, 410, 451)
    }

    private fun isUrlSafeForDirectPs4(url: String): String? {
        if (url.length > MAX_BGFT_URL_LENGTH) {
            return "URL excede limite BGFT (${url.length} > $MAX_BGFT_URL_LENGTH chars)"
        }
        val lower = url.lowercase()
        if (url.any { it.isWhitespace() || it.code < 32 || it.code > 126 }) {
            return "URL contém caracteres inválidos"
        }
        if (url.contains("(") || url.contains(")") ||
            lower.contains("%2b") || lower.contains("%5b") || lower.contains("%5d")
        ) {
            return "URL contém caracteres especiais incompatíveis com o BGFT"
        }
        if (url.contains("?") && (
                lower.contains("token=") ||
                    lower.contains("expires=") ||
                    lower.contains("access=") ||
                    lower.contains("sig=")
                )
        ) {
            return "URL assinada/temporária requer proxy local"
        }
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull().orEmpty()
        val matchedHoster = PROXY_REQUIRED_HOST_KEYWORDS.firstOrNull { host.contains(it) }
        if (matchedHoster != null) {
            return "Servidor ($matchedHoster) requer entrega via proxy local para compatibilidade com o PS4"
        }
        if (hasStoredCookies(url)) {
            return "URL utiliza cookies de sessão (proxy local necessário)"
        }
        return null
    }

    private fun decideDeliveryRouteFromProbes(
        rawUrl: String,
        localIp: String,
        catalogIndex: String,
        forceProxy: Boolean,
        tls12Probe: ProbeResult?,
        fullProbe: ProbeResult?
    ): DeliveryDecision {
        val proxyUrl = "http://$localIp:$localServerPort/stream/$catalogIndex.pkg"
        val bestResolvedUrl = fullProbe?.takeIf { it.success }?.finalUrl
            ?: tls12Probe?.takeIf { it.success }?.finalUrl
            ?: rawUrl
        val bestSize = fullProbe?.takeIf { it.fileSize > 0L }?.fileSize
            ?: tls12Probe?.takeIf { it.fileSize > 0L }?.fileSize
            ?: 0L

        if (forceProxy) {
            return DeliveryDecision(
                useDirect = false,
                targetUrl = proxyUrl,
                resolvedRemoteUrl = bestResolvedUrl,
                detectedFileSize = bestSize,
                reason = "Modo proxy solicitado explicitamente."
            )
        }

        if (tls12Probe != null && tls12Probe.success) {
            val finalUrl = tls12Probe.finalUrl
            val urlBlockReason = isUrlSafeForDirectPs4(finalUrl)
            if (urlBlockReason != null) {
                return DeliveryDecision(
                    useDirect = false,
                    targetUrl = proxyUrl,
                    resolvedRemoteUrl = finalUrl,
                    detectedFileSize = tls12Probe.fileSize,
                    reason = urlBlockReason
                )
            }
            if (!tls12Probe.ps4TlsCompatible) {
                return DeliveryDecision(
                    useDirect = false,
                    targetUrl = proxyUrl,
                    resolvedRemoteUrl = finalUrl,
                    detectedFileSize = tls12Probe.fileSize,
                    reason = "Certificado/TLS incompatível com o PS4 (${tls12Probe.tlsSummary}). Usando proxy local."
                )
            }
            return DeliveryDecision(
                useDirect = true,
                targetUrl = finalUrl,
                resolvedRemoteUrl = finalUrl,
                detectedFileSize = tls12Probe.fileSize,
                reason = "Compatível com envio direto 9090 (TLS 1.2 + URL limpa, ${finalUrl.length} chars)."
            )
        }

        if (fullProbe != null && fullProbe.success) {
            val reason = if (tls12Probe?.sslFailed == true) {
                "Servidor exige TLS 1.3/handshake moderno incompatível com o PS4. Usando proxy local."
            } else {
                "Sonda TLS 1.2 falhou (${tls12Probe?.error ?: tls12Probe?.statusCode}), mas proxy respondeu OK. Usando proxy local."
            }
            return DeliveryDecision(
                useDirect = false,
                targetUrl = proxyUrl,
                resolvedRemoteUrl = fullProbe.finalUrl,
                detectedFileSize = fullProbe.fileSize,
                reason = reason
            )
        }

        val reasonSuffix = "TLS1.2=${tls12Probe?.error ?: tls12Probe?.statusCode}, Full=${fullProbe?.error ?: fullProbe?.statusCode}"
        val rawBlockReason = isUrlSafeForDirectPs4(rawUrl)
        return if (tls12Probe?.sslFailed != true && rawBlockReason == null) {
            DeliveryDecision(
                useDirect = true,
                targetUrl = rawUrl,
                resolvedRemoteUrl = rawUrl,
                detectedFileSize = 0L,
                reason = "Sonda inconclusiva ($reasonSuffix); tentando envio direto 9090."
            )
        } else {
            DeliveryDecision(
                useDirect = false,
                targetUrl = proxyUrl,
                resolvedRemoteUrl = rawUrl,
                detectedFileSize = 0L,
                reason = rawBlockReason ?: "Sonda falhou ($reasonSuffix); encaminhando via proxy local."
            )
        }
    }

    private fun deriveRefererForUrl(
        originPkgUrl: String,
        resolvedUrl: String,
        hostHint: String = ""
    ): String {
        val candidate = originPkgUrl.ifBlank { resolvedUrl }
        val host = runCatching { Uri.parse(candidate).host?.lowercase() }.getOrNull().orEmpty()
        val resolvedHost = runCatching { Uri.parse(resolvedUrl).host?.lowercase() }.getOrNull().orEmpty()
        val combined = "$host $resolvedHost".trim()
        return when {
            combined.contains("akirabox") -> "https://akirabox.com/"
            combined.contains("filekeeper") -> "https://filekeeper.net/"
            combined.contains("vikingfile") || combined.contains("vik1ngf1le") -> "https://vikingfile.com/"
            combined.contains("mocha") || combined.contains("matchaup") || combined.contains("zeppla") -> "https://mocha.my/"
            hostHint.contains("akira", ignoreCase = true) -> "https://akirabox.com/"
            hostHint.contains("filekeeper", ignoreCase = true) -> "https://filekeeper.net/"
            hostHint.contains("viking", ignoreCase = true) -> "https://vikingfile.com/"
            hostHint.contains("mocha", ignoreCase = true) -> "https://mocha.my/"
            else -> ""
        }
    }

    private fun getLocalWifiAddress(): String? {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList() ?: return null
            val validInterfaces = interfaces.filter { networkInterface ->
                val name = networkInterface.name.lowercase()
                networkInterface.isUp &&
                    !networkInterface.isLoopback &&
                    !name.contains("tun") &&
                    !name.contains("tap") &&
                    !name.contains("rmnet") &&
                    !name.contains("pdp") &&
                    !name.contains("dummy")
            }.sortedByDescending {
                it.name.startsWith("wlan") || it.name.startsWith("ap") || it.name.startsWith("eth")
            }
            for (networkInterface in validInterfaces) {
                for (address in networkInterface.inetAddresses) {
                    if (!address.isLoopbackAddress && address is Inet4Address && address.isSiteLocalAddress) {
                        return address.hostAddress
                    }
                }
            }
        } catch (e: Exception) {
            fileError("Erro ao detetar IP local: ${e.message}", e)
        }
        return null
    }
}
