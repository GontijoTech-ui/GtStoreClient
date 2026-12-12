package com.gontijotech.gtstore.client.server

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import com.gontijotech.gtstore.client.GTStoreFileLogger
import fi.iki.elonen.NanoHTTPD
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit

class LocalBridgeServer(
    private val context: Context,
    private val port: Int = 8080
) : NanoHTTPD(port) {

    private val tag = "GTStore-Bridge"

    companion object {
        private val BAD_GATEWAY_STATUS = object : Response.IStatus {
            override fun getRequestStatus(): Int = 502
            override fun getDescription(): String = "Bad Gateway"
        }
    }

    private val proxyClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS) // Sem timeout de leitura para suportar streaming longo
            .writeTimeout(0, TimeUnit.MILLISECONDS)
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

    private fun attachStoredCookies(reqBuilder: Request.Builder, url: String) {
        runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { reqBuilder.addHeader("Cookie", it) }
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

    private fun handleStreamProxy(session: IHTTPSession): Response {
        val uri = session.uri
        val catalogIndex = uri.removePrefix("/stream/").removeSuffix(".pkg").trim()
        val targetUrl = LocalStreamRegistry.get(catalogIndex)

        if (targetUrl.isNullOrBlank()) {
            fileWarn("URL externa de streaming não encontrada para o índice $catalogIndex")
            return newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain", "Ficheiro não configurado.")
        }

        val rangeHeader = session.headers["range"]
        fileLog("Requisição de Stream da PS4 [$catalogIndex] | Method=${session.method} | Range=$rangeHeader")

        val reqBuilder = Request.Builder()
            .url(targetUrl)
            .addHeader("User-Agent", PackageInjectionEngine.BROWSER_USER_AGENT)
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
