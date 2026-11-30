# Báo cáo cuối: tích hợp JLPT N2 vào N3 Sensei (Android)

Ngày 2026-11-29. Phạm vi: chỉ ứng dụng Android. N2 chạy hoàn toàn offline. Web Backend không được phát triển, chỉnh sửa hay deploy. Chưa commit hay push.

Ký hiệu trong báo cáo: **PASS** = đã chạy và đạt · **FAIL** = đã chạy và lỗi · **NOT RUN** = chưa chạy · **N/A** = không có dữ liệu hay chức năng để chạy.

---

## 1. Kiến trúc cuối cùng

```
assets/content/*.json  (7 gói: 4 N3, 3 N2, trong APK)
        │  AndroidContentImportRepository → ContentPackImporter → ContentPackValidator
        │  (mỗi gói 1 transaction; file cùng SHA-256 thì bỏ qua, không parse)
        ▼
Room v21  ── content_packs.jlpt_level ── lessons.jlpt_level ── vocabulary/kanji/grammar (+ examples)
        │   learning_progress, review_records, item_marks           (khóa: item_type + item_id, KHÔNG theo cấp)
        │   review_sessions(.jlpt_level) + review_session_slots     (queue đóng băng, có level)
        │   exam_*, error notebook, synced_* (JLPT AI Review)
        ▼
Repository (một bộ, tham số level: JlptLevel?) → ViewModel dùng chung cho mọi cấp
        ▲
DataStore study_level  ← JlptLevelSelector (Trang chủ, màn Học)
```

- **Cấp của một mục là cấp của bài chứa nó** (`lessons.jlpt_level`). Không có cột cấp thứ hai có thể lệch.
- **Một engine cho mọi cấp:**
  - không có màn hình hay ViewModel riêng cho N2;
  - mọi truy vấn nội dung, hàng ôn, thống kê và sổ lỗi nhận `level`; `null` nghĩa là mọi cấp.
- **SRS:** ladder-v1 giữ nguyên.
  - Tiến độ theo `(item_type, item_id)`. ID của N3 và N2 có tiền tố riêng (`n3k-`, `n2k-`, `n2v-`, `n2g-`…), nên không thể dùng nhầm tiến độ.
  - Bộ nhập gói từ chối gói có ID đã thuộc gói khác (`ID_OF_ANOTHER_PACK`).
  - Giới hạn thẻ mới mỗi ngày tính chung cho người học, không nhân đôi khi đổi cấp.
- **Phiên ôn:**
  - level đóng băng khi tạo. Đổi cấp không đụng tới queue đang chạy;
  - N3 giữ khóa cũ `SCHEDULED:ALL`, N2 dùng `SCHEDULED:ALL:N2`;
  - khi resume, slot có mục nay ở cấp khác hoặc thuộc gói khác được đánh dấu UNAVAILABLE tại chỗ.
- **Đồng bộ (PR 8):** chỉ N3 và dữ liệu trước khi có cấp được đồng bộ với JLPT AI Review. N2 không vào `/sync/push`, snapshot hay `/learning-sessions`. Thay đổi phiên kéo về từ server không được áp dụng cho phiên N2.
- **Thêm cấp:** xem mục 11.

## 2. Thống kê dữ liệu

Đo trên DB thật sau khi cài sạch trên emulator: Room v21, file `n3sensei.db` 5,1 MB.

| Nội dung | N3 | N2 |
|---|---|---|
| Gói | `mimikara-n3-vocab` v2, `n3-grammar` v4, `n3-kanji` v3, `n3sensei-illustration` v1 | `n2-vocab` v1, `n2-grammar` v1, `n2-kanji` v1 |
| Bài | 54 | 48 |
| Từ vựng | 910 (880 Mimikara + 30 minh họa) | 1228 |
| Kanji | 420 (393 + 27 minh họa) | 448 |
| Ngữ pháp | 181 (174 + 7 minh họa) | 138 (121 có ví dụ; không có `cautionNote` trong nguồn) |
| Bài tập ngữ pháp (quiz) | 7 (bài minh họa) | 0 (nguồn không có) |
| Câu ví dụ trong gói | 2553 | 3442 |
| Bộ đề (`exam_sets`) | 0 | 0 (production không có đường nhập đề) |
| Audio nghe hiểu | 0 | 0 |

## 3. Toàn vẹn dữ liệu

| Kiểm tra | Cách làm | Kết quả |
|---|---|---|
| Dataset N2 so với nguồn | Dựng lại từ `N2-20261127002611/` bằng `tools/content/n2_anki/build_dataset.py`, ghi ra thư mục tạm | **PASS:** `n2-vocab.json` và `n2-grammar.json` giống từng byte với asset; `docs/data/n2/*` (báo cáo kiểm tra) cũng giống hệt. Pipeline test 19/19 và Kanji tool 3/3 đạt. |
| ID trùng | Script trên 7 gói | **PASS:** 0 ID mục trùng, 0 ID bài trùng, 0 ID ví dụ trùng giữa các gói |
| Bản ghi trùng | Cùng chữ và cách đọc | 7 cặp N3/N2 có ID riêng (có chủ ý). 11 cặp trong `n2-vocab` có nghĩa khác nhau, đúng như nguồn. Bản trùng thật duy nhất đã bị pipeline loại (`n2v-v1795672111981`). Ngoài ra 15 cặp giữa Mimikara và gói minh họa. |
| Chữ Kanji ở cả hai cấp | | 4 chữ (資 増 届 減), là chữ của gói minh họa N3 và gói Kanji N2, có ID riêng |
| Nội dung tiếng Nhật | Script: chữ Nhật, kana, NFC, khoảng trắng, nghĩa và bản dịch | **PASS**, trừ 2 cách đọc có `~` (かならずしも~ない, たいして~ない); đây là mẫu câu của nguồn và được giữ nguyên |
| Đáp án và giải thích | `answerIndex` trong phạm vi, phương án không trùng, có giải thích | **PASS** (7 bài tập; mọi nguồn đều 0-based, xem `docs/N2_FEATURE_PARITY.md`) |
| Khóa ngoại và toàn vẹn SQLite | `PRAGMA integrity_check`, `PRAGMA foreign_key_check` trên DB thật | **PASS:** `ok`, 0 dòng vi phạm |
| Cấp của mục khớp cấp của bài | `vocabulary.jlpt_level` so với `lessons.jlpt_level` | **PASS:** 0 lệch |
| Migration và dữ liệu học cũ | Mục 5 | **PASS** |

## 4. Feature Parity Matrix

✅ chạy được · ⚪ không có dữ liệu (code đã theo cấp nhưng không có gì để hiện) · ⚠️ có hạn chế

| Chức năng | N3 | N2 | Ghi chú |
|---|---|---|---|
| Bộ chọn cấp N3/N2 | ✅ | ✅ | Lưu trong DataStore; chuyển cấp thì xóa nội dung cũ đang hiển thị |
| Từ vựng (danh sách, chi tiết) | ✅ | ✅ | |
| Kanji và cách đọc | ✅ | ✅ | |
| Ngữ pháp và ví dụ | ✅ | ✅ | 17 mẫu N2 không có ví dụ trong nguồn |
| Tìm kiếm Nhật/Việt | ✅ | ✅ | Chỉ trong cấp đang học |
| Flashcard (Luyện tập) | ✅ ⚠️ | ✅ ⚠️ | Không resume sau khi đóng app (cả hai cấp) |
| Quiz (bài tập ngữ pháp) | ✅ (7 câu) | ⚪ | N2 không có bài tập trong nguồn; không tự tạo |
| Đọc hiểu | ⚪ | ⚪ | Là kỹ năng của bộ đề; không có bộ đề |
| Nghe hiểu | ⚪ | ⚪ | Không có bộ đề và audio |
| Thi thử | ⚪ | ⚪ | Engine chấm điểm đã được test với bộ đề dựng trong test |
| Bookmark | ✅ | ✅ | |
| SRS và phiên ôn | ✅ | ✅ | |
| Tiến độ học | ✅ | ✅ | |
| Thống kê | ✅ | ✅ | Tách theo cấp; `LevelStudyStatsUseCase` cho tổng hợp |
| Resume phiên | ✅ | ✅ | |
| Lịch sử ôn và làm bài | ✅ | ✅ | |
| Sổ lỗi và Phân tích JLPT | ✅ | ✅ | |
| Contrast Lab | ✅ | ⚪ | Chỉ có nội dung N3 |
| Đồng bộ JLPT AI Review | ✅ | — | N2 offline only, theo yêu cầu |
| Widget, nhắc nhở | ✅ | ⚠️ | Vẫn theo khóa N3 |

## 5. Migration

- Chuỗi migration đầy đủ `MIGRATION_1_2` … `MIGRATION_20_21` (`N3Migrations.ALL`). `exportSchema = true`. Không có `fallbackToDestructiveMigration` nào trong mã nguồn.
- **v19 → v20 (nhiều cấp):** chỉ thêm cột và index (`content_packs.jlpt_level`, `review_sessions.jlpt_level`, index `lessons.jlpt_level`). Không thêm, xóa hay đổi ID dòng nào.
- **v20 → v21:** thêm `content_packs.content_sha256` (nullable).
- **Test** (`MultiLevelMigrationTest`, `N3DatabaseMigrationTest`):
  - DB v19 dựng từ gói thật, kèm lịch sử học, phiên và outbox, sau migration có SHA-256 của mọi bảng người học giống hệt;
  - nâng cấp v16 → v20 → v21 giữ nguyên `learning_progress`;
  - cài mới gán đúng cấp. Kết quả ở mục 7.
- Lịch ôn trước và sau migration không đổi, vì `due_at`, `step_index` và `interval_minutes` được giữ từng byte.
- Không có migration nào ghi vào bảng tiến độ.

## 6. Hiệu năng

Đo trên emulator Pixel_8 (AVD Android 16, x86_64) và trên máy dev. Số liệu emulator không thay được thiết bị thật.

| Chỉ số | Đo được | Đánh giá |
|---|---|---|
| APK debug | 82,6 MB (`app-debug.apk`) | 62,7 MB là `libtranslate_jni.so` của ML Kit (tính năng Dịch nhanh có từ trước), gồm 4 ABI. Dex chưa rút gọn 16,6 MB. **Toàn bộ nội dung học chỉ 0,79 MB nén**, trong đó 3 gói N2 chiếm 0,46 MB. |
| Room DB sau khi cài | 5,1 MB (1245 trang × 4 KB) | Nhỏ |
| Cold start lần đầu (kèm import) | `am start -W` TotalTime 2213 ms | Import chạy nền sau khi hiển thị |
| Import 7 gói lần đầu | ≈ 2,4 s tổng; N2: vocab 416 ms, kanji 333 ms, grammar 72 ms | Parse chạy trên `Dispatchers.Default`, không chặn UI |
| Cold start các lần sau | 798 / 721 / 690 ms (3 lần) | Gói không đổi được bỏ qua nhờ SHA-256, không import lại |
| Bộ nhớ (sau khởi động) | PSS 133 MB, Java heap 16 MB, Native heap 40 MB | Bình thường cho Compose cộng ML Kit |
| UI responsiveness | Lúc khởi động đầu, không có "Skipped frames"/"Davey" nào của tiến trình app (chỉ của system_server) | Có 1 vi phạm StrictMode: đọc đĩa 103 ms trên main thread ở `DatabaseCorruptionRecorder.readMarker`. Lỗi này có từ trước, không thuộc N2. |
| Độ trễ query theo cấp | Trên bản sao DB thật kèm 2992 tiến độ, 30.000 lượt trả lời, 300 đánh dấu; SQL lấy nguyên từ DAO; máy dev | Hàng ôn, thẻ mới, đếm due, danh sách: 0,2–4 ms. Danh sách N2 1228 từ: 4,1 ms. `observeActivity` all-time 29–49 ms, `observeTroubleItems` 18–25 ms, `getForgottenRefs` ≈ 18 ms. Lọc theo cấp không làm chậm hơn "mọi cấp". |
| Index | `lessons.jlpt_level`, `content_packs.jlpt_level`, `learning_progress.due_at`, `review_records(item_type,item_id)`, `reviewed_at`, `request_id` | Đủ cho các truy vấn trên |
| Lazy loading và phân trang | 13 màn dùng `LazyColumn`/`LazyVerticalGrid` có `key`. Không dùng Paging; danh sách lớn nhất 1228 dòng truy vấn trong 4 ms | Chưa cần Paging |

**Tối ưu đã làm:** không. Không có số đo nào cho thấy N2 gây nghẽn.

**Đề xuất, có bằng chứng nhưng ngoài phạm vi N2:**
1. Phát hành dạng App Bundle hoặc `abiFilters` để mỗi thiết bị chỉ nhận một ABI của ML Kit; ước giảm khoảng 45 MB.
2. Bật R8 cho release.
3. Đưa `DatabaseCorruptionRecorder.readMarker` ra khỏi main thread.

## 7. Kết quả kiểm thử

Thiết bị: chỉ `emulator-5554` (AVD Pixel_8). Không dùng điện thoại thật.

### 7.1 Build

| Task | Kết quả |
|---|---|
| `:app:assembleDebug` | **PASS:** `app/build/outputs/apk/debug/app-debug.apk` |
| `:app:testDebugUnitTest` | **PASS:** 652/652 |
| `:app:lintDebug` | **PASS:** 0 lỗi, 26 cảnh báo đều về phiên bản dependency/AGP |
| `:app:connectedDebugAndroidTest` toàn bộ (2026-11-27) | 548 test: 544 PASS, **1 FAIL**, 3 bỏ qua (gồm 2 test ML Kit cần mạng và 1 screenshot tour). Lỗi là `HourPickerReachabilityTest` (có từ trước). |

### 7.2 Nhóm chức năng

| Nhóm | Test chính | Kết quả |
|---|---|---|
| Bộ chọn cấp, dữ liệu đúng cấp | `StudyLevelSwitchTest` (JVM), `KanjiN2EndToEndTest`, `EndToEndTest` | PASS |
| Từ vựng, Kanji, ngữ pháp, tìm kiếm | `N2LearningWorkflowTest`, `N2BundledImportTest`, `N2KanjiImportTest` | PASS |
| Flashcard, bookmark | `N2WorkflowViewModelTest`, `N2LearningWorkflowTest` | PASS |
| Quiz N3 (bài tập ngữ pháp) | `EndToEndTest.grammarExercise_showsResultAndExplanation` (đáp án đúng/sai và giải thích), `ContentPackValidatorTest` | PASS. Quiz N2: N/A (không có bài tập) |
| Đọc hiểu, nghe hiểu, thi thử | `ExamEngineTest`, `ExamUiEndToEndTest`, `ExamRepositoryTest` (đề dựng trong test) | Engine PASS. Dữ liệu thật: N/A |
| SRS, tiến độ, thống kê, lịch sử | `MultiLevelSrsTest`, `MultiLevelSessionTest`, `StatisticsEndToEndTest` | PASS |
| Resume, đóng app giữa phiên, restart | `ReviewSessionResumeTest`, `MultiLevelSrsTest.n3AndN2Sessions_inParallel_resumeAfterARestart…` (đóng và mở lại DB) | PASS |
| Review event trùng | `MultiLevelSrsTest`, `MultiLevelSessionTest`, `ReviewEventConflictTest` | PASS |
| Timezone qua DST | `MultiLevelSessionTest.aResumedSession_schedulesInTheZoneFrozenAtItsStart…` | PASS |
| ID trùng giữa gói | `MultiLevelSrsTest.aPackReusingAnotherPacksItemId…` | PASS |
| Đồng bộ N3 không đổi | `SessionContinuitySyncTest` (23 test cũ), `ProgressSnapshotSyncTest`, `ReviewEventConflictTest` | PASS |
| N2 không bị gửi hay ghi đè bởi đồng bộ | `SessionContinuitySyncTest` (4 test PR 8) | PASS |

### 7.3 Offline

Mạng của emulator bị tắt hẳn: `airplane_mode_on=1`, `svc wifi disable`, `svc data disable`. Trạng thái được kiểm chứng **trước và sau** mỗi lượt: `ping 8.8.8.8` → "Network is unreachable", `Active default network: none`.

| Tình huống | Cách kiểm | Kết quả |
|---|---|---|
| Không có Internet, không có backend (24 class test N2/SRS/đề/migration/đồng bộ/E2E UI) | `connectedDebugAndroidTest` trên 24 class, 2026-11-29 | **PASS: 182/182**, mạng tắt suốt lượt (kiểm chứng trước/sau) |
| Không đăng nhập server | App cài mới, chưa từng ghép nối: bỏ qua onboarding → chọn N2 → bắt đầu ôn | **PASS:** phiên N2 40 thẻ, trả lời được, dữ liệu vào Room |
| Server lỗi hoặc không phản hồi | `SessionContinuitySyncTest.serverUnreachable_doesNotStopN2Learning…` và các test 503/timeout/401 của đồng bộ | **PASS** |
| Ứng dụng bị đóng giữa phiên | `ReviewSessionResumeTest`, `MultiLevelSrsTest` (đóng và mở lại DB) | **PASS** |
| **Khởi động lại điện thoại giữa phiên** | Thử thật trên emulator, vẫn offline: trả lời 3/40 thẻ N2 → `adb reboot` (không đóng app trước) → mở lại app | **PASS:** Ôn tập hiện "Phiên đang dở · 3/40 · chỉ trên máy này"; Tiếp tục vào đúng thẻ 4/40 (撒く), cùng session ID, level N2, `LOCAL_ONLY`. 3 dòng tiến độ giữ nguyên `due_at`; trả lời thẻ 4 lưu bình thường (4 ANSWERED / 36 PENDING); outbox đồng bộ = 0 |
| Toàn bộ suite có cả test ML Kit (2026-11-27) | Lượt đầu bật chế độ máy bay | Không tính là offline: `MlKitTranslationDeviceTest` tự bật lại wifi giữa lượt. Kết quả lượt này (548 test, 1 FAIL HourPicker) chỉ dùng làm bằng chứng hồi quy. |

**NOT RUN:** điện thoại thật; widget và nhắc nhở ở chế độ offline (vẫn theo N3, không thuộc học N2).

**Quan sát nhỏ (không phải lỗi):** thẻ "Phiên đang dở" ghi phạm vi là "Tất cả" mà không ghi cấp. Danh sách này đã lọc theo cấp đang học, nên chỉ phiên N2 hiện ở N2.

## 8. File đã sửa

Working tree còn chứa cả thay đổi chưa commit từ trước N2 (đồng bộ phiên v19, Contrast Lab, QR). Danh sách dưới chỉ gồm file thuộc tích hợp N2 (PR 1–8). Chưa có commit nào cho các thay đổi này.

**Dữ liệu và công cụ**
- `app/src/main/assets/content/n2-vocab.json`, `n2-grammar.json` (mới); `n2-kanji.json`
- `tools/content/n2_anki/` (mới); `tools/content/n2_kanji/apkg.py`, `build_pack.py`
- `docs/data/n2/`

**Room và dữ liệu**
- `N3Database.kt`, `N3Migrations.kt`; `app/schemas/.../20.json`, `21.json`
- `entity/ContentEntities.kt`, `entity/ProgressEntities.kt`
- DAO: `ContentDao`, `ContentPackDao`, `ProgressDao`, `AnalyticsDao`, `ErrorDao`, `SyncDao`, `SyncProgressDao`, `SessionContinuityDao`, `StudyFilters`
- Nhập gói: `AndroidContentImportRepository`, `ContentPackImporter`, `ContentPackValidator`

**Repository và domain**
- Repository: `OfflineContentRepository`, `OfflineProgressRepository`, `OfflineAnalyticsRepository`, `OfflineErrorRepository`, `OfflineReviewSessionRepository`, `DataStoreUserPreferencesRepository`
- Domain model: `domain/model/JlptLevel.kt`, `domain/level/StudyLevels.kt`, `domain/analytics/LevelStudyStats.kt`
- `domain/session/SessionContinuity.kt`, `domain/forecast/ReviewSessions.kt`
- SRS: `domain/srs/ReviewScope.kt`, `KanjiReviewLessons.kt`
- Course: `domain/course/Course.kt`, `ItemLocations.kt`, `VocabularyGroups.kt`
- Lỗi và phân tích: `domain/mistakes/*`, `domain/dashboard/ExamDashboardManager.kt`
- Model đồng bộ: `domain/model/JlptSyncModels.kt`
- Interface repository: `domain/repository/*`

**Đồng bộ (theo cấp và N2 offline)**
- `data/sync/AndroidSyncClient.kt`, `SessionSyncer.kt`

**UI**
- Mới: `core/ui/content/JlptLevelSelector.kt`, `core/ui/state/StudyLevelViewModel.kt`
- `ItemBrowserViewModel`, `DashboardViewModel`
- Navigation: `N3SenseiNavHost`, `Routes`
- Feature: `home`, `learn`, `lessons`, `vocabulary`, `kanji`, `grammar`, `practice`, `review`, `reviewsession`, `exam` (ErrorNotebook, ErrorReviewSession, ExamList), `stats`
- Settings: `ImportReportDialog`, `JlptAiReviewSection`
- `res/values/strings.xml`

**Test**
- Instrumented:
  - `integration/N2LearningWorkflowTest`, `integration/MultiLevelSrsTest`
  - `data/local/MultiLevelMigrationTest`, `data/importing/N2BundledImportTest`
  - `data/sync/SessionContinuitySyncTest` (thêm test N2)
  - `feature/KanjiN2EndToEndTest`, `feature/EndToEndTest`
  - `testing/AppTestState`
- JVM:
  - `feature/level/*`, `feature/reviewsession/MultiLevelSessionTest`
  - `data/importing/N2StagedPacksTest`, `domain/model/*`, `domain/course/BundledCourseTest`
  - fake: `testing/Fake*Repository`

**Tài liệu**
- `docs/N2_DATA.md`, `N2_INTEGRATION_AUDIT.md`, `MULTI_LEVEL_SCHEMA.md`, `N2_FEATURE_PARITY.md`, `PR8_ANDROID_OFFLINE_REPORT.md`, `N2_FINAL_INTEGRATION_REPORT.md`

Không đổi `applicationId` (`com.n3sensei.app`), package hay signing.

## 9. Lỗi và hạn chế còn tồn tại

1. **Không có bộ đề ở cả hai cấp.** Đọc hiểu, nghe hiểu và thi thử chưa có nội dung. Cần một đường nhập bộ đề có nguồn rõ ràng; không được tự tạo.
2. **N2 không có bài tập ngữ pháp.** 17 mẫu N2 không có ví dụ, không có `cautionNote`. Đây là giới hạn của dữ liệu nguồn.
3. **Flashcard không resume sau khi đóng app** (cả hai cấp). Phiên ôn tập thì resume được.
4. **Widget và nhắc nhở vẫn theo N3.**
5. **`HourPickerReachabilityTest` lỗi** ("Failed to inject touch input"); có từ trước N2.
6. **StrictMode:** đọc đĩa 103 ms trên main thread lúc khởi động (`DatabaseCorruptionRecorder`); có từ trước N2.
7. **APK 82,6 MB** do ML Kit bốn ABI (mục 6).
8. **Dữ liệu N2 đã lỡ gửi lên server trước PR 8** (nếu có) vẫn còn trên server. Không dọn được vì không được sửa backend.
9. **Chưa thử trên điện thoại thật.** Mọi kết quả ở đây là emulator.

## 10. APK, build và cài đặt

**APK thực tế:** `/media/truong/01DBB45ECE0C4E00/app/N3 Sensei/app/build/outputs/apk/debug/app-debug.apk` (82.632.655 byte, build 2026-11-29). Package `com.n3sensei.app`, version `0.1.0-debug`, minSdk 26, targetSdk 36.

```
# Build
./gradlew :app:assembleDebug
# Kiểm thử
./gradlew :app:testDebugUnitTest :app:lintDebug
ANDROID_SERIAL=<thiết bị> ./gradlew :app:connectedDebugAndroidTest
# Cài
adb -s <thiết bị> install -r app/build/outputs/apk/debug/app-debug.apk
```

- Bản release chưa cấu hình signing (có chủ ý, xem README).
- Lần mở đầu tiên, app tự cài 7 gói nội dung vào Room (khoảng 2–3 s chạy nền), không cần mạng.
- Chọn N3/N2 ở Trang chủ.

## 11. Mở rộng N1, N4, N5

Code đã sẵn cho 5 cấp. `JlptLevel` gồm N5…N1, `fromCode` nhận "n4", "JLPT N4". Không cần màn hình hay ViewModel mới.

1. **Dữ liệu:**
   - tạo gói `n3sensei-content-pack` v1 với `pack.jlptLevel = "N4"` (theo `docs/CONTENT_FORMAT.md`);
   - ID có tiền tố riêng của cấp (ví dụ `n4v-…`, `n4k-…`, `n4g-…`), không dùng lại ID của gói khác, vì bộ nhập sẽ từ chối với `ID_OF_ANOTHER_PACK`;
   - dựng bằng công cụ tương tự `tools/content/n2_anki/`, giữ khả năng chạy lại cho ra đúng từng byte;
   - không tự tạo câu hỏi hay đáp án.
2. **Cài vào app:**
   - chép file vào `app/src/main/assets/content/`;
   - thêm hằng số asset vào `AndroidContentImportRepository.BUNDLED_PACK_ASSETS`;
   - không cần migration, vì cấp được lưu dạng chữ trong cột đã có.
3. **Bộ chọn cấp** tự hiện cấp có nội dung (`ContentRepository.observeLevels()`); kiểm lại `JlptLevelSelector` nếu muốn thứ tự hay nhãn khác.
4. **Đồng bộ:** N1, N4, N5 nằm trong `OFFLINE_ONLY_LEVELS` (`StudyFilters.kt`), nên mặc định chỉ học offline. Chỉ bỏ khỏi danh sách này khi backend đã hỗ trợ cấp đó.
5. **Test:**
   - thêm một bản tương tự `N2LearningWorkflowTest` và `N2BundledImportTest` cho cấp mới;
   - cập nhật số lượng trong `BundledCourseTest`;
   - chạy lại `MultiLevelMigrationTest`.
6. **Contrast Lab, widget, nhắc nhở** là các phần còn gắn N3; cần dữ liệu hoặc thiết kế riêng nếu muốn mở rộng.
