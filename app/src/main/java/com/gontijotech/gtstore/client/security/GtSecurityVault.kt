package com.gontijotech.gtstore.client.security

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.net.Proxy
import java.nio.ByteBuffer
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class LicenseSession(
    val licenseKey: String,
    val token: String,
    val expiresAtEpochSec: Long,
    val hardwareBound: Boolean
)

/**
 * Cofre de segurança da Etapa 2 (GtStoreClient):
 * - Par de chaves ECDSA P-256 não-exportável no Android Keystore (Proof-of-Possession)
 * - Chave AES-256-GCM no Android Keystore para selar sessão e cache de catálogo
 * - Certificate Pinning (Intermediate WE1 + Root CAs GTS/ISRG/DigiCert) + Proxy.NO_PROXY
 */
object GtSecurityVault {

    const val API_BASE_URL = "https://api.gontijotech.com.br"
    private const val API_HOST = "api.gontijotech.com.br"

    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val EC_KEY_ALIAS = "gtstore_device_ec_v1"
    private const val AES_KEY_ALIAS = "gtstore_vault_aes_v1"

    private const val SESSION_FILE_NAME = "gtstore_session.bin"
    private const val DEVICE_ID_FILE_NAME = "gtstore_device.bin"
    private const val CATALOG_ETAG_FILE_NAME = "gtstore_catalog.etag"
    private const val LEGACY_PREFS_NAME = "gtstore_sec_fallback"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    @Volatile
    private var cachedApiClient: OkHttpClient? = null

    fun getApiHttpClient(): OkHttpClient {
        cachedApiClient?.let { return it }
        synchronized(this) {
            cachedApiClient?.let { return it }
            val pinnerBuilder = CertificatePinner.Builder()
            val hostsToPin = linkedSetOf(API_HOST)
            if (API_HOST.endsWith("gontijotech.com.br")) {
                hostsToPin.add("*.gontijotech.com.br")
            }
            for (host in hostsToPin) {
                pinnerBuilder
                    // Google Trust Services WE1 (Intermediate ativo no Cloudflare Edge)
                    .add(host, "sha256/kIdp6NNEd8wsugYyyIYFsi1ylMCED3hZbSR8ZFsa/A4=")
                    // Google Trust Services Root R4 & R1
                    .add(host, "sha256/mEflZT5enoR1FuXLgYYGqnVEoZvmf9c2bVBpiOjYQ0c=")
                    .add(host, "sha256/hxqRlPTu1bMS/0DITB1SSu0vd4u/8l8TjPgfaAp63Gc=")
                    // Let's Encrypt ISRG Root X1 (backup de rotação Cloudflare)
                    .add(host, "sha256/C5+lpZ7tcVwmwQIMcRtPbsQtWLABXhQzejna0wHFr8M=")
                    // DigiCert Global Root G2 (backup de rotação Cloudflare)
                    .add(host, "sha256/i7WTqTvh0OioIruIfFR4kMPnBqrS2rdiVPl/s2uC/CY=")
            }
            val client = OkHttpClient.Builder()
                .certificatePinner(pinnerBuilder.build())
                .proxy(Proxy.NO_PROXY)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .callTimeout(75, TimeUnit.SECONDS)
                .build()
            cachedApiClient = client
            return client
        }
    }

    fun isDebugTamperDetected(context: Context): Boolean {
        val isDebuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!isDebuggable && (Debug.isDebuggerConnected() || Debug.waitingForDebugger())) {
            return true
        }
        return false
    }

    @Synchronized
    fun getOrCreateDeviceId(context: Context): String {
        val appCtx = context.applicationContext ?: context
        val file = File(appCtx.filesDir, DEVICE_ID_FILE_NAME)
        if (file.exists()) {
            val saved = decryptBytesFromFile(appCtx, file)?.toString(Charsets.UTF_8)?.trim()
            if (!saved.isNullOrBlank() && saved.length in 12..64) {
                return saved
            }
        }
        val legacy = appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            .getString("dev_id", null)?.trim()
        if (!legacy.isNullOrBlank() && legacy.length in 12..64) {
            return legacy
        }

        val pubKeyB64 = getPublicKeySpkiBase64()
        @SuppressLint("HardwareIds")
        val androidId = runCatching {
            Settings.Secure.getString(appCtx.contentResolver, Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val seed = listOf(
            androidId.ifBlank { "no-aid" },
            pubKeyB64.ifBlank { "${Build.BRAND}:${Build.MODEL}:${System.nanoTime()}" },
            appCtx.packageName
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        val idHex = digest.take(16).joinToString("") { "%02x".format(it) }
        val deviceId = "gt-$idHex"

        val encrypted = encryptBytesToFile(appCtx, file, deviceId.toByteArray(Charsets.UTF_8))
        if (!encrypted) {
            appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("dev_id", deviceId)
                .apply()
        }
        return deviceId
    }

    fun getPublicKeySpkiBase64(): String {
        return runCatching {
            ensureEcKeyPair()
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val cert = ks.getCertificate(EC_KEY_ALIAS) ?: return ""
            val encoded = cert.publicKey?.encoded ?: return ""
            Base64.encodeToString(encoded, Base64.NO_WRAP)
        }.getOrDefault("")
    }

    fun signRequestHeaders(
        context: Context,
        builder: Request.Builder,
        method: String,
        url: String
    ): Request.Builder {
        val session = loadSession(context) ?: return builder
        val deviceId = getOrCreateDeviceId(context)
        val path = runCatching { Uri.parse(url).encodedPath }.getOrNull().orEmpty().ifBlank { "/" }
        val tsSec = (System.currentTimeMillis() / 1000L).toString()

        builder
            .header("Authorization", "Bearer ${session.token}")
            .header("X-Device-Id", deviceId)
            .header("X-Device-Ts", tsSec)

        val sigB64 = signMessageWithKeystore("${method.uppercase()}:$path:$tsSec:$deviceId")
        if (sigB64.isNotBlank()) {
            builder.header("X-Device-Sig", sigB64)
        }
        return builder
    }

    private fun signMessageWithKeystore(payload: String): String {
        return runCatching {
            ensureEcKeyPair()
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val privateKey = ks.getKey(EC_KEY_ALIAS, null) as? PrivateKey ?: return ""
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(privateKey)
            signer.update(payload.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(signer.sign(), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    fun saveSession(context: Context, session: LicenseSession) {
        val appCtx = context.applicationContext ?: context
        val json = JSONObject()
            .put("licenseKey", session.licenseKey)
            .put("token", session.token)
            .put("expiresAt", session.expiresAtEpochSec)
            .put("hardwareBound", session.hardwareBound)
            .toString()
        val file = File(appCtx.filesDir, SESSION_FILE_NAME)
        val ok = encryptBytesToFile(appCtx, file, json.toByteArray(Charsets.UTF_8))
        if (!ok) {
            appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("sess_json", json)
                .apply()
        }
    }

    fun loadSession(context: Context): LicenseSession? {
        val appCtx = context.applicationContext ?: context
        val file = File(appCtx.filesDir, SESSION_FILE_NAME)
        val raw = if (file.exists()) {
            decryptBytesFromFile(appCtx, file)?.toString(Charsets.UTF_8)
        } else {
            appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                .getString("sess_json", null)
        } ?: return null

        return runCatching {
            val obj = JSONObject(raw)
            val key = obj.optString("licenseKey").trim()
            val token = obj.optString("token").trim()
            val exp = obj.optLong("expiresAt", 0L)
            val hw = obj.optBoolean("hardwareBound", false)
            if (key.isBlank() || token.isBlank() || exp <= 0L) null
            else LicenseSession(key, token, exp, hw)
        }.getOrNull()
    }

    fun clearSession(context: Context) {
        val appCtx = context.applicationContext ?: context
        runCatching { File(appCtx.filesDir, SESSION_FILE_NAME).delete() }
        runCatching { File(appCtx.filesDir, CATALOG_ETAG_FILE_NAME).delete() }
        runCatching {
            appCtx.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove("sess_json")
                .apply()
        }
    }

    fun loadCatalogEtag(context: Context): String {
        val appCtx = context.applicationContext ?: context
        val file = File(appCtx.filesDir, CATALOG_ETAG_FILE_NAME)
        return runCatching {
            if (file.exists()) file.readText(Charsets.UTF_8).trim() else ""
        }.getOrDefault("")
    }

    fun saveCatalogEtag(context: Context, etag: String) {
        val appCtx = context.applicationContext ?: context
        val clean = etag.trim()
        val file = File(appCtx.filesDir, CATALOG_ETAG_FILE_NAME)
        runCatching {
            if (clean.isBlank()) file.delete() else file.writeText(clean, Charsets.UTF_8)
        }
    }

    fun encryptBytesToFile(context: Context, targetFile: File, plain: ByteArray): Boolean {
        return runCatching {
            val key = getOrCreateAesKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plain)
            val out = ByteBuffer.allocate(4 + iv.size + cipherText.size)
                .putInt(iv.size)
                .put(iv)
                .put(cipherText)
                .array()
            val tmp = File(targetFile.parentFile ?: context.filesDir, "${targetFile.name}.tmp")
            tmp.writeBytes(out)
            if (!tmp.renameTo(targetFile)) {
                targetFile.writeBytes(out)
                tmp.delete()
            }
            true
        }.getOrDefault(false)
    }

    fun decryptBytesFromFile(context: Context, sourceFile: File): ByteArray? {
        if (!sourceFile.exists()) return null
        return runCatching {
            val raw = sourceFile.readBytes()
            if (raw.size < 4 + GCM_IV_LEN + 16) return null
            val buf = ByteBuffer.wrap(raw)
            val ivLen = buf.int
            if (ivLen <= 0 || ivLen > 32 || raw.size <= 4 + ivLen) return null
            val iv = ByteArray(ivLen)
            buf.get(iv)
            val cipherText = ByteArray(buf.remaining())
            buf.get(cipherText)
            val key = getOrCreateAesKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.doFinal(cipherText)
        }.getOrNull()
    }

    @Synchronized
    private fun ensureEcKeyPair() {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (ks.containsAlias(EC_KEY_ALIAS)) return
        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            EC_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        kpg.generateKeyPair()
    }

    @Synchronized
    private fun getOrCreateAesKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(AES_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            AES_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }
}
