package org.koitharu.kotatsu.parsers.site.madara.ar

import org.json.JSONArray
import org.json.JSONObject
import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaSourceParser
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.core.PagedMangaParser
import org.koitharu.kotatsu.parsers.model.*
import org.koitharu.kotatsu.parsers.util.*
import java.net.URLDecoder
import java.util.*

@MangaSourceParser("ARABTOONS", "ArabToons", "ar", ContentType.HENTAI)
internal class ArabToons(context: MangaLoaderContext) :
    PagedMangaParser(context, MangaParserSource.ARABTOONS, 24) {

    override val configKeyDomain = ConfigKey.Domain("arabtoons.net")

    override val availableSortOrders: Set<SortOrder> = EnumSet.of(
        SortOrder.UPDATED,
        SortOrder.POPULARITY,
        SortOrder.NEWEST,
    )

    override val filterCapabilities: MangaListFilterCapabilities
        get() = MangaListFilterCapabilities(
            isSearchSupported = true,
        )

    override suspend fun getFilterOptions() = MangaListFilterOptions()

    private fun cleanImageUrl(rawUrl: String?): String {
        if (rawUrl.isNullOrEmpty()) return ""
        if (rawUrl.contains("_next/image") && rawUrl.contains("url=")) {
            val encoded = rawUrl.substringAfter("url=").substringBefore("&")
            return try {
                URLDecoder.decode(encoded, "UTF-8").toAbsoluteUrl(domain)
            } catch (_: Exception) {
                rawUrl.toAbsoluteUrl(domain)
            }
        }
        return rawUrl.toAbsoluteUrl(domain)
    }

    override suspend fun getListPage(page: Int, order: SortOrder, filter: MangaListFilter): List<Manga> {
        val url = buildString {
            append("https://")
            append(domain)
            if (!filter.query.isNullOrEmpty()) {
                append("/browse?search=")
                append(filter.query.urlEncoded())
                append("&page=")
                append(page)
            } else if (page == 1) {
                append("/")
            } else {
                append("/browse?page=")
                append(page)
            }
        }
        val doc = webClient.httpGet(url).parseHtml()
        val list = mutableListOf<Manga>()
        doc.select("a[href*='/manga/'], a[href*='/series/']").forEach { a ->
            val href = a.attrAsRelativeUrlOrNull("href") ?: return@forEach
            val cleanHref = href.substringBefore("?").trimEnd('/')
            if (cleanHref.count { it == '/' } != 2) return@forEach
            val imgEl = a.selectFirst("img") ?: a.parent()?.selectFirst("img")
            val rawTitle = a.attr("title")
                .ifEmpty { imgEl?.attr("alt").orEmpty() }
                .ifEmpty { a.selectFirst("h1, h2, h3, h4, .title, p, span")?.text().orEmpty() }
                .ifEmpty {
                    try {
                        URLDecoder.decode(cleanHref.substringAfterLast('/'), "UTF-8").replace("-", " ")
                    } catch (_: Exception) {
                        cleanHref.substringAfterLast('/').replace("-", " ")
                    }
                }.trim()
            if (rawTitle.length < 2 || rawTitle.contains("الفصل")) return@forEach
            list.add(
                Manga(
                    id = generateUid(cleanHref),
                    title = rawTitle,
                    altTitle = null,
                    url = cleanHref,
                    publicUrl = cleanHref.toAbsoluteUrl(domain),
                    rating = RATING_UNKNOWN,
                    isNsfw = true,
                    coverUrl = cleanImageUrl(imgEl?.src()),
                    tags = emptySet(),
                    state = null,
                    author = null,
                    source = source,
                )
            )
        }
        return list.distinctBy { it.url }
    }

    private fun extractChaptersRecursive(node: Any?, mangaUrl: String, out: MutableList<MangaChapter>) {
        when (node) {
            is JSONObject -> {
                val slug = node.optString("slug").ifEmpty { node.optString("url") }
                val numRaw = node.optString("number")
                    .ifEmpty { node.optString("chapterNumber") }
                    .ifEmpty { node.optString("chapter_number") }
                if (numRaw.isNotEmpty() && (node.has("chapterNumber") || node.has("chapter_number") || node.has("number"))) {
                    val num = numRaw.toFloatOrNull() ?: Regex("""\d+(\.\d+)?""").find(numRaw)?.value?.toFloatOrNull() ?: -1f
                    if (num >= 0f) {
                        val cUrl = when {
                            slug.startsWith("http") -> slug.toRelativeUrl(domain)
                            slug.startsWith("/") -> slug
                            slug.isNotEmpty() -> "${mangaUrl.trimEnd('/')}/$slug"
                            else -> "${mangaUrl.trimEnd('/')}/chapter-$numRaw"
                        }
                        val numStr = if (num % 1f == 0f) num.toInt().toString() else num.toString()
                        out.add(
                            MangaChapter(
                                id = generateUid(cUrl),
                                title = "الفصل $numStr",
                                number = num,
                                volume = 0,
                                url = cUrl,
                                scanlator = null,
                                uploadDate = 0L,
                                branch = null,
                                source = source,
                            )
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    extractChaptersRecursive(node.opt(keys.next()), mangaUrl, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    extractChaptersRecursive(node.opt(i), mangaUrl, out)
                }
            }
        }
    }

    override suspend fun getDetails(manga: Manga): Manga {
        val fullUrl = manga.url.toAbsoluteUrl(domain)
        val doc = webClient.httpGet(fullUrl).parseHtml()
        val pageTitle = doc.selectFirst("h1, h2.title")?.text()?.trim()?.ifEmpty { manga.title } ?: manga.title
        val chapters = mutableListOf<MangaChapter>()

        doc.select("script").forEach { script ->
            val data = script.data()
            if (data.contains("chapterNumber") || data.contains("chapter_number") || data.contains("\"chapters\"")) {
                try {
                    if (script.id() == "__NEXT_DATA__") {
                        extractChaptersRecursive(JSONObject(data), manga.url, chapters)
                    } else {
                        val jsonMatches = Regex("""\{.*?"chapters"\s*:\s*\[.*?\].*?\}""").findAll(data)
                        for (m in jsonMatches) {
                            try {
                                extractChaptersRecursive(JSONObject(m.value), manga.url, chapters)
                            } catch (_: Exception) {
                            }
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }

        if (chapters.isEmpty()) {
            doc.select("a[href*='/manga/'], a[href*='/chapter']").forEach { a ->
                val href = a.attrAsRelativeUrlOrNull("href") ?: return@forEach
                val cleanHref = href.substringBefore("?").trimEnd('/')
                if (cleanHref == manga.url.trimEnd('/') || cleanHref.count { it == '/' } < 3) return@forEach
                val text = a.selectFirst("span, p, h3, h4")?.text()?.trim() ?: a.ownText().trim().ifEmpty { a.text().trim() }
                val num = Regex("""\d+(\.\d+)?""").find(text)?.value?.toFloatOrNull()
                    ?: Regex("""\d+(\.\d+)?""").find(cleanHref.substringAfterLast('/'))?.value?.toFloatOrNull()
                    ?: 0f
                val numStr = if (num % 1f == 0f) num.toInt().toString() else num.toString()
                chapters.add(
                    MangaChapter(
                        id = generateUid(cleanHref),
                        title = if (num > 0f) "الفصل $numStr" else text.take(25),
                        number = num,
                        volume = 0,
                        url = cleanHref,
                        scanlator = null,
                        uploadDate = 0L,
                        branch = null,
                        source = source,
                    )
                )
            }
        }

        return manga.copy(
            title = pageTitle,
            description = doc.selectFirst(".description, .summary__content, p")?.text(),
            chapters = chapters.distinctBy { it.number }.sortedBy { it.number },
        )
    }

    override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
        val doc = webClient.httpGet(chapter.url.toAbsoluteUrl(domain)).parseHtml()
        return doc.select(".reading-content img, .chapter-images img, main img").mapNotNull { img ->
            val rawUrl = img.src() ?: return@mapNotNull null
            val url = cleanImageUrl(rawUrl)
            if (url.contains("logo") || url.contains("avatar") || url.contains("icon")) return@mapNotNull null
            MangaPage(
                id = generateUid(url),
                url = url,
                preview = null,
                source = source,
            )
        }
    }
}
