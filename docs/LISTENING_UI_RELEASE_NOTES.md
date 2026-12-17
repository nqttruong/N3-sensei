# Listening UI Redesign: ghi chú phát hành

Phạm vi: giao diện module Luyện nghe (N3). Logic chấm điểm, engine phiên, dữ liệu và schema không đổi; mọi ngoại lệ được nêu ở mục "Thay đổi ngoài lớp giao diện".
Bằng chứng kiểm thử: `LISTENING_UI_QA_REPORT.md` (mục 9: regression cuối).

Trạng thái: **chưa phát hành, chưa push**. Các commit `88b5141`, `20f8a34`, `de9fdfa`, `1ea2690` ở máy cục bộ. Phần Tiến độ/Lịch sử và các sửa QA chưa commit.

## Có gì mới

**Trang Luyện nghe (3 tab)**
- Tổng quan: kế hoạch hôm nay, thẻ gợi ý bài, 4 thẻ luyện kỹ năng (khóa kèm lý do khi chưa có bài), 5 dạng đề JLPT.
- Thư viện: tìm kiếm, lọc theo dạng / độ khó / chủ đề / trạng thái, đếm "n/33 bài phù hợp", nêu lý do bài chưa luyện được, ô "Không có bài phù hợp" + "Đặt lại bộ lọc".
- Tiến độ: chọn kỳ 7 ngày / 30 ngày / Tất cả; thời gian luyện, số bài, tỷ lệ đúng và tỷ lệ đúng lần đầu; biểu đồ thời gian luyện mỗi ngày; hồ sơ 8 kỹ năng theo mức (không hiện xác suất); gợi ý cải thiện từ kế hoạch; lối vào Lịch sử và Phân tích nguyên nhân.

**Màn mới: Lịch sử luyện nghe**
- Nhóm theo ngày (Hôm nay / Hôm qua / ngày cụ thể).
- Mỗi lượt có dạng bài, số câu, thời gian và kết quả.
- Mở được tổng kết phiên hoặc câu trả lời.
- Chỉ đọc dữ liệu có sẵn, không xóa.

**Thiết lập phiên**
- Chọn chế độ (Luyện tập / Như đề thi), độ khó, chủ đề, số câu và tốc độ bắt đầu.
- Lựa chọn được giữ khi hệ thống tạm dừng app.

**Trình phát và màn luyện JLPT**
- Nhãn trạng thái (Đang tải / Đang phát / Đã tạm dừng / Lỗi audio).
- Thanh tiến trình theo vị trí phát thật, menu tốc độ, "Trả lời ngay".
- Phương án có trạng thái bằng biểu tượng và chữ, không chỉ bằng màu.

**Hoàn thiện 14/14 màn Luyện nghe (Phase 8)**
- Danh sách Chunk và Dictation: phần đầu màn có glyph, số liệu dạng ô (chỉ từ câu đã trả lời), mỗi bài là một thẻ bấm được với độ khó, trạng thái và lý do khi bài không dùng được.
- Trang chủ Quick Response: thẻ "Phiên đang dở", một thẻ thiết lập phiên, phân tích phản xạ bằng ô số liệu và nhãn trạng thái.
- Hồ sơ kỹ năng chi tiết: tóm tắt, thẻ từng kỹ năng có nhãn mức (không hiện xác suất), diễn biến và tiến bộ theo tuần.
- Phân tích nguyên nhân: tóm tắt, nhóm theo trạng thái, trạng thái bằng biểu tượng + chữ.
- "AI đề xuất hôm nay" đổi thành "Lộ trình hôm nay".
- Thiết lập phiên: chip số câu không nhỏ hơn số bài sẵn sàng thì bị khóa (dùng "Tất cả (n)"), kèm giải thích. Phiên không bao giờ lặp lại bài để đủ số câu.

**Chunk, Dictation, Quick Response**
- Chunk: bước 1–5 có nhãn, từng cụm phát riêng.
- Dictation: kết quả tô theo đoạn kèm chú thích, có giải thích lỗi.
- Quick Response: thấy được chuỗi "câu nói → phương án" khi phát; nghe lại từng phương án.

**Xem lại câu trả lời và Tổng kết phiên**
- Kết quả, lời thoại kèm bản dịch, phát từng câu thoại, lý do đúng/sai.
- Tổng kết có số câu, độ chính xác, độ chính xác lần đầu, trợ giúp đã dùng và danh sách từng câu mở lại được.

**Trạng thái và trợ năng**
- Tải: skeleton thay spinner. Lỗi: có "Thử lại". Thiếu audio: nêu lý do kèm "Bỏ qua bài này".
- Light/Dark theo theme hiện tại; chữ 2.0 và màn 360 dp không bị cắt.
- Nút ≥ 48 dp và có nhãn TalkBack; có tôn trọng Reduce motion.

## Thay đổi ngoài lớp giao diện (đã kiểm, có giải thích)

| Thay đổi | Lý do | Ảnh hưởng dữ liệu/logic |
|---|---|---|
| Lập phiên theo dạng đề: loại bài chưa sẵn sàng **trước** khi lấy n bài (trước đây loại sau, phiên có thể ít hơn n câu) — `ListeningSessionViewModel` | để "Phiên gồm n câu" trên màn thiết lập là thật | không đổi chấm điểm, không đổi cách chọn trong các bài sẵn sàng; chỉ bỏ trường hợp phiên ngắn hơn số câu đã hứa. **Đã được chấp thuận 17/12/2026** |
| Tốc độ chọn ở màn thiết lập được áp vào phiên mới bằng đúng sự kiện `SpeedChanged` mà người học bấm trong phiên (bị từ chối ở chế độ thi, được ghi cùng câu trả lời như trước) | màn thiết lập mới có chọn tốc độ | không thêm đường ghi dữ liệu mới |
| `ListeningLessonListViewModel` lưu lựa chọn thiết lập vào `SavedStateHandle` | giữ lựa chọn khi Android tạm dừng app | chỉ trạng thái màn hình, không vào DB |
| `QuickResponseViewModel.canPlayOptionAlone` (thuộc tính đọc) | ẩn nút nghe phương án khi engine không cho | chỉ đọc luật engine có sẵn |
| Navigation: route `ListeningHistoryRoute`; cờ `ownsTopBar` / `isFocusSession` cho màn phiên; chặn bấm "Bắt đầu" hai lần | màn Lịch sử; màn phiên tự vẽ thanh tiêu đề | chỉ trong Listening; tab Từ vựng / Ngữ pháp / Kanji / Cài đặt không đổi |
| `N3SenseiApp`: không vẽ thanh tiêu đề chung khi màn có `ownsTopBar` | như trên | chỉ màn phiên Listening dùng cờ này |
| `N3Icons.materialIcon` private → internal | dùng lại cho biểu tượng Listening | không |
| Chuỗi: "Nghe" → "Luyện nghe" (tiêu đề module); chủ đề "Đi lại" → "Giao thông" | thống nhất từ ngữ theo spec §7 | chỉ chữ hiển thị |

Không đổi (giống byte với bản trước redesign `e56679e`): toàn bộ `domain/` (engine phiên, chấm điểm, chấm chính tả, Chunk, Quick Response, gợi ý thích ứng, theo dõi kỹ năng), `data/` (repository, DAO, migration), schema Room v29, gói nội dung bài nghe, player Media3.

## Lưu ý phát hành

- **Bản release không có bài nghe đi kèm.** Gói `seed-001` (35 bài) và `qa-nemo-voice-v2` nằm trong `src/debug/assets`, trạng thái `IN_REVIEW`, chưa được duyệt nội dung. Bản release hiện trang trống "Chưa có bài nghe" kèm nhập gói từ tệp.
- Bản release chưa cấu hình ký (theo README). Không đổi signing, applicationId hay package.
- Không cần mạng để luyện nghe. Audio là tệp có sẵn trong gói; VOICEVOX chỉ dùng lúc tạo nội dung, không dùng lúc chạy.

## Vấn đề đã biết

Xem `LISTENING_UI_QA_REPORT.md` mục 5, 6, 9.5 và 10.7.
