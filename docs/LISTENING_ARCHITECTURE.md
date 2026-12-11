# Nghe (Listening): kiến trúc

Ngày 2026-12-10. Trạng thái: **giai đoạn 2 (nền tảng dữ liệu, §5, §6, §11 phần định dạng) 2.2 (mục Nghe, màn chính, §7) 3.1 (Knowledge Base), 3.2 (pipeline sinh bản nháp) và 3.3 (kiểm định, phê duyệt) ở §9 đã triển khai; phần còn lại là thiết kế**. Đầu vào: [APP_AUDIT.md](APP_AUDIT.md). Lộ trình: [LISTENING_ROADMAP.md](LISTENING_ROADMAP.md).

## 1. Mục tiêu và phạm vi

- Thêm mục **Nghe** vào tab Học: luyện nghe JLPT **N3** theo 5 dạng đề, Chunk Listening, Dictation, Quick Response, phân tích năng lực và Adaptive Learning.
- **Offline-first:** mọi bài nghe, audio, chấm điểm và tiến độ nằm trên máy. Không có backend mới, không gọi mạng khi học.
- **AI chỉ dùng ngoài app:** pipeline Python trong `tools/content/listening/` gọi Claude sinh nội dung và gọi TTS sinh audio. Kết quả đóng thành **gói nghe** (zip). API key chỉ nằm trên máy chạy pipeline, không bao giờ trong repo hay APK.
- **Ngân hàng bài mở rộng bằng gói:** gói đi kèm APK (gói khởi đầu), cộng gói người dùng nhập từ file.
- Đồng thời bỏ 5 chức năng cũ (APP_AUDIT §5) và **giữ nguyên bảng dữ liệu** của chúng.

**Ngoài phạm vi v1:**
- tổng hợp giọng lúc chạy;
- nhận dạng giọng nói (shadowing có chấm);
- câu hỏi dạng tranh;
- tải gói qua mạng;
- N2 và các cấp khác.

## 2. Quyết định đã chốt

| # | Quyết định | Hệ quả |
|---|---|---|
| D1 | Audio nhiều giọng **sinh sẵn trong pipeline** | Gói chứa file Opus; app cần trình phát (Media3), không cần TTS lúc chạy |
| D2 | **Gỡ hẳn đồng bộ** JLPT AI Review | App thành offline hoàn toàn; lõi SRS và resume giữ nguyên (APP_AUDIT §6) |
| D3 | Pipeline dùng **Claude API** | SDK `anthropic` (Python) trong `tools/content/listening/`; model mặc định `claude-opus-5-5` |
| D4 | **Giữ bảng** của 5 chức năng, chỉ gỡ code | Migration v22 chỉ thêm bảng mới; không `DROP` |
| D5 | Nghe **chỉ N3** | Ở cấp N2 mục Nghe bị làm mờ với `level_feature_unavailable`, như Contrast Lab |
| D6 | **Người duyệt bắt buộc** trước khi phát hành | Theo mẫu Contrast: `reviewers.json` + `approval.approvedBy`; bản nháp chưa duyệt không được ghi vào `app/src/main` |
| D7 | Nghe có **lịch ôn và năng lực riêng** | Không ghi vào `learning_progress`; tái dùng thuần `SpacedRepetitionScheduler.nextStep`, như `ContrastScheduler` |

## 3. Kiến trúc tổng thể

```
┌──────────────────────── Máy người làm nội dung (ngoài app) ─────────────────────────┐
│ tools/content/listening/                                                             │
│  specs/*.yaml ─► generate (Claude, structured outputs, Batch) ─► drafts/*.json       │
│               ─► validate (schema, quy tắc JLPT, từ vựng N3, LLM review) ─► report   │
│               ─► người duyệt đặt approval ─► synthesize audio (TTS nhiều giọng)      │
│               ─► QA audio (độ to, tùy chọn ASR đối chiếu) ─► build_pack ─► .zip      │
│  local-content/listening/ (bản nháp, cache audio: KHÔNG commit)   ANTHROPIC_API_KEY  │
└───────────────────────────────────────┬──────────────────────────────────────────────┘
                                        │ gói nghe đã duyệt (zip, có checksum)
            ┌───────────────────────────┴───────────────────────────┐
            ▼ (gói khởi đầu, trong APK)                             ▼ (file, Cài đặt → Nhập gói nghe)
┌──────────────────────────────────── Ứng dụng Android ────────────────────────────────┐
│ data/listening: ListeningPackImporter ─► Room v22 (listening_* nội dung) + filesDir  │
│ domain/listening: model · ListeningGrader · DictationScorer · AdaptiveEngine ·        │
│                   ListeningSessionPlanner · ListeningScheduler · ListeningAnalytics   │
│ app/audio: Media3AudioPlayer (cài đặt domain AudioPlayer)                             │
│ feature/listening: Home · Practice (Exam/Chunk/Dictation/QuickResponse) · Result ·    │
│                    ItemReview · Insights   ─► ghi listening_attempts/states (Room)    │
└──────────────────────────────────────────────────────────────────────────────────────┘
```

Ranh giới tầng giữ đúng `ArchitectureRulesTest`:
- `domain/listening` thuần Kotlin, định nghĩa interface `AudioPlayer` và `ListeningRepository`;
- `data/listening` cài đặt repository và importer;
- `app/audio` cài đặt trình phát, vì phần này phụ thuộc Android;
- `feature/listening` chỉ thấy domain.

## 4. Package Listening

Đánh dấu ✅ là đã có từ giai đoạn 2 (2026-12-10); phần còn lại là kế hoạch.

```
app/src/main/java/com/n3sensei/app/
├─ domain/listening/
│  ├─ ListeningContentModels.kt   ✅ ListeningContentPack/PackInfo, ListeningLesson, Utterance, Chunk, Question, Option, Audio, Image, enum
│  ├─ ListeningLearnerModels.kt   ✅ Answer/Attempt (+ Assistance, AttemptKind), Session/Slot, LessonState, SkillProfile/Estimate, ResultSummary
│  ├─ ListeningContentHash.kt     ✅ SHA-256 nội dung bài (app tự tính lúc import)
│  ├─ validation/ListeningPackValidator.kt  ✅ quy tắc chéo của gói (dạng đề, tham chiếu, mốc audio, duyệt, xung đột với gói đã cài)
│  ├─ ListeningConfig.kt          // ladder, kích thước phiên, ngưỡng thời gian Quick Response, mục tiêu 0.75
│  ├─ ListeningGrader.kt          // chấm câu chọn đáp án, ánh xạ kết quả sang ReviewRating
│  ├─ DictationScorer.kt          // chuẩn hóa tiếng Nhật, khoảng cách ký tự, diff
│  ├─ ListeningScheduler.kt       // SRS riêng dựa trên SpacedRepetitionScheduler.nextStep
│  ├─ AdaptiveEngine.kt           // ước lượng năng lực (Elo/Rasch), xác suất đúng
│  ├─ ListeningSessionPlanner.kt  // chọn bài cho phiên (đến hạn, điểm yếu, cân bằng dạng đề)
│  ├─ ListeningAnalytics.kt       // tổng hợp theo dạng đề, tag, xu hướng
│  └─ AudioPlayer.kt              // interface trình phát + PlaybackState
├─ domain/repository/ListeningRepositories.kt  ✅ ListeningContentRepository, ListeningProgressRepository, ListeningPackInstaller (+ ImportReport/Options/Source)
├─ data/importing/
│  ├─ ListeningPackParser.kt      ✅ pack.json → ListeningPackDraft (kotlinx.serialization, chặt như schema)
│  ├─ ListeningPackImporter.kt    ✅ parse → version → validate → một transaction Room (chưa giải nén zip, chưa kiểm file audio)
│  └─ ListeningAudioStore.kt      // zip → thư mục tạm → sha256 từng file → đổi thư mục; dọn thư mục mồ côi
├─ data/repository/
│  ├─ ListeningMappers.kt         ✅ entity ↔ domain
│  └─ OfflineListeningRepositories.kt  ✅ OfflineListeningContentRepository, OfflineListeningProgressRepository
├─ data/local/dao/ListeningDao.kt · data/local/entity/ListeningEntities.kt  ✅
├─ app/audio/Media3AudioPlayer.kt
└─ feature/listening/
   ├─ ListeningHomeScreen/ViewModel.kt        ✅ 5 dạng đề, 4 chế độ (chưa có), tiến độ; trống / lỗi / fixture debug
   ├─ ListeningLessonListScreen/ViewModel.kt  ✅ bài đã cài của một dạng đề (chỉ đọc)
   ├─ ListeningPracticeScreen/ViewModel.kt    // một ViewModel, nhiều chế độ (state machine)
   ├─ components/ (AudioControls, TranscriptView, OptionList, DictationInput, ResponseTimer)
   ├─ ListeningResultScreen/ViewModel.kt
   ├─ ListeningItemReviewScreen/ViewModel.kt  // xem lại script, dịch, bằng chứng đáp án
   └─ ListeningInsightsScreen/ViewModel.kt
docs/listening/listening-pack.schema.json   ✅ schema JSON có version, dùng chung Android ↔ Python
docs/listening/listening-pack.sample.json   ✅ gói mẫu (2 bài, checksum giả; dùng cho test hai phía)
tools/content/listening/pack_schema.py       ✅ kiểm schema + quy tắc dạng đề phía Python (test: test_pack_schema.py)
tools/content/listening/                     // pipeline (mục 9–11)
app/src/main/assets/listening/      // gói khởi đầu: <packId>/pack.json + audio/*.opus
app/src/debug/assets/listening-dev-fixture/pack.json  ✅ fixture phát triển (chỉ bản debug), ListeningFixtureAssets (debug/release)
```

DI (`AppContainer`, ✅): `listeningContentRepository`, `listeningProgressRepository`, `listeningPackInstaller` (lazy, chưa màn hình nào dùng). Kế hoạch: factory `audioPlayer` (mỗi ViewModel một trình phát, giải phóng trong `onCleared`).

## 5. Data model (domain)

*(Đã triển khai ở giai đoạn 2, 2026-12-10. Mã: `domain/listening/ListeningContentModels.kt`, `ListeningLearnerModels.kt`, `ListeningContentHash.kt`, `validation/ListeningPackValidator.kt`. Tên model theo yêu cầu giai đoạn 2, thay cho tên nháp `ListeningItem`/`Segment` trước đây.)*

**Nội dung** (thay mới mỗi lần cài gói):

| Model | Vai trò | Lưu ở |
|---|---|---|
| `ListeningContentPack` (+ `ListeningPackInfo`) | Phiên bản ngân hàng nội dung: id, `contentVersion`, `formatVersion`, giấy phép, `aiGenerated`, `generatorJson` (nguyên văn), nơi chứa file (`PackStorage` ASSET/FILE + `rootPath`), SHA-256 của pack.json | `listening_packs` |
| `ListeningLesson` | Bài nghe: id ổn định, `revision`, dạng đề, cấp, `difficulty` 1..5, `topic`, `title`, `situationVi`, `optionPresentation`, `durationMs`, người nói, audio, ảnh, lời thoại, câu hỏi, grammar/vocabulary/skill tags, `reviewStatus` + `approval`, `contentHash`, thứ tự | `listening_lessons` (+ `speakers_json`, `images_json`), `listening_lesson_tags` |
| `ListeningAudio` | Metadata file audio: id, `AudioRole` (MAIN/SLOW/EXTRA), đường dẫn tương đối `audio/…`, thời lượng, số byte, sha256 | `listening_audio` |
| `ListeningUtterance` | Một lời thoại: người nói (null = dẫn chuyện), text, furigana, reading, bản dịch, `AudioRange` | `listening_utterances` |
| `ListeningChunk` | Cụm ý nghĩa trong lời thoại: text, reading, nghĩa, `AudioRange` | `chunks_json` của lời thoại (chỉ hiển thị, không truy vấn) |
| `ListeningQuestion` | Câu hỏi: prompt (+ dịch, audio), phương án, `correctOptionId`, giải thích, chỉ số lời thoại làm bằng chứng, skill tags | `listening_questions` |
| `ListeningOption` | Phương án: id ổn định ("1".."4"), text, dịch, audio (SPOKEN), ảnh, phản hồi | `listening_options` |
| `ListeningImage` | Ảnh minh họa tùy chọn (v1 chưa dùng câu hỏi dạng tranh) | `images_json` |

`AudioRange(audioId, startMs, endMs)` trỏ vào một file audio của chính bài đó.

**Người học** (không bao giờ bị xóa theo nội dung):

| Model | Vai trò | Lưu ở |
|---|---|---|
| `ListeningAnswer` → `ListeningAttempt` | Một lần trả lời, bất biến: đáp án chọn hoặc chữ gõ, đúng/sai (null nếu chế độ không chấm), `score` 0..1, `ListeningAssistance` (số lần nghe, tốc độ phát, đã xem transcript, số lần dùng gợi ý), thời gian trả lời, thời điểm bắt đầu và hoàn thành, revision + `contentHash` của bài lúc trả lời, và `attemptNumber` do repository đánh số | `listening_attempts` |
| `ListeningSession` + `ListeningSessionSlot` | Phiên luyện tập và hàng đợi đóng băng (mỗi slot có `requestId` cố định và `contentHash` lúc lên kế hoạch) | `listening_sessions`, `listening_session_slots` |
| `ListeningLessonState` | Lịch ôn của (bài, chế độ); thuật toán ở M6 | `listening_lesson_states` |
| `ListeningSkillProfile` (+ `ListeningSkillEstimate`) | Hồ sơ năng lực nghe: một ước lượng (logit) cho mỗi kỹ năng; bộ đệm, tính lại được từ attempts | `listening_skill_states` |

**Enum** (lưu bằng tên, không bao giờ đổi tên):

- `ListeningQuestionType`: `TASK_BASED` 課題理解 · `POINT_COMPREHENSION` ポイント理解 · `SUMMARY_COMPREHENSION` 概要理解 · `EXPRESSION` 発話表現 · `QUICK_RESPONSE` 即時応答. Mỗi dạng mang số phương án, cách trình bày phương án và số câu trong đề thật (bảng dưới).
- `ListeningSkill`: `VOCABULARY_RECOGNITION`, `GRAMMAR_RECOGNITION`, `LONG_SENTENCE_COMPREHENSION`, `PROCESSING_SPEED`, `INFORMATION_RETENTION`, `MAIN_IDEA_COMPREHENSION`, `CONVERSATIONAL_RESPONSE`, `REDUCED_SPEECH_RECOGNITION`. Skill tag của bài và câu hỏi chỉ được lấy từ danh sách đóng này.
- `ContentReviewStatus` (trạng thái kiểm định): `DRAFT`, `AI_GENERATED`, `IN_REVIEW`, `APPROVED`, `REJECTED`.
- `ListeningMode`: `EXAM`, `CHUNK`, `DICTATION`, `QUICK_RESPONSE`. `ListeningSessionStatus`: `ACTIVE`, `PAUSED`, `COMPLETED`, `ABANDONED`. `ListeningSlotState`: `PENDING`, `ANSWERED`, `UNAVAILABLE`.

| Dạng | Nhạc dạo | Đáp án | Số phương án | Số câu trong đề thật |
|---|---|---|---|---|
| TASK_BASED 課題理解 | Câu hỏi trước hội thoại, hỏi lại sau | PRINTED (v1: chữ, không tranh) | 4 | 6 |
| POINT_COMPREHENSION ポイント理解 | Câu hỏi trước, có thời gian đọc phương án | PRINTED | 4 | 6 |
| SUMMARY_COMPREHENSION 概要理解 | Độc thoại hoặc hội thoại, câu hỏi sau | SPOKEN | 4 | 3 |
| EXPRESSION 発話表現 | Tình huống (v1: mô tả chữ thay cho tranh) | SPOKEN | 3 | 4 |
| QUICK_RESPONSE 即時応答 | Một câu nói | SPOKEN | 3 | 9 |

Bảng này nằm một chỗ duy nhất trong schema JSON (`x-n3sensei-rules`, §11); test Kotlin và Python đều so với nó.

**Lần đầu và sau trợ giúp.** "Trợ giúp" là xem transcript hoặc dùng gợi ý. Nghe lại và giảm tốc độ là điều kiện nghe, không phải trợ giúp, nhưng vẫn được ghi lại. `ListeningAttempt.kind`:
- `FIRST_TRY`: lần thử đầu tiên ở (bài, câu hỏi, lời thoại, chế độ), không trợ giúp;
- `AFTER_HELP`: có trợ giúp (dù là lần đầu hay không);
- `RETRY`: lần sau, không trợ giúp.

`ListeningResultSummary` tách ba nhóm trên, cộng nhóm con "điều kiện như đề thật" (lần đầu, nghe 1 lần, 1.0x, không trợ giúp).

**`contentHash`** (`ListeningContentHash`): SHA-256 do **app tính lúc import** trên dạng chuẩn hóa có tiền tố độ dài của mọi thứ người học thấy hoặc nghe (texts, audio và mốc, ảnh, câu hỏi, đáp án, tags). Không tính pack id, thứ tự, trạng thái duyệt hay revision. Pipeline không cần tái tạo, nên pack.json không chứa trường này.

**Liên kết** tới `vocabulary`/`grammar` của gói N3 hiện có: v1 dùng grammar tags và vocabulary tags dạng chuỗi tự do (ví dụ `〜てもらう`, `資料`), lọc được bằng `listening_lesson_tags`. Ánh xạ sang ID nội dung để mở chi tiết từ để sau.

## 6. Database schema: Room v22 (chỉ thêm)

*(Đã triển khai, 2026-12-10. Entity: `data/local/entity/ListeningEntities.kt`; DAO: `data/local/dao/ListeningDao.kt`; migration: `N3Migrations.MIGRATION_21_22`; schema: `app/schemas/…/22.json`.)*

Mười hai bảng mới, chia hai nhóm như Contrast Lab:
- **Nội dung** (7 bảng) có khóa ngoại và cascade theo gói, được thay khi cài lại gói: `listening_packs` → `listening_lessons` → `listening_audio`, `listening_utterances`, `listening_questions` → `listening_options`, `listening_lesson_tags`.
- **Người học** (5 bảng) **không có khóa ngoại** tới nội dung, khóa bằng ID ổn định: `listening_attempts`, `listening_sessions`, `listening_session_slots`, `listening_lesson_states`, `listening_skill_states`. Cài lại, cập nhật hay xóa gói không làm mất tiến độ; truy vấn nội dung bỏ qua bài không còn tồn tại.

Các điểm chính (SQL đầy đủ nằm trong `MIGRATION_21_22`, chép nguyên từ `22.json`):

| Bảng | Khóa | Ghi chú |
|---|---|---|
| `listening_packs` | `id` | `content_version`, `format_version`, `storage`, `root_path`, `content_sha256`, giấy phép, `ai_generated`, `generator_json`, `installed_at` |
| `listening_lessons` | `id`; FK `pack_id` CASCADE | index `pack_id`, (`question_type`, `difficulty`); `review_status`, `reviewed_by`, `approved_at`, `content_hash`, `sort_order` |
| `listening_audio` | (`lesson_id`, `audio_id`); FK CASCADE | `sort_order`, `role`, `path`, `duration_ms`, `bytes`, `sha256` |
| `listening_utterances` | (`lesson_id`, `idx`); FK CASCADE | mốc audio có thể null; `chunks_json` |
| `listening_questions` | `id`; FK CASCADE | UNIQUE (`lesson_id`, `sort_order`); `evidence` và `skill_tags` dạng chuỗi phân cách dấu phẩy |
| `listening_options` | (`question_id`, `option_id`); FK CASCADE | mốc audio, `image_id`, `feedback_vi` |
| `listening_lesson_tags` | (`lesson_id`, `kind`, `tag`); FK CASCADE | `kind` = GRAMMAR / VOCABULARY / SKILL; index (`kind`, `tag`) |
| `listening_attempts` | `request_id` (idempotent) | `attempt_number`, đáp án, `correct` (nullable), `score`, `listen_count`, `playback_speed`, `response_time_ms`, `transcript_shown`, `hints_used`, `started_at`, `completed_at`, snapshot `lesson_revision` + `content_hash`; index (`lesson_id`, `completed_at`), `session_id`, `completed_at` |
| `listening_sessions` | `id` | `mode`, `question_type`, `status`, `completed_at`, `options_json`; index `status` |
| `listening_session_slots` | (`session_id`, `position`) | UNIQUE `request_id`; `content_hash`; `state` |
| `listening_lesson_states` | (`lesson_id`, `mode`) | index `due_at` |
| `listening_skill_states` | `skill` | bộ đệm, tính lại được từ attempts |

Ghi chú:
- **Không có cột cấp ở bảng người học:** gói và bài mang `jlpt_level`; v1 chỉ nhận gói N3. Thêm cấp sau không cần migration.
- **Một câu trả lời = một transaction** (`ListeningDao.recordAttempt`): trùng `request_id` thì không ghi gì (trả về bản đã lưu); slot không còn PENDING thì không ghi; còn lại thì đánh số lần thử, chèn attempt, đặt slot ANSWERED và cập nhật hoạt động của phiên.
- **`content_hash`** trên slot và attempt: khi resume, `markUnavailableSlots` chuyển tại chỗ các slot có bài đã đổi hoặc đã bị gỡ sang UNAVAILABLE, như phiên ôn (PR 7).
- **Sao lưu** (chưa làm, M6): `BackupData` thêm phần tùy chọn `listening` gồm attempts, lesson states và skill states. `BackupCodec` dùng `ignoreUnknownKeys = true`, nên bản app cũ đọc được backup mới; gói nội dung không nằm trong backup.

## 7. Navigation

*(Giai đoạn 2.2, 2026-12-10: đã có mục "Nghe" trong Học, `ListeningHomeRoute` và `ListeningLessonsRoute`. Các route luyện tập, kết quả, xem lại bài, phân tích vẫn là kế hoạch.)*

Route nằm trong `LearnGraphRoute` (`app/navigation/Routes.kt`):

```kotlin
@Serializable data object ListeningHomeRoute                         // ✅ màn chính của Nghe
@Serializable data class ListeningLessonsRoute(val type: String)      // ✅ bài đã cài của một dạng đề (tên ListeningQuestionType)
@Serializable data class ListeningPracticeRoute(val mode: String, val questionType: String? = null, val sessionId: String? = null)  // M4
@Serializable data class ListeningResultRoute(val sessionId: String)                                                              // M4
@Serializable data class ListeningItemReviewRoute(val lessonId: String, val attemptId: String? = null)                            // M4
@Serializable data object ListeningInsightsRoute                                                                                 // M6
```

- **`AppScreen`:** ✅ `LISTENING_HOME` (tiêu đề "Nghe") và `LISTENING_LESSONS` ("Bài nghe theo dạng đề") thuộc tab LEARN, có nút Up. Kế hoạch: `LISTENING_PRACTICE` có `isFocusSession = true` (ẩn thanh tab như phiên ôn), `LISTENING_RESULT`, `LISTENING_ITEM_REVIEW`, `LISTENING_INSIGHTS`.
- **`LearnHubScreen`** ✅: thêm `LearnSectionItem("聴", R.string.learn_listening_title, R.string.learn_listening_description, onOpenListening, unavailableLevel = level?.takeIf { it != JlptLevel.N3 })`. Mục được đặt **cuối danh sách**, sau Contrast Lab, để không xáo trộn thứ tự quen thuộc của Học (thay cho thứ tự đề xuất trước đây). Ở cấp N2, mục bị làm mờ với "Chưa có nội dung N2", như Contrast Lab.
- **`ListeningHomeScreen`** ✅ (`feature/listening/`), sáu phần:
  1. Luyện nghe theo dạng đề JLPT: đủ 5 dạng (課題理解, ポイント理解, 概要理解, 発話表現, 即時応答) kèm tên tiếng Việt và số bài đã cài. Dạng có bài mở `ListeningLessonsRoute`; dạng chưa có bài bị vô hiệu và ghi "Chưa có bài".
  2–5. Luyện nghe theo cụm, Nghe chép chính tả, Phản xạ tức thời, Luyện nghe cá nhân hóa: hiện để người học biết sắp có, gắn nhãn "Chưa có", **không phải nút** (không có hành động click), kèm thông báo chưa triển khai.
  6. Tiến độ luyện nghe: chỉ số liệu thật từ `listening_attempts` (số lần trả lời; lần đầu / sau trợ giúp / làm lại). Chưa có attempt thì ghi rõ là chưa có.
  - **Trạng thái:** đang tải; **trống** (chưa có gói nào: thẻ "Chưa có bài nghe"); **lỗi** (không đọc được dữ liệu, có nút Thử lại; `catch` nằm trong `flatMapLatest` nên Thử lại tải lại thật); banner "chưa kiểm duyệt" khi có bài không `APPROVED`.
- **`ListeningLessonListScreen`** ✅: danh sách bài của một dạng (tiêu đề, độ khó, thời lượng, số câu hỏi, nhãn "Chưa duyệt"), chỉ đọc, kèm thông báo phần luyện tập chưa triển khai. Có trạng thái trống, "không có dạng đề này" (tên lạ trong route) và lỗi.
- Mở các màn này chỉ đọc dữ liệu: không tạo phiên, attempt hay lịch ôn.
- **Phiên dở** (M4): `ListeningHomeScreen` sẽ hiện thẻ "Phiên đang dở" và mở lại bằng `ListeningPracticeRoute(sessionId = …)`.
- **Route cũ đã gỡ** ở giai đoạn 1 (`Exam*`, `MistakeAnalysis*`, `Error*`, `Weakness*`, `ExamDashboard*`, `SkillDetail*`) không được khôi phục.

**Bộ fixture phát triển** ✅: `app/src/debug/assets/listening-dev-fixture/pack.json`, 5 bài viết tay (mỗi dạng một bài), trạng thái `DRAFT`, không có file audio, checksum giả.
- Chỉ nằm trong source set `debug`. `ListeningFixtureAssets.PACK_JSON` là `null` ở source set `release`, và bản release không có file này (đã kiểm assets đã merge).
- Không tự cài. Ở bản debug, khi chưa có bài nào, thẻ trống có nút ghi rõ "Nạp bộ bài mẫu (chỉ bản debug)". Nút này nhập gói qua `AppContainer.listeningFixtureLoader` với `requireApproved = false`.
- Test thiết bị dùng chung bộ này. `docs/listening/listening-pack.sample.json` (2 bài) vẫn dùng cho test hợp đồng schema.

## 8. Trình phát audio — ✅ giai đoạn 5.1

- **Khảo sát (5.1):** trước đó app chỉ có TTS (`app/tts/TtsSpeaker`, `AndroidTtsEngine`). TTS đọc chữ, không phát được file, nên không tái sử dụng được. Đã thêm **Media3 ExoPlayer** `androidx.media3:media3-exoplayer` 1.11.1 (chạy với minSdk 26, compileSdk 36, AGP 8.13, Kotlin 2.0). Không dùng `media3-ui`, `media3-session` hay foreground service.
- **Interface domain** `domain/listening/player/ListeningAudioPlayer` (thuần Kotlin):
  - `setQueue(items, playWhenReady, startPositionMs)`: hàng đợi `PlaybackItem(id, uri, startMs?, endMs?)`. Cả bài là một item; câu, cụm hay phương án SPOKEN là clip của file bài;
  - `play()`, `pause()`, `replay()`, `seekTo()`, `setSpeed(PlaybackSpeed)` với 0.75x / 0.8x / 1.0x / 1.1x / 1.25x, `stop()`, `release()`;
  - `state: StateFlow<PlaybackState>`: trạng thái IDLE / LOADING / READY / PLAYING / ENDED / ERROR, item, vị trí, thời lượng, tốc độ, lý do tạm dừng (`AUDIO_BECOMING_NOISY`, `AUDIO_FOCUS_LOSS`) và mã lỗi.
- **Cài đặt** `app/audio/Media3ListeningAudioPlayer`:
  - `ClippingConfiguration` cho clip;
  - `PlaybackParameters(speed)` giữ cao độ;
  - vị trí cập nhật mỗi 100 ms khi đang phát;
  - `play()` sau lỗi sẽ prepare lại (thử lại), sau khi hết bài thì phát lại từ đầu;
  - `seekTo` bị chặn trong [0, thời lượng];
  - mọi lệnh sau `release()` đều bị bỏ qua.
- **Tạo player:** `AppContainer.listeningAudioPlayerFactory` tạo một player cho mỗi màn session. ViewModel giải phóng player trong `onCleared`.
- **URI:**
  - gói nhập (FILE): `file://<filesDir>/listening/packs/<id>/<ver>-<rand>/audio/<file>`;
  - gói trong assets (ASSET): `asset:///<rootPath>/<file>`.
- **Audio focus và hành vi:**
  - `AudioAttributes(USAGE_MEDIA, AUDIO_CONTENT_TYPE_SPEECH)` với `handleAudioFocus = true`: có cuộc gọi thì tạm dừng, người học tự nhấn tiếp tục;
  - `setHandleAudioBecomingNoisy(true)`: tháo tai nghe thì tạm dừng, màn hình báo lý do;
  - không phát nền: màn session dừng (`ON_STOP`) thì tạm dừng.
- **Định dạng:** Opus trong Ogg, mono, hoặc M4A. Android giải mã được từ API 21.

## 9. Luồng AI sinh nội dung (pipeline, ngoài app)

**Knowledge Base** ✅ (giai đoạn 3.1, 2026-12-10): `tools/listening_ai/` dựng một KB làm căn cứ cho bước sinh bài. Chi tiết ở [tools/listening_ai/README.md](../tools/listening_ai/README.md).
- **Nguồn:** từ vựng, ngữ pháp, Kanji, câu ví dụ trích từ các gói của app (chỉ đọc), KANJIDIC2 cục bộ (tùy chọn), và các mục biên soạn riêng cho nghe: trợ từ, từ nối, mẫu nói rút gọn, cách nói lịch sự và thân mật, chủ đề, cặp dễ nghe nhầm theo âm, mẫu câu hỏi của 5 dạng, distractor, thang độ khó nội bộ 1–5.
- **Quy tắc dữ liệu:**
  - cấp độ luôn là ước lượng (`official: false`);
  - quyền dùng theo nguồn nằm ở `tools/listening_ai/data/source_rights.json`; chỉ bản ghi có `usableForGeneration` mới được đưa vào prompt;
  - mẫu câu hỏi được kiểm với `x-n3sensei-rules` của schema gói nghe.
- **Đầu ra:** `local-content/listening-kb/knowledge_base.json`, không commit.
- **Dữ liệu còn thiếu:** từ vựng và ngữ pháp N5/N4, trọng âm, tần suất (xem `report.md`). Có cơ chế import cho nguồn bổ sung có quyền dùng.
- Các bước bên dưới (`generate.py`…) sẽ đọc KB bằng `listening_kb.build.load_kb`.

**Pipeline sinh bản nháp** ✅ (giai đoạn 3.2, 2026-12-10): `tools/listening_ai/listening_gen/` và CLI `tools/listening_ai/generate.py`. Chi tiết ở [tools/listening_ai/GENERATION.md](../tools/listening_ai/GENERATION.md).
- **Provider:** interface chung; chọn bằng cấu hình: `mock`, `manual` (JSON do người hoặc Claude Code viết khi không có API key), `anthropic` (structured outputs, cần `--allow-paid`).
- **Đầu ra:** schema bản nháp được suy ra từ schema gói nghe; `convert.py` đổi ngược bản nháp thành bài của gói để kiểm theo schema giai đoạn 2.
- **Vận hành:** retry với backoff, timeout, giới hạn số lần sinh lại, resume, batch song song, log, báo cáo vị trí đáp án.
- **Nơi ghi:** bản nháp ở `local-content/listening-drafts/` (không commit), trạng thái UNREVIEWED, không vào app.
- **Batch thử b001:** 25 bài do Claude Code viết thủ công, ở `tools/listening_ai/drafts/b001/`.
**Kiểm định và phê duyệt** ✅ (giai đoạn 3.3, 2026-12-10): `tools/listening_ai/listening_review/` và CLI `review.py`. Chi tiết ở [tools/listening_ai/REVIEW.md](../tools/listening_ai/REVIEW.md).
- **Lớp 1 (quy tắc):** schema, ID duy nhất, dạng đề, độ khó, số phương án, đáp án, speaker, transcript, chunk, đường dẫn không an toàn, trùng và gần trùng (n-gram ký tự, so cả kho đã duyệt), metadata mâu thuẫn.
- **Lớp 2 (AI reviewer):** giải mù trước, sau đó phê bình 11 tiêu chí, hai request riêng; ghi lại giới hạn khi cùng họ model với generator.
- **Trạng thái:** DRAFT, VALIDATING, NEEDS_REVIEW, APPROVED, REJECTED. Lịch sử ghi trong ledger chỉ ghi thêm. **Chỉ người** chuyển được sang APPROVED.
- **Lấy mẫu:** mẫu phân tầng cho bài tự động đạt, tiêu chí chấp nhận c = 0.
- **Cổng production:** chỉ xuất bài APPROVED còn đúng hash nội dung đã duyệt. Đây là cách triển khai D6 phía pipeline.
- **Khác với thiết kế ban đầu:**
  - thư mục là `tools/listening_ai/` thay cho `tools/content/listening/` (thư mục kia vẫn giữ `pack_schema.py`);
  - schema JSON + `jsonschema` được dùng thay cho Pydantic;
  - chưa dùng Message Batches API: batch hiện chạy tuần tự hoặc song song ở phía client.

Thư mục `tools/content/listening/`, viết bằng Python, giống `tools/content/contrast` và `n2_anki`:

```
specs/            blueprint (YAML): dạng đề, chủ đề, tình huống, độ khó, ngữ pháp/từ mục tiêu (ID N3 có thật), số người nói
prompts/          system prompt có version (prompt_version ghi vào bản nháp)
generate.py       spec → bản nháp JSON (Claude)
validate.py       kiểm tra tự động + LLM review → validation-report.json, review.tsv
review.py         ghi approval sau khi người duyệt xác nhận (reviewers.json)
synthesize.py     bản nháp đã duyệt → audio (mục 10)
build_pack.py     → <packId>-v<ver>.zip (+ manifest checksum); --test-only cho gói chưa duyệt
release.json      danh sách gói đã phát hành, version, sha256
test_*.py         test không gọi API (fixture)
```

**Gọi Claude** (SDK `anthropic`):
- Model `claude-opus-5-5`. Thinking adaptive (mặc định của model này), `output_config.effort` đặt rõ `high` khi sinh, `medium` khi review.
- **Structured outputs:** `client.messages.parse(..., output_format=ListeningDraft)` với model Pydantic, nên JSON luôn đúng schema. Riêng phần đúng sai về nội dung vẫn do validator kiểm.
- **Batch API** (`client.messages.batches.create`) khi sinh hàng loạt: rẻ một nửa, kết quả ghép theo `custom_id` (ID bản nháp), không theo thứ tự.
- **Prompt caching:** phần tĩnh đặt đầu prompt và gắn `cache_control`. Gồm quy tắc định dạng đề N3, danh sách từ vựng và ngữ pháp N3 lấy từ gói có sẵn, ví dụ mẫu. Phần thay đổi (spec của bài) đặt sau.
- **Refusal:** gọi thường thì bật `fallbacks: "default"` (beta `server-side-fallback-2026-07-01`). Batch không hỗ trợ fallback, nên yêu cầu bị `stop_reason: "refusal"` được chạy lại bằng gọi thường. Luôn kiểm `stop_reason` trước khi đọc nội dung.
- **Khóa API:** đọc từ môi trường (`ANTHROPIC_API_KEY`) hoặc hồ sơ `ant auth login`. Thư mục `local-content/listening/` (cache, bản nháp thô) đã nằm trong nhóm được `.gitignore`.

**Bản nháp** gồm:
- script theo lượt nói (người nói, câu, đọc kana);
- câu hỏi, các phương án, đáp án 0-based;
- giải thích tiếng Việt và đoạn bằng chứng;
- bản dịch;
- tag kỹ năng;
- liên kết từ và ngữ pháp;
- metadata: model, `prompt_version`, thời điểm sinh.

**Kiểm tra tự động** (`validate.py`, mức lỗi như các công cụ hiện có):

| Nhóm | Quy tắc |
|---|---|
| Schema | Pydantic; ID ổn định, không trùng |
| Dạng đề | Số phương án và cách trình bày đúng bảng §5; đúng một đáp án; `answerIndex` trong phạm vi; phương án không trùng; câu hỏi không lộ đáp án; mỗi câu hỏi có đoạn bằng chứng |
| Độ dài | Thời lượng ước tính theo số mora nằm trong khoảng của dạng đề; số người nói đúng |
| Cấp độ | Tách từ (SudachiPy hoặc fugashi+unidic) → tỷ lệ từ và Kanji ngoài N3, dựa trên gói N3 và N2 có sẵn. Vượt ngưỡng thì cảnh báo hoặc lỗi. |
| Cách đọc | `reading` và furigana lấy từ bộ tách từ, **không tin vào LLM**. Chỗ lệch được đưa vào `review.tsv`. |
| Nội dung | Không dùng người hay thương hiệu có thật; không có chủ đề nhạy cảm |
| LLM review | Lượt gọi Claude **độc lập** chấm theo rubric: một đáp án đúng duy nhất, phương án nhiễu hợp lý, tiếng Nhật tự nhiên, đúng N3. Kết quả chỉ để tham khảo cho người duyệt, không tự duyệt. |

**Duyệt** (D6):
- Người duyệt có mã trong `reviewers.json` đọc `review.tsv` và nghe thử audio (sau §10), rồi `review.py` ghi `approval: {approvedBy, approvedAt}` vào từng bài.
- `build_pack.py` từ chối bài chưa duyệt, trừ khi chạy `--test-only`. Gói test-only mang `approvedBy: chua-duyet-test-only` và công cụ không ghi nó vào `app/src/main`, đúng như Contrast.

**Tái lập:**
- Bản nháp đã duyệt được commit vào `tools/content/listening/drafts/`, giống Contrast.
- Dựng gói từ bản nháp và cache audio cho ra đúng từng byte (không có timestamp, thứ tự cố định).
- Chỉ bước sinh mới gọi API.

## 10. Luồng sinh audio (pipeline) — ✅ giai đoạn 4.1, chi tiết ở `tools/listening_ai/AUDIO.md`

Định dạng: mặc định `opus` (32 kb/s, mono, 24 kHz, `-application audio`). Có thêm `--format opus-speech` (24 kb/s, `-application voip`, nhỏ hơn khoảng 25 %) cho kho lớn; cần nghe thử với giọng thật trước khi dùng cho bản phát hành. Kiểm tra độc lập sau khi dựng gói: `tools/listening_ai/qa.py` (xem CONTENT_GENERATION_GUIDE §5).

Code: `tools/listening_ai/listening_audio/` + CLI `audio.py`. Đầu vào **chỉ** là bản xuất APPROVED (`review.py export`), hash nội dung phải khớp approval. Đầu ra: file Opus (hoặc M4A), bài theo schema pack có range, manifest, `pack.json` đã kiểm schema, báo cáo audio.

1. **Provider:** interface `TTSProvider` (`synthesize(request) -> audio + units có thời gian + kana đã đọc`, `fingerprint()`). Adapter: `MockTTS` (âm tổng hợp, chỉ để test), `VoicevoxTTS` (HTTP cục bộ, mora có thời gian), `OpenJTalkTTS` (CLI). Cloud (Google `<mark>` timepoint, Azure word boundary, Polly speech marks) thêm bằng adapter, không đổi schema.
2. **Phân vai:** `data/voices.json` (id giọng ổn định, giới tính, tham số theo engine, credit). Gán theo hash(lessonId/speakerId) trong nhóm cùng giới tính, không trùng giọng trong bài, narrator cho câu dẫn/câu hỏi/số phương án.
3. **Tổng hợp nguyên câu** (chunk không bao giờ tổng hợp riêng); gửi `reading` kana nếu có. Speech style và độ khó đặt speed/intonation/pitch.
4. **Ghép:** cắt im lặng đầu/cuối mỗi đoạn, RMS −20 dBFS mỗi đoạn, khoảng nghỉ theo cấu hình, giới hạn peak −1 dBFS cả file. Mốc câu, câu hỏi, phương án tính từ chính lúc ghép. Mốc chunk lấy từ units của engine (hoặc ước lượng theo mora), snap vào chỗ yên nhất ±80 ms, điểm cắt còn trong tiếng thì cần người nghe.
5. **QA:** cách đọc số/ngày/giờ/từ nhiều cách đọc/tên riêng (so với `reading` hoặc kana engine trả về), tốc độ nói, im lặng bất thường, clipping, quá nhỏ, giải mã thử toàn file, thời lượng, loudness EBU R128; tùy chọn ASR (CER, không phải bằng chứng phát âm đúng).
6. **Cache:** `local-content/listening-audio-cache/<provider>/`, key = sha256(provider, fingerprint engine, voice + tham số, text, speed, pitch, intonation, sample rate, version).
7. **Nhà cung cấp:** đề xuất VOICEVOX (miễn phí, offline, mora + kana). Máy hiện chưa có engine nào; chưa tải vì cần cho phép. Điều khoản: VOICEVOX và từng giọng yêu cầu credit trong app (`VOICEVOX:<tên>`); `license.verified` giữ `false` đến khi xác minh.
8. **Ước lượng dung lượng:** Opus 32 kb/s; 25 bài mock (khoảng 30–65 giây) chiếm 5,3 MB.

## 11. Định dạng gói nghe và luồng import

**Định dạng** `n3sensei-listening-pack`, `formatVersion` 1. Hợp đồng chính thức là [`docs/listening/listening-pack.schema.json`](listening/listening-pack.schema.json) (JSON Schema 2020-12, `additionalProperties: false` ở mọi object); ví dụ đầy đủ ở [`listening-pack.sample.json`](listening/listening-pack.sample.json).

**Gói phân phối** (✅ giai đoạn 4.2) là một file zip đuôi `.n3lpack`, manifest theo [`docs/listening/listening-archive.schema.json`](listening/listening-archive.schema.json). Tạo bằng `tools/listening_ai/pack.py`, hướng dẫn ở `tools/listening_ai/PACK.md`:

```
<packId>-v<contentVersion>.n3lpack
├─ manifest.json          entry đầu: format n3sensei-listening-archive, archiveVersion 1, packFormatVersion 1,
│                         packId, contentVersion, production, files[] = {path, bytes, sha256} của MỌI file khác
├─ pack.json
├─ audio/<file>.opus      (hoặc .m4a / .ogg / .mp3)
└─ images/<file>.webp     (tùy chọn: .webp / .png / .jpg)
```

```jsonc
{
  "format": "n3sensei-listening-pack", "formatVersion": 1,
  "pack": { "id": "n3-listening-core", "title": "Nghe N3 (cơ bản)", "jlptLevel": "N3", "contentVersion": 1,
            "license": { "text": "…", "verified": false }, "aiGenerated": true,
            "generator": { "llm": "claude-opus-5-5", "promptVersion": "p3", "tts": { … } } },   // lưu nguyên văn
  "lessons": [ {
    "id": "n3l-task-0001", "revision": 1, "questionType": "TASK_BASED", "jlptLevel": "N3", "difficulty": 3,
    "topic": "office", "title": "…", "situationVi": "…", "optionPresentation": "PRINTED", "durationMs": 41250,
    "speakers":   [ { "id": "f", "label": "女の人", "gender": "FEMALE", "voice": "…" } ],
    "audio":      [ { "id": "main", "role": "MAIN", "path": "audio/n3l-task-0001.opus", "durationMs": 41250, "bytes": 165432, "sha256": "…" } ],
    "images":     [ ],
    "utterances": [ { "speakerId": "f", "text": "…", "furigana": "…", "reading": "…", "translationVi": "…",
                      "audio": { "audioId": "main", "startMs": 0, "endMs": 3200 },
                      "chunks": [ { "text": "…", "reading": "…", "meaningVi": "…", "audio": { … } } ] } ],
    "questions":  [ { "id": "n3l-task-0001-q1", "prompt": "…", "promptAudio": { … },
                      "options": [ { "id": "1", "text": "…", "translationVi": "…", "audio": { … }, "feedbackVi": "…" } ],
                      "correctOptionId": "2", "explanationVi": "…", "evidenceUtterances": [3, 4],
                      "skillTags": ["INFORMATION_RETENTION"] } ],
    "tags":   { "grammar": ["〜てもらう"], "vocabulary": ["資料"], "skills": ["INFORMATION_RETENTION"] },
    "review": { "status": "APPROVED", "reviewedBy": "…", "approvedAt": "2026-…" } } ]
}
```

- **ID ổn định**, có tiền tố `n3l-`. Không dùng lại ID của bài khác, vì tiến độ khóa theo ID. Đổi nội dung bài thì tăng `revision` (không tăng thì import báo cảnh báo `REVISION_NOT_INCREMENTED`).
- **Thứ tự lời thoại** trong mảng là chỉ số mà `evidenceUtterances` tham chiếu (0-based). Thứ tự cụm cũng vậy.
- **`contentHash` không nằm trong pack.json:** app tự tính (§5).
- **Quy tắc theo dạng đề** (số phương án, PRINTED/SPOKEN, số câu trong đề thật) nằm trong schema ở `$defs.questionType.x-n3sensei-rules`. `ListeningPackSchemaContractTest` (Kotlin) và `test_pack_schema.py` (Python) cùng kiểm enum, hằng số định dạng và bảng quy tắc với file này, nên hai phía không thể lệch nhau mà test vẫn xanh.
- **Đổi định dạng:** đổi tên field, thêm field bắt buộc hay thêm giá trị enum mà app cũ không hiểu thì phải tăng `formatVersion`. App từ chối version lạ bằng `UNSUPPORTED_FORMAT`.

**Import** ✅ (giai đoạn 4.2). `ListeningArchiveImporter` (JVM thuần) xử lý file gói, `AndroidListeningArchiveInstaller` mở nguồn, `ListeningPackImporter` ghi Room:

1. **Nguồn:**
   - **File người dùng chọn:** màn Nghe → "Gói bài nghe" → "Nhập gói từ tệp" (Storage Access Framework `OpenDocument`: chỉ đọc đúng file đã chọn, không cần quyền bộ nhớ).
   - **Gói đi kèm app:** `assets/listening-packs/*.n3lpack` (lưu không nén, `noCompress`). Bản debug có gói mẫu `sample-listening-mock-v1` (5 bài, audio mock, chưa duyệt). Bản release hiện chưa có gói nào; đặt gói production vào `src/main/assets/listening-packs/` là app hiện nút cài.
   - Fixture `listening-dev-fixture` (pack.json rời, chỉ debug) vẫn giữ cho các test giai đoạn 2.2.
2. **Giải nén an toàn** (`SafeZipExtractor`) vào `filesDir/listening/staging/<uuid>/`:
   - tên entry phải khớp danh sách đóng (`manifest.json`, `pack.json`, `audio/<tên>.<opus|ogg|m4a|mp3>`, `images/<tên>.<webp|png|jpg>`);
   - chặn `..`, đường dẫn tuyệt đối, `\`, `:`, `.` và thư mục lồng (`UNSAFE_PATH`); tệp khác bị từ chối (`UNEXPECTED_FILE`); tên lặp bị từ chối (`DUPLICATE_ENTRY`);
   - kiểm đường dẫn canonical nằm trong thư mục staging; tạo file mới, không ghi đè;
   - đếm byte thật đã ghi (không tin header zip): tối đa 64 MiB/file, 16 MiB/JSON, 512 MiB tổng, 4096 entry (`TOO_LARGE`, `TOO_MANY_FILES`).
3. **Manifest:**
   - `format`, `archiveVersion` (`UNSUPPORTED_ARCHIVE_VERSION`), `packFormatVersion` (`UNSUPPORTED_FORMAT`);
   - `production: false` (gói thử nghiệm) chỉ nhận ở bản debug (`TEST_PACK_REFUSED`);
   - mọi file liệt kê phải có, đúng kích thước và sha256 (`MISSING_FILE`, `SIZE_MISMATCH`, `CHECKSUM_MISMATCH`); file không liệt kê bị từ chối (`UNLISTED_FILE`).
4. **pack.json** ✅ (`ListeningPackParser` cho hình dạng, `ListeningPackValidator` cho quy tắc chéo):
   - id và contentVersion phải khớp manifest (`MANIFEST_PACK_MISMATCH`);
   - mỗi audio và hình ảnh được tham chiếu phải có trong gói, sha256 và bytes khớp pack.json (`AUDIO_NOT_IN_ARCHIVE`, `CHECKSUM_MISMATCH`);
   - audio tương thích (`ListeningMediaCheck`): chữ ký container; với Ogg Opus thì kiểm header OpusHead, số kênh, và thời lượng từ granule trang cuối so với `durationMs` (lệch tối đa 250 ms hoặc 2%) (`INCOMPATIBLE_AUDIO`); hình ảnh kiểm chữ ký (`INCOMPATIBLE_IMAGE`);
   - các quy tắc cũ: dạng đề, mốc thời gian, ID thuộc gói khác (`ID_OF_ANOTHER_PACK`), duyệt (`NOT_APPROVED`, `MISSING_APPROVAL`). **Gói production luôn bị yêu cầu mọi bài APPROVED**; gói thử nghiệm (chỉ debug) thì không.
5. **Version:** cùng version thì `UP_TO_DATE`, cũ hơn thì `OLDER_VERSION`; không ghi gì, staging bị xóa.
6. **Đổi thư mục:** staging được đổi tên (một lệnh rename nguyên tử, cùng file system) thành `filesDir/listening/packs/<packId>/<contentVersion>-<rand>/`.
7. **Ghi Room trong một transaction** (`ListeningDao.replacePack`) với `rootPath` là thư mục mới.
   - Lỗi: xóa thư mục mới; nội dung và file của version cũ không đổi.
   - Thành công: xóa thư mục version cũ.
   - Bảng người học không bị đụng tới, nên cập nhật gói không mất lịch sử luyện nghe. ID bài và câu hỏi ổn định giữ nguyên liên kết với lịch sử.
8. **Dọn dẹp:** trước mỗi lần import, xóa `staging/*` và thư mục `packs/*/*` không khớp `rootPath` nào (trường hợp app bị tắt giữa bước 6 và 7). Mỗi lần chỉ chạy một import (mutex).
9. **Giao diện:** tiến trình (đọc gói kèm %, kiểm tra checksum và audio, lưu vào máy); kết quả (đã cài N bài / đã có / máy có bản mới hơn / không cài được kèm tối đa 5 lỗi diễn giải bằng tiếng Việt). Trạng thái trống có nút nhập gói.
10. **Xóa gói** (`ListeningContentRepository.deletePack` ✅, nút trong Cài đặt chưa làm): xóa nội dung, tiến độ giữ lại. Thư mục audio được dọn ở lần import kế tiếp.

**Offline:** không bước nào dùng mạng. Đã chạy test instrumented và cài gói qua giao diện trên emulator ở chế độ máy bay (roadmap §0.8).

## 12. Luồng luyện nghe và lưu kết quả

```
ListeningHome ─chọn chế độ/dạng─► ListeningSessionPlanner (AdaptiveEngine + item states)
   ─► listening_sessions + listening_session_slots (queue đóng băng, request_id cho mỗi slot) ─► ListeningPractice
ListeningPractice (state machine theo slot):
   EXAM:   [phát câu hỏi trước nếu POINT/TASK] → phát bài → (SPOKEN: phát từng phương án) → chọn → chấm → giải thích + script + bằng chứng
   CHUNK:  phát từng cụm/câu → tự đánh giá "nghe rõ/chưa rõ" hoặc chọn nghĩa → mở dần script/furigana/dịch
   DICTATION: phát một câu (lặp được, đổi tốc độ) → gõ (kana hoặc kanji) → DictationScorer → diff, điểm 0..1
   QUICK_RESPONSE: phát câu nói + 3 phương án → đếm giờ (vd 6 s sau phương án cuối) → chọn → chấm + response_ms
   ─ mỗi câu trả lời: MỘT transaction Room: insert listening_attempts (request_id UNIQUE → bỏ qua nếu trùng)
                      + cập nhật listening_lesson_states (ListeningScheduler) + listening_skill_states (AdaptiveEngine)
                      + slot ANSWERED + bộ đếm phiên
   ─► hết slot: COMPLETED → ListeningResult (điểm theo dạng, thời gian, bài cần làm lại) → gợi ý phiên khắc phục
```

**Phiên luyện nghe (giai đoạn 5.1: dạng đề, chế độ EXAM theo bài):**
- State machine thuần Kotlin `domain/listening/session/ListeningSessionMachine`, mỗi slot đi qua `IDLE → PLAYING → ANSWERING → SUBMITTED → REVIEW`, hết slot thì `COMPLETED`:
  - hàm `reduce(state, event, now)` trả về state mới, các việc cần làm (phát, tạm dừng, lưu câu trả lời, nạp slot, kết thúc phiên) và cờ `rejected` nếu luật không cho phép sự kiện đó;
  - sự kiện sai thứ tự bị từ chối và không đổi state.
- **Hai điều kiện** `SessionConditions` (lưu trong `listening_sessions.options["conditions"]`):
  - **Luyện tập:** nghe lại không giới hạn, mọi tốc độ, tua, trả lời trước khi hết bài, xem lời thoại và phát từng câu/cụm. Lời thoại và gợi ý được ghi là trợ giúp;
  - **Như đề thi:** nghe đúng 1 lần ở 1.0x, không tua, không xem lời thoại, chỉ trả lời sau khi hết bài. Vẫn tạm dừng được, vì bị gián đoạn thì không tính là nghe thêm;
  - sau khi nộp (REVIEW), mọi trợ giúp đều mở và không ghi nhận thêm gì.
- **Ghi nhận theo câu trả lời** (`ListeningAssistance` trong `listening_attempts`):
  - số lần bắt đầu nghe bài (tiếp tục sau khi tạm dừng không tính là một lần mới);
  - tốc độ chậm nhất đã dùng khi nghe;
  - đã xem lời thoại hay chưa, số gợi ý;
  - thời gian trả lời: chỉ đếm khi đang ở ANSWERING **và màn hình đang ở foreground**, theo đồng hồ monotonic. Thời gian chạy nền và thời gian nghe lại đều không tính;
  - `startedAt` là giờ bắt đầu nghe slot.
- **Lưu và resume:**
  - phiên và slot nằm trong Room; câu trả lời ghi bằng `recordAttempt` với `request_id` cố định của slot, nên lưu lại nhiều lần cũng không thành hai bản ghi. Lưu lỗi thì giữ SUBMITTED và có nút thử lại;
  - rời màn hình hoặc đóng app: phiên vẫn ACTIVE, màn Nghe hiện thẻ "Phiên luyện nghe đang dở", mở lại từ slot PENDING đầu tiên;
  - process death khi đang ở màn session: `SavedStateHandle` giữ id phiên, pha, tiến độ slot (số lần nghe, tốc độ, trợ giúp, thời gian đã trả lời, phương án đã chọn) và vị trí audio. Player khôi phục ở trạng thái tạm dừng. Nếu đã nộp mà chưa lưu xong thì lưu lại;
  - slot có `content_hash` lệch hoặc bài không còn thì chuyển UNAVAILABLE và bị bỏ qua.
- **Chưa làm (ngoài phạm vi 5.1):** CHUNK, DICTATION, "Đề mô phỏng" 28 câu, cập nhật lesson/skill state (Adaptive Engine).

**5 dạng đề JLPT N3 (giai đoạn 5.2), một codebase:**
- `domain/listening/session/ListeningTypeSpec` mô tả từng dạng: số phương án, phương án in hay đọc, thứ tự phát, thời gian đọc, khoảng lặng giữa phương án, có tình huống hay không. Ví dụ: 課題理解 phát câu hỏi, hội thoại, câu hỏi; ポイント理解 có thêm 10 s đọc phương án; 概要理解 / 発話表現 / 即時応答 đọc phương án sau hội thoại.
- `ListeningPlaybackPlan.of(lesson)` dựng hàng đợi từ timestamp (khoảng lặng là `PlaybackItem.silence`, Media3 phát bằng `SilenceMediaSource`).
- `ListeningLessonCheck.problems` kiểm bài trước khi phát (thiếu câu hỏi, sai số phương án, thiếu audio chính, phương án đọc mà không có audio, 発話表現 thiếu tình huống). Bài lỗi hiện lý do và nút "Bỏ qua", không crash.
- `SessionSetup` (độ khó, chủ đề, số câu 5/10/20, điều kiện) chọn bài trên danh sách bài. Route thêm `difficulty`, `topic`, `count`.
- 発話表現 chỉ hiện ảnh có trong gói (đã qua kiểm định quyền); không có ảnh thì hiện mô tả tình huống bằng chữ.
- Như đề thi: phương án đọc chỉ hiện số, không hiện chữ; không có lời thoại, không có prompt trước khi nộp.

**Xem lại đáp án và tổng kết (giai đoạn 5.3), chỉ thuộc module Nghe:**
- `feature/listening/ListeningAnswerReview` dùng chung cho pha REVIEW trong phiên và màn `ListeningAnswerReviewRoute(requestId)`:
  - đúng/sai, đáp án đã chọn, đáp án đúng, giải thích đáp án đúng, giải thích từng phương án sai (thiếu giải thích thì nói rõ là chưa có, không tự sinh);
  - transcript tiếng Nhật, nhãn người nói, bản dịch bật/tắt, đánh dấu câu dẫn chứng;
  - nghe lại toàn bài (theo thứ tự của dạng đề), từng câu, từng cụm, "Luyện theo cụm" (mỗi cụm rồi một khoảng lặng để nhắc lại), đổi tốc độ;
  - từ vựng và ngữ pháp trọng tâm: tra bằng `ContentRepository` sẵn có, mở `VocabularyDetailRoute` / `GrammarDetailRoute`; từ chưa có thì lưu vào "Từ của tôi" qua `UserContentRepository.addWord`. Không tạo từ điển mới;
  - nếu bài đã đổi sau khi làm (`content_hash` khác) thì báo rõ.
- **Tự ghi nhận khó khăn** (`ListeningDifficultyReason`: không biết từ, ngữ pháp, nghe không ra âm, câu dài, quên thông tin, phương án gây nhiễu): lưu trong `listening_self_reports` theo `request_id`, ghi ngay mỗi lần chọn, thay cả tập. Đây là bằng chứng người học tự khai, không phải kết luận; giao diện ghi rõ điều đó và không có nhận định AI.
- **Thời gian luyện tập:** state machine cộng `activeMs` khi ở PLAYING hoặc ANSWERING và app ở foreground, lưu vào `listening_attempts.active_ms`. Câu trả lời cũ không có giá trị thì dùng thời gian trả lời.
- **Tổng kết phiên** `ListeningSessionSummaryRoute(sessionId)`, mở sau câu cuối: `ListeningSessionSummary.of` tính accuracy lần đầu (chỉ các câu có `attemptNumber == 1`), accuracy cả phiên, số câu hoàn thành/bỏ qua/không dùng được, trợ giúp (lời thoại, nghe lại, nghe chậm, gợi ý), thời gian luyện tập, số lần chọn từng khó khăn; mỗi câu mở được màn xem lại.
- Không có Sổ lỗi sai hay Phân tích JLPT cũ; dữ liệu review không dùng ngoài module Nghe.

**DictationScorer** (thuần Kotlin, không cần thư viện):
- Chuẩn hóa: NFKC; katakana sang hiragana; bỏ dấu câu và khoảng trắng; giữ `ー`.
- Nếu câu gõ phần lớn là kana thì so với `reading`, nếu có kanji thì so với `text`. Lấy kết quả tốt hơn.
- Điểm = 1 − khoảng cách Levenshtein chuẩn hóa. Diff theo ký tự để tô màu chỗ sai.

**Chunk Listening (giai đoạn 6.1):**
- **Nội dung:** trường tùy chọn `chunkDrills` của bài trong `pack.json` (schema `chunkDrill`, `drillQuestion`, `clauseRelation`). Một drill gồm câu (`utteranceIndex`, đã chia cụm có timestamp), các đoạn cụm để ghép (`groups`, bỏ trống = từng cặp kề nhau), quan hệ giữa các cụm (`relations`: loại + giải thích tiếng Việt), câu hỏi ý nghĩa (`check`) và câu mới cùng cấu trúc (`transfer`: một utterance có audio của bài cùng gói, kèm câu hỏi). Pipeline sao chép nguyên bài nên trường này đi theo. Room lưu dưới dạng JSON ở cột `listening_lessons.chunk_drills_json` (v24). Hash nội dung chỉ tính drill khi bài có drill, nên bài cũ giữ nguyên hash.
- **Kiểm tra:** `ListeningPackValidator` (lỗi khi nhập gói) và `ChunkDrillPlan.of` (khi mở bài): cụm phải nằm theo thứ tự trong chữ của câu và trong audio của câu, không chồng nhau, có audio. Thiếu những điều đó thì bài "không dùng được", không crash. Phần tùy chọn lỗi (ghép, quan hệ, câu hỏi, câu mới) thì bị bỏ ra. `ChunkMap` ánh xạ cụm sang chữ và timestamp, ghép đoạn cụm thành một clip, và tìm cụm đang phát để tô sáng.
- **5 bước** (`ChunkDrillMachine`, thuần Kotlin): nghe từng cụm → ghép cụm → cả câu chậm hơn (tùy chọn, gợi ý khi có cụm "Chưa chắc") → cả câu 1.0x rồi câu hỏi ý nghĩa (hoặc tự đánh giá) → câu mới và câu hỏi. Nghe trước: chưa nghe thì không đánh giá, không trả lời, không mở chữ hay nghĩa. Câu mới giữ ẩn chữ và nghĩa đến khi trả lời. Hai công tắc "Hiện chữ" và "Nghĩa tiếng Việt" tắt sẵn; bật thì chỉ hiện sau khi đã nghe và được ghi là trợ giúp của phần đó.
- **Lưu:** mỗi phần xong là một `ListeningAttempt` mode `CHUNK` (`ChunkListeningRecords`), câu hỏi id `chunk:<drill>:<phần>`, câu mới thêm `:<bài>#<câu>`. Ghi số lần nghe, tốc độ chậm nhất, chữ/nghĩa đã xem, tự đánh giá (correct = null, score 1/0) hoặc đúng/sai. `request_id = <lượt>:<phần>` nên lưu lại không trùng; lưu lỗi thì giữ để thử lại. Lượt đang làm giữ qua process death.
- **Không tăng năng lực vì nhớ bài:** `ChunkListeningEvidence` chỉ tính câu mới trả lời lần đầu, không trợ giúp, và câu đó chưa từng gặp (dù qua drill khác) hay chưa từng là câu được luyện. Tự đánh giá cụm và câu hỏi của chính câu đã luyện không bao giờ được tính. Lượt luyện lại vẫn được lưu nhưng không tính thêm. Kết quả bài thi (`resultSummary`) chỉ đếm mode `EXAM`.
- **Giao diện:** mục "Luyện nghe theo cụm" trên màn Nghe (bấm được khi có drill, kèm số liệu), danh sách drill (không hiện chữ của câu), màn bài luyện 5 bước, tổng kết lượt và phần xem lại (phát tự do từng cụm, đoạn ghép, cả câu; không ghi gì).

**Dictation — nghe chép chính tả (giai đoạn 6.2):**
- **Nội dung:** trường tùy chọn `dictations` của bài (schema `dictation`). Mỗi mục là một câu có audio (`utteranceIndex`), các từ của câu kèm cách đọc kana (`reading`) và cách viết khác đã kiểm định (`variants`), từ đồng âm khác nghĩa (`homophones`, không bao giờ được chấp nhận, chỉ để giải thích), câu tương tự để luyện lại (`similarId`, cùng bài hoặc `similarLessonId` cùng gói) và điểm cần nghe (`focusVi`). Cách đọc trong furigana `{漢字|かんじ}` của câu cũng được tính là đã kiểm định. Room lưu ở cột `listening_lessons.dictations_json` (v25). Hash nội dung chỉ tính khi bài có mục.
- **Chuẩn hóa** (`JapaneseText`): NFKC (toàn/nửa độ rộng, ｶﾞ → ガ), bỏ khoảng trắng và dấu câu, gạch ngang sau kana thành ー. Không gộp kana/kanji, hiragana/katakana hay từ đồng âm ở bước này.
- **So sánh** (`DictationTarget`, `DictationAligner`): câu được chia thành đơn vị (một ký tự, hoặc một từ với mọi cách viết hợp lệ); edit distance mức ký tự giữa câu trả lời và đường đi tốt nhất trong "lưới" cách viết, nên mỗi từ có thể viết kanji hoặc kana độc lập. Không dùng tokenizer hay từ điển (không có công cụ tách từ tiếng Nhật offline phù hợp trong app), không gọi LLM.
- **Phân loại lỗi có bằng chứng** (`DictationChecker`): từng đoạn khác biệt được xét theo thứ tự: cách viết (hiragana/katakana, わ/は, じ/ぢ, ー/nguyên âm, từ đồng âm có trong danh sách) → rút gọn (てる/ている, って/と…) → trợ từ (sau danh từ) → âm (đục/trong, kana nhỏ, っ, trường âm) → bỏ sót / thêm → dạng chia (cùng gốc kanji hoặc katakana, đuôi chia khác) → UNKNOWN (kèm lý do: kana chưa kiểm định, kanji khác). Hai lỗi sát nhau được tách theo từ nếu mỗi phần đều có bằng chứng. Mỗi lỗi có nguồn: nghe / viết / chưa rõ.
- **Điểm:** `listeningAccuracy` (lỗi viết không trừ) và `accuracy` (mọi lỗi), theo số ký tự của phía dài hơn mỗi lỗi.
- **Luồng** (`DictationMachine`): chọn Luyện tập (không giới hạn, nghe chậm được) hoặc Kiểm tra (tối đa 3 lần, 1.0x) trước lần nghe đầu → nghe → gõ → gửi (so sánh, tô màu đúng/thiếu/sai/thừa/sai cách viết, giải thích từng lỗi) → câu tương tự → tổng kết. Không hiện lời thoại trước khi gửi; nghe lại sau khi gửi không tính.
- **Lưu:** attempt mode `DICTATION` (`questionId = dictation:<mục>`, `typedText`, `score = accuracy`, `correct` = không có lỗi) và một dòng `listening_dictation_results` (điểm, số ký tự, lỗi kèm bằng chứng dạng JSON) trong CÙNG transaction; `request_id = <lượt>:<main|similar>` nên lưu lại không trùng. Thống kê chỉ lấy lần đầu làm mỗi câu, để viết lại câu đã xem đáp án không làm tăng điểm.
- **Giao diện:** mục "Nghe chép chính tả" trên màn Nghe (bấm được khi có mục), danh sách (không hiện chữ của câu), màn luyện.

**Quick Response Training — phản xạ tức thời (giai đoạn 6.3):**
- **Khác luyện theo dạng đề:** mục 即時応答 trong "Dạng đề JLPT" vẫn là phiên EXAM với điều kiện đề thi. Phản xạ tức thời là phiên riêng (`listening_sessions.mode = QUICK_RESPONSE`), ngắn 5/10/20 câu, có chế độ và đo thời gian đáp. Phiên mở được tách theo chế độ: bắt đầu phiên phản xạ không kết thúc phiên đề thi đang dở (`openSession(mode)`, `abandonOpenSessions(now, mode)`).
- **Nội dung:** tái dùng bài QUICK_RESPONSE. Nhãn tùy chọn `tags.functions` (REQUEST, PERMISSION, REFUSAL, AGREEMENT, SUGGESTION, CLARIFICATION, HONORIFIC, WORK, DAILY_LIFE), chỉ cho bài QUICK_RESPONSE, lưu ở `listening_lesson_tags` với kind FUNCTION (không cần migration). Hash nội dung chỉ tính khi có nhãn.
- **Chế độ** (`QuickResponseMode`, là bộ `ListeningSessionRules` cho session engine chung):
  - Cơ bản: nghe lại không giới hạn, nghe chậm, phương án hiện bằng chữ, chọn rồi xác nhận, không đếm giờ;
  - Tiêu chuẩn: 1.0x, tối đa 2 lần nghe, phương án chỉ nghe, chạm là trả lời, ghi thời gian nhưng không giới hạn;
  - Thử thách: 1 lần nghe, 1.0x, giới hạn `4 s + 1 s × độ khó` (5–9 giây). Hết giờ (`SessionEvent.TimeUp`) lưu là không trả lời, sai.
- **Thời gian đáp:** tính từ lúc phương án cuối phát xong (hàng đợi audio kết thúc ở phương án cuối), chỉ thời gian ở foreground. Nút tạm dừng và app vào nền đều dừng audio và đồng hồ. Ở chế độ Thử thách, phương án bị ẩn khi tạm dừng. Nghe lại giữ phần thời gian đã tính.
- **Chọn câu** (`QuickResponsePlanner`): câu chưa luyện trước, rồi câu lần trước sai, rồi câu luyện ít nhất. Lọc theo tình huống nếu chọn, rồi xếp xen kẽ để hai câu liền nhau khác tình huống. Không đủ câu thì phiên ngắn hơn và màn hình báo rõ.
- **Lưu:** attempt mode QUICK_RESPONSE (`selectedOptionId` null nghĩa là hết giờ, `responseTimeMs`, `score`) với request id cố định theo slot. Chế độ nằm trong `options` của phiên. Khôi phục sau process death từ SavedStateHandle (pha, thời gian đã tính, trạng thái tạm dừng).
- **Phân tích** (`QuickResponseStats`): độ chính xác và trung vị thời gian theo độ khó, tình huống, chế độ. Thời gian chỉ lấy **câu đúng** ở chế độ có đo giờ. Câu sai nhanh dưới 1,5 giây được báo riêng, không bao giờ được thưởng. Nhận xét phản xạ xét độ chính xác trước (dưới 60% thì "ưu tiên hiểu đúng"), cần ít nhất 5 câu đúng có đo giờ; "phản xạ tốt" chỉ khi đúng từ 80% và trung vị ≤ 3 giây.

## 13. Adaptive Learning Engine

Toàn bộ nằm trong `domain/listening`, thuần Kotlin và tất định: `Random` có seed theo session ID để test được.

**Đã làm — Skill Tracking Engine (giai đoạn 7.1, `domain/listening/skill`).** Mục 1–2 bên dưới là kế hoạch Elo ban đầu; bản đã làm dùng EMA (dễ giải thích hơn). Elo/IRT hoặc BKT có thể thay sau bằng một `SkillModel` khác.
- **Tách lớp:**
  - `SkillEvidenceBuilder`: dựng bằng chứng từ attempt + bài;
  - `SkillWeights`, `SkillScoring`: trọng số kỹ năng và điểm quan sát;
  - `SkillModel` (bản đầu `EmaSkillModel`, phiên bản `ema-1`);
  - `SkillTrackingEngine`: phát lại toàn bộ lịch sử;
  - `ListeningSkillTracker`: đọc repository, tính lại khi cần, lưu cache.
  
  Thuật toán không phụ thuộc UI hay Room.
- **Trọng số kỹ năng:** không coi mọi skill tag như nhau.
  - kỹ năng chính của dạng đề (課題理解 → ghi nhớ thông tin, ポイント理解 → hiểu câu dài, 概要理解 → ý chính, 発話表現/即時応答 → phản hồi hội thoại; tốc độ xử lý với 即時応答 có đo giờ): 1.0;
  - kỹ năng câu hỏi có gắn tag: 0.6;
  - kỹ năng chỉ bài có tag: 0.3;
  - kỹ năng không có tag: không cập nhật.
  
  Chế độ khác nhân thêm: Dictation ×0.6 (chỉ từ vựng, ngữ pháp, khẩu ngữ rút gọn; dùng độ chính xác *nghe*), Chunk ×0.4 (chỉ khi có đúng/sai, bỏ tự chấm).
- **Điểm quan sát (0..1), từng bước được ghi lại (`ScoreStep`):**
  - kết quả theo độ khó: đúng 0.70 (độ khó 1) → 1.00 (độ khó 5); sai 0.00 → 0.30;
  - trừ khi dễ hơn điều kiện thi: −0.10 mỗi lần nghe thêm (tối đa −0.30), −0.15 khi nghe chậm, −0.40 khi xem lời thoại, −0.15 mỗi gợi ý (tối đa −0.30). Không bao giờ thấp hơn giá trị "sai";
  - riêng tốc độ xử lý khi thời gian có nghĩa: đúng ≤ 3 giây +0.05, > 6 giây −0.10; hết giờ tính là sai; sai thì không cộng gì dù nhanh.
- **Cập nhật:** `new = (1 − α)·old + α·score`, với `α = trọng số × max(1 / (bằng chứng + 2), 0.1)`.
  - Prior 0.6, nặng bằng 2 quan sát: người mới không bị coi là yếu, và vài câu đầu không đẩy điểm về 0 hay 1.
  - `trọng số = trọng số kỹ năng × hệ số làm lại`. Hệ số làm lại tính theo cùng bài và câu, kể cả khác chế độ: 1 → 0.5 → 0.25.
- **Độc lập và có trợ giúp:** câu có xem lời thoại hoặc dùng gợi ý không đổi mastery, chỉ vào phần "có trợ giúp" (số câu, kết quả trung bình). Nghe lại hoặc nghe chậm vẫn tính là độc lập nhưng được ít điểm hơn.
- **Hồ sơ mỗi kỹ năng (`SkillState`):** mastery, bằng chứng (tổng trọng số), số quan sát, độ chính xác lần đầu, 10 điểm gần nhất, phân bố độ khó, lần luyện cuối, thành tích có trợ giúp.
- **Hiển thị:** không hiện phần trăm. Mức độ hiển thị theo `MasteryBand` (Chưa đủ dữ liệu / Mới bắt đầu / Đang phát triển / Khá / Vững), kèm độ mạnh bằng chứng. Dưới 1 đơn vị bằng chứng là "chưa có"; từ 1 đến dưới 3 là "ít", vẫn hiện "Chưa đủ dữ liệu".
- **Lưu:** `listening_skill_profiles` và `listening_skill_history` (diễn biến điểm, mỗi câu mỗi kỹ năng một dòng) là cache của `listening_attempts` bất biến.
  - Tính lại khi số attempt hoặc phiên bản model đổi, rồi ghi đè cả cache trong một transaction.
  - Bảng `listening_skill_states` cũ (logit, chưa dùng) được giữ nguyên.
- **Giới hạn:** chưa hiệu chỉnh bằng dữ liệu thật. Bài đã bị gỡ khỏi máy thì bỏ qua (không biết kỹ năng và độ khó).

**Đã làm — Error Diagnosis Engine (giai đoạn 7.2, `domain/listening/diagnosis`).** Tìm nguyên nhân *có khả năng* gây lỗi nghe. Kết quả chỉ là giả thuyết, không phải kết luận. Trên giao diện gọi là "Phân tích nguyên nhân lỗi nghe" và tránh từ ngữ kiểu y khoa.
- **9 giả thuyết (`ListeningHypothesis`):** thiếu từ vựng, thiếu ngữ pháp, khó nhận diện âm thanh, tốc độ xử lý, câu dài, ghi nhớ, ý chính, phản xạ hội thoại, cách nói rút gọn.
- **Luật (`DiagnosisRules`):** chỉ đọc lần làm đầu tiên của mỗi mục (làm lại sau khi xem giải thích là trí nhớ); bỏ qua bài đã gỡ khỏi máy. Mỗi luật sinh `DiagnosisSignal` (giả thuyết, loại, ủng hộ hay ngược lại, trọng số 0..1):
  - xem lời thoại mà vẫn sai hoặc chưa hiểu → từ vựng/ngữ pháp (chia 0,5/0,5; nghiêng 0,8/0,2 khi câu chỉ gắn một trong hai tag); xem lời thoại và còn cần nghĩa tiếng Việt → như trên;
  - xem lời thoại thì đúng → ủng hộ âm thanh, ngược lại từ vựng/ngữ pháp; nghe rõ cụm ngắn ở 1.0x không trợ giúp → ngược lại âm thanh (0,5) và từ vựng/ngữ pháp (0,3);
  - Dictation lần đầu: lỗi nghe (sót, thêm, trợ từ, âm) → âm thanh (0,4 mỗi lỗi, tối đa 1); nghe ≥ 90 % không lỗi nghe → ngược lại; lỗi chia → ngữ pháp 0,5; lỗi rút gọn → rút gọn 1;
  - Chunk: mọi cụm hiểu, cả câu không (không trợ giúp) → câu dài; cả câu hiểu → ngược lại; cụm cũng không hiểu → không kết luận gì về câu dài;
  - **So sánh giữa các bài khác nhau** (tốc độ: tự nhiên vs chậm, trong cùng loại bài; ghi nhớ: 課題理解 vs dạng khác; ý chính: 概要理解 vs ポイント・課題理解; rút gọn: câu gắn tag vs câu chuẩn). Chỉ so khi mỗi nhóm ≥ 3 câu, nhóm so sánh đúng ≥ 60 % và không dễ hơn quá 1 bậc. Chênh ≥ 15 điểm: câu sai ở nhóm xét ủng hộ, câu đúng ngược lại; chênh ít hơn: mỗi câu là "tương đương" (ngược lại, 0,5);
  - Phản xạ: chỉ khi trả lời không giờ phần lớn đúng (≥ 3 câu, ≥ 60 %). Có giờ: sai hoặc hết giờ ủng hộ, đúng ≤ 3 giây ngược lại; đúng chậm hơn 6 giây ủng hộ 0,5;
  - Self-report (lý do tự chọn): 0,7 khi câu sai, 0,35 khi đúng; "bị đánh lừa" không gắn với giả thuyết nào.
- **Trạng thái (`ListeningDiagnosisEngine.assess`):** bằng chứng cũ hơn 60 ngày (so với câu trả lời mới nhất) chỉ tính một nửa.
  - Dưới 4 câu liên quan → chưa đủ dữ liệu.
  - r = ủng hộ / (ủng hộ + ngược lại): r < 0,35 → chưa thấy dấu hiệu; r < 0,55 → chưa rõ.
  - Ủng hộ từ < 2 câu, < 2 bài hoặc tổng < 1,5 → chưa đủ dữ liệu (không bao giờ từ một câu sai).
  - Còn lại là giả thuyết với mức tin cậy: cao (ủng hộ ≥ 5, ≥ 4 bài, r ≥ 0,7, ≥ 2 loại bằng chứng); vừa (≥ 3, ≥ 3 bài, r ≥ 0,6); còn lại thấp. Nếu chỉ có lý do tự chọn thì luôn ở mức thấp.
- **Bài kiểm tra giả thuyết (`DiagnosticExercisePlanner`):** tối đa 3 mục cùng loại với bằng chứng, chưa làm ở chế độ đó, không thuộc các bài đã dùng làm bằng chứng, mỗi bài một mục, ưu tiên chủ đề khác nhau và độ khó gần với bằng chứng.
  - Từ vựng, ngữ pháp, câu dài → Chunk drill; âm thanh, rút gọn → Dictation (rút gọn thêm bài gắn tag ở chế độ thi);
  - tốc độ, ghi nhớ, ý chính → một bài ở điều kiện thi; phản xạ → Phản xạ tức thời chế độ Thử thách.
  - Kết quả của các bài này là câu trả lời bình thường, nên tự đưa vào lần phân tích sau.
- **Lưu:** `listening_diagnoses` (Room v27; mỗi giả thuyết một dòng: trạng thái, mức tin cậy, số quan sát, bằng chứng hai chiều, so sánh, bài kiểm tra) là cache.
  - Tính lại khi số câu trả lời, self-report, bài đã cài hoặc phiên bản engine (`rules-1`) đổi.
  - Dòng không đọc được (enum lạ, JSON hỏng) thì tính lại.
- **Màn hình** `ListeningDiagnosisScreen` (mở từ màn Nghe): giả thuyết có bằng chứng lên trước; mỗi thẻ có trạng thái, số câu, so sánh, dấu hiệu hai chiều, cần thêm gì khi thiếu dữ liệu, nút mở bài kiểm tra. Không hiện phần trăm.

**Đã làm — Adaptive Recommendation Engine (giai đoạn 7.3, `domain/listening/recommend`).** Chọn bài tiếp theo và lập "AI đề xuất hôm nay". Toàn bộ là luật tất định chạy trên máy: cùng đầu vào cho cùng kế hoạch.
- **Đầu vào (`RecommendationInput`):**
  - hồ sơ kỹ năng (mastery, độ mạnh bằng chứng, lần luyện cuối) và báo cáo phân tích lỗi;
  - các bài đã cài, lịch sử câu trả lời (bài đã làm, độ khó, thời điểm);
  - thời lượng (5/10/15/20/30 phút) và chủ đề yêu thích, lưu trong `UserPreferences.listeningPlan`.
- **Ứng viên:** mỗi bài (trừ 即時応答), mỗi Chunk drill, mỗi dòng Dictation, và phiên Phản xạ tức thời (Tiêu chuẩn / Thử thách, 5 câu).
  - Độ liên quan tới từng kỹ năng lấy từ `SkillWeights`, chuẩn hóa về 0..1.
  - Thời lượng ước tính: bài = 2 × độ dài + 45 giây mỗi câu hỏi; Chunk 4 phút, Dictation 2 phút, phiên phản xạ 3 phút.
- **Điểm ưu tiên** = weakness·0,35 + review·0,15 + uncertainty·0,20 + relevance·0,30 − repetition·0,40 − difficultyMismatch·0,30. Mỗi thành phần ở 0..1; trọng số và ngưỡng nằm trong `RecommendationConfig` (phiên bản `rec-1`).
  - weakness = (0,8 − mastery) / 0,5, chỉ với kỹ năng đã đủ bằng chứng.
  - review = số ngày chưa luyện / 14.
  - uncertainty = 1 − bằng chứng / 8.
  - relevance: giả thuyết có bằng chứng (thấp 0,4 / vừa 0,7 / cao 1) hoặc kỹ năng yếu. Đúng loại bài mà giả thuyết cần thì tính đủ, khác loại tính ×0,75. Bài thuộc chủ đề yêu thích được cộng 0,25.
  - repetition: làm trong 24 giờ = 1; sau đó giảm liên tục, tuyến tính từng đoạn qua các mốc 24 giờ → 0,8; 3 ngày → 0,6; 7 ngày → 0,4; 14 ngày trở lên → 0,25 (`REPETITION_DECAY`); mới gặp bài ở dạng khác = 0,1; chưa từng gặp = 0. Bản đầu dùng bậc thang, nên hai ngày liền nhau thường cho cùng điểm và cùng bài (lỗi tìm thấy khi QA, xem LISTENING_TEST_REPORT).
  - difficultyMismatch = |độ khó − mức| / 4. Mức là trung vị độ khó của 10 câu làm lần đầu gần nhất, +1 nếu đúng ≥ 80 %, −1 nếu đúng < 50 %; chưa có dữ liệu thì bắt đầu ở 2. Với kỹ năng đang ở mức "mới bắt đầu" thì hạ thêm 1 bậc.
- **Kế hoạch ngày (`DailyListeningPlan`), theo thứ tự:**
  1. **Kiểm tra:** bài kiểm tra cho giả thuyết mức thấp/vừa hoặc "chưa rõ". Nếu không có thì là exploration: kỹ năng ít bằng chứng nhất mà có bài luyện được nó.
  2. **Trọng tâm:** mục đầu tiên luôn luyện kỹ năng trọng tâm (kỹ năng yếu nhất có bằng chứng) nếu có bất kỳ mục nào luyện được nó, kể cả bài đã gặp; các mục trọng tâm sau lấy theo điểm ưu tiên. Trước đây Dictation mới của kỹ năng khác có thể vượt điểm bài cũ của kỹ năng yếu nhất, nên kỹ năng yếu nhất không được luyện.
  3. **Củng cố:** bài làm sai từ ít nhất 1 ngày trước, luyện lại ở dạng khác (Chunk, rồi Dictation, rồi làm lại bài); nếu không có thì bài dễ hơn một bậc cho kỹ năng trọng tâm.
  4. **Nội dung mới:** bài chưa gặp có chung điểm ngữ pháp (`grammarTags`) với bài vừa luyện, nghe như thi, để kiểm tra khả năng chuyển giao.
  
  Phần thời gian còn lại được lấp bằng các bài trọng tâm tiếp theo. Tổng thời lượng không vượt quá thời lượng đã chọn (trừ khi chỉ có một bài). Trong một kế hoạch, mỗi bài chỉ xuất hiện một lần.
- **Lý do đề xuất (`Reason`)**: lý do "kỹ năng cần cải thiện" chỉ hiện khi kỹ năng đang ở mức Mới bắt đầu hoặc Đang phát triển (`Context.isWeak`); kỹ năng Khá/Vững không bị gọi là yếu. Các lý do được hiển thị bằng câu dễ hiểu, ví dụ: kỹ năng cần cải thiện, bao nhiêu ngày chưa luyện, chưa đủ dữ liệu, kiểm tra giả thuyết, bài chưa gặp, độ khó vừa, ôn bài sai, cùng cấu trúc, chủ đề yêu thích, bài thay thế.
- **Thiếu bài:** khi không có bài phù hợp, kế hoạch chọn bài gần nhất (đánh dấu là bài thay thế) và ghi lại `ContentGap`. Các trường hợp được ghi: không có bài mới ở mức của người học, không có bài nào luyện kỹ năng đó, không có bài kiểm tra cho giả thuyết, không có bài cùng cấu trúc.
  - `ContentGapReport` gộp các gap của 30 ngày thành JSON (`format: n3sensei-listening-content-gaps`).
  - Xuất từ màn Hồ sơ kỹ năng ra `Android/data/<app>/files/reports/listening-content-gaps.json`. Báo cáo chỉ chứa số ngày và ngày gặp, không có dữ liệu cá nhân.
- **Lưu và cập nhật (`ListeningPlanService`):** `listening_daily_plans` (Room v28) lưu mỗi ngày một kế hoạch.
  - Một mục được tính là xong khi có câu trả lời cho đúng nội dung đó sau thời điểm lập kế hoạch.
  - Khi có câu trả lời mới (màn Nghe tự tải lại), khi đổi thời lượng hoặc khi bấm "Đề xuất lại": giữ các mục đã xong, chọn lại phần còn lại bằng hồ sơ và phân tích mới.
  - Kế hoạch đã lưu cũng được lập lại khi kho bài đổi: kế hoạch rỗng trong khi nay đã có bài (mở màn Nghe trước khi cài gói), hoặc kế hoạch trỏ tới bài không còn trên máy. Không cần migration.
  - Bài đầy đủ được giữ trong bộ nhớ của service, chỉ đọc lại bài có `contentHash` đổi (một truy vấn lấy hash thay cho N lần đọc bài). Đo A/B trên emulator: lập kế hoạch mới 62,5 → 45,3 ms (trung vị, 15 bài, 2.000 câu trả lời).
  - Ô "Luyện nghe cá nhân hóa" ở mục chế độ mở mục kế tiếp của kế hoạch ("Còn N bài hôm nay" / "Đã xong hôm nay" / "Cần có bài nghe").
- **Mở bài:** "Kiểm tra" và "Nội dung mới" mở ở điều kiện thi; "Trọng tâm" và "Củng cố" mở ở chế độ luyện tập. Chunk, Dictation và Phản xạ mở màn của chúng.
- **Màn Hồ sơ kỹ năng nghe** (`ListeningSkillProfileScreen`): mỗi kỹ năng hiện mức độ, độ mạnh bằng chứng, số câu lần đầu đúng, phân bố độ khó, lần luyện cuối, số câu có trợ giúp, đường diễn biến ước lượng và bảng tiến bộ theo tuần (`SkillProgress`). Chỉ dùng dữ liệu đã lưu; kỹ năng chưa có câu trả lời thì nói rõ.

1. **Năng lực theo kỹ năng** (kế hoạch ban đầu, Elo / Rasch 1 tham số):
   - kỹ năng gồm 5 dạng đề và các skill tag;
   - mỗi kỹ năng có `θ` (bắt đầu 0) trong `listening_skill_states`;
   - độ khó bài `b` lấy từ `difficulty` 1..5, ánh xạ sang {-1, -0.5, 0, 0.5, 1};
   - tốc độ phát chỉnh `b`: 0.85x → -0.3, 1.1x → +0.2;
   - xác suất đúng `P = σ(θ_type·w + mean(θ_tags)·(1−w) − b)` với `w = 0.6`.
2. **Cập nhật sau mỗi câu:**
   - với từng kỹ năng liên quan: `θ ← θ + K(n)·(s − P)`, trong đó `s` là điểm 0..1, `K(n) = max(0.08, 0.4/√(n+1))`;
   - đúng nhưng nghe lại ≥ 2 lần hoặc đã mở script thì `s` bị giảm (ví dụ 0.7);
   - `listening_skill_states` chỉ là bộ đệm: có thể tính lại từ `listening_attempts` khi đổi công thức.
3. **Lịch ôn theo bài** (`ListeningScheduler`, như `ContrastScheduler`):
   - kết quả được ánh xạ sang `ReviewRating`: sai → AGAIN; đúng nhưng nghe lại nhiều hoặc chậm → HARD; đúng → GOOD; đúng ngay lần nghe đầu và nhanh → EASY;
   - `SpacedRepetitionScheduler.nextStep` chạy trên ladder riêng (ví dụ 1d, 3d, 7d, 14d, 30d);
   - lưu theo cặp (bài, chế độ).
4. **Chọn bài cho phiên** (`ListeningSessionPlanner`, mặc định 10 slot):
   - bài đến hạn chiếm tối đa 40%;
   - phần còn lại là bài của kỹ năng yếu nhất có `P` trong khoảng 0.6–0.85 (mục tiêu 0.75, "khó vừa đủ"), ưu tiên bài chưa làm;
   - lấp chỗ trống theo trọng số dạng đề N3;
   - ràng buộc: không lặp bài, không hai bài liền cùng chủ đề, giới hạn số bài mới mỗi ngày (cài đặt).
5. **Chuỗi khắc phục:** bài làm sai ở EXAM thì phiên sau xếp CHUNK trên các câu bằng chứng, rồi DICTATION câu bằng chứng, rồi làm lại EXAM khi đến hạn.
6. **Phân tích năng lực** (`ListeningInsightsScreen`):
   - độ chính xác và `θ` theo 5 dạng đề;
   - xu hướng 30 ngày;
   - số lần nghe lại trung bình;
   - thời gian phản hồi ở Quick Response;
   - điểm Dictation;
   - top tag yếu kèm nút "Luyện tag này".

   Tất cả ghi rõ là **ước lượng luyện tập, không phải dự đoán điểm JLPT**.

## 14. Gỡ 5 chức năng cũ

Chi tiết file ở APP_AUDIT §5. Thứ tự và cách làm ở LISTENING_ROADMAP M1–M2. Nguyên tắc:

**Học (Thi thử, Sổ lỗi, Phân tích)**
- Xóa `feature/exam`, `domain/exam`, `domain/mistakes`, `domain/dashboard`, `OfflineExamRepository`, `OfflineErrorRepository`, interface tương ứng, route và mục `AppScreen`.
- `StudyLevelViewModel` bỏ `examLevels`. `ReviewViewModel` và `ReviewScreen` bỏ thẻ lỗi. `StatsScreen` bỏ nút Phân tích JLPT. `ErrorReviewReminder` bị bỏ khỏi `ReminderRunner`, và bỏ công tắc trong Cài đặt nhắc học.
- **Giữ** các lớp `@Entity` exam_* và error_* trong `N3Database`, tại chỗ (`ExamEntities.kt`), kèm chú thích đầu file "bảng giữ lại, không còn dùng". Mục đích: schema vẫn khai báo đủ bảng, cài mới vẫn có cùng cấu trúc, và có thể xuất hoặc dọn sau này. Bỏ `ExamDao`, `ErrorDao` và mọi truy vấn. *(Đã làm ở giai đoạn 1.1, 2026-12-10.)*

**Cài đặt (Đồng bộ, JLPT AI Review)**
- Xóa `data/sync/{AndroidSyncClient, SyncWorker, ReviewEventUploader, ProgressSnapshotUploader, SessionSyncer, QrPairingPayload}`, `SyncRepository`, `AndroidSyncViewModel`, `JlptWebSyncSection`, `JlptAiReviewSection`, `JlptSyncModels`, các DAO đồng bộ và dependency code scanner.
- **Giữ và sửa:**
  - `SessionContinuityDao`: chỉ còn truy vấn slot, resume, bộ đếm;
  - `ContentPins`;
  - `OfflineReviewSessionRepository`: phiên mới luôn `LOCAL_ONLY`, `changeStatus` không ghi outbox;
  - `ReviewSessionViewModel`: bỏ `refreshRemote`.
- Entity `synced_*` và `sync_*` giữ như legacy.
- **Dọn khi nâng cấp** (ở `N3SenseiApplication`, mỗi lần khởi động, có test): `LegacySyncCleanup` hủy `WorkManager` unique work `jlpt-web-sync`. SharedPreferences `android_sync` và alias Keystore `n3_sensei_sync_device_token` được giữ nguyên cho tới khi chủ dự án cho phép xóa (credential thiết bị). *(Đã làm ở giai đoạn 1.2, 2026-12-10.)*

  Việc thu hồi thiết bị trên Web do chủ backend tự làm; app không gọi mạng nữa.
- Quyền `INTERNET` và `ACCESS_NETWORK_STATE` giữ lại cho ML Kit Dịch nhanh.

**Deep link `n3sensei://error-review`** trong notification cũ: NavHost không còn khai báo deep link này nên app mở Trang chủ. Có test cho trường hợp này.

## 15. Dependency

| Thay đổi | Dependency | Lý do |
|---|---|---|
| **Thêm (app)** | `androidx.media3:media3-exoplayer` 1.11.1 (giai đoạn 5.1) | Trình phát (§8) |
| **Bỏ (app)** | `com.google.android.gms:play-services-code-scanner` | Chỉ dùng cho ghép nối QR |
| Giữ | `mlkit-translate`, `kotlinx-coroutines-play-services`, WorkManager, Glance | Dịch nhanh, nhắc học, widget |
| Không thêm | Paging, thư viện tách từ trên Android, SDK TTS hay LLM trong app | Nội dung tính sẵn ở pipeline; danh sách bài nhỏ |
| **Pipeline** (`tools/content/listening/requirements.txt`) | `anthropic`, `pydantic`, `PyYAML`, một bộ tách từ tiếng Nhật (`SudachiPy` hoặc `fugashi` + `unidic-lite`), SDK của nhà cung cấp TTS đã chọn; công cụ hệ thống `ffmpeg` (libopus); tùy chọn ASR chạy cục bộ để QA | Chỉ cài trên máy làm nội dung, không vào APK |

## 16. Migration

- ✅ **`MIGRATION_21_22`** (đã làm, 2026-12-10): chỉ `CREATE TABLE` và `CREATE INDEX` cho các bảng §6. Không đổi hay xóa bảng, cột hay dòng nào. Version 22 được thêm vào `N3Migrations.ALL`; schema JSON `22.json` được commit.
- ✅ **`MIGRATION_22_23`** (giai đoạn 5.3, 2026-12-11): `ALTER TABLE listening_attempts ADD COLUMN active_ms INTEGER` (NULL cho dòng cũ) và `CREATE TABLE listening_self_reports` (khóa chính `request_id, reason`, chỉ mục `session_id`, `lesson_id`). Không đổi hay xóa dòng nào; schema `23.json`. Test: `ListeningMigrationTest.v22ToV23_…` so SHA-256 mọi bảng v22 trước và sau, bảng mới rỗng, `active_ms` NULL, `foreign_key_check` và `integrity_check` sạch.
- ✅ **`MIGRATION_23_24`** (giai đoạn 6.1, 2026-12-11): `ALTER TABLE listening_lessons ADD COLUMN chunk_drills_json TEXT NOT NULL DEFAULT '[]'`. Không đổi hay xóa dòng nào; schema `24.json`. Test: `ListeningMigrationTest.v23ToV24_…` (mọi bảng v23 giữ nguyên, bài cũ có `'[]'`).
- ✅ **`MIGRATION_24_25`** (giai đoạn 6.2, 2026-12-11): `ALTER TABLE listening_lessons ADD COLUMN dictations_json TEXT NOT NULL DEFAULT '[]'` và `CREATE TABLE listening_dictation_results` (khóa `request_id`, chỉ mục `lesson_id`). Không đổi hay xóa dòng nào; schema `25.json`. Test: `ListeningMigrationTest.v24ToV25_…`.
- ✅ **`MIGRATION_25_26`** (giai đoạn 7.1, 2026-12-11): `CREATE TABLE listening_skill_profiles`, `CREATE TABLE listening_skill_history` (khóa `skill, request_id`, chỉ mục `skill, at`). Không đổi dòng nào có sẵn; schema `26.json`. Test: `ListeningMigrationTest.v25ToV26_…`.
- ✅ **`MIGRATION_26_27`** (giai đoạn 7.2, 2026-12-11): `CREATE TABLE listening_diagnoses` (khóa `hypothesis`). Không đổi dòng nào có sẵn; schema `27.json`. Test: `ListeningMigrationTest.v26ToV27_…`.
- ✅ **`MIGRATION_27_28`** (giai đoạn 7.3, 2026-12-11): `CREATE TABLE listening_daily_plans` (khóa `date`). Không đổi dòng nào có sẵn; schema `28.json`. Test: `ListeningMigrationTest.v27ToV28_…`.
- **Không** dùng `fallbackToDestructiveMigration`. Room mở DB v22 bằng app v21 (hạ cấp) sẽ lỗi, xem §17.
- ✅ **Test migration** (`ListeningMigrationTest`, dùng `MigrationTestHelper`, đạt trên `emulator-5554`):
  - dựng DB v21 từ chính `21.json`: hai dòng có liên kết cho **mọi** bảng trong 65 bảng (tiến độ, lịch sử, phiên, slot, exam/error/sync giữ lại, Contrast), bật khóa ngoại, rồi migrate lên 22;
  - SHA-256 của mọi bảng cũ phải giống hệt;
  - các bảng mới tồn tại và rỗng;
  - chạy được chuỗi 16 → 22 và dữ liệu v16 giữ nguyên;
  - DB đã migrate mở bằng Room, đọc được tiến độ cũ, nhập gói mẫu và ghi attempt mà dữ liệu cũ vẫn không đổi.
- **Gói khởi đầu** cài sau migration, ở lượt cài nội dung lúc khởi động. Cài thất bại không chặn app mở, mục Nghe hiện trạng thái lỗi.

## 17. Rollback

| Tình huống | Cách lùi |
|---|---|
| Lỗi trong code Nghe sau khi phát hành | Ra bản sửa với `versionCode` cao hơn. Có thể ẩn mục Nghe bằng cờ `BuildConfig.LISTENING_ENABLED` mà không đổi schema. Bảng `listening_*` để nguyên. |
| Cần khôi phục chức năng đã gỡ | Revert commit gỡ (mỗi chức năng một commit hoặc PR). Bảng và dữ liệu cũ vẫn còn (D4), nên lịch sử thi và sổ lỗi hiện lại. Dữ liệu đồng bộ phía server không bị app sửa. |
| Hạ cấp app (v22 → v21) | Android không cho cài `versionCode` thấp hơn mà giữ dữ liệu. Lùi luôn bằng bản mới hơn, giữ schema v22 và revert tính năng. **Không bao giờ hạ version DB.** |
| Gói nghe lỗi | Xóa gói trong Cài đặt (tiến độ giữ), hoặc nhập lại version trước (xác nhận `OLDER_VERSION`). Gói khởi đầu sửa bằng bản app mới. |
| Pipeline sinh sai | Bản nháp, version prompt và cache audio đều nằm trong git hoặc trên máy làm nội dung. Dựng lại gói version cũ cho ra đúng từng byte từ `release.json`. |
| Migration lỗi trên máy người dùng | Migration chỉ thêm bảng, gói trong một transaction của Room. Lỗi thì Room hủy transaction và DB v21 còn nguyên. Ra bản sửa. Trước khi phát hành, chạy test §16 trên DB thật lấy từ thiết bị thử. |

## 18. Kế hoạch kiểm thử

| Tầng | Kiểm thử |
|---|---|
| Pipeline (không gọi API) | Validator theo từng quy tắc §9 (fixture đúng và sai); dựng gói hai lần ra cùng byte; manifest và checksum; từ chối bài chưa duyệt; ghép audio cho mốc thời gian đúng; mock `TtsProvider`, mock client Claude |
| Pipeline (có gọi API, chạy tay, cần duyệt chi phí) | Smoke 5 bài mỗi dạng; đọc kết quả LLM review; đo chi phí và thời gian thực |
| Domain (JVM) | `ListeningGrader` (0-based, ánh xạ rating); `DictationScorer` (kana/kanji, NFKC, `ー`, dấu câu, diff); `AdaptiveEngine` (hội tụ trên dữ liệu giả lập, K giảm dần, tất định theo seed); `ListeningSessionPlanner` (tỷ lệ đến hạn, cân bằng dạng, không lặp chủ đề, giới hạn bài mới); `ListeningScheduler` (dùng đúng ladder) |
| Data (JVM + instrumented) | Validator gói (zip-slip, zip bomb, checksum sai, ID trùng hoặc thuộc gói khác, mốc thời gian vượt độ dài, sai cấp); importer tất cả-hoặc-không (lỗi giữa chừng thì DB và thư mục giữ bản cũ); cập nhật gói giữ tiến độ; xóa gói giữ tiến độ; dọn thư mục mồ côi |
| Room | `ListeningMigrationTest` (§16); DAO: attempt trùng `request_id` bị bỏ qua; resume slot; `content_hash` lệch thì UNAVAILABLE |
| Audio (instrumented, emulator) | `Media3AudioPlayer` phát được asset và file; clip đúng khoảng (sai số ≤ 50 ms); đổi tốc độ; tạm dừng khi `ON_STOP`; audio focus |
| UI (Compose) | Hub Học có Nghe và không còn 3 mục cũ; mỗi chế độ đi hết một phiên; resume sau khi kill process; xem lại bài; Insights; ở N2 mục Nghe bị làm mờ |
| Offline | Toàn bộ luồng Nghe khi bật chế độ máy bay, kiểm chứng mất mạng trước và sau (như báo cáo N2) |
| Hồi quy sau khi gỡ | `ArchitectureRulesTest`; không còn route treo; deep link `error-review` về Trang chủ; work `jlpt-web-sync` bị hủy, prefs và Keystore bị xóa; Cài đặt không còn mục đồng bộ; SRS, resume phiên ôn, Contrast, nhắc học và widget vẫn đạt; test của chức năng đã gỡ bị xóa cùng chức năng |
| Hiệu năng | Thời gian import gói 30 MB; bộ nhớ khi phát; độ tăng APK do gói khởi đầu và Media3; truy vấn planner trên 2.000 bài và 20.000 attempt |
| Build | `testDebugUnitTest`, `lintDebug`, `assembleDebug`, `connectedDebugAndroidTest` trên `emulator-5554` |

Kết quả chạy thật (giai đoạn 7.4) nằm ở `docs/LISTENING_TEST_REPORT.md`. Các test bổ sung lúc QA: `SimulatedLearnerProfilesTest` (JVM, người học giả lập), `ListeningAppAuditTest` (đi qua mọi màn Nghe trong app thật, kiểm nhãn và vùng chạm ≥ 48 dp, chụp màn hình sáng/tối), `ListeningPerformanceTest` (đo trên thiết bị, log `N3Perf`).

## 19. Câu hỏi còn mở

Không chặn thiết kế; chốt ở các mốc của lộ trình.

1. **Nhà cung cấp TTS và giấy phép phân phối audio** (M0).
2. **Số bài của gói khởi đầu trong APK** và hạn mức dung lượng. Đề xuất khoảng 30 bài, khoảng 5–7 MB; phần còn lại phát hành dạng file gói.
3. **Người duyệt:** ai duyệt, có người bản ngữ hay không, năng lực duyệt bao nhiêu bài mỗi tuần.
4. **Câu hỏi dạng tranh** cho 課題理解 và 発話表現: v1 dùng chữ. Có muốn sinh minh họa ở bản sau không?
5. **Nghe có tính vào chuỗi ngày học và mục tiêu ở Trang chủ không**, hay chỉ có thống kê riêng?
