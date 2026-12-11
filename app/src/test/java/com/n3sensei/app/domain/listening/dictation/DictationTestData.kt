package com.n3sensei.app.domain.listening.dictation

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.DictationWord
import com.n3sensei.app.domain.listening.ListeningContentHash
import com.n3sensei.app.domain.listening.ListeningDictation
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.ListeningUtterance

/** A lesson with two dictation lines (the second is the first's similar line), and broken items. */
object DictationTestData {
    const val LINE = "じゃあ、友達と会う場所を、駅前のレストランに変えます。"
    const val SIMILAR = "あ、それは昨日、夫が払ってくれたはずです。"

    val utterances = listOf(
        ListeningUtterance(0, "f", LINE, null, null, null, AudioRange("main", 1_000, 4_000), emptyList()),
        ListeningUtterance(1, "f", SIMILAR, null, null, null, AudioRange("main", 5_000, 7_500), emptyList()),
        ListeningUtterance(2, "m", "音のない行です。", null, null, null, null, emptyList()),
    )

    val main = ListeningDictation(
        "d1", 0,
        listOf(
            DictationWord("友達", "ともだち", variants = listOf("友だち")),
            DictationWord("会う", "あう", homophones = listOf("合う")),
            DictationWord("場所", "ばしょ"),
            DictationWord("駅前", "えきまえ"),
            DictationWord("変えます", "かえます", homophones = listOf("替えます")),
        ),
        similarId = "d2", focusVi = "Trợ từ と và を.",
    )
    val similar = ListeningDictation("d2", 1, listOf(DictationWord("昨日", "きのう"), DictationWord("夫", "おっと"), DictationWord("払って", "はらって")))
    val silent = ListeningDictation("d3", 2)

    fun lesson(id: String = "dict-a", vararg items: ListeningDictation = arrayOf(main, similar, silent)): ListeningLesson {
        val l = ListeningTestData.lesson(id, ListeningQuestionType.TASK_BASED).copy(utterances = utterances, dictations = items.toList())
        return l.copy(contentHash = ListeningContentHash.of(l))
    }
}
