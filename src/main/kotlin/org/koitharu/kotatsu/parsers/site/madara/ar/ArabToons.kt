package org.koitharu.kotatsu.parsers.site.madara.ar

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
            } catch (e: Exception) {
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
        return doc.select("a[href*='/manga/'], a[href*='/series/']").mapNotNull { a ->
            val href = a.attrAsRelativeUrlOrNull("href") ?: return@mapNotNull null
            if (href.count { it == '/' } > 2) return@mapNotNull null
            val title = a.attr("title").ifEmpty { a.selectFirst("h1, h2, h3, h4, .title, span")?.text() }.orEmpty().trim()
            if (title.isEmpty() || title.length < 2) return@mapNotNull null
            val rawImg = a.selectFirst("img")?.src() ?: a.parent()?.selectFirst("img")?.src()
            Manga(
                id = generateUid(href),
                title = title,
                altTitle = null,
                url = href,
                publicUrl = href.toAbsoluteUrl(domain),
                rating = RATING_UNKNOWN,
                isNsfw = true,
                coverUrl = cleanImageUrl(rawImg),
                tags = emptySet(),
                state = null,
                author = null,
                source = source,
            )
        }.distinctBy { it.url }
    }

    override suspend fun getDetails(manga: Manga): Manga {
        val doc = webClient.httpGet(manga.url.toAbsoluteUrl(domain)).parseHtml()
        val chapters = doc.select("a[href*='/chapter'], a[href*='/manga/']").mapNotNull { a ->
            val href = a.attrAsRelativeUrlOrNull("href") ?: return@mapNotNull null
            if (href == manga.url || href.count { it == '/' } < 3) return@mapNotNull null
            val rawTitle = a.selectFirst("span, p, h3, h4, .chapter-title")?.text()?.trim()
                ?: a.ownText().trim().ifEmpty { a.text().trim() }
            val numberMatch = Regex("""\d+(\.\d+)?""").find(rawTitle)
                ?: Regex("""\d+(\.\d+)?""").find(href.substringAfterLast('/'))
            val number = numberMatch?.value?.toFloatOrNull() ?: 0f
            val cleanTitle = if (number > 0f) {
                val numStr = if (number % 1f == 0f) number.toInt().toString() else number.toString()
                "الفصل $numStr"
            } else {
                rawTitle.take(30)
            }
            MangaChapter(
                id = generateUid(href),
                title = cleanTitle,
                number = number,
                volume = 0,
                url = href,
                scanlator = null,
                uploadDate = 0L,
                branch = null,
                source = source,
            )
        }.distinctBy { it.url }.sortedBy { it.number }
        return manga.copy(
            description = doc.selectFirst(".description, .summary__content, p")?.text(),
            chapters = chapters,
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
