package com.n3sensei.app.data.importing

/**
 * DEBUG BUILD ONLY. A small hand-written listening pack (5 lessons, one per question type, status
 * DRAFT, no audio files) to try the Listening database and screens during development and in
 * instrumented tests. It is never installed by itself: the Listening home of a debug build offers a
 * clearly labelled "load sample lessons" action while no lesson is installed.
 *
 * The release source set declares null and has no such asset, so a release APK can never contain
 * or install it.
 */
internal object ListeningFixtureAssets {
    val PACK_JSON: String? = "listening-dev-fixture/pack.json"

    /**
     * Debug builds accept test packs (manifest production: false), such as the sample archive in
     * src/debug/assets/listening-packs/ (mock audio, lessons not approved). Release builds refuse them.
     */
    const val ALLOW_TEST_PACKS: Boolean = true
}
