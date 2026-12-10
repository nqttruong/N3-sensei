# PR 8: N2 chỉ học offline trên Android

> **Lưu ý (2026-12-10):** Đồng bộ JLPT AI Review và mục JLPT AI Review đã được gỡ khỏi app Android (giai đoạn 1.2). Tài liệu này chỉ còn giá trị lịch sử. Xem `docs/APP_AUDIT.md` §5.4–5.5 và `docs/LISTENING_ROADMAP.md` M2.

Yêu cầu PR 8 đã đổi: **không** tích hợp N2 với Web Backend. N2 chạy hoàn toàn offline trên Android. N3 vẫn đồng bộ như trước. Báo cáo ngày 2026-11-27.

## 1. Trạng thái trước khi sửa

**Web Backend (`/media/truong/01DBB45ECE0C4E001/fastapi`)**
- Trong PR 8 bản đầu, repo này chỉ được **đọc**: phân tích router, schema, model và bộ quét nội dung.
- Không có file nào trong repo bị sửa trong phiên làm việc. Đã kiểm bằng `find -mmin -360`, loại trừ `.git`: 0 file.
- Không có API, migration Alembic, frontend hay deploy nào được tạo.
- Không chạy migration nào trên database server. Không có gì cần rollback.
- Các thay đổi chưa commit đang có trong repo đó là của người dùng, có từ trước, và được giữ nguyên.

**Android**
- PR 8 bản đầu chưa sửa file Android nào, chỉ đọc mã đồng bộ.
- Mọi thay đổi Android chưa commit thuộc PR 1–7 (bộ chọn cấp, workflow N2, SRS và tiến độ nhiều cấp) và được giữ nguyên.

**Hành vi đồng bộ trước khi sửa:** Android vẫn gửi dữ liệu N2 lên server qua ba kênh:
- `POST /sync/push`: mọi `review_records`, kể cả câu trả lời cho mục N2;
- `POST /sync/learning-progress/snapshots`: toàn bộ `learning_progress`, kể cả mục N2, cùng mọi phiên ôn;
- `/sync/learning-sessions`: manifest và câu trả lời của phiên N2 (`jlpt_level = 'N2'`).

Điều này trái với yêu cầu mới. Đây là phần duy nhất cần sửa.

## 2. Thay đổi PR 8 đã hoàn tác

Không có. PR 8 bản đầu chưa ghi gì vào backend hay Android, nên bước hoàn tác được bỏ qua theo yêu cầu (Phase 2, mục 6). Không dùng `git reset`, `git clean` hay lệnh xóa nào.

## 3. Thay đổi được giữ lại

- **Toàn bộ PR 1–7:** dữ liệu N2 trong Room, UI, learning engine, SRS, tiến độ và thống kê theo cấp, phiên giữ cấp khi resume, kiểm tra ID trùng giữa các gói.
- **Toàn bộ đồng bộ N3:** ghép nối (mã và QR), thu hồi thiết bị, change feed, outbox review event, snapshot, đồng bộ phiên, idempotency, xử lý xung đột 409.
- **Phiên tạo trước khi có cấp độ** (`jlpt_level` null) mà đã giao cho server: vẫn đồng bộ đầy đủ, kể cả câu trả lời Kanji N2 nằm trong phiên đó. Nếu cắt, phiên sẽ bị treo ở trạng thái chờ trên Web.

## 4. Thay đổi mới của PR 8 (chỉ Android)

Một nguồn quy tắc duy nhất trong `data/local/dao/StudyFilters.kt`:
- `OFFLINE_ONLY_LEVELS` là N5, N4, N2, N1, tức mọi cấp trừ N3.
- Cấp của một mục là cấp của bài chứa nó.
- Mã cấp lạ được xử lý như trước, tức vẫn đồng bộ.

| Kênh | Thay đổi |
|---|---|
| Review event (`ProgressDao.syncEventsAfter`, `countSyncEventsAfter`) | Bỏ bản ghi của mục N2 (`RECORD_STAYS_LOCAL`), trừ khi bản ghi thuộc một phiên trước khi có cấp đã giao cho server. Con trỏ upload chỉ đi qua các bản ghi này, không xóa hay sửa chúng. |
| Snapshot (`SyncProgressDao.progressRows`, `sessions`) | Không gồm tiến độ của mục N2 và phiên N2. |
| Phiên mới (`OfflineReviewSessionRepository.syncable`) | Phiên N2 tạo ra ở trạng thái `LOCAL_ONLY`, kèm ghi chú "chỉ học offline". Vẫn resume được trên máy. |
| Phiên N2 tạo ở PR 5–7 đang chờ upload (`sessionsWithoutManifest`, `syncedSessions`, `hasSessionWork`) | Không bao giờ được dựng manifest hay gửi đi. Dòng trong Room giữ nguyên, không bị reset. |
| Kéo thay đổi phiên từ server (`SessionSyncer.apply`, `sendOperations`) | Bỏ qua mọi thay đổi và thao tác của phiên N2, nên server không ghi đè được SRS N2. |
| Trạng thái đồng bộ (`sessionCount`, `offlineOnlySessionCount`) | Phiên N2 được đếm vào "chỉ trên máy" thay vì "chờ upload". |

Không đổi schema Room, không có migration, không đổi request hay response gửi tới server (backend dùng `extra="forbid"`, nên Android không gửi thêm trường nào).

## 5. N2 hoạt động offline: kết quả kiểm tra

| Yêu cầu | Kết quả |
|---|---|
| Dữ liệu N2 trong Room | Có. Gói `n2-vocab`, `n2-kanji`, `n2-grammar` nằm trong APK và được cài vào Room khi mở app, không cần mạng. |
| Không cần backend, đăng nhập hay API | Đúng. Các màn học không gọi mạng. Trước khi hiện một phiên đã đồng bộ, app chỉ thử kéo thay đổi theo kiểu best-effort; với N2 thì thao tác này không làm gì. |
| Học khi không có Internet | Test `serverUnreachable_doesNotStopN2Learning…`: server tắt, trả lời đủ 3 thẻ N2, phiên hoàn tất, dữ liệu lưu đủ. |
| Tiến độ, SRS, bookmark, phiên, lịch sử luyện đề N2 | Lưu local trong `learning_progress`, `review_records`, `item_marks`, `review_sessions` và slot, `exam_attempts`. |
| N2 không vào outbox đồng bộ | Test `n2Learning_isNeverUploaded…` và `anN2SessionQueuedForUpload…`. |
| Snapshot hay change feed của N3 không ghi đè, không xóa N2 | Snapshot chỉ đi một chiều (Android → server). Thay đổi phiên từ server bị bỏ qua với phiên N2. Change feed nội dung chỉ ghi vào các bảng `synced_*` của JLPT AI Review. |
| Lỗi kết nối không ảnh hưởng việc học N2 | Như trên. Lỗi đồng bộ chỉ dừng bước đồng bộ, không chạm vào dữ liệu học. |

## 6. Danh sách file chỉnh sửa trong PR 8

Một số file đã có thay đổi chưa commit từ PR 1–7. Bảng dưới chỉ liệt kê phần PR 8 thêm vào.

| File | Thay đổi PR 8 |
|---|---|
| `app/src/main/java/com/n3sensei/app/data/local/dao/StudyFilters.kt` | Thêm `OFFLINE_ONLY_LEVELS`, `OFFLINE_ONLY_LEVEL_CODES`, `RECORD_STAYS_LOCAL`, `SESSION_MAY_SYNC` |
| `app/src/main/java/com/n3sensei/app/data/local/dao/ProgressDao.kt` | Hai truy vấn của hàng chờ review event |
| `app/src/main/java/com/n3sensei/app/data/local/dao/SyncProgressDao.kt` | `progressRows`, `sessions` |
| `app/src/main/java/com/n3sensei/app/data/local/dao/SessionContinuityDao.kt` | `sessionsWithoutManifest`, `syncedSessions`, `hasSessionWork`, `sessionCount`, `offlineOnlySessionCount` mới |
| `app/src/main/java/com/n3sensei/app/data/sync/SessionSyncer.kt` | `apply`, `sendOperations` bỏ qua phiên N2 |
| `app/src/main/java/com/n3sensei/app/data/sync/AndroidSyncClient.kt` | Số phiên "chỉ trên máy" gồm phiên N2 |
| `app/src/main/java/com/n3sensei/app/data/repository/OfflineReviewSessionRepository.kt` | `syncable()`: phiên N2 là `LOCAL_ONLY` |
| `app/src/androidTest/java/com/n3sensei/app/data/sync/SessionContinuitySyncTest.kt` | 4 test mới về N2 offline |
| `app/src/androidTest/java/com/n3sensei/app/integration/MultiLevelSrsTest.kt` | Sửa test của PR 7 (xem mục 7) |
| `docs/PR8_ANDROID_OFFLINE_REPORT.md` | Báo cáo này |

Repo `fastapi` không có thay đổi nào.

## 7. Kết quả kiểm thử

Đều chạy trên `emulator-5554` (AVD Pixel_8), không dùng điện thoại thật.

- **Build và biên dịch:** `compileDebugKotlin` và `compileDebugAndroidTestKotlin` thành công.
- **Test JVM:** 652/652 đạt, gồm `MultiLevelSessionTest` của PR 7: chuyển cấp giữa phiên, phiên N3 và N2 song song, resume theo cấp, review trùng, múi giờ qua DST.
- **Test thiết bị có mục tiêu:**
  - `SessionContinuitySyncTest`: 27/27 đạt. Gồm 23 test đồng bộ N3 cũ (tương thích ngược) và 4 test N2 offline mới.
  - `MultiLevelSrsTest`: 5/5 đạt. Gồm N3 → N2 → N3, ID trùng giữa các gói, phiên song song và resume sau restart, review trùng, nội dung đổi cấp hoặc đổi gói.
  - `ProgressSnapshotSyncTest`, `ReviewEventConflictTest`, `N2LearningWorkflowTest`, `MultiLevelMigrationTest`: đạt trong lần chạy có mục tiêu đầu tiên. Lần đó chỉ có 2 lỗi, đều ở `MultiLevelSrsTest`.
- **Lỗi test đã sửa** (do test, không phải code):
  - `MultiLevelSrsTest`: `@Before` trả về giá trị khác Unit;
  - kỳ vọng số thẻ mới N2 phải gồm cả Kanji và ngữ pháp (1811);
  - chuyển từ sang bài khác cần `sort_order` riêng;
  - một test PR 8 dùng pin giả không khớp gói thật, đổi sang kiểm trực tiếp trạng thái slot.
- **Toàn bộ test thiết bị (hồi quy):** xem mục 7.1.

### 7.1 Toàn bộ test thiết bị

`connectedDebugAndroidTest` toàn bộ: **548 test, 1 lỗi, 3 bỏ qua**.
- Lỗi duy nhất là `HourPickerReachabilityTest.everyHourOfTheEndMenu_canBeReachedOnScreen` ("Failed to inject touch input"). Đây là lỗi cũ đã có từ trước PR 8, không liên quan đồng bộ hay N2.
- Lần chạy trước PR 8 có 539 test với cùng một lỗi này. Lần này thêm 9 test: 4 test N2 offline và 5 test `MultiLevelSrsTest`.
- Có trong lần chạy này:
  - chuyển N3/N2 và các workflow N2 (từ vựng, Kanji, ngữ pháp, flashcard, đánh dấu, ôn tập);
  - đề thi, sổ lỗi, migration;
  - resume và restart;
  - toàn bộ đồng bộ N3: ghép nối, QR, thu hồi, snapshot, review event 409, phiên.

## 8. Blocker và lỗi còn tồn tại

1. **Dữ liệu N2 có thể đã lên server trước PR 8.** Nếu thiết bị đã đồng bộ trong lúc thử PR 5–7, các dòng tiến độ, sự kiện hay phiên N2 đã gửi vẫn nằm trên server. Backend chỉ upsert, không xóa, và repo backend là chỉ đọc, nên không dọn được. Trang tiến độ Web chỉ tính N3 (`learning_progress_report` lọc `jlpt_level == "N3"`) nên không hiện chúng. Chưa kiểm được trên server thật.
2. **Kanji N2 ngoài phiên cũ không còn trong snapshot.** Snapshot mới bỏ tiến độ Kanji N2, nên bản chiếu tiến độ trên server dừng ở lần gửi cuối. Đây là hệ quả có chủ ý của yêu cầu "N2 không đồng bộ".
3. **Lỗi cũ đã biết:** `HourPickerReachabilityTest` ("Failed to inject touch input") không liên quan PR 8.
4. **Không có E2E với Android thật và server thật.** Mọi kết luận về đồng bộ dựa trên test với endpoint giả lập theo `router.py`, chưa thử trên thiết bị thật.
5. Chưa commit hay push gì.
