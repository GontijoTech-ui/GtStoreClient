package com.gontijotech.gtstore.client

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Grava logs de validação diretamente na pasta pública Downloads do Android
 * (Downloads/gtstore_cliente_log.txt) sem exigir permissão extra no Android 10+.
 */
object GTStoreFileLogger {

    private const val DEFAULT_DOWNLOADS_LOG_NAME = "gtstore_cliente_log.txt"
    private val lineDateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    private val sessionFileDateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
    private val REMOTE_URL_REGEX = Regex("""https?://([^/\s"']+)([^\s"']*)""", RegexOption.IGNORE_CASE)

    private var activeDownloadsFileName: String = DEFAULT_DOWNLOADS_LOG_NAME
    private var cachedDownloadsUri: Uri? = null
    private var sessionHeaderWritten: Boolean = false

    private fun sanitizeMessage(raw: String): String {
        return REMOTE_URL_REGEX.replace(raw) { match ->
            val host = match.groupValues.getOrNull(1).orEmpty().lowercase()
            val isLanHost = host.startsWith("192.168.") ||
                host.startsWith("10.") ||
                host.startsWith("127.0.0.1") ||
                host.startsWith("localhost")
            if (isLanHost) match.value else "[https://$host/***]"
        }
    }

    @Synchronized
    fun log(context: Context, tag: String, message: String) {
        val safeMessage = sanitizeMessage(message)
        Log.d(tag, safeMessage)
        val appCtx = context.applicationContext ?: context
        val lines = ArrayList<String>(2)
        if (!sessionHeaderWritten) {
            sessionHeaderWritten = true
            lines.add(
                formatLine(
                    "GTStore-Log",
                    "=== INÍCIO DA SESSÃO GTSTORE CLIENTE | Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) ==="
                )
            )
        }
        lines.add(formatLine(tag, safeMessage))
        val payload = lines.joinToString(separator = "") { it }.toByteArray(Charsets.UTF_8)

        val wroteDownloads = writePayloadToDownloads(appCtx, payload)
        if (!wroteDownloads) {
            writePayloadToAppFallback(appCtx, payload)
        }
    }

    @Synchronized
    fun clear(context: Context) {
        val appCtx = context.applicationContext ?: context
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val uri = cachedDownloadsUri ?: findDownloadsUri(appCtx, activeDownloadsFileName)
                if (uri != null) {
                    appCtx.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(ByteArray(0))
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val outFile = File(dir, activeDownloadsFileName)
                if (outFile.exists()) outFile.writeText("")
            }
        }
        runCatching {
            val fallback = getAppFallbackFile(appCtx)
            if (fallback.exists()) fallback.writeText("")
        }
        sessionHeaderWritten = false
    }

    private fun formatLine(tag: String, message: String): String {
        val timestamp = lineDateFormat.format(Date())
        return "[$timestamp] [$tag] $message\n"
    }

    private fun writePayloadToDownloads(context: Context, payload: ByteArray): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val existing = cachedDownloadsUri ?: findDownloadsUri(context, activeDownloadsFileName)
                if (existing != null) {
                    val appended = runCatching {
                        resolver.openOutputStream(existing, "wa")?.use { out ->
                            out.write(payload)
                        } != null
                    }.getOrDefault(false)
                    if (appended) {
                        cachedDownloadsUri = existing
                        return true
                    }
                    // Se o arquivo antigo pertencia a outra instalação do APK, cria um arquivo novo para esta sessão
                    cachedDownloadsUri = null
                    activeDownloadsFileName = "gtstore_cliente_log_${sessionFileDateFormat.format(Date())}.txt"
                }

                val createdUri = createDownloadsUri(context, activeDownloadsFileName) ?: return false
                cachedDownloadsUri = createdUri
                val wroteNew = runCatching {
                    resolver.openOutputStream(createdUri, "wa")?.use { out ->
                        out.write(payload)
                    } != null
                }.getOrDefault(false)

                if (wroteNew) {
                    true
                } else {
                    resolver.openOutputStream(createdUri, "w")?.use { out ->
                        out.write(payload)
                    } != null
                }
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                val outFile = File(downloadsDir, activeDownloadsFileName)
                outFile.appendBytes(payload)
                true
            }
        } catch (e: Exception) {
            Log.w("GTStore-Log", "Falha ao gravar log em Downloads: ${e.message}")
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun findDownloadsUri(context: Context, displayName: String): Uri? {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.Downloads._ID)
        val selection = "${MediaStore.Downloads.DISPLAY_NAME} = ?"
        val selectionArgs = arrayOf(displayName)
        return runCatching {
            resolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.Downloads.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID))
                    ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun createDownloadsUri(context: Context, displayName: String): Uri? {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, displayName)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        return runCatching {
            context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
    }

    private fun writePayloadToAppFallback(context: Context, payload: ByteArray) {
        runCatching {
            val file = getAppFallbackFile(context)
            file.parentFile?.mkdirs()
            file.appendBytes(payload)
        }
    }

    private fun getAppFallbackFile(context: Context): File {
        val baseDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(baseDir, DEFAULT_DOWNLOADS_LOG_NAME)
    }
}
