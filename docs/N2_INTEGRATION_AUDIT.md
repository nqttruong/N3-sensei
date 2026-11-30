# Audit tích hợp N2 vào N3 Sensei

**Phạm vi:** chỉ phân tích. Không sửa source code, không nâng version database, không import dữ liệu, không commit.

**Ngày:** 2026-11-27.

**Nguồn dữ liệu:**
- Repo `N3 Sensei`, nhánh `main`.
- Thư mục `N2-20261127002611`. Tôi chỉ đọc bản sao đã giải nén trong thư mục tạm của phiên, không ghi gì vào thư mục gốc.
- Repo Web `fastapi`, chỉ đọc.

Mọi con số dưới đây đều do script đọc trực tiếp từ file thật. Phần nào chưa xác minh được được ghi ở §10.

Tài liệu không chứa credential hay nội dung lịch sử ôn cá nhân. Về lịch sử ôn, chỉ có số lượng.

---

## 0. Kết luận chính

1. **Dữ liệu N2 là một bộ thẻ Anki đã giải nén** (định dạng `anki21b`), không phải gói nội dung của app. Bộ này có 3 phần:

   | Phần | Số note/thẻ | Số deck |
   |---|---|---|
   | Kanji N2 | 2.278 | 18 |
   | Ngữ pháp N2 | 139 | 20 chương |
   | Từ vựng N2 | 1.229 | 10 bài |

   Ngoài ra có 642 ảnh, khoảng 409 MB ở dạng nén zstd, và **6.175 lượt ôn** trong lịch sử Anki.
2. **Phần Kanji N2 đã có trong app** (gói `n2-kanji`, commit 5cc1d7c), dựng từ `N2__Kanji N2.apkg` trước đó.
   - So với bản cũ: 2.247 note không đổi, 31 note sửa nội dung (chủ yếu thêm mẹo nhớ), 2 note bị xóa.
   - Vì vậy phần thật sự mới là **Từ vựng N2** và **Ngữ pháp N2**.
3. **Room hiện có đủ chỗ cho Từ vựng và Ngữ pháp N2:**
   - `lessons.jlpt_level` và `vocabulary.jlpt_level` đã có;
   - ngữ pháp lấy cấp độ qua bài học.

   Không bắt buộc phải có migration Room để thêm nội dung N2, trừ khi muốn lưu ảnh minh họa.
4. **Rủi ro lớn nhất không nằm ở schema mà ở logic "chỉ có một khóa học N3":**
   - `CourseBuilder` (Học → Bài học) chỉ lọc Kanji theo cấp độ. Từ vựng và ngữ pháp của mọi gói bị gộp chung.
   - Hàng chờ thẻ mới trong `ProgressDao` sắp xếp theo `pack_id` chuỗi. Gói tên `n2-grammar` sẽ đứng **trước** `n3-grammar`.

   Thêm gói N2 mà chưa sửa hai chỗ này thì từ/ngữ pháp N2 sẽ lẫn vào khóa học và lịch ôn N3 của người đang học.
5. **Working tree đang có thay đổi chưa commit:**
   - Room v19 Session Continuity và bản sửa nút "Đồng bộ ngay": 21 file sửa nội dung và 15 file mới.
   - Thêm 822 file chỉ đổi quyền file (644 → 755).

   HEAD (8b02fc5) vẫn ở Room **v18**. Mọi PR N2 phải dựng trên v19, nên cần quyết định commit phần này trước (§8, PR 0).

---

## 1. Trạng thái Git

| Mục | Giá trị |
|---|---|
| Nhánh | `main` |
| HEAD | `8b02fc5 docs(sync): audit android learning features…` |
| Chưa push | 7cbb4d5, 8b02fc5 (đã báo ở các phiên trước) |
| File sửa (tracked) | 843. Trong đó **822 chỉ đổi mode** 100644 → 100755: `git -c core.fileMode=false diff --shortstat` còn 21 file, +1228/−142 dòng. |
| File sửa thật (21) | Session Continuity v19 (entity, DAO, migration 18→19, sync, UI ôn tập) và bản sửa đồng bộ sau QR pairing (`AndroidSyncViewModel`, `JlptWebSyncSection`, `AndroidSyncClient`, `SyncRepository`…) |
| File mới (15) | `19.json`, `SessionSyncer.kt`, `ContentPins.kt`, `SessionContinuityDao.kt`, `SessionContinuityEntities.kt`, `domain/session/`, các test mới, `docs/ANDROID_WEB_SESSION_CONTINUITY.md`, và `N2__Kanji N2.apkg` (không đưa vào Git) |

Việc đổi mode file nhiều khả năng do ổ NTFS (`/media/truong/01DBB…`), không phải thay đổi có chủ đích. Nên đặt `git config core.fileMode false` cho repo này trước khi commit, để không đưa 822 thay đổi mode vào lịch sử.

---

## 2. Kiến trúc hiện tại

### 2.1. Tổng quan

- **Module:** một module `:app` (Kotlin, Jetpack Compose, Room, DataStore, WorkManager). DI thủ công qua `app/di/AppContainer.kt`.
- **Package:** `app/` (DI, navigation, widget, reminder, dịch nhanh), `core/` (design system, UI dùng chung), `data/`, `domain/`, `feature/`.
- **Quy tắc kiến trúc:** feature không được import data; có test kiến trúc kiểm tra.
- **Quy mô:** 330 file `.kt`, 65 `@Entity`, 15 `@Dao`, 55 ViewModel, 14 lớp repository.
- **Feature:** `contrast`, `edit`, `exam`, `grammar`, `home`, `kanji`, `learn`, `lessons`, `onboarding`, `practice`, `review`, `reviewsession`, `settings`, `stats`, `translate`, `vocabulary`.
- **Build:** `applicationId com.n3sensei.app`, versionName `0.1.0`, versionCode 1, minSdk 26, targetSdk 36.

### 2.2. Room

- **Database:** `data/local/N3Database.kt`.
  - HEAD: `VERSION = 18`.
  - Working tree: **19**, chưa commit.
- **Migration:** `N3Migrations.ALL` từ 1→2 đến 18→19. Schema JSON 1–19 nằm trong `app/schemas/…`.
- **Nhóm bảng nội dung:**
  - `content_sources`, `content_packs`, `lessons` (`pack_id`, `number`, `jlpt_level`);
  - `vocabulary` (`jlpt_level`), `kanji`, `grammar`, `grammar_exercises`;
  - `example_sentences` (theo `pack_id`), các bảng nối `vocabulary_examples` / `kanji_examples` / `grammar_examples`;
  - `tags`, `vocabulary_tags`.
- **Nhóm tiến độ:**
  - `learning_progress` có khóa (`item_type`, `item_id`), **không có `pack_id` hay cấp độ**;
  - `review_records` (`request_id` unique), `item_marks`;
  - `review_sessions` và `review_session_slots` (v19).
- **Nhóm khác:**
  - đề thi: `exam_sets.jlpt_level`, attempts, answers;
  - sổ lỗi: `error_records.jlpt_level`;
  - Contrast Lab: `contrast_packs` / `groups.jlpt_level`;
  - nội dung người học: `user_words`, `user_content_edits`, `vocabulary_kanji_links`;
  - đồng bộ Web: `synced_*`, `sync_*`, `session_sync_*`.

### 2.3. Nhập nội dung

1. **Định dạng gói:** `n3sensei-content-pack` v1 (`docs/CONTENT_FORMAT.md`, `data/importing/ContentPackJson.kt`).
   - `pack` (`id`, `title`, `version`, `jlptLevel`, `defaultSourceId`), `sources[]`, `tags[]`, `examples[]`;
   - `lessons[]`, mỗi bài có `vocabulary[]`, `kanji[]`, `grammar[]` (ngữ pháp có `exercises[]`).
2. **Kiểm tra và chuyển sang entity:** `ContentPackValidator.kt`.
   - Nếu gói không ghi cấp độ thì mặc định `"N3"` (dòng 82).
   - Từ trùng `expression`+`reading`+`meaningVi` bị bỏ.
   - Id dành riêng `user-w-` bị từ chối.
3. **Ghi vào Room:** `ContentPackDao.replacePack()` chạy trong một transaction, gồm xóa gói, rồi `@Insert` (ABORT). Tiến độ được giữ, vì khóa theo id chứ không theo khóa ngoại.
4. **Gói đi kèm APK:** `AndroidContentImportRepository.BUNDLED_PACK_ASSETS` gồm `n3sensei-illustration`, `mimikara-n3-vocab`, `n3-grammar`, `n3-kanji`, `n2-kanji`.
   - Cài lần đầu và cài lại khi `version` tăng (`onlyIfNewer`).
5. **Công cụ dựng gói** (Python, chạy ngoài app):
   - `tools/content/n2_kanji/` gồm `apkg.py` (đọc Anki `anki21b` và kiểu cũ, chỉ đọc), `build_pack.py`, `fixes.py`, và test;
   - các thư mục `tools/content/*` khác cho N3, ví dụ và Contrast.

### 2.4. Từ vựng, Kanji, Ngữ pháp và đề thi

- **Học → Từ vựng / Kanji / Ngữ pháp:** `ItemBrowser` và `ItemBrowserViewModel`.
  - Danh sách Kanji tách tab theo `jlpt_level` (N3/N2) và chỉ hiện một cấp mỗi lần.
  - `ItemQuery.jlptLevel` được ghi rõ là "Kanji lists only" (`BrowseModels.kt:63`).
- **Học → Bài học:** `domain/course/Course.kt` (`CourseBuilder`).
  - Mỗi bài gồm 24 Kanji, 30 từ, 7 ngữ pháp.
  - `COURSE_LEVEL = KanjiReviewLessons.COURSE_LEVEL = "N3"`, nhưng **chỉ dùng để lọc Kanji** (dòng 107).
- **Đề thi:** `exam_*`, `ExamModels.kt`.
  - `ExamSectionKind` là bố cục **4 phần của đề N3** (VOCABULARY, GRAMMAR, READING, LISTENING).
  - Danh sách đề lọc theo `LEVELS = N5…N1` (`ExamListViewModel.kt:64`).
  - APK không kèm đề nào.
  - Bộ N2 lần này **không có dữ liệu đề thi**.

### 2.5. SRS và tiến độ

- **Thuật toán:** bậc thang ladder-v1 (`SpacedRepetitionScheduler`), ladder người học chỉnh được, giới hạn thẻ mới theo **loại** (từ / Kanji / ngữ pháp), không theo cấp độ.
- **Thẻ mới:**
  - `ProgressDao.getNewRefsOfType()` xếp theo `pack_id, lesson, pos` và **không lọc cấp độ** cho từ vựng và ngữ pháp.
  - Kanji có cơ chế chọn bài riêng (`KanjiReviewLessons`): mặc định mọi bài N3, chưa bài N2 nào.
- **Phiên ôn:** v19 lưu hàng đợi cố định vào `review_session_slots`.

### 2.6. Đồng bộ Web

- **Ghép nối:** QR. Thiết bị dùng bearer credential.
- **Endpoint đang dùng:**
  - `/sync/push` (review events: `item_type`, `item_id`);
  - `/sync/learning-progress/snapshots` (tiến độ cùng `lesson_id`);
  - `/sync/changes`;
  - `/sync/learning-sessions/*` (v19; `content_type`, `source_pack_id`, `source_item_id`, `content_hash`).
- **Web tự nhập** mọi file `app/src/main/assets/content/*.json` có trong Git (`learning_content/source.py`).
  - Nguồn có `licenseVerified=false` bị chặn, trừ khi đã được duyệt trong `learning_source_rights`.

---

## 3. Dữ liệu N2: định dạng thật

### 3.1. Thư mục

`N2-20261127002611/` là **thư mục**, nội dung của một file `.apkg` đã giải nén:

| File | Loại (theo lệnh `file`) | Vai trò |
|---|---|---|
| `collection.anki21b` | Zstandard → SQLite 3 (557 trang) | Bộ sưu tập Anki thật |
| `collection.anki2` | SQLite 3 | Bản giữ chỗ, chỉ có 1 note "Hãy cập nhật sang phiên bản mới nhất của Anki…" |
| `media` | Zstandard → protobuf | Chỉ mục media (642 tên) |
| `meta` | 2 byte `08 03` | Phiên bản gói (protobuf) |
| `0` … `641` | Zstandard | 642 file media: 638 `.png`, 4 `.jpg` |

- **Dung lượng:** thư mục 393 MB; media nén 409,4 MB theo tổng kích thước file.
- **Encoding:** SQLite UTF-8.
  - 0 note có ký tự điều khiển.
  - 0 note không ở dạng chuẩn Unicode NFC.
  - Nội dung trường là **HTML** (`<br>`, `<b>`, `<span style>`, `<code>`, `&nbsp;`, `<img>`).

### 3.2. Deck, note type, trường

| Phần | Deck | Note type | Trường |
|---|---|---|---|
| Kanji N2 | `N2::Kanji N2::第01…第18` | "Cơ bản" (1773904764967) | `Mặt trước`, `Mặt sau` |
| Ngữ pháp N2 | `N2::Ngữ Pháp N2::Chương 01…20` | "Cơ bản" (cùng loại) | `Mặt trước`, `Mặt sau` |
| Từ vựng N2 | `N2::Từ Vựng N2::Bài 01…10` (tên bài có chủ đề, ví dụ "Bài 03 - Tính từ đuôi い (3章)") | `TuVungN2_Model` (751) và `TuVungN2_Visual_Model` (478) | `TuVung`, `CauViDu`, `Hiragana`, `YNghia`, `DichViDu`, `BaiMuc`, và `HinhMinhHoa` (chỉ ở Visual) |

Mỗi note có đúng một thẻ: 3.646 note và 3.646 thẻ.

Thẻ (`cards`) ứng với deck như sau: Kanji 2.278, Ngữ pháp 139, Từ vựng 1.229.

### 3.3. Thống kê

| | Kanji N2 | Ngữ pháp N2 | Từ vựng N2 | Tổng |
|---|---|---|---|---|
| Note (= thẻ) | 2.278 | 139 | 1.229 | 3.646 |
| Deck con | 18 | 20 | 10 | 48 |
| Thẻ mới / đang học / đã ôn | 1.343 / 15 / 920 | 117 / 3 / 19 | 1.208 / 16 / 5 | 2.668 / 34 / 944 |
| Lượt ôn (revlog) | 6.025 | 127 | 23 | 6.175 |
| Ảnh được tham chiếu | 164 | 0 | 478 | 642 (đủ cả, không thiếu, không thừa) |
| Âm thanh | 0 | 0 | 0 | 0 |
| Trường rỗng | 0 | 0 | `CauViDu` 31, `DichViDu` 34 | |
| Mặt trước trùng nhau | 43 giá trị | 0 | 14 giá trị | |

- Lịch sử ôn trải từ id `1784634025714` đến `1795676570794`. Đây là timestamp mili-giây của Anki.
- Từ vựng N2 phân bố theo bài: Bài 01: 317, 02: 340, 03: 34, 04: 60, 05: 131, 06: 90, 07: 98, 08: 25, 09: 22, 10: 112.

### 3.4. Cấu trúc từng phần

**Từ vựng N2** (cấu trúc tốt nhất)
- Ví dụ một note: `TuVung=引く`, `Hiragana=ひく`, `YNghia=Kéo`, `BaiMuc="Bài 1 (1章) • 1.1 - 動詞 • #1"`.
  - `CauViDu` có 1 hay nhiều câu bắt đầu bằng `・`, cách nhau bởi `<br>`.
  - `DichViDu` là bản dịch theo từng dòng tương ứng.
- 244 note có hơn 1 câu ví dụ.
- Bài Katakana: trường `Hiragana` có dạng `まーく • EN: mark`, tức cách đọc viết bằng hiragana kèm nghĩa tiếng Anh.
- Tag: `Bai_NN`, `Muc_x_y`, `N2`/`JLPT_N2`, `TuVungN2`, `Co_Hinh_Minh_Hoa`, `Minh_Hoa_Thuc_Te`, `Tien_To_Hau_To`, `Phan_Biet_Tu_Gan_Nghia`…
- Trùng lặp:
  - 14 giá trị `TuVung` xuất hiện 2 lần, phần lớn là từ đồng âm hoặc khác nghĩa ở bài "phân biệt" (注ぐ, 犯す/侵す/冒す, 及ぶ…);
  - 5 cặp (từ, cách đọc) trùng: 砕く, 検討, さっぱり, あっさり, マーク;
  - chỉ 1 bộ trùng hoàn toàn (từ, cách đọc, nghĩa). Bộ kiểm tra của app sẽ bỏ bộ này.

**Ngữ pháp N2** (ít cấu trúc nhất)
- Mỗi note là **một câu điền chỗ trống** ứng với **một mẫu**. Không có trường riêng cho mẫu.
- Có ba kiểu bố cục:

  | Kiểu | Số note | Mẫu nằm ở đâu |
  |---|---|---|
  | Ở mặt trước (chương 8–20) | 104 | Đầu mặt trước, ví dụ `〜にしても 忙しい にしても、…` |
  | Ở mặt sau (chương 1–5) | 16 | Mặt trước là câu có `(....)`; mặt sau bắt đầu bằng `〜とか` |
  | Không theo quy tắc | 19 | Mẫu viết `~がたい` (dấu ngã ASCII), `Vる + ことはない`, `Vる / Vない + ものだ`, hoặc câu đáp án đầy đủ |

  Chương 3, 6 và 7 thuộc kiểu không theo quy tắc gần như toàn bộ.
- Mặt sau là văn bản tự do có các nhãn: `Ý nghĩa` (135), `Cách chia` (133), `Mẹo nhớ` (132), `Dịch:` (70), `Bối cảnh`, `Ví dụ` (5).
- Tách được 117 mẫu khác nhau; 3 mẫu xuất hiện 2 lần (〜にしたがって, 〜にそって, 〜上で).
- **Giọng văn suồng sã, có từ thô tục** ("đéo", "cơm chó", "sấp mặt"…). Cần quyết định biên tập trước khi đưa vào app (§7).

**Kanji N2** (giống cấu trúc đã mô tả ở `docs/N2_KANJI.md`)
- Thẻ chữ Hán: mặt trước là `<b>字</b>`; mặt sau là Hán Việt VIẾT HOA cùng nghĩa.
- Thẻ từ: mặt sau gồm Hán Việt, cách đọc, nghĩa.
- 164 ảnh minh họa.

### 3.5. So với bộ Kanji N2 đã nhập vào app

Đối chiếu theo id note Anki giữa `N2__Kanji N2.apkg` cũ (2.280 note, 0 lượt ôn) và bản xuất mới:

| | Số note |
|---|---|
| Có ở cả hai bản | 2.278 |
| Nội dung không đổi | 2.247 |
| Nội dung đã sửa | 31 (đa số thêm "mẹo nhớ" vào mặt sau, vài chỗ đổi khoảng trắng hoặc HTML) |
| Chỉ có ở bản cũ (đã xóa) | 2: 圧倒的な存在感, 年越しそばを食べる |

Khớp với bảng truy vết của app: 2.256 note có trong `docs/data/n2-kanji*.tsv`. 22 note còn lại là 5 chữ trùng với N3 (祭 調 殺 寝 脂) cùng 17 từ của chúng, đã cố ý không đưa vào (`leftOut`).

**Id note Anki ổn định qua các lần xuất.** Đây là cơ sở cho cách đặt ID ở §6.

---

## 4. Ánh xạ N2 → cấu trúc N3

| Dữ liệu N2 (Anki) | Gói nội dung / Room hiện có | Ghi chú |
|---|---|---|
| Deck `Từ Vựng N2::Bài NN - …` | `lessons`: id `n2v-lNN`, `number` NN, `title` lấy từ tên deck, `jlpt_level='N2'` | Gói mới, đề xuất `pack.id` là `n2-vocab` (xem §6 về thứ tự sắp xếp) |
| `TuVung` | `vocabulary.expression` | |
| `Hiragana` | `vocabulary.reading` | Bài Katakana cần tách `• EN: …` ra: cách đọc phải là katakana thật hoặc theo quy tắc riêng. Cần quyết định. |
| `YNghia` | `vocabulary.meaning_vi` | |
| (không có) | `vocabulary.furigana` | Dựng từ `TuVung`+`Hiragana` như công cụ Kanji N2 đã làm, hoặc để trống |
| (không có) | `vocabulary.part_of_speech` | Lấy theo bài hoặc mục: Bài 01 "動詞", Bài 02 "Danh từ"… Suy theo nhãn mục `BaiMuc`. Cần quy tắc rõ. |
| `BaiMuc` `1.1 - 動詞 • #1` | `sort_order`, nhóm con | `CoursePlan.subgroupLabels` tự chia nhóm 30 từ, không cần lưu nhãn mục |
| `CauViDu` cùng `DichViDu` (theo dòng) | `example_sentences` (`japanese`, `translation_vi`) cùng `vocabulary_examples` | 31 note không có câu; số dòng hai trường phải khớp, cần kiểm tra trong công cụ |
| `HinhMinhHoa` (478 ảnh) | **Không có chỗ** | Vocabulary không có cột ảnh, app không hiển thị ảnh từ vựng. Xem §7, rủi ro R5. |
| tag | `tags` cùng `vocabulary_tags` | Tùy chọn |
| Deck `Ngữ Pháp N2::Chương NN` | `lessons`: id `n2g-lNN`, `jlpt_level='N2'` | Gói `n2-grammar` |
| Mẫu (mặt trước, mặt sau, hoặc không quy tắc) | `grammar.pattern` | 120 note tách tự động được; 19 note cần chép tay (`fixes`) |
| `Cách chia` | `grammar.structure` | |
| `Ý nghĩa` | `grammar.meaning_vi` | |
| `Bối cảnh` / `Mẹo nhớ` | `grammar.usage` / `caution_note` | Cần biên tập giọng văn |
| Câu điền chỗ trống (mặt trước) cùng `Dịch` | `example_sentences` cùng `grammar_examples` | Có thể dùng làm `grammar_exercises` nếu dựng được các đáp án. Hiện bộ thẻ chỉ có một đáp án đúng, không có đáp án nhiễu. |
| Kanji N2 | Gói `n2-kanji` đã có | Cập nhật 31 note sửa, 2 note xóa, rồi tăng `version` |
| revlog (6.175) | `review_records` / `learning_progress`? | **Không ánh xạ trực tiếp được:** Anki dùng SM-2/FSRS, app dùng ladder-v1. Cần quyết định có nhập hay không (§7, R7). |
| Ảnh Kanji (164) | không có | Như quyết định trước: không nhập |

---

## 5. Vị trí hardcode N3

Thứ tự trong bảng là từ nguy hiểm nhất xuống.

### 5.1. Ảnh hưởng hành vi khi thêm gói N2

| # | Vị trí | Hardcode | Hậu quả khi thêm từ vựng/ngữ pháp N2 |
|---|---|---|---|
| H1 | `domain/course/Course.kt:92,107` | `COURSE_LEVEL` chỉ lọc Kanji | Từ vựng và ngữ pháp N2 lẫn vào Học → Bài học N3; mọi bài sau đó bị lệch |
| H2 | `data/local/dao/ProgressDao.kt` (`getNewRefs`, `getNewRefsOfType`, khoảng dòng 140–206) | Không lọc cấp độ; `ORDER BY pack, lesson, pos` theo chuỗi `pack_id` | Từ vựng/ngữ pháp N2 vào hàng thẻ mới mỗi ngày. Gói `n2-grammar` xếp **trước** `n3-grammar`. |
| H3 | `domain/srs/KanjiReviewLessons.kt:34` | `COURSE_LEVEL = "N3"` | Cơ chế chọn bài chỉ có cho Kanji; cần mở rộng cho từ vựng/ngữ pháp, hoặc chuyển thành "cấp độ đang học" |
| H4 | `domain/model/BrowseModels.kt:63`, `core/ui/state/ItemBrowserViewModel.kt:58-103`, `core/ui/content/ItemBrowser.kt:72-98` | Lọc cấp độ "Kanji lists only" | Học → Từ vựng / Ngữ pháp hiện N2 lẫn với N3, không có tab |
| H5 | `domain/widget/WidgetContent.kt:112-113` | Widget chỉ lấy Kanji N3 (từ vựng/ngữ pháp không lọc) | Widget có thể hiện từ/ngữ pháp N2 |
| H6 | `domain/course/ItemLocations.kt:93` | So với `COURSE_LEVEL` | Vị trí "Bài n" của mục N2 bị tính sai |
| H7 | `data/importing/ContentPackValidator.kt:82` | Không có `jlptLevel` thì mặc định `"N3"` | Gói N2 thiếu `jlptLevel` thành N3. Công cụ dựng gói phải luôn ghi rõ. |
| H8 | `data/local/dao/UserContentDao.kt:342`, `data/repository/OfflineUserContentRepository.kt:196` | Bài "Từ của tôi" và từ người học thêm mang cấp `"N3"` | Từ tự thêm luôn bị coi là N3 |
| H9 | `feature/settings/KanjiReviewLessonsViewModel.kt:80` | Cấp khóa học xếp đầu | Chỉ ảnh hưởng thứ tự hiển thị |

### 5.2. Văn bản giao diện (`res/values/strings.xml`, 19 chỗ có "N3")

- `app_name` "N3 Sensei" là tên thương hiệu. Có đổi hay không là quyết định sản phẩm.
- Onboarding "trình độ JLPT N3".
- `common_no_content`, `vocabulary_empty`, `kanji_empty`, `grammar_empty`: "chưa nạp gói nội dung N3 nào".
- `review_settings_kanji_lessons_description`: "bài Kanji N3, N2".
- `contrast_ui_home_kicker`: "kiến thức N3".
- Các chuỗi widget và dịch nhanh có tên app.

### 5.3. Đề thi

- `domain/exam/ExamModels.kt:9`: `ExamSectionKind` ghi là "các phần của đề JLPT N3".
  - Đề N2/N1 có bố cục phần thi khác N3; thông tin này từ kiến thức chung về JLPT, chưa đối chiếu với tài liệu chính thức trong repo.
  - `QuestionType` gồm các dạng của N3.
- `ExamListViewModel.LEVELS` đã có N5–N1.
- Không tìm thấy điểm đỗ hardcode trong `domain/exam`.

### 5.4. Web backend (chỉ đọc, ảnh hưởng khi N2 lên Web)

| Vị trí | Hardcode |
|---|---|
| `backend/app/analytics/learning_progress.py:30` | `LearningItem.jlpt_level == "N3"`: tiến độ N2 không hiện trên dashboard Web |
| `backend/app/learning_content/study.py:337` | `jlpt_level == "N3"` |
| `backend/app/learning_content/source.py:312` | Mặc định `"N3"` |
| `backend/app/database/enums.py`, `exams/*`, `imports/*` (`/jlpt/N3/...`, `Literal["N3"]`) | Nhập đề thi chỉ hỗ trợ N3 |
| `backend/app/core/config.py:54` | `android_learning_source_dir` trỏ tới thư mục "N3 Sensei" (đường dẫn, không phải cấp độ) |

### 5.5. Không phải hardcode cấp độ

- `N3Database`, `N3Migrations`, `N3SenseiTheme`, package `com.n3sensei.app`, `applicationId`.
- Đổi các tên này sẽ làm hỏng nâng cấp (Room, chữ ký, dữ liệu). **Không nên đổi.**

---

## 6. Nguy cơ xung đột ID

| Điểm | Thực tế trong code | Nguy cơ |
|---|---|---|
| Khóa tiến độ | `learning_progress(item_type, item_id)`, `review_records`, đồng bộ `item_id` | Hai gói dùng cùng một id cùng loại thì **chung tiến độ** |
| Khóa chính nội dung | `vocabulary.id`, `kanji.id`, `grammar.id`, `lessons.id`, `example_sentences.id` đều là khóa chính toàn bảng, không theo gói | `replacePack` dùng `@Insert` ABORT: trùng id với gói khác thì **cả gói N2 không cài được** (không ghi đè ngầm) |
| Tiền tố id hiện có | N3: `mimikara-n3-v###`, `mimikara-n3-l##`, `n3g-g###`, `n3g-l##`, `n3k-k<mã>`, `n3k-l##`, `n3k-x-…`, `illus-*`. N2: `n2k-k<mã>`, `n2k-l##`, `n2k-x-<note id>`. Người học: `user-w-…` (dành riêng) | Chưa có tiền tố cho từ vựng/ngữ pháp N2 |
| Trùng nội dung với N3 | 7 cặp (từ, cách đọc) N2 có trong từ vựng N3 (中身, 内容, 家賃, 引く, 担当, 発達, 税金); 20 mẫu ngữ pháp trùng (〜おそれがある, 〜かねない, 〜からには…); 108 từ vựng N2 là từ ví dụ của Kanji N3, 39 là từ ví dụ của Kanji N2 | Không trùng id (id khác nhau) nhưng **tiến độ tách đôi** và kết quả dịch nhanh hoặc tra từ bị lặp. Cần quy tắc: giữ cả hai, hoặc liên kết. |
| Web | Danh tính `(content_type, source_pack_id, source_item_id)`, UUID Web = uuid5(`pack:type:ref`) | Có `pack_id` nên an toàn, miễn là id ổn định |

Đề xuất đặt ID, theo cách đã dùng cho Kanji N2:
- Từ vựng: `n2v-<id note Anki>`; bài `n2v-lNN`.
- Ngữ pháp: `n2g-<id note Anki>`; bài `n2g-lNN`.
- Câu ví dụ: `n2v-x-<id note>-<n>` và `n2g-x-<id note>`.

Id note ổn định qua các lần xuất (§3.5). Thêm kiểm tra trong công cụ dựng gói: không id nào trùng với id đã có trong `assets/content/*.json`.

Thứ tự `pack_id`: `n2-…` < `n3-…` < `n3sensei-…` theo chuỗi, và `mimikara-n3-vocab` < `n2-…`. Không nên dựa vào tên gói để sắp xếp; cần lọc và xếp theo `jlpt_level` (H1, H2).

---

## 7. Rủi ro kỹ thuật

| # | Rủi ro | Mức | Giảm thiểu |
|---|---|---|---|
| R1 | Từ vựng/ngữ pháp N2 lẫn vào khóa học và lịch ôn N3 (H1, H2) | **Cao** | PR 1 phải xong **trước** khi đưa gói N2 vào APK; có test giữ nguyên hành vi N3 khi đã cài gói N2 |
| R2 | Working tree v19 chưa commit, cùng 822 thay đổi mode | **Cao** | PR 0: đặt `core.fileMode false`, commit phần v19 (khi bạn yêu cầu), rồi mới làm N2 |
| R3 | Ngữ pháp N2 không có trường cấu trúc; 19 note không theo quy tắc | Trung bình | Công cụ tách theo 3 kiểu, `fixes.py` cho 19 note, báo cáo `report.json`, chế độ `--strict` |
| R4 | Giọng văn thô tục trong ngữ pháp N2 | Trung bình (sản phẩm) | Quyết định: giữ nguyên, biên tập lại, hay chỉ lấy phần Ý nghĩa/Cách chia |
| R5 | 642 ảnh, 409 MB nén; APK debug hiện đã 82 MB | **Cao** nếu đưa vào APK | Không đóng gói ảnh (như Kanji N2); nếu cần, tải theo yêu cầu hoặc chỉ một tập nhỏ đã nén lại. Cần cột ảnh, tức migration Room. |
| R6 | Bản quyền: nguồn bộ thẻ chưa xác minh (`licenseVerified=false`) | Trung bình | Ghi nguồn như `n2-kanji`; Web sẽ chặn, trừ khi được duyệt trong `learning_source_rights` |
| R7 | Lịch sử ôn Anki (6.175 lượt; 920 thẻ Kanji đã ôn) không chuyển được sang ladder-v1 | Trung bình | Quyết định: bỏ qua; hoặc nhập thành trạng thái ban đầu theo quy tắc ánh xạ có ghi rõ. Không được giả lập `review_records`, vì sẽ bị đồng bộ lên Web như lượt ôn thật. |
| R8 | Cập nhật `n2-kanji` (31 note sửa, 2 note xóa) | Thấp | Tiến độ khóa theo id Kanji, không đổi. 2 note bị xóa là từ ví dụ, không phải mục có tiến độ. Tăng `PACK_VERSION`. |
| R9 | Bài Katakana: `Hiragana` có `• EN:`, cách đọc là hiragana của từ katakana | Thấp | Quy tắc trong công cụ; kiểm tra furigana của validator có thể bỏ những bản ghi này, cần chạy thử |
| R10 | Web: analytics và study lọc `"N3"`; gói N2 mới được Web tự nhập | Trung bình | Báo cho phía Web; app vẫn chạy đúng mà không phụ thuộc |
| R11 | Session continuity v19: `ContentPins` đọc `BUNDLED_PACK_ASSETS` | Thấp | Thêm gói mới vào danh sách là tự có mã băm; cập nhật digest trong `ContentPinsTest` |
| R12 | Giới hạn thẻ mới tính theo **loại**, không theo cấp độ | Trung bình (sản phẩm) | Quyết định: dùng chung giới hạn, hay giới hạn riêng mỗi cấp độ |

---

## 8. Phương án migration

### 8.1. Room

- **Không cần migration** để thêm từ vựng và ngữ pháp N2, vì `lessons.jlpt_level`, `vocabulary.jlpt_level` và `grammar` (qua bài học) đã có.
- Chỉ cần migration v20 nếu chọn một trong hai:
  1. lưu ảnh minh họa từ vựng (cột `image` hoặc bảng `item_media`);
  2. lưu cài đặt cấp độ trong Room. Không nên: đã có DataStore cho cài đặt.
- Nếu làm, migration phải chỉ thêm (như 18→19), kèm test `MigrationTestHelper` và giữ nguyên tiến độ.

### 8.2. Nội dung

- Gói mới là `n2-vocab` và `n2-grammar`, dựng bằng công cụ Python từ thư mục hoặc file `.apkg`, giống `tools/content/n2_kanji`.
- Cài qua `installBundledContent`; cài lại khi `version` tăng.
- Tiến độ giữ nguyên vì id không đổi.

### 8.3. Cài đặt (DataStore)

- `activeLevel` hoặc danh sách cấp độ đang học.
- Bật thẻ mới N2 cho từ vựng/ngữ pháp: mặc định **tắt**, giống Kanji N2.

---

## 9. Kế hoạch triển khai theo PR

| PR | Nội dung | File chính | Kiểm thử |
|---|---|---|---|
| **0** | Ổn định nền: `core.fileMode false`, commit Room v19 và bản sửa đồng bộ (khi bạn yêu cầu) | (không đổi code) | Bộ test hiện có |
| **1** | **Hạ tầng đa cấp độ, chưa có nội dung N2.** Cấp độ khóa học trở thành cài đặt, mặc định N3. `CourseBuilder` lọc **cả** từ vựng/ngữ pháp theo cấp. `getNewRefs*` lọc theo cấp và bài được chọn, xếp theo cấp trước `pack_id`. `ItemQuery.jlptLevel` dùng cho cả 3 loại. Widget và `ItemLocations` theo cấp. `UserWords` không gán cứng N3. Chuỗi "gói nội dung N3" thành chuỗi trung tính. | `domain/course/Course.kt`, `domain/course/ItemLocations.kt`, `domain/srs/KanjiReviewLessons.kt` (tổng quát hóa thành chọn bài theo loại), `data/local/dao/ProgressDao.kt`, `data/local/dao/ContentDao.kt`, `domain/model/BrowseModels.kt`, `core/ui/state/ItemBrowserViewModel.kt`, `core/ui/content/ItemBrowser.kt`, `domain/widget/WidgetContent.kt`, `data/local/dao/UserContentDao.kt`, `data/repository/OfflineUserContentRepository.kt`, `feature/settings/*Lessons*`, `res/values/strings.xml` | Test: cài gói N2 giả trong test, khóa học / hàng thẻ mới / widget N3 **không đổi**; test chuyển cấp |
| **2** | **Công cụ dựng gói** `tools/content/n2_anki/`, dùng lại `apkg.py`, đọc được cả thư mục đã giải nén. Ra `n2-vocab` và `n2-grammar`, `report.json`, bảng truy vết `docs/data/n2-vocab.tsv` và `n2-grammar.tsv`, `fixes.py` (19 mẫu ngữ pháp, Katakana). Chưa đưa vào APK. | `tools/content/n2_anki/*`, `docs/N2_CONTENT.md` | `test_build_pack.py`, chạy `--strict`, kiểm tra không trùng id với mọi gói hiện có, chạy cùng đầu vào cho cùng kết quả |
| **3** | **Đưa gói N2 vào app:** thêm vào `BUNDLED_PACK_ASSETS`; Học → Từ vựng / Ngữ pháp có tab N3/N2; Cài đặt ôn tập chọn bài N2 (mặc định tắt); cập nhật digest của `ContentPinsTest` | `assets/content/n2-vocab.json`, `n2-grammar.json`, `data/importing/AndroidContentImportRepository.kt`, `ContentPinsTest.kt` | `ContentPackImporterTest` với gói thật; test UI tab; nâng cấp từ bản cũ giữ tiến độ |
| **4** | **Cập nhật Kanji N2** từ bản xuất mới (31 sửa, 2 xóa), `PACK_VERSION` 2 | `tools/content/n2_kanji/*`, `assets/content/n2-kanji.json`, `docs/data/n2-kanji*.tsv` | Test có sẵn của công cụ; tiến độ Kanji N2 giữ nguyên |
| **5** | (Cần quyết định) Nhập trạng thái từ lịch sử Anki, theo quy tắc ánh xạ có ghi rõ, không giả lập lượt ôn | | |
| **6** | (Cần quyết định) Ảnh minh họa: tải theo yêu cầu hoặc tập nhỏ; Room v20 nếu cần | | |
| **7** | Đề thi N2: `ExamSectionKind`/`QuestionType` theo cấp độ (chỉ khi có dữ liệu đề N2) | `domain/exam/*`, `feature/exam/*` | |
| **Web** | Báo phía Web: analytics/study lọc theo `jlpt_level` thay vì `"N3"`; duyệt nguồn N2 trong `learning_source_rights` | (repo Web, không sửa từ đây) | |

### Khả năng mở rộng lên N1, N4, N5

- **Đã sẵn sàng:**
  - Cấp độ là chuỗi tự do ở `lessons`, `vocabulary`, `exam_sets`, `error_records`, `contrast_*`.
  - `ORDER BY jlpt_level DESC` và `sortedDescending()` cho thứ tự N5 → N1 (dễ trước), đúng với chuỗi "N1"–"N5".
  - `ExamListViewModel.LEVELS` và `ContrastPackParser.JLPT` đã có N1–N5.
- **Cần làm:**
  - PR 1 phải dùng danh sách cấp độ thay vì một hằng số.
  - Đề thi N1/N2 cần mô hình phần thi khác N3.
  - Chuỗi giao diện trung tính.
  - Tiền tố id `n<cấp><loại>-` theo quy ước ở §6.
  - Kích thước APK: mỗi cấp thêm vài trăm KB đến vài MB JSON nếu không có ảnh. Nên cân nhắc gói tải theo yêu cầu khi có từ 3 cấp trở lên.

---

## 10. Chưa xác minh được

1. **Bản quyền nội dung bộ thẻ N2** (tác giả, quyền dùng lại): không có thông tin trong dữ liệu.
2. **Phía Web có đang hiển thị `n2-kanji` không:** cần bảng `learning_source_rights` trên production. Tôi không truy vấn database Web.
3. Tôi **chưa chạy** bộ kiểm tra gói (`ContentPackValidator`) trên dữ liệu N2, vì chưa có gói. Số bản ghi bị bỏ do furigana hoặc trùng chỉ biết sau PR 2.
4. **Số dòng `CauViDu` và `DichViDu` có luôn khớp không:** mới kiểm tra số note rỗng, chưa kiểm tra từng dòng.
5. **Ý nghĩa của các trạng thái thẻ Anki** (920 thẻ Kanji đã ôn) với người học hiện tại: dữ liệu cá nhân, chỉ đếm, không phân tích.
6. **Đề thi N2:** bộ dữ liệu không có. Cấu trúc đề N2 trong §5.3 là kiến thức chung, chưa đối chiếu với tài liệu chính thức trong repo.
7. **Nội dung 642 ảnh:** chưa giải nén để xem, chỉ thống kê tên và tham chiếu. Ảnh nào chứa thông tin không có trong văn bản (như 65 thẻ Kanji trước đây) chưa được xác định.
8. Mặt trước ngữ pháp có `（かみ）` (furigana viết trong ngoặc): cách chuyển sang `furigana` của app chưa được thử.
