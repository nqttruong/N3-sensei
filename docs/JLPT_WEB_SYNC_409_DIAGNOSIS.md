# HTTP 409 "request_id đã được dùng cho sự kiện khác" — chẩn đoán và yêu cầu hỗ trợ backend

> **Lưu ý (2026-12-10):** Đồng bộ JLPT AI Review và mục JLPT AI Review đã được gỡ khỏi app Android (giai đoạn 1.2). Tài liệu này chỉ còn giá trị lịch sử. Xem `docs/APP_AUDIT.md` §5.4–5.5 và `docs/LISTENING_ROADMAP.md` M2.

Ngày: 2026-11-20. Gửi tới AI/nhóm phụ trách JLPT AI Review FastAPI.

Repository Web chỉ được đọc, không sửa. Tài liệu này không chứa credential, token hay dữ liệu học tập.

## 1. Quy tắc phía backend (đọc từ mã nguồn)

Nguồn: `backend/app/sync/router.py`, hàm `push`; model `AndroidReviewEvent`.

- `android_review_events.request_id` là **UNIQUE trên toàn hệ thống**, không phân theo thiết bị.
- Một request_id gửi lại chỉ được coi là `duplicate` khi thỏa **cả hai** điều kiện:
  - cùng `device_id` với lần gửi đầu;
  - giống hệt 7 trường: `item_type`, `item_id`, `rating`, `reviewed_at`, `interval_before_minutes`, `interval_after_minutes`, `due_at_after`.
- Nếu không thỏa, `ConflictError` (409) được raise và **cả request bị rollback**, kể cả những event hợp lệ trong cùng lô.
- Mỗi lần ghép nối (QR hoặc khóa) tạo một `SyncDevice` mới, tức một `device_id` mới.

## 2. Nguyên nhân phía Android

- Android không bao giờ sửa một dòng `review_records` sau khi đã ghi. Ngoại lệ duy nhất: điền `request_id` cho dòng đang NULL, chỉ một lần.
- `request_id` là UNIQUE trong Room. Request body được dựng từ các trường không đổi, timestamp ở độ chính xác mili giây.

Vì vậy, cùng một request_id không thể mang nội dung khác nhau từ cùng một điện thoại.

Con đường dẫn tới 409:
1. Điện thoại ghép nối lần 1 (device A) và đã gửi lịch sử.
2. Điện thoại ghép nối lại (device B), thường với **URL khác**, ví dụ URL tunnel thay đổi.
3. Android coi URL mới là "máy chủ khác", nên đặt lại con trỏ lịch sử và gửi lại toàn bộ.
4. Máy chủ thấy request_id đã tồn tại với `device_id = A`, khác B, nên trả 409.

Các trường hợp khác cũng dẫn tới cùng kết quả:
- cài lại app (mất SharedPreferences, nên con trỏ quay về 0);
- khôi phục cùng một bản sao lưu lên hai máy.

Đây là trường hợp **"cùng một sự kiện, khác thiết bị gửi"**. Không phải serialize khác, không phải dữ liệu bị đổi, không phải lỗi migration.

## 3. Cách Android xử lý (không đổi ID, không xóa)

1. Đọc bản sao của máy chủ từ `/sync/changes` (`android_review_event`, có `request_id` và đủ 7 trường). Lần đầu, Android quét toàn bộ feed một lần cho mỗi máy chủ.
2. Trước khi gửi, đối chiếu từng event:
   - **giống hệt** → "đã có trên máy chủ", không gửi;
   - **khác** → xung đột đã được chứng minh, không gửi, chờ quyết định.
3. Event không có bản sao: gửi bình thường. Gặp 409 thì chia đôi lô cho tới khi tách được đúng event bị từ chối. Các event độc lập vẫn được xác nhận.
4. Event bị từ chối được lưu vào bảng `sync_event_conflicts` gồm:
   - id local, request_id, loại, thời điểm;
   - fingerprint SHA-256 của 7 trường;
   - thông điệp máy chủ, `device_id`, tag băm của credential.

   Event đó chỉ được gửi lại sau một lần ghép nối mới hoặc khi người học bấm "Thử lại", không lặp vô hạn.
5. Con trỏ lịch sử chỉ tiến qua một trang khi mọi event trong trang đã được xác nhận, đã có trên máy chủ, hoặc đã được ghi nhận là xung đột.

## 4. Đề nghị cho backend (tùy chọn, không bắt buộc để Android chạy)

1. **Phản hồi 409 chi tiết hơn.** Hiện chỉ có thông điệp chung. Đề xuất `error.details`, ví dụ:

   ```json
   {"request_id": "…", "reason": "other_device" | "different_payload", "fields": ["rating"]}
   ```

   Như vậy Android có thể phân loại ngay mà không cần tách lô.
2. **Cân nhắc phạm vi idempotency.** Chỉ có một người dùng duy nhất, nên có thể coi request_id đã tồn tại với **cùng 7 trường** là `duplicate` kể cả khi khác `device_id`, thay vì 409. Đây là quyết định của phía Web.
3. **Truy vấn chẩn đoán chỉ đọc**, chạy trên database Web để xác nhận nguyên nhân:

   ```sql
   BEGIN READ ONLY;
   -- Các thiết bị đã ghép nối
   SELECT left(id::text, 8) AS device, name, paired_at, revoked_at, last_push_at FROM sync_devices ORDER BY paired_at;
   -- Số event theo thiết bị
   SELECT left(device_id::text, 8) AS device, count(*) FROM android_review_events GROUP BY 1;
   -- Tra một request_id (lấy 8 ký tự đầu hiển thị trong app ở mục xung đột)
   SELECT left(device_id::text, 8), item_type, item_id, rating, reviewed_at, interval_before_minutes,
          interval_after_minutes, due_at_after
   FROM android_review_events WHERE request_id::text LIKE '<8 ký tự đầu>%';
   ROLLBACK;
   ```

   Nếu event thuộc một `device_id` cũ (đã thu hồi hoặc đã ghép nối trước đó) và 7 trường khớp với dòng tương ứng trên điện thoại, nguyên nhân là đúng như mục 2.

Trong quá trình làm, Claude không được cấp quyền truy vấn database Web nên chưa chạy được truy vấn này.
