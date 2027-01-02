package eu.kanade.tachiyomi.animeextension.all.javgg

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class PlayerDto(
    @SerialName("embed_url") val embedUrl: String,
)
