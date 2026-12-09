package eu.kanade.tachiyomi.animeextension.zh.chengguodj

import eu.kanade.tachiyomi.animesource.model.AnimeFilterList
import eu.kanade.tachiyomi.animesource.model.AnimesPage
import eu.kanade.tachiyomi.animesource.model.Hoster
import eu.kanade.tachiyomi.animesource.model.Hoster.Companion.toHosterList
import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.animesource.model.Video
import eu.kanade.tachiyomi.animesource.online.AnimeHttpSource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.util.asJsoup
import keiyoushi.annotation.Source
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.buffer
import okio.cipherSource
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

@Source
abstract class ChengguoDj : AnimeHttpSource() {
    override val supportsLatest = true

    override val client: OkHttpClient = network.client.newBuilder()
        .addInterceptor(::coverDecryptInterceptor)
        .build()

    override fun headersBuilder() = super.headersBuilder()
        .add("Referer", "$baseUrl/")
        .add("Origin", baseUrl)

    override fun popularAnimeRequest(page: Int) = browseRequest(page, "hot")

    override fun popularAnimeParse(response: Response) = parseBrowse(response)

    override fun latestUpdatesRequest(page: Int) = browseRequest(page, "new")

    override fun latestUpdatesParse(response: Response) = parseBrowse(response)

    override fun searchAnimeRequest(
        page: Int,
        query: String,
        filters: AnimeFilterList,
    ): Request {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("search")
            .addPathSegment(query)
            .apply { if (page > 1) addPathSegment("page-$page") }
        return GET(url.build(), headers)
    }

    override fun searchAnimeParse(response: Response): AnimesPage {
        val data = response.asJsoup().nuxtData<SearchData>("dramas")
        return AnimesPage(data.dramas.map { it.toSAnime() }, data.pagination.hasMore)
    }

    override fun animeDetailsParse(response: Response): SAnime = response.asJsoup().nuxtData<DetailData>("episodes").toSAnime()

    override fun episodeListParse(response: Response): List<SEpisode> = response.asJsoup()
        .nuxtData<DetailData>("episodes")
        .episodes
        .map { it.toSEpisode() }
        .reversed()

    override fun seasonListParse(response: Response): List<SAnime> = throw UnsupportedOperationException()

    override fun hosterListParse(response: Response): List<Hoster> {
        val media = response.asJsoup().nuxtData<PlayData>("media").media
        return listOf(Video(videoUrl = media.sourceUrl, videoTitle = name, headers = headers)).toHosterList()
    }

    private fun browseRequest(page: Int, sort: String): Request {
        val url = baseUrl.toHttpUrl().newBuilder()
            .addPathSegment("browse")
            .apply { if (page > 1) addPathSegment("page-$page") }
            .addQueryParameter("line", "")
            .addQueryParameter("tag", "")
            .addQueryParameter("status", "")
            .addQueryParameter("sort", sort)
        return GET(url.build(), headers)
    }

    private fun parseBrowse(response: Response): AnimesPage {
        val data = response.asJsoup().nuxtData<BrowseData>("items")
        return AnimesPage(data.items.map { it.toSAnime() }, data.pagination.page < data.pagination.totalPages)
    }

    private fun coverDecryptInterceptor(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val extension = response.request.url.pathSegments.last().substringAfterLast('.', "").lowercase()
        val body = response.body
        if (extension !in IMAGE_TYPES || body.contentType()?.type == "image") return response

        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(MEDIA_KEY, "AES"), IvParameterSpec(MEDIA_IV))
        }
        val decrypted = body.source().cipherSource(cipher).buffer()
        return response.newBuilder()
            .body(decrypted.asResponseBody("image/${IMAGE_TYPES.getValue(extension)}".toMediaType()))
            .build()
    }

    companion object {
        private val MEDIA_KEY = "f5d965df75336270".toByteArray()
        private val MEDIA_IV = "97b60394abc2fbe1".toByteArray()
        private val IMAGE_TYPES = mapOf("jpg" to "jpeg", "jpeg" to "jpeg", "png" to "png", "webp" to "webp", "gif" to "gif")
    }
}
