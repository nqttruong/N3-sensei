package com.n3sensei.app.feature.listening.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.tooling.preview.Preview
import com.n3sensei.app.core.designsystem.component.TagTone
import com.n3sensei.app.core.designsystem.theme.N3SenseiTheme
import com.n3sensei.app.feature.listening.SegmentPlayState
import com.n3sensei.app.domain.listening.player.PlaybackSpeed
import com.n3sensei.app.domain.listening.player.PlaybackState
import com.n3sensei.app.domain.listening.player.PlaybackStatus

/**
 * Sample values for @Preview and for ListeningComponentsTest only. Never used by a screen: the
 * app shows installed lessons exclusively, and these titles are not lessons.
 */
internal object ListeningPreviewData {
    val playing = PlaybackState(status = PlaybackStatus.PLAYING, itemId = "p", queueSize = 1, positionMs = 24_000, durationMs = 65_000)
    val loading = PlaybackState(status = PlaybackStatus.LOADING, itemId = "p", queueSize = 1)
    val paused = playing.copy(status = PlaybackStatus.READY)
    val error = PlaybackState(status = PlaybackStatus.ERROR, itemId = "p", error = "ERROR_CODE_DECODING_FAILED")
    val practice = ListeningAudioPermissions(canSeek = true, canReplay = true, speeds = PlaybackSpeed.entries)
    val exam = ListeningAudioPermissions(canSeek = false, canReplay = false, speeds = listOf(PlaybackSpeed.NORMAL))
    val noListensLeft = exam.copy(canPlay = false)
}

/** Every shared component on one page, used by the previews and the device test. */
@Composable
internal fun ListeningComponentGallery(
    modifier: Modifier = Modifier,
    playback: PlaybackState = ListeningPreviewData.playing,
    permissions: ListeningAudioPermissions = ListeningPreviewData.practice,
    onEvent: (String) -> Unit = {},
) {
    Column(
        modifier.background(MaterialTheme.colorScheme.background).padding(ListeningDimens.screenPadding).testTag("listening_component_gallery"),
        verticalArrangement = Arrangement.spacedBy(ListeningDimens.itemGap),
    ) {
        ListeningTabBar(listOf("Tổng quan", "Thư viện", "Tiến độ"), selectedIndex = 0, onSelect = { onEvent("tab$it") })
        ListeningTopBar(
            title = "課題理解 · Luyện tập",
            subtitle = "Câu 2/5",
            progress = 0.4f,
            action = ListeningAction("Bỏ qua", { onEvent("skip") }),
        )
        ListeningAudioControls(
            playback = playback,
            speed = PlaybackSpeed.NORMAL,
            permissions = permissions,
            onPlay = { onEvent("play") },
            onPause = { onEvent("pause") },
            onReplay = { onEvent("replay") },
            onSeek = { onEvent("seek$it") },
            onSpeed = { onEvent("speed${it.factor}") },
            onRetry = { onEvent("retry") },
        )
        ListeningAnswerOption(1, "駅で待ち合わせる", ListeningAnswerState.SELECTED, { onEvent("option1") })
        ListeningAnswerOption(2, null, ListeningAnswerState.NEUTRAL, { onEvent("option2") })
        ListeningAnswerOption(3, "資料をコピーする", ListeningAnswerState.CORRECT_NOT_CHOSEN, { onEvent("option3") }, enabled = false)
        ListeningAnswerOption(4, "会議室を予約する", ListeningAnswerState.INCORRECT, { onEvent("option4") }, enabled = false)
        ListeningTranscriptItem(
            text = "{会議|かいぎ}は{三時|さんじ}からです。",
            speaker = "女",
            translation = "Cuộc họp bắt đầu từ 3 giờ.",
            highlighted = true,
            playState = SegmentPlayState.PLAYING,
            onPlay = { onEvent("line") },
        )
        ListeningSectionHeader("Dạng đề JLPT", action = ListeningAction("Xem tất cả", { onEvent("all") }))
        ListeningCategoryCard("課", "Hiểu nhiệm vụ", "Nghe câu hỏi trước, rồi chọn việc nhân vật sẽ làm.", { onEvent("cat1") }, countLabel = "5 bài")
        ListeningCategoryCard("即", "Phản xạ", "Chọn câu đáp lại phù hợp.", { onEvent("cat2") }, enabled = false, disabledReason = "Chưa có bài luyện được")
        ListeningLessonItem(
            title = "Ngày sửa đường ống nước",
            meta = "1:05 · 1 câu hỏi · Đời sống",
            difficulty = 3,
            labels = listOf(ListeningLabel("Chưa duyệt"), ListeningLabel("Mới", TagTone.Info)),
            actions = listOf(ListeningAction("Luyện tập", { onEvent("lessonPractice") }), ListeningAction("Như đề thi", { onEvent("lessonExam") })),
        )
        ListeningLessonItem(title = "Bài thiếu audio", difficulty = 2, unavailableReason = "Thiếu file âm thanh")
        ListeningCoachCard(
            heading = "Gợi ý hôm nay",
            title = "Nghe chép chính tả: Hạn nộp hồ sơ",
            reasons = listOf("Bài bạn chưa gặp", "Độ khó 3/5, vừa với mức hiện tại"),
            labels = listOf(ListeningLabel("~2 phút")),
            action = ListeningAction("Bắt đầu", { onEvent("coach") }),
        )
        ListeningSkillCard("Nhận diện từ vựng", "Khá", progress = 0.62f, detail = "12 câu tính vào ước lượng")
        ListeningSkillCard("Hiểu câu dài", "Chưa đủ dữ liệu")
        ListeningPrimaryButton("Bắt đầu (5 câu)", { onEvent("primary") })
        ListeningPrimaryButton("Đang mở", { onEvent("primaryLoading") }, loading = true)
        ListeningEmptyState("Chưa có bài nghe", "Nhập một gói bài nghe để bắt đầu.", glyph = "聴", action = ListeningAction("Nhập gói", { onEvent("import") }))
        ListeningErrorState("Không tải được danh sách", message = "Thử lại sau giây lát.", onRetry = { onEvent("retryList") })
        ListeningLoadingSkeleton(rows = 1)
    }
}

@Preview(name = "Listening components · Light", widthDp = 360, heightDp = 2600)
@Composable
private fun ListeningComponentsLightPreview() = N3SenseiTheme(darkTheme = false) { ListeningComponentGallery() }

@Preview(name = "Listening components · Dark", widthDp = 360, heightDp = 2600)
@Composable
private fun ListeningComponentsDarkPreview() = N3SenseiTheme(darkTheme = true) { ListeningComponentGallery() }

@Preview(name = "Exam rules · no listens left", widthDp = 360)
@Composable
private fun ListeningAudioControlsExamPreview() = N3SenseiTheme {
    ListeningAudioControls(ListeningPreviewData.paused, PlaybackSpeed.NORMAL, ListeningPreviewData.noListensLeft, onPlay = {}, onPause = {})
}

@Preview(name = "Audio error", widthDp = 360)
@Composable
private fun ListeningAudioControlsErrorPreview() = N3SenseiTheme(darkTheme = true) {
    ListeningAudioControls(ListeningPreviewData.error, PlaybackSpeed.NORMAL, ListeningPreviewData.practice, onPlay = {}, onPause = {}, onRetry = {})
}

@Preview(name = "Large font", widthDp = 320, fontScale = 2f, heightDp = 1400)
@Composable
private fun ListeningComponentsLargeFontPreview() = N3SenseiTheme { ListeningComponentGallery() }
