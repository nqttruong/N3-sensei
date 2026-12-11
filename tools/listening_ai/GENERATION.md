# Pipeline sinh nội dung nghe bằng AI (`tools/listening_ai/listening_gen`)

> Kiểm định hai lớp, trạng thái, duyệt thủ công và cổng production: xem [REVIEW.md](REVIEW.md).

Giai đoạn 3.2. Pipeline sinh **bản nháp** bài nghe JLPT N3 cho 5 dạng đề, bằng Python và độc lập với Android. Bản nháp có trạng thái **UNREVIEWED** (nội dung bài là `AI_GENERATED`) và **không bao giờ được đưa thẳng vào app**: muốn vào gói phát hành thì phải có người duyệt (D6), sau đó qua bước sinh audio và dựng gói (các mốc sau).

Thư viện cần: thư viện chuẩn Python (3.11 trở lên vì dùng `tomllib`) và `jsonschema` (đã có trên máy dev). SDK `anthropic` chỉ cần cho provider `anthropic`; trên máy này có bản 0.87.0.

## Luồng

```
spec (planner + KB) ─► prompt (system + mẫu theo dạng đề) ─► provider ─► kiểm tra (schema + quality)
        ▲                                                        │           │ lỗi ─► sinh lại kèm phản hồi
        │                                                        │           │        (tối đa max_regenerations)
   specs.json                                   retry + backoff khi lỗi tạm thời │ đạt ─► drafts/<spec>.json
                                                                                  └─ thất bại ─► failed/<spec>.json
```

| Module | Vai trò |
|---|---|
| `spec.py` | `GenerationSpec` (mọi đầu vào) và planner có seed |
| `draft_schema.py` | schema bản nháp, **suy ra lúc chạy từ** `docs/listening/listening-pack.schema.json`; `api_schema()` cho structured outputs |
| `prompts.py`, `prompts/*.md` | prompt hệ thống và 5 mẫu theo dạng đề (`PROMPT_VERSION = lg-p2`) |
| `providers/` | `base` (interface, lỗi tạm thời / lỗi dừng), `mock`, `manual`, `anthropic_provider` |
| `quality.py` | kiểm tra bản nháp theo spec và theo dạng đề |
| `pipeline.py` | retry, timeout, sinh lại có giới hạn, resume, batch song song, log, báo cáo |
| `convert.py` | bản nháp → bài của gói nghe giai đoạn 2 (audio giả, chỉ để kiểm tra) |
| `config.py` | cấu hình TOML, API key, chặn gọi API trả phí |
| `../generate.py` | CLI |

## Đầu vào (spec)

| Trường | Ý nghĩa |
|---|---|
| `questionType` | TASK_BASED, POINT_COMPREHENSION, SUMMARY_COMPREHENSION, EXPRESSION, QUICK_RESPONSE |
| `difficulty` | 1–5 (thang nội bộ, `data/curated/difficulty_rules.json`) |
| `topic` | id chủ đề trong KB (`topic-work`…) |
| `targetGrammar`, `targetVocabulary` | id bản ghi KB; **chỉ** bản ghi có `usableForGeneration` |
| `targetSkills` | trong 8 kỹ năng |
| `speakerCount` | số người nói, không tính người dẫn |
| `targetDurationSec` | độ dài audio mục tiêu (gồm đọc câu hỏi, phương án, thời gian chờ) |
| `distractorTypes` | id distractor trong KB, phải áp dụng được cho dạng đề |
| `speechStyle` | `casual`, `polite`, `mixed`, `formal` |
| `questionTemplate`, `lessonId`, `seed` | mẫu câu hỏi trong KB, id bài (`n3l-…`), seed |

**Planner** (`plan`):
- Cùng đầu vào, cùng seed và cùng KB thì cho cùng kết quả.
- Mỗi dạng đề có một bộ mặc định: số người nói, kỹ năng, khoảng thời lượng, kiểu lời nói.
- Từ vựng lấy từ các từ then chốt của chủ đề; mẫu ngữ pháp lấy từ ngữ pháp N3 dùng được. Planner ưu tiên mục chưa dùng trong batch (`used`).
- Distractor lấy từ `commonDistractors` của mẫu câu hỏi.

## Đầu ra (bản nháp)

`drafts/<specId>.json` = `{draftFormat, draftVersion, status: "UNREVIEWED", spec, generation{provider, model, promptVersion, attempts, usage, stopReason, generatedAt}, warnings, content}`.

`content` theo `draft_schema.content_schema()`:

| Yêu cầu | Nằm ở |
|---|---|
| Lesson ID | `lesson.id`; câu hỏi `<id>-q1` |
| Hội thoại hoặc độc thoại, speaker ID | `lesson.utterances[]` (`speakerId`, `text`), `lesson.speakers[]` (người dẫn là `n`) |
| Hướng dẫn và câu hỏi được đọc trong audio | lời của người dẫn trong `utterances` và `audioScript` (thứ tự phát: instruction, question, dialogue, options, pause) |
| Câu hỏi, phương án, đáp án đúng | `lesson.questions[0]` (`prompt`, `options`, `correctOptionId`) |
| Giải thích từng phương án | `options[].feedbackVi` (bắt buộc) và `explanationVi` |
| Dẫn chứng | `evidenceUtterances` (chỉ số lời thoại) |
| Bản dịch tiếng Việt | `translationVi` ở mọi lời thoại và phương án |
| Từ vựng, ngữ pháp trọng tâm | `focusVocabulary`, `focusGrammar`, `tags.grammar` / `tags.vocabulary` |
| Cụm ý nghĩa cho Chunk Listening | `utterances[].chunks[]` (chép đúng từ lời thoại) |
| Vị trí thông tin quan trọng | `keyInformation[]` (`utteranceIndex`, `quote` chép đúng, `role`: answer / distractor / change / condition / context) |
| Skill tags, difficulty | `tags.skills`, `questions[0].skillTags`, `lesson.difficulty` |
| Mô tả cảnh cho dạng có hình | `visualScene` (bắt buộc với EXPRESSION), `situationVi` |

**Tương thích giai đoạn 2:**
- Schema bản nháp là schema bài của gói nghe, bỏ các trường audio (chưa có) và thêm các trường giảng dạy bắt buộc.
- `convert.pack_from_drafts` đổi bản nháp thành gói nghe với audio giả. Lệnh `generate.py packcheck` và test kiểm gói đó bằng chính `listening-pack.schema.json` và bộ quy tắc dạng đề dùng chung với app.

## Kiểm tra chất lượng (`quality.py`)

**Lỗi** (phải sinh lại):
- sai JSON schema;
- id, dạng đề, độ khó, chủ đề hoặc thời lượng mục tiêu khác spec;
- số người nói khác spec;
- số phương án, hoặc cách trình bày (PRINTED / SPOKEN), sai so với dạng đề;
- đáp án không phải một phương án; các phương án trùng nhau;
- dẫn chứng chỉ trỏ tới lời người dẫn;
- trích dẫn ở `keyInformation` hoặc cụm ở `chunks` không có thật trong lời thoại;
- `audioScript` bỏ sót lời thoại hoặc sai thứ tự theo dạng đề:
  - TASK / POINT: câu hỏi đọc trước **và** sau hội thoại;
  - SUMMARY: câu hỏi chỉ đọc sau phần nói;
  - EXPRESSION: câu hỏi rồi đến phương án nói;
  - QUICK_RESPONSE: không có người dẫn, không có câu hỏi;
- EXPRESSION thiếu `visualScene` hoặc `situationVi`;
- trạng thái duyệt không phải `AI_GENERATED` (`DRAFT` với mock).

**Cảnh báo** (giữ trong bản nháp để người duyệt xem):
- không thấy mẫu ngữ pháp hoặc từ mục tiêu trong lời thoại (có tính tới dạng chia);
- thiếu kỹ năng mục tiêu;
- thời lượng ước tính lệch quá 50% so với mục tiêu;
- đáp án đúng dài hơn hẳn các phương án khác;
- **ở mức batch:** một vị trí đáp án chiếm quá nửa (`report.json` → `answerPositions`, `batchWarnings`).

## Provider

| Provider | Khi nào | Ghi chú |
|---|---|---|
| `mock` | test, chạy thử | Nội dung khung "[MOCK]", trạng thái `DRAFT`; giả lập được lỗi để thử nhánh sinh lại và retry |
| `manual` | **không có API key**: JSON do người hoặc Claude Code viết theo prompt đã xuất | Đọc `<specId>.json` hoặc `<lessonId>.json`; không sinh lại được (sửa file rồi chạy lại, resume bỏ qua bài đã đạt) |
| `anthropic` | đã được duyệt ngân sách | Claude API, model mặc định `claude-opus-5-5`, structured outputs qua `output_config.format` (`json_schema`), `effort` đặt rõ (mặc định `high`) |

Chi tiết provider `anthropic`:
- **Retry:** SDK tự retry bị tắt (`max_retries=0`) để pipeline ghi log và giãn cách từng lần. Lỗi mạng, timeout, 408 / 409 / 429 (theo `retry-after`) và 5xx là **tạm thời**; 400 / 401 / 403 / 404 là **lỗi dừng**.
- **stop_reason:** `refusal` là lỗi dừng; `max_tokens` dẫn tới sinh lại kèm yêu cầu viết ngắn hơn.
- **Fallback khi bị từ chối:** SDK 0.87 trên máy chưa có tham số `fallbacks`, nên không gửi.
- **Schema gửi API:** đã bỏ các ràng buộc API không hỗ trợ (`minLength`, `minItems`, `pattern`…). Pipeline vẫn kiểm lại bằng schema đầy đủ ở phía client.

Interface chung (`providers/base.py`): `generate(GenerationRequest) -> ProviderResult`, kèm `supports_regeneration` và `review_status`. Muốn thêm provider khác thì viết một lớp như vậy rồi khai báo trong `config.make_provider`.

## Cấu hình và API key

- Mẫu cấu hình ở `config/generation.example.toml`. Chép sang `local-content/listening-gen.toml` (thư mục này không commit). Thứ tự ưu tiên: mặc định < file cấu hình < cờ dòng lệnh.
- **API key:** biến môi trường `ANTHROPIC_API_KEY`, hoặc file `local-content/secrets/anthropic_api_key` (`chmod 600`). File đọc được bởi người khác thì bị từ chối. Key ghi trong file cấu hình cũng bị từ chối. Key không bao giờ xuất hiện trong log, bản nháp hay báo cáo.
- **Không gọi API trả phí ngoài ý muốn:** provider `anthropic` chỉ chạy khi có `allow_paid_calls = true` hoặc `--allow-paid`.
- **Các giới hạn:**
  - `timeout_sec` (mặc định 300);
  - `max_retries` (3, cho lỗi tạm thời);
  - `backoff_base_sec` / `backoff_max_sec`;
  - `max_regenerations` (2, tối đa 5);
  - `concurrency` (1–8).

## CLI

```bash
# Lập kế hoạch và xuất prompt (để viết JSON thủ công)
python3 tools/listening_ai/generate.py prompts --type all --count 5 --difficulty 3 --seed 20261210 --batch b001

# Sinh bằng mock (thử pipeline)
python3 tools/listening_ai/generate.py run --type TASK_BASED --difficulty 2 --count 3 --seed 7 --provider mock --out /tmp/drafts

# Nhập JSON viết thủ công (provider manual)
python3 tools/listening_ai/generate.py run --specs tools/listening_ai/drafts/b001/specs.json --batch b001 \
    --provider manual --manual-dir tools/listening_ai/drafts/b001

# Claude API: CHỈ sau khi chủ dự án duyệt ngân sách
ANTHROPIC_API_KEY=… python3 tools/listening_ai/generate.py run --type all --count 5 --seed 1 --batch b002 --provider anthropic --allow-paid

# Kiểm tra lại, kiểm theo schema gói nghe, xuất bảng duyệt
python3 tools/listening_ai/generate.py validate  --batch-dir local-content/listening-drafts/b001
python3 tools/listening_ai/generate.py packcheck --batch-dir local-content/listening-drafts/b001
python3 tools/listening_ai/generate.py review    --batch-dir local-content/listening-drafts/b001
```

**Tham số:**
- `--type` nhận một dạng đề hoặc `all` (5 dạng, mỗi dạng `--count` bài);
- `--difficulty`, `--count`, `--seed`, `--batch`, `--out`, `--topic`, `--style`, `--specs`;
- riêng lệnh `run`: `--provider`, `--manual-dir`, `--allow-paid`, `--force`, `--concurrency`, `--max-regenerations`.

**Mã thoát:**
- `0`: đạt;
- `1`: có bài thất bại, hoặc có lỗi khi kiểm tra;
- `2`: lỗi cấu hình hoặc spec.

**Thư mục batch** (mặc định `local-content/listening-drafts/<batch>/`, không commit):
- `specs.json`;
- `drafts/`, `failed/`, `prompts/`;
- `events.jsonl`, `generation.log`;
- `report.json`, `validation-pack.json`, `review.md`.

**Resume:** bài nào đã có bản nháp hợp lệ thì được bỏ qua. `--force` sinh lại tất cả.

## Batch thử nghiệm b001 (2026-12-10)

- **Cách tạo:** không có API key, và việc gọi API trả phí chưa được phép. Vì vậy 25 bài (5 bài mỗi dạng, độ khó 3, seed 20261210) do **Claude Code viết thủ công** theo đúng prompt và spec của từng bài (prompt `lg-p1`), rồi nhập qua provider `manual`.
- **File:** nội dung ở `tools/listening_ai/drafts/b001/` (25 file JSON và `specs.json`). Bản nháp sau khi nhập và bảng duyệt ở `local-content/listening-drafts/b001/`.
- **Kết quả:**
  - 25/25 bài đạt kiểm tra;
  - gói kiểm tra có 0 lỗi theo schema gói nghe;
  - vị trí đáp án cân bằng: 4 phương án là 4/4/4/3, 3 phương án là 3/3/4.
- **4 cảnh báo, đều có chủ đích:** mẫu ngữ pháp mục tiêu không được dùng vì sẽ làm câu gượng trong lời nói ngắn: 〜に決まっている, 〜一方だ, 〜向き (発話表現) và 〜をきっかけに (即時応答).
- **Lỗi chính batch này đã làm lộ ra:**
  - đáp án đúng dồn về phương án 1 (đã sửa vị trí);
  - thời lượng mục tiêu của 発話表現 / 即時応答 quá ngắn (đã chỉnh planner);
  - bộ dò mẫu ngữ pháp báo nhầm với dạng chia (đã sửa).
  Từ đó, prompt `lg-p2` có thêm quy tắc về vị trí đáp án, và báo cáo batch có thống kê vị trí đáp án.
- **Giới hạn:**
  - Nội dung **chưa được người duyệt**, kể cả người bản ngữ. Đây là văn bản do AI viết.
  - **Chưa có audio.** Thời lượng chỉ là ước tính theo số mora.
  - **Provider `anthropic` chưa từng gọi API thật.** Nó chỉ được test với client giả: kiểm cách dựng request và cách phân loại lỗi.
  - Cách viết thủ công khác với sinh hàng loạt bằng API: chất lượng và chi phí của sinh tự động **chưa được đo**.

## Quy tắc

- Không chép đề JLPT, đề mẫu chính thức hay sách thương mại. Prompt không chứa bài mẫu nào để model chép theo.
- Bản nháp không bao giờ được ghi vào `app/src/main`. Test kiểm điều này. Gói kiểm tra tạo bằng `packcheck` có audio giả và trạng thái chưa duyệt; bộ nhập gói bản release của app sẽ từ chối nó.
- Mọi lần gọi API trả phí đều cần chủ dự án duyệt ngân sách trước (LISTENING_ROADMAP §1).
