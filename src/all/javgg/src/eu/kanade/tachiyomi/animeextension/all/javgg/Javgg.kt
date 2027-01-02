package eu.kanade.tachiyomi.animeextension.all.javgg

import androidx.preference.ListPreference
import androidx.preference.PreferenceScreen
import aniyomi.lib.okruextractor.OkruExtractor
import aniyomi.lib.streamwishextractor.StreamWishExtractor
import aniyomi.lib.vidaraextractor.VidaraExtractor
import aniyomi.lib.vidhideextractor.VidHideExtractor
import aniyomi.lib.vidhideextractor.VidHideStreamInterceptor
import aniyomi.lib.voeextractor.VoeExtractor
import aniyomi.lib.youruploadextractor.YourUploadExtractor
import eu.kanade.tachiyomi.animesource.ConfigurableAnimeSource
import eu.kanade.tachiyomi.animesource.model.AnimeFilter
import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import keiyoushi.network.get
import keiyoushi.network.post
import keiyoushi.source.AniSource
import keiyoushi.source.model.SAnimeUpdate
import keiyoushi.utils.firstInstanceOrNull
import keiyoushi.utils.getPreferencesLazy
import keiyoushi.utils.parseAs
import keiyoushi.utils.tryParse
import keiyoushi.utils.useAsJsoup
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Response
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.text.SimpleDateFormat
import java.util.Locale

@Source
abstract class Javgg :
    AniSource(),
    ConfigurableAnimeSource {

    override val supportsLatest = true

    private val preferences by getPreferencesLazy()

    private val vidHideStreamInterceptor = VidHideStreamInterceptor()

    override val streamInterceptors = listOf(vidHideStreamInterceptor)

    private val vidaraExtractor by lazy { VidaraExtractor(client, headers) }

    companion object {
        private const val PREF_QUALITY_KEY = "preferred_quality"
        private const val PREF_QUALITY_DEFAULT = "1080"
        private val QUALITY_LIST = arrayOf("1080", "720", "480", "360")

        private const val PREF_SERVER_KEY = "preferred_server"
        private const val PREF_SERVER_DEFAULT = "VidHide"
        private const val LEGACY_SERVER_STREAMHIDEVID = "StreamHideVid"

        private val SERVER_LIST = arrayOf(
            "VidHide",
            "Vidara",
            "StreamWish",
            "StreamHG",
            "Voe",
            "Okru",
            "YourUpload",
            "FileLions",
            "TurboPlay",
        )
        private val PART_REGEX = Regex("""Part\s*(\d+)""", RegexOption.IGNORE_CASE)
        private val RESOLUTION_REGEX = Regex("""(\d+)p""")

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val SPECIAL_CHARACTERS_REGEX =
            Regex("([-!~#$%^&*+_|/\\\\,?:;'“”‘’\"<>(){}\\[\\]。・～：—！？、―«»《》〘〙【】「」｜]|\\s-|-\\s|\\s\\.|\\.\\s)")
        private val NUMBER_ONLY_REGEX = Regex("^\\d+$")
    }

    // Per instance: SimpleDateFormat isn't thread-safe.
    private val dateFormat = SimpleDateFormat("MMM. dd,yyyy", Locale.ENGLISH)

    private fun detailsParse(document: Document): SAnime = SAnime.create().apply {
        status = SAnime.COMPLETED
        description = document.select("#cover p").joinToString { it.text() }
        document.select("#cover .jav-meta-row").forEach { row ->
            val tags = row.select(".taglist a").joinToString { it.text() }.ifEmpty { return@forEach }
            when (row.selectFirst(".owye2")?.text()) {
                "Genres:" -> genre = tags
                "Cast:" -> artist = tags
                "Maker:" -> author = tags
            }
        }
    }

    override suspend fun getPopularAnime(page: Int): AnimesPage = client.get("$baseUrl/trending/page/$page").use(::popularParse)

    private fun popularParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val elements = document.select("article[id*=post-]")
        val nextPage = document.select("#nextpagination").any()
        val animeList = elements.map { element ->
            SAnime.create().apply {
                setUrlWithoutDomain(element.selectFirst("a")!!.attr("abs:href"))
                title = element.selectFirst(".data h3")!!.text()
                thumbnail_url = element.selectFirst(".poster img")?.imageUrl()
            }
        }
        return AnimesPage(animeList, nextPage)
    }

    override suspend fun getLatestUpdates(page: Int): AnimesPage = client.get("$baseUrl/new-post/page/$page").use(::popularParse)

    override suspend fun getSearchAnime(page: Int, query: String, filters: AnimeFilterList): AnimesPage {
        val tag = filters.firstInstanceOrNull<TagSelect>()?.selectedSlug()
        if (tag != null) {
            return client.get("$baseUrl/tag/$tag/page/$page/").use(::searchParse)
        }

        if (query.isBlank()) return getPopularAnime(page)
        val url = "$baseUrl/jav/page/$page".toHttpUrl().newBuilder()
            .addQueryParameter("s", query)
            .build()
        return client.get(url).use(::searchParse)
    }

    override fun getFilterList(): AnimeFilterList = AnimeFilterList(TagSelect())

    private class TagSelect : AnimeFilter.Select<String>("Tags", TAGS.map { it.first }.toTypedArray()) {
        fun selectedSlug(): String? = TAGS[state].second.takeIf { it.isNotEmpty() }

        companion object {
            private val TAGS = listOf(
                "All" to "",
                "Chinese Subtitle" to "chinese-subtitle",
                "Chinese Porn" to "chinese-porn",
                "English Subtitle" to "english-subtitle",
                "LTX Demosaic" to "ltx-demosaic",
                "HD Uncensored" to "hd-uncensored",
                "Censored" to "censored",
                "Decensored" to "decensored",
                "Reduce Mosaic" to "reduce-mosaic",
                "Uncensored" to "uncensored",
                "Uncensored Leak" to "uncensored-leak",
            )
        }
    }

    private fun searchParse(response: Response): AnimesPage {
        val document = response.asJsoup()
        val elements = document.select(".result-item article").ifEmpty {
            document.select("article[id*=post-]")
        }
        val nextPage = document.select("#nextpagination").any()
        val animeList = elements.map { element ->
            SAnime.create().apply {
                setUrlWithoutDomain(element.selectFirst("a")!!.attr("abs:href"))
                title = element.selectFirst(".data h3 a, .details .title")!!.text()
                thumbnail_url = element.selectFirst(".poster img, .image img")?.imageUrl()
            }
        }
        return AnimesPage(animeList, nextPage)
    }

    override fun String.stripKeywordForRelatedAnimes(): List<String> = replace(SPECIAL_CHARACTERS_REGEX, " ")
        .split(WHITESPACE_REGEX)
        .map {
            // remove number only
            it.replace(NUMBER_ONLY_REGEX, "")
                .lowercase()
        }
        // exclude single character
        .filter { it.length > 1 }

    override suspend fun fetchAnimeUpdate(
        anime: SAnime,
        episodes: List<SEpisode>,
        fetchDetails: Boolean,
        fetchEpisodes: Boolean,
    ): SAnimeUpdate {
        if (!fetchDetails && !fetchEpisodes) return SAnimeUpdate(anime, episodes)
        val document = client.get(baseUrl + anime.url).useAsJsoup()
        return SAnimeUpdate(
            anime = if (fetchDetails) detailsParse(document).apply { url = anime.url } else anime,
            episodes = if (fetchEpisodes) episodesParse(document, anime.url) else episodes,
        )
    }

    private fun episodesParse(document: Document, animeUrl: String): List<SEpisode> {
        val options = document.select(".dooplay_player_option")
        if (options.isEmpty()) return emptyList()

        val date = dateFormat.tryParse(document.selectFirst(".extra span.date")?.text())
        val partCount = partNumber(options.last()?.selectFirst("span.title")?.text())

        if (partCount != null && partCount > 1) {
            return (1..partCount).map { idx -> createEpisode("$animeUrl#$idx", idx, date) }
        }
        return listOf(createEpisode(animeUrl, 1, date))
    }

    private fun partNumber(title: String?): Int? = title?.let { PART_REGEX.find(it) }?.groupValues?.get(1)?.toIntOrNull()

    private fun createEpisode(episodeUrl: String, number: Int, date: Long) = SEpisode.create().apply {
        name = "Episode $number"
        episode_number = number.toFloat()
        url = episodeUrl
        date_upload = date
    }

    override suspend fun fetchHosterList(episode: SEpisode): List<Hoster> {
        val pageUrl = baseUrl + episode.url.substringBefore('#')
        // Multi-part episodes are stored as "<url>#<part>"; single episodes have no fragment.
        val part = episode.url.substringAfter('#', "").toIntOrNull()
        val document = client.get(pageUrl).useAsJsoup()
        return coroutineScope {
            // The document is only read here; just the AJAX requests run concurrently.
            document.select(".dooplay_player_option").mapNotNull { option ->
                val title = option.selectFirst(".title")?.text().orEmpty()
                if (part != null && partNumber(title) != part) return@mapNotNull null
                val nume = option.attr("data-nume").ifEmpty { return@mapNotNull null }
                val rawServer = option.selectFirst(".server")?.attr("data-text").orEmpty()
                val inlineUrl = document.selectFirst("#source-player-$nume iframe")
                    ?.let { it.absUrl("src").ifEmpty { it.absUrl("data-src") } }
                    ?.ifEmpty { null }
                // Skip the AJAX request for players no extractor handles (f4scom, dood, ...)
                if (inlineUrl == null && labelServer(rawServer.lowercase()) == null) return@mapNotNull null
                val post = option.attr("data-post")
                val type = option.attr("data-type")
                async {
                    val embedUrl = inlineUrl ?: fetchEmbedUrl(post, nume, type, pageUrl) ?: return@async null
                    val server = serverName(embedUrl, rawServer) ?: return@async null
                    Hoster(
                        hosterUrl = embedUrl,
                        hosterName = if (part == null && title.isNotEmpty() && !title.equals("Server", true)) "$server - $title" else server,
                        internalData = server,
                    )
                }
            }.awaitAll().filterNotNull()
        }.sortHosters()
    }

    // Only the first part's players are inlined in the page; the rest load through DooPlay's AJAX endpoint.
    private suspend fun fetchEmbedUrl(post: String, nume: String, type: String, referer: String): String? {
        val ajaxHeaders = headers.newBuilder()
            .set("Referer", referer)
            .set("X-Requested-With", "XMLHttpRequest")
            .build()
        val body = FormBody.Builder()
            .add("action", "doo_player_ajax")
            .add("post", post)
            .add("nume", nume)
            .add("type", type)
            .build()
        return runCatching {
            client.post("$baseUrl/wp-admin/admin-ajax.php", ajaxHeaders, body).parseAs<PlayerDto>().embedUrl
        }.getOrNull()?.ifEmpty { null }
    }

    // The embed host decides; the option's label only names hosts it doesn't know (vidjavgg.xyz, abjav.xyz).
    // Null for servers fetchVideoList has no extractor for (dood, f4scom, ...).
    private fun serverName(url: String, rawServer: String): String? {
        val host = url.toHttpUrlOrNull()?.host ?: return null
        return hostServer(host) ?: labelServer(rawServer.lowercase())
    }

    private fun hostServer(host: String): String? = when {
        "vidara" in host || "gasobni" in host -> "Vidara"
        "streamhg" in host -> "StreamHG"
        listOf("earnvid", "vidhide", "streamhide", "guccihide", "streamvid").any { it in host } -> "VidHide"
        listOf("streamwish", "wishembed", "strwish", "wishfast", "dwish").any { it in host } -> "StreamWish"
        "filelions" in host || "fviplions" in host -> "FileLions"
        "voe" in host -> "Voe"
        host == "ok.ru" || host.endsWith(".ok.ru") -> "Okru"
        "yourupload" in host -> "YourUpload"
        "turboplay" in host -> "TurboPlay"
        else -> null
    }

    private fun labelServer(server: String): String? = when {
        "vidara" in server -> "Vidara"
        "streamhg" in server -> "StreamHG"
        "vidhide" in server -> "VidHide"
        "wish" in server -> "StreamWish"
        "lion" in server -> "FileLions"
        "voe" in server -> "Voe"
        "okru" in server -> "Okru"
        "yourupload" in server -> "YourUpload"
        "turboplay" in server -> "TurboPlay"
        else -> null
    }

    override suspend fun fetchVideoList(hoster: Hoster): List<Video> {
        val url = hoster.hosterUrl
        val name = hoster.hosterName
        return when (hoster.internalData) {
            "Vidara" -> vidaraExtractor.videosFromUrl(url) { "$name - $it" }

            "VidHide", "StreamHG" -> {
                val extHeaders = headers.newBuilder().set("Referer", "$baseUrl/").build()
                VidHideExtractor(client, extHeaders, vidHideStreamInterceptor).videosFromUrl(url) { "$name - $it" }
            }

            "StreamWish" -> {
                val origin = url.toHttpUrl().let { "${it.scheme}://${it.host}" }
                val docHeaders = headers.newBuilder()
                    .set("Origin", origin)
                    .set("Referer", "$origin/")
                    .build()
                StreamWishExtractor(client, docHeaders).videosFromUrl(url) { "$name - $it" }
            }

            "FileLions" -> StreamWishExtractor(client, headers).videosFromUrl(url) { "$name - $it" }

            "Voe" -> VoeExtractor(client, headers).videosFromUrl(url)

            "Okru" -> OkruExtractor(client).videosFromUrl(url)

            "YourUpload" -> YourUploadExtractor(client).videoFromUrl(url, headers = headers)

            "TurboPlay" -> extractTurboPlay(url, name)

            else -> emptyList()
        }.sortVideos()
    }

    private suspend fun extractTurboPlay(url: String, name: String): List<Video> {
        val turboDocument = client.get(url).useAsJsoup()
        val masterUrl = turboDocument.selectFirst("#video_player")?.absUrl("data-hash")
            ?.ifEmpty { null }
            ?: return emptyList()
        val origin = turboDocument.location().toHttpUrl().let { "${it.scheme}://${it.host}" }
        val customHeaders = headers.newBuilder()
            .set("Accept", "*/*")
            .set("Origin", origin)
            .set("Referer", "$origin/")
            .build()
        return listOf(Video(videoUrl = masterUrl, videoTitle = name, headers = customHeaders))
    }

    private val preferredServer: String
        get() = preferences.getString(PREF_SERVER_KEY, PREF_SERVER_DEFAULT)!!
            .let { if (it == LEGACY_SERVER_STREAMHIDEVID) "VidHide" else it }

    override fun List<Hoster>.sortHosters(): List<Hoster> {
        val server = preferredServer
        return sortedByDescending { it.hosterName.startsWith(server, true) }
    }

    private fun Element.imageUrl(): String? = sequenceOf("data-src", "data-lazy-src", "src")
        .map(::absUrl)
        .firstOrNull { it.isNotEmpty() && !it.startsWith("data:") }

    override fun List<Video>.sortVideos(): List<Video> {
        val quality = preferences.getString(PREF_QUALITY_KEY, PREF_QUALITY_DEFAULT)!!
        val server = preferredServer
        return this.sortedWith(
            // Ties keep the extractor's order, which puts the faster VidHide streams first
            compareByDescending<Video> { it.videoTitle.contains(server, true) }
                .thenByDescending { it.videoTitle.contains(quality) }
                .thenByDescending { RESOLUTION_REGEX.find(it.videoTitle)?.groupValues?.get(1)?.toIntOrNull() ?: 0 },
        )
    }

    override fun setupPreferenceScreen(screen: PreferenceScreen) {
        if (preferences.getString(PREF_SERVER_KEY, null) == LEGACY_SERVER_STREAMHIDEVID) {
            preferences.edit().putString(PREF_SERVER_KEY, "VidHide").apply()
        }

        ListPreference(screen.context).apply {
            key = PREF_SERVER_KEY
            title = "Preferred server"
            entries = SERVER_LIST
            entryValues = SERVER_LIST
            setDefaultValue(PREF_SERVER_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)

        ListPreference(screen.context).apply {
            key = PREF_QUALITY_KEY
            title = "Preferred quality"
            entries = QUALITY_LIST
            entryValues = QUALITY_LIST
            setDefaultValue(PREF_QUALITY_DEFAULT)
            summary = "%s"
        }.also(screen::addPreference)
    }
}
