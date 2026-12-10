# Hợp đồng tiếp tục phiên học Android ↔ Web (bản thiết kế bàn giao)

> **Lưu ý (2026-12-10):** Đồng bộ JLPT AI Review và mục JLPT AI Review đã được gỡ khỏi app Android (giai đoạn 1.2). Tài liệu này chỉ còn giá trị lịch sử. Xem `docs/APP_AUDIT.md` §5.4–5.5 và `docs/LISTENING_ROADMAP.md` M2.

Ngày: 2026-11-20. Trạng thái: **THIẾT KẾ**. Chưa có code Android hay Web nào triển khai.

Tài liệu dựa trên audit trong `ANDROID_WEB_LEARNING_FEATURE_AUDIT.md` và đặc tả SRS trong `ANDROID_WEB_SRS_PARITY.md`. Phải tương thích với:
- QR pairing và device credential hiện có;
- `/sync/push`, `/sync/changes`, `/sync/learning-progress/snapshots`;
- Room v18 và backend migration 0015.

## 1. Hiện trạng: chưa thể tiếp tục phiên

Các bài test E2E ở §8 hiện đều là **GAP**, vì Android không lưu:
- hàng đợi có thứ tự;
- `request_id` đã cấp sẵn cho thẻ chưa trả lời;
- phạm vi phiên;
- trạng thái thẻ đã bị bỏ qua;
- liên kết câu trả lời ↔ phiên.

Bằng chứng: `ReviewSessionViewModel.kt:73-88, 165-183`; `review_sessions` chỉ có 6 cột. Truy vấn lại khi resume sẽ cho ra hàng đợi khác, vì thẻ mới đến hạn, giới hạn ngày và thứ tự khóa học đều thay đổi theo thời gian. Do đó **không được** tái tạo hàng đợi bằng truy vấn.

## 2. Thay đổi Android bắt buộc (migration tối thiểu, đề xuất v19, chỉ thêm)

```sql
-- Mở rộng review_sessions (ALTER TABLE ADD COLUMN; dòng cũ nhận mặc định)
scope_type TEXT NULL            -- VOCABULARY|KANJI|GRAMMAR|NULL(=tất cả)
scope_mode TEXT NOT NULL DEFAULT 'SCHEDULED'   -- SCHEDULED|DUE_ONLY|FORGOTTEN
status TEXT NOT NULL DEFAULT 'LEGACY'          -- ACTIVE|PAUSED|COMPLETED|ABANDONED|LEGACY
revision INTEGER NOT NULL DEFAULT 0            -- tăng ở mỗi thay đổi trạng thái phiên
origin_device_id TEXT NULL
ladder TEXT NULL                -- ladder đã dùng để lập phiên (vd "20m,1h,1d,...")
content_versions_json TEXT NULL -- {"pack-id": version} lúc lập phiên
updated_at INTEGER NOT NULL DEFAULT 0

-- Bảng mới: hàng đợi cố định của phiên
CREATE TABLE review_session_items (
  session_id TEXT NOT NULL, position INTEGER NOT NULL,
  item_type TEXT NOT NULL, item_id TEXT NOT NULL,
  request_id TEXT NOT NULL,     -- cấp khi lập phiên, dùng lại mãi mãi cho vị trí này
  reason TEXT NOT NULL,         -- NEW|DUE|FORGOTTEN (CardReason)
  outcome TEXT NOT NULL DEFAULT 'PENDING', -- PENDING|ANSWERED|SKIPPED_LIMIT|UNAVAILABLE
  answered_at INTEGER NULL, answered_by_device TEXT NULL,
  PRIMARY KEY(session_id, position), UNIQUE(request_id)
);
```

- `rating` không lưu lặp lại: lấy từ `review_records` theo `request_id`.
- **Không đồng bộ** trạng thái lật thẻ (`isAnswerRevealed`): resume luôn bắt đầu từ mặt trước. Nó không ảnh hưởng tiến độ.
- Thay đổi logic Android:
  1. Lập phiên thì ghi `review_sessions` và toàn bộ `review_session_items` trong **một transaction**, status `ACTIVE`.
  2. Mở màn ôn thì **resume** phiên ACTIVE/PAUSED cùng phạm vi, thay vì tạo phiên mới, giống `StartOrResumePractice` của Contrast Lab (`ContrastPracticeUseCases.kt:29-56`).
  3. Trả lời dùng `request_id` của vị trí. `SubmitReviewUseCase` không đổi.
  4. `NEW_LIMIT_REACHED` ghi `outcome = SKIPPED_LIMIT`, không ghi câu trả lời.
  5. Mục không còn trong nội dung ghi `UNAVAILABLE`.
  6. `COMPLETED` khi **mọi vị trí khác PENDING**. Không suy từ `planned`.
- Thuật toán SRS, `learning_progress` và `review_records` giữ nguyên.

## 3. Mô hình dữ liệu dùng chung

| Trường | Ý nghĩa | Nguồn thẩm quyền |
|---|---|---|
| `session_id` | UUID, thiết bị lập phiên tạo | thiết bị tạo |
| `revision` | số nguyên, so sánh-và-ghi cho thay đổi trạng thái phiên (claim, pause, complete) | máy chủ |
| `status` | ACTIVE / PAUSED / COMPLETED / ABANDONED | máy chủ, theo revision |
| `items[]` | vị trí, `item_type`, `item_id`, `request_id`, `reason`: **bất biến** sau khi tạo | thiết bị tạo |
| `outcome` của từng vị trí | suy ra từ event có `request_id` của vị trí đó | nhật ký event |
| `owner_device_id`, `lease_expires_at` | thiết bị đang học, tùy chọn để cảnh báo | máy chủ |
| `ladder`, `zone` | cài đặt SRS dùng khi chấm | cài đặt người học đã công bố |
| `content_versions` | phiên bản gói lúc lập phiên | thiết bị tạo |

**Quy tắc cốt lõi: một vị trí chỉ có một câu trả lời.** `request_id` được cấp sẵn cho từng vị trí và máy chủ dedupe theo `request_id`. Hệ quả:
- thiết bị nào trả lời vị trí đó trước thì câu trả lời của nó được giữ;
- gửi lại cùng nội dung là `duplicate`;
- thiết bị khác trả lời **khác** cho cùng vị trí bị từ chối (409).

## 4. API đề xuất (Web triển khai; không sửa contract hiện có)

Tất cả nằm dưới `/api/v1/sync`, dùng Bearer device credential như hiện tại. Phía trình duyệt dùng route Web principal tương ứng.

### 4.1 Cài đặt SRS: `PUT /sync/learning-settings` (Android công bố) và `GET` (Web đọc)
```json
{"settings_revision": 7, "ladder": "20m,1h,1d,2d,1w,2w,1mo",
 "limits": {"new_vocabulary": 20, "new_kanji": 10, "new_grammar": 10, "reviews_per_day": 200},
 "kanji_review_lessons": {"N3": ["all"], "N2": ["n2k-l01"]}, "time_zone": "Asia/Ho_Chi_Minh",
 "updated_at": "2026-11-20T04:00:00Z"}
```

### 4.2 Tạo hoặc cập nhật phiên: `PUT /sync/review-sessions/{session_id}`
```json
{"expected_revision": 0, "status": "ACTIVE", "scope": {"type": null, "mode": "SCHEDULED"},
 "ladder": "20m,1h,1d,2d,1w,2w,1mo", "content_versions": {"mimikara-n3-vocab": 2},
 "started_at": "2026-11-20T04:00:00Z", "last_activity_at": "2026-11-20T04:08:00Z",
 "items": [
   {"position": 0, "item_type": "VOCABULARY", "item_id": "n3v-v001",
    "request_id": "0b7c…", "reason": "DUE"},
   {"position": 1, "item_type": "KANJI", "item_id": "n3k-012",
    "request_id": "5d21…", "reason": "NEW"}
 ]}
```

- Phản hồi: `{"data": {"session_id": "…", "revision": 1, "status": "ACTIVE"}}`.
- `items` chỉ được gửi lúc tạo (revision 0). Gửi lại khác đi thì trả 409.
- `expected_revision` sai thì trả 409, kèm bản hiện tại của máy chủ.

### 4.3 Danh sách phiên đang dở: `GET /sync/review-sessions?status=ACTIVE,PAUSED`
Mỗi phiên trả về: số vị trí, số đã trả lời, `next_position` (vị trí PENDING nhỏ nhất), `owner_device_id`, `revision`.

### 4.4 Tiếp tục phiên: `POST /sync/review-sessions/{id}/claim`
```json
{"expected_revision": 3, "device_id_hint": "web"}
```
- Phản hồi trả về `revision` mới, `items` kèm `outcome` từng vị trí, và `content_availability` theo vị trí.
- Thiết bị khác thấy `owner` đổi ở lần đồng bộ tiếp theo, và hiện "phiên đang được tiếp tục trên thiết bị khác".

### 4.5 Trả lời: `POST /sync/review-sessions/{id}/answers`
```json
{"position": 10, "request_id": "a3c1…", "item_type": "VOCABULARY", "item_id": "n3v-v011",
 "rating": "GOOD", "reviewed_at": "2026-11-20T05:00:00.120Z",
 "interval_before_minutes": 1440, "interval_after_minutes": 2880,
 "due_at_after": "2026-11-22T05:00:00.120Z", "step_after": 3, "was_new": false,
 "ladder": "20m,1h,1d,2d,1w,2w,1mo"}
```

- Máy chủ kiểm tra:
  - `request_id` khớp vị trí;
  - vị trí chưa có câu trả lời khác;
  - giới hạn từ mới trong ngày địa phương (`time_zone`), đếm event của **mọi thiết bị**.
- Ghi event vào **cùng bảng event** với `/sync/push`, kèm `origin` và `session_id`, rồi phát vào `/sync/changes`.
- **Kết quả:**
  - `{"status": "applied" | "duplicate"}`;
  - `409` nếu vị trí đã có câu trả lời khác;
  - `{"status": "new_limit_reached"}` thì vị trí thành `SKIPPED_LIMIT` và không có event nào được ghi.
- Android offline vẫn gửi lịch sử qua `/sync/push` như hiện nay. Để máy chủ gắn event vào vị trí qua `request_id`, Android cần gửi kèm danh sách vị trí của phiên (§4.2).

### 4.6 Hoàn thành hoặc tạm dừng: `POST /sync/review-sessions/{id}/status`
```json
{"expected_revision": 5, "status": "COMPLETED"}
```
Máy chủ chỉ chấp nhận `COMPLETED` khi mọi vị trí khác PENDING.

### 4.7 Feed: thêm entity type vào `/sync/changes`
- `learning_review_event`: event từ **mọi nguồn**, gồm cả Web. Payload như §4.5, cộng `origin` và `session_id`.
- `review_session`: revision, status, owner, outcome từng vị trí.
- `learning_settings`.

Android áp dụng event mới bằng `applyReview` với `request_id` của event. Event đã có thì là DUPLICATE, nên không bị tính hai lần. Riêng event có `reviewed_at` cũ hơn câu trả lời mới nhất trên máy thì không chạy lại bộ lập lịch; thay vào đó gộp lại tiến độ theo `ANDROID_WEB_SRS_PARITY.md` §8. Đây là thay đổi Android P1.

### 4.8 Nội dung để Web hiển thị đủ
- **Nội dung gốc**: Web đã import gói Git-tracked. Cần thêm:
  - đối chiếu phiên bản gói (`content_packs.version` ↔ `learning_content_items.source_version`/`content_hash`);
  - gói nhập tay ngoài Git.
- **Nội dung người học** (P1, `PUT /sync/user-content`, theo từng bản ghi có `updated_at`):
  - từ `user-w-…` (expression, reading, furigana, meaning_vi, part_of_speech, note);
  - `user_word_translations`;
  - ví dụ `user-x-…` và `user_kanji_examples`;
  - `user_content_edits` (field, value, base_value, base_changed);
  - `item_marks`;
  - `user_words.study_state`.
- Thiếu nội dung cho một vị trí thì Web báo `UNAVAILABLE` cho vị trí đó và cho bỏ qua mà không chấm. **Không tự sắp lại hàng đợi.**

## 5. Xung đột và bảo vệ dữ liệu

| Tình huống | Quy tắc |
|---|---|
| Web và Android cùng mở một phiên | Claim bằng `expected_revision`. Bên thua nhận 409 kèm bản mới. Mỗi vị trí vẫn chỉ có một câu trả lời nhờ `request_id` cấp sẵn |
| Hai thiết bị trả lời cùng vị trí, cùng nội dung | `duplicate` |
| Hai thiết bị trả lời cùng vị trí, khác nội dung (Android offline) | Câu trả lời đến máy chủ trước được giữ. Android nhận 409, và cơ chế xung đột v18 lưu lại, **không xóa câu trả lời trên máy**. Cần quyết định (P1): Android giữ bản ghi của mình nhưng đánh dấu `superseded`, rồi gộp lại tiến độ theo event máy chủ đã nhận. Cần thêm cột hoặc bảng, **chưa triển khai** |
| Phiên đã hoàn thành trên A, B vẫn offline | B gửi status hoặc câu trả lời với revision cũ thì bị 409. Các vị trí B đã trả lời mà A chưa trả lời vẫn hợp lệ. Vị trí trùng xử lý như dòng trên |
| Mất phản hồi sau khi gửi câu trả lời | Gửi lại đúng `request_id` và nội dung, được `duplicate`. Câu trả lời đã được ghi vào Room trước khi gửi, nên không mất |
| Gói nội dung đổi phiên bản giữa phiên | Vị trí có mục bị xóa thành `UNAVAILABLE`, không bị tính sai (giống Contrast Lab `unavailablePositions`). Mục còn tồn tại thì vẫn dùng `item_id` cũ |
| Mở phiên trên thiết bị khác | Chỉ đọc, không đổi SRS. Chỉ câu trả lời mới tạo event |
| "Đã hiển thị" và "đã trả lời" | Chỉ event mới là "đã trả lời". Không đồng bộ việc hiển thị hay lật thẻ |
| Credential bị thu hồi | Dừng; không xóa dữ liệu local (đã đúng ở v18) |

## 6. Trình tự triển khai đề xuất

- **P0, cần để tiếp tục phiên được:**
  1. Android: migration v19 (§2), resume phiên trên máy, cấp `request_id` theo vị trí.
  2. Android: công bố cài đặt SRS (§4.1).
  3. Web: bảng phiên và vị trí, các API §4.2–4.6, dùng ladder và múi giờ Android cho `srs.py`.
  4. Web: phát `learning_review_event` và `review_session` vào feed (§4.7).
- **P1:**
  - Android áp dụng event và phiên từ feed (Web → Android), kèm quy tắc gộp tiến độ;
  - đồng bộ nội dung người học và đánh dấu;
  - chính sách `superseded` khi xung đột thật.
- **P2:** thi thử (`exam_attempts` có `current_question_id`), sổ lỗi, Contrast Lab.

## 7. Phạm vi không làm
- Không đồng bộ trạng thái lật thẻ.
- Không suy ra thời lượng học.
- Không suy ra "hoàn thành bài" từ việc mở bài.
- Không để Web tự lập hàng đợi cho phiên tạo trên Android.

## 8. Kịch bản kiểm thử E2E (trạng thái hiện tại)

| # | Kịch bản | Hiện tại | Điều kiện để đạt |
|---|---|---|---|
| 1 | Android học 10/30 thẻ, Web tiếp tục ở thẻ 11 | **GAP**: không lưu hàng đợi | P0 §2, §4.2–4.5 |
| 2 | Android hoàn thành phiên, Web thấy completed | **GAP một phần**: snapshot có `finished`, nhưng không có hàng đợi hay status | P0 |
| 3 | Web trả lời một thẻ, Android nhận tiến độ mới | **GAP**: không có chiều Web → Android | P1 §4.7 |
| 4 | Gửi lại cùng một review event không bị tính hai lần | **PASS**: `request_id`, `applyReview` DUPLICATE, `/sync/push` duplicate (`ReviewEventConflictTest`) | Giữ nguyên |
| 5 | Android offline trong khi Web học tiếp | **GAP** | P1 và chính sách xung đột §5 |
| 6 | Hai thiết bị cùng resume một phiên | **GAP** | Claim theo revision §4.4 |
| 7 | Android có dữ liệu cũ trước khi ghép nối | **PASS** cho tiến độ và lịch sử (backfill v17, `ProgressSnapshotSyncTest`). **GAP** cho phiên | |
| 8 | Nội dung đổi phiên bản khi phiên chưa kết thúc | **GAP** cho phiên SRS. Contrast Lab đã xử lý trên máy | `UNAVAILABLE` theo vị trí |
| 9 | Khôi phục phiên sau khi khởi động lại app | **FAIL**: mở lại là tạo phiên mới (`ReviewSessionViewModel.kt:179-181`) | P0 §2 |
| 10 | Mất mạng ngay sau khi ghi nhận câu trả lời | **PASS** cho câu trả lời: đã ghi Room trước, gửi lại cùng `request_id`. **GAP** cho trạng thái phiên | |

Chi tiết từng bước test, để phía Web viết test tự động:
1. Lập phiên 30 vị trí (đã biết `request_id`); trả lời 0–9 trên Android; đồng bộ. Web `GET` thấy `next_position = 10`, claim, trả lời vị trí 10. Android pull thấy vị trí 10 đã ANSWERED và tiến độ mục đó đúng theo vector §6 của tài liệu SRS.
2. Gửi lại câu trả lời vị trí 10 với cùng `request_id`: nhận `duplicate`, tổng số event không đổi.
3. Android offline trả lời vị trí 11 bằng GOOD, Web trả lời vị trí 11 bằng AGAIN. Câu trả lời đến trước được giữ; bên sau nhận 409 và không mất dữ liệu trên máy.
4. Claim đồng thời bằng cùng `expected_revision`: đúng một bên thành công.
5. Gói nội dung bị xóa mục ở vị trí 15: vị trí đó UNAVAILABLE và không làm tăng số câu sai.
