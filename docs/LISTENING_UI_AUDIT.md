# Listening UI Audit (hiện trạng trước khi redesign)

Ngày khảo sát: 2026-12-15. Commit gốc: `e56679e`.

Mọi kết luận lấy từ source code và từ lần chạy trên emulator Pixel_8 (Android 14). Tài liệu này không đề xuất thay đổi; đề xuất nằm ở `LISTENING_UI_DESIGN_SPEC.md` và `LISTENING_UI_ROADMAP.md`.

## 1. Ba điều kiện biên quyết định thiết kế

1. **Bản release hiện không có bài nghe nào.**
   - Mọi gói `.n3lpack` nằm trong `app/src/debug/assets/listening-packs/`.
   - Bản release đặt `ListeningFixtureAssets.ALLOW_TEST_PACKS = false` (`app/src/release/...`) nên từ chối gói thử nghiệm.
   - 0 bài có trạng thái `APPROVED`.
   - Hệ quả: trạng thái trống của bản release là màn hình người dùng thật sẽ thấy đầu tiên.
2. **"AI" là thuật toán xác định, chạy trên máy.**
   - `ListeningRecommender` (`domain/listening/recommend`) tính điểm = weakness + review + uncertainty + relevance − repetition − difficultyMismatch, có trọng số; hòa điểm thì xếp theo khóa.
   - `ListeningDiagnosisEngine` dùng `DiagnosisRules`.
   - Không có mô hình ngôn ngữ, không gọi mạng. Chuỗi "AI đề xuất hôm nay" đã có trong app kèm câu "Tính ngay trên máy… không gửi dữ liệu đi đâu".
3. **Không có phát nền.**
   - `AndroidManifest.xml` chủ động bỏ quyền `FOREGROUND_SERVICE` (`tools:node="remove"`).
   - Không có `MediaSession`/`MediaSessionService`.
   - Mỗi ViewModel tạo một `ListeningAudioPlayer` qua `listeningAudioPlayerFactory` và giải phóng trong `onCleared`. Rời màn là dừng tiếng.

## 2. Design system hiện tại

### Màu (`core/designsystem/theme/Color.kt`, `Theme.kt`)

Bảng màu: Moss (苔), Sage, Ai (藍), Shu (朱) trên nền Paper/Ink. Mọi vai trò Material 3 đều được đặt tay. `dynamicColor = false`.

| Vai trò | Light | Dark |
|---|---|---|
| primary / onPrimary | Moss40 `#4A653A` / Paper100 | Moss80 `#B0CF9C` / Moss20 |
| primaryContainer / on… | Moss90 `#CDE6BA` / Moss10 | Moss30 / Moss90 |
| secondary / container | Sage40 / Sage90 | Sage80 / Sage30 |
| tertiary / container | Ai40 `#42618A` / Ai90 | Ai80 `#AAC8F5` / Ai30 |
| error / container | Shu40 `#A93A23` / Shu90 | Shu80 `#FFB4A5` / Shu30 |
| background = surface | Paper98 `#FBF9F4` | Ink6 `#131411` |
| surfaceContainerLowest…Highest | Paper99, 96, 94, 92, 90 | Ink4, 10, 12, 17, 22 |
| outline / outlineVariant | Ink50 / Paper80 | Ink60 / Ink30 |
| inverseSurface | Ink20 | Paper90 |

Không có token ngữ nghĩa riêng cho đúng/sai/cảnh báo. Màn hình dùng `primary` (đúng), `error` (sai), `tertiary` (thông tin).

### Chữ (`Type.kt`)

- Chỉ font hệ thống (offline, không đóng gói font).
- `display*` / `headline*` dùng `FontFamily.Serif`: Noto Serif, chữ Nhật rơi về Noto Serif CJK (Mincho) nếu máy có.
- `title*` / `label*` là sans SemiBold; `labelSmall` có letterSpacing 0.6 sp.
- `TextStyle.japanese()` gắn locale `ja-JP` để có glyph Nhật.
- `japaneseText()` gắn locale vào chính chuỗi để TalkBack đọc bằng giọng Nhật.
- `FuriganaText` hiển thị ruby.

### Hình khối, khoảng cách, chuyển động

- `Shapes`: extraSmall 4, small 8, medium 12, large 16, extraLarge 28 dp.
- `N3Spacing`: xxs 2, xs 4, s 8, m 12, l 16, xl 24, xxl 32 dp; `screen` = 16 dp; `maxContentWidth` = 720 dp.
- Elevation: không dùng bóng. `N3Card` phẳng, viền 1 dp `outlineVariant`, nền `surfaceContainerLow`, bo `shapes.large`. Tone `Emphasis` dùng `primaryContainer`.
- `N3Motion`: SHORT 150, MEDIUM 220, LONG 320 ms. `LocalReduceMotion` đọc `ANIMATOR_DURATION_SCALE`; bằng 0 thì đổi trạng thái tức thì, không có hiệu ứng.

### Chuyển theme

- `ThemeMode` SYSTEM / LIGHT / DARK, đặt ở Cài đặt (`SettingsViewModel.setThemeMode`).
- `N3SenseiRoot` quyết định `darkTheme`.
- `N3SenseiTheme` đặt màu icon thanh trạng thái/điều hướng theo theme của app (không theo hệ thống).

### Component dùng chung (`core/designsystem/component/`)

| Component | Ghi chú |
|---|---|
| `N3Card`, `SectionCard` | thẻ chuẩn, clickable tùy chọn |
| `Tag` (Neutral/Accent/Info), `Caption` | nhãn nhỏ, chú thích |
| `InfoBanner`, `SectionHeader` | |
| `N3ProgressBar`, `StackedBar`, `DailyBarChart` | biểu đồ |
| `FilterChipRow`, `SearchField` | lọc, tìm kiếm |
| `FuriganaText`, `GlyphTile`, `DetailSection` | |
| `N3Icons` | bộ icon |

Khung app: `N3SenseiApp.kt` có `CenterAlignedTopAppBar` (tiêu đề Serif, nút Up) và `N3NavigationBar` 5 tab (Trang chủ, Học, Ôn tập, Thống kê, Cài đặt). Thanh dưới ẩn khi `AppScreen.isFocusSession = true`. Hiện chỉ PRACTICE, CONTRAST_PRACTICE và REVIEW_SESSION đặt cờ này; **không route Nghe nào đặt**.

## 3. Module Nghe

### Kiến trúc

Không có lớp UseCase. ViewModel gọi repository và các service/machine thuần.

| Lớp | Thành phần chính |
|---|---|
| UI | `feature/listening/` (26 file, khoảng 7 300 dòng) |
| State machine thuần | `ListeningSessionMachine`, `ChunkDrillMachine`, `DictationMachine`; Quick Response dùng `ListeningSessionMachine` với `QuickResponseMode.rules` |
| Quy tắc dạng đề | `ListeningTypeSpec`, `ListeningPlaybackPlan`, `ListeningLessonCheck` |
| Gợi ý, chẩn đoán, kỹ năng | `ListeningRecommender`, `ListeningPlanService`, `ListeningDiagnosisEngine/Service`, `ListeningSkillTracker`, `SkillProgress` |
| Repository | `ListeningContentRepository`, `ListeningProgressRepository`, `ListeningSelfReportRepository` → `OfflineListening*Repository` → `ListeningDao` (Room v29) |
| Audio | `ListeningAudioPlayer` → `Media3ListeningAudioPlayer`; `ListeningLessonAudio` (URI, cắt đoạn); `ListeningPlaybackControls.kt` (`PlaybackProgress`, `AudioErrorText`) |
| Nhập nội dung | `ListeningPackParser`, `ListeningPackImporter`, `ListeningArchiveImporter`, `AndroidListeningArchiveInstaller`, `BundledListeningPacks`, `AndroidListeningMediaFiles` |

### Màn hình hiện có (route: `app/navigation/Routes.kt`, `AppScreen.kt`; tất cả thuộc tab Học)

| # | Route | Screen | ViewModel | State |
|---|---|---|---|---|
| 1 | `ListeningHomeRoute` | `ListeningHomeScreen` | `ListeningHomeViewModel` | `UiState<ListeningHomeUiState>`, `PackImportState`, `FixtureLoadState`, `bundled` |
| 2 | `ListeningLessonsRoute(type)` | `ListeningLessonListScreen` | `ListeningLessonListViewModel` | `UiState<List<ListeningLessonSummary>>`, `unavailable`, `mockPackIds` |
| 3 | `ListeningSessionRoute(type, lessonId, conditions, difficulty, topic, count, resume)` | `ListeningSessionScreen` | `ListeningSessionViewModel` | `ListeningSessionUi` {Loading, Failed, Active, Completed} |
| 4 | `ListeningSessionSummaryRoute(sessionId)` | `ListeningSessionSummaryScreen` | `ListeningSessionSummaryViewModel` | `UiState<SessionSummaryData>` |
| 5 | `ListeningAnswerReviewRoute(requestId)` | `ListeningAnswerReviewScreen` | `ListeningAnswerReviewViewModel` | `AnswerReviewScreenUi` {Loading, NotFound, Ready(AnswerReviewUi)} |
| 6 | `ChunkListeningRoute` | `ChunkListeningListScreen` | `ChunkListeningListViewModel` | `UiState<ChunkListeningListData>` |
| 7 | `ChunkDrillRoute(lessonId, drillId)` | `ChunkDrillScreen` | `ChunkDrillViewModel` | `ChunkDrillUi` {Loading, NotFound, Unusable, Ready} |
| 8 | `DictationListRoute` | `DictationListScreen` | `DictationListViewModel` | `UiState<DictationListData>` |
| 9 | `DictationRoute(lessonId, itemId)` | `DictationScreen` | `DictationViewModel` | `DictationUi` {Loading, NotFound, Unusable, Ready} |
| 10 | `QuickResponseRoute` | `QuickResponseHomeScreen` | `QuickResponseHomeViewModel` | `QuickResponseHomeUi` {Loading, Ready(data, setup)} |
| 11 | `QuickResponseSessionRoute(mode, count, function, resume)` | `QuickResponseScreen` | `QuickResponseViewModel` | `QuickResponseUi` {Loading, Failed, Active, Completed} |
| 12 | `ListeningSkillProfileRoute` | `ListeningSkillProfileScreen` | `ListeningSkillProfileViewModel` | `UiState<SkillProfileUi>` |
| 13 | `ListeningDiagnosisRoute` | `ListeningDiagnosisScreen` | `ListeningDiagnosisViewModel` | `UiState<DiagnosisUi>` |
| — | (thẻ trong Home) | `DailyPlanCard` (`ListeningPlanCard.kt`) | `ListeningPlanService` | `PlanUi` |

Home hiện là một cột cuộn dài, theo thứ tự:
1. banner "chưa kiểm duyệt";
2. thẻ phiên dở;
3. kế hoạch "AI đề xuất hôm nay";
4. thẻ trống và mục gói khi chưa có bài;
5. "Luyện nghe theo dạng đề JLPT" (5 hàng);
6. "Chế độ luyện nghe" (Luyện cụm, Chép chính tả, Phản xạ, Cá nhân hóa);
7. "Tiến độ" (số câu, kết quả), thẻ Hồ sơ kỹ năng, thẻ Chẩn đoán;
8. mục gói nội dung.

## 4. Logic nghiệp vụ

### Năm dạng JLPT N3 (`ListeningTypeSpec`)

| Dạng | Thứ tự phát | Phương án |
|---|---|---|
| 課題理解 `TASK_BASED` | câu hỏi → hội thoại → câu hỏi | 4, in sẵn |
| ポイント理解 `POINT_COMPREHENSION` | câu hỏi → 10 s đọc → hội thoại → câu hỏi | 4, in sẵn |
| 概要理解 `SUMMARY_COMPREHENSION` | hội thoại → câu hỏi → phương án đọc to | 4, đọc to |
| 発話表現 `EXPRESSION` | (hình) hội thoại → câu hỏi → phương án đọc to | 3, đọc to, cần hình |
| 即時応答 `QUICK_RESPONSE` | câu nói → phương án đọc to | 3, đọc to |

Đính chính: `docs/LISTENING_CONTENT_FIX_REPORT.md` mục 1 ghi 概要理解 có 3 phương án; code là **4**.

### Phiên JLPT (`ListeningSessionMachine`)

- Pha: `IDLE → PLAYING → ANSWERING → SUBMITTED → REVIEW → … → COMPLETED`.
- Event: `Play`, `Replay`, `AudioEnded`, `AnswerNow`, `Select`, `SpeedChanged`, `ShowTranscript`, `UseHint`, `PlaySegment`, `AudioPosition`, `Skip`, `Submit`, `TimeUp`, `AnswerSaved`, `AnswerSaveFailed`, `RetrySave`, `Next`, `Background`, `Foreground`.
- Effect: `PlayLesson`, `PausePlayback`, `StopPlayback`, `PlaySegment`, `ApplySpeed`, `SaveAnswer`, `LoadSlot`, `CompleteSession`.
- Luật:
  - `PRACTICE`: nghe lại không giới hạn, tua, mọi tốc độ, xem lời thoại, gợi ý, trả lời sớm.
  - `EXAM`: nghe 1 lần, 1.0x, không tua, không lời thoại, không trả lời sớm.
- Phiên và ô câu hỏi (slot) được lưu trong Room; mở lại qua `resume`. Đáp án ghi một lần theo `requestId`.

### Luyện cụm (`ChunkDrillMachine`)

- Bước: `CHUNKS → COMBINE → SLOW → NATURAL → TRANSFER → DONE`.
- Event: `Played(speed)`, `ShowMeaning`, `ShowTranscript`, `Rate(CLEAR/UNSURE)`, `Answer`, `Continue`.
- Không được đánh giá hay trả lời trước khi nghe. Câu chuyển ẩn chữ và nghĩa cho tới khi trả lời.

### Chép chính tả (`DictationMachine`)

- Điều kiện: `PRACTICE` (không giới hạn, mọi tốc độ) hoặc `TEST` (tối đa 3 lần, 1.0x).
- Pha: `MAIN → SIMILAR → DONE`.
- Chấm bằng `DictationChecker`, căn lỗi bằng `DictationAligner`; chấp nhận kanji hoặc kana qua furigana và biến thể.

### Quick Response (`QuickResponseMode`, `QuickResponsePlanner`)

| Chế độ | Luật |
|---|---|
| `BEGINNER` | nghe lại, giảm tốc, phương án in, chọn rồi xác nhận, không đồng hồ |
| `STANDARD` | tối đa 2 lần, 1.0x, phương án chỉ nghe, chạm một lần, đo thời gian |
| `CHALLENGE` | 1 lần, giới hạn thời gian theo độ khó (`timeLimitMs`) |

Có `pauseSession` / `resumeSession` (CHALLENGE ẩn phương án khi tạm dừng).

### Adaptive Learning

`ListeningPlanService.today()` tạo `DailyListeningPlan`:
- theo số phút (5/10/15/20/30), chủ đề, làm mới;
- `ListeningRecommender` chấm điểm ứng viên;
- chỉ chọn bài sẵn sàng (`unavailableLessons`).

Mỗi mục kế hoạch có `PracticeKind` (EXAM, CHUNK_DRILL, DICTATION, QUICK_SESSION…) và các lý do hiển thị được.

### Các phần khác

| Phần | Dữ liệu |
|---|---|
| Audio | `PlaybackState`: status IDLE/LOADING/READY/PLAYING/ENDED/ERROR, positionMs, durationMs, itemIndex, itemId, error. `PlaybackSpeed`: 0.75, 0.8, 1.0, 1.1, 1.25. Phát theo hàng đợi các đoạn cắt (`PlaybackItem`) |
| Answer Review | `AnswerReviewUi`: lesson, selectedOptionId, correct, assistance, responseTimeMs, playback, lessonPlaying, playingClipId. Có lời thoại, dịch, từ khóa, nghe lại từng đoạn, tự đánh giá lý do khó (`ListeningSelfReport`) |
| Session Summary | `SessionSummaryData(summary, conditions, answers)`; chỉ có cho phiên JLPT. Luyện cụm, chép chính tả và Quick Response có tổng kết ngay trong màn của chúng (`CHUNK_SUMMARY`, `DICTATION_SUMMARY`, `QuickResponseUi.Completed`) |
| Progress | `ListeningResultSummary` (firstTry, afterHelp, retry, examConditions); `SkillProfile` (`ListeningSkillTracker`); `ChunkListeningStats`, `DictationStats`, `QuickResponseStats`; `ContentGapReport` |
| History | Repository có `attemptsBetween`, `attemptsOfLesson`, `attemptsOfSession`, `session(id)`, `plansSince`. **Không có truy vấn liệt kê các phiên.** Lịch sử chỉ hiển thị dạng tuần trong Hồ sơ kỹ năng (`profile_history`) và từng phiên qua Summary |

## 5. Dữ liệu

| Gói | Bài | Audio | Duyệt | Bản |
|---|---|---|---|---|
| `n3-sensei-listening-seed-001` | 35 (mỗi loại 5: 5 dạng JLPT + 5 Luyện cụm + 5 Chép chính tả) | VOICEVOX Nemo, 35/35 | 0 | debug, tự cài |
| `qa-nemo-voice` v2 | 10 (mỗi dạng JLPT 2) + 21 drill + 57 mục chép | VOICEVOX Nemo | 0 | debug, tự cài |
| `sample-listening-mock` | 15 | âm tổng hợp (mock) | 0 | debug, cài tay |
| `listening-dev-fixture` | 5 | **thiếu file** | 0 | debug, nút "Nạp bộ bài mẫu" |
| release | 0 | — | — | — |

Ngân hàng 35 bài đã tích hợp: lần chạy gần nhất kiểm tra 35/35 bài phát được trên emulator (`SeedLessonsDeviceTest`).

## 6. Lỗi và điểm yếu hiện tại

| Hiện tượng | Loại | Ghi chú |
|---|---|---|
| 5 bài fixture debug không có audio | dữ liệu | đã được đánh dấu không luyện được, hàng loại bị khóa |
| Gói mock phát âm tổng hợp | dữ liệu (cố ý) | có nhãn "Audio mock" |
| Thẻ "Bài này thiếu nội dung" vẫn có thể hiện | mapping state | khi mở lại một phiên tạo trước lúc bài hỏng hoặc mất file |
| Thanh tab dưới hiện trong lúc luyện | giao diện | route Nghe không đặt `isFocusSession` |
| Player chỉ là hàng nút chữ, nhiều chip | giao diện | xem ảnh hiện trạng |
| Home quá dài, trộn hành động với thống kê | giao diện | |
| Ảnh màn phiên trong audit chỉ có vòng tải | thời điểm chụp | test audit chụp sớm, không phải lỗi đã xác minh |

Ảnh hiện trạng: tạo lại bằng `ListeningAppAuditTest` (lưu vào `files/qa/<theme>-<fontScale>/` trên thiết bị; chạy thêm với `adb shell cmd uimode night yes` để có bản tối).

## 7. Logic phải bảo toàn

- Luật `PRACTICE`/`EXAM`, giới hạn số lần nghe, cách đếm lượt nghe, thời gian trả lời chỉ tính khi app ở foreground.
- Thứ tự phát theo `ListeningTypeSpec`. Thứ tự bước của Luyện cụm và Chép chính tả.
- Lưu và mở lại phiên, `RetrySave`, ghi đáp án một lần theo `requestId`.
- Kiểm tra sẵn sàng: bài không luyện được không có nút bắt đầu, không được đếm.
- Nhãn mock, chưa duyệt; chặn gói thử nghiệm ở release.
- 157 testTag trong `ListeningTags` cùng `PlanTags`, `ProfileTags`, `DiagnosisTags`. Khoảng 540 test thiết bị phụ thuộc vào chúng.
- Accessibility: vùng chạm ≥ 48 dp, mọi phần tử bấm được có nhãn (kiểm bởi `ListeningAppAuditTest`), locale Nhật, giảm hiệu ứng.

## 8. Chức năng chưa có

- Phát nền, điều khiển trên màn khóa hoặc thông báo, mini-player giữa các màn.
- Màn Lịch sử nghe riêng (thiếu truy vấn liệt kê phiên).
- Xem lại đáp án cho Luyện cụm, Chép chính tả, Quick Response theo `requestId` từ ngoài màn của chúng.
- Ảnh bìa bài nghe (chỉ 発話表現 có hình), sóng âm.
- AI hội thoại hoặc tạo sinh.
- Nội dung đã duyệt cho release.

## 9. Lệnh build và test

```
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
cd tools/listening_ai && python3 -m unittest discover -s tests -t tests
```

Kết quả gần nhất: unit 853/853; thiết bị 542 (0 lỗi, 3 bỏ qua có chủ đích); lint 0 lỗi, 29 cảnh báo; Python 156/156.
