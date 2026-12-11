# Hướng dẫn tạo nội dung nghe (từ bản nháp đến bài đã duyệt có audio)

Cập nhật 2026-12-11. Hướng dẫn này đi theo thứ tự công việc. Chi tiết từng lệnh nằm ở:
- [`tools/listening_ai/README.md`](../tools/listening_ai/README.md): Knowledge Base;
- [`GENERATION.md`](../tools/listening_ai/GENERATION.md): sinh bản nháp;
- [`REVIEW.md`](../tools/listening_ai/REVIEW.md): kiểm định hai lớp và người duyệt;
- [`AUDIO.md`](../tools/listening_ai/AUDIO.md): sinh audio;
- [`PACK.md`](../tools/listening_ai/PACK.md): đóng gói.

Bước đóng gói, cài vào app và build APK nằm ở [CONTENT_PACK_GUIDE.md](CONTENT_PACK_GUIDE.md).

```
Knowledge Base → plan (spec) → run (bản nháp) → validate (lớp 1 + lớp 2) → qa.py + lấy mẫu cho người
  → người duyệt (record / approve-batch) → export (chỉ APPROVED) → audio.py build → pack.py build → app
```

## 0. Nguyên tắc

- **Chỉ bài APPROVED bởi người duyệt có tên mới vào được gói production.** `pack.py build` (không có `--test-only`) và bản release của app đều từ chối bài khác.
- **AI reviewer chấp nhận không có nghĩa là bài tốt.** Lớp 2 chỉ là bộ lọc. Chất lượng được chứng minh bằng người duyệt và bằng lấy mẫu (§5).
- **Không gọi API trả phí nếu ngân sách chưa được duyệt.** Mọi lệnh gọi Anthropic đều cần `--allow-paid` và biến môi trường `ANTHROPIC_API_KEY`. Khóa không bao giờ được ghi vào repo hay vào file cấu hình được commit.
- Bản nháp, audio và gói nằm trong `local-content/`, thư mục này bị git ignore. Chỉ có code, schema, test và tài liệu được commit.
- Không tạo dữ liệu giả để đạt chỉ tiêu. Báo cáo số lượng thật (xem LISTENING_TEST_REPORT §7).

## 1. Chuẩn bị máy

- Python 3.10+; `pip install jsonschema` (dùng cho `qa.py` và test schema).
- `ffmpeg` và `ffprobe` có libopus (cho audio).
- Giọng đọc tiếng Nhật thật: **VOICEVOX Nemo** chạy bằng Docker chính thức, bản CPU, chỉ mở `127.0.0.1:50021`; không cần API key:
  ```bash
  docker run -d --name n3s-nemo --rm -p 127.0.0.1:50021:50121 --cpus=8 --memory=4g voicevox/voicevox_nemo_engine:cpu-latest
  ```
  Lý do chọn giọng, điều khoản và credit ("VOICEVOX Nemo"; cấm dùng audio cho học máy) xem `tools/listening_ai/AUDIO.md`. Open JTalk vẫn là phương án dự phòng.
- Chạy test pipeline: `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests`. Không dùng pytest, vì cấu trúc package của thư mục không hợp với pytest.

## 2. Tạo kế hoạch lô (spec)

```bash
cd tools/listening_ai
python3 generate.py plan --batch b002 --type all --count 5 --difficulty 3 --seed 12
```

- Mỗi spec gồm dạng đề, độ khó, chủ đề, văn phong, từ vựng và ngữ pháp mục tiêu lấy từ Knowledge Base. Kết quả ghi vào `local-content/listening-drafts/b002/specs.json`.
- Muốn lấp chỗ thiếu mà app báo, dùng báo cáo content gap: màn **Hồ sơ kỹ năng nghe** → Xuất, tạo `Android/data/com.n3sensei.app/files/reports/listening-content-gaps.json`. Đọc mục `gaps` (kỹ năng, dạng, độ khó còn thiếu) rồi chạy `plan` với `--type`, `--difficulty` và `--topic` tương ứng.

## 3. Sinh bản nháp

Có ba provider:

| Provider | Khi nào | Lệnh |
|---|---|---|
| `mock` | Thử pipeline, test | `generate.py run --batch b002 --type all --count 5 --seed 12 --provider mock` |
| `manual` | Người hoặc một trợ lý viết bài theo prompt (không tốn API) | `generate.py prompts --batch b002 …` → viết JSON vào một thư mục → `generate.py run --specs …/specs.json --provider manual --manual-dir DIR` |
| `anthropic` | Sinh tự động, **chỉ khi đã duyệt ngân sách** | `generate.py run --specs …/specs.json --provider anthropic --allow-paid` |

- Có retry, timeout, giới hạn sinh lại (`--max-regenerations`), chạy tiếp được khi bị ngắt (resume) và ghi log vào `events.jsonl`.
- Bản nháp hỏng schema được sinh lại; vượt giới hạn thì bị bỏ và ghi vào `report.json`.
- **Lưu ý:** `generate.py validate --batch-dir` chỉ đọc thư mục lô do `run` tạo ra. Bản nháp viết tay phải được nhập qua `run --provider manual` trước.

**Giới hạn hiện tại:** pipeline sinh bài và câu hỏi (5 dạng đề, kể cả 即時応答), transcript, bản dịch và chunk của câu. Pipeline **chưa sinh `chunkDrills` (Luyện nghe theo cụm) và `dictations` (Nghe chép chính tả)**. Hai loại bài tập này phải được viết thêm vào bài theo schema (`$defs/chunkDrill`, `$defs/dictation` trong `docs/listening/listening-pack.schema.json`). Gói mẫu debug có các mục này viết tay. Muốn đạt 50 + 50 bài tập thì cần thêm một bước sinh và kiểm định cho chúng (đề xuất ở LISTENING_ROADMAP).

## 4. Kiểm định tự động (lớp 1 + lớp 2)

```bash
python3 review.py validate --batch-dir local-content/listening-drafts/b002 --reviewer none      # chỉ lớp 1
python3 review.py validate --batch-dir … --reviewer manual --manual-review-dir R --manual-model <tên>
python3 review.py validate --batch-dir … --reviewer anthropic --allow-paid                      # trả phí
python3 review.py report   --batch-dir …
```

- **Lớp 1 (quy tắc):**
  - schema, đúng dạng đề;
  - đáp án nằm trong phương án, phương án không trùng;
  - bằng chứng trỏ đúng dòng transcript;
  - độ dài và tốc độ;
  - từ vựng và ngữ pháp ngoài cấp N3;
  - furigana;
  - giọng và vai đọc.
- **Lớp 2 (AI reviewer):** làm bài "mù" trước (không xem đáp án), sau đó mới phê bình. Reviewer cùng họ model với bên sinh bài bị đánh dấu.
- **Trạng thái sau kiểm định:** REJECTED, NEEDS_REVISION, NEEDS_REVIEW, AUTO_PASSED. Không có trạng thái nào là APPROVED; chỉ người duyệt mới đặt được APPROVED.

## 5. Kiểm tra độc lập và lấy mẫu cho người: `qa.py`

`qa.py` không tin kết luận của validator hay reviewer. Script tự tính lại các chỉ số từ dữ liệu:

```bash
python3 qa.py metrics --batch-dir local-content/listening-drafts/b002 --json out/qa-b002.json
python3 qa.py metrics --archive local-content/listening-packs/n3-listening-core-v1.n3lpack --json out/qa-pack.json
```

| Nhóm | Kiểm tra |
|---|---|
| schema | `pack.json` / bản nháp theo `docs/listening/*.schema.json` (jsonschema) |
| integrity | manifest sha256 từng file, đường dẫn không an toàn, file thừa hoặc thiếu |
| answers | đáp án có trong phương án; ID và nội dung phương án không trùng; dòng bằng chứng tồn tại; **lệch vị trí đáp án** (một vị trí chiếm > 1,5/k khi n ≥ 2k) |
| duplicates | Jaccard 3-gram ký tự giữa các transcript: ≥ 0,85 là trùng, ≥ 0,55 là gần trùng |
| audio | sha256 và độ dài thật (ffprobe) so với `durationMs`, sai số ±150 ms; file nào không giải mã được |
| alignment | segment nằm trong độ dài audio, câu theo đúng thứ tự, chunk nằm trong câu |
| generation / validator | tỷ lệ sinh thành công, số lần sinh lại, tỷ lệ bị loại theo lý do |

```bash
python3 qa.py sample --batch-dir … --seed 7 --per-cell 1 --out out/sample-b002.md
```

- Mẫu được phân tầng theo **dạng đề × độ khó**, và luôn có ít nhất một bài cho **mỗi giọng** (`listening_audio.voices.assign`).
- File markdown là phiếu kiểm tra bằng tiếng Việt. Người duyệt nghe audio, đọc transcript và tự làm bài trước khi xem đáp án; sau đó kiểm tra đáp án duy nhất, phương án nhiễu hợp lý, độ tự nhiên, cấp N3, bản dịch và phát âm của giọng.
- **Quy tắc chấp nhận lô:** bất kỳ bài nào trong mẫu bị loại thì không dùng `approve-batch`; người duyệt phải xem toàn bộ lô.

## 6. Người duyệt

- Danh sách người duyệt nằm ở `local-content/listening-reviewers.json`, theo mẫu `data/reviewers.example.json`. Không ghi email hay thông tin cá nhân; chỉ dùng mã người duyệt.

```bash
python3 review.py sample        --batch-dir … --seed 1
python3 review.py record        --batch-dir … --lesson b002-task-01 --reviewer rv1 --decision approve --note "…"
python3 review.py approve-batch --batch-dir … --reviewer rv1     # chỉ khi mọi bài trong mẫu đã approve
python3 review.py export        --batch-dir … --out local-content/listening-approved/b002.json
```

- Quyết định được ghi vào ledger, có thời điểm và người duyệt.
- `export` chỉ xuất bài APPROVED; đây là đầu vào duy nhất của audio production.

## 7. Sinh audio

```bash
python3 audio.py voices                                    # xem giọng được gán theo vai
python3 audio.py voices --approved local-content/listening-approved/b002.json --provider voicevox --check
python3 audio.py build --approved local-content/listening-approved/b002.json \
  --provider voicevox --voicevox-url http://127.0.0.1:50021 --format opus
python3 audio.py risks --approved …                        # câu có cách đọc dễ sai (số, từ đồng tự)
```

- Mỗi câu được tổng hợp riêng và lưu cache theo hash nội dung, giọng và tốc độ. Các câu được ghép với khoảng lặng; script ghi mốc thời gian cho câu, chunk, phương án và câu hỏi, rồi kiểm tra âm lượng, cắt tiếng và độ dài.
- **Định dạng:**
  - `opus`: mặc định, 32 kb/s, mono, 24 kHz;
  - `opus-speech`: 24 kb/s, chế độ voip, nhỏ hơn khoảng 25 %. Chỉ dùng khi đã nghe thử với giọng thật;
  - `m4a`: cho thiết bị cũ.
- **Giọng thật (VOICEVOX Nemo), 10 bài b001, opus 32k:**
  - tổng 489 giây audio, 1,69 MB (27,7 kb/s);
  - trung bình: 発話表現 27 giây / 82 KB, 即時応答 24 giây / 70 KB, ポイント 65 giây / 223 KB, 概要 70 giây / 242 KB, 課題 60 giây / 209 KB;
  - thời gian sinh: 306 giây từ đầu (CPU 8 nhân), 10 giây khi dựng lại từ cache;
  - ước tính 150 bài độc lập: khoảng 7.300 giây audio, khoảng 25 MB, khoảng 75 phút sinh.
- **Kiểm tra sau khi sinh** (`audio-report.md`): `READING_CHOSEN` (từ nhiều cách đọc: xác nhận ngữ cảnh), `READING_UNCONFIRMED` (tên riêng), `CHUNK_BOUNDARY_IN_SOUND` (nghe điểm cắt). Phiếu nghe cho người duyệt: `qa.py sample --archive <gói>`.
- **Dung lượng đo được trước đó** (audio mock, 25 bài của b001, opus 32k): tổng 1.315 giây, 5,4 MB, khoảng 33 kb/s thực tế. Bài 発話表現 hoặc 即時応答 trung bình khoảng 26 giây và 88 KB; bài 課題・ポイント・概要 trung bình 66–76 giây và 280–320 KB. Ước tính cho 150 bài độc lập: khoảng 29 MB với opus 32k, khoảng 22 MB với opus-speech. Luyện nghe theo cụm và Nghe chép chính tả dùng lại audio của bài, không tốn thêm dung lượng.
- `--provider mock` tạo âm giả để thử pipeline. Gói chứa audio mock chỉ build được với `--test-only`.

## 8. Đóng gói, cài, cập nhật kho

Xem [CONTENT_PACK_GUIDE.md](CONTENT_PACK_GUIDE.md).

## 9. Đếm nội dung: bài tập và nội dung độc lập

Một **nội dung độc lập** là một bài có transcript và audio riêng. Một **bài tập** là một thứ người học làm được: một câu hỏi theo dạng đề, một chunk drill hoặc một dòng dictation. Chunk drill và dictation dùng lại transcript và audio của bài, nên không được tính là nội dung độc lập. Khi báo cáo, luôn ghi cả hai con số, kèm trạng thái duyệt và loại audio (thật hay mock).

Lệnh đếm nhanh một gói:

```bash
python3 - <<'EOF' local-content/listening-packs/n3-listening-core-v1.n3lpack
import json, sys, zipfile, collections
p = json.loads(zipfile.ZipFile(sys.argv[1]).read("pack.json"))
c = collections.Counter(l["questionType"] for l in p["lessons"])
print("bài:", len(p["lessons"]), dict(c))
print("câu hỏi:", sum(len(l["questions"]) for l in p["lessons"]))
print("chunk drills:", sum(len(l.get("chunkDrills", [])) for l in p["lessons"]))
print("dictations:", sum(len(l.get("dictations", [])) for l in p["lessons"]))
print("APPROVED:", sum(l.get("review", {}).get("status") == "APPROVED" for l in p["lessons"]))
EOF
```
