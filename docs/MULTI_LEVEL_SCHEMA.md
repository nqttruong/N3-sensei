# Nhiều cấp độ JLPT trong một database (Room v20)

PR này chỉ chuẩn bị tầng dữ liệu. Chưa nhập gói N2 nào, giao diện chưa đổi. Mọi truy vấn khi không truyền cấp độ (`level = null`) cho kết quả như trước.

## Biểu diễn cấp độ

- **Trong domain:** `JlptLevel` (`domain/model/JlptLevel.kt`) là enum `N5, N4, N3, N2, N1`, khai báo theo thứ tự từ dễ đến khó.
  - `fromCode()` nhận `"n2"`, `" JLPT N2 "`; chuỗi khác trả `null`, không đoán.
  - `DEFAULT = N3`.
- **Trong database:** lưu mã chữ (`"N3"`), vẫn là chuỗi các bảng đã dùng từ trước.
  - `ORDER BY jlpt_level DESC` sắp từ dễ đến khó: N5 > N4 > N3 > N2 > N1.

## Thay đổi schema (`MIGRATION_19_20`, chỉ thêm)

| Bảng | Thay đổi |
|---|---|
| `content_packs` | Thêm `jlpt_level TEXT NOT NULL DEFAULT 'N3'` và index. Lấy theo cấp độ mà đa số bài của gói mang; gói không có bài thì giữ N3. |
| `lessons` | Thêm index `jlpt_level`. Cấp độ ghi khác chữ hoa/thường hoặc thừa khoảng trắng (`" n2 "`) được chuẩn hóa thành mã; để trống thành N3. Chuỗi lạ (`"JLPT N2"` trong DB cũ) giữ nguyên. |
| `review_sessions` | Thêm `jlpt_level TEXT` (null = mọi cấp, đúng với mọi phiên đã có) |

Migration không thêm hay xóa dòng nào và không đổi id nào. `learning_progress`, `review_records`, `review_session_slots`, outbox, change feed và ghép nối thiết bị giữ nguyên.

## Vì sao không thêm cột cấp độ cho từng mục, và chưa có bảng ánh xạ

**Cấp độ của một mục là cấp độ của bài chứa nó** (`lessons.jlpt_level`). Khóa ngoại `lesson_id` đã có sẵn.
- Không thêm cột cho `kanji` và `grammar`, để tránh hai nguồn dữ liệu lệch nhau.
- `vocabulary.jlpt_level` vốn đã có. Bộ nhập gói ghi cùng giá trị với bài.

**Đã cân nhắc ba phương án cho nội dung xuất hiện ở nhiều cấp:**

| Phương án | Đánh giá |
|---|---|
| Chép mỗi cấp một bản (id khác) | Tiến độ bị tách đôi, nội dung trùng; không dùng |
| Bảng ánh xạ `item_levels (item_type, item_id, jlpt_level)` | Một mục thuộc nhiều cấp mà không chép |
| Một cấp chính theo bài, không có bảng ánh xạ | Đang dùng |

Về bảng ánh xạ:
- Hiện chưa có dữ liệu nào cần: gói N2 đã chuẩn hóa không dùng chung mục nào với N3.
- 5 chữ Hán trùng (祭 調 殺 寝 脂) được bỏ khỏi gói N2 từ đầu; từ vựng và ngữ pháp trùng có id riêng.
- Nên thêm bảng này khi bộ nhập gói cần khai báo "mục N3 này cũng thuộc N2" (khóa chính `(item_type, item_id, jlpt_level)`, `pack_id` có FK `ON DELETE CASCADE`).

**Danh tính bản ghi không phụ thuộc cấp độ**, nên đồng bộ Web không bị ảnh hưởng: `(item_type, item_id)`, `request_id`, `slot_id`, `(source_pack_id, source_item_id)` vẫn như cũ.

## Truy vấn theo cấp độ

| Nơi | Thay đổi |
|---|---|
| `ContentDao.observeVocabularyItems` / `observeGrammarItems` | Thêm `level` (Kanji đã có). Sắp cấp dễ trước, rồi đến gói, bài. |
| `ContentDao.observeLevelSummaries()` → `ContentRepository.observeLevels()` | Số bài, từ, Kanji, ngữ pháp của từng cấp, không tính "Từ của tôi" |
| `ProgressDao` (`getDueRefs`, `getDueRefsOfType`, `getNewRefs`, `getNewRefsOfType`, `getForgottenRefs`, `getForgottenRefsOfType`) | Thêm `level` (mặc định null); thẻ mới sắp cấp dễ trước. Thêm `lessonLevels()`. |
| `ProgressRepository` | Thêm các bản có `level: JlptLevel?`. Kanji mới vẫn chỉ lấy từ các bài được chọn ôn, rồi lọc theo cấp. |
| `ItemQuery.jlptLevel` | Áp cho cả ba loại mục |
| `ReviewScope.level` | Khóa phạm vi `SCHEDULED:ALL:N2`. Khi không có cấp, khóa giữ nguyên như cũ (`SCHEDULED:ALL`), nên phiên v19 vẫn tiếp tục được. |
| `ReviewSessionViewModel` | Truyền `scope.level` |
| `ReviewSessionRoute` | Thêm `level` |
| `ContentPackValidator` | Chuẩn hóa cấp độ của gói và ghi vào `content_packs.jlpt_level`. Cấp độ lạ thì cảnh báo `INVALID_VALUE` và giữ N3. |

## v21: checksum gói

Migration `MIGRATION_20_21` thêm `content_packs.content_sha256` (nullable): SHA-256 của file gói đã cài, ghi cùng transaction với các dòng của gói. Bộ cài gói đi kèm dùng nó để bỏ qua file không đổi mà không parse. Xem `docs/N2_DATA.md`, mục "Tích hợp".

**Cấp độ khóa học:** từ PR tích hợp N2, mặc định chỉ cấp khóa học (N3) được dùng ở các nơi sau, như Kanji N2 trước đây:
- `CourseBuilder` lọc cả từ vựng và ngữ pháp;
- hàng thẻ mới và số thẻ mới mặc định chỉ lấy từ vựng/ngữ pháp N3;
- nhắc nhở;
- widget.

## Trạng thái sau khi có bộ chọn cấp độ

Cấp độ đang học (DataStore `study_level`) chi phối bài học, danh sách, ôn tập, thống kê, sổ lỗi và phân tích JLPT. Bảng parity N3/N2 và các giới hạn còn lại nằm ở `docs/N2_FEATURE_PARITY.md`.
