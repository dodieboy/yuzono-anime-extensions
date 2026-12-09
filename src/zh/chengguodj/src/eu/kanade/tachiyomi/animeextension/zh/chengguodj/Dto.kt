package eu.kanade.tachiyomi.animeextension.zh.chengguodj

import eu.kanade.tachiyomi.animesource.model.SAnime
import eu.kanade.tachiyomi.animesource.model.SEpisode
import keiyoushi.utils.tryParse
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.Locale

@Serializable
class Cover(val url: String)

@Serializable
class Pagination(
    val page: Int,
    @SerialName("total_pages") val totalPages: Int,
)

@Serializable
class BrowseData(
    val items: List<BrowseItem>,
    val pagination: Pagination,
)

@Serializable
class BrowseItem(
    private val title: String,
    private val cover: Cover,
    @SerialName("detail_route") private val detailRoute: String,
) {
    fun toSAnime() = SAnime.create().apply {
        url = detailRoute
        title = this@BrowseItem.title
        thumbnail_url = cover.url
    }
}

@Serializable
class SearchData(
    val dramas: List<SearchItem>,
    val pagination: SearchPagination,
)

@Serializable
class SearchPagination(
    @SerialName("dramas_has_more") val hasMore: Boolean,
)

@Serializable
class SearchItem(
    private val title: String,
    private val cover: String,
    private val route: String,
) {
    fun toSAnime() = SAnime.create().apply {
        url = route
        title = this@SearchItem.title
        thumbnail_url = cover
    }
}

@Serializable
class DetailData(
    private val title: String,
    private val intro: String? = null,
    private val cover: Cover,
    private val channel: Name? = null,
    private val tags: List<Name> = emptyList(),
    @SerialName("serial_status") private val serialStatus: String? = null,
    val episodes: List<EpisodeItem>,
) {
    fun toSAnime() = SAnime.create().apply {
        title = this@DetailData.title
        thumbnail_url = cover.url
        description = intro
        genre = (listOfNotNull(channel) + tags).joinToString { it.name }
        status = when (serialStatus) {
            "ongoing" -> SAnime.ONGOING
            "completed" -> SAnime.COMPLETED
            else -> SAnime.UNKNOWN
        }
    }
}

@Serializable
class Name(val name: String)

@Serializable
class EpisodeItem(
    private val number: Int,
    @SerialName("ready_at") private val readyAt: String? = null,
    @SerialName("play_route") private val playRoute: String,
) {
    fun toSEpisode() = SEpisode.create().apply {
        url = playRoute
        name = "第 $number 集"
        episode_number = number.toFloat()
        date_upload = dateFormat.tryParse(readyAt)
    }

    companion object {
        private val dateFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.ROOT)
    }
}

@Serializable
class PlayData(val media: Media)

@Serializable
class Media(
    @SerialName("source_url") val sourceUrl: String,
)
