# Knowledge Base nghe JLPT N3 (`tools/listening_ai`)

Giai đoạn 3.1. Knowledge Base (KB) là nguồn tham chiếu cho AI khi sinh nội dung luyện nghe N3: từ vựng, ngữ pháp, Kanji, câu ví dụ, trợ từ, từ nối, mẫu nói rút gọn, cách nói lịch sự và thân mật, chủ đề hội thoại, các cặp dễ nghe nhầm, mẫu câu hỏi của 5 dạng đề, các dạng distractor và thang độ khó nội bộ 1–5.

Công cụ chỉ dùng thư viện chuẩn Python (3.10 trở lên). Không gọi mạng, không gọi AI API.

Pipeline sinh bài nghe từ KB (giai đoạn 3.2) có tài liệu riêng ở [GENERATION.md](GENERATION.md). Kiểm định hai lớp và duyệt (giai đoạn 3.3) ở [REVIEW.md](REVIEW.md). Sinh audio cho bài đã APPROVED (giai đoạn 4.1) ở [AUDIO.md](AUDIO.md). Đóng gói `.n3lpack` cho app (giai đoạn 4.2) ở [PACK.md](PACK.md).

## Nguyên tắc

- **Không sửa dữ liệu học tập gốc.** Build chỉ đọc `app/src/main/assets/content/*.json` (và KANJIDIC2 cục bộ nếu có). Test kiểm SHA-256 của các gói trước và sau khi build.
- **Cấp độ luôn là ước lượng.** Mỗi bản ghi có `level: {"estimate", "basis", "official": false}`. Từ 2010 JLPT không công bố danh sách từ vựng hay ngữ pháp chính thức. Không bản ghi nào được gắn nhãn chính thức, kể cả dữ liệu tự soạn.
- **Quyền sử dụng do người quyết định.** `data/source_rights.json` xếp từng nguồn vào một trong bốn loại quyền và ghi rõ có được dùng để sinh bài hay không (`usableForGeneration`). Nguồn không có trong file đó thì không được dùng để sinh bài.
- **Dữ liệu tự soạn ghi rõ nguồn.** Các mục trong `data/curated/` có nguồn `n3sensei-listening-kb` (N3 Sensei tự soạn, chưa kiểm duyệt chuyên môn), cấp độ có `basis: "curator-estimate"`.

## Chạy

```bash
# Build vào local-content/listening-kb/ (không commit: có dữ liệu bên thứ ba chưa xác minh quyền)
python3 tools/listening_ai/build_kb.py

# Thư mục khác, bỏ KANJIDIC2, thêm nguồn bổ sung
python3 tools/listening_ai/build_kb.py --out /tmp/kb --no-kanjidic --import path/to/manifest.json

# Test
python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests
```

Mã thoát: `0` nếu hợp lệ, `1` nếu validator có lỗi (báo cáo vẫn được ghi), `2` nếu một manifest import bị từ chối.

Đầu ra:

| File | Nội dung |
|---|---|
| `knowledge_base.json` | `format: n3sensei-listening-kb`, `formatVersion: 1`; `inputs` (SHA-256 từng file đầu vào), `sources`, `records`. Không có timestamp: cùng đầu vào thì cùng byte. |
| `report.json`, `report.md` | Số bản ghi theo loại và cấp, theo nguồn và quyền; số bản ghi đã gộp; cảnh báo; **dữ liệu còn thiếu**; từ then chốt của chủ đề chưa có trong KB. |

Đọc KB từ Python: `listening_kb.build.load_kb(path)`. Pipeline sinh bài nên chỉ đưa vào prompt các bản ghi có `metadata.usableForGeneration == true`.

## Luồng build

`listening_kb/build.py`: trích xuất → chuẩn hóa → khử trùng lặp → nối chủ đề với từ vựng → kiểm tra → ghi file.

1. **Trích xuất** (`extract.py`) từ các gói nội dung của app:
   - từ vựng, ngữ pháp, Kanji, câu ví dụ;
   - từ minh họa của gói Kanji (vd. 注意 / ちゅうい) cũng thành bản ghi từ vựng; cách đọc lấy từ `origin.reading`, nếu thiếu thì lấy từ furigana;
   - tùy chọn KANJIDIC2 (`local-content/n2-kanji/kanjidic2.xml.gz`, CC BY-SA 4.0): Kanji có cấp JLPT **cũ** (trước 2010), quy đổi gần đúng 4→N5, 3→N4, 2→N3, 1→N1. Cấp cũ 2 trải trên cả N3 và N2, nên N3 ở đây chỉ là xấp xỉ.
2. **Dữ liệu biên soạn** (`curated.py`): mọi file `data/curated/*.json`.
3. **Import nguồn bổ sung** (`importers.py`): xem mục bên dưới.
4. **Chuẩn hóa** (`normalize.py`):
   - văn bản hiển thị: NFKC, thống nhất dấu `〜`, gộp khoảng trắng;
   - khóa so sánh (chỉ dùng để tìm trùng): katakana đổi sang hiragana, bỏ khoảng trắng, `〜` và dấu câu.
5. **Mã bản ghi** (`ids.py`) được suy ra từ nội dung, nên cùng một từ đến từ hai nguồn có cùng id:
   - `voc-…` = hash(khóa chữ viết, cách đọc hiragana);
   - `grm-…` = hash(mẫu ngữ pháp);
   - `kan-<mã unicode>` cho Kanji;
   - `exm-…` cho câu ví dụ;
   - mục biên soạn dùng id đặt tay có tiền tố theo loại (`prt-`, `con-`, `ctr-`, `reg-`, `topic-`, `cfs-`, `qtp-`, `dst-`, `diff-`).
6. **Khử trùng lặp** (`dedupe.py`):
   - gộp nguồn và tag;
   - nguồn dùng được để sinh bài được ưu tiên giữ chữ, cách đọc và nghĩa; nghĩa khác được giữ ở `metadata.altMeaningsVi`;
   - cấp độ lấy mức **dễ hơn**, mọi ước lượng lưu ở `metadata.levelEvidence`.
7. **Kiểm tra** (`validate.py`): xem mục bên dưới.

## Mô hình bản ghi

```jsonc
{
  "id": "voc-0058cbe81c", "kind": "vocabulary",
  "text": "再び", "reading": "ふたたび", "meaningVi": "Lại một lần nữa",
  "level": {"estimate": "N3", "basis": "source-label", "official": false},
  "tags": ["from:app-pack", "from:kanji-example"],
  "sources": [{"sourceId": "n3pdf-kanji", "itemId": "n3k-x-18-004", "pack": "n3-kanji"}, {"sourceId": "n2apkg-deck", "itemId": "…", "pack": "n2-vocab"}],
  "metadata": {"levelEvidence": [{"estimate": "N3", "basis": "source-label", "sourceId": "n3pdf-kanji"}, {"estimate": "N2", "basis": "source-label", "sourceId": "n2apkg-deck"}],
               "usableForGeneration": true, "examples": ["exm-…"], "kanji": ["kan-518d"]}
}
```

`kind` gồm: `vocabulary`, `grammar`, `kanji`, `example`, `particle`, `connector`, `contraction`, `register`, `topic`, `confusable`, `question_template`, `distractor`, `difficulty_rule`.

`level.basis` gồm:
- `source-label`: nguồn xếp mục này vào cấp đó (giáo trình, bộ thẻ, tài liệu);
- `kanjidic2-old-jlpt`: cấp JLPT cũ của KANJIDIC2, đã quy đổi;
- `curator-estimate`: ước lượng của người biên soạn;
- `import-declared`: do manifest import khai báo;
- `derived`: suy từ bản ghi liên quan, vd. câu ví dụ của một từ N3;
- `unknown`.

`sources[].sourceId` trỏ tới `sources` của KB, kèm `rights`, `license`, `licenseVerified`, `usableForGeneration` và `origin` (`app-pack:<file>`, `curated`, `import:<manifest>`, `file:<…>`).

## Nội dung biên soạn (`data/curated/`)

| File | Loại | Nội dung chính trong `metadata` |
|---|---|---|
| `particles.json` | particle | `listening` (điểm cần chú ý khi nghe), `examples` |
| `connectors.json` | connector | `function` (addition, contrast, sequence, decision…), `register`, `listening` |
| `contractions.json` | contraction | `full` (dạng đầy đủ), `example` |
| `registers.json` | register | `type: verb-forms` (casual / polite / honorific / humble) hoặc `type: function` (`forms` cho nhờ vả, xin phép, mời, từ chối…) |
| `topics.json` | topic | `situations`, `places`, `speakers`, `keyVocabulary` (được nối thành `keyVocabularyIds` khi build), `questionTypes`. Có đời sống, trường học, công việc, giao thông, mua sắm, cộng thêm sức khỏe và sở thích/sự kiện |
| `confusables.json` | confusable | `contrastType` (long-vowel, sokuon, voicing, youon, moraic-n, pitch, homophone, number, negation), `members`, `cue`. So theo **âm**, khác Contrast Lab vốn so theo nghĩa |
| `question_templates.json` | question_template | `questionType`, `optionCount`, `optionPresentation`, `flow`, `answerFocus`, `commonDistractors`. Tự soạn theo cấu trúc chung của đề, **không** chép đề thật |
| `distractors.json` | distractor | `appliesTo`, `mechanism`, `example`, `guard` (điều kiện để phương án sai vẫn chắc chắn sai) |
| `difficulty_rules.json` | difficulty_rule | `criteria` theo 8 chiều: tốc độ nói, độ dài, số lượt, tỷ lệ từ trên N3, số mẫu rút gọn, số distractor được nhắc tới, số lần đổi thông tin, mức suy luận |

**Thang độ khó** (`listening_kb/difficulty.py`) là thang nội bộ của N3 Sensei, không phải của JLPT. Cách tính:
- mỗi chiều lấy mức thấp nhất mà ngưỡng của mức đó còn chứa giá trị;
- mức tổng = max(trung vị, mức cao nhất − 1).

Ngưỡng nằm trong file dữ liệu và là ước lượng ban đầu, cần hiệu chỉnh bằng dữ liệu người học. Ví dụ dùng:

```python
from listening_kb.difficulty import assess
assess({"speechRate": 6.8, "durationSec": 45, "turns": 7, "mentionedDistractors": 2, "infoChanges": 1, "inference": "medium"}).level  # 3
```

## Kiểm tra (`validate.py`)

**Lỗi** (build trả mã 1):
- id trùng hoặc sai tiền tố theo loại;
- thiếu chữ;
- cấp độ không thuộc N5–N1;
- có cấp độ mà không có `basis`;
- nguồn chưa đăng ký;
- tag sai mẫu;
- cách đọc không phải kana trong dữ liệu tự soạn hoặc import;
- tham chiếu hỏng (câu ví dụ, distractor);
- mẫu câu hỏi sai số phương án hoặc cách trình bày so với `docs/listening/listening-pack.schema.json` (`x-n3sensei-rules`, file dùng chung với app);
- thiếu mẫu câu hỏi cho một trong 5 dạng;
- thang độ khó không phải 1..5 tăng dần.

**Cảnh báo** (ghi vào báo cáo): mục không có cấp, không có nghĩa, từ không có cách đọc, cách đọc không phải kana trong **dữ liệu nguồn**. Dữ liệu nguồn chỉ được báo cáo, không bao giờ bị viết lại.

## Thêm nguồn bổ sung (import)

Dùng khi có nguồn được phép sử dụng, vd. danh sách từ hoặc ngữ pháp N5/N4 mà repository đang thiếu.

1. Tạo manifest theo `examples/import-manifest.example.json`, kèm CSV theo `examples/import-records.example.csv` (cột `kind,text,reading,meaning_vi,level,tags,note`; tag cách nhau bằng `;`), hoặc ghi `records` ngay trong manifest.
2. Bắt buộc có `source.id` (không trùng tiền tố của nguồn có sẵn), `source.name`, `source.license` và `source.licenseVerified`. Manifest thiếu những trường này bị từ chối toàn bộ.
3. Đặt manifest vào `local-content/listening-kb/imports/` (tự được import) hoặc truyền `--import`.
4. **Thêm một rule vào `data/source_rights.json`** sau khi đã xác minh quyền. Chưa có rule thì dữ liệu vẫn vào KB nhưng `usableForGeneration = false`, và báo cáo cảnh báo điều này.

Chỉ import được các loại nội dung: vocabulary, grammar, kanji, example, particle, connector, contraction, confusable. Cấp độ trong file import được ghi là `import-declared`, vẫn không phải cấp chính thức. Mục trùng với dữ liệu có sẵn được gộp, giữ cả hai nguồn.

## Dữ liệu hiện có và còn thiếu (build 2026-12-10)

**Có**, khoảng 10.358 bản ghi sau khi gộp 1.355 bản trùng, có dùng KANJIDIC2 cục bộ:
- Từ vựng 4.765:
  - 1.977 bản ghi cấp N3: Mimikara N3, chưa xác minh quyền; và từ minh họa Kanji của N3.pdf, chủ dự án có quyền;
  - 2.788 bản ghi cấp N2: bộ Anki N2, chưa xác minh quyền;
  - 1.239 từ dùng được để sinh bài.
- Ngữ pháp: 178 mẫu N3 (tự soạn và N3.pdf, dùng được) và 106 mẫu N2 (chưa xác minh quyền).
- Kanji: 2.232 chữ, có cấp N5/N4 ước lượng từ KANJIDIC2 cũ.
- Câu ví dụ: 2.900, trong đó 1.271 câu tự soạn dùng được.
- 170 mục biên soạn riêng cho nghe.

**Còn thiếu** (cũng in trong `report.md`):
- **Từ vựng và ngữ pháp N5, N4:** không có trong repository. Cần nguồn có quyền dùng, nhập qua cơ chế import.
- **Từ vựng N3 dùng được để sinh bài** chỉ khoảng 1.239 từ. Danh sách Mimikara N3 (880 từ) là tài liệu thương mại chưa có giấy phép nên mặc định không dùng.
- **Trọng âm, tần suất trong văn nói, corpus hội thoại có audio:** không có nguồn.
- **Một số từ then chốt của chủ đề** chưa có trong KB (vd. 切符, 宿題, 部長); hầu hết là từ N5/N4, xem `report.md`.

## Cấu trúc thư mục

```
tools/listening_ai/
├─ build_kb.py               CLI build
├─ listening_kb/             records, normalize, ids, sources, extract, curated, importers, dedupe, validate, difficulty, build
├─ data/source_rights.json   quyết định quyền theo nguồn
├─ data/curated/*.json       nội dung biên soạn cho nghe
├─ audio.py + listening_audio/  pipeline audio (AUDIO.md); data/voices.json: cấu hình giọng
├─ pack.py + listening_pack/    gói .n3lpack cho app (PACK.md)
├─ examples/                 mẫu manifest + CSV import
└─ tests/                    unittest (không mạng, không API)
```

Liên quan:
- `docs/listening/listening-pack.schema.json`: định dạng gói bài nghe, dùng chung với app;
- `tools/content/listening/pack_schema.py`: kiểm gói nghe ở phía Python;
- `docs/LISTENING_ARCHITECTURE.md` §9: pipeline sinh nội dung.
