# Dữ liệu N2: chuẩn hóa và tích hợp

Công cụ `tools/content/n2_anki/` chuyển bộ thẻ Anki "N2" của chủ dự án sang gói nội dung của app (`n3sensei-content-pack` v1), với `jlptLevel = "N2"`.

**Đã tích hợp (Room v21):**
- `n2-vocab.json` và `n2-grammar.json` (dataset `af82dd817c59abda`) được chép nguyên byte vào `app/src/main/assets/content/` và cài bằng bộ cài gói đi kèm app; xem mục "Tích hợp" bên dưới.
- Kanji N2 vẫn là gói `n2-kanji` v1 đang phát hành. Bản dựng lại từ bản xuất mới chỉ nằm ở staging, chờ quyết định.
- Khi `git` có hai file này, Web cũng tự nhập; nguồn chưa được duyệt sẽ bị Web chặn.

Dữ liệu N3 và thư mục nguồn N2 chỉ được đọc.

Phân tích ban đầu nằm ở `docs/N2_INTEGRATION_AUDIT.md`. Kết quả thực tế của lần chạy gần nhất nằm ở `docs/data/n2/VALIDATION.md`, do công cụ tự sinh.

## Chạy lại

```
python3 -I tools/content/n2_anki/build_dataset.py --kanjidic=local-content/n2-kanji/kanjidic2.xml.gz \
    N2-20261127002611 app/src/main/assets/content local-content/n2 docs/data/n2
python3 -I tools/content/n2_anki/test_pipeline.py      # 19 test của pipeline
python3 -I tools/content/n2_kanji/test_build_pack.py   # test của công cụ Kanji N2
./gradlew :app:testDebugUnitTest --tests '*N2StagedPacksTest*'   # validator của app trên gói staging
```

**Tùy chọn:**
- `--strict`: thoát với mã 1 nếu có bản ghi mức error.
- `--no-media-hash`: bỏ bước giải nén và kiểm tra 642 ảnh.

**Nguồn:** thư mục `.apkg` đã giải nén, hoặc chính file `.apkg`. `apkg.py` đọc được cả hai và không ghi gì vào nguồn.

**Không cần Anki.** Cần Python 3.10 trở lên, và module `zstandard` hoặc lệnh `zstd`.

**Chạy lại cho kết quả giống hệt từng byte:**
- không có timestamp, thứ tự cố định;
- file không đổi thì không ghi lại.

Vì vậy chạy nhiều lần không sinh bản ghi trùng.

## Đầu ra

| File | Ở đâu | Nội dung |
|---|---|---|
| `n2-vocab.json`, `n2-grammar.json` | `local-content/n2/` | Gói nội dung, dùng được ngay với `ContentPackImporter` (chưa đưa vào `BUNDLED_PACK_ASSETS`) |
| `kanji/n2-kanji.json`, `kanji/report.json` | `local-content/n2/` | Kanji N2 dựng lại từ bản xuất mới bằng `tools/content/n2_kanji` (staging; gói đang phát hành không bị thay) |
| `n2-dataset.json` | `local-content/n2/` | Mọi note: trường gốc (HTML), trường đã chuẩn hóa, vấn đề, trạng thái `included` / `excluded` |
| `media-manifest.json` | `local-content/n2/` | 642 file: tên, file thành viên, kích thước nén/giải nén, SHA-256 cả hai, định dạng, kích thước ảnh, đủ phần kết thúc hay không, note dùng nó |
| `validation-report.json`, `stats.json`, `review.tsv`, `manifest.json` | cả hai nơi | Báo cáo, số liệu trước/sau, danh sách cần kiểm tra, checksum |
| `n2-vocab.tsv`, `n2-grammar.tsv`, `VALIDATION.md` | `docs/data/n2/` | Bảng truy vết từng bản ghi và báo cáo dạng đọc |

**`manifest.json`** ghi lại:
- SHA-256 của nguồn (`collection.anki21b`, `media`, `meta`) và của bộ media;
- SHA-256 của từng file đầu ra;
- `datasetVersion`, là 16 ký tự đầu của hash các đầu ra.

Cùng `datasetVersion` nghĩa là cùng dữ liệu.

## Nhóm dữ liệu có thật trong nguồn

| Nhóm | Có | Ghi chú |
|---|---|---|
| Vocabulary | 1.229 note | deck `N2::Từ Vựng N2::Bài 01…10` |
| Kanji | 2.278 note | đã có gói `n2-kanji`; bản xuất mới được dựng lại vào staging |
| Grammar | 139 note | deck `N2::Ngữ Pháp N2::Chương 01…20` |
| Reading, Listening | 0 | không có deck đọc hiểu, không có audio |
| Exam questions | 0 | không có câu trắc nghiệm có đáp án. Câu điền chỗ trống của ngữ pháp chỉ có một đáp án, không có phương án nhiễu, nên không dựng thành bài tập. |
| Explanation | 139 | giải thích ngữ pháp nằm trong mặt sau (Ý nghĩa, Cách chia, Bối cảnh, Mẹo nhớ) |
| Media | 642 ảnh | không đưa vào gói |

Lịch sử ôn trong Anki (6.175 lượt) chỉ được đếm, không xuất.

## Quy tắc chuẩn hóa

Mỗi quy tắc chỉ sắp xếp lại những gì thẻ đã ghi. **Không có nghĩa, cách đọc, ví dụ, bản dịch hay đáp án nào được tạo thêm.** Chỗ nào không đọc chắc chắn được thì được báo, không đoán.

### Từ vựng

| Trường Anki | Gói | Quy tắc |
|---|---|---|
| `TuVung` | `expression` | HTML bỏ đi, NFC |
| `Hiragana` | `reading` | Tách phần chú thích ra: `あんてな • EN: antenna` → reading `あんてな`, `origin.english`. `おかす 【PHẠM】` → `origin.hanViet` (phần sau ` - ` vào `origin.readingNote`). Khoảng trắng trong cách đọc (`はらいもど す`) bị bỏ, kèm cờ. |
| | `furigana` | `{漢字|かな}` dựng từ chữ viết và cách đọc khi khớp được. Không khớp thì để trống (cờ `no-furigana-alignment`). |
| `YNghia` | `meaningVi` | Nhiều dòng thì nối bằng `; ` |
| `CauViDu` cùng `DichViDu` | `examples` | Ghép theo thứ tự dòng (bỏ dấu `・` đầu dòng), chỉ khi số câu bằng số bản dịch. Lệch thì không tạo ví dụ, và gắn cờ. |
| `BaiMuc`, tag, `HinhMinhHoa` | `origin.section`, `origin.ankiTags`, `origin.images` | Giữ nguyên; `partOfSpeech` để trống (bộ thẻ không có) |

### Ngữ pháp

Bộ thẻ không có trường riêng cho mẫu. Công cụ nhận 6 kiểu bố cục có thật trong bộ thẻ:

| Kiểu | Mẫu nằm ở đâu |
|---|---|
| `front-pattern` | Đầu mặt trước (`〜にしても 忙しい にしても…`) |
| `front-structure` | Đầu mặt trước, dạng `Vる + ことはない …` |
| `back-pattern` | Đầu mặt sau, mặt trước là câu có chỗ trống |
| `back-structure` | Đầu mặt sau, dạng cấu trúc |
| `back-pattern-line` | Một dòng riêng ở mặt sau |
| `structure-field` | Chỉ có trong trường Cách chia/Cấu trúc. Lấy từ đó và gắn cờ `pattern-from-structure`. |

**Nhãn:**
- Có hai kiểu nhãn: chữ (`Ý nghĩa:`, `Cách chia:`, `Dịch:`, `Bối cảnh:`, `Mẹo nhớ:`, `Ý nghĩa 1:`…) và emoji (🎯 nghĩa, 🇻🇳 dịch, 🔗 Cách nối, 🧠 Mẹo, 🎬 Bối cảnh, 🔄 Ví dụ khác, 👉 bản dịch, 💡 gợi ý ở mặt trước).
- Gói ghi `usage` = Bối cảnh / Sắc thái / Lưu ý, cộng với "Mẹo nhớ: …".

**Câu ví dụ:**
- Lấy từ câu đầy đủ ở mặt trước và "Ví dụ khác", kèm bản dịch.
- **Câu có chỗ trống `(....)` không bao giờ được tự điền đáp án.** Câu đó chỉ được giữ ở `origin.cloze`.
- Cách đọc viết trong ngoặc sau chữ Hán (`髪（かみ）`) được chuyển thành `{髪|かみ}`, áp cho cả dãy chữ Hán ngay trước ngoặc.

### Mức vấn đề

| Mức | Nghĩa |
|---|---|
| `error` | Không đưa vào gói |
| `warning` | Có trong gói nhưng cần người xem |
| `info` | Chỉ để biết |

`review.tsv` liệt kê mọi bản ghi `error` và `warning`, cùng các vấn đề media và Kanji.

**Các mức `error`:**
- lỗi encoding (ký tự thay thế, ký tự điều khiển, mojibake);
- thiếu từ, cách đọc hoặc nghĩa;
- ngữ pháp không tìm được mẫu, nghĩa hoặc cấu trúc;
- trùng `expression`+`reading`+`meaningVi` (validator của app cũng bỏ bản ghi này);
- trùng id với gói đi kèm.

## ID ổn định

| Loại | ID |
|---|---|
| Từ vựng | `n2v-v<id note Anki>` |
| Ví dụ từ vựng | `n2v-x-<id note>-<n>` |
| Bài từ vựng | `n2v-lNN` |
| Ngữ pháp | `n2g-g<id note>` |
| Ví dụ ngữ pháp | `n2g-x-<id note>-<n>` |
| Bài ngữ pháp | `n2g-lNN` |
| Gói | `n2-vocab`, `n2-grammar` |

- Id note Anki giữ nguyên qua các lần xuất (đã kiểm chứng: 2.278 note Kanji có cùng id ở hai bản xuất), nên id trong app không đổi khi dựng lại.
- Công cụ và `N2StagedPacksTest` kiểm tra rằng không id nào trùng với gói đi kèm (`mimikara-n3-*`, `n3g-*`, `n3k-*`, `illus-*`, `n2k-*`) hay trùng nhau.
- Thứ tự thẻ trong bài là vị trí gốc của thẻ trong deck. Với thẻ đã ôn, Anki lưu vị trí này là `pos` trong `cards.data`; `due` lúc đó đã thành số ngày. `apkg.py` đã được sửa để dùng `pos`.

## Thay đổi ở công cụ hiện có

| File | Thay đổi | Tương thích |
|---|---|---|
| `tools/content/n2_kanji/apkg.py` | Đọc được thư mục đã giải nén; xếp thẻ theo vị trí gốc (`pos`) thay vì `due` với thẻ đã ôn; thêm `media_member()` và `raw_member()` | Bộ thẻ chưa ôn (như `N2__Kanji N2.apkg`) cho đúng thứ tự cũ; test cũ vẫn qua |
| `tools/content/n2_kanji/build_pack.py` | Thêm `--ignore-other-decks`: bỏ qua thẻ của deck khác (Từ Vựng, Ngữ Pháp) thay vì coi là lỗi | Không có cờ thì hành vi như cũ |

## Cần quyết định trước khi tích hợp

1. **Kanji N2 có cập nhật theo bản xuất mới không.**
   - Thay đổi: 20 từ ví dụ đổi nội dung (bộ dựng gói nối thêm mẹo nhớ vào bản dịch), 3 từ không còn, 1 note bị bỏ vì cách đọc lẫn romaji (`味が入濃い` / `あじが iri こい`).
   - Nếu cập nhật thì cần `PACK_VERSION` 2.
2. **Văn phong ngữ pháp:** suồng sã, có từ thô tục. Giữ nguyên hay biên tập.
3. **Các bản ghi `warning` trong `review.tsv`** cần người xem, nhất là:
   - 4 mẫu ngữ pháp lấy từ trường cấu trúc;
   - 7 từ vựng có chú thích tiếng Việt trong chữ viết (`当たる（① Chạm, trúng）`).
4. **Ảnh minh họa:** không đưa vào gói. Muốn hiển thị thì cần cột ảnh (Room migration) và cách phân phối khác APK.

Việc tích hợp vào app (cấp độ trong khóa học, hàng thẻ mới, tab N3/N2) làm theo PR 1 và PR 3 trong `docs/N2_INTEGRATION_AUDIT.md`.

## Tích hợp (Room v21)

**Cài đặt:** bộ cài gói đi kèm sẵn có (`AndroidContentImportRepository.installBundledContent`, gọi khi app khởi động, chạy nền, không chặn giao diện) cài 7 gói. Mỗi gói ghi trong **một transaction** (`ContentPackDao.replacePack`): tắt app giữa chừng thì không còn dòng dở dang nào, lần mở sau cài lại.

**Checksum:**
- `content_packs.content_sha256` (migration 20→21) lưu SHA-256 của file đã cài, trong cùng transaction với các dòng của gói.
- Lần khởi động sau, file có cùng checksum được bỏ qua mà không phải parse.
- Gói cài trước v21 được điền checksum ở lần khởi động đầu tiên sau nâng cấp.
- Phiên bản gói vẫn quyết định có cài lại hay không (`onlyIfNewer`).

**Kết quả lần cài gần nhất:** giữ ở `lastBundledReports` / `lastBundledMillis`. Lỗi được báo bằng hộp thoại có sẵn và cài lại ở lần mở sau.

**Không lẫn vào khóa học N3:** Từ vựng và Ngữ pháp N2, như Kanji N2:
- **không vào:**
  - Học → Bài học;
  - hàng thẻ mới mặc định và số thẻ mới ở màn Ôn tập;
  - nhắc nhở;
  - widget.
- **chỉ hiện ở:**
  - Học → Từ vựng / Ngữ pháp, nơi tab N3/N2 tự xuất hiện;
  - Dịch nhanh;
  - phiên ôn có `ReviewScope.level = N2` (chưa có nút trên giao diện).

**Ảnh:** 642 ảnh minh họa không đưa vào app (khoảng 409 MB). Không có audio.
