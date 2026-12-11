package com.n3sensei.app.data.importing

/** Release builds have no listening fixture (see the debug source set). */
internal object ListeningFixtureAssets {
    val PACK_JSON: String? = null

    /** Release builds refuse test packs (manifest production: false): mock audio, unreviewed lessons. */
    const val ALLOW_TEST_PACKS: Boolean = false
}
