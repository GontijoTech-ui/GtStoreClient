package com.gontijotech.gtstore.client.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gontijotech.gtstore.client.GTStoreFileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

private val Context.gtStoreDataStore by preferencesDataStore(name = "gtstore_prefs")

class StoreRepository(private val context: Context) {

    companion object {
        const val FIREBASE_BASE_URL = "https://gtstore-ps4-default-rtdb.firebaseio.com"
        private const val TAG = "GTStore-Catalog"
        private const val CACHE_FILE_NAME = "gtstore_catalog_cache.json"
        private val KEY_PS4_IP = stringPreferencesKey("gtstore_ps4_ip")
        private val KEY_CACHED_PACKAGES = stringPreferencesKey("gtstore_cached_packages_json")
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(75, TimeUnit.SECONDS)
        .build()

    private val catalogCacheFile: File
        get() = File(context.filesDir, CACHE_FILE_NAME)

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
        val fileRaw = runCatching {
            if (catalogCacheFile.exists()) catalogCacheFile.readText(Charsets.UTF_8) else ""
        }.getOrNull().orEmpty()
        if (fileRaw.isNotBlank()) {
            return@withContext parsePackagesJson(fileRaw)
        }
        val legacyRaw = runCatching { context.gtStoreDataStore.data.first()[KEY_CACHED_PACKAGES] }
            .getOrNull()
            .orEmpty()
        if (legacyRaw.isBlank()) emptyList() else parsePackagesJson(legacyRaw)
    }

    suspend fun checkCloudStatus(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$FIREBASE_BASE_URL/.json?shallow=true")
                .header("Cache-Control", "no-store")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful
            }
        }.getOrDefault(false)
    }

    suspend fun fetchCatalogFromFirebase(): Result<List<StorePackage>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$FIREBASE_BASE_URL/packages.json")
                .header("Cache-Control", "no-store")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty().trim()
                val parsed = parsePackagesJson(body)
                if (body.isNotBlank() && body != "null") {
                    runCatching { catalogCacheFile.writeText(body, Charsets.UTF_8) }
                    runCatching {
                        context.gtStoreDataStore.edit { prefs ->
                            if (prefs.contains(KEY_CACHED_PACKAGES)) {
                                prefs.remove(KEY_CACHED_PACKAGES)
                            }
                        }
                    }
                }
                GTStoreFileLogger.log(context, TAG, "Catálogo carregado do Firebase: ${parsed.size} PKG(s)")
                parsed
            }
        }.onFailure { err ->
            GTStoreFileLogger.log(context, TAG, "WARN: Falha ao carregar catálogo do Firebase: ${err.message}")
        }
    }

    suspend fun fetchLivePackageSnapshot(catalogIndex: Int, basePkg: StorePackage): StorePackage =
        withContext(Dispatchers.IO) {
            if (catalogIndex <= 0) return@withContext basePkg
            runCatching {
                val url = "$FIREBASE_BASE_URL/packages/$catalogIndex.json?_t=${System.currentTimeMillis()}"
                val req = Request.Builder()
                    .url(url)
                    .header("Cache-Control", "no-store")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching basePkg
                    val body = resp.body?.string().orEmpty().trim()
                    if (body.isBlank() || body == "null" || !body.startsWith("{")) {
                        return@runCatching basePkg
                    }
                    val obj = JSONObject(body)
                    basePkg.copy(
                        url = obj.optString("url").takeIf { it.isNotBlank() } ?: basePkg.url,
                        size = obj.optLong("size", 0L).takeIf { it > 0L } ?: basePkg.size,
                        digest = obj.optString("digest").takeIf { it.isNotBlank() } ?: basePkg.digest,
                        contentId = obj.optString("contentId").takeIf { it.isNotBlank() } ?: basePkg.contentId,
                        category = obj.optString("category").takeIf { it.isNotBlank() } ?: basePkg.category,
                        sourceUrl = obj.optString("sourceUrl").takeIf { it.isNotBlank() } ?: basePkg.sourceUrl,
                        cusa = obj.optString("cusa").takeIf { it.isNotBlank() } ?: basePkg.cusa,
                        version = obj.optString("version").takeIf { it.isNotBlank() } ?: basePkg.version,
                        fileName = obj.optString("fileName").takeIf { it.isNotBlank() } ?: basePkg.fileName,
                        type = obj.optString("type").takeIf { it.isNotBlank() } ?: basePkg.type
                    )
                }
            }.getOrDefault(basePkg)
        }

    private fun parsePackagesJson(raw: String): List<StorePackage> {
        val trimmed = raw.trim()
        if (trimmed.isBlank() || trimmed == "null") return emptyList()
        val result = ArrayList<StorePackage>()
        when {
            trimmed.startsWith("[") -> {
                val arr = JSONArray(trimmed)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    result.add(parsePackageObject(obj, fallbackIndex = i))
                }
            }
            trimmed.startsWith("{") -> {
                val root = JSONObject(trimmed)
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = root.optJSONObject(key) ?: continue
                    val numericKey = key.toIntOrNull()
                    result.add(parsePackageObject(obj, fallbackIndex = numericKey))
                }
            }
        }
        return result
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
            iconFile = obj.optString("iconFile").trim()
        )
    }
}
