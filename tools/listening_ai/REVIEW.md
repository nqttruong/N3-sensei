# Kiểm định nội dung nghe do AI tạo (`tools/listening_ai/listening_review`)

Giai đoạn 3.3. Mỗi bản nháp do pipeline sinh ra (`GENERATION.md`) phải qua **hai lớp kiểm định độc lập**, rồi đến **người có năng lực tiếng Nhật**, trước khi trở thành APPROVED. Chỉ nội dung APPROVED mới được xuất làm đầu vào cho production. Các lớp tự động **không bao giờ tự phê duyệt**.

```
drafts/*.json ─► Lớp 1: quy tắc ─► lỗi ERROR ─────────────────────────────────► REJECTED
                      │ không lỗi
                      ▼
                 Lớp 2: AI reviewer (pha 1 giải mù ─► pha 2 phê bình, hai context riêng)
                      │
          có nghi vấn │ ─► NEEDS_REVIEW ─► người duyệt toàn bộ ─► APPROVED / REJECTED / DRAFT
                      │
         đạt cả hai   ▼
       VALIDATING (chờ ký) ─► lấy mẫu cho người ─► mẫu đạt hết ─► người ký cả batch ─► APPROVED
                                                └► mẫu có bài hỏng ─► phần còn lại ─► NEEDS_REVIEW
APPROVED ─► export (chỉ khi nội dung còn đúng hash đã duyệt) ─► local-content/listening-approved/<batch>.json
```

## Trạng thái và lịch sử phê duyệt

| Trạng thái | Nghĩa |
|---|---|
| `DRAFT` | Mới nhập, hoặc đã sửa sau một quyết định |
| `VALIDATING` | Đang kiểm (`stage: running`), hoặc đã qua cả hai lớp và đang chờ người ký (`stage: awaiting-signoff`). Chưa phải nội dung production |
| `NEEDS_REVIEW` | Một quy tắc hoặc AI reviewer có nghi vấn, cần người quyết định |
| `APPROVED` | Người duyệt đã đăng ký ký duyệt, chỉ cho đúng `contentSha256` đã duyệt |
| `REJECTED` | Vi phạm quy tắc, hoặc bị người từ chối |

**Chuyển trạng thái hợp lệ:**
- `DRAFT` → `VALIDATING`, `REJECTED`;
- `VALIDATING` → `VALIDATING`, `NEEDS_REVIEW`, `REJECTED`, `APPROVED`, `DRAFT`;
- `NEEDS_REVIEW` → `APPROVED`, `REJECTED`, `DRAFT`, `VALIDATING`;
- `REJECTED` → `DRAFT`;
- `APPROVED` → `DRAFT` (nội dung đổi), `REJECTED` (rút lại).

**Ràng buộc:**
- Chỉ actor dạng `human:<id>` mới chuyển được sang `APPROVED`. Actor `rules`, `ai-reviewer`, `system` bị chặn (`states.py`).
- Phê duyệt một bài `NEEDS_REVIEW` bắt buộc kèm ghi chú lý do.

**Lịch sử phê duyệt:** `review/ledger.jsonl` của batch, chỉ ghi thêm, không sửa, không xóa.
- Mỗi dòng gồm thời điểm, bài, trạng thái cũ và mới, actor, lý do, `contentSha256`, chi tiết (ghi chú, năng lực người duyệt, có trong mẫu không…).
- Trạng thái hiện tại là kết quả đọc lại toàn bộ ledger.
- Nếu nội dung đổi sau khi đã duyệt, lần kiểm kế tiếp đưa bài về `DRAFT`, và bài tự động rơi khỏi danh sách xuất.

## Lớp 1: kiểm định theo quy tắc (`rules.py`)

Lớp này tất định và không dùng model. Có ba mức: `ERROR` → REJECTED; `REVIEW` → NEEDS_REVIEW; `INFO` → chỉ ghi vào báo cáo.

| Yêu cầu | Mã |
|---|---|
| JSON schema (bản nháp và wrapper) | `SCHEMA`, `REQUIRED_FIELD` |
| ID duy nhất: bài, câu hỏi, phương án, người nói (trong batch và so với bài đã duyệt) | `DUPLICATE_ID` |
| Question type, difficulty hợp lệ | `SCHEMA`, `INVALID_QUESTION_TYPE`, `INVALID_DIFFICULTY` |
| Số phương án theo dạng đề (schema dùng chung với app) | `OPTION_COUNT` |
| Đáp án tồn tại | `ANSWER_MISSING` |
| Speaker ID hợp lệ (`n` chỉ dành cho người dẫn) | `SPEAKER_ID` |
| Transcript không rỗng, là tiếng Nhật | `EMPTY_TRANSCRIPT` |
| Chunk và trích dẫn thông tin quan trọng ánh xạ được về đúng lời thoại | `CHUNK_UNMAPPED`, `QUOTE_UNMAPPED` |
| Không có đường dẫn file không an toàn (`../`, đường dẫn tuyệt đối, ổ đĩa, `file:`, ký tự điều khiển, trường `path` ngoài `audio/` / `images/`) | `UNSAFE_PATH` |
| Không trùng lặp nội dung (bản chép: ERROR cho bản sau; gần trùng: REVIEW) | `DUPLICATE_CONTENT`, `NEAR_DUPLICATE` |
| Không mâu thuẫn metadata: spec với bài; id với dạng đề; `optionPresentation`; cấp N3; nhãn người nói với giới tính; bản nháp tự nhận APPROVED; skill tags | `METADATA_CONFLICT` |
| Bản dịch không phải tiếng Việt | `TRANSLATION_LANGUAGE` (REVIEW) |
| Các kiểm tra định dạng của generator, chạy lại độc lập (thứ tự `audioScript`, dẫn chứng…) | `FORMAT` |

**Phát hiện gần trùng** (`similarity.py`):
- **Cách so:** n-gram 3 ký tự sau khi chuẩn hóa (NFKC, katakana đổi sang hiragana, bỏ dấu câu). Điểm = max(Jaccard, 0,9 × containment).
- **Phạm vi so:** chỉ lời của nhân vật và các phương án. Lời dẫn và câu hỏi là khuôn mẫu lặp lại có chủ đích nên không so.
- **Ngưỡng:** ≥ 0,85 là trùng; ≥ 0,55 là gần trùng. Đo trên b001, hai bài khác nhau giống nhau nhiều nhất là 0,435; một bản chỉ đổi vài từ đạt ≥ 0,55.
- **So với kho đã duyệt:** mỗi bài còn được so với mọi bài trong `local-content/listening-approved/*.json`.
- **Embedding:** không dùng, vì sẽ cần tải model hoặc gọi API trả phí cho một kho chỉ vài trăm bài. Có sẵn tham số `embedder` để gắn vào sau.

## Lớp 2: AI reviewer (`ai_review.py`)

**Pha 1, giải mù:** reviewer chỉ nhận đúng những gì người học nghe và thấy:
- các lời thoại theo thứ tự phát, kèm nhãn người nói;
- câu hỏi và các phương án;
- với 発話表現: mô tả tranh.

Reviewer **không** nhận đáp án, giải thích, phản hồi từng phương án, dẫn chứng, thông tin quan trọng, chunk, danh sách trọng tâm, bản dịch hay tiêu đề. Nó trả về:
- phương án chọn và độ tin cậy;
- các câu quyết định đáp án;
- phương án khác cũng bảo vệ được (nếu có);
- có giải được hay không.

**Pha 2, phê bình:** một request **mới, không có lịch sử**, nhận toàn bộ bản nháp, đáp án của generator và kết quả pha 1, rồi chấm 1–5 cho 11 tiêu chí:
- chính xác tiếng Nhật, ngữ pháp, độ tự nhiên, phù hợp N3;
- tính duy nhất của đáp án, dẫn chứng, chất lượng distractor;
- bản dịch tiếng Việt, chất lượng giải thích, chất lượng chunk, phù hợp dạng đề JLPT.

Pha này cũng liệt kê vấn đề (critical / major / minor) và đưa ra verdict (approve / revise / reject).

**Quy tắc quyết định** (`decision.py`):
- Có lỗi quy tắc → `REJECTED`.
- Chuyển `NEEDS_REVIEW` khi có bất kỳ điều nào sau:
  - không có hoặc không chạy được AI review;
  - pha 1 chọn khác đáp án, hoặc không giải được;
  - có phương án khác cũng bảo vệ được;
  - độ tin cậy < 0,7;
  - verdict reject, có vấn đề critical, hoặc có điểm ≤ 2 (bài được đánh dấu `aiRecommendsReject`, người vẫn là người quyết);
  - verdict revise, có vấn đề major, hoặc có điểm 3;
  - lớp 1 có phát hiện mức REVIEW.
- Còn lại → `VALIDATING (awaiting-signoff)`.

**Provider:**
- `manual`: đọc `<lessonId>.blind.json` và `<lessonId>.critique.json` do người hoặc **một phiên Claude riêng** viết từ prompt đã xuất. File critique chỉ được dùng khi file blind đã có.
- `anthropic`: Claude API, hai request structured output riêng biệt; cần `--allow-paid` và API key như `generate.py`.
- `scripted`: dùng cho test.

**Cùng một LLM vừa sinh vừa review:** khi generator và reviewer cùng họ model (vd. bản nháp do Claude Code viết và reviewer cũng là Claude), mỗi lần review ghi `sameModelFamily: true` cùng giới hạn, và báo cáo in giới hạn đó:
- Hai pha là các request riêng, nên reviewer không thấy prompt hay lập luận của generator, và giải đề trước khi biết đáp án.
- Nhưng hai bên vẫn có thể có **cùng điểm mù**: lỗi mà generator mắc tự nhiên có thể cũng trông tự nhiên với reviewer.
- Vì vậy AI review chỉ là bằng chứng tham khảo, và bước lấy mẫu của người là bắt buộc.

## Lấy mẫu cho người kiểm (`sampling.py`)

AI reviewer **không phải bằng chứng tuyệt đối**, nên:
- **Bài `NEEDS_REVIEW`:** người duyệt **toàn bộ**.
- **Bài qua cả hai lớp:** chỉ được chấp nhận sau khi người kiểm một **mẫu**:
  - cỡ mẫu = max(5, ⌈30 % × số bài đủ điều kiện⌉), nên batch nhỏ thì kiểm hết;
  - phân tầng: mỗi dạng đề có ít nhất 1 bài;
  - luôn đưa vào mẫu các bài "đạt sát": độ tin cậy giải mù < 0,9 hoặc có điểm 3;
  - chọn ngẫu nhiên có seed, ghi trong `review/sample.json`.
- **Tiêu chí chấp nhận c = 0:**
  - mọi bài trong mẫu đều được duyệt → người ký phần còn lại (`approve-batch`), mỗi bài ghi một sự kiện `human:<id>` kèm danh sách mẫu;
  - có **một** bài trong mẫu bị từ chối hoặc trả về sửa → toàn bộ phần còn lại chuyển `NEEDS_REVIEW` để duyệt từng bài.
- **Người duyệt:** khai báo trong `local-content/listening-reviewers.json` (không commit; mẫu ở `data/reviewers.example.json`). Chỉ ghi id và năng lực tự khai (người bản ngữ, JLPT N1…), không ghi thông tin cá nhân. `canApprove: false` thì chỉ được từ chối hoặc trả về sửa.
- **Điều chỉnh tỷ lệ:** tỷ lệ mẫu đặt cao vì pipeline còn mới. Chỉ hạ khi đã có số liệu của nhiều batch; kết quả các mẫu nằm trong ledger và báo cáo.

## Cổng vào production

`review.py export` (`workflow.approved_lessons`) chỉ xuất bài có trạng thái cuối là `APPROVED` **và** nội dung hiện tại có đúng `contentSha256` đã duyệt. Mỗi bài xuất ra kèm toàn bộ lịch sử phê duyệt.

File `local-content/listening-approved/<batch>.json` là đầu vào **duy nhất** cho các bước sau: sinh audio, rồi dựng gói (`review.status = APPROVED`, `reviewedBy`). Phía app, bộ nhập gói bản release cũng từ chối mọi bài không `APPROVED` hoặc thiếu người duyệt (giai đoạn 2), nên có hai lớp chặn độc lập.

## CLI

```bash
B=local-content/listening-drafts/b001
python3 tools/listening_ai/review.py validate  --batch-dir $B                      # lớp 1 (+ lớp 2 nếu có reviewer)
python3 tools/listening_ai/review.py validate  --batch-dir $B --reviewer manual --manual-review-dir DIR --manual-model claude-xyz
python3 tools/listening_ai/review.py validate  --batch-dir $B --reviewer anthropic --allow-paid   # trả phí: chỉ khi được duyệt
python3 tools/listening_ai/review.py prompts   --batch-dir $B --phase blind                       # xuất prompt giải mù
python3 tools/listening_ai/review.py prompts   --batch-dir $B --phase critique --manual-review-dir DIR   # chỉ bài đã có blind
python3 tools/listening_ai/review.py sample    --batch-dir $B --seed 1
python3 tools/listening_ai/review.py record    --batch-dir $B --lesson n3l-task-b001-001 --reviewer RID --decision approve --note "…"
python3 tools/listening_ai/review.py approve-batch --batch-dir $B --reviewer RID
python3 tools/listening_ai/review.py export    --batch-dir $B
python3 tools/listening_ai/review.py report    --batch-dir $B                                     # review/validation-report.{json,md}
```

Mã thoát: `0` là đạt, `2` là lỗi cấu hình hoặc thao tác (người duyệt chưa đăng ký, chưa có mẫu…).

**Báo cáo** `review/validation-report.{json,md}`:
- số bài theo trạng thái và số bài sẵn sàng cho production;
- kế hoạch lấy mẫu;
- các giới hạn;
- từng bài: trạng thái, lý do, phát hiện của lớp 1, kết quả lớp 2 (đáp án giải mù so với đáp án gốc, độ tin cậy, điểm 11 tiêu chí, vấn đề, verdict, có cùng họ model không), số sự kiện trong lịch sử, có trong mẫu không.

## Kết quả trên dữ liệu thật (2026-12-10)

**Batch b001 (25 bài):**
- Lớp 1: 0 ERROR, 0 REVIEW, 4 INFO (4 mẫu ngữ pháp mục tiêu cố ý không dùng). Không có cặp gần trùng.
- Lớp 2: **chưa chạy**. Không có API key, gọi API trả phí chưa được phép, và tôi không tự review nội dung do chính mình viết trong cùng một context: như vậy không phải review độc lập.
- Kết quả: cả 25 bài ở `NEEDS_REVIEW` ("chưa có AI review, cần người duyệt toàn bộ"); 0 bài APPROVED, 0 bài xuất ra.
- Prompt giải mù cho cả 25 bài đã được xuất ở `review/prompts/blind/`, sẵn sàng cho một reviewer độc lập.

**Batch cố ý sai** (8 bài, chạy qua CLI): 6 bài REJECTED, đúng mã lỗi từng bài:
- `ANSWER_MISSING`, `UNSAFE_PATH`, `SPEAKER_ID`, `CHUNK_UNMAPPED`, `METADATA_CONFLICT`;
- bản chép nguyên văn dưới id mới bị `DUPLICATE_CONTENT`.

2 bài NEEDS_REVIEW: bản gốc của cặp trùng, và bài có bản dịch không phải tiếng Việt.

## Giới hạn

- Lớp 1 không đánh giá được nghĩa, độ tự nhiên, hay đáp án có thật sự duy nhất.
- AI reviewer có thể sai, nhất là khi cùng họ model với generator. Nó chỉ chuyển bài sang trạng thái chờ người ký, không bao giờ tự duyệt.
- Phát hiện gần trùng theo ký tự không bắt được bài diễn đạt lại bằng từ khác.
- Mẫu đạt chỉ là ước lượng; bài ngoài mẫu vẫn có thể có lỗi. Vì vậy cần ghi kết quả mẫu qua nhiều batch trước khi hạ tỷ lệ.
- Phần audio (TTS, phát âm, trọng âm, tốc độ) chưa có nên chưa được kiểm. Bước kiểm audio thuộc mốc sau.
