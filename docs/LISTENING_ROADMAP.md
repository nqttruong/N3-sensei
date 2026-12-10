# Nghe (Listening): lộ trình triển khai

Ngày 2026-12-10. Thiết kế ở [LISTENING_ARCHITECTURE.md](LISTENING_ARCHITECTURE.md); khảo sát và quyết định đã chốt ở [APP_AUDIT.md](APP_AUDIT.md) §9.

## 0. Trạng thái (cập nhật 2026-12-10)

**Giai đoạn 1 (M1 + M2) đã xong và đã kiểm thử hồi quy. Chưa commit.** Chưa bắt đầu M0 và M3 trở đi (chưa có mã Listening).

| Mốc | Trạng thái |
|---|---|
| M1: Gỡ Thi thử JLPT, Sổ lỗi sai, Phân tích JLPT | Xong (giai đoạn 1.1) |
| M2: Gỡ Đồng bộ JLPT AI Review và JLPT AI Review | Xong (giai đoạn 1.2) |
| M0, M3–M8, P1–P3 | Chưa bắt đầu |

### 0.1. Kết quả kiểm thử hồi quy giai đoạn 1

Chạy trên `emulator-5554` (AVD Pixel_8, Android 16, headless) và máy dev. Chưa chạy trên điện thoại thật.

**Đã chạy và đạt:**
- `assembleDebug`, `assembleDebugAndroidTest`: build thành công; biên dịch main, unit test và androidTest không có unresolved reference.
- `testDebugUnitTest`: 570/570 đạt (bao gồm `ArchitectureRulesTest`, `AppScreenTest`).
- `lintDebug`: 0 lỗi, 0 `UnusedResources`; chỉ còn cảnh báo phiên bản dependency (`GradleDependency`, `NewerVersionAvailable`, `AndroidGradlePluginVersion`), không liên quan việc dọn dẹp.
- `connectedDebugAndroidTest`: 426 test, 0 lỗi, 3 bỏ qua (xem dưới). Trong đó:
  - `LearnHubScreenTest`: hub Học còn đủ 6 mục, mở đúng màn hình, không còn 3 mục đã gỡ;
  - `SettingsWithoutSyncTest`: Cài đặt không còn "JLPT AI Review", "Đồng bộ", "Ghép nối", "Quét mã QR"; các mục khác còn;
  - `LegacySyncCleanupTest` (3): work `jlpt-web-sync` của bản cũ bị hủy, work khác giữ nguyên, class `SyncWorker` không còn;
  - `ReviewSessionResumeInstrumentedTest` (5): resume sau restart, sửa slot chưa chốt, phiên mới `LOCAL_ONLY`, phiên cũ đã xếp hàng upload vẫn tiếp tục được, các dòng outbox cũ còn nguyên;
  - `SyncEraMigrationTest` (3), `N3DatabaseMigrationTest` (16), `MultiLevelMigrationTest` (5): migration đi qua các bảng cũ;
  - `ReminderInstrumentedTest` (14): nhắc học chạy; deep link `n3sensei://error-review` mở Trang chủ, không crash; notification nhắc lỗi cũ bị xóa;
  - `HourPickerReachabilityTest`: lần này đạt (trước đây là lỗi cũ đã biết).
- **Kiểm tra tĩnh:** không còn tham chiếu tới class, route hay dependency đã gỡ trong `main`, `test`, `androidTest`; mọi route trong `Routes.kt` đều có màn hình trong NavHost; chỉ còn một worker là `ReminderWorker`.
- **Nâng cấp thật từ bản `100669b` (bản đã push) lên bản hiện tại, có dữ liệu học:**
  - cài bản cũ, qua giao diện trả lời 12/40 thẻ rồi bỏ dở phiên, bật nhắc học và "Nhắc ôn lỗi sai";
  - thêm dòng mẫu vào các bảng exam, error, `synced_*`, `sync_*`, `server_review_events`, `session_sync_outbox`, `item_marks`;
  - thêm work `jlpt-web-sync` trỏ tới `com.n3sensei.app.data.sync.SyncWorker` (sao từ WorkSpec nhắc học thật) và file prefs `android_sync` giả;
  - cài đè bằng `adb install -r` rồi mở app. Kết quả:
    - app không crash; WorkManager chuyển `jlpt-web-sync` sang `CANCELLED`, không chạy `SyncWorker`, JobScheduler không còn job của nó; work nhắc học vẫn `ENQUEUED`;
    - database vẫn v21; 13 bảng (tiến độ, lịch sử ôn, phiên, slot, exam, error, sync, mark) giống hệt bản chụp trước nâng cấp;
    - prefs `android_sync` còn nguyên;
    - phiên dở tiếp tục đúng từ thẻ 13/40 và ghi được thẻ tiếp theo; Trang chủ và Thống kê hiện đúng tiến độ cũ;
    - cài đặt nhắc học giữ nguyên (bật, mỗi 1 giờ, tối đa 12), không còn công tắc "Nhắc ôn lỗi sai".
- **Xem screenshot các màn:** Trang chủ, Học, Ôn tập, Thống kê (đến cuối trang), Cài đặt (toàn bộ), Thông báo học tập, Phiên ôn tập. Không thấy khoảng trống hay lỗi bố cục ở chỗ các mục đã gỡ.

**Thất bại:** không có test nào thất bại trong lần chạy cuối. Trong quá trình chạy gặp 2 sự cố môi trường, không phải lỗi app:
- ổ NTFS không xóa được thư mục kết quả test cũ (đã chuyển thư mục sang chỗ khác rồi chạy lại);
- emulator hết dung lượng khi cài đè: tạm hạ ngưỡng dung lượng dự phòng của emulator, đã khôi phục ngay sau đó.

**Chưa chạy được:**
- `MlKitTranslationDeviceTest` (2 test, "Dịch nhanh" tải model thật): chỉ chạy với `-Pandroid.testInstrumentationRunnerArguments.mlkit=true`, cần mạng, và emulator đang thiếu dung lượng. Các test giao diện Dịch nhanh khác vẫn chạy và đạt.
- `ContrastScreenshotTour`: chỉ chạy khi truyền `-e screenshots`; là công cụ chụp ảnh, không phải test hồi quy.
- Thử trên điện thoại thật: không làm (theo quy định chỉ test trên emulator).
- Nâng cấp với thiết bị thực sự đã ghép nối máy chủ (token thật trong Keystore): cần máy chủ; đã mô phỏng bằng WorkSpec và prefs như trên.

**Việc còn mở:**
- Credential đồng bộ cũ (prefs `android_sync`, alias Keystore `n3_sensei_sync_device_token`) chưa bị xóa, chờ chủ dự án cho phép.
- Thu hồi thiết bị trên Web do chủ backend làm.
- Key DataStore `reminder_error_reviews` chỉ bị xóa ở lần lưu cài đặt nhắc học kế tiếp; `error_reminder_day` vẫn còn (vô hại).
- Ổ NTFS chứa dự án có lỗi I/O; build cần `--project-cache-dir` cho tới khi ổ được kiểm tra.

## 1. Nguyên tắc

- **Mỗi mốc là một nhánh hoặc PR riêng** và có thể revert độc lập. Mỗi mốc kết thúc khi `testDebugUnitTest`, `lintDebug`, `assembleDebug` và `connectedDebugAndroidTest` (trên `emulator-5554`) đều đạt, trừ lỗi cũ đã biết `HourPickerReachabilityTest`.
- **Không động vào dữ liệu người học:**
  - không `DROP`, không destructive migration;
  - không reset tiến độ;
  - không đổi `applicationId`, package hay signing.
- **Không tự commit hay push.** Commit và push chỉ khi chủ dự án yêu cầu.
- **Pipeline AI chạy ngoài app.** Mọi lần gọi API tốn tiền (Claude, TTS) đều cần chủ dự án duyệt ngân sách trước.
- **Nội dung chỉ được phát hành sau khi người duyệt đã đăng ký phê duyệt** (D6).

Ước lượng công dưới đây là ngày công của một kỹ sư, chỉ để sắp thứ tự, không phải cam kết.

## 2. Tổng quan

```
M0 Spike & quyết định ──┬─► M1 Gỡ Thi thử/Sổ lỗi/Phân tích ─► M2 Gỡ Đồng bộ + AI Review ─┐
                        │                                                                 ├─► M8 Hoàn thiện & phát hành
                        ├─► M3 Dữ liệu Nghe (Room v22, gói, importer) ─► M4 Audio + EXAM ─┤
                        │                                     └─► M5 Chunk/Dictation/QR ──┤
                        │                                     └─► M6 Adaptive + Insights ─┤
                        └─► P1–P3 Pipeline (song song) ─────► M7 Nội dung thật v1 ────────┘
```

| Mốc | Nội dung | Phụ thuộc | Ước lượng |
|---|---|---|---|
| M0 | Spike TTS, Media3, pipeline thử; chốt câu hỏi mở | | 3–4 |
| M1 | Gỡ 3 chức năng trong tab Học | | 3 |
| M2 | Gỡ đồng bộ và JLPT AI Review, dọn khi nâng cấp | M1 (giảm xung đột trong NavHost) | 4 |
| M3 | Room v22, định dạng gói, validator, importer, gói fixture | M0 | 5 |
| M4 | Trình phát Media3, chế độ EXAM 5 dạng, kết quả, resume | M3 | 6 |
| M5 | Chunk, Dictation, Quick Response | M4 | 5 |
| M6 | Adaptive Engine, lịch ôn, Insights, sao lưu | M4 | 5 |
| P1–P3 | Pipeline: sinh, kiểm tra, audio, dựng gói | M0 | 8 |
| M7 | Sinh, duyệt và phát hành gói nội dung v1 | P3, M3 | tùy năng lực duyệt |
| M8 | QA offline, hiệu năng, tài liệu, chuẩn bị phát hành | tất cả | 3 |

## 3. Chi tiết từng mốc

### M0: Spike và chốt quyết định
- **TTS:**
  - so sánh 2–3 nhà cung cấp trên 10 câu N3: chất lượng giọng, số giọng nam/nữ, mốc thời gian SSML, giá;
  - **đọc điều khoản về quyền phân phối audio trong app**;
  - chốt nhà cung cấp và bảng giọng.
- **Media3 spike** (nhánh thử, không merge):
  - phát Opus từ asset và từ `filesDir`;
  - clip theo khoảng thời gian, đổi tốc độ;
  - đo độ chính xác clip;
  - chốt version `media3-exoplayer` tương thích AGP 8.13 / `compileSdk` 36.
- **Pipeline thử:** 2 bài mỗi dạng đề, đo chi phí Claude và TTS thực tế, ước chi phí cho 125 bài.
- **Chốt các câu hỏi mở** (ARCHITECTURE §19): số bài của gói khởi đầu, người duyệt, có tính vào chuỗi ngày học không.
- **Đầu ra:** cập nhật ARCHITECTURE §10 và §19, `tools/content/listening/README.md` (nháp).
- **Xong khi:** chủ dự án duyệt nhà cung cấp TTS, ngân sách và kích thước gói khởi đầu.

### M1: Gỡ Thi thử, Sổ lỗi sai, Phân tích JLPT — ✅ Xong (2026-12-10)
- `LearnHubScreen` bỏ 3 mục. Bỏ route và mục `AppScreen`: `Exam*`, `MistakeAnalysis*`, `Error*`, `Weakness*`, `ExamDashboard*`, `SkillDetail*`. Bỏ `navigateToExamDashboard` và nút ở `StatsScreen`.
- `ReviewViewModel` và `ReviewScreen` bỏ thẻ lỗi đến hạn. `StudyLevelViewModel` bỏ `examLevels`.
- Bỏ `ErrorReviewReminder` khỏi `AppContainer` và `ReminderWorker`, bỏ công tắc trong `ReminderSettingsScreen` và field `ReminderSettings.errorReviews`. Key DataStore `reminder_error_reviews` không còn được đọc và bị xóa ở lần lưu cài đặt nhắc học kế tiếp; `error_reminder_day` không còn được dùng. Lúc áp lịch nhắc (mỗi lần mở app), notification "lỗi đến hạn" cũ (id 1002) bị xóa.
- Xóa `feature/exam`, `domain/exam`, `domain/mistakes`, `domain/dashboard`, `ExamRepository`/`ErrorRepository` và các bản cài đặt, `ExamDao`, `ErrorDao`.
- **Giữ entity** exam_* và error_* tại chỗ (`ExamEntities.kt`, có chú thích); `N3Database` vẫn khai báo đủ bảng. Schema không đổi, vẫn là v21.
- Xóa string và test chỉ thuộc 3 chức năng này, khoảng 25 file test. Kiểm từng string trước khi xóa vì có cái dùng chung.
- **Test mới hoặc sửa:**
  - hub Học không còn 3 mục;
  - tab Thống kê và Ôn tập hiển thị đúng;
  - deep link `n3sensei://error-review` về Trang chủ;
  - nhắc học vẫn chạy;
  - `N3DatabaseMigrationTest` và `MultiLevelMigrationTest` vẫn đạt (bảng cũ còn).
- **Rủi ro:** string hoặc test dùng chung bị xóa nhầm. Biện pháp: build cùng lint `UnusedResources` để soát.

### M2: Gỡ Đồng bộ JLPT AI Review và JLPT AI Review — ✅ Xong (2026-12-10)
- Xóa `JlptWebSyncSection`, `JlptAiReviewSection`, `AndroidSyncViewModel`, `SyncRepository`, `AndroidSyncClient`, `SyncWorker`/`WorkManagerSyncScheduler`, `ReviewEventUploader`, `ProgressSnapshotUploader`, `SessionSyncer`, `QrPairingPayload`, `JlptSyncModels`, `SyncDao`, `SyncEventConflictDao`, `SyncProgressDao`.
- **Sửa, không xóa:**
  - `SessionContinuityDao`: bỏ truy vấn outbox và cursor;
  - `OfflineReviewSessionRepository`: phiên mới `LOCAL_ONLY`, `changeStatus` không ghi outbox;
  - `ReviewSessionViewModel`: bỏ `refreshRemote`;
  - `ContentPins` giữ nguyên;
  - cột đồng bộ trong `review_sessions` và slot giữ nguyên trong schema.
- Entity `synced_*`, `sync_*`, `server_review_events`, `session_sync_*` chuyển vào legacy.
- **Dọn khi nâng cấp**, trong `N3SenseiApplication`: `LegacySyncCleanup` hủy unique work `jlpt-web-sync` ở mỗi lần khởi động. Hủy work không tồn tại thì không làm gì, nên không cần cờ "đã làm".
  - Prefs `android_sync` và alias Keystore `n3_sensei_sync_device_token` **chưa xóa**: đây là credential của thiết bị, chờ chủ dự án cho phép. App không còn đọc chúng.
  - *(Đã làm ở giai đoạn 1.2, 2026-12-10.)*
- **Bỏ dependency** `play-services-code-scanner`. Giữ `kotlinx-coroutines-play-services` và `INTERNET` cho ML Kit.
- Xóa test đồng bộ: `data/sync/*`, `AndroidSyncViewModelTest`, `JlptWebSync*Test`. **Giữ hoặc viết lại phần resume** đang nằm trong `SessionContinuitySyncTest` thành `ReviewSessionResumeInstrumentedTest`: restart, slot đã trả lời được đối chiếu, queue và `request_id` giữ nguyên.
- **Test mới:**
  - cài đè bản có thiết bị đã ghép nối lên bản mới: work bị hủy, prefs và Keystore bị xóa, không có crash WorkManager (class không tồn tại), tiến độ và phiên giữ nguyên;
  - Cài đặt không còn mục đồng bộ.
- Cập nhật `docs/PR8_ANDROID_OFFLINE_REPORT.md` và `docs/ANDROID_WEB_*` bằng một ghi chú "đã gỡ đồng bộ, xem APP_AUDIT".
- **Việc của chủ backend** (ngoài repo này): thu hồi các thiết bị Android trên Web.

### M3: Dữ liệu Nghe
- `MIGRATION_21_22` (chỉ thêm), entity và DAO `listening_*`, `22.json`.
- `ListeningPackFormat`, `ListeningPackValidator`, `ListeningPackImporter`, `ListeningAudioStore`, `OfflineListeningRepository`, khai báo trong `AppContainer`.
- Cài gói khởi đầu lúc khởi động, cùng lượt với gói nội dung; bỏ qua nếu checksum không đổi.
- Cài đặt → Nội dung:
  - "Nhập gói nghe (.zip)" qua SAF, có màn xem trước;
  - danh sách gói nghe kèm dung lượng;
  - xóa gói.
- **Gói fixture** `listening-fixture` (test-only, 5 bài, mỗi dạng 1 bài, audio ngắn tổng hợp sẵn) đặt trong `androidTest/assets`, **không** vào `app/src/main`.
- **Test:**
  - `ListeningMigrationTest` (v21 có dữ liệu → v22, SHA-256 bảng cũ không đổi, chuỗi 16 → 22);
  - validator: zip-slip, zip bomb, checksum, ID, mốc thời gian, cấp độ;
  - importer tất cả-hoặc-không;
  - cập nhật và xóa gói giữ tiến độ;
  - dọn thư mục mồ côi.
- **Xong khi:** gói fixture nhập được trên emulator; migration test đạt; không có UI Nghe nào hiện ra.

### M4: Trình phát và chế độ EXAM
- `domain/listening/AudioPlayer` + `app/audio/Media3AudioPlayer`. Thêm dependency `media3-exoplayer` và `androidResources.noCompress += "opus"`.
- `ListeningHomeScreen` (mục 聴 ở hub Học, làm mờ ở N2), `ListeningPracticeScreen` chế độ EXAM cho 5 dạng (PRINTED và SPOKEN), `ListeningResultScreen`, `ListeningItemReviewScreen` (script, furigana, dịch, đoạn bằng chứng).
- Phiên: `listening_sessions` + slot đóng băng; ghi attempt idempotent; resume; slot UNAVAILABLE khi hash lệch.
- Tùy chọn: "như đề thật" (nghe 1 lần) và "Đề mô phỏng" (28 câu, trọng số 6/6/3/4/9).
- **Test:**
  - ViewModel (JVM, fake `AudioPlayer`);
  - Compose UI đi hết một phiên mỗi dạng với gói fixture;
  - kill process rồi resume;
  - `Media3AudioPlayer` instrumented (clip ≤ 50 ms, tốc độ, `ON_STOP`).

### M5: Chunk Listening, Dictation, Quick Response
- Các chế độ CHUNK, DICTATION, QUICK_RESPONSE trong cùng `ListeningPracticeViewModel` (state machine).
- `DictationScorer` và `DictationInput` (IME tiếng Nhật của máy; hiện diff).
- `ResponseTimer` cho Quick Response; ghi `response_ms`.
- **Test:**
  - `DictationScorer` (bảng ca: kana/kanji, NFKC, katakana/hiragana, `ー`, dấu câu, câu rỗng);
  - timer;
  - UI mỗi chế độ.

### M6: Adaptive Engine, lịch ôn, Insights
- `AdaptiveEngine`, `ListeningScheduler` (ladder riêng), `ListeningSessionPlanner`, `ListeningAnalytics`, chuỗi khắc phục EXAM → CHUNK → DICTATION.
- Chế độ "Luyện thông minh" ở `ListeningHomeScreen`; `ListeningInsightsScreen`; cài đặt số bài mới mỗi ngày và tốc độ mặc định.
- Thêm phần `listening` tùy chọn vào sao lưu (`BackupData`, `BackupCodec`).
- **Test:**
  - mô phỏng 500 câu trả lời: `θ` hội tụ, P trung bình của phiên quanh 0.75;
  - planner tất định theo seed;
  - tính lại `listening_skill_states` từ attempts cho cùng kết quả;
  - sao lưu và khôi phục có và không có phần `listening`.

### P1–P3: Pipeline (song song từ sau M0)
- **P1, sinh và kiểm tra:**
  - `specs/`, `prompts/` (có version), `generate.py` (Claude `claude-opus-5-5`, structured outputs, Batch, caching, fallback cho gọi thường), `validate.py` (§9), `review.tsv`;
  - test bằng fixture, không gọi API.
- **P2, audio:**
  - interface `TtsProvider` và adapter của nhà cung cấp đã chọn;
  - `synthesize.py` (phân vai, SSML mark, ghép câu, `loudnorm`, Opus, cache);
  - tùy chọn QA bằng ASR;
  - test: ghép file cho mốc thời gian đúng, cache trúng, TTS được mock.
- **P3, duyệt và dựng gói:**
  - `reviewers.json`, `review.py`, `build_pack.py` (dựng lại đúng từng byte; `--test-only` không được ghi vào `app/src/main`), `release.json`;
  - test dựng gói hai lần ra cùng byte; app nhập được gói do pipeline dựng (gói fixture M3 được tạo lại bằng pipeline).
- **README** của pipeline: cài đặt, biến môi trường (không ghi khóa), ước tính chi phí, quy trình duyệt.

### M7: Nội dung thật v1
- **Mục tiêu đề xuất:** 125 bài, 25 mỗi dạng. Đề xuất gói khởi đầu khoảng 30 bài trong APK (cần chốt ở M0); phần còn lại phát hành dạng file `n3-listening-core-v1.zip`.
- Chạy pipeline theo lô sau khi ngân sách được duyệt; người duyệt xử lý `review.tsv` và nghe thử; sửa và sinh lại bài bị loại.
- Ghi giấy phép (`licenseVerified` chỉ khi đã xác minh); ghi chú "nội dung do AI tạo, đã được người duyệt" trong `pack.json` và hiện ở Cài đặt → Nội dung.
- **Xong khi:** mọi bài có `approval`; validator của app nhận gói; một lượt luyện thử trên emulator cho mỗi dạng.

### M8: Hoàn thiện và chuẩn bị phát hành
- QA offline toàn bộ luồng Nghe ở chế độ máy bay, kiểm chứng mất mạng trước và sau.
- Đo hiệu năng: APK trước/sau, thời gian import, bộ nhớ khi phát, truy vấn planner.
- Hồi quy đầy đủ: SRS, resume phiên ôn, Contrast, nhắc học, widget, Dịch nhanh, sao lưu.
- Viết `docs/LISTENING.md` (hướng dẫn người dùng và nhà làm nội dung); cập nhật `README.md` và `ARCHITECTURE.md`.
- **Báo cáo** PASS / FAIL / NOT RUN; không báo đạt cho phần chưa chạy.

## 4. Ma trận kiểm thử theo mốc

| Mốc | JVM | Instrumented | Thủ công |
|---|---|---|---|
| M1 | ViewModel Học, Ôn tập, Thống kê | Migration (bảng cũ còn), deep link, nhắc học, UI hub | Duyệt nhanh các tab |
| M2 | `OfflineReviewSessionRepository` (LOCAL_ONLY) | Cài đè từ bản đã ghép nối, resume phiên ôn | Cài APK cũ có ghép nối → APK mới trên emulator |
| M3 | Validator, importer (fake FS) | Migration v22, nhập gói thật | Nhập gói qua SAF |
| M4 | ViewModel EXAM, grader | Audio, UI 5 dạng, resume | Nghe thử bằng loa/tai nghe |
| M5 | `DictationScorer`, timer | UI 3 chế độ | Gõ bằng IME tiếng Nhật |
| M6 | Adaptive, planner, scheduler, sao lưu | Insights | Kiểm cảm nhận độ khó |
| P1–P3 | Test Python bằng fixture | | Smoke có gọi API (đã duyệt chi phí) |
| M7 | | Nhập gói v1 | Duyệt nội dung |
| M8 | Toàn bộ | Toàn bộ + offline | Hồi quy |

## 5. Dependency theo mốc

| Mốc | Thêm | Bỏ |
|---|---|---|
| M2 | | `play-services-code-scanner` |
| M4 | `androidx.media3:media3-exoplayer` (version chốt ở M0) | |
| P1–P3 (`tools/content/listening/requirements.txt`) | `anthropic`, `pydantic`, `PyYAML`, bộ tách từ tiếng Nhật, SDK TTS đã chọn; `ffmpeg` hệ thống; tùy chọn ASR cục bộ | |

## 6. Migration và rollback (tóm tắt)

- Chỉ một migration: **v21 → v22**, thêm bảng `listening_*` ở M3. M1 và M2 không đổi schema (giữ entity cũ).
- **Rollback:**
  - từng mốc revert được độc lập;
  - sau khi phát hành thì lùi bằng bản mới hơn (cờ `LISTENING_ENABLED` hoặc revert tính năng, giữ schema v22);
  - gói nghe lùi bằng xóa hoặc nhập lại version cũ;
  - chức năng đã gỡ khôi phục được bằng revert vì bảng và dữ liệu vẫn còn.

  Chi tiết ở ARCHITECTURE §17.

## 7. Rủi ro chính

| Rủi ro | Ảnh hưởng | Giảm thiểu |
|---|---|---|
| Giấy phép audio TTS không cho phân phối | Không phát hành được nội dung | Chốt ở M0 trước khi sinh hàng loạt |
| Chất lượng nội dung AI (sai đáp án, tiếng Nhật không tự nhiên, sai cấp) | Người học học sai | Validator tự động, LLM review độc lập, **người duyệt bắt buộc**, cách đọc lấy từ bộ tách từ |
| Thiếu người duyệt | M7 chậm | Phát hành theo lô nhỏ; ưu tiên dạng RESPONSE (ngắn, duyệt nhanh) |
| Gỡ đồng bộ làm hỏng resume phiên ôn | Hồi quy lõi | Giữ `SessionContinuityDao`, slot, `ContentPins`; viết lại test resume trước khi xóa test đồng bộ |
| WorkManager crash vì `SyncWorker` không còn | Crash khi nâng cấp | Hủy unique work ở lần chạy đầu; có test cài đè |
| APK phình | Dung lượng tải | Gói khởi đầu nhỏ; phần còn lại là file gói |
| Chi phí API vượt dự kiến | Ngân sách | Batch API, prompt caching, cache audio, duyệt ngân sách theo lô |
