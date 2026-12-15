package com.n3sensei.app.domain.listening

import java.security.MessageDigest

/**
 * SHA-256 of what the learner sees and hears in a lesson, computed by the app on import (packs do
 * not carry it, so the Python pipeline need not reproduce the canonical form).
 *
 * Covers the question type, level, difficulty, texts, audio (file checksums and ranges), images,
 * questions, options, answers, tags and Chunk Listening drills. Leaves out what does not change the item for the learner:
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
        // Only for a practice lesson, so every other lesson keeps its hash.
        lesson.practice?.let { f("practice"); f(it.name) }
        // Only when present, so lessons without them keep their hash.
        if (lesson.responseFunctions.isNotEmpty()) { f("functions"); f(lesson.responseFunctions.map { it.name }.sorted().joinToString(",")) }
        // Drills only when present: a lesson without drills keeps the hash it had before drills existed.
        if (lesson.chunkDrills.isNotEmpty()) {
            f("chunkDrills"); f(lesson.chunkDrills.size)
            fun question(q: DrillQuestion?) {
                if (q == null) return f(null)
                f(q.id); f(q.prompt); f(q.promptTranslationVi); f(q.options.size)
                q.options.forEach { o -> f(o.id); f(o.text); f(o.translationVi) }
                f(q.correctOptionId); f(q.explanationVi)
            }
            lesson.chunkDrills.forEach { d ->
                f(d.id); f(d.utteranceIndex)
                f(d.groups.size); d.groups.forEach { f(it.first); f(it.last) }
                f(d.relations.size); d.relations.forEach { r -> f(r.fromChunk); f(r.toChunk); f(r.kind.name); f(r.explanationVi) }
                question(d.check)
                val t = d.transfer
                if (t == null) f(null) else { f(t.lessonId); f(t.utteranceIndex); f(t.structureVi); question(t.question) }
            }
        }
        // Dictation items only when present, for the same reason.
        if (lesson.dictations.isNotEmpty()) {
            f("dictations"); f(lesson.dictations.size)
            lesson.dictations.forEach { d ->
                f(d.id); f(d.utteranceIndex); f(d.similarId); f(d.similarLessonId); f(d.focusVi)
                f(d.words.size)
                d.words.forEach { w -> f(w.text); f(w.reading); f(w.variants.joinToString("\u001F")); f(w.homophones.joinToString("\u001F")) }
            }
        }

        val digest = MessageDigest.getInstance("SHA-256").digest(out.toString().toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    /** Bump when the canonical form changes (every installed lesson then reads as changed once). */
    private const val FORMAT = "listening-lesson-hash/1"
}
