package com.n3sensei.app.domain.listening.chunk

import com.n3sensei.app.domain.listening.AudioRange
import com.n3sensei.app.domain.listening.ChunkRelation
import com.n3sensei.app.domain.listening.ChunkTransfer
import com.n3sensei.app.domain.listening.ClauseRelation
import com.n3sensei.app.domain.listening.DrillOption
import com.n3sensei.app.domain.listening.DrillQuestion
import com.n3sensei.app.domain.listening.ListeningChunk
import com.n3sensei.app.domain.listening.ListeningChunkDrill
import com.n3sensei.app.domain.listening.ListeningContentHash
import com.n3sensei.app.domain.listening.ListeningLesson
import com.n3sensei.app.domain.listening.ListeningQuestionType
import com.n3sensei.app.domain.listening.ListeningTestData
import com.n3sensei.app.domain.listening.ListeningUtterance

/** A lesson with the drill of the spec: この間買った洗濯機は / 毛布も洗えるから / 今年はうちで / 洗ってみようと思うんだ。 */
object ChunkTestData {

    /** Utterance 0: the drill's sentence, 4 chunks, at 10.000–14.000 s of "main". */
    val sentence = ListeningUtterance(
        0, "m", "この間買った洗濯機は、毛布も洗えるから、今年はうちで洗ってみようと思うんだ。", null, null,
        "Cái máy giặt mua hôm trước giặt được cả chăn, nên năm nay tôi định thử giặt ở nhà.",
        AudioRange("main", 10_000, 14_000),
        listOf(
            ListeningChunk(0, "この間買った洗濯機は", "このあいだかったせんたくきは", "cái máy giặt mua hôm trước", AudioRange("main", 10_000, 11_000)),
            ListeningChunk(1, "毛布も洗えるから", "もうふもあらえるから", "vì giặt được cả chăn", AudioRange("main", 11_100, 12_000)),
            ListeningChunk(2, "今年はうちで", "ことしはうちで", "năm nay ở nhà", AudioRange("main", 12_000, 12_800)),
            ListeningChunk(3, "洗ってみようと思うんだ", "あらってみようとおもうんだ", "định thử giặt", AudioRange("main", 12_800, 14_000)),
        ),
    )

    /** Utterance 1: a new sentence built the same way (〜から、〜てみようと思う). */
    val newSentence = ListeningUtterance(
        1, "f", "新しいパソコンは軽いから、来週の旅行に持って行ってみようと思う。", null, null,
        "Máy tính mới nhẹ nên tuần sau tôi định thử mang đi du lịch.",
        AudioRange("main", 15_000, 18_000),
        listOf(
            ListeningChunk(0, "新しいパソコンは軽いから", null, "máy tính mới nhẹ nên", AudioRange("main", 15_000, 16_200)),
            ListeningChunk(1, "来週の旅行に持って行ってみようと思う", null, "định thử mang đi du lịch tuần sau", AudioRange("main", 16_200, 18_000)),
        ),
    )

    val check = DrillQuestion(
        "check", "男の人は今年、何をしますか。", "Năm nay người đàn ông sẽ làm gì?",
        listOf(DrillOption("1", "毛布を家で洗う", "giặt chăn ở nhà"), DrillOption("2", "洗濯機を買う", "mua máy giặt"), DrillOption("3", "毛布を店に出す", "mang chăn ra tiệm")),
        "1", "洗ってみようと思う: định thử giặt (ở nhà), vì máy mới giặt được chăn.",
    )

    val transferQuestion = DrillQuestion(
        "transfer", "女の人は来週、どうしますか。", null,
        listOf(DrillOption("1", "パソコンを旅行に持って行く", "mang máy tính đi du lịch"), DrillOption("2", "新しいパソコンを買う", "mua máy tính mới"), DrillOption("3", "旅行に行かない", "không đi du lịch")),
        "1", "〜から: lý do (máy nhẹ); 〜てみようと思う: dự định thử.",
    )

    fun drill(
        id: String = "d1",
        groups: List<IntRange> = emptyList(),
        relations: List<ChunkRelation> = listOf(
            ChunkRelation(0, 1, ClauseRelation.TOPIC, "この間買った洗濯機は là chủ đề; 毛布も洗える nói về nó."),
            ChunkRelation(1, 3, ClauseRelation.REASON, "から: lý do dẫn tới dự định ở cuối câu."),
        ),
        check: DrillQuestion? = ChunkTestData.check,
        transfer: ChunkTransfer? = ChunkTransfer(null, 1, "〜から、〜てみようと思う", transferQuestion),
    ) = ListeningChunkDrill(id, 0, groups, relations, check, transfer)

    fun lesson(id: String = "chunk-a", vararg drills: ListeningChunkDrill = arrayOf(drill()), utterances: List<ListeningUtterance> = listOf(sentence, newSentence)): ListeningLesson {
        val l = ListeningTestData.lesson(id, ListeningQuestionType.TASK_BASED).copy(utterances = utterances, chunkDrills = drills.toList())
        return l.copy(contentHash = ListeningContentHash.of(l))
    }
}
