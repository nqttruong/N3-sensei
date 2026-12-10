# Khảo sát ứng dụng N3 Sensei (trước khi bỏ 5 chức năng và thêm Nghe)

Ngày 2026-12-10. Khảo sát trên `main` @ `100669b`, chỉ đọc source. Tài liệu này là đầu vào cho [LISTENING_ARCHITECTURE.md](LISTENING_ARCHITECTURE.md) và [LISTENING_ROADMAP.md](LISTENING_ROADMAP.md).

## 1. Công nghệ

| Hạng mục | Thực tế |
|---|---|
| Ngôn ngữ | Kotlin 2.0.21, JVM 17 |
| Công cụ nội dung | Python 3.10+ trong `tools/content/` |
| Build | AGP 8.13.2, KSP 2.0.21-1.0.28, version catalog `gradle/libs.versions.toml` |
| Module | Một module `:app` |
| SDK | `compileSdk` và `targetSdk` 36, `minSdk` 26 |
| Định danh | `applicationId` `com.n3sensei.app`, version `0.1.0` |
| Giao diện | Jetpack Compose + Material3 (BOM 2024.11.00); Glance 1.1.1 cho widget; XML chỉ ở layout widget và notification |
| Kiến trúc | MVVM + Repository + UseCase/Manager. Ranh giới tầng được kiểm bằng `ArchitectureRulesTest`: `domain` thuần Kotlin; `feature` và `core/ui` không import `data`, `androidx.room` hay `app.di`; `data` không import UI; các feature không phụ thuộc lẫn nhau. |
| Navigation | Navigation Compose 2.8.4, route `@Serializable` trong `app/navigation/Routes.kt` |
| Cấu trúc điều hướng | Một `N3SenseiNavHost`, 5 tab (`TopLevelDestination`): Trang chủ, Học, Ôn tập, Thống kê, Cài đặt. Tab Học là graph `LearnGraphRoute` → `LearnHubRoute`. Metadata màn hình nằm trong `AppScreen`. |
| State | `StateFlow<UiState<T>>` (Loading / Empty / Success / NotFound / Error), `SavedStateHandle` |
| DI | Thủ công: `AppContainer` / `DefaultAppContainer`, helper `appViewModel {}` và `appSavedStateViewModel {}` |
| Database | Room 2.6.1, version 21, 65 bảng, schema xuất ở `app/schemas/` |
| Migration | `N3Migrations.ALL` (1→21) viết tay, không có destructive fallback |
| Cài đặt | DataStore Preferences |
| Token đồng bộ | SharedPreferences `android_sync`, mã hóa bằng AndroidKeyStore (alias `n3_sensei_sync_device_token`) |
| Nội dung | 7 gói JSON trong `assets/content/`, nạp vào Room qua `ContentPackImporter` (bỏ qua file trùng SHA-256) |
| Contrast Lab | Định dạng gói riêng, hiện chưa phát hành gói nào |
| Mạng | `AndroidSyncClient` (`HttpURLConnection`) tới Web Backend JLPT AI Review; ML Kit tải model dịch |
| AI / ML | ML Kit Translate 17.0.3 và Play Services Code Scanner 16.1.0. Không có LLM. |
| Audio / TTS | `app/tts/TtsSpeaker` + `AndroidTtsEngine` (Android `TextToSpeech`), chỉ dùng cho Dịch nhanh: một giọng, `speak`/`stop`. Không có trình phát audio; màn thi hiện banner `exam_audio_unavailable`. |
| Worker | `ReminderWorker` (nhắc học + widget) và `SyncWorker` (unique work `jlpt-web-sync`, 6 giờ một lần) |
| Test | 105 file JVM, 98 file instrumented |

## 2. Cây thư mục chính

```
app/src/main/java/com/n3sensei/app/
├─ app/      di · navigation · reminder · tts · translate (overlay) · widget
├─ core/     designsystem (theme, component, icon) · ui/content · ui/state
├─ data/     local (N3Database, N3Migrations, dao, entity) · repository · importing · sync · backup · preferences · translate
├─ domain/   srs · session · exam · mistakes · dashboard · contrast · analytics · course · reminder · translate · level · model · repository
└─ feature/  learn · lessons · vocabulary · kanji · grammar · practice · review · reviewsession · stats · home
             exam · contrast · settings · translate · edit · onboarding
app/src/main/assets/content/   app/schemas/   tools/content/   docs/
```

## 3. Luồng dữ liệu

```
assets/content ─ContentPackImporter─► Room nội dung ─► Repository(level?) ─► ViewModel(StateFlow<UiState>) ─► Compose
Trả lời ôn ─► SubmitReviewUseCase ─► SpacedRepetitionScheduler (ladder-v1) ─► learning_progress + review_records
Phiên ôn ─► review_sessions + review_session_slots (queue đóng băng, resume)
Thi thử ─► exam_attempts/answers ─► error_records/review_items (sổ lỗi) ─► Phân tích JLPT
Đồng bộ (N3, khi đã ghép nối) ─► /sync/push · /learning-progress/snapshots · /learning-sessions · /changes → synced_*
```

## 4. Chức năng hiện có

| Nhóm | Route | Ghi chú |
|---|---|---|
| Trang chủ | `HomeRoute` | `DashboardViewModel`, bộ chọn cấp |
| Học | `LearnHubRoute` | Mục: Bài học, Từ vựng, Kanji, Ngữ pháp, Từ của tôi, **Thi thử**, **Sổ lỗi sai**, **Phân tích JLPT**, Contrast Lab |
| Bài học | `LessonListRoute`, `LessonDetailRoute` | |
| Từ vựng | `VocabularyRoute`, `VocabularyGroupsRoute`, `VocabularyGroupRoute`, `VocabularyDetailRoute`, `VocabularyEditRoute`, `AddWordRoute`, `MyWordsRoute` | |
| Kanji, Ngữ pháp | `KanjiRoute`, `KanjiDetailRoute`, `KanjiEditRoute`, `GrammarRoute`, `GrammarDetailRoute`, `GrammarEditRoute` | |
| Flashcard | `PracticeRoute`, `PracticeResultRoute` | Không ghi vào SRS |
| Contrast Lab | 8 route `Contrast*` | Scheduler, mastery, analytics riêng |
| Ôn tập | `ReviewRoute`, `ReviewSessionRoute`, `ReviewResultRoute` | Có thẻ "lỗi đến hạn" của Sổ lỗi |
| Thống kê | `StatsRoute` | Có nút mở Phân tích JLPT |
| Cài đặt | `SettingsRoute`, `ReviewSettingsRoute`, `KanjiReviewLessonsRoute`, `ReminderSettingsRoute`, `ReminderLessonsRoute`, `WidgetSettingsRoute` | Màn chính gồm: Giao diện, Học, Ôn tập, **`JlptWebSyncSection`**, **`JlptAiReviewSection`**, Nhắc học, Dịch nhanh, Sao lưu, Nội dung, Giới thiệu |
| Ngoài app | | Dịch nhanh (PROCESS_TEXT + overlay + TTS), 2 widget, nhắc học |

## 5. Năm chức năng sẽ bỏ: danh sách file

### 5.1. Thi thử JLPT
- **UI** (`feature/exam/`): `ExamList*`, `ExamIntro*`, `ExamSession*`, `ExamResult*`, `ExamReview*`, `MistakeAnalysis*`, `ExamPreviewData`, `ExamLabels`
- **Domain** (`domain/exam/`): `ExamModels`, `ExamSessionManager`, `ExamSubmissionManager`, `AnswerManager`, `ExamResultManager`, `ExamResults`, `ExamTimer`
- **Data:** `ExamRepository`, `OfflineExamRepository`, `ExamDao`, `ExamEntities`
- **Bảng:** `exam_sets`, `exam_sections`, `exam_passages`, `exam_questions`, `exam_question_items`, `exam_attempts`, `exam_answers` (MIGRATION_8_9), `exam_flags` (9_10), `exam_attempt_items` (10_11)
- **Route:** `ExamListRoute`, `ExamIntroRoute`, `ExamSessionRoute`, `ExamResultRoute`, `ExamReviewRoute`, `MistakeAnalysisRoute`. Mục `AppScreen`: `EXAM_LIST`, `MISTAKE_ANALYSIS`…
- **Dùng chung:** `StudyLevelViewModel.examLevels` (làm mờ mục ở hub Học)

### 5.2. Sổ lỗi sai
- **UI:** `ErrorNotebook*`, `ErrorDetail*`, `ErrorReviewSession*`, `WeaknessScreen`, `MistakeViews`
- **Domain** (`domain/mistakes/`): `ErrorNotebook`, `ErrorReview`, `ErrorReviewSessionManager`, `ErrorAnalyzer`, `WeaknessAnalyzer`, `MistakeAnalysisManager`, `MistakeModels`
- **Data:** `ErrorRepository`, `OfflineErrorRepository`, `ErrorDao`
- **Bảng:** `error_records`, `review_items` (8_9), `error_review_log` (11_12). Lỗi chỉ được tạo khi nộp bài thi (`ExamDao`).
- **Route:** `ErrorNotebookRoute`, `ErrorDetailRoute`, `ErrorReviewRoute` (deep link `n3sensei://error-review`), `WeaknessRoute`
- **Dùng chung:**
  - `ErrorReviewReminder` (ghép trong `AppContainer`, chạy trong `ReminderWorker`);
  - DataStore `reminder_error_reviews`, `error_reminder_day`;
  - công tắc trong `ReminderSettingsScreen`;
  - thẻ `errorsDue` trong `ReviewViewModel`/`ReviewScreen`.

### 5.3. Phân tích JLPT
- **UI:** `ExamDashboardScreen/ViewModel`, `SkillDetailScreen`
- **Domain** (`domain/dashboard/`): `ExamDashboardManager`, `ExamStatistics`, `DailyPlanner`
- **Route:** `ExamDashboardRoute`, `SkillDetailRoute`
- **Lối vào:** hub Học, và tab Thống kê qua `navigateToExamDashboard()` (`NavigationActions.kt`)

### 5.4. Đồng bộ JLPT AI Review
- **UI:** `JlptWebSyncSection`, `AndroidSyncViewModel`
- **Mã đồng bộ** (`data/sync/`): `AndroidSyncClient`, `SyncWorker` + `WorkManagerSyncScheduler`, `ReviewEventUploader`, `ProgressSnapshotUploader`, `SessionSyncer`, `QrPairingPayload`; interface `SyncRepository`
- **DAO:** `SyncDao`, `SyncEventConflictDao`, `SyncProgressDao`; entity `SyncEventConflictEntities`, `SyncProgressEntities`
- **Bảng:** `sync_checkpoints`, `sync_progress_outbox`, `sync_progress_state`, `sync_event_conflicts`, `server_review_events`, `session_sync_outbox`, `session_sync_cursor`; các cột đồng bộ trong `review_sessions`/`review_session_slots`
- **Dependency:** `play-services-code-scanner` (chỉ `JlptWebSyncSection` dùng)

### 5.5. JLPT AI Review
- **UI:** `JlptAiReviewSection` (`JlptAiReviewViewModel`)
- **Model:** `domain/model/JlptSyncModels.kt`
- **Phần trong `SyncRepository`:** `observeKnowledge`, `observeMistakes`, `observeReviewItems`, `mistakeDetail`, `recordOfflineReview`
- **Bảng** (MIGRATION_14_15): `synced_exams`, `synced_passages`, `synced_questions`, `synced_explanations`, `synced_attempts`, `synced_knowledge`, `synced_attempt_answers`, `synced_review_items`, `synced_review_events`

### 5.6. Tài nguyên và test
- Khoảng 340 string: `exam_` 144, `mistake*` 79, `error_` 58, `jlpt_` 55, `skill_` 10. Cần lọc từng cái vì một số dùng chung.
- Khoảng 45 file test:
  - `domain/exam/*`, `domain/dashboard/*`, `domain/mistakes/*`, `feature/exam/*`;
  - `ExamRepositoryTest`, `ExamDataIntegrityTest`, `ErrorRepositoryTest`, `ExamModulePerformanceTest`;
  - `ErrorReminderInstrumentedTest`, `ErrorReviewReminderTest`;
  - `data/sync/*`, `AndroidSyncViewModelTest`, `JlptWebSync*Test`.

## 6. Phụ thuộc giữa các chức năng

```
Thi thử ─(nộp bài ghi error_records)─► Sổ lỗi ─┐
   └─examLevels─► StudyLevelViewModel          ├─► Phân tích JLPT ◄─ tab Thống kê
Sổ lỗi ─► thẻ lỗi ở tab Ôn tập · ErrorReviewReminder · deep link
Đồng bộ ─► JLPT AI Review (synced_*); ReviewEventUploader đẩy cả sự kiện JLPT_REVIEW_ITEM
Đồng bộ ◄─► lõi SRS/resume: SessionContinuityDao, review_session_slots, ContentPins,
            OfflineReviewSessionRepository (syncable, outbox), ReviewSessionViewModel.refreshRemote,
            ProgressDao.syncEventsAfter, SessionSyncer.applyRemoteAnswer
```

**Phải giữ** (lõi dùng chung):
- `review_session_slots`, `SessionManifest`, `SessionContinuityDao` (resume);
- `ContentPins` (ghim nội dung cho slot, đối chiếu khi resume);
- `OfflineReviewSessionRepository`, `ReviewSessionViewModel`;
- `kotlinx-coroutines-play-services` và quyền `INTERNET` (ML Kit dùng);
- WorkManager (nhắc học).

## 7. Rủi ro khi xóa

1. **Resume phiên ôn hỏng** nếu xóa nguyên `data/sync` + `SessionContinuityDao`.
2. **Mất dữ liệu** nếu `DROP` bảng. Đã chốt: giữ bảng (mục 9).
3. **WorkManager vẫn giữ work `jlpt-web-sync`** trỏ tới class `SyncWorker` đã bị xóa. Phải hủy work này ở lần chạy đầu sau nâng cấp.
4. **Token thiết bị còn trong Keystore và prefs; server vẫn coi thiết bị là đang hoạt động.** Thu hồi phía Web do chủ backend làm.
5. **Notification nhắc lỗi cũ** mở deep link không còn tồn tại. Phải về Trang chủ, không được crash.
6. **Lối vào rải rác:** tab Thống kê, tab Ôn tập, cài đặt nhắc học, `AppScreen`, tham số `refreshRemote` và `errors`.
7. **Test và string:** khoảng 45 file test và khoảng 340 string. Migration test vẫn phải đi qua các bảng cũ.

## 8. Tái sử dụng cho chức năng Nghe

| Nhu cầu | Có sẵn |
|---|---|
| 5 dạng đề nghe N3 | `QuestionType.LISTENING_TASK/POINT/SUMMARY/EXPRESSION/RESPONSE`; `audio_path` trong `exam_passages`/`exam_questions`. Chỉ có model; module exam sẽ bị bỏ, nên Nghe định nghĩa model riêng theo cùng phân loại. |
| Lịch ôn riêng | Mẫu `ContrastScheduler`: dùng `SpacedRepetitionScheduler.nextStep` trên ladder riêng, không đụng SRS chính |
| Mastery, analytics | `ContrastMasteryEvaluator`, `ContrastAnalytics`, `ContrastInsightUseCases`, `ContrastSessionPlanner` |
| Phiên resume được | Mô hình queue đóng băng của `review_session_slots` |
| Pipeline nội dung | `tools/content/*` (dựng lại cho ra đúng từng byte), quy trình duyệt của Contrast (`reviewers.json`, `approval.approvedBy`), `ContentPackImporter` (checksum, version) |
| UI | `core/designsystem`, `ExampleSentenceItem` (furigana), `JlptLevelSelector`, `UiState`, `ImportReportDialog` |
| Audio | `TtsSpeaker` không cần cho Nghe vì audio sinh sẵn. Cần trình phát mới. |

## 9. Quyết định đã chốt (chủ dự án, 2026-12-10)

| Câu hỏi | Quyết định |
|---|---|
| Nguồn audio nhiều giọng | Sinh sẵn trong pipeline, đóng vào gói nghe. App không tổng hợp giọng lúc chạy. |
| Phạm vi gỡ đồng bộ | Gỡ hẳn: UI, ghép nối, worker, upload, kéo dữ liệu Web. SRS và resume trên máy giữ nguyên. |
| LLM cho pipeline | Claude, gọi từ pipeline ngoài app. API key chỉ nằm trên máy chạy pipeline. |
| Bảng Room của 5 chức năng | Giữ bảng, chỉ gỡ code. Không `DROP`. |
| Phạm vi cấp của Nghe | N3. Khi đang chọn N2, mục Nghe bị làm mờ như Contrast Lab. |
| Thẻ lỗi ở tab Ôn tập, nhắc lỗi | Bỏ cùng Sổ lỗi |

## 10. Lệnh build và test

```
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
./gradlew :app:lintDebug
ANDROID_SERIAL=<thiết bị> ./gradlew :app:connectedDebugAndroidTest
python3 -I tools/content/<công cụ>/test_*.py
```
