package com.gontijotech.gtstore.client.data

import java.text.Collator
import java.text.Normalizer
import java.util.Locale

enum class PackageKind(val label: String) {
    GAME("GAME"),
    UPDATE("UPDATE"),
    DLC("DLC")
}

data class StorePackage(
    val catalogIndex: Int = 0,
    val id: Int? = null,
    val title: String = "",
    val url: String = "",
    val directUrl: String = "",
    val packageUrl: String = "",
    val sourceUrl: String = "",
    val category: String = "",
    val type: String = "",
    val contentId: String = "",
    val cusa: String = "",
    val version: String = "",
    val fileName: String = "",
    val size: Long = 0L,
    val sizeFormatted: String = "",
    val digest: String = "",
    val iconUrl: String = "",
    val iconFile: String = ""
) {
    fun resolveIndex(): Int = when {
        catalogIndex > 0 -> catalogIndex
        id != null && id > 0 -> id
        else -> 0
    }

    fun resolveDirectPkgUrl(): String =
        url.ifBlank { directUrl }.ifBlank { packageUrl }.trim()

    fun resolveCoverUrl(): String {
        if (iconUrl.isNotBlank()) return iconUrl.trim()
        val idx = resolveIndex()
        if (iconFile.isNotBlank() && idx > 0) {
            return "https://loja.gontijotech.com.br/api/package-icon/$idx"
        }
        return ""
    }

    fun resolvePackageKind(): PackageKind {
        val cat = category.lowercase().trim()
        val t = type.uppercase().trim()
        if (cat == "gd" || cat == "gda" || t == "GAME") return PackageKind.GAME
        if (cat == "gp" || t == "UPDATE" || t == "PATCH") return PackageKind.UPDATE
        if (cat == "ac" || t == "DLC" || t == "ADDCONT") return PackageKind.DLC

        val combined = "$title$fileName".uppercase()
        if (combined.contains("UPDATE") || combined.contains("PATCH") || combined.contains("ATUALIZA")) {
            return PackageKind.UPDATE
        }
        if (combined.contains("DLC") || combined.contains("EXPANS") ||
            combined.contains("ADDON") || combined.contains("ADD-ON")
        ) {
            return PackageKind.DLC
        }
        return PackageKind.GAME
    }

    fun resolveCategoryCode(): String {
        if (category.isNotBlank()) return category.trim()
        return when (resolvePackageKind()) {
            PackageKind.GAME -> "gd"
            PackageKind.UPDATE -> "gp"
            PackageKind.DLC -> "ac"
        }
    }

    fun extractCusa(): String {
        if (cusa.isNotBlank()) return cusa.trim().uppercase()
        val cusaRegex = Regex("""CUSA\d{5}""", RegexOption.IGNORE_CASE)
        cusaRegex.find(contentId)?.let { return it.value.uppercase() }
        cusaRegex.find(fileName)?.let { return it.value.uppercase() }
        return ""
    }

    fun normalizedContentId(): String {
        val clean = contentId.trim().uppercase()
        return if (clean.length >= 16) clean else ""
    }

    fun formattedSize(): String {
        if (size > 0L) {
            val gb = size.toDouble() / (1024.0 * 1024.0 * 1024.0)
            if (gb >= 1.0) return String.format(Locale.US, "%.2f GB", gb)
            val mb = size.toDouble() / (1024.0 * 1024.0)
            return String.format(Locale.US, "%.1f MB", mb)
        }
        return sizeFormatted.trim()
    }

    fun formattedVersion(): String {
        val clean = version.trim()
        return if (clean.isNotBlank
