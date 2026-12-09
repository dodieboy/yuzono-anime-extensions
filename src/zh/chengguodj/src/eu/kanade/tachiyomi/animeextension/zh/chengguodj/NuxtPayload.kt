package eu.kanade.tachiyomi.animeextension.zh.chengguodj

import keiyoushi.utils.parseAs
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import org.jsoup.nodes.Document

/**
 * Reads a typed API result out of the Nuxt payload (devalue format) embedded in the page.
 * The results are stored under hashed keys, so the entry is picked by a key it must contain.
 */
internal inline fun <reified T> Document.nuxtData(requiredKey: String): T {
    val payload = selectFirst("script#__NUXT_DATA__")!!.data().parseAs<JsonArray>()
    val results = (resolveDevalue(payload, 0) as JsonObject)["data"] as JsonObject
    return results.values.asSequence()
        .mapNotNull { (it as? JsonObject)?.get("data") as? JsonObject }
        .first { requiredKey in it }
        .parseAs<T>()
}

internal fun resolveDevalue(payload: JsonArray, index: Int): JsonElement {
    if (index < 0) return JsonNull
    return when (val value = payload[index]) {
        is JsonObject -> JsonObject(value.mapValues { (_, ref) -> resolveRef(payload, ref) })
        is JsonArray -> {
            val first = value.firstOrNull()
            if (first is JsonPrimitive && first.isString) {
                // Wrapper such as ["ShallowReactive", ref]
                value.getOrNull(1)?.let { resolveRef(payload, it) } ?: JsonNull
            } else {
                JsonArray(value.map { resolveRef(payload, it) })
            }
        }
        else -> value
    }
}

private fun resolveRef(payload: JsonArray, ref: JsonElement): JsonElement {
    val index = (ref as? JsonPrimitive)?.intOrNull ?: return ref
    return resolveDevalue(payload, index)
}
