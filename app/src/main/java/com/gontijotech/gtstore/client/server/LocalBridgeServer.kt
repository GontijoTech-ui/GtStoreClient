package com.gontijotech.gtstore.client.server

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.gontijotech.gtstore.client.GTStoreFileLogger
import com.gontijotech.gtstore.client.resolver.OnDemandLinkRenewer
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import okhttp3.ConnectionSpec
import okhttp3.Cookie as OkHttpCookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response as OkHttpResponse
import okhttp3.TlsVersion
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit

class LocalBridgeServer(
    private val context: Context,
    private val port: Int = 8080
) : NanoHTTPD(port) {

    private val tag = "GTStore-Bridge"

    companion object {
        private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""", RegexOption.IGNORE_CASE)
        private val BAD_GATEWAY_STATUS = object : Response.IStatus {
            override fun getRequestStatus(): Int = 502
            override fun getDescription(): String = "Bad Gateway"
        }
    }

    private val webViewCookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<OkHttpCookie>) {
            val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
            val urlStr = url.toString()
            cookies.forEach { cookie ->
                runCatching { cm.setCookie(urlStr, cookie.toString()) }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<OkHttpCookie> {
            val raw = runCatching { CookieManager.getInstance().getCookie(url.toString()) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: return emptyList()
            return raw.split(";").mapNotNull { part ->
                val trimmed = part.trim()
                val eqIdx = trimmed.indexOf('=')
                if (eqIdx <= 0) return@mapNotNull null
                val name = trimmed.substring(0, eqIdx).trim()
                val value = trimmed.substring(eqIdx + 1).trim()
                if (name.isEmpty()) return@mapNotNull null
                runCatching {
                    OkHttpCookie.Builder()
                        .domain(url.host)
                        .path("/")
                        .name(name)
                        .value(value)
                        .build()
                }.getOrNull()
            }
        }
    }

    private class ClosingStream(
        delegate: InputStream,
        private val responseToClose: OkHttpResponse
    ) : FilterInputStream(delegate) {
        override fun close() {
            try {
                super.close()
            } finally {
                runCatching { responseToClose.close() }
            }
        }
    }

    private val tls12Spec = ConnectionSpec.Builder(ConnectionSpec.COMPATIBLE_TLS)
        .tlsVersions(TlsVersion.TLS_1_2)
        .build()

    private val proxyClient =
        OkHttpClient.Builder()
            .cookieJar(webViewCookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Sem timeout de leitura para suportar streaming longo
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    private val tls12ProxyClient =
        OkHttpClient.Builder()
            .cookieJar(webViewCookieJar)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(0, TimeUnit.MILLISECONDS)
            .connectionSpecs(listOf(tls12Spec, ConnectionSpec.CLEARTEXT))
            .protocols(listOf(Protocol.HTTP_1_1))
            .followRedirects(true)
            .followSslRedirects(true)
            .build()

    private val injectionEngine = PackageInjectionEngine(context, port)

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
                // Rota de injeção de pacotes (mantida para compatibilidade de ponte local)
                method == Method.POST && uri == "/api/local/inject" -> {
                    handleLocalInject(session)
                }

                // Streaming Proxy Local para o PS4
                (method == Method.GET || method == Method.HEAD) && uri.startsWith("/stream/") -> {
                    handleStreamProxy(session)
                }

                uri == "/" || uri == "/health" -> {
                    val statusJson = JSONObject()
                        .put("service", "gtstore-bridge")
                        .put("status", "online")
                        .put("port", port)
                        .toString()
                    addCors(
                        session,
                        newFixedLengthResponse(Response.Status.OK, "application/json", statusJson)
                    )
                }

                else -> {
                    jsonError(session, Response.Status.NOT_FOUND, "Rota não encontrada.")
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

    private fun handleLocalInject(session: IHTTPSession): Response {
        val map = HashMap<String, String>()
        session.parseBody(map)
        val postData = map["postData"] ?: "{}"
        val json = JSONObject(postData)

        val rawPkgUrl = (
            json.optString("packageUrl")
                .ifBlank { json.optString("pkgUrl") }
                .ifBlank { json.optString("url") }
                .ifBlank { json.optString("directUrl") }
            ).trim()

        val rawCatalogIndex = (
            json.optString("catalogIndex")
                .ifBlank { json.optString("id") }
                .ifBlank { json.optString("index") }
            ).trim()

        val output = runBlocking {
            injectionEngine.inject(
                PackageInjectionEngine.InjectInput(
                    ps4Ip = json.optString("ps4Ip").trim(),
                    packageUrl = rawPkgUrl,
                    sourceUrl = json.optString("sourceUrl").trim(),
                    catalogIndex = rawCatalogIndex,
                    title = json.optString("title", "Jogo PS4").trim(),
                    contentId = json.optString("contentId")
                        .ifBlank { json.optString("content_id") }
                        .trim(),
                    category = json.optString("category", "gd").trim(),
                    type = json.optString("type").trim(),
                    cusa = json.optString("cusa").trim(),
                    version = json.optString("version").trim(),
                    fileName = json.optString("fileName").trim(),
                    size = json.optLong("size", 0L),
                    iconUrl = json.optString("iconUrl")
                        .ifBlank { json.optString("icon") }
                        .trim(),
                    forceProxy = json.optBoolean("forceProxy", false)
                )
            )
        }

        if (!output.success && output.isGatewayFailure) {
            return jsonError(session, BAD_GATEWAY_STATUS, output.error)
        }

        if (!output.success && output.method.isBlank()) {
            return jsonError(session, Response.Status.BAD_REQUEST, output.error)
        }

        val responseJson = JSONObject().apply {
            put("success", output.success)
            put("method", output.method)
            put("reason", output.reason)
            put("renewed", output.renewed)
            if (output.renewedHost.isNotBlank()) put("renewedHost", output.renewedHost)
            put("catalogIndex", output.catalogIndex)
            put("packageUrl", output.packageUrl)
            if (!output.success) {
                put("error", output.error)
            }
        }.toString()

        return addCors(
            session,
            newFixedLengthResponse(Response.Status.OK, "application/json", responseJson)
        )
    }

    private fun executeUpstreamStream(
        client: OkHttpClient,
        url: String,
        method: Method,
        userAgent: String,
        rangeHeader: String?,
        refererUrl: String,
        originUrlForCookies: String
    ): OkHttpResponse {
        val reqBuilder = Request.Builder()
            .url(url)
            .addHeader("User-Agent", userAgent)
            .addHeader("Accept", "*/*")
            .addHeader("Accept-Encoding", "identity")
        if (refererUrl.isNotBlank()) {
            reqBuilder.addHeader("Referer", refererUrl)
        }
        val cookieParts = buildList {
            runCatching { CookieManager.getInstance().getCookie(url) }
                .getOrNull()?.takeIf { it.isNotBlank() }?.let { add(it.trim().trimEnd(';')) }
            if (originUrlForCookies.isNotBlank() && originUrlForCookies != url) {
                runCatching { CookieManager.getInstance().getCookie(originUrlForCookies) }
                    .getOrNull()?.takeIf { it.isNotBlank() }?.let { add(it.trim().trimEnd(';')) }
            }
        }.distinct()
        if (cookieParts.isNotEmpty()) {
            reqBuilder.addHeader("Cookie", cookieParts.joinToString("; "))
        }

        if (method == Method.HEAD) {
            reqBuilder.head()
        } else {
            reqBuilder.get()
        }

        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.addHeader("Range", rangeHeader)
        }

        return client.newCall(reqBuilder.build()).execute()
    }

    private fun handleStreamProxy(session: IHTTPSession): Response {
        val uri = session.uri
        val catalogIndex = uri.removePrefix("/stream/").removeSuffix(".pkg").trim()
        val streamEntry = LocalStreamRegistry.getEntry(catalogIndex)
        val targetUrl = streamEntry?.remoteUrl

        if (targetUrl.isNullOrBlank()) {
            fileWarn("URL externa de streaming não encontrada para o índice $catalogIndex")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Ficheiro não configurado.")
        }

        val originPkgUrl = streamEntry.originPkgUrl
        val refererUrl = streamEntry.refererUrl
        val rangeHeader = session.headers["range"]
        fileLog("Requisição de Stream da PS4 [$catalogIndex] | Method=${session.method} | Range=$rangeHeader")

        val webViewUa = OnDemandLinkRenewer.activeWebViewUserAgent
        var forcedRangeZero = false
        var remoteResponse = executeUpstreamStream(
            client = proxyClient,
            url = targetUrl,
            method = session.method,
            userAgent = webViewUa,
            rangeHeader = rangeHeader,
            refererUrl = refererUrl,
            originUrlForCookies = originPkgUrl
        )

        if (remoteResponse.code in listOf(401, 403, 503)) {
            val serverHdr = remoteResponse.header("Server").orEmpty()
            val cfRay = remoteResponse.header("CF-Ray").orEmpty()
            fileWarn("Stream [$catalogIndex] tentativa 1 retornou HTTP ${remoteResponse.code} (server=$serverHdr cf=$cfRay). Tentando fallback HTTP/1.1 TLS1.2...")
            remoteResponse.close()

            remoteResponse = executeUpstreamStream(
                client = tls12ProxyClient,
                url = targetUrl,
                method = session.method,
                userAgent = PackageInjectionEngine.PS4_USER_AGENT,
                rangeHeader = rangeHeader,
                refererUrl = refererUrl,
                originUrlForCookies = originPkgUrl
            )
        }

        if (remoteResponse.code in listOf(401, 403, 503) && rangeHeader.isNullOrBlank() && session.method == Method.GET) {
            fileWarn("Stream [$catalogIndex] tentativa 2 retornou HTTP ${remoteResponse.code}. Tentando fallback com Range: bytes=0-...")
            remoteResponse.close()
            forcedRangeZero = true
            remoteResponse = executeUpstreamStream(
                client = tls12ProxyClient,
                url = targetUrl,
                method = session.method,
                userAgent = PackageInjectionEngine.PS4_USER_AGENT,
                rangeHeader = "bytes=0-",
                refererUrl = refererUrl,
                originUrlForCookies = originPkgUrl
            )
        }

        if (remoteResponse.code in listOf(401, 403, 503) && originPkgUrl.isNotBlank() && originPkgUrl != targetUrl) {
            fileWarn("Stream [$catalogIndex] tentativa 3 retornou HTTP ${remoteResponse.code}. Tentando fallback via URL de origem...")
            remoteResponse.close()
            forcedRangeZero = rangeHeader.isNullOrBlank() && session.method == Method.GET
            remoteResponse = executeUpstreamStream(
                client = tls12ProxyClient,
                url = originPkgUrl,
                method = session.method,
                userAgent = PackageInjectionEngine.PS4_USER_AGENT,
                rangeHeader = rangeHeader ?: if (forcedRangeZero) "bytes=0-" else null,
                refererUrl = refererUrl,
                originUrlForCookies = originPkgUrl
            )
        }

        if (!remoteResponse.isSuccessful) {
            val code = remoteResponse.code
            val msg = remoteResponse.message
            val serverHdr = remoteResponse.header("Server").orEmpty()
            val cfRay = remoteResponse.header("CF-Ray").orEmpty()
            remoteResponse.close()
            fileWarn("Servidor remoto retornou HTTP $code ($msg) no stream [$catalogIndex] [server=$serverHdr cf=$cfRay]")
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

        val contentType = remoteResponse.header("Content-Type") ?: "application/octet-stream"
        if (contentType.lowercase().contains("text/html")) {
            remoteResponse.close()
            fileWarn("Servidor remoto respondeu HTML (text/html) ao invés de PKG no stream [$catalogIndex]")
            return addCors(
                session,
                newFixedLengthResponse(BAD_GATEWAY_STATUS, "text/plain", "Servidor remoto retornou página HTML.")
            )
        }

        val responseBody = remoteResponse.body ?: run {
            remoteResponse.close()
            return addCors(
                session,
                newFixedLengthResponse(Response.Status.INTERNAL_ERROR, "text/plain", "Falha de resposta no servidor remoto.")
            )
        }

        val rawContentRange = remoteResponse.header("Content-Range")
        val totalFromRange = rawContentRange?.let {
            CONTENT_RANGE_TOTAL_REGEX.find(it)?.groupValues?.getOrNull(1)?.toLongOrNull()
        }
        val contentLength = if (forcedRangeZero && remoteResponse.code == 206 && totalFromRange != null && totalFromRange > 0L) {
            totalFromRange
        } else {
            responseBody.contentLength()
        }
        val contentRange = if (forcedRangeZero) null else rawContentRange
        val status = if (!forcedRangeZero && remoteResponse.code == 206) Response.Status.PARTIAL_CONTENT else Response.Status.OK

        fileLog("Stream OK [$catalogIndex] -> HTTP ${remoteResponse.code} (out=${status.requestStatus}) | len=$contentLength | type=$contentType | range=$contentRange")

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
                ClosingStream(responseBody.byteStream(), remoteResponse),
                contentLength
            )
        } else {
            newChunkedResponse(
                status,
                contentType,
                ClosingStream(responseBody.byteStream(), remoteResponse)
            )
        }

        response.addHeader("Accept-Ranges", "bytes")
        if (!contentRange.isNullOrBlank()) {
            response.addHeader("Content-Range", contentRange)
        }

        return addCors(session, response)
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
