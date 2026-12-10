# Nghe (Listening): kiến trúc

Ngày 2026-12-10. Trạng thái: **thiết kế, chưa triển khai**. Đầu vào: [APP_AUDIT.md](APP_AUDIT.md). Lộ trình: [LISTENING_ROADMAP.md](LISTENING_ROADMAP.md).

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

```
app/src/main/java/com/n3sensei/app/
├─ domain/listening/
│  ├─ ListeningModels.kt          // ListeningPack, ListeningItem, Segment, Chunk, Speaker, ListeningQuestion, enum
│  ├─ ListeningLearnerModels.kt   // Attempt, ItemState, SkillState, ListeningSession, SessionSlot
│  ├─ ListeningConfig.kt          // ladder, kích thước phiên, ngưỡng thời gian Quick Response, mục tiêu 0.75
│  ├─ ListeningGrader.kt          // chấm câu chọn đáp án (0-based), ánh xạ kết quả sang ReviewRating
│  ├─ DictationScorer.kt          // chuẩn hóa tiếng Nhật, khoảng cách ký tự, diff
│  ├─ ListeningScheduler.kt       // SRS riêng dựa trên SpacedRepetitionScheduler.nextStep
│  ├─ AdaptiveEngine.kt           // ước lượng năng lực (Elo/Rasch), xác suất đúng
│  ├─ ListeningSessionPlanner.kt  // chọn bài cho phiên (đến hạn, điểm yếu, cân bằng dạng đề)
│  ├─ ListeningAnalytics.kt       // tổng hợp theo dạng đề, tag, xu hướng
│  ├─ AudioPlayer.kt              // interface trình phát + PlaybackState
│  └─ ListeningRepository.kt      // interface
├─ data/listening/
│  ├─ ListeningPackFormat.kt      // DTO kotlinx.serialization của pack.json
│  ├─ ListeningPackValidator.kt   // kiểm tra như ContentPackValidator
│  ├─ ListeningPackImporter.kt    // zip → thư mục tạm → checksum → Room transaction → đổi thư mục
│  ├─ ListeningAudioStore.kt      // đường dẫn filesDir/asset, dọn thư mục mồ côi
│  └─ OfflineListeningRepository.kt
├─ data/local/dao/ListeningDao.kt · data/local/entity/ListeningEntities.kt
├─ app/audio/Media3AudioPlayer.kt
└─ feature/listening/
   ├─ ListeningHomeScreen/ViewModel.kt        // chế độ, dạng đề, tóm tắt năng lực, phiên đang dở
   ├─ ListeningPracticeScreen/ViewModel.kt    // một ViewModel, nhiều chế độ (state machine)
   ├─ components/ (AudioControls, TranscriptView, OptionList, DictationInput, ResponseTimer)
   ├─ ListeningResultScreen/ViewModel.kt
   ├─ ListeningItemReviewScreen/ViewModel.kt  // xem lại script, dịch, bằng chứng đáp án
   └─ ListeningInsightsScreen/ViewModel.kt
tools/content/listening/            // pipeline (mục 9–11)
app/src/main/assets/listening/      // gói khởi đầu: <packId>/pack.json + audio/*.opus
```

DI: thêm vào `AppContainer`:
- `listeningRepository`;
- `listeningPackImporter`;
- factory `audioPlayer` (mỗi ViewModel một trình phát, giải phóng trong `onCleared`).

## 5. Data model (domain)

```kotlin
enum class ListeningTaskType { TASK, POINT, SUMMARY, EXPRESSION, RESPONSE }   // 課題理解 · ポイント理解 · 概要理解 · 発話表現 · 即時応答
enum class OptionPresentation { PRINTED, SPOKEN }                            // đáp án in ra, hay chỉ đọc
enum class ListeningMode { EXAM, CHUNK, DICTATION, QUICK_RESPONSE }
enum class AudioStorage { ASSET, FILE }

data class AudioRange(val startMs: Long, val endMs: Long)
data class Speaker(val id: String, val label: String, val gender: String?, val voiceId: String)
data class Chunk(val range: AudioRange, val text: String, val reading: String)
data class Segment(val index: Int, val speakerId: String?, val range: AudioRange, val text: String,
                   val furigana: String?, val reading: String, val translationVi: String?, val chunks: List<Chunk>)
data class ListeningOption(val text: String, val audio: AudioRange?)        // SPOKEN: có audio, text chỉ hiện sau khi trả lời
data class ListeningQuestion(val id: String, val prompt: String?, val promptAudio: AudioRange?,
                             val options: List<ListeningOption>, val answerIndex: Int,   // 0-based
                             val explanationVi: String, val evidenceSegments: List<Int>)
data class ListeningItem(val id: String, val packId: String, val taskType: ListeningTaskType,
                         val difficulty: Int /*1..5*/, val topic: String, val situationVi: String?,
                         val audioPath: String, val storage: AudioStorage, val durationMs: Long,
                         val optionPresentation: OptionPresentation, val speakers: List<Speaker>,
                         val segments: List<Segment>, val questions: List<ListeningQuestion>,
                         val skillTags: Set<String>, val contentHash: String)
```

Quy tắc theo dạng đề N3. Pipeline và validator ở cả hai phía đều kiểm.

| Dạng | Nhạc dạo | Đáp án | Số phương án | Số câu trong đề thật |
|---|---|---|---|---|
| TASK 課題理解 | Câu hỏi trước hội thoại, hỏi lại sau | PRINTED (v1: chữ, không tranh) | 4 | 6 |
| POINT ポイント理解 | Câu hỏi trước, có thời gian đọc phương án | PRINTED | 4 | 6 |
| SUMMARY 概要理解 | Độc thoại hoặc hội thoại, câu hỏi sau | SPOKEN | 4 | 3 |
| EXPRESSION 発話表現 | Tình huống (v1: mô tả chữ thay cho tranh) | SPOKEN | 3 | 4 |
| RESPONSE 即時応答 | Một câu nói | SPOKEN | 3 | 9 |

Số câu trong đề thật là trọng số khi ghép đề mô phỏng: 6/6/3/4/9.

**Skill tag** do pipeline gán từ danh sách đóng. Ví dụ: `numbers`, `time-date`, `place-direction`, `keigo`, `casual`, `intention`, `negation`, `reason`, `change-of-plan`, `request-permission`.

**Liên kết** tùy chọn tới `vocabulary`/`grammar` của các gói N3 hiện có, bằng ID ổn định. Mục đích: mở chi tiết từ trong bản dịch. Thiếu liên kết thì không báo lỗi.

## 6. Database schema: Room v22 (chỉ thêm)

Hai nhóm bảng, theo đúng quy ước của tiến độ hiện có:
- **Nội dung** có khóa ngoại và cascade theo gói, được thay khi cập nhật gói.
- **Người học** không có khóa ngoại tới nội dung, khóa bằng ID ổn định. Cập nhật hay xóa gói không làm mất tiến độ; truy vấn bỏ qua mục không còn tồn tại.

```sql
-- Nội dung
CREATE TABLE listening_packs (
  id TEXT PRIMARY KEY, version INTEGER NOT NULL, title TEXT NOT NULL, jlpt_level TEXT NOT NULL,
  format_version INTEGER NOT NULL, storage TEXT NOT NULL,          -- ASSET | FILE
  root_path TEXT NOT NULL,                                        -- "listening/<id>" (asset) | "listening/<id>/v<ver>" (filesDir)
  content_sha256 TEXT NOT NULL, license TEXT NOT NULL, license_verified INTEGER NOT NULL,
  ai_generated INTEGER NOT NULL, generator_json TEXT NOT NULL, installed_at INTEGER NOT NULL, total_bytes INTEGER NOT NULL);
CREATE TABLE listening_items (
  id TEXT PRIMARY KEY, pack_id TEXT NOT NULL REFERENCES listening_packs(id) ON DELETE CASCADE,
  task_type TEXT NOT NULL, difficulty INTEGER NOT NULL, topic TEXT NOT NULL, situation_vi TEXT,
  audio_file TEXT NOT NULL, duration_ms INTEGER NOT NULL, option_presentation TEXT NOT NULL,
  speakers_json TEXT NOT NULL, sort_order INTEGER NOT NULL, content_hash TEXT NOT NULL, approved_by TEXT NOT NULL);
CREATE INDEX index_listening_items_pack_id ON listening_items(pack_id);
CREATE INDEX index_listening_items_task_type_difficulty ON listening_items(task_type, difficulty);
CREATE TABLE listening_segments (
  item_id TEXT NOT NULL REFERENCES listening_items(id) ON DELETE CASCADE, idx INTEGER NOT NULL,
  speaker_id TEXT, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL, text TEXT NOT NULL, furigana TEXT,
  reading TEXT NOT NULL, translation_vi TEXT, chunks_json TEXT NOT NULL, PRIMARY KEY(item_id, idx));
CREATE TABLE listening_questions (
  id TEXT PRIMARY KEY, item_id TEXT NOT NULL REFERENCES listening_items(id) ON DELETE CASCADE,
  sort_order INTEGER NOT NULL, prompt TEXT, prompt_start_ms INTEGER, prompt_end_ms INTEGER,
  options_json TEXT NOT NULL, answer_index INTEGER NOT NULL, explanation_vi TEXT NOT NULL, evidence_json TEXT NOT NULL);
CREATE INDEX index_listening_questions_item_id ON listening_questions(item_id);
CREATE TABLE listening_item_tags (
  item_id TEXT NOT NULL REFERENCES listening_items(id) ON DELETE CASCADE, tag TEXT NOT NULL, PRIMARY KEY(item_id, tag));
CREATE INDEX index_listening_item_tags_tag ON listening_item_tags(tag);

-- Người học (không FK tới nội dung)
CREATE TABLE listening_attempts (
  id INTEGER PRIMARY KEY AUTOINCREMENT, request_id TEXT NOT NULL,   -- UNIQUE: ghi một lần, chống trùng
  session_id TEXT, item_id TEXT NOT NULL, question_id TEXT, mode TEXT NOT NULL, segment_idx INTEGER,
  started_at INTEGER NOT NULL, answered_at INTEGER NOT NULL, selected_index INTEGER, correct INTEGER,
  score REAL NOT NULL,                                              -- 0..1 (đúng/sai = 1/0; dictation = độ giống)
  replays INTEGER NOT NULL, speed REAL NOT NULL, response_ms INTEGER, transcript_shown INTEGER NOT NULL,
  typed_text TEXT, content_hash TEXT NOT NULL);
CREATE UNIQUE INDEX index_listening_attempts_request_id ON listening_attempts(request_id);
CREATE INDEX index_listening_attempts_item_id ON listening_attempts(item_id);
CREATE INDEX index_listening_attempts_answered_at ON listening_attempts(answered_at);
CREATE TABLE listening_item_states (
  item_id TEXT NOT NULL, mode TEXT NOT NULL, step_index INTEGER NOT NULL, due_at INTEGER,
  last_score REAL NOT NULL, attempts INTEGER NOT NULL, lapses INTEGER NOT NULL, updated_at INTEGER NOT NULL,
  PRIMARY KEY(item_id, mode));
CREATE INDEX index_listening_item_states_due_at ON listening_item_states(due_at);
CREATE TABLE listening_skill_states (                               -- bộ đệm: tính lại được từ listening_attempts
  skill TEXT PRIMARY KEY, rating REAL NOT NULL, attempts INTEGER NOT NULL, updated_at INTEGER NOT NULL);
CREATE TABLE listening_sessions (
  id TEXT PRIMARY KEY, mode TEXT NOT NULL, task_type TEXT, status TEXT NOT NULL,   -- ACTIVE | PAUSED | COMPLETED
  started_at INTEGER NOT NULL, last_activity_at INTEGER NOT NULL, planned INTEGER NOT NULL, answered INTEGER NOT NULL,
  config_json TEXT NOT NULL);
CREATE TABLE listening_session_slots (                              -- queue đóng băng, như review_session_slots
  session_id TEXT NOT NULL REFERENCES listening_sessions(id) ON DELETE CASCADE, position INTEGER NOT NULL,
  item_id TEXT NOT NULL, question_id TEXT, segment_idx INTEGER, request_id TEXT NOT NULL,
  content_hash TEXT NOT NULL, outcome TEXT NOT NULL DEFAULT 'PENDING',            -- PENDING | ANSWERED | UNAVAILABLE
  PRIMARY KEY(session_id, position));
CREATE UNIQUE INDEX index_listening_session_slots_request_id ON listening_session_slots(request_id);
```

Ghi chú:
- **Không có cột `level`:** gói mang `jlpt_level`; v1 chỉ nhận gói N3. Thêm cấp sau không cần migration.
- **`content_hash`** trên slot và attempt: nếu nội dung đổi khi resume, slot được đánh dấu UNAVAILABLE tại chỗ, như cơ chế phiên ôn (PR 7).
- **Sao lưu:** `BackupData` thêm phần tùy chọn `listening` gồm `attempts`, `itemStates`, `skillStates`.
  - `BackupCodec` dùng `ignoreUnknownKeys = true`, nên bản app cũ đọc được backup mới (bỏ qua phần `listening`);
  - phần mới là tùy chọn, nên backup cũ vẫn khôi phục được;
  - gói nội dung không nằm trong backup; người dùng nhập lại file gói.

## 7. Navigation

Route mới nằm trong `LearnGraphRoute`:

```kotlin
@Serializable data object ListeningHomeRoute
@Serializable data class ListeningPracticeRoute(val mode: String, val taskType: String? = null, val sessionId: String? = null)
@Serializable data class ListeningResultRoute(val sessionId: String)
@Serializable data class ListeningItemReviewRoute(val itemId: String, val attemptId: Long? = null)
@Serializable data object ListeningInsightsRoute
```

- **`AppScreen`:**
  - `LISTENING_HOME` thuộc tab LEARN;
  - `LISTENING_PRACTICE` có `isFocusSession = true`, giống phiên ôn, để ẩn thanh tab;
  - `LISTENING_RESULT`, `LISTENING_ITEM_REVIEW`, `LISTENING_INSIGHTS`.
- **`LearnHubScreen`:**
  - bỏ 3 mục 試 誤 析;
  - thêm `LearnSectionItem("聴", R.string.learn_listening, R.string.learn_listening_description, onOpenListening, unavailableLevel = level?.takeIf { it != JlptLevel.N3 })`;
  - thứ tự mới: Bài học, Từ vựng, Kanji, Ngữ pháp, **Nghe**, Từ của tôi, Contrast Lab.
- **Phiên dở:** `ListeningHomeScreen` hiện thẻ "Phiên đang dở" và mở lại bằng `ListeningPracticeRoute(sessionId = …)`.
- **Route cũ bị gỡ:** `Exam*`, `MistakeAnalysis*`, `Error*`, `Weakness*`, `ExamDashboard*`, `SkillDetail*` (APP_AUDIT §5).

## 8. Trình phát audio

- **Media3 ExoPlayer** (`androidx.media3:media3-exoplayer`), bọc trong `app/audio/Media3AudioPlayer` sau interface domain `AudioPlayer`:
  - `load(uri, range: AudioRange?)` dùng `ClippingMediaItem` cho Chunk, Dictation và phương án SPOKEN;
  - `play()`, `pause()`, `seekTo()`, `setSpeed(0.75–1.25)` (giữ cao độ);
  - `state: StateFlow<PlaybackState>`;
  - `release()`.
- **URI:**
  - gói trong APK: `asset:///listening/<packId>/audio/<file>.opus`. Khai báo `androidResources { noCompress += "opus" }` để seek nhanh;
  - gói nhập: `file://<filesDir>/listening/<packId>/v<ver>/audio/<file>.opus`.
- **Audio focus và hành vi:**
  - `setAudioAttributes(USAGE_MEDIA, handleAudioFocus = true)`, `setHandleAudioBecomingNoisy(true)` (tháo tai nghe thì tạm dừng);
  - không phát nền: màn hình dừng ở `ON_STOP` thì tạm dừng. Manifest đang bỏ `FOREGROUND_SERVICE` và giữ nguyên như vậy.
- **Định dạng:** Opus trong Ogg, mono. Android hỗ trợ giải mã từ API 21, `minSdk` của app là 26.
- **Vì sao chọn Media3 thay vì `MediaPlayer`:**
  - clip theo khoảng thời gian chính xác;
  - đổi tốc độ ổn định;
  - quản lý audio focus;
  - dễ viết test.
- **Không dùng** `media3-ui`: điều khiển viết bằng Compose theo design system.

## 9. Luồng AI sinh nội dung (pipeline, ngoài app)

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

## 10. Luồng sinh audio (pipeline)

1. **Phân vai:** mỗi người nói trong bài được gán một giọng từ bảng giọng của nhà cung cấp TTS, cân bằng nam và nữ, có giọng người dẫn ("問題1…"). Giọng ghi trong `speakers[].voiceId`.
2. **Tổng hợp theo từng câu** (SSML):
   - đặt `<mark>` ở ranh giới cụm để lấy mốc thời gian cho Chunk;
   - dùng `<sub>`/`<phoneme>` khi cần ép cách đọc từ từ điển sửa lỗi (`lexicon.yaml`).
3. **Ghép file:**
   - các câu được ghép với khoảng lặng theo nhịp đề thi (giữa lượt nói, trước câu hỏi, thời gian đọc phương án ở dạng POINT);
   - mốc `start_ms`/`end_ms` của câu và cụm **tính từ chính lúc ghép**, nên chính xác, không cần căn chỉnh sau.
4. **Hậu kỳ:**
   - chuẩn hóa độ to (ffmpeg `loudnorm`, mục tiêu khoảng -16 LUFS);
   - mã hóa Opus mono khoảng 32 kbps;
   - ghi `duration_ms` và sha256.
5. **QA audio:**
   - kiểm độ dài và khoảng lặng;
   - **tùy chọn:** nhận dạng ngược bằng ASR chạy cục bộ rồi so với script, chỗ lệch lớn được đưa vào `review.tsv`;
   - người duyệt nghe trước khi duyệt.
6. **Cache:** cache theo `hash(text, voice, tham số)` trong `local-content/listening/audio-cache/` để không trả tiền tổng hợp lại.
7. **Nhà cung cấp TTS** nằm sau interface `TtsProvider` (`synthesize(ssml, voice) -> (audio, marks)`). Chọn nhà cung cấp ở mốc M0 của lộ trình, theo:
   - chất lượng giọng tiếng Nhật;
   - số giọng nam và nữ;
   - hỗ trợ mốc thời gian (mark/timepoint);
   - **điều khoản cho phép phân phối audio trong app**;
   - chi phí.

   Giấy phép được ghi vào `sources[].license`. Chỉ đặt `licenseVerified: true` khi đã xác minh.
8. **Ước lượng dung lượng:** một bài khoảng 30–60 giây, khoảng 120–240 KB ở 32 kbps. 125 bài (25 mỗi dạng) khoảng 20–30 MB.

## 11. Định dạng gói nghe và luồng import

**Định dạng** `n3sensei-listening-pack` v1, file zip:

```
<packId>-v<ver>.zip
├─ pack.json
└─ audio/<itemId>.opus
```

```jsonc
{
  "format": "n3sensei-listening-pack", "formatVersion": 1,
  "pack": { "id": "n3-listening-core", "title": "Nghe N3 (cơ bản)", "version": 1, "jlptLevel": "N3",
            "aiGenerated": true,
            "generator": { "llm": "claude-opus-5-5", "promptVersion": "p3", "tts": { "provider": "…", "voices": ["…"] } } },
  "sources": [ { "id": "ai-gen", "name": "N3 Sensei listening pipeline", "license": "…", "licenseVerified": false } ],
  "items": [ { "id": "n3l-task-0001", "taskType": "TASK", "difficulty": 3, "topic": "…", "optionPresentation": "PRINTED",
               "audio": { "file": "audio/n3l-task-0001.opus", "durationMs": 41250, "sha256": "…" },
               "speakers": [ … ], "segments": [ … ], "questions": [ … ], "skillTags": [ … ],
               "links": { "vocabulary": [ … ], "grammar": [ … ] },
               "approval": { "approvedBy": "…", "approvedAt": "2026-…" }, "contentHash": "…" } ],
  "files": [ { "path": "audio/n3l-task-0001.opus", "bytes": 165432, "sha256": "…" } ]
}
```

- **ID ổn định** và có tiền tố `n3l-`. Không dùng lại ID của bài khác, vì tiến độ khóa theo ID.
- **`contentHash`** là SHA-256 của bài ở dạng chuẩn hóa (như `ContentPins`), dùng để phát hiện bài đổi nội dung.

**Import** (`ListeningPackImporter`, cùng tinh thần `ContentPackImporter`):

1. **Nguồn:**
   - **Gói khởi đầu:** `assets/listening/<packId>/` (`pack.json` và `audio/` để rời, không nén zip). Cài lúc khởi động, cùng lượt cài gói nội dung. Checksum không đổi thì bỏ qua.
   - **Gói người dùng:** Cài đặt → Nội dung → "Nhập gói nghe (.zip)" qua Storage Access Framework, có màn xem trước giống `ImportReportDialog`.
2. **An toàn file zip:**
   - chỉ nhận `pack.json` và `audio/*.opus`;
   - chặn zip-slip (`..`, đường dẫn tuyệt đối);
   - giới hạn số file, tổng dung lượng giải nén (ví dụ 300 MB) và tỷ lệ nén (chống zip bomb);
   - copy dạng stream có giới hạn.
3. **Kiểm tra** (`ListeningPackValidator`):
   - định dạng và version;
   - `jlptLevel == N3`;
   - toàn bộ quy tắc §5 và §9 về dạng đề;
   - mốc thời gian nằm trong `durationMs`;
   - ID không trùng và không thuộc gói khác: báo lỗi `ID_OF_ANOTHER_PACK`, như bộ nhập gói nội dung;
   - có `approval` (gói test-only bị từ chối ở bản release).
4. **Giải nén** vào `filesDir/listening/.tmp/<uuid>/` và **kiểm sha256 từng file** theo `files[]`.
5. **Ghi Room trong một transaction:** xóa nội dung gói cũ (cascade), chèn nội dung mới. **Bảng người học không bị đụng tới.**
6. **Đổi thư mục:**
   - đổi tên thư mục tạm thành `listening/<packId>/v<ver>/`, rồi xóa thư mục version cũ;
   - lần khởi động sau dọn thư mục mồ côi: thư mục không khớp `root_path` nào, và `.tmp`.
7. **Version:**
   - cùng version hoặc cũ hơn: báo `UP_TO_DATE` hoặc `OLDER_VERSION`, người dùng có thể xác nhận cài lại;
   - gói mới thiếu bài cũ: tiến độ của bài đó được giữ, bài bị ẩn khỏi danh sách.
8. **Xóa gói** (Cài đặt): xóa nội dung và thư mục audio; tiến độ giữ lại. Gói khởi đầu trong APK không xóa được.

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
                      + cập nhật listening_item_states (ListeningScheduler) + listening_skill_states (AdaptiveEngine)
                      + slot ANSWERED + bộ đếm phiên
   ─► hết slot: COMPLETED → ListeningResult (điểm theo dạng, thời gian, bài cần làm lại) → gợi ý phiên khắc phục
```

**Resume:**
- Mở lại app thì tiếp tục đúng slot đầu tiên còn PENDING, giữ nguyên `request_id`.
- Slot có `content_hash` lệch hoặc bài không còn tồn tại thì chuyển UNAVAILABLE tại chỗ.

**Chế độ EXAM:**
- mặc định cho nghe lại; số lần nghe được ghi lại và ảnh hưởng điểm năng lực;
- có tùy chọn "như đề thật": nghe 1 lần, ẩn script tới cuối phiên;
- tùy chọn "Đề mô phỏng" ghép 28 câu theo trọng số 6/6/3/4/9.

**DictationScorer** (thuần Kotlin, không cần thư viện):
- Chuẩn hóa: NFKC; katakana sang hiragana; bỏ dấu câu và khoảng trắng; giữ `ー`.
- Nếu câu gõ phần lớn là kana thì so với `reading`, nếu có kanji thì so với `text`. Lấy kết quả tốt hơn.
- Điểm = 1 − khoảng cách Levenshtein chuẩn hóa. Diff theo ký tự để tô màu chỗ sai.

## 13. Adaptive Learning Engine

Toàn bộ nằm trong `domain/listening`, thuần Kotlin và tất định: `Random` có seed theo session ID để test được.

1. **Năng lực theo kỹ năng** (Elo / Rasch 1 tham số):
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
| **Thêm (app)** | `androidx.media3:media3-exoplayer` | Trình phát (§8). Chốt version ổn định và đủ cũ khi triển khai; kiểm tương thích với `compileSdk` 36 / AGP 8.13 |
| **Bỏ (app)** | `com.google.android.gms:play-services-code-scanner` | Chỉ dùng cho ghép nối QR |
| Giữ | `mlkit-translate`, `kotlinx-coroutines-play-services`, WorkManager, Glance | Dịch nhanh, nhắc học, widget |
| Không thêm | Paging, thư viện tách từ trên Android, SDK TTS hay LLM trong app | Nội dung tính sẵn ở pipeline; danh sách bài nhỏ |
| **Pipeline** (`tools/content/listening/requirements.txt`) | `anthropic`, `pydantic`, `PyYAML`, một bộ tách từ tiếng Nhật (`SudachiPy` hoặc `fugashi` + `unidic-lite`), SDK của nhà cung cấp TTS đã chọn; công cụ hệ thống `ffmpeg` (libopus); tùy chọn ASR chạy cục bộ để QA | Chỉ cài trên máy làm nội dung, không vào APK |

## 16. Migration

- **`MIGRATION_21_22`:** chỉ `CREATE TABLE` và `CREATE INDEX` cho các bảng §6. Không đổi hay xóa bảng, cột hay dòng nào. Version 22 được thêm vào `N3Migrations.ALL`; schema JSON `22.json` được commit.
- **Không** dùng `fallbackToDestructiveMigration`. Room mở DB v22 bằng app v21 (hạ cấp) sẽ lỗi, xem §17.
- **Test migration** (`ListeningMigrationTest`, dùng `MigrationTestHelper`):
  - dựng DB v21 từ gói thật kèm tiến độ, lịch sử, phiên, slot, exam/error/sync giả lập, rồi migrate lên 22;
  - SHA-256 của mọi bảng cũ phải giống hệt;
  - các bảng mới tồn tại và rỗng;
  - chạy được chuỗi 16 → 22.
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

## 19. Câu hỏi còn mở

Không chặn thiết kế; chốt ở các mốc của lộ trình.

1. **Nhà cung cấp TTS và giấy phép phân phối audio** (M0).
2. **Số bài của gói khởi đầu trong APK** và hạn mức dung lượng. Đề xuất khoảng 30 bài, khoảng 5–7 MB; phần còn lại phát hành dạng file gói.
3. **Người duyệt:** ai duyệt, có người bản ngữ hay không, năng lực duyệt bao nhiêu bài mỗi tuần.
4. **Câu hỏi dạng tranh** cho 課題理解 và 発話表現: v1 dùng chữ. Có muốn sinh minh họa ở bản sau không?
5. **Nghe có tính vào chuỗi ngày học và mục tiêu ở Trang chủ không**, hay chỉ có thống kê riêng?
