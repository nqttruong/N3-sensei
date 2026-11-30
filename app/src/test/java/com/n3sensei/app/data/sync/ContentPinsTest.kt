package com.n3sensei.app.data.sync

import com.n3sensei.app.data.importing.AndroidContentImportRepository
import com.n3sensei.app.domain.model.ItemType
import java.io.File
import java.security.MessageDigest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The content hash must equal Web's `canonical_hash(item)` (`learning_content/source.py`):
 * SHA-256 of Python `json.dumps(item, ensure_ascii=False, sort_keys=True, separators=(",", ":"))`.
 * Expected values were produced by that exact Python call over the same Git-tracked assets.
 *
 * When a pack changes, regenerate [ALL_ITEMS_DIGEST] with the Python snippet in
 * `docs/ANDROID_WEB_SESSION_CONTINUITY.md` (§ Content hash).
 */
class ContentPinsTest {
    private val assets = File("src/main/assets")
    private val pins = ContentPins({ path -> File(assets, path).takeIf { it.exists() }?.readText() }, AndroidContentImportRepository.BUNDLED_PACK_ASSETS)

    @Test fun pythonCanonicalJson_escapesAndKeyOrder() {
        val value = Json.parseToJsonElement("""{"b":"a\"b\\c\nd\te\u0001f/g","a":[1,true,null,-3],"ä":"日本"}""")
        assertEquals("""{"a":[1,true,null,-3],"b":"a\"b\\c\nd\te\u0001f/g","ä":"日本"}""", ContentPins.canonicalJson(value))
        assertEquals("f3463e5e3ab982e66867f116ec43523d0aec36e2fb7815a6e94d1a1e876751cf", ContentPins.sha256(ContentPins.canonicalJson(value)))
    }

    @Test fun samples_matchPythonHashes() {
        val expected = listOf(
            Triple(ItemType.GRAMMAR, "n3g-g001", "n3-grammar" to "1a7cac3c147f3cb10d75ecd39956a4173073c4abaf61a6cd675e2d6e62c9ffea"),
            Triple(ItemType.GRAMMAR, "n3g-g051", "n3-grammar" to "79898b9c5c5e0478f7753d7744d407c78ac7e87b7deccc2497a59ef2ffed7420"),
            Triple(ItemType.GRAMMAR, "n3g-g174", "n3-grammar" to "6ca1748e540a2eebd6bfecce5c50a205659430ab93d6e2da8eeb13f87f267523"),
            Triple(ItemType.VOCABULARY, "mimikara-n3-v001", "mimikara-n3-vocab" to "00abe37f4e7cf1dd119f7c5598f194da7ad5da434b77826689744bcb626fbee9"),
            Triple(ItemType.VOCABULARY, "mimikara-n3-v401", "mimikara-n3-vocab" to "ba8df19e110241010d897e39da87823555b6782a1da151f92afe9e2165586e23"),
            Triple(ItemType.VOCABULARY, "mimikara-n3-v880", "mimikara-n3-vocab" to "f8045e7ab502c3b712790ea2ac2dfea3499d3909c7bd12057e1e5c5dbd6acaee"),
            Triple(ItemType.KANJI, "n3k-k0610f", "n3-kanji" to "4e4666f5c9bfb81f137077ca8a06dc2ca291537d82d1039de4889dd539e8e2de"),
            Triple(ItemType.KANJI, "n3k-k05fc5", "n3-kanji" to "8a667908910114a13fe18ccc877279a803f8dd7188267f7a0d81f194587bca50"),
            Triple(ItemType.KANJI, "n2k-k04e95", "n2-kanji" to "f278d52db97de317f2ed21ea3696028e14a255bcee4771145ec80b87f0a8fa89"),
            Triple(ItemType.KANJI, "n2k-k06e0b", "n2-kanji" to "481d9714cd1bf3bf975ac01651d073e1bf4a4577e3c4eab9c8f0386e771f65c9"),
            Triple(ItemType.VOCABULARY, "illus-l01-v01", "n3sensei-illustration" to "7b2275241f83785b1bb67089cd06cf2d6e50bf0ce773d801c608ef80594cea77"),
        )
        expected.forEach { (type, id, pin) ->
            val actual = pins.pin(type, id)
            assertTrue(actual.fromBundledPack)
            assertEquals("$type $id", pin, actual.packId to actual.contentHash)
        }
    }

    /** Every bundled item (N3 and N2 packs): digest of sorted "TYPE\tid\tpack\thash" lines, computed in Python. */
    @Test fun allBundledItems_matchPython() {
        val lines = mutableListOf<String>()
        for (path in AndroidContentImportRepository.BUNDLED_PACK_ASSETS) {
            val root = Json.parseToJsonElement(File(assets, path).readText()) as kotlinx.serialization.json.JsonObject
            val lessons = root["lessons"] as kotlinx.serialization.json.JsonArray
            for (lesson in lessons) {
                for ((key, type) in listOf("vocabulary" to ItemType.VOCABULARY, "kanji" to ItemType.KANJI, "grammar" to ItemType.GRAMMAR)) {
                    val rows = (lesson as kotlinx.serialization.json.JsonObject)[key] as? kotlinx.serialization.json.JsonArray ?: continue
                    for (row in rows) {
                        val id = ((row as kotlinx.serialization.json.JsonObject)["id"] as kotlinx.serialization.json.JsonPrimitive).content.trim()
                        val pin = pins.pin(type, id)
                        lines += "${type.name}\t$id\t${pin.packId}\t${pin.contentHash}"
                    }
                }
            }
        }
        lines.sort()
        assertEquals(3325, lines.size)
        val digest = MessageDigest.getInstance("SHA-256").digest(lines.joinToString("\n").toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(ALL_ITEMS_DIGEST, digest)
    }

    @Test fun itemsOutsideBundledPacks_getALocalPin() {
        val pin = pins.pin(ItemType.VOCABULARY, "user-w-123")
        assertFalse(pin.fromBundledPack)
        assertEquals(ContentPins.LOCAL_PACK, pin.packId)
        assertEquals(64, pin.contentHash.length)
    }

    private companion object {
        const val ALL_ITEMS_DIGEST = "d0810f2330b2815f8305ebb931c212dafa7d6b9c8630620055aacd578aea3529"
    }
}
