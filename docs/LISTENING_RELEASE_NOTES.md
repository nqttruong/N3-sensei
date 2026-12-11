# Ghi chú phát hành: module Nghe (bản MVP, chưa phát hành)

Trạng thái 2026-12-11: **code module Nghe đã hoàn thiện cho MVP, nhưng chưa có nội dung đủ điều kiện phát hành.** Bản release hiện có mục Nghe với trạng thái "Chưa có bài nghe" và nút nhập gói từ tệp. Chưa có gói đóng kèm APK. Kết quả kiểm thử ở [LISTENING_TEST_REPORT.md](LISTENING_TEST_REPORT.md).

## Có gì mới cho người học

- **Mục "Nghe" trong Học**, hoạt động hoàn toàn offline:
  - **5 dạng đề JLPT N3:** 課題理解, ポイント理解, 概要理解, 発話表現, 即時応答. Có hai điều kiện Luyện tập và Như đề thi; ghi số lần nghe, tốc độ, việc xem lời thoại và thời gian trả lời.
  - **Luyện nghe theo cụm:** nghe từng cụm, ghép cụm, rồi nghe cả câu; quan hệ giữa các mệnh đề; câu mới cùng cấu trúc.
  - **Nghe chép chính tả:** chấp nhận kana và các cách viết đã kiểm định; chỉ ra lỗi sót, thêm, trợ từ, âm, chia động từ, khẩu ngữ rút gọn.
  - **Phản xạ tức thời:** Tiêu chuẩn và Thử thách có đo giờ.
  - **Xem lại và tổng kết phiên:** giải thích đáp án, trích bằng chứng trong lời thoại, tự ghi nhận lý do khó.
- **Hồ sơ kỹ năng nghe:** 7 kỹ năng với mức độ ước lượng (không hiện phần trăm), độ mạnh bằng chứng, tiến bộ theo tuần.
- **Phân tích nguyên nhân lỗi nghe:** giả thuyết kèm bằng chứng hai chiều và bài kiểm tra giả thuyết. Kết quả chỉ là giả thuyết, không phải kết luận.
- **AI đề xuất hôm nay:** kế hoạch 5–30 phút gồm Kiểm tra, Trọng tâm, Củng cố, Nội dung mới. Mỗi mục có lý do bằng lời dễ hiểu. Kế hoạch tính trên máy, không gửi dữ liệu đi đâu.
- **Gói bài nghe `.n3lpack`:** nhập từ tệp, được kiểm checksum và audio; lỗi thì không thay đổi gì trên máy.

## Đã gỡ (từ giai đoạn 1)

Thi thử JLPT, Sổ lỗi sai, Phân tích JLPT, JLPT AI Review, Đồng bộ/Ghép nối web. Dữ liệu cũ của người học vẫn nằm trong cơ sở dữ liệu, không bị xóa.

## Thay đổi trong đợt hoàn thiện MVP (giai đoạn 7.4)

**Sửa lỗi:**
- Kế hoạch AI rỗng suốt ngày nếu người học mở màn Nghe trước khi cài gói. Nay kế hoạch được lập lại ngay khi có bài, và khi bài trong kế hoạch bị gỡ.
- Lý do "kỹ năng cần cải thiện" từng hiện cho kỹ năng đã ở mức Khá/Vững.
- Kế hoạch giống hệt nhau qua nhiều ngày, do điểm lặp lại tính theo bậc thang.
- Kỹ năng yếu nhất có thể không được luyện khi các bài của nó đều đã gặp.
- Ô "Luyện nghe cá nhân hóa" luôn ghi "Chưa có". Nay ô này mở mục kế tiếp của kế hoạch.

**Giao diện:**
- Thống nhất tên "Luyện nghe theo cụm" và "Nghe chép chính tả" trên mọi màn.
- Chủ đề "Sức khỏe" và "Sở thích, sự kiện" có tên tiếng Việt; chip chủ đề trong kế hoạch dùng cùng tên với danh sách bài.

**Hiệu năng:** lập kế hoạch nhanh hơn khoảng 27 % (đọc lại chỉ bài có nội dung đổi).

**Công cụ nội dung:**
- `qa.py`: kiểm tra độc lập (schema, toàn vẹn, đáp án, lệch vị trí đáp án, trùng lặp, audio, căn chỉnh) và phiếu lấy mẫu cho người duyệt.
- `--format opus-speech`: audio nhỏ hơn khoảng 25 %.

**Kiểm thử:**
- Test thiết bị kiểm trợ năng cho mọi màn Nghe.
- Test hiệu năng đo trên thiết bị.
- Test người học giả lập.
- Kiểm tra nâng cấp thật từ DB v21 và v23.

## Chưa có trong bản này (bắt buộc trước khi phát hành)

1. **Nội dung:** 0/250 bài tập được duyệt. Đã có giọng thật (VOICEVOX Nemo) và audio thử cho 10 bản nháp. Còn thiếu: ngân sách sinh và review, người duyệt, bước sinh chunk drill / dictation.
2. **Ký bản release:** chưa có keystore. Chủ dự án tạo và giữ khóa ngoài repo; không tự tạo.
3. **`versionCode`** đang là 1; phải tăng ở mỗi bản phát hành.
4. **R8/minify** đang tắt; cân nhắc bật và chạy lại toàn bộ test.
5. Các bài 即時応答 trong gói mẫu (`b901`) luôn đặt đáp án đúng ở vị trí 1. Gói production phải đạt kiểm tra `answer_bias` của `qa.py`.

## Ghi công và giấy phép

- Nội dung do AI hỗ trợ tạo; chỉ bài đã được người duyệt mới vào gói production (`aiGenerated`, `review.reviewedBy` trong `pack.json`).
- Giọng đọc: **VOICEVOX Nemo** (chạy cục bộ). Credit bắt buộc: **「VOICEVOX Nemo」**. Audio không được dùng cho học máy. Credit hiện trong mục "Gói bài nghe" của màn Nghe (nguồn và giấy phép của từng gói đã cài).
- Chưa xác nhận với VOICEVOX việc đóng gói audio tạo sẵn vào app có được coi là phân phối lại hay không; cần làm trước khi phát hành.
