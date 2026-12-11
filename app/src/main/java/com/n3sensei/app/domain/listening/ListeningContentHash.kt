package com.n3sensei.app.domain.listening

import java.security.MessageDigest

/**
 * SHA-256 of what the learner sees and hears in a lesson, computed by the app on import (packs do
 * not carry it, so the Python pipeline need not reproduce the canonical form).
 *
 * Covers the question type, level, difficulty, texts, audio (file checksums and ranges), images,
 * questions, options, answers and tags. Leaves out what does not change the item for the learner:
 * pack id, sort order, review status, approval and revision number. Every field is written with
 * its length, so no two different lessons share a canonical form.
 */
object ListeningContentHash {

    fun of(lesson: ListeningLesson): String {
        val out = StringBuilder()
        fun f(value: Any?) {
            val s = value?.toString()
            if (s == null) out.append("~;") else out.append(s.length).append(':').append(s).append(';')
        }
        fun range(r: AudioRange?) = if (r == null) f(null) else { f(r.audioId); f(r.startMs); f(r.endMs) }

        f(FORMAT)
        f(lesson.id); f(lesson.questionType.name); f(lesson.jlptLevel); f(lesson.difficulty)
        f(lesson.topic); f(lesson.title); f(lesson.situationVi); f(lesson.optionPresentation.name); f(lesson.durationMs)
        f(lesson.speakers.size)
        lesson.speakers.forEach { f(it.id); f(it.label); f(it.gender?.name); f(it.voice) }
        f(lesson.audio.size)
        lesson.audio.forEach { f(it.id); f(it.role.name); f(it.path); f(it.durationMs); f(it.bytes); f(it.sha256) }
        f(lesson.images.size)
        lesson.images.forEach { f(it.id); f(it.path); f(it.sha256); f(it.altVi) }
        f(lesson.utterances.size)
        lesson.utterances.forEach { u ->
            f(u.index); f(u.speakerId); f(u.text); f(u.furigana); f(u.reading); f(u.translationVi); range(u.audio)
            f(u.chunks.size)
            u.chunks.forEach { c -> f(c.index); f(c.text); f(c.reading); f(c.meaningVi); range(c.audio) }
        }
        f(lesson.questions.size)
        lesson.questions.forEach { q ->
            f(q.id); f(q.prompt); f(q.promptTranslationVi); range(q.promptAudio)
            f(q.options.size)
            q.options.forEach { o -> f(o.id); f(o.text); f(o.translationVi); range(o.audio); f(o.imageId); f(o.feedbackVi) }
            f(q.correctOptionId); f(q.explanationVi); f(q.evidenceUtterances.joinToString(","))
            f(q.skillTags.map { it.name }.sorted().joinToString(","))
        }
        f(lesson.grammarTags.sorted().joinToString("\u001F"))
        f(lesson.vocabularyTags.sorted().joinToString("\u001F"))
        f(lesson.skillTags.map { it.name }.sorted().joinToString(","))

        val digest = MessageDigest.getInstance("SHA-256").digest(out.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Bump when the canonical form changes (every installed lesson then reads as changed once). */
    private const val FORMAT = "listening-lesson-hash/1"
}
