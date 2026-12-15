# Listening UI Design Spec (Hybrid)

Trạng thái: **bản đề xuất, chưa triển khai.** Dựa trên `LISTENING_UI_AUDIT.md` (commit `e56679e`).

Hybrid gồm ba phong cách, mỗi phong cách cho một vùng:

| Vùng | Phong cách | Ý tưởng |
|---|---|---|
| Tổng quan | **Listening Coach** | một việc nên làm tiếp, có lý do rõ ràng |
| Thư viện | **JLPT Listening Lab** | thư viện theo dạng đề và chế độ, lọc nhanh, trạng thái rõ |
| Màn luyện | **Player lấy cảm hứng từ Spotify** | khối "đang phát" lớn, nút tròn, thanh tiến độ, danh sách đoạn như tracklist |

## 0. Ràng buộc bắt buộc (không đàm phán)

1. Dùng `N3SenseiTheme` hiện tại (Moss/Sage/Ai/Shu trên Paper/Ink), cả Light và Dark. Không thêm bảng màu mới, không bật dynamic color.
2. Giữ nguyên dữ liệu, stable ID (lessonId, drillId, itemId, sessionId, requestId, packId), route argument và database schema (Room v29).
3. Không đổi thuật toán chấm (`DictationChecker`, `ListeningSessionMachine`, `QuickResponseMode.rules`, `ChunkDrillMachine`) và thuật toán adaptive (`ListeningRecommender`, `ListeningPlanService`, `ListeningSkillTracker`, `ListeningDiagnosisEngine`).
4. Giữ `Media3ListeningAudioPlayer` và mô hình "mỗi màn một player" (xem §6).
5. Không khôi phục các chức năng đã gỡ ở commit `30c56d9`: thi thử JLPT, sổ lỗi sai, analytics, đồng bộ web.
6. Không có mock content trong production. Nhãn "Audio mock", "Chưa duyệt" giữ nguyên.
7. Không có nút không có hành vi thật. Thành phần nào chưa có logic thì **ẩn**, không hiện nút mờ "sắp ra mắt".
8. Màn hình nào chưa có logic tương ứng thì đánh dấu **[DEPENDENCY]**, không tự viết logic nghiệp vụ mới.
9. Giữ mọi testTag hiện có (`ListeningTags`, `PlanTags`, `ProfileTags`, `DiagnosisTags`). Component mới mang lại đúng tag của phần tử mà nó thay thế.

## 1. Điều hướng

```
Thanh tab chính (giữ nguyên 5 tab) → Học → Nghe
                                        ├─ [Tổng quan] [Thư viện] [Tiến độ]   ← tab nội bộ
                                        │
                                        └─ Màn luyện riêng (ẩn tab nội bộ):
                                           Session Setup → JLPT Practice / Chunk / Dictation / Quick
                                           → Session Summary → Answer Review
```

- **Tab nội bộ** là `PrimaryTabRow` (hoặc `SecondaryTabRow`) của Material 3, đặt dưới TopAppBar "Nghe", trong một route chứa duy nhất. Thanh tab chính của app **không đổi**.
- Cách làm đề xuất: giữ `ListeningHomeRoute` làm route chứa ba tab. Thêm tham số tùy chọn `tab: ListeningTab = OVERVIEW` vào route (thêm tham số có mặc định nên deep link cũ vẫn chạy). Không cần nested NavHost. Tab chọn được lưu bằng `rememberSaveable`.
- Các route luyện, tổng kết và xem lại giữ nguyên tên và tham số. Vì là route riêng nên tab nội bộ tự ẩn.
- **Quyết định mở (cần chủ dự án chọn):** có đặt `isFocusSession = true` cho `LISTENING_SESSION`, `CHUNK_DRILL`, `DICTATION`, `QUICK_RESPONSE_SESSION` hay không.
  - Đây là cơ chế đã có, đang dùng cho PRACTICE và REVIEW_SESSION. Nó ẩn thanh tab chính trong lúc luyện, không đổi chính thanh đó.
  - Đề xuất: **có**, cho nhất quán với Practice. Nếu chủ dự án hiểu "không thay đổi thanh điều hướng chính" là kể cả việc ẩn hiện, thì giữ nguyên `false`.
- Nút Back trong màn luyện:
  - Phiên JLPT và Quick vẫn tự lưu như hiện tại, nên quay lại không mất dữ liệu.
  - Không thêm hộp thoại xác nhận mới, trừ khi state `unsaved` = true (Chunk/Dictation đã có cờ này).

## 2. Token và quy ước thị giác

Chỉ dùng token sẵn có. Bảng dưới là **cách dùng**, không phải màu mới.

| Mục đích | Token |
|---|---|
| Nền màn | `colorScheme.background` |
| Thẻ thường | `N3Card(tone = Default)` → `surfaceContainerLow`, viền `outlineVariant` |
| Thẻ nổi bật (Coach, Now Playing) | `N3Card(tone = Emphasis)` → `primaryContainer` |
| Khối player | `surfaceContainerHigh` (Light: Paper92, Dark: Ink17), bo `shapes.extraLarge` (28 dp) |
| Nút phát chính | `FilledIconButton` tròn 64 dp, `primary` / `onPrimary` |
| Đúng / sai / thông tin | `primary` / `error` / `tertiary` (như hiện tại); luôn kèm icon hoặc chữ, không chỉ dựa vào màu |
| Nhãn dạng đề | `Tag(Accent)` + glyph Nhật (課題, ポイント, 概要, 発話, 即時) dùng `japanese()` |
| Nhãn trạng thái bài | `Tag(Neutral)`: "Chưa duyệt", "Audio mock"; `Tag(Info)`: "Đã luyện n lần" |
| Tiêu đề màn | Serif (`headlineSmall`/`titleLarge`) như hiện tại |
| Khoảng cách | `N3Spacing` (lề 16, giữa thẻ 12, trong thẻ 16, nhóm 24) |
| Chuyển động | `N3Motion.spec(reduce)`; `LocalReduceMotion` = true thì không có hiệu ứng |

Dark mode:
- Mọi màu lấy từ `MaterialTheme.colorScheme`, không hardcode hex.
- Ảnh 発話表現 đặt trên `surfaceContainerHighest` để không lóa trong Dark.
- Kiểm tra độ tương phản ≥ 4.5:1 cho chữ thường, ≥ 3:1 cho icon và thanh tiến độ, ở cả hai chế độ.

Gradient hay ảnh bìa kiểu Spotify: **không dùng**.
- Nội dung không có ảnh bìa; chỉ 発話表現 có hình.
- Thay vào đó là "bìa chữ": `GlyphTile` cỡ lớn chứa glyph dạng đề trên `primaryContainer`.
- Lý do: không có dữ liệu, và gradient lệch khỏi phong cách giấy/mực của brand.

## 3. Component mới (dùng chung trong module Nghe)

Đặt trong `feature/listening/ui/` (mới), chỉ dựng từ `core/designsystem`.

| Component | Mô tả | Nguồn state |
|---|---|---|
| `ListeningTabs` | tab nội bộ Tổng quan / Thư viện / Tiến độ | `rememberSaveable` + route arg |
| `CoachCard` | thẻ "Việc nên làm tiếp": 1 mục chính + tối đa 2 mục phụ, kèm lý do | `PlanUi` (`DailyListeningPlan.items`, `reasons`) |
| `ResumeCard` | tiếp tục phiên dở | `ListeningHomeUiState.openSession`, `QuickResponseHomeData.open` |
| `TypeTile` | ô dạng đề: glyph, tên, số bài luyện được, trạng thái khóa | `lessonsByType`, `unavailable` |
| `ModeTile` | ô chế độ: Luyện cụm / Chép / Phản xạ | `chunk`, `dictation`, `quick` |
| `LessonRow` | hàng bài: tiêu đề, độ khó, thời lượng, chủ đề, nhãn duyệt/mock | `ListeningLessonSummary`, `ChunkDrillEntry`, `DictationEntry` |
| `SetupSheet` | thiết lập phiên (chế độ, độ khó, chủ đề, số câu) | `SessionSetup`, `QuickResponseSetup`, `DictationConditions` |
| `NowPlayingPanel` | khối phát: bìa chữ, tiêu đề, nút tròn, thanh tiến độ, tốc độ, nghe lại | `PlaybackState` + luật (`rules`) |
| `SegmentTrackList` | các đoạn audio dạng tracklist (câu hỏi, hội thoại, phương án) | `ListeningPlaybackPlan`, `playingSegment`/`playingClip`/`playingLine` |
| `PlaybackGuard` | dòng trạng thái "Đã nghe n/3", "Chế độ thi: chỉ 1 lần" | `machine.listens`, `ListeningSessionRules` (maxListens, canSeek, speeds, canShowTranscript, canUseHints, canAnswerEarly) |
| `AnswerOptionList` | phương án in hoặc nút "phương án 1/2/3" đọc to | `spec.optionsPrinted`, `spec.optionCount`, `machine.selected` |
| `ResultBadge` | đúng/sai/bỏ qua kèm icon và chữ | `correct`, `skipped` |
| `StatTile` | ô số liệu (tổng, đúng lần đầu, sau trợ giúp, điều kiện thi) | `ListeningResultSummary`, `*Stats` |
| `StateScaffold` | Loading / Empty / Error / Unusable thống nhất | `UiState`, các sealed `*Ui` |

Tái dùng có sẵn: `N3Card`, `Tag`, `Caption`, `InfoBanner`, `SectionHeader`, `N3ProgressBar`, `StackedBar`, `DailyBarChart`, `FilterChipRow`, `SearchField`, `FuriganaText`, `GlyphTile`, `PlaybackProgress`, `AudioErrorText`, `ContentProblemCard`.

## 4. Mười hai nhóm màn hình

Ký hiệu: **[SẴN]** logic đã có; **[UI]** chỉ đổi trình bày; **[DEPENDENCY]** logic chưa có, không được làm khi chưa có quyết định.

### 4.1 Listening Home: tab Tổng quan (Coach) [SẴN]

Thứ tự từ trên xuống:
1. `InfoBanner` nội dung chưa duyệt (nếu `hasUnreviewedContent`).
2. `ResumeCard` (nếu có `openSession`).
3. `CoachCard` "Gợi ý hôm nay":
   - một mục chính lớn (nút "Bắt đầu" → `PlanCallbacks.onOpen`) và tối đa 2 mục phụ;
   - chip phút (`onMinutes`), chủ đề (`onTopic`), "Đổi gợi ý" (`onRenew`);
   - lý do hiển thị bằng chính các chuỗi lý do hiện có;
   - dòng phụ giữ nguyên câu "Tính ngay trên máy…". **Tên hiển thị: đề xuất "Gợi ý hôm nay"/"Huấn luyện viên"**, bỏ chữ "AI" (xem §7). Đổi chuỗi là quyết định của chủ dự án.
4. "Luyện nhanh": hàng ngang `ModeTile` (Luyện cụm, Chép, Phản xạ) → các route hiện có.
5. Thẻ tóm tắt tiến độ nhỏ (số câu, đúng lần đầu) → chuyển sang tab Tiến độ.

Không còn trên Tổng quan:
- danh sách 5 dạng đề và mục gói nội dung → chuyển sang Thư viện;
- hồ sơ kỹ năng, chẩn đoán → chuyển sang Tiến độ.

Mục "Cá nhân hóa" (`ListeningPracticeMode.PERSONALIZED`) gộp vào `CoachCard`, vì nó vốn là kế hoạch.

### 4.2 Listening Library: tab Thư viện (Lab) [SẴN, một phần UI]

- **Phần A, Dạng đề JLPT:** lưới 5 `TypeTile` (2 cột trên điện thoại).
  - Mỗi ô có glyph, tên tiếng Việt, mô tả 1 dòng, "n bài luyện được".
  - n = 0 thì khóa và ghi lý do ("Chưa có bài luyện được"). Chạm → `ListeningLessonsRoute(type)`.
- **Phần B, Chế độ luyện:** `ModeTile` Luyện cụm (→ `ChunkListeningRoute`), Chép chính tả (→ `DictationListRoute`), Phản xạ (→ `QuickResponseRoute`), kèm số bài và thống kê ngắn từ `ChunkHomeInfo`, `DictationHomeInfo`, `QuickResponseHomeInfo`.
- **Phần C, Gói nội dung:** `PackSection` hiện có (danh sách gói, nhập file, cài gói đi kèm, kết quả nhập).
  - Nút debug "Nạp bộ bài mẫu" chỉ hiện ở debug, như hiện tại.
- Danh sách bài của một dạng (`ListeningLessonListScreen`):
  - hàng `LessonRow`; bộ lọc `FilterChipRow` theo độ khó và chủ đề (đã có trong `SessionSetup`);
  - bài không luyện được hiện mờ kèm lý do và **không có nút**.
  - Tìm theo tiêu đề bằng `SearchField`: **[UI]**, chỉ lọc danh sách đã tải ở client, không thêm truy vấn. Tùy chọn, có thể bỏ.

### 4.3 Session Setup [SẴN]

`SetupSheet` dạng `ModalBottomSheet` (hoặc một màn riêng trên màn hẹp), mở từ Thư viện hoặc từ `LessonRow`:

| Luồng | Lựa chọn | Nguồn |
|---|---|---|
| JLPT | Luyện tập / Như đề thi, độ khó, chủ đề, số câu | `SessionSetup` → `updateSetup`, `onStart` |
| Chép chính tả | Luyện tập / Kiểm tra | `DictationConditions` → `setConditions`, hiện đang đặt trong màn Dictation; giữ ở đó, chỉ đổi trình bày |
| Quick | BEGINNER / STANDARD / CHALLENGE, số câu, chức năng | `QuickResponseSetup` → `setMode`, `setCount`, `setFunction` |
| Luyện cụm | (không có thiết lập) | — |

- Mỗi chế độ có một câu mô tả luật, lấy từ chuỗi hiện có.
- Nút "Bắt đầu (n câu)" chỉ bật khi n > 0.

### 4.4 JLPT Listening Practice [SẴN]

Màn riêng, tab nội bộ ẩn. Bố cục cố định chiều cao để nút không nhảy:

```
┌ TopAppBar: dạng đề · Câu i/n · [Bỏ qua] (chỉ khi được phép)
├ N3ProgressBar tiến độ phiên
├ (発話表現) Hình + mô tả tình huống
├ Câu hỏi in (課題/ポイント) hoặc "Nghe câu hỏi" (概要/発話/即時)
├ AnswerOptionList  (in sẵn 4 | đọc to 4 cho 概要 | đọc to 3 cho 発話, 即時)
├ Trợ giúp (chỉ PRACTICE): Lời thoại, Gợi ý  → showTranscript, UseHint
└ NowPlayingPanel (ghim đáy màn)
   [GlyphTile] tiêu đề · đoạn đang phát
   ───●──────── 0:42 / 1:05     (thanh tua chỉ PRACTICE)
   [Tốc độ]   [⟲ Nghe lại]   (▶/❚❚ 64dp)   [Trả lời ngay]
   PlaybackGuard: "Như đề thi: nghe 1 lần, 1.0x"
```

- Sau `Submit`, khối đáp án chuyển sang trạng thái xem lại ngay trong màn:
  - `ResultBadge`, giải thích;
  - `SegmentTrackList` để nghe lại từng đoạn (`playSegment`);
  - tự đánh giá lý do (`toggleReason`), lưu từ (`saveWord`), "Luyện cụm của bài này" (`practiceChunks`);
  - nút "Tiếp" (`next`).
- Lỗi lưu → banner + "Thử lại" (`retrySave`). Lỗi audio → `AudioErrorText` + "Thử lại" (`retryAudio`).
- EXAM: thanh tua thành chỉ báo không tương tác; ẩn chip tốc độ, nút Nghe lại, Lời thoại, Gợi ý và Trả lời ngay. Đúng như `rules` cho phép, không thêm, không bớt.

### 4.5 Chunk Listening [SẴN]

- Danh sách (Thư viện → Luyện cụm): `LessonRow` + số cụm, có câu chuyển, số lượt đã xong; bài không dùng được thì không có nút.
- Màn luyện:
  - stepper 5 bước (Cụm → Ghép → Chậm → Tự nhiên → Chuyển) từ `ChunkDrillMachine.step`;
  - `SegmentTrackList` = các cụm, cụm đang phát được tô (`highlightedChunk`);
  - công tắc "Hiện chữ", "Hiện nghĩa" (`setShowText`, `setShowMeaning`);
  - đánh giá "Rõ / Chưa chắc" (`rate`), chỉ bật sau khi đã nghe;
  - `NowPlayingPanel` phiên bản gọn (`play`, `pause`, `setSpeed`; `playFree` cho từng cụm).
- Tổng kết trong màn (`CHUNK_SUMMARY`) dùng chung bố cục với Session Summary.

### 4.6 Dictation [SẴN]

- Danh sách: `LessonRow` + "có câu tương tự", số lần làm, tỉ lệ đúng lần nghe đầu (`firstListening`).
- Màn luyện:
  - `NowPlayingPanel` gọn với `PlaybackGuard` "Đã nghe n/3" (TEST);
  - ô nhập lớn dùng `japanese()`;
  - nút "Kiểm tra" chỉ bật sau khi đã nghe (đúng logic hiện tại);
  - kết quả hiện so khớp từng ký tự bằng màu và gạch chân (từ `mainResult`/`similarResult`);
  - hai pha MAIN → SIMILAR.

### 4.7 Quick Response [SẴN]

- Màn thiết lập: `SetupSheet` 3 chế độ; ô `ResumeCard` nếu có `open`.
- Màn luyện:
  - CHALLENGE / STANDARD: phương án là 3 nút lớn "1 / 2 / 3" (chỉ nghe), chạm một lần;
  - BEGINNER: phương án in, chọn rồi "Xác nhận";
  - đồng hồ đếm ngược dạng vòng quanh nút phát (`remainingMs` / `timeLimitMs`); với Reduce motion thì chỉ hiện số;
  - nút "Tạm dừng phiên" (`pauseSession`/`resumeSession`), CHALLENGE ẩn phương án khi tạm dừng (như hiện tại).
- Tổng kết: `QuickResponseUi.Completed`.

### 4.8 Answer Review [SẴN]

- Đầu trang: `ResultBadge` + câu hỏi + phương án đã chọn và đáp án đúng; mức trợ giúp (`assistance`), thời gian trả lời.
- Thân trang: lời thoại có furigana và dịch; `SegmentTrackList` để nghe từng đoạn; từ khóa → `saveWord`.
- Cuối trang: "Vì sao khó?" (`toggleReason`), "Luyện cụm" (`practiceChunks`).
- `NowPlayingPanel` gọn (`playLesson`, `pause`, `setSpeed`).
- Chỉ áp dụng cho đáp án JLPT/Quick có `requestId`. Xem lại Chunk/Dictation từ ngoài màn của chúng: **[DEPENDENCY]** (không có route).

### 4.9 Session Summary [SẴN]

- Hero: điểm `correct/answered`, kèm "đúng lần đầu" và "bỏ qua" (`ListeningSessionSummary`) và điều kiện phiên (`conditions`).
- Danh sách câu: `ResultBadge` + tiêu đề + dạng + "có trợ giúp" → `ListeningAnswerReviewRoute(requestId)`.
- Hành động: "Về Tổng quan". "Luyện tiếp" chỉ hiện nếu kế hoạch còn mục chưa làm (`PlanUi`); không thêm logic gợi ý mới.

### 4.10 Listening Progress: tab Tiến độ [SẴN]

1. `StatTile` × 4 từ `ListeningResultSummary` (lần đầu, sau trợ giúp, làm lại, điều kiện thi).
2. Hồ sơ kỹ năng: nhúng nội dung `ListeningSkillProfileScreen` (kỹ năng, xu hướng, lịch sử tuần), giữ `ProfileTags`. Có thể giữ route riêng cho trang chi tiết.
3. Chẩn đoán: thẻ tóm tắt → `ListeningDiagnosisRoute` (giữ `DiagnosisTags`).
4. Thống kê theo chế độ: `ChunkListeningStats`, `DictationStats`, `QuickResponseStats`.
5. `ContentGapReport` (dạng nào thiếu bài) nếu có.

Không thêm biểu đồ cần số liệu chưa có. `DailyBarChart` chỉ dùng nếu có chuỗi số theo ngày từ `attemptsBetween`; nếu không thì bỏ.

### 4.11 Listening History [DEPENDENCY]

- Hiện trạng: chưa có truy vấn "liệt kê các phiên". Repository có `attemptsBetween(from, to)`, `attemptsOfSession`, `session(id)`, `plansSince`. Lịch sử chỉ có dạng tuần trong Hồ sơ kỹ năng.
- Thiết kế mong muốn: một mục trong tab Tiến độ, danh sách theo ngày; mỗi hàng là một phiên (chế độ, số câu, đúng) → Session Summary; đáp án lẻ → Answer Review.
- Điều kiện để làm: chủ dự án duyệt **một** trong hai hướng.
  - (a) Thêm query đọc `listening_sessions` sắp theo thời gian vào `ListeningDao` và `ListeningProgressRepository`. Không đổi schema, nhưng là API repository mới.
  - (b) Chỉ dùng `attemptsBetween` rồi nhóm theo `sessionId` ở tầng UI.
- Chưa duyệt thì: không hiện mục Lịch sử; giữ "Lịch sử theo tuần" trong Hồ sơ kỹ năng.

### 4.12 Loading, Empty, Error [SẴN]

`StateScaffold` dùng chung:

| Trạng thái | Nguồn | Trình bày |
|---|---|---|
| Loading | `UiState.Loading`, `*Ui.Loading` | skeleton theo khung của màn (thẻ xám `surfaceContainerHigh`), không spinner giữa màn trắng. Có Reduce motion thì không nhấp nháy |
| Empty: chưa có gói | `installedLessons == 0` | minh họa chữ 聴 + "Chưa có bài nghe" + nút nhập gói (`importFile`) |
| Empty: có gói, chưa có bài luyện được | `installedLessons > 0`, ready = 0 | giải thích lý do + liệt kê vấn đề |
| Empty: bản release | release, 0 gói | như trên. **Không** hiện nút cài gói đi kèm (bản release không có) |
| Error | `UiState.Error`, `Failed(LOAD_FAILED)` | thông báo + "Thử lại" (`retry`/`refresh`) |
| Not found | `NotFound`, `Failed(NOT_FOUND)` | "Không tìm thấy bài" + "Về Thư viện" |
| Unusable | `Unusable(problems)`, `ContentProblemCard` | liệt kê vấn đề (thiếu audio, thiếu hình…) + "Bỏ qua"/"Về Thư viện" |
| Audio error | `PlaybackState.error` | `AudioErrorText` + "Thử lại" |

## 5. Bảng mapping component mới → state / event hiện tại

| Component mới | Màn | UI state đọc | Event / hàm gọi | testTag giữ lại |
|---|---|---|---|---|
| `ListeningTabs` | Home | — | đổi tab (UI) | mới: `listening_tab_*` |
| `ResumeCard` | Tổng quan | `ListeningHomeUiState.openSession` | `onResumeSession` → `ListeningSessionRoute(resume=true)` | `ListeningTags.RESUME`, `QUICK_RESUME` |
| `CoachCard` | Tổng quan | `ListeningHomeUiState.plan: PlanUi` | `setPlanMinutes`, `togglePlanTopic`, `renewPlan`, `PlanCallbacks.onOpen` | `PlanTags.*` |
| `ModeTile` | Tổng quan, Thư viện | `chunk`, `dictation`, `quick` | navigate route tương ứng | `ListeningTags.mode(mode)` |
| `TypeTile` | Thư viện | `lessonsByType` (đã trừ bài không luyện được) | `onOpenType(type)` | `ListeningTags` type row |
| `PackSection` (giữ) | Thư viện | `packs`, `PackImportState`, `bundled` | `importFile`, `installBundled`, `dismissImportResult`, `loadFixture` (debug) | giữ |
| `LessonRow` | DS bài JLPT | `UiState<List<ListeningLessonSummary>>`, `unavailable`, `mockPackIds` | `onStart(lessonId, setup)` | giữ |
| `LessonRow` | DS Chunk / Dictation | `ChunkDrillEntry` / `DictationEntry` (`usable`) | navigate `ChunkDrillRoute`/`DictationRoute` | giữ |
| `SetupSheet` | DS bài JLPT | `SessionSetup` | `updateSetup`, `onStart(null, setup)` | giữ |
| `SetupSheet` | Quick home | `QuickResponseHomeUi.Ready.setup` | `setMode`, `setCount`, `setFunction` → `QuickResponseSessionRoute` | giữ |
| `NowPlayingPanel` | JLPT | `Active.playback`, `Active.machine` (phase, listens, speed), `rules` | `play`, `pause`, `replay`, `replayAll`, `seekTo`, `setSpeed`, `answerNow`, `retryAudio` | play/replay/seek/speed tags |
| `NowPlayingPanel` gọn | Chunk | `Ready.playback`, `speed`, `machine.step` | `play`, `pause`, `setSpeed`, `playFree` | giữ |
| `NowPlayingPanel` gọn | Dictation | `Ready.playback`, `speed`, `machine` (listens, conditions) | `play`, `pause`, `setSpeed`, `playLine` | giữ |
| `NowPlayingPanel` | Quick | `Active.playback`, `remainingMs`, `timeLimitMs`, `learnerPaused` | `play`, `pause`, `replay`, `setSpeed`, `pauseSession`, `resumeSession` | giữ |
| `NowPlayingPanel` gọn | Answer Review | `AnswerReviewUi.playback`, `lessonPlaying` | `playLesson`, `pause`, `setSpeed` | giữ |
| `SegmentTrackList` | JLPT, Review, Quick | `playingSegment`/`playingClipId`, segment của bài | `playSegment(id)` | segment tags |
| `SegmentTrackList` | Chunk | `plan`, `highlightedChunk`, `playingClip` | `playFree(key)` | chunk tags |
| `PlaybackGuard` | mọi màn luyện | `machine.listens`, `rules.maxListens`, `conditions` | — (chỉ hiển thị) | — |
| `AnswerOptionList` | JLPT, Quick | `spec.optionsPrinted`, `spec.optionCount`, `machine.selected`, `canChoose`, `phase` | `select`, `submit` | option tags |
| Stepper 5 bước | Chunk | `machine.step` | `next`, `restart` | giữ |
| Đánh giá Rõ / Chưa chắc | Chunk | `machine` (đã nghe?) | `rate(Understanding)` | giữ |
| Công tắc chữ / nghĩa | Chunk | `showText`, `showMeaning` | `setShowText`, `setShowMeaning` | giữ |
| Ô nhập chép | Dictation | `input`, `machine.stage` | `setInput`, `submit`, `next` | giữ |
| Kết quả chép | Dictation | `mainResult`, `similarResult` | — | giữ |
| Công tắc điều kiện | Dictation | `machine.conditions` | `setConditions` | giữ |
| `ResultBadge` | JLPT, Summary, Review | `machine` sau `Submit`, `SummaryAnswer.correct`, `AnswerReviewUi.correct` | — | giữ |
| Khối trợ giúp | JLPT | `rules`, `extras` | `showTranscript`, `UseHint` | giữ |
| Khối sau trả lời | JLPT, Review | `extras`, lesson | `toggleReason`, `saveWord`, `practiceChunks`, `next` | giữ |
| Banner lưu lỗi | JLPT, Chunk, Dictation, Quick | `machine` save state, `unsaved` | `retrySave` | giữ |
| Hero tổng kết | Summary | `SessionSummaryData.summary`, `conditions` | — | giữ |
| Hàng câu tổng kết | Summary | `SummaryAnswer` | → `ListeningAnswerReviewRoute(requestId)` | giữ |
| `StatTile` | Tiến độ | `ListeningResultSummary`, `*Stats` | — | mới |
| Hồ sơ kỹ năng (nhúng) | Tiến độ | `UiState<SkillProfileUi>` | `refresh` | `ProfileTags.*` |
| Thẻ chẩn đoán | Tiến độ | `UiState<DiagnosisUi>` | → `ListeningDiagnosisRoute` | `DiagnosisTags.*` |
| Lịch sử phiên | Tiến độ | **[DEPENDENCY]** | — | — |
| `StateScaffold` | mọi màn | `UiState.*`, `*Ui.Loading/NotFound/Failed/Unusable` | `retry`/`refresh`/`skip` | giữ tag hiện có của trạng thái |

## 6. Player: vì sao không thay thế, và "Spotify" ở mức nào

- **Giữ** `ListeningAudioPlayer` / `Media3ListeningAudioPlayer`: API đã đủ (`setQueue`, `play`, `pause`, `replay`, `seekTo`, `setSpeed`, `stop`, `release`, `state`). Đợt trước đã kiểm chứng 35/35 bài phát được. Chưa có lý do nào được chứng minh để thay.
- "Spotify-inspired" chỉ ở mức **trình bày trong một màn**:
  - khối Now Playing ghim đáy;
  - nút tròn lớn; thanh tiến độ có thời gian;
  - tracklist các đoạn;
  - menu tốc độ.
- **Không làm** (**[DEPENDENCY]**, cần quyết định riêng):
  - mini-player đi theo qua các màn;
  - phát nền, điều khiển trên màn khóa hoặc thông báo.
  - Lý do: cần player dùng chung ở tầng app, `MediaSessionService` và quyền `FOREGROUND_SERVICE`, mà Manifest đang chủ động bỏ.
  - Ngoài ra, chế độ thi cần dừng khi rời màn (`Background` event), nên phát nền mâu thuẫn với luật hiện tại.
- Ổn định bố cục:
  - nút Play/Pause là một nút cố định đổi icon, không đổi kích thước;
  - nhãn có thể đọc được cho TalkBack ("Phát"/"Tạm dừng");
  - thanh tiến độ luôn chiếm chỗ kể cả khi chưa tải.

## 7. Nội dung chữ

- "AI đề xuất hôm nay" → đề xuất **"Gợi ý hôm nay"**. Giữ câu "Tính ngay trên máy… không gửi dữ liệu đi đâu".
  - Không dùng "AI Coach" ở giao diện, vì gợi ý là quy tắc xác định, không phải mô hình AI.
  - "Coach" chỉ là tên nội bộ của phong cách thiết kế.
- Mọi chuỗi mới thêm vào `strings.xml` (tiếng Việt), không hardcode.
- Chữ Nhật luôn qua `japanese()` / `japaneseText()`.

## 8. Accessibility

- Vùng chạm ≥ 48 dp; nút phát chính 64 dp.
- Mọi phần tử bấm được có `contentDescription` hoặc nhãn (kiểm bằng `ListeningAppAuditTest`).
- Font scale 1.0 / 1.3 / 2.0 không cắt chữ. Lưới `TypeTile` chuyển 1 cột khi font ≥ 1.3.
- Không truyền thông tin chỉ bằng màu (đúng/sai luôn kèm icon và chữ).
- Đồng hồ Quick: có chữ số, không chỉ vòng tròn; không thông báo TalkBack mỗi giây.
- Reduce motion: tắt chuyển tab trượt, vòng đồng hồ động và skeleton nhấp nháy.

## 9. Ngoài phạm vi

- Thi thử JLPT đầy đủ, sổ lỗi sai, analytics, đồng bộ web (đã gỡ ở `30c56d9`).
- Ảnh bìa, sóng âm, playlist tự do.
- AI hội thoại, ASR/Whisper (không được phép).
- Duyệt nội dung, tạo nội dung mới, đóng gói nội dung cho release (quy trình riêng, cần reviewer).
