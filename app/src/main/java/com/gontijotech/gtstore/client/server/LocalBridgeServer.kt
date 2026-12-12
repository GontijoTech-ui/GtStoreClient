package com.gontijotech.gtstore.client.server

import android.content.Context
import android.net.Uri
import android.util.Base64
import android.util.Log
import android.webkit.CookieManager
import com.gontijotech.gtstore.client.GTStoreFileLogger
import com.gontijotech.gtstore.client.network.Ps4Payloader
import com.gontijotech.gtstore.client.resolver.OnDemandLinkRenewer
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response as OkHttpResponse
import okhttp3.TlsVersion
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

class LocalBridgeServer(
    private val context: Context,
    private val port: Int = 8080,
    private val adminHost: String = "https://loja.gontijotech.com.br"
) : NanoHTTPD(port) {

    private val tag = "GTStore-Bridge"

    companion object {
        private const val MAX_BGFT_URL_LENGTH = 220
        private const val PS4_USER_AGENT = "Mozilla/5.0 (PlayStation 4 11.50) AppleWebKit/605.1.15"
        private const val BROWSER_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
        private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)
        private val BAD_GATEWAY_STATUS = object : Response.IStatus {
            override fun getRequestStatus(): Int = 502
            override fun getDescription(): String = "Bad Gateway"
        }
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

    private val proxyClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Sem timeout de leitura para suportar streaming longo
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    // Cliente restrito a TLS 1.2 + HTTP/1.1 para testar compatibilidade básica de handshake
    private val tls12Spec = ConnectionSpec.Builder(ConnectionSpec.COMPATIBLE_TLS)
        .tlsVersions(TlsVersion.TLS_1_2)
        .build()

    private val tls12ProbeClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .connectionSpecs(listOf(tls12Spec, ConnectionSpec.CLEARTEXT))
            .protocols(listOf(Protocol.HTTP_1_1))
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    private val fullTlsProbeClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    private val payloader = Ps4Payloader(context)

    // Cache de URLs remotas para alimentar o proxy de streaming
    private val remoteUrlCache = ConcurrentHashMap<String, String>()

    private fun fileLog(message: String) {
        Log.i(tag, message)
        GTStoreFileLogger.log(context, tag, message)
    }

    private fun fileWarn(message: String) {
        Log.w(tag, message)
        GTStoreFileLogger.log(context, tag, "WARN: $message")
    }

    private fun fileError(message: String, throwable: Throwable? = null) {
        Log.e(tag, message, throwable)
        GTStoreFileLogger.log(
            context,
            tag,
            "ERROR: $message" + (throwable?.message?.let { " | $it" } ?: "")
        )
    }

    override fun serve(session: IHTTPSession): Response {
        val uri = session.uri
        val method = session.method

        if (method == Method.OPTIONS) {
            return addCors(
                session,
                newFixedLengthResponse(Response.Status.OK, MIME_PLAINTEXT, "")
            )
        }

        return try {
            when {
                // Rota unificada de injeção de pacotes
                method == Method.POST && uri == "/api/local/inject" -> {
                    handleLocalInject(session)
                }

                // Streaming Proxy Local
                (method == Method.GET || method == Method.HEAD) && uri.startsWith("/stream/") -> {
                    handleStreamProxy(session)
                }

                uri == "/" || uri == "/index.html" -> {
                    handleProxyStatic("$adminHost/index.html", "text/html", session)
                }

                else -> {
                    handleProxyForward(session)
                }
            }
        } catch (e: Exception) {
            fileError("Erro no processamento da rota $uri: ${e.message}", e)
            val err = JSONObject()
                .put("success", false)
                .put("error", e.message ?: "Erro interno no LocalBridgeServer")
                .toString()
            addCors(
                session,
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "application/json", err)
            )
        }
    }

    private fun normalizePkgUrl(rawUrl: String): String {
        var url = rawUrl.trim()
        if (url.startsWith("Https://", ignoreCase = false)) {
            url = "https://" + url.removePrefix("Https://")
        } else if (url.startsWith("Http://", ignoreCase = false)) {
            url = "http://" + url.removePrefix("Http://")
        }
        return url.replace(" ", "%20")
    }

    private fun attachStoredCookies(reqBuilder: Request.Builder, url: String) {
        runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { reqBuilder.addHeader("Cookie", it) }
    }

    private fun hasStoredCookies(url: String): Boolean {
        return !runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull()
            .isNullOrBlank()
    }

    private fun probeUrl(client: OkHttpClient, url: String, userAgent: String): ProbeResult {
        return try {
            val rangeReqBuilder = Request.Builder()
                .url(url)
                .get()
                .addHeader("Range", "bytes=0-0")
                .addHeader("User-Agent", userAgent)
            attachStoredCookies(rangeReqBuilder, url)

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
                .addHeader("User-Agent", userAgent)
            attachStoredCookies(headReqBuilder, url)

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
        val isHtml = contentType.contains("text/html")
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

        // PS4 (libSceSsl) frequentemente rejeita certificados ECDSA/CHACHA20 e CAs recentes como Google Trust Services WE1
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
        if (probe.contentType.contains("text/html")) return true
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
        val proxyUrl = "http://$localIp:$port/stream/$catalogIndex.pkg"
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

        // 1. Verifica compatibilidade estrita com o stack BGFT + SSL nativo do PS4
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

        // 2. Fallback: TLS completo (TLS 1.3 / HTTP2) ou cookies -> proxy local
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

        // 3. Se ambos os probes falharam sem erro HTTP definitivo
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

    private fun handleLocalInject(session: IHTTPSession): Response {
        val map = HashMap<String, String>()
        session.parseBody(map)
        val postData = map["postData"] ?: "{}"

        fileLog("========================================")
        fileLog("SOLICITAÇÃO DE INJEÇÃO RECEBIDA:")
        fileLog(postData)

        val json = JSONObject(postData)

        val ps4Ip = json.optString("ps4Ip").trim()
        if (ps4Ip.isEmpty()) {
            return jsonError(session, Response.Status.BAD_REQUEST, "O campo 'ps4Ip' é obrigatório.")
        }

        val localIp = getLocalWifiAddress()
        if (localIp == null) {
            return jsonError(session, Response.Status.BAD_REQUEST, "O aparelho não está conectado ao Wi-Fi local.")
        }

        val rawPkgUrl = (
            json.optString("packageUrl")
                .ifBlank { json.optString("pkgUrl") }
                .ifBlank { json.optString("url") }
                .ifBlank { json.optString("directUrl") }
        ).trim()
        val sourceUrl = json.optString("sourceUrl").trim()

        if (rawPkgUrl.isEmpty() && sourceUrl.isEmpty()) {
            return jsonError(session, Response.Status.BAD_REQUEST, "URL direta do pacote e sourceUrl não encontrados.")
        }

        val forceProxy = json.optBoolean("forceProxy", false)
        val title = json.optString("title", "Jogo PS4").trim()
        val rawCategory = json.optString("category", "gd").trim()
        val bgftCategory = if (rawCategory.startsWith("PS4", ignoreCase = true)) {
            rawCategory.uppercase()
        } else {
            "PS4${rawCategory.uppercase()}"
        }

        val contentId = (
            json.optString("contentId")
                .ifBlank { json.optString("content_id") }
        ).trim().uppercase()

        val rawCatalogIndex = (
            json.optString("catalogIndex")
                .ifBlank { json.optString("id") }
                .ifBlank { json.optString("index") }
        ).trim()

        val normalizedCatalogIndex = rawCatalogIndex
            .filter { it.isDigit() }
            .toLongOrNull()
            ?.toString()
            ?: rawCatalogIndex.ifBlank { "1" }

        val cusa = json.optString("cusa").trim().uppercase()
        val version = json.optString("version").trim()
        val fileName = json.optString("fileName").trim()
        val pkgType = json.optString("type").trim().uppercase()
        val requestedFileSize = json.optLong("size", 0L)

        // Tenta processar o Base64 do ícone
        val iconBytes: ByteArray? = try {
            val iconStr = (
                json.optString("iconUrl")
                    .ifBlank { json.optString("icon") }
            ).trim()
            if (iconStr.contains("base64,")) {
                Base64.decode(iconStr.substringAfter("base64,"), Base64.DEFAULT)
            } else if (iconStr.startsWith("iVBORw0KGgo") || iconStr.startsWith("/9j/")) {
                Base64.decode(iconStr, Base64.DEFAULT)
            } else {
                null
            }
        } catch (_: Exception) {
            null
        }

        var activePkgUrl = if (rawPkgUrl.isNotBlank()) normalizePkgUrl(rawPkgUrl) else ""
        var tls12Probe: ProbeResult? = if (activePkgUrl.isNotBlank() && !forceProxy) {
            probeUrl(tls12ProbeClient, activePkgUrl, PS4_USER_AGENT)
        } else {
            null
        }
        var fullProbe: ProbeResult? = if (activePkgUrl.isNotBlank() && (forceProxy || tls12Probe?.success != true)) {
            probeUrl(fullTlsProbeClient, activePkgUrl, BROWSER_USER_AGENT)
        } else {
            null
        }

        var renewed = false
        var renewedHost = ""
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
                        title = title,
                        contentId = contentId,
                        cusa = cusa,
                        type = pkgType,
                        version = version,
                        fileName = fileName
                    )
                )

                if (renewRes.success && renewRes.newUrl.isNotBlank()) {
                    renewed = true
                    renewedHost = renewRes.hostUsed
                    activePkgUrl = normalizePkgUrl(renewRes.newUrl)
                    fileLog("Link renovado com sucesso via $renewedHost: $activePkgUrl")
                    tls12Probe = if (!forceProxy) probeUrl(tls12ProbeClient, activePkgUrl, PS4_USER_AGENT) else null
                    fullProbe = if (forceProxy || tls12Probe?.success != true || isUrlSafeForDirectPs4(tls12Probe?.finalUrl.orEmpty()) != null) {
                        probeUrl(fullTlsProbeClient, activePkgUrl, BROWSER_USER_AGENT)
                    } else {
                        null
                    }
                } else {
                    val isDeadOriginal = activePkgUrl.isBlank() ||
                        (tls12Probe != null && isDefinitiveDeadLink(tls12Probe)) ||
                        (fullProbe != null && isDefinitiveDeadLink(fullProbe))
                    if (isDeadOriginal) {
                        val reason = renewRes.error.ifBlank { "Não foi possível obter um novo link." }
                        return jsonError(
                            session,
                            BAD_GATEWAY_STATUS,
                            "O link expirou e a renovação automática falhou: $reason"
                        )
                    }
                    fileWarn("Renovação falhou (${renewRes.error}), mas probe original não deu 4xx definitivo; tentando entrega com link atual.")
                }
            } else if (activePkgUrl.isBlank() ||
                (tls12Probe != null && isDefinitiveDeadLink(tls12Probe)) ||
                (fullProbe != null && isDefinitiveDeadLink(fullProbe))
            ) {
                return jsonError(
                    session,
                    BAD_GATEWAY_STATUS,
                    "O link está expirado ou indisponível no servidor (${fullProbe?.error ?: tls12Probe?.error ?: "sem URL"})."
                )
            }
        }

        val decision = decideDeliveryRouteFromProbes(
            rawUrl = activePkgUrl,
            localIp = localIp,
            catalogIndex = normalizedCatalogIndex,
            forceProxy = forceProxy,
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
            remoteUrlCache[normalizedCatalogIndex] = decision.resolvedRemoteUrl
            fileLog("Envio via PROXY LOCAL: ${decision.reason} | Stream: $targetDownloadUrl -> ${decision.resolvedRemoteUrl}")
        }

        val effectiveFileSize = when {
            requestedFileSize > 0L -> requestedFileSize
            decision.detectedFileSize > 0L -> decision.detectedFileSize
            else -> 1024L
        }

        var errorMessage: String? = null
        val successFlag = runBlocking {
            try {
                val result = payloader.injectDpiPayload(
                    ps4Ip = ps4Ip,
                    localIp = localIp,
                    downloadUrl = targetDownloadUrl,
                    itemTitle = title,
                    contentId = contentId.ifBlank { "EP0000-CUSA00000_00-0000000000000000" },
                    category = bgftCategory,
                    fileSize = effectiveFileSize,
                    iconBytes = iconBytes
                )
                if (result.isFailure) {
                    errorMessage = result.exceptionOrNull()?.message
                }
                return@runBlocking result.isSuccess
            } catch (e: Exception) {
                errorMessage = e.message
                return@runBlocking false
            }
        }

        val responseJson = JSONObject().apply {
            put("success", successFlag)
            put("method", usedMethod)
            put("reason", decision.reason)
            put("renewed", renewed)
            if (renewedHost.isNotBlank()) put("renewedHost", renewedHost)
            put("catalogIndex", normalizedCatalogIndex)
            put("packageUrl", decision.resolvedRemoteUrl)
            if (!successFlag) {
                put("error", errorMessage)
            }
        }.toString()

        fileLog("Fim do processo de injeção. Resultado: $responseJson")
        fileLog("========================================")

        return addCors(
            session,
            newFixedLengthResponse(Response.Status.OK, "application/json", responseJson)
        )
    }

    private fun handleStreamProxy(session: IHTTPSession): Response {
        val uri = session.uri
        val catalogIndex = uri.removePrefix("/stream/").removeSuffix(".pkg").trim()
        val targetUrl = remoteUrlCache[catalogIndex]

        if (targetUrl.isNullOrBlank()) {
            fileWarn("URL externa de streaming não encontrada para o índice $catalogIndex")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Ficheiro não configurado.")
        }

        val rangeHeader = session.headers["range"]
        fileLog("Requisição de Stream da PS4 [$catalogIndex] | Method=${session.method} | Range=$rangeHeader")

        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .addHeader("User-Agent", BROWSER_USER_AGENT)
        attachStoredCookies(reqBuilder, targetUrl)

        if (session.method == Method.HEAD) {
            reqBuilder.head()
        } else {
            reqBuilder.get()
        }

        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.addHeader("Range", rangeHeader)
        }

        val remoteResponse = proxyClient.newCall(reqBuilder.build()).execute()

        if (!remoteResponse.isSuccessful) {
            val code = remoteResponse.code
            val msg = remoteResponse.message
            remoteResponse.close()
            fileWarn("Servidor remoto retornou HTTP $code ($msg) no stream [$catalogIndex]")
            val status = Response.Status.lookup(code)
                ?: object : Response.IStatus {
                    override fun getRequestStatus(): Int = code
                    override fun getDescription(): String = msg
                }
            return addCors(
                session,
                newFixedLengthResponse(status, "text/plain", "Erro remoto: HTTP $code")
            )
        }

        val responseBody = remoteResponse.body ?: run {
            remoteResponse.close()
            return addCors(
                session,
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Falha de resposta no servidor remoto.")
            )
        }

        val contentLength = responseBody.contentLength()
        val contentType = remoteResponse.header("Content-Type") ?: "application/octet-stream"
        val contentRange = remoteResponse.header("Content-Range")
        val status = if (remoteResponse.code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK

        fileLog("Stream OK [$catalogIndex] -> HTTP ${remoteResponse.code} | len=$contentLength | type=$contentType | range=$contentRange")

        val response = if (session.method == Method.HEAD) {
            remoteResponse.close()
            if (contentLength >= 0L) {
                newFixedLengthResponse(
                    status,
                    contentType,
                    ByteArrayInputStream(ByteArray(0)),
                    contentLength
                )
            } else {
                newFixedLengthResponse(status, contentType, "")
            }
        } else if (contentLength >= 0L) {
            newFixedLengthResponse(
                status,
                contentType,
                responseBody.byteStream(),
                contentLength
            )
        } else {
            newChunkedResponse(
                status,
                contentType,
                responseBody.byteStream()
            )
        }

        response.addHeader("Accept-Ranges", "bytes")
        if (!contentRange.isNullOrBlank()) {
            response.addHeader("Content-Range", contentRange)
        }

        return addCors(session, response)
    }

    private fun handleProxyStatic(targetUrl: String, mime: String, session: IHTTPSession): Response {
        val request = Request.Builder().url(targetUrl).build()
        return proxyClient.newCall(request).execute().use { response ->
            val body = response.body?.string() ?: "Falha ao carregar interface remota."
            addCors(session, newFixedLengthResponse(Response.Status.OK, mime, body))
        }
    }

    private fun handleProxyForward(session: IHTTPSession): Response {
        val queryString = if (!session.queryParameterString.isNullOrBlank()) "?${session.queryParameterString}" else ""
        val targetUrl = "$adminHost${session.uri}$queryString"
        val requestBuilder = Request.Builder().url(targetUrl)

        when (session.method) {
            Method.POST -> {
                val map = HashMap<String, String>()
                session.parseBody(map)
                val bodyText = map["postData"] ?: ""
                val contentType = session.headers["content-type"] ?: "application/json"
                requestBuilder.post(bodyText.toRequestBody(contentType.toMediaTypeOrNull()))
            }
            Method.PUT -> {
                val map = HashMap<String, String>()
                session.parseBody(map)
                val bodyText = map["postData"] ?: ""
                val contentType = session.headers["content-type"] ?: "application/json"
                requestBuilder.put(bodyText.toRequestBody(contentType.toMediaTypeOrNull()))
            }
            Method.DELETE -> requestBuilder.delete()
            Method.HEAD -> requestBuilder.head()
            else -> requestBuilder.get()
        }

        return proxyClient.newCall(requestBuilder.build()).execute().use { response ->
            val bytes = response.body?.bytes() ?: ByteArray(0)
            val contentType = response.header("Content-Type") ?: "application/octet-stream"
            val status = Response.Status.lookup(response.code)
                ?: object : Response.IStatus {
                    override fun getRequestStatus(): Int = response.code
                    override fun getDescription(): String = response.message
                }
            addCors(
                session,
                newFixedLengthResponse(status, contentType, ByteArrayInputStream(bytes), bytes.size.toLong())
            )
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

    private fun addCors(session: IHTTPSession, response: Response): Response {
        val requestedHeaders = session.headers["access-control-request-headers"]
            ?: "Content-Type, Authorization, Range, X-Requested-With"
        response.addHeader("Access-Control-Allow-Origin", "*")
        response.addHeader("Access-Control-Allow-Methods", "GET, POST, OPTIONS, PUT, DELETE, HEAD")
        response.addHeader("Access-Control-Allow-Headers", requestedHeaders)
        response.addHeader("Access-Control-Max-Age", "86400")
        return response
    }

    private fun jsonError(session: IHTTPSession, status: Response.IStatus, message: String): Response {
        fileError("Erro HTTP ${status.requestStatus}: $message")
        val json = JSONObject().put("success", false).put("error", message).toString()
        return addCors(session, newFixedLengthResponse(status, "application/json", json))
    }
}
