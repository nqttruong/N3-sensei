package com.n3sensei.app.data.sync

import com.n3sensei.app.domain.model.ItemType
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Content identity of a session slot: `(content_type, source_pack_id, source_item_id)` plus the
 * `content_hash` the Web importer stores for the same record.
 *
 * Web (`learning_content/source.py`) imports the Git-tracked packs in `assets/content` and stores
 * `canonical_hash(item)`: SHA-256 of `json.dumps(item, ensure_ascii=False, sort_keys=True,
 * separators=(",", ":"))` over the raw item object. This class hashes the same raw objects from the
 * same assets, byte for byte. A record Web filtered differently (an example whose source is not
 * approved there, or a Web-side mapping override) gets another hash on Web; Web then reports that
 * slot `unavailable` (`content_version_mismatch`) and keeps it in place, which is the contract's
 * safe outcome. Items outside the bundled packs (user words, imported files) have no Web copy and
 * get a local placeholder pin that Web reports as `content_not_found`.
 */
class ContentPins(
    private val readAsset: (String) -> String?,
    private val packAssets: List<String>,
) {
    data class Pin(val packId: String, val contentHash: String, val fromBundledPack: Boolean)

    private val index: Map<Pair<ItemType, String>, Pin> by lazy { buildIndex() }

    fun pin(type: ItemType, id: String): Pin =
        index[type to id] ?: Pin(LOCAL_PACK, sha256("$LOCAL_PACK:${type.name}:$id"), fromBundledPack = false)

    private fun buildIndex(): Map<Pair<ItemType, String>, Pin> {
        val out = HashMap<Pair<ItemType, String>, Pin>()
        for (path in packAssets) {
            val text = runCatching { readAsset(path) }.getOrNull() ?: continue
            val root = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: continue
            val packId = (root["pack"] as? JsonObject)?.get("id")?.let { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content?.trim() } ?: continue
            val lessons = (root["lessons"] as? JsonArray) ?: continue
            for (lesson in lessons) {
                val lessonObject = lesson as? JsonObject ?: continue
                for ((key, type) in TYPES) {
                    val rows = lessonObject[key] as? JsonArray ?: continue
                    for (row in rows) {
                        val item = row as? JsonObject ?: continue
                        val id = (item["id"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: continue
                        out.putIfAbsent(type to id, Pin(packId, sha256(canonicalJson(item)), fromBundledPack = true))
                    }
                }
            }
        }
        return out
    }

    companion object {
        const val LOCAL_PACK = "android-local"
        private val TYPES = listOf("vocabulary" to ItemType.VOCABULARY, "kanji" to ItemType.KANJI, "grammar" to ItemType.GRAMMAR)

        fun sha256(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        /** Python `json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))`. */
        fun canonicalJson(element: JsonElement): String = StringBuilder().also { write(element, it) }.toString()

        private val CODE_POINT_ORDER = Comparator<String> { a, b ->
            val x = a.codePoints().toArray(); val y = b.codePoints().toArray()
            for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return@Comparator x[i].compareTo(y[i])
            x.size.compareTo(y.size)
        }

        private fun write(element: JsonElement, out: StringBuilder) {
            when (element) {
                is JsonNull -> out.append("null")
                is JsonObject -> {
                    out.append('{')
                    element.keys.sortedWith(CODE_POINT_ORDER).forEachIndexed { i, key ->
                        if (i > 0) out.append(',')
                        string(key, out); out.append(':'); write(element.getValue(key), out)
                    }
                    out.append('}')
                }
                is JsonArray -> {
                    out.append('[')
                    element.forEachIndexed { i, child -> if (i > 0) out.append(','); write(child, out) }
                    out.append(']')
                }
                is JsonPrimitive -> when {
                    element.isString -> string(element.content, out)
                    else -> out.append(number(element.content))
                }
            }
        }

        /** true/false and integers keep their text; a float is written as Python's repr would (none in the packs today). */
        private fun number(text: String): String = when {
            text == "true" || text == "false" -> text
            INTEGER.matches(text) -> text.toBigInteger().toString()
            else -> {
                val value = text.toDouble()
                if (value == Math.floor(value) && kotlin.math.abs(value) < 1e16) "${value.toLong()}.0" else value.toString()
            }
        }

        private val INTEGER = Regex("-?\\d+")

        private fun string(value: String, out: StringBuilder) {
            out.append('"')
            for (c in value) {
                when (c) {
                    '"' -> out.append("\\\"")
                    '\\' -> out.append("\\\\")
                    '\n' -> out.append("\\n")
                    '\r' -> out.append("\\r")
                    '\t' -> out.append("\\t")
                    '\b' -> out.append("\\b")
                    '\u000C' -> out.append("\\f")
                    else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
                }
            }
            out.append('"')
        }
    }
}
