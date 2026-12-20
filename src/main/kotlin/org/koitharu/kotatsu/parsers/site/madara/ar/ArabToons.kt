package org.koitharu.kotatsu.parsers.site.madara.ar

import org.koitharu.kotatsu.parsers.MangaLoaderContext
import org.koitharu.kotatsu.parsers.MangaSourceParser
import org.koitharu.kotatsu.parsers.config.ConfigKey
import org.koitharu.kotatsu.parsers.core.PagedMangaParser
import org.koitharu.kotatsu.parsers.model.*
import org.koitharu.kotatsu.parsers.util.*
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

    override suspend fun getListPage(page: Int, order: SortOrder, filter: MangaListFilter): List<Manga> {
        val url = buildString {
            append("https://")
            append(domain)
            if (!filter.query.isNullOrEmpty()) {
                append("/browse?search=")
                append(filter.query.urlEncoded())
                append("&page=")
                append(page)
            } else {
                append("/latest-releases?page=")
                append(page)
            }
        }
        val doc = webClient.httpGet(url).parseHtml()
        return doc.select("a[href*='/manga/'], a[href*='/series/'], .manga-item, .series-card").mapNotNull { el ->
            val link = if (el.tagName() == "a") el else el.selectFirst("a") ?: return@mapNotNull null
            val href = link.attrAsRelativeUrlOrNull("href") ?: return@mapNotNull null
            val title = link.attr("title").ifEmpty { el.selectFirst("h3, h4, .title")?.text() }.orEmpty().trim()
            if (title.isEmpty()) return@mapNotNull null
            val img = el.selectFirst("img")?.src()
            Manga(
                id = generateUid(href),
                title = title,
                altTitle = null,
                url = href,
                publicUrl = href.toAbsoluteUrl(domain),
                rating = RATING_UNKNOWN,
                isNsfw = true,
                coverUrl = img.orEmpty(),
                tags = emptySet(),
                state = null,
                author = null,
                source = source,
            )
        }.distinctBy { it.url }
    }

    override suspend fun getDetails(manga: Manga): Manga {
        val doc = webClient.httpGet(manga.url.toAbsoluteUrl(domain)).parseHtml()
        val chapters = doc.select("a[href*='/chapter'], .chapter-item a, .wp-manga-chapter a").mapChapters(reversed = true) { i, a ->
            val href = a.attrAsRelativeUrl("href")
            MangaChapter(
                id = generateUid(href),
                title = a.text().trim(),
                number = i + 1f,
                volume = 0,
                url = href,
                scanlator = null,
                uploadDate = 0L,
                branch = null,
                source = source,
            )
        }
        return manga.copy(
            description = doc.selectFirst(".description, .summary__content, p")?.text(),
            chapters = chapters,
        )
    }

    override suspend fun getPages(chapter: MangaChapter): List<MangaPage> {
        val doc = webClient.httpGet(chapter.url.toAbsoluteUrl(domain)).parseHtml()
        return doc.select(".reading-content img, .chapter-images img, main img").mapNotNull { img ->
            val url = img.src() ?: return@mapNotNull null
            MangaPage(
                id = generateUid(url),
                url = url,
                preview = null,
                source = source,
            )
        }
    }
}
