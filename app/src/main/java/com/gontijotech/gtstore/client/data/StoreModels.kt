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
    val iconFile: String = "",
    val gameName: String = "",
    val region: String = "",
    val versionLabel: String = "",
    val variantSignature: String = "",
    val packageKey: String = ""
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

        val combined = "$title $fileName".uppercase()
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
        val cusaRegex = Regex("""CUSA\d{5}""", RegexOption.IGNORE_CASE)
        if (cusa.isNotBlank()) {
            cusaRegex.find(cusa)?.let { return it.value.uppercase() }
            return cusa.trim().uppercase()
        }
        cusaRegex.find(contentId)?.let { return it.value.uppercase() }
        cusaRegex.find(fileName)?.let { return it.value.uppercase() }
        cusaRegex.find(versionLabel)?.let { return it.value.uppercase() }
        cusaRegex.find(title)?.let { return it.value.uppercase() }
        return ""
    }

    /**
     * Para abas de região/CUSA, prioriza o CUSA do bloco de versão (versionLabel)
     * para manter DLCs cross-region dentro da mesma aba do Game Base.
     */
    fun extractVersionBlockCusa(): String {
        val cusaRegex = Regex("""CUSA\d{5}""", RegexOption.IGNORE_CASE)
        cusaRegex.find(versionLabel)?.let { return it.value.uppercase() }
        return extractCusa()
    }

    fun hasExplicitGameName(): Boolean {
        val cleaned = CatalogBuilder.cleanGameTitle(gameName)
        return cleaned.isNotBlank() && !CatalogBuilder.isGenericGameName(cleaned)
    }

    fun resolveGameName(): String = CatalogBuilder.resolveGameName(gameName, title)

    fun resolveRegion(): String = CatalogBuilder.resolveRegion(
        explicitRegion = region,
        versionLabel = versionLabel,
        fileName = fileName,
        contentId = contentId,
        title = title
    )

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
        return if (clean.isNotBlank()) "v${clean.removePrefix("v").removePrefix("V")}" else ""
    }
}

data class CatalogRegionGroup(
    val key: String,
    val region: String,
    val cusa: String,
    val label: String,
    val groupedPackages: Map<PackageKind, List<StorePackage>>,
    val totalCount: Int
)

data class CatalogGame(
    val id: Int,
    val key: String,
    val cusa: String,
    val contentId: String,
    val title: String,
    val cover: String,
    val associatedIds: List<Int>,
    val associatedCusas: List<String>,
    val associatedContentIds: List<String>,
    val gameCount: Int,
    val updateCount: Int,
    val dlcCount: Int,
    val searchIndex: String
)

data class CatalogCounters(
    val total: Int = 0,
    val game: Int = 0,
    val update: Int = 0,
    val dlc: Int = 0
)

object CatalogBuilder {
    private val DIACRITICS_REGEX = Regex("""\p{Mn}+""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
    private val SPECIAL_GLYPHS_REGEX = Regex("""[\uF000-\uF8FF™®©]""")
    private val META_SQUARE_BRACKETS_REGEX = Regex(
        """\[(?:UPDATE|PATCH|DLC|PS4|PKG|ISO|FPKG|BACKPORT|FIX|CUSA\d{5}|USA|EUR|EU|US|PT[-_]?BR|JPN|JP|ASIA|v\d[^\]]*)[^\]]*]""",
        RegexOption.IGNORE_CASE
    )
    private val META_PARENS_REGEX = Regex(
        """\((?:PS4|PKG|ISO|FPKG|CUSA\d{5}|USA|EUR|EU|US|PT[-_]?BR|JPN|JP|ASIA)\)""",
        RegexOption.IGNORE_CASE
    )
    private val DOWNLOAD_PREFIX_REGEX = Regex("""^download\s+""", RegexOption.IGNORE_CASE)
    private val SITE_SUFFIX_REGEX = Regex(
        """\s*[-|]\s*(?:superpsx(?:\.com)?|download(?:\s+links)?)\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val TRAILING_NOISE_REGEX = Regex(
        """(?:\s+(?:PS4|PKG|FPKG|ISO|FREE\s+DOWNLOAD|DOWNLOAD))+\s*$""",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_BRACKETS_REGEX = Regex("""\[.*?]|\(.*?\)|「.*?」""")
    private val NUMERAL_TOKEN_REGEX = Regex("""^(?:\d+|i{1,3}|iv|v|vi{0,3}|ix|x)$""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    private val GENERIC_GAME_NAMES = setOf(
        "download",
        "download links",
        "downloads",
        "links",
        "superpsx",
        "superpsx com",
        "ps4",
        "pkg",
        "ps4 pkg",
        "ps4 games",
        "versao unica",
        "post direto",
        "arquivo ps4",
        "sem titulo",
        "jogo ps4",
        "game",
        "base"
    )

    private val STOP_WORDS = setOf("of", "the", "and", "for", "in", "on", "at", "to", "a", "de", "do", "da", "e")

    private val ROMAN_MAP = mapOf(
        "i" to "1", "ii" to "2", "iii" to "3", "iv" to "4", "v" to "5",
        "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9", "x" to "10",
        "1" to "i", "2" to "ii", "3" to "iii", "4" to "iv", "5" to "v",
        "6" to "vi", "7" to "vii", "8" to "viii", "9" to "ix", "10" to "x"
    )

    private val ALIASES = listOf(
        "grand theft auto" to "gta",
        "red dead redemption" to "rdr",
        "resident evil" to "re biohazard",
        "biohazard" to "resident evil re",
        "god of war" to "gow",
        "the last of us" to "tlou",
        "call of duty" to "cod",
        "mortal kombat" to "mk",
        "gran turismo" to "gt",
        "pro evolution soccer" to "pes efootball",
        "efootball" to "pes",
        "ea sports fc" to "fifa fc",
        "need for speed" to "nfs",
        "devil may cry" to "dmc",
        "metal gear solid" to "mgs",
        "dragon ball" to "db dbz",
        "final fantasy" to "ff",
        "street fighter" to "sf",
        "assassin s creed" to "assassins creed ac",
        "assassins creed" to "ac",
        "spider man" to "spiderman homem aranha",
        "bloodborne" to "bb",
        "dark souls" to "ds",
        "elden ring" to "er",
        "uncharted" to "u4",
        "shadow of the colossus" to "sotc"
    )

    fun cleanGameTitle(raw: String): String {
        val s = raw.trim()
        if (s.isBlank()) return ""
        return s
            .replace(SPECIAL_GLYPHS_REGEX, " ")
            .replace(DOWNLOAD_PREFIX_REGEX, "")
            .replace(SITE_SUFFIX_REGEX, "")
            .replace(META_SQUARE_BRACKETS_REGEX, " ")
            .replace(META_PARENS_REGEX, " ")
            .replace(GENERIC_BRACKETS_REGEX, " ")
            .replace(TRAILING_NOISE_REGEX, " ")
            .replace(MULTI_SPACE_REGEX, " ")
            .trim()
            .trim('-', '|', ':')
            .trim()
    }

    fun normalizedGameKey(raw: String): String {
        val cleaned = cleanGameTitle(raw).ifBlank { raw.trim() }
        if (cleaned.isBlank()) return ""
        val decomposed = Normalizer.normalize(cleaned, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "")
            .lowercase(Locale.ROOT)
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
    }

    fun isGenericGameName(raw: String): Boolean {
        val norm = normalizedGameKey(raw)
        if (norm.length < 2) return true
        return norm in GENERIC_GAME_NAMES
    }

    fun resolveGameName(explicitGameName: String, title: String): String {
        val cleanExplicit = cleanGameTitle(explicitGameName)
        if (cleanExplicit.isNotBlank() && !isGenericGameName(cleanExplicit)) return cleanExplicit
        val fromTitle = cleanGameTitle(title)
        return fromTitle.ifBlank { title.trim().ifBlank { "Jogo PS4" } }
    }

    fun detectRegionInText(raw: String): String {
        val up = raw.uppercase()
        if (up.isBlank()) return ""
        return when {
            Regex("""\b(PT[-_]?BR|BRAZIL|BRAZILIAN|BRASIL|PORTUGUESE|PORTUGUES)\b""").containsMatchIn(up) -> "PT-BR"
            Regex("""\b(USA|US|NTSC[-_]?U)\b""").containsMatchIn(up) -> "USA"
            Regex("""\b(EUR|EU|PAL)\b""").containsMatchIn(up) -> "EUR"
            Regex("""\b(JPN|JP|JAPAN|NTSC[-_]?J)\b""").containsMatchIn(up) -> "JPN"
            Regex("""\b(ASIA|ASI|HK|CHN|CHT|KOR|CN)\b""").containsMatchIn(up) -> "ASIA"
            else -> ""
        }
    }

    fun normalizeRegionTag(raw: String): String {
        val up = raw.trim().uppercase()
        return when {
            up.isBlank() -> ""
            up == "PT-BR" || up == "PT_BR" || up == "PTBR" || up == "BRAZIL" || up == "BRASIL" -> "PT-BR"
            up == "USA" || up == "US" || up == "NTSC-U" -> "USA"
            up == "EUR" || up == "EU" || up == "PAL" -> "EUR"
            up == "JPN" || up == "JP" || up == "JAPAN" || up == "NTSC-J" -> "JPN"
            up == "ASIA" || up == "AS" || up == "HK" || up == "CN" || up == "KOR" || up == "CH" -> "ASIA"
            up == "OUTRO" || up == "OTHER" -> "OUTRO"
            else -> detectRegionInText(up).ifBlank { up }
        }
    }

    fun resolveRegion(
        explicitRegion: String = "",
        versionLabel: String = "",
        fileName: String = "",
        contentId: String = "",
        title: String = ""
    ): String {
        val normExplicit = normalizeRegionTag(explicitRegion)
        if (normExplicit.isNotBlank()) return normExplicit

        val fromMeta = detectRegionInText("$versionLabel $fileName $title")
        if (fromMeta.isNotBlank()) return fromMeta

        val cidUpper = contentId.trim().uppercase()
        return when {
            cidUpper.startsWith("UP") -> "USA"
            cidUpper.startsWith("EP") -> "EUR"
            cidUpper.startsWith("JP") -> "JPN"
            cidUpper.startsWith("HP") || cidUpper.startsWith("KP") -> "ASIA"
            else -> "OUTRO"
        }
    }

    fun regionSortWeight(region: String): Int {
        return when (normalizeRegionTag(region)) {
            "PT-BR" -> 0
            "USA" -> 1
            "EUR" -> 2
            "ASIA" -> 3
            "JPN" -> 4
            else -> 5
        }
    }

    fun computeCounters(packages: List<StorePackage>): CatalogCounters {
        var gameCount = 0
        var updateCount = 0
        var dlcCount = 0
        for (pkg in packages) {
            when (pkg.resolvePackageKind()) {
                PackageKind.GAME -> gameCount++
                PackageKind.UPDATE -> updateCount++
                PackageKind.DLC -> dlcCount++
            }
        }
        return CatalogCounters(
            total = packages.size,
            game = gameCount,
            update = updateCount,
            dlc = dlcCount
        )
    }

    fun getGameFamilyKey(pkg: StorePackage): String {
        val cleanExplicit = cleanGameTitle(pkg.gameName)
        if (cleanExplicit.isNotBlank() && !isGenericGameName(cleanExplicit)) {
            val normExplicit = normalizedGameKey(cleanExplicit)
            if (normExplicit.isNotBlank()) {
                return "GAME::$normExplicit"
            }
        }

        // Fallback apenas para itens legados sem gameName válido
        val normTitle = normalizedGameKey(cleanGameTitle(pkg.title))
        if (normTitle.length >= 2) {
            return "TITLE::$normTitle"
        }
        return pkg.extractCusa().ifBlank { "PKG_${pkg.resolveIndex()}" }
    }

    fun normalizeSearchText(str: String): String {
        if (str.isBlank()) return ""
        val decomposed = Normalizer.normalize(str, Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "")
            .lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
    }

    fun buildSearchTokensForTitle(title: String): String {
        val norm = normalizeSearchText(title)
        if (norm.isBlank()) return ""

        val extras = mutableListOf(norm, norm.replace(" ", ""))
        val words = norm.split(" ").filter { it.isNotBlank() }

        if (words.size >= 2) {
            extras.add(words.joinToString("") { it.first().toString() })
            val coreWords = words.filter { it !in STOP_WORDS }
            if (coreWords.size >= 2) {
                extras.add(coreWords.joinToString("") { it.first().toString() })
            }
            val lastWord = words.last()
            if (words.size >= 3 && NUMERAL_TOKEN_REGEX.matches(lastWord)) {
                extras.add(words.dropLast(1).joinToString("") { it.first().toString() })
            }
        }

        val swappedWords = words.joinToString(" ") { ROMAN_MAP[it] ?: it }
        if (swappedWords != norm) {
            extras.add(swappedWords)
            extras.add(swappedWords.replace(" ", ""))
        }

        val lastTok = words.lastOrNull().orEmpty()
        val isLastNumeral = NUMERAL_TOKEN_REGEX.matches(lastTok)
        val swappedLastTok = ROMAN_MAP[lastTok] ?: lastTok
        if (words.size >= 3 && isLastNumeral) {
            val baseAcronym = words.dropLast(1).joinToString("") { it.first().toString() }
            extras.add(baseAcronym + lastTok)
            if (swappedLastTok != lastTok) extras.add(baseAcronym + swappedLastTok)
        }

        for ((phrase, alias) in ALIASES) {
            if (norm.contains(phrase)) {
                extras.add(alias)
                if (isLastNumeral) {
                    alias.split(" ").forEach { a ->
                        extras.add(a + lastTok)
                        if (swappedLastTok != lastTok) extras.add(a + swappedLastTok)
                    }
                }
            }
        }

        return extras.joinToString(" ")
    }

    private data class MutableCatalogEntry(
        val id: Int,
        val key: String,
        val cusa: String,
        val contentId: String,
        val title: String,
        var cover: String,
        val associatedIds: LinkedHashSet<Int>,
        val cusaBestRegionWeight: MutableMap<String, Int>,
        val associatedContentIds: LinkedHashSet<String>,
        val searchParts: MutableList<String>,
        var gameCount: Int,
        var updateCount: Int,
        var dlcCount: Int
    )

    fun buildCatalog(packages: List<StorePackage>): List<CatalogGame> {
        val catalogMap = LinkedHashMap<String, MutableCatalogEntry>()

        for (item in packages) {
            if (item.resolvePackageKind() != PackageKind.GAME) continue
            val famKey = getGameFamilyKey(item)
            val cusa = item.extractVersionBlockCusa()
            val idx = item.resolveIndex()
            val rawTitle = item.title
            val cleanTitle = item.resolveGameName()
            val reg = item.resolveRegion()
            val regWeight = regionSortWeight(reg)
            val cid = item.contentId.uppercase().trim()

            val existing = catalogMap[famKey]
            if (existing == null) {
                val ids = linkedSetOf<Int>().apply { if (idx > 0) add(idx) }
                val cusaWeights = LinkedHashMap<String, Int>().apply {
                    if (cusa.isNotBlank()) put(cusa, regWeight)
                }
                val cids = linkedSetOf<String>().apply { if (cid.isNotBlank()) add(cid) }
                catalogMap[famKey] = MutableCatalogEntry(
                    id = idx,
                    key = famKey,
                    cusa = cusa,
                    contentId = item.contentId,
                    title = cleanTitle,
                    cover = item.resolveCoverUrl(),
                    associatedIds = ids,
                    cusaBestRegionWeight = cusaWeights,
                    associatedContentIds = cids,
                    searchParts = mutableListOf(
                        buildSearchTokensForTitle(cleanTitle),
                        normalizeSearchText(rawTitle),
                        normalizeSearchText(item.fileName),
                        normalizeSearchText(item.contentId),
                        normalizeSearchText(cusa),
                        normalizeSearchText(reg),
                        normalizeSearchText(item.versionLabel)
                    ),
                    gameCount = 1,
                    updateCount = 0,
                    dlcCount = 0
                )
            } else {
                if (idx > 0) existing.associatedIds.add(idx)
                if (cusa.isNotBlank()) {
                    val prev = existing.cusaBestRegionWeight[cusa]
                    if (prev == null || regWeight < prev) {
                        existing.cusaBestRegionWeight[cusa] = regWeight
                    }
                }
                if (cid.isNotBlank()) existing.associatedContentIds.add(cid)
                if (existing.cover.isBlank()) existing.cover = item.resolveCoverUrl()
                existing.searchParts.addAll(
                    listOf(
                        normalizeSearchText(rawTitle),
                        normalizeSearchText(item.fileName),
                        normalizeSearchText(cid),
                        normalizeSearchText(cusa),
                        normalizeSearchText(reg),
                        normalizeSearchText(item.versionLabel)
                    )
                )
                existing.gameCount += 1
            }
        }

        for (extra in packages) {
            val kind = extra.resolvePackageKind()
            if (kind == PackageKind.GAME) continue
            val extraFam = getGameFamilyKey(extra)
            val extraCusa = extra.extractVersionBlockCusa()
            val extraContentId = extra.contentId.uppercase().trim()
            val extraIdx = extra.resolveIndex()
            val extraReg = extra.resolveRegion()
            val extraRegWeight = regionSortWeight(extraReg)

            var parent = catalogMap[extraFam]
            // Nunca mistura itens com gameName explícito em outro card via CUSA/Content-ID
            if (parent == null && !extra.hasExplicitGameName()) {
                for (candidate in catalogMap.values) {
                    if (extraCusa.isNotBlank() && extraCusa in candidate.cusaBestRegionWeight) {
                        parent = candidate
                        break
                    }
                    if (extraContentId.isNotBlank() && candidate.associatedContentIds.any { it == extraContentId }) {
                        parent = candidate
                        break
                    }
                    if (extraContentId.isNotBlank() && candidate.cusaBestRegionWeight.keys.any {
                            it.isNotBlank() && extraContentId.contains(it)
                        }
                    ) {
                        parent = candidate
                        break
                    }
                }
            }

            if (parent != null) {
                if (extraIdx > 0) parent.associatedIds.add(extraIdx)
                if (extraCusa.isNotBlank()) {
                    val prev = parent.cusaBestRegionWeight[extraCusa]
                    if (prev == null || extraRegWeight < prev) {
                        parent.cusaBestRegionWeight[extraCusa] = extraRegWeight
                    }
                }
                if (extraContentId.isNotBlank()) parent.associatedContentIds.add(extraContentId)
                parent.searchParts.addAll(
                    listOf(
                        normalizeSearchText(extra.title),
                        normalizeSearchText(extra.fileName),
                        normalizeSearchText(extraCusa),
                        normalizeSearchText(extraReg),
                        normalizeSearchText(extra.versionLabel)
                    )
                )
                if (kind == PackageKind.UPDATE) parent.updateCount += 1
                else if (kind == PackageKind.DLC) parent.dlcCount += 1
            }
        }

        val collator = Collator.getInstance(Locale("pt", "BR")).apply {
            strength = Collator.PRIMARY
        }

        return catalogMap.values.map { entry ->
            val sortedCusas = entry.cusaBestRegionWeight.entries
                .sortedWith(compareBy<Map.Entry<String, Int>>({ it.value }, { it.key }))
                .map { it.key }
            CatalogGame(
                id = entry.id,
                key = entry.key,
                cusa = sortedCusas.firstOrNull() ?: entry.cusa,
                contentId = entry.contentId,
                title = entry.title,
                cover = entry.cover,
                associatedIds = entry.associatedIds.toList(),
                associatedCusas = sortedCusas,
                associatedContentIds = entry.associatedContentIds.toList(),
                gameCount = entry.gameCount,
                updateCount = entry.updateCount,
                dlcCount = entry.dlcCount,
                searchIndex = entry.searchParts.filter { it.isNotBlank() }.joinToString(" ")
            )
        }.sortedWith { a, b -> collator.compare(a.title, b.title) }
    }

    private fun getRelatedPackagesList(game: CatalogGame, allPackages: List<StorePackage>): List<StorePackage> {
        val gameHasExplicitKey = game.key.startsWith("GAME::")
        return allPackages.filter { pkg ->
            val pkgFam = getGameFamilyKey(pkg)
            if (pkg.hasExplicitGameName() && gameHasExplicitKey) {
                return@filter pkgFam == game.key
            }

            val idx = pkg.resolveIndex()
            if (idx > 0 && idx in game.associatedIds) return@filter true
            if (pkgFam == game.key) return@filter true
            if (pkg.hasExplicitGameName()) return@filter false

            val cusa = pkg.extractVersionBlockCusa()
            if (cusa.isNotBlank() && cusa in game.associatedCusas) return@filter true
            val cid = pkg.contentId.uppercase().trim()
            if (cid.isNotBlank() && (cid in game.associatedContentIds || game.associatedCusas.any {
                    it.isNotBlank() && cid.contains(it)
                })
            ) {
                return@filter true
            }
            false
        }
    }

    private fun sortPackagesWithinKind(items: List<StorePackage>): List<StorePackage> {
        return items.sortedWith(
            compareBy<StorePackage>(
                { regionSortWeight(it.resolveRegion()) },
                { it.extractVersionBlockCusa() },
                { it.version },
                { it.variantSignature },
                { it.title.lowercase() },
                { it.resolveIndex() }
            )
        )
    }

    fun getRelatedPackages(game: CatalogGame, allPackages: List<StorePackage>): Map<PackageKind, List<StorePackage>> {
        val related = getRelatedPackagesList(game, allPackages)
        return mapOf(
            PackageKind.GAME to sortPackagesWithinKind(related.filter { it.resolvePackageKind() == PackageKind.GAME }),
            PackageKind.UPDATE to sortPackagesWithinKind(related.filter { it.resolvePackageKind() == PackageKind.UPDATE }),
            PackageKind.DLC to sortPackagesWithinKind(related.filter { it.resolvePackageKind() == PackageKind.DLC })
        )
    }

    fun buildRegionGroups(game: CatalogGame, allPackages: List<StorePackage>): List<CatalogRegionGroup> {
        val related = getRelatedPackagesList(game, allPackages)
        if (related.isEmpty()) return emptyList()

        val byRegionCusa = related.groupBy { pkg ->
            val reg = pkg.resolveRegion()
            val cusa = pkg.extractVersionBlockCusa()
            if (cusa.isNotBlank()) "$reg|$cusa" else "$reg|NO_CUSA"
        }

        return byRegionCusa.map { (regKey, regItems) ->
            val first = regItems.first()
            val reg = first.resolveRegion()
            val cusa = regKey.substringAfter('|', "").takeIf { it != "NO_CUSA" }.orEmpty()
            val label = if (cusa.isNotBlank()) "$reg • $cusa" else reg
            val grouped = mapOf(
                PackageKind.GAME to sortPackagesWithinKind(regItems.filter { it.resolvePackageKind() == PackageKind.GAME }),
                PackageKind.UPDATE to sortPackagesWithinKind(regItems.filter { it.resolvePackageKind() == PackageKind.UPDATE }),
                PackageKind.DLC to sortPackagesWithinKind(regItems.filter { it.resolvePackageKind() == PackageKind.DLC })
            )
            CatalogRegionGroup(
                key = regKey,
                region = reg,
                cusa = cusa,
                label = label,
                groupedPackages = grouped,
                totalCount = regItems.size
            )
        }.sortedWith(
            compareBy<CatalogRegionGroup>(
                { regionSortWeight(it.region) },
                { it.cusa }
            )
        )
    }
}
