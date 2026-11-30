package com.n3sensei.app.data.local.dao

/**
 * A vocabulary row aliased `v` that is studied: every word except the learner's "Dịch nhanh"
 * bookmarks still `SAVED` (see UserWordEntity). Used by every query that picks or counts words
 * to study (new cards, "new available", statistics, lists feeding practice, reminders and the
 * widget); lists of "Từ của tôi" and detail screens include saved words.
 */
internal const val STUDIED_WORD = "NOT EXISTS (SELECT 1 FROM user_words u WHERE u.vocabulary_id = v.id AND u.study_state = 'SAVED')"

/**
 * JLPT levels learned on this device only: N2 (and any level other than N3) works fully offline and
 * is never sent to JLPT AI Review. N3, and data from before levels existed, keep syncing as before.
 * Lesson levels that are not a known code are treated as before (synced).
 */
internal const val OFFLINE_ONLY_LEVELS = "('N5', 'N4', 'N2', 'N1')"
internal val OFFLINE_ONLY_LEVEL_CODES: Set<String> = setOf("N5", "N4", "N2", "N1")

/** The `review_records` row (unaliased) answers an item whose lesson is at an offline-only level. */
private const val RECORD_OF_OFFLINE_LEVEL = """
    (EXISTS (SELECT 1 FROM vocabulary ov JOIN lessons ol ON ol.id = ov.lesson_id
            WHERE review_records.item_type = 'VOCABULARY' AND ov.id = review_records.item_id AND ol.jlpt_level IN $OFFLINE_ONLY_LEVELS)
        OR EXISTS (SELECT 1 FROM kanji ok JOIN lessons ol ON ol.id = ok.lesson_id
            WHERE review_records.item_type = 'KANJI' AND ok.id = review_records.item_id AND ol.jlpt_level IN $OFFLINE_ONLY_LEVELS)
        OR EXISTS (SELECT 1 FROM grammar og JOIN lessons ol ON ol.id = og.lesson_id
            WHERE review_records.item_type = 'GRAMMAR' AND og.id = review_records.item_id AND ol.jlpt_level IN $OFFLINE_ONLY_LEVELS))
"""

/**
 * The `review_records` row stays on this device: its item is at an offline-only level, unless it
 * answers a slot of a session from before levels that was already handed to the server (such a
 * session could hold Kanji N2; its answers keep syncing so that session is not left waiting).
 */
internal const val RECORD_STAYS_LOCAL = """
    ($RECORD_OF_OFFLINE_LEVEL AND NOT EXISTS (SELECT 1 FROM review_session_slots os JOIN review_sessions ss ON ss.id = os.session_id
        WHERE os.request_id = review_records.request_id AND ss.jlpt_level IS NULL AND ss.sync_state != 'LOCAL_ONLY'))
"""

/** A `review_sessions` row aliased `s` that may sync: not built for an offline-only level. */
internal const val SESSION_MAY_SYNC = "(s.jlpt_level IS NULL OR s.jlpt_level NOT IN $OFFLINE_ONLY_LEVELS)"
