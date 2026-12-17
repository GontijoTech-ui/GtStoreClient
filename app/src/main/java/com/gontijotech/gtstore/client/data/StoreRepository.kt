package com.gontijotech.gtstore.client.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gontijotech.gtstore.client.GTStoreFileLogger
import com.gontijotech.gtstore.client.security.GtSecurityVault
import com.gontijotech.gtstore.client.security.LicenseSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val Context.gtStoreDataStore by preferencesDataStore(name = "gtstore_prefs")

class UnauthorizedLicenseException(message: String) : IllegalStateException(message)

class StoreRepository(private val context: Context) {

    companion object {
        val API_BASE_URL: String get() = GtSecurityVault.API_BASE_URL
        private const val TAG = "GTStore-Catalog"
        private const val CACHE_FILE_NAME = "gtstore_catalog_cache.bin"
        private const val LEGACY_CACHE_FILE_NAME = "gtstore_catalog_cache.json"
        private val KEY_PS4_IP = stringPreferencesKey("gtstore_ps4_ip")
        private val KEY_CACHED_PACKAGES = stringPreferencesKey("gtstore_cached_packages_json")
    }

    private val httpClient get() = GtSecurityVault.getApiHttpClient()

    private val catalogCacheFile: File
        get() = File(context.filesDir, CACHE_FILE_NAME)

    private val legacyCacheFile: File
        get() = File(context.filesDir, LEGACY_CACHE_FILE_NAME)

    val savedPs4IpFlow: Flow<String> = context.gtStoreDataStore.data.map { prefs ->
        prefs[KEY_PS4_IP]?.trim()?.takeIf { it != "192.168.0.X" }.orEmpty()
    }

    suspend fun savePs4Ip(ip: String) {
        val clean = ip.trim()
        context.gtStoreDataStore.edit { prefs ->
            if (clean.isNotBlank() && clean != "192.168.0.X") {
                prefs[KEY_PS4_IP] = clean
            } else {
                prefs.remove(KEY_PS4_IP)
            }
        }
    }

    suspend fun loadCachedPackages(): List<StorePackage> = withContext(Dispatchers.IO) {
        val encryptedRaw = runCatching {
            GtSecurityVault.decryptBytesFromFile(context, catalogCacheFile)?.toString(Charsets.UTF_8)
        }.getOrNull().orEmpty()
        if (encryptedRaw.isNotBlank()) {
            return@withContext parsePackagesJson(encryptedRaw)
        }
        val plainRaw = runCatching {
            if (legacyCacheFile.exists()) legacyCacheFile.readText(Charsets.UTF_8) else ""
        }.getOrNull().orEmpty()
        if (plainRaw.isNotBlank()) {
            GtSecurityVault.encryptBytesToFile(context, catalogCacheFile, plainRaw.toByteArray(Charsets.UTF_8))
            runCatching { legacyCacheFile.delete() }
            return@withContext parsePackagesJson(plainRaw)
        }
        val legacyRaw = runCatching { context.gtStoreDataStore.data.first()[KEY_CACHED_PACKAGES] }
            .getOrNull()
            .orEmpty()
        if (legacyRaw.isBlank()) emptyList() else parsePackagesJson(legacyRaw)
    }

    suspend fun checkCloudStatus(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$API_BASE_URL/health")
                .header("Cache-Control", "no-store")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful
            }
        }.getOrDefault(false)
    }

    suspend fun activateLicense(licenseKey: String): Result<LicenseSession> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanKey = licenseKey.trim()
            if (cleanKey.length < 6) {
                throw IllegalArgumentException("Digite uma chave de licença válida.")
            }
            val deviceId = GtSecurityVault.getOrCreateDeviceId(context)
            val publicKey = GtSecurityVault.getPublicKeySpkiBase64()
            val payload = JSONObject()
                .put("licenseKey", cleanKey)
                .put("deviceId", deviceId)
                .apply { if (publicKey.isNotBlank()) put("publicKey", publicKey) }
                .toString()
            val url = "$API_BASE_URL/android/activate"
            val req = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-store")
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val bodyText = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(bodyText) }.getOrNull()
                if (!resp.isSuccessful) {
                    val errCode = json?.optString("error").orEmpty()
                    val msg = when (errCode) {
                        "license_inactive" -> "Chave inválida, expirada ou desativada."
                        "device_mismatch", "already_activated" -> "Esta licença já está vinculada a outro aparelho."
                        "key_mismatch" -> "Assinatura de hardware incompatível. Solicite reset ao suporte."
                        "invalid_params" -> "Formato de chave inválido."
                        else -> "Falha na ativação (HTTP ${resp.code})."
                    }
                    throw IllegalStateException(msg)
                }
                val token = json?.optString("token").orEmpty()
                val expiresAt = json?.optLong("expiresAt", 0L) ?: 0L
                val hwBound = json?.optBoolean("hardwareBound", false) ?: false
                if (token.isBlank() || expiresAt <= 0L) {
                    throw IllegalStateException("Resposta de ativação incompleta do servidor.")
                }
                val session = LicenseSession(
                    licenseKey = cleanKey,
                    token = token,
                    expiresAtEpochSec = expiresAt,
                    hardwareBound = hwBound
                )
                GtSecurityVault.saveSession(context, session)
                session
            }
        }
    }

    suspend fun verifyOrRefreshSession(): Boolean = withContext(Dispatchers.IO) {
        val existing = GtSecurityVault.loadSession(context) ?: return@withContext false
        val nowSec = System.currentTimeMillis() / 1000L
        if (nowSec >= existing.expiresAtEpochSec - 60L) {
            GtSecurityVault.clearSession(context)
            return@withContext false
        }
        val needsRefresh = (existing.expiresAtEpochSec - nowSec) < 172_800L
        val endpoint = if (needsRefresh) "/android/refresh" else "/android/session"
        val url = "$API_BASE_URL$endpoint"
        return@withContext runCatching {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-store")
            if (needsRefresh) {
                reqBuilder.post("{}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                GtSecurityVault.signRequestHeaders(context, reqBuilder, "POST", url)
            } else {
                reqBuilder.get()
                GtSecurityVault.signRequestHeaders(context, reqBuilder, "GET", url)
            }
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                when {
                    resp.code == 401 || resp.code == 403 -> {
                        GtSecurityVault.clearSession(context)
                        false
                    }
                    resp.isSuccessful -> {
                        if (needsRefresh) {
                            val json = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
                            val newTok = json?.optString("token").orEmpty()
                            val newExp = json?.optLong("expiresAt", 0L) ?: 0L
                            if (newTok.isNotBlank() && newExp > 0L) {
                                GtSecurityVault.saveSession(
                                    context,
                                    existing.copy(token = newTok, expiresAtEpochSec = newExp)
                                )
                            }
                        }
                        true
                    }
                    else -> true
                }
            }
        }.getOrDefault(true)
    }

    fun clearSession() {
        GtSecurityVault.clearSession(context)
    }

    suspend fun fetchCatalogFromFirebase(): Result<List<StorePackage>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "$API_BASE_URL/catalog"
            val cached = loadCachedPackages()
            val savedEtag = if (cached.isNotEmpty()) GtSecurityVault.loadCatalogEtag(context) else ""
            val reqBuilder = Request.Builder()
                .url(url)
                .get()
            if (savedEtag.isNotBlank()) {
                reqBuilder.header("If-None-Match", savedEtag)
            }
            GtSecurityVault.signRequestHeaders(context, reqBuilder, "GET", url)
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    GtSecurityVault.clearSession(context)
                    throw UnauthorizedLicenseException("Sua licença foi revogada ou expirou.")
                }
                if (resp.code == 304 && cached.isNotEmpty()) {
                    resp.header("ETag")?.takeIf { it.isNotBlank() }?.let {
                        GtSecurityVault.saveCatalogEtag(context, it)
                    }
                    GTStoreFileLogger.log(context, TAG, "Catálogo em cache válido (HTTP 304): ${cached.size} PKG(s)")
                    return@use cached
                }
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty().trim()
                val parsed = parsePackagesJson(body)
                if (body.isNotBlank() && body != "null") {
                    GtSecurityVault.encryptBytesToFile(context, catalogCacheFile, body.toByteArray(Charsets.UTF_8))
                    runCatching { legacyCacheFile.delete() }
                    resp.header("ETag")?.takeIf { it.isNotBlank() }?.let {
                        GtSecurityVault.saveCatalogEtag(context, it)
                    }
                    runCatching {
                        context.gtStoreDataStore.edit { prefs ->
                            if (prefs.contains(KEY_CACHED_PACKAGES)) {
                                prefs.remove(KEY_CACHED_PACKAGES)
                            }
                        }
                    }
                }
                GTStoreFileLogger.log(context, TAG, "Catálogo carregado da API: ${parsed.size} PKG(s)")
                parsed
            }
        }.onFailure { err ->
            GTStoreFileLogger.log(context, TAG, "WARN: Falha ao carregar catálogo da API: ${err.message}")
        }
    }

    suspend fun fetchLivePackageSnapshot(catalogIndex: Int, basePkg: StorePackage): StorePackage =
        withContext(Dispatchers.IO) {
            if (catalogIndex <= 0) return@withContext basePkg
            val url = "$API_BASE_URL/pkg/$catalogIndex"
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Cache-Control", "no-store")
                .get()
            GtSecurityVault.signRequestHeaders(context, reqBuilder, "GET", url)
            try {
                httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                    if (resp.code == 401 || resp.code == 403) {
                        GtSecurityVault.clearSession(context)
                        throw UnauthorizedLicenseException("Sua licença foi revogada ou expirou.")
                    }
                    if (!resp.isSuccessful) return@withContext basePkg
                    val body = resp.body?.string().orEmpty().trim()
                    if (body.isBlank() || body == "null" || !body.startsWith("{")) {
                        return@withContext basePkg
                    }
                    val obj = JSONObject(body)
                    val resolvedUrl = obj.optString("url")
                        .ifBlank { obj.optString("directUrl") }
                        .ifBlank { obj.optString("packageUrl") }
                        .trim()
                    val resolvedIcon = obj.optString("iconUrl")
                        .ifBlank { obj.optString("icon") }
                        .trim()

                    basePkg.copy(
                        title = obj.optString("title").trim().takeIf { it.isNotBlank() } ?: basePkg.title,
                        url = resolvedUrl.takeIf { it.isNotBlank() } ?: basePkg.url,
                        size = obj.optLong("size", 0L).takeIf { it > 0L } ?: basePkg.size,
                        digest = obj.optString("digest").trim().takeIf { it.isNotBlank() } ?: basePkg.digest,
                        contentId = obj.optString("contentId")
                            .ifBlank { obj.optString("content_id") }
                            .trim()
                            .takeIf { it.isNotBlank() } ?: basePkg.contentId,
                        category = obj.optString("category").trim().takeIf { it.isNotBlank() } ?: basePkg.category,
                        sourceUrl = obj.optString("sourceUrl").trim().takeIf { it.isNotBlank() } ?: basePkg.sourceUrl,
                        cusa = obj.optString("cusa").trim().takeIf { it.isNotBlank() } ?: basePkg.cusa,
                        version = obj.optString("version").trim().takeIf { it.isNotBlank() } ?: basePkg.version,
                        fileName = obj.optString("fileName").trim().takeIf { it.isNotBlank() } ?: basePkg.fileName,
                        type = obj.optString("type").trim().takeIf { it.isNotBlank() } ?: basePkg.type,
                        iconUrl = resolvedIcon.takeIf { it.isNotBlank() } ?: basePkg.iconUrl,
                        iconFile = obj.optString("iconFile").trim().takeIf { it.isNotBlank() } ?: basePkg.iconFile,
                        gameName = obj.optString("gameName").trim().takeIf { it.isNotBlank() } ?: basePkg.gameName,
                        region = obj.optString("region").trim().takeIf { it.isNotBlank() } ?: basePkg.region,
                        versionLabel = obj.optString("versionLabel").trim().takeIf { it.isNotBlank() } ?: basePkg.versionLabel,
                        variantSignature = obj.optString("variantSignature").trim().takeIf { it.isNotBlank() } ?: basePkg.variantSignature,
                        packageKey = obj.optString("packageKey")
                            .ifBlank { obj.optString("stableId") }
                            .trim()
                            .takeIf { it.isNotBlank() } ?: basePkg.packageKey
                    )
                }
            } catch (err: UnauthorizedLicenseException) {
                throw err
            } catch (_: Exception) {
                basePkg
            }
        }

    private fun parsePackagesJson(raw: String): List<StorePackage> {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed == "null") return emptyList()
        val result = ArrayList<StorePackage>()
        when {
            trimmed.startsWith("[") -> {
                parseJsonArray(JSONArray(trimmed), result)
            }
            trimmed.startsWith("{") -> {
                val root = JSONObject(trimmed)
                val wrappedArray = root.optJSONArray("packages")
                    ?: root.optJSONArray("items")
                    ?: root.optJSONArray("data")
                if (wrappedArray != null) {
                    parseJsonArray(wrappedArray, result)
                } else {
                    val containerObj = root.optJSONObject("packages") ?: root
                    parseJsonObjectMap(containerObj, result)
                }
            }
        }
        return result
    }

    private fun parseJsonArray(arr: JSONArray, out: MutableList<StorePackage>) {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            out.add(parsePackageObject(obj, fallbackIndex = i))
        }
    }

    private fun parseJsonObjectMap(root: JSONObject, out: MutableList<StorePackage>) {
        val keys = root.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val obj = root.optJSONObject(key) ?: continue
            val numericKey = key.toIntOrNull()
            out.add(parsePackageObject(obj, fallbackIndex = numericKey))
        }
    }

    private fun parsePackageObject(obj: JSONObject, fallbackIndex: Int?): StorePackage {
        val rawCatalogIndex = if (obj.has("catalogIndex") && !obj.isNull("catalogIndex")) {
            obj.optInt("catalogIndex", 0)
        } else {
            0
        }
        val rawId = if (obj.has("id") && !obj.isNull("id")) {
            obj.optInt("id", 0).takeIf { it > 0 }
        } else {
            null
        }
        val resolvedCatalogIndex = when {
            rawCatalogIndex > 0 -> rawCatalogIndex
            rawId != null -> rawId
            fallbackIndex != null && fallbackIndex >= 0 -> fallbackIndex
            else -> 0
        }

        return StorePackage(
            catalogIndex = resolvedCatalogIndex,
            id = rawId,
            title = obj.optString("title").trim(),
            url = obj.optString("url").trim(),
            directUrl = obj.optString("directUrl").trim(),
            packageUrl = obj.optString("packageUrl").trim(),
            sourceUrl = obj.optString("sourceUrl").trim(),
            category = obj.optString("category").trim(),
            type = obj.optString("type").trim(),
            contentId = obj.optString("contentId").ifBlank { obj.optString("content_id") }.trim(),
            cusa = obj.optString("cusa").trim(),
            version = obj.optString("version").trim(),
            fileName = obj.optString("fileName").trim(),
            size = obj.optLong("size", 0L),
            sizeFormatted = obj.optString("sizeFormatted").trim(),
            digest = obj.optString("digest").trim(),
            iconUrl = obj.optString("iconUrl").ifBlank { obj.optString("icon") }.trim(),
            iconFile = obj.optString("iconFile").trim(),
            gameName = obj.optString("gameName").trim(),
            region = obj.optString("region").trim(),
            versionLabel = obj.optString("versionLabel").trim(),
            variantSignature = obj.optString("variantSignature").trim(),
            packageKey = obj.optString("packageKey").ifBlank { obj.optString("stableId") }.trim()
        )
    }
}
