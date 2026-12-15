package com.n3sensei.app.feature.listening

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ListeningContentPack
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.PackStorage
import com.n3sensei.app.domain.listening.player.PlaybackItem
import com.n3sensei.app.domain.listening.session.ListeningPlaybackPlan
import com.n3sensei.app.domain.listening.session.ListeningSessionMachine
import com.n3sensei.app.domain.listening.session.PlannedClip
import java.io.File

/**
 * The audio of one installed lesson as player items: the question's queue in its type's order
 * ([ListeningPlaybackPlan]), and segments played on demand: an utterance ("u<i>"), a chunk
 * ("c<u>-<c>"), a spoken option ("o<id>") or the chunk practice ([CHUNK_PRACTICE]: every chunk in
 * turn, each followed by a pause to repeat it).
 */
class ListeningLessonAudio(val lesson: ListeningLesson, private val pack: ListeningContentPack?) {

    val plan: List<PlannedClip> = ListeningPlaybackPlan.of(lesson)

    /** The question's queue; empty when a clip cannot be resolved (missing pack or file entry). */
    val queue: List<PlaybackItem> = plan.mapNotNull(::itemOf).takeIf { it.size == plan.size }.orEmpty()

    val hasChunkAudio: Boolean get() = chunkClips().isNotEmpty()

    /** The pack's audio is the pipeline's mock tones, not speech. */
    val mockAudio: Boolean get() = pack?.info?.mockAudio == true

    /** Every audio file of the lesson as a whole-file item (for [com.n3sensei.app.domain.listening.player.ListeningAudioPlayer.missingSources]); empty without a pack. */
    val files: List<PlaybackItem> get() = lesson.audio.mapNotNull { a -> uriOf(a.path)?.let { PlaybackItem(a.id, it) } }

    /** No pack, or a declared file that does not resolve, counts as missing. */
    suspend fun filesMissing(player: com.n3sensei.app.domain.listening.player.ListeningAudioPlayer): Boolean =
        lesson.audio.isNotEmpty() && (files.size != lesson.audio.size || player.missingSources(files).isNotEmpty())

    /** The picture of the situation (from the pack only), as a file:// or asset:/// URI. */
    val imageUri: String? get() = lesson.images.firstOrNull()?.let { uriOf(it.path) }
    val imageAlt: String? get() = lesson.images.firstOrNull()?.altVi

    fun segment(id: String): List<PlaybackItem> {
        if (id == CHUNK_PRACTICE) {
            return chunkClips().flatMap { (cid, range) ->
                val item = clip(cid, range) ?: return@flatMap emptyList()
                listOf(item, PlaybackItem.silence("$cid-repeat", ((range.endMs - range.startMs) + REPEAT_EXTRA_MS).coerceAtMost(REPEAT_MAX_MS)))
            }
        }
        val range: AudioRange? = when {
            id.startsWith("u") -> lesson.utterances.getOrNull(id.drop(1).toIntOrNull() ?: -1)?.audio
            id.startsWith("c") -> id.drop(1).split('-').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }
                ?.let { (u, c) -> lesson.utterances.getOrNull(u)?.chunks?.getOrNull(c)?.audio }
            id.startsWith(ListeningSessionMachine.OPTION_SEGMENT_PREFIX) -> lesson.questions.firstOrNull()?.options?.firstOrNull { it.id == id.drop(1) }?.audio
            else -> null
        }
        return listOfNotNull(range?.let { clip(id, it) })
    }

    private fun chunkClips(): List<Pair<String, AudioRange>> = lesson.utterances.flatMap { u ->
        u.chunks.mapIndexedNotNull { c, chunk -> chunk.audio?.let { chunkSegment(u.index, c) to it } }
    }

    private fun itemOf(clip: PlannedClip): PlaybackItem? {
        clip.silenceMs?.let { return PlaybackItem.silence(clip.id, it) }
        val audioId = clip.range?.audioId ?: clip.audioId ?: return null
        val audio = lesson.audio.firstOrNull { it.id == audioId } ?: return null
        return PlaybackItem(clip.id, uriOf(audio.path) ?: return null, clip.range?.startMs, clip.range?.endMs)
    }

    /** One clip of the lesson's audio as a player item; null when the file or the pack is unknown. */
    fun clip(id: String, range: AudioRange): PlaybackItem? {
        val audio = lesson.audio.firstOrNull { it.id == range.audioId } ?: return null
        return PlaybackItem(id, uriOf(audio.path) ?: return null, range.startMs, range.endMs)
    }

    private fun uriOf(path: String): String? {
        val p = pack ?: return null
        return when (p.storage) {
            PackStorage.FILE -> File(p.rootPath, path).toURI().toString()
            PackStorage.ASSET -> "asset:///${p.rootPath.trimEnd('/')}/$path"
        }
    }

    companion object {
        /** Segment id of the chunk practice. */
        const val CHUNK_PRACTICE = "chunks"
        private const val REPEAT_EXTRA_MS = 800L
        private const val REPEAT_MAX_MS = 5_000L

        fun utteranceSegment(index: Int) = "u$index"

        fun chunkSegment(utterance: Int, chunk: Int) = "c$utterance-$chunk"

        fun optionSegment(optionId: String) = ListeningSessionMachine.OPTION_SEGMENT_PREFIX + optionId
    }
}
