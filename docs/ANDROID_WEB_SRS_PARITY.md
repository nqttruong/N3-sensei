# Đặc tả SRS dùng chung: Android ladder-v1 ↔ Web `app/reviews/srs.py`

> **Lưu ý (2026-12-10):** Đồng bộ JLPT AI Review và mục JLPT AI Review đã được gỡ khỏi app Android (giai đoạn 1.2). Tài liệu này chỉ còn giá trị lịch sử. Xem `docs/APP_AUDIT.md` §5.4–5.5 và `docs/LISTENING_ROADMAP.md` M2.

Ngày: 2026-11-20. Nguồn thẩm quyền: code Android.
- `A/domain/srs/SpacedRepetitionScheduler.kt`
- `ReviewLadder.kt`, `ReviewInterval.kt`, `ReviewTime.kt`
- `SubmitReviewUseCase.kt`, `ReviewQueuePlanner.kt`, `ReviewSettings.kt`

(`A/` = `app/src/main/java/com/n3sensei/app/`.) Web đã có bản port `fastapi/backend/app/reviews/srs.py` (`ALGORITHM_VERSION = "ladder-v1"`).

**Không được thay đổi thuật toán.** Tài liệu này chỉ đặc tả đúng hành vi hiện có để hai bên khớp nhau.

## 1. Input / Output

**Input:**
- `current`: tiến độ hiện tại, hoặc `null` với mục mới (Android không có trạng thái NEW, mục mới là **không có dòng**). Gồm `state, step_index, interval_minutes, due_at, last_reviewed_at, review_count, lapse_count, created_at`.
- `rating ∈ {AGAIN, HARD, GOOD, EASY}` (UI tiếng Việt: Quên, Khó, Tốt, Dễ).
- `now`: thời điểm trả lời (Instant, UTC, độ chính xác mili giây trên Android).
- `zone`: múi giờ **hiện tại của thiết bị** lúc trả lời.
- `ladder`: danh sách khoảng. Mặc định `20m,1h,1d,2d,1w,2w,1mo`, người học sửa được (tối đa 12 bước, tăng dần, mỗi bước ≤ 366 ngày; `ReviewLadder.kt`).

**Output:**
- Tiến độ mới: `state, step_index, interval_minutes, due_at, last_reviewed_at = now, review_count + 1, lapse_count (+1 nếu lapse), created_at` (giữ nguyên hoặc `now` với mục mới), `updated_at = now`.
- Bản ghi lịch sử: `rating, reviewed_at = now, interval_before_minutes` (= interval cũ, 0 nếu mục mới), `interval_after_minutes, due_at_after, was_new, request_id`.

## 2. Chuyển trạng thái (`SpacedRepetitionScheduler.kt:36-104`)

```
nextStep(null, AGAIN|HARD) = 0;  nextStep(null, GOOD) = 1;  nextStep(null, EASY) = 2
nextStep(s, AGAIN) = 0;  nextStep(s, HARD) = s;  nextStep(s, GOOD) = s+1;  nextStep(s, EASY) = s+2
```

- Bước được clamp vào `[0, lastIndex]`. Bước đã lưu cũng được clamp trước khi tính, nếu ladder đã bị rút ngắn.
- `state`:
  - `MASTERED` nếu `step >= lastIndex`;
  - `REVIEW` nếu `step >= reviewStartIndex` (bước đầu tiên tính theo ngày/tuần/tháng);
  - còn lại `LEARNING`.
- **Lapse** chỉ khi `rating == AGAIN` **và** state trước đó là `REVIEW` hoặc `MASTERED`. Mục mới bị AGAIN không phải lapse.
- `due_at = ladder[step].addTo(now, zone)`; `interval_minutes = Duration.between(now, due_at).toMinutes()` (cắt phần lẻ về 0).
- Mục đã có lịch **không bị viết lại** khi đổi ladder: thay đổi chỉ áp dụng từ lần trả lời kế tiếp.

## 3. Quy tắc thời gian (`ReviewInterval.kt:37`, `ReviewTime.kt`)

- **Phút, giờ**: cộng đúng khoảng thời gian trôi qua.
- **Ngày, tuần, tháng**: cộng **theo lịch tại `zone`**, giữ nguyên giờ địa phương.
  - Qua mốc DST, 1 ngày có thể là 23 hoặc 25 giờ.
  - Tháng: cùng ngày của tháng sau, clamp về ngày cuối tháng (31/01 + 1 tháng = 28 hoặc 29/02).
  - Dùng `java.time` `ZonedDateTime.plusDays/plusWeeks/plusMonths`. Khi rơi vào khoảng giờ không tồn tại do DST, `java.time` dịch giờ về sau đúng bằng độ dài khoảng trống.
- **Ranh giới ngày** (giới hạn mỗi ngày, quá hạn) là nửa đêm địa phương tại `zone` hiện tại. Thời điểm lưu dạng UTC, nên đổi múi giờ chỉ dời ranh giới ngày, không dời `due_at`.
- **Đến hạn**: `due_at <= now`. **Quá hạn**: `due_at < startOfDay(now)`.

## 4. Giới hạn mỗi ngày và hàng đợi (không thuộc công thức, nhưng ảnh hưởng tiến độ)

- **Giới hạn từ mới theo từng loại**: mặc định 20 / 10 / 10.
  - Đếm `was_new = 1` trong `[startOfDay, startOfNextDay)` ngay **trong transaction ghi** (`ProgressDao.kt:105-120`).
  - Hết hạn mức thì `NEW_LIMIT_REACHED`, **không ghi gì**.
- **Lượt ôn mỗi ngày** (mặc định 200) chỉ giới hạn lúc lập hàng đợi (`ReviewQueuePlanner.kt:24-35`).
- Khi có nhiều thiết bị, các bộ đếm phải tính **mọi câu trả lời của người học**, ở bất kỳ thiết bị nào, trong ngày địa phương của người học.

## 5. Các trường hợp biên

1. Ladder tùy chỉnh có bước cuối nằm trước bước "theo ngày" đầu tiên (ví dụ `10m,1d`): GOOD từ mục mới lên bước 1 = `lastIndex`, nên MASTERED (V14).
2. Bước đã lưu lớn hơn ladder hiện tại được clamp (V15).
3. Giây và mili giây lẻ được giữ trong `due_at`; `interval_minutes` cắt phần lẻ (V16).
4. Qua năm mới, qua cuối tháng, qua DST (V11, V12, V17).
5. Giờ địa phương gần nửa đêm: phép cộng lịch giữ nguyên giờ (V13).
6. Lapse chỉ khi trước đó là REVIEW hoặc MASTERED (V05, V06, V10).

## 6. Test vector (sinh từ `SpacedRepetitionScheduler` thật, Kotlin)

Mỗi dòng được chạy qua code Android ngày 2026-11-20. Tiến độ trước đó (nếu có) có `review_count = 3`, `created_at = 2025-12-01T00:00:00Z`. Cột "Trước" ghi state/step/lapse.

| ID | Ladder | Trước | Rating | now (UTC) | Zone | State | Step | interval_min | due_at (UTC) | lapse | reviews | was_new |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| V01 | mặc định | mới | AGAIN | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | LEARNING | 0 | 20 | 2026-11-20T03:20:00Z | 0 | 1 | true |
| V02 | mặc định | mới | HARD | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | LEARNING | 0 | 20 | 2026-11-20T03:20:00Z | 0 | 1 | true |
| V03 | mặc định | mới | GOOD | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | LEARNING | 1 | 60 | 2026-11-20T04:00:00Z | 0 | 1 | true |
| V04 | mặc định | mới | EASY | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | REVIEW | 2 | 1440 | 2026-11-21T03:00:00Z | 0 | 1 | true |
| V05 | mặc định | REVIEW/2/lapse 1 | AGAIN | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | LEARNING | 0 | 20 | 2026-11-20T03:20:00Z | 2 | 4 | false |
| V06 | mặc định | LEARNING/1 | AGAIN | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | LEARNING | 0 | 20 | 2026-11-20T03:20:00Z | 0 | 4 | false |
| V07 | mặc định | REVIEW/3 | HARD | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | REVIEW | 3 | 2880 | 2026-11-22T03:00:00Z | 0 | 4 | false |
| V08 | mặc định | REVIEW/5 | EASY | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | MASTERED | 6 | 43200 | 2026-12-20T03:00:00Z | 0 | 4 | false |
| V09 | mặc định | MASTERED/6 | GOOD | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | MASTERED | 6 | 43200 | 2026-12-20T03:00:00Z | 0 | 4 | false |
| V10 | mặc định | MASTERED/6 | AGAIN | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | LEARNING | 0 | 20 | 2026-11-20T03:20:00Z | 1 | 4 | false |
| V11 | mặc định | REVIEW/5 | GOOD | 2026-01-31T05:00:00Z | Asia/Ho_Chi_Minh | MASTERED | 6 | 40320 | 2026-02-28T05:00:00Z | 0 | 4 | false |
| V12 | mặc định | REVIEW/2 | GOOD | 2026-03-28T11:00:00Z | Europe/Berlin | REVIEW | 3 | 2820 | 2026-03-30T10:00:00Z | 0 | 4 | false |
| V13 | mặc định | REVIEW/1 | GOOD | 2026-11-20T16:59:00Z | Asia/Ho_Chi_Minh | REVIEW | 2 | 1440 | 2026-11-21T16:59:00Z | 0 | 4 | false |
| V14 | `10m,1d` | mới | GOOD | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | MASTERED | 1 | 1440 | 2026-11-21T03:00:00Z | 0 | 1 | true |
| V15 | mặc định | MASTERED/9 | HARD | 2026-11-20T03:00:00Z | Asia/Ho_Chi_Minh | MASTERED | 6 | 43200 | 2026-12-20T03:00:00Z | 0 | 4 | false |
| V16 | mặc định | mới | AGAIN | 2026-11-20T03:00:30.500Z | Asia/Ho_Chi_Minh | LEARNING | 0 | 20 | 2026-11-20T03:20:30.500Z | 0 | 1 | true |
| V17 | mặc định | REVIEW/4 | HARD | 2026-12-31T20:00:00Z | Asia/Ho_Chi_Minh | REVIEW | 4 | 10080 | 2027-01-07T20:00:00Z | 0 | 4 | false |

Ghi chú:
- V12: 2 ngày qua mốc chuyển giờ mùa hè ở Berlin, tức 47 giờ = 2820 phút.
- V11: 31/01 + 1 tháng = 28/02.

Hai bên đều phải chạy bảng này trong test suite của mình (Kotlin unit test và pytest). Vector V12 đặc biệt kiểm tra `timedelta` trên datetime có múi giờ của Python, vì nó có thể khác `java.time` ở khoảng giờ không tồn tại do DST.

## 7. Sai khác đã biết hoặc cần kiểm tra ở bản port Web

| Điểm | Android | Web `srs.py` | Rủi ro |
|---|---|---|---|
| Mục mới | không có dòng | `NEW_ITEM` (state NEW, `step=None`) | Không ảnh hưởng nếu ánh xạ NEW ↔ không có dòng |
| Phút | `Duration.toMinutes()` (cắt về 0) | `// 60` (làm tròn xuống) | Như nhau vì luôn dương |
| Độ chính xác thời gian | mili giây | micro giây | Web phải lưu đúng mili giây Android gửi, không tự sinh `now` cho câu trả lời đến từ Android |
| Giờ không tồn tại do DST | `java.time` dịch giờ về sau | Python wall-clock rồi `astimezone` | **Chưa xác minh**. Cần thêm vector rơi đúng vào khoảng giờ bị bỏ qua (ví dụ Europe/Berlin 2026-03-29 02:30). Việt Nam không có DST |
| Ladder | theo cài đặt của từng thiết bị | `DEFAULT_LADDER` nếu không được cấu hình | **Cao**: Web phải dùng ladder Android đã công bố |
| Múi giờ | múi giờ thiết bị lúc trả lời | `resolve_zone(name)` (mặc định UTC) | **Cao**: Web phải dùng múi giờ của người học, không dùng UTC |
| Giới hạn mỗi ngày | đếm trong transaction Room | Web đếm trên dữ liệu Web | Phải đếm cả câu trả lời của Android |

## 8. Phương án A và B

- **A. Hai bên cùng triển khai, dùng chung test vector** (đề xuất).
  - Ưu điểm:
    - Android vẫn offline-first, không phải đổi code SRS;
    - Web đã có bản port;
    - câu trả lời trên Web có kết quả ngay.
  - Nhược điểm:
    - phải giữ hai bản code khớp nhau, có test vector bảo vệ;
    - cài đặt (ladder, múi giờ) phải đồng bộ.
- **B. FastAPI tính tập trung khi online, Android tính khi offline.**
  - Nhược điểm:
    - vẫn phải có thuật toán trên Android khi offline, nên vẫn là hai bản code;
    - thêm độ trễ;
    - xung đột khó giải thích hơn khi Android offline lâu.

**Đề xuất:** A, kèm **ba quy tắc** để không cần "một nơi tính đúng duy nhất":
1. **Nhật ký câu trả lời là nguồn sự thật.** Mỗi câu trả lời là một event bất biến với `request_id`, mang sẵn kết quả `due_at_after` và `interval_after_minutes` của thiết bị đã chấm. Không thiết bị nào tính lại `due_at` của event thiết bị khác.
2. **Tiến độ của một mục = gộp các event theo `(reviewed_at, request_id)`.**
   - `step` tính bằng `nextStep` qua các rating (không phụ thuộc múi giờ);
   - `state = stateFor(step)`;
   - `due_at`, `interval` lấy từ **event cuối**;
   - `review_count` = số event;
   - `lapse` đếm theo state trước mỗi event;
   - `created_at` = event đầu.

   Cách gộp này tái tạo đúng kết quả của `schedule` cho mọi chuỗi event mà không cần biết múi giờ của từng event, **miễn là ladder không đổi giữa các event**. Nếu ladder đã đổi, bước tính lại có thể khác: Android clamp theo ladder tại thời điểm từng câu trả lời. Vì vậy cần lưu kèm `ladder` (hoặc `step_after`) trong mỗi event mới; xem contract §4.
3. Đổi ladder không viết lại `due_at` đã có, đúng như Android hiện làm.

## 9. Việc phải làm, không đổi thuật toán

- Android công bố cài đặt SRS (ladder, giới hạn, bài Kanji, múi giờ IANA) lên Web.
- Web chạy bảng vector §6 trong pytest; Android thêm vector §6 vào unit test.
- Thêm vector cho khoảng giờ không tồn tại do DST trước khi coi hai bên là tương đương ở múi giờ có DST.
