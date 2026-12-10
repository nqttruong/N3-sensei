# Audit tính năng học tập Android N3 Sensei ↔ JLPT AI Review Web

> **Lưu ý (2026-12-10):** Đồng bộ JLPT AI Review và mục JLPT AI Review đã được gỡ khỏi app Android (giai đoạn 1.2). Tài liệu này chỉ còn giá trị lịch sử. Xem `docs/APP_AUDIT.md` §5.4–5.5 và `docs/LISTENING_ROADMAP.md` M2.

Ngày: 2026-11-20. Android ở commit `7cbb4d5`, Room v18.
Web ở `fastapi/` commit `128f422`, kèm thay đổi chưa commit của migration 0015. Repo Web chỉ được đọc, không sửa.

Đây là tài liệu audit và thiết kế: không có thay đổi code, Room, SRS hay UI nào. Mọi khẳng định đều kèm đường dẫn và dòng code. Chỗ nào chưa kiểm tra được ghi rõ **Chưa xác minh**.

Ký hiệu đường dẫn: `A/` = `app/src/main/java/com/n3sensei/app/`; `W/` = `fastapi/backend/app/`.

## 0. Kết luận chính

1. **Phiên ôn SRS của Android không thể tiếp tục, kể cả trên chính Android.**
   - Hàng đợi thẻ, vị trí hiện tại, trạng thái lật thẻ và `request_id` của từng thẻ chỉ nằm trong bộ nhớ `ReviewSessionViewModel` (`A/feature/reviewsession/ReviewSessionViewModel.kt:73-88, 110-112, 165-177`).
   - `review_sessions` chỉ lưu `id, started_at, last_activity_at, planned, answered, finished` (`A/data/local/entity/ProgressEntities.kt`, `ReviewSessionEntity`).
   - Mở lại màn hình thì tạo phiên mới (`ReviewSessionViewModel.kt:179-181`, chú thích "a reload starts a new session").
   - Muốn Web "tiếp tục phiên Android" thì **bắt buộc** Android phải bổ sung bảng lưu hàng đợi (xem `ANDROID_WEB_SESSION_CONTINUITY_CONTRACT.md` §2).
2. **Contrast Lab và Thi thử đã lưu được phiên để resume**, nhưng chưa đồng bộ:
   - Contrast Lab: `contrast_sessions` + `contrast_session_items(position)` (`A/domain/contrast/ContrastPracticeUseCases.kt:29-56`).
   - Thi thử: `exam_attempts.current_question_id` + `exam_answers` (`A/domain/exam/ExamSessionManager.kt:46-63`).
3. **SRS ladder-v1 đã được Web port đúng** (`W/reviews/srs.py`). Đối chiếu bằng 17 test vector sinh từ code Kotlin thật (xem `ANDROID_WEB_SRS_PARITY.md`). Hai rủi ro còn lại:
   - **Cài đặt SRS của Android chưa được đồng bộ**: ladder tùy chỉnh, giới hạn từ mới/ngày, bài Kanji được chọn, múi giờ.
   - Web hiện có tiến độ SRS riêng (`learning_study_progress`), tách biệt với tiến độ Android.
4. **Đồng bộ hiện chỉ một chiều Android → Web** cho tiến độ: snapshot, review event, lịch sử. Android **không nhận** câu trả lời hay tiến độ từ Web.
5. **Nội dung gốc** (gói Git-tracked) Web đã tự import (`W/learning_content/source.py:146`). **Nội dung do người học tạo hoặc sửa thì không có trên Web**: từ tự thêm, bản dịch, ví dụ Kanji, chỉnh sửa trường, đánh dấu.
6. Sai lệch tài liệu/code: KDoc nói hàng đợi trộn "lần lượt từng loại" (`ReviewQueuePlanner.interleave`, `ReviewSessionViewModel.kt:93`), nhưng **không có hàm `interleave`**. Hàng đợi thực tế: thẻ đến hạn trước, rồi thẻ mới theo thứ tự Từ vựng → Kanji → Ngữ pháp (`ReviewSessionViewModel.kt:153-161`; `A/domain/srs/ReviewQueuePlanner.kt:35`).

## A. Danh sách chức năng học tập Android

### A1. Từ vựng
- **Dữ liệu** (`vocabulary`):
  - `id, lesson_id, source_id, expression, reading, furigana?, meaning_vi, part_of_speech?, jlpt_level, sort_order, note?, search_text`;
  - ví dụ qua `vocabulary_examples` → `example_sentences(japanese, furigana?, translation_vi)`;
  - thẻ qua `vocabulary_tags`/`tags`; liên kết Kanji qua `vocabulary_kanji_links(created_at)`.
  - **Không có cột âm thanh**: phát âm dùng TTS của máy (`A/app/tts/AndroidTtsEngine.kt`).
- **Tổ chức**: theo bài (`lessons`, gói `mimikara-n3-vocab.json`) và nhóm "Học → Từ vựng" (`A/feature/vocabulary/VocabularyGroups*`).
- **Tìm kiếm** qua `search_text`. **Đánh dấu** "cần chú ý" qua `item_marks` (`A/core/ui/state/TrackedDetailViewModel.kt` `toggleMark`; `A/data/repository/OfflineProgressRepository.kt:131`).
- **Từ người học tự thêm** là dòng `vocabulary` trong gói `user-words`, id `user-w-…` (`A/domain/edit/ContentEdit.kt:154-166`), cộng với:
  - `user_words(study_state STUDYING|SAVED, source_language, source_key)`: từ SAVED (lưu từ "Dịch nhanh") không vào luồng học tự động (`A/data/local/entity/UserLinkEntities.kt:30-50`; lọc `STUDIED_WORD` ở `A/data/local/dao/StudyFilters.kt:9`);
  - `user_word_translations`.
- **"Đã học"** nghĩa là có dòng `learning_progress(item_type, item_id)`. Chỉ được ghi trong `ProgressDao.applyReview` (`A/data/local/dao/ProgressDao.kt:105`), tức chỉ khi trả lời trong **phiên ôn SRS**.
- **Mở trang chi tiết không ghi gì**: `VocabularyDetailViewModel.load()` chỉ đọc (`A/feature/vocabulary/VocabularyDetailViewModel.kt:30`). Thao tác ghi duy nhất là đánh dấu.
- **Luyện tập** (`A/feature/practice/PracticeViewModel.kt`): theo bài, nhóm, mục đánh dấu. Đánh giá chỉ để tính kết quả, **không ghi vào lịch ôn và không lưu** (KDoc dòng 13-21).
- **Học dở màn hình danh sách/chi tiết: không lưu**, ngoài trạng thái Compose `rememberSaveable`.

### A2. Kanji
- **Dữ liệu** (`kanji`): `character, on_readings, kun_readings, han_viet?, meaning_vi, stroke_count?, note?, lesson_id, sort_order`.
  - Ví dụ: `kanji_examples` + `user_kanji_examples` (của người học). Từ ghép qua `vocabulary_kanji_links`.
  - **Không có dữ liệu thứ tự nét hay ảnh nét viết.**
- **Gói**: `n3-kanji.json`, `n2-kanji.json`. Thẻ Kanji mới chỉ lấy từ các bài được chọn (`OfflineProgressRepository.kt:78-86`, `newKanjiLessons`; tùy chọn theo cấp `review_kanji_lessons_N2…` ở `A/data/preferences/DataStoreUserPreferencesRepository.kt:111-128`).
- Tiến độ và lịch ôn dùng chung `learning_progress`/`review_records` với `item_type=KANJI`.

### A3. Ngữ pháp
- **Dữ liệu** (`grammar`): `pattern, structure, meaning_vi, usage, caution_note?, lesson_id`, ví dụ qua `grammar_examples`. Bài tập trong `grammar_exercises(prompt, options, answer_index, explanation_vi?)`.
- **Câu trả lời bài tập không được lưu**: chỉ giữ trong `rememberSaveable` (`A/feature/grammar/GrammarExerciseCard.kt:37`). Không có lịch sử hay điểm.
- Tiến độ SRS như từ vựng (`item_type=GRAMMAR`).

### A4. Ôn tập SRS
Chi tiết ở `ANDROID_WEB_SRS_PARITY.md`. Tóm tắt:
- Thuật toán ladder (Leitner): `A/domain/srs/SpacedRepetitionScheduler.kt` (`nextStep` dòng 36, `schedule` dòng 66).
- Ladder mặc định `20m,1h,1d,2d,1w,2w,1mo` (`A/domain/srs/ReviewLadder.kt:37`), người học sửa được trong Cài đặt (`DataStoreUserPreferencesRepository.kt:84, 233`).
- Giới hạn mỗi ngày (`A/domain/srs/ReviewSettings.kt`, `DailyLimits`): từ mới 20 từ vựng / 10 Kanji / 10 ngữ pháp, 200 lượt ôn, đếm theo **ngày địa phương** (`A/domain/srs/ReviewTime.kt:24`).
  - Giới hạn từ mới được kiểm tra **trong transaction ghi** (`ProgressDao.kt:105-120`).
- **Chế độ** (`A/domain/srs/ReviewScope.kt`):
  - `SCHEDULED`: đến hạn + mới;
  - `DUE_ONLY`;
  - `FORGOTTEN`: mục có câu trả lời cuối là AGAIN (`ProgressDao.kt:30`).
  - Phạm vi: một loại hoặc cả ba.
- **Chọn thẻ** (dừng tại dòng 161, sau đó hàng đợi không đổi):
  - đến hạn: `due_at <= now` theo `due_at, item_type, item_id` (`ProgressDao.kt:131`);
  - mới: theo thứ tự khóa học, gói → bài → vị trí (`ProgressDao.kt:198`);
  - quên: thẻ có hạn trước, hạn sớm nhất trước (`ProgressDao.kt:232`);
  - ghép hàng đợi: `ReviewQueuePlanner.plan` (`ReviewQueuePlanner.kt:35`).
- **Trả lời**: `SubmitReviewUseCase` (`A/domain/srs/SubmitReviewUseCase.kt:19`) → `ProgressDao.applyReview`.
  - Trùng `request_id` thì `DUPLICATE`.
  - Hết hạn mức từ mới thì `NEW_LIMIT_REACHED`, không ghi gì; thẻ vẫn được bỏ qua và chuyển tiếp (`ReviewSessionViewModel.kt:200-201, 233-252`).

### A5. Phiên học và phiên ôn (ưu tiên cao nhất)

| Dữ liệu | Lưu Room | Chỉ trong ViewModel | Tái tạo được | Mất khi đóng app |
|---|---|---|---|---|
| `session_id` | ✔ `review_sessions.id` (`:180-181`) | | | |
| `session_type` / phạm vi (`ReviewScope`) | ✘ | ✔ `scope` (`:104`) | ✘ | ✔ |
| Danh sách thẻ, thứ tự | ✘ | ✔ `cards` (`:74`) | ✘ (truy vấn lại cho ra hàng đợi khác) | ✔ |
| `request_id` từng thẻ | chỉ của thẻ **đã trả lời** (trong `review_records`) | ✔ `SessionCard.requestId` (`:42, 169`) | ✘ với thẻ chưa trả lời | ✔ |
| Vị trí hiện tại | gián tiếp: `answered = index` (`:216`) | ✔ `index` | một phần, khi chưa có thẻ bị bỏ qua | ✔ |
| Thẻ đã trả lời | ✔ `review_records`, nhưng **không có `session_id`** | ✔ `ratings` | ✘ không biết thuộc phiên nào | |
| Thẻ đang hiển thị, đã lật | ✘ | ✔ `isAnswerRevealed` | ✘ | ✔ |
| Bỏ qua vì hết hạn mức | ✘ | ✔ `skippedLimit` | ✘ | ✔ |
| Thời điểm bắt đầu, tương tác cuối | ✔ | | | |
| Trạng thái | ✔ chỉ `finished` (bool); không có PAUSED/ABANDONED | | | |
| Thời lượng học | ✘ (`durationSeconds` chỉ tính cho màn kết quả, `:246`) | ✔ | ✘ | ✔ |

Thêm hai điểm:
- `answered` tăng cả với thẻ bị bỏ qua vì hết hạn mức, vì `index` vẫn tăng. Nên `answered` **không bằng** số câu thực sự được ghi.
- Có thể có nhiều dòng `finished = 0` (phiên bị bỏ dở), nhưng không có phiên nào "đang dở" được resume.

### A6. Thi thử, sổ lỗi, các chế độ học khác
- **Thi thử** (`exam_sets/sections/passages/questions`, nhập từ gói):
  - Lưu lượt làm `exam_attempts(status, started_at, submitted_at, time_limit_seconds, current_question_id, correct_count)`.
  - `exam_answers(selected_index, text_answer, is_correct, time_spent_ms, confidence, change_count, answered_at, question_snapshot)`.
  - `exam_flags`; kết quả `exam_attempt_items`.
  - **Resume được trên máy** khi IN_PROGRESS và chưa hết giờ (`A/data/repository/OfflineExamRepository.kt:155-159, 226`; `ExamSessionManager.kt:54-63`).
  - **Chưa đồng bộ.**
- **Sổ lỗi**: `error_records`, `review_items`, `error_review_log`, với **SRS riêng** `LADDER_DAYS = 1,3,7,14,30` (`A/domain/mistakes/ErrorReview.kt:111`). Chưa đồng bộ.
- **Contrast Lab**: `contrast_*`, SRS riêng (`A/domain/contrast/ContrastScheduler.kt`), phiên resume được trong "cửa sổ resume" (`ContrastPracticeUseCases.kt:37-43`). Chưa đồng bộ; gói nội dung hiện chỉ có bản preview debug.
- **JLPT AI Review trên Android**: bản sao nội dung Web (`synced_*`), ôn offline `synced_review_items` + outbox `synced_review_events`. Đã đồng bộ hai chiều một phần.
- **Khác**:
  - Dịch nhanh (ML Kit) và lưu từ SAVED;
  - tục ngữ hằng ngày (`proverbs.json`);
  - nhắc học và widget (`reminder_history`);
  - thống kê/dự báo (`A/domain/forecast`, `A/feature/stats`): chỉ đọc.

## B. Ma trận dữ liệu: Android UI → Room → API → Web

| Tính năng | Android UI | Room / DAO | Logic | Đồng bộ hiện có | Web cần bổ sung |
|---|---|---|---|---|---|
| Nội dung gốc TV/Kanji/NP | `feature/vocabulary`, `kanji`, `grammar`, `lessons` | `vocabulary`, `kanji`, `grammar`, `lessons`, `*_examples` / `ContentDao` | chỉ đọc | **Web tự import gói Git-tracked** (`W/learning_content/source.py:146`; `learning_content_items.source_ref` = id Android) | Đối chiếu `content_hash`/`source_version` với `content_packs.version`; gói nhập tay ngoài Git không có trên Web |
| Tiến độ SRS từng mục | màn chi tiết, Ôn tập | `learning_progress` / `ProgressDao` | `SpacedRepetitionScheduler` | ✔ snapshot một chiều (`/sync/learning-progress/snapshots`) | Hiển thị đã có; **chiều Web → Android chưa có** |
| Lịch sử ôn | Thống kê | `review_records` | `applyReview` | ✔ `/sync/push` (theo request_id, có xử lý 409) | Đưa câu trả lời trên Web về Android qua feed |
| Phiên ôn | Ôn tập | `review_sessions` (thiếu hàng đợi) | ViewModel | ✔ metadata trong snapshot | **Không resume được.** Cần bảng hàng đợi phía Android và API phiên |
| Đánh dấu | nút trên màn chi tiết | `item_marks` | `setMarked` | ✘ | API hai chiều; xung đột theo thời điểm `marked_at` |
| Từ tự thêm, bản dịch, ví dụ Kanji | Sửa / Dịch nhanh | `vocabulary` (gói `user-words`), `user_words`, `user_word_translations`, `user_kanji_examples`, `example_sentences(user-x-…)` | `OfflineUserContentRepository` | ✘. Snapshot gửi tiến độ của `user-w-…` nhưng Web không có nội dung | API nội dung người học. Web hiện có `my_words` riêng, cần ghép nối |
| Chỉnh sửa nội dung | Sửa | `user_content_edits(field, value, base_value, base_changed)` | `ContentEdit` | ✘ | Áp lên nội dung gốc trên Web, cảnh báo khi `base_changed` |
| Cài đặt SRS | Cài đặt | DataStore (ladder, giới hạn, bài Kanji) | `ReviewSettings` | ✘ | **Bắt buộc** để Web tính lịch giống Android |
| Thi thử | `feature/exam` | `exam_*` | `ExamSessionManager` | ✘ | Contract riêng (P2) |
| Sổ lỗi | `feature/exam/Error*` | `error_*`, `review_items` | `ErrorReview` | ✘ | P2 |
| Contrast Lab | `feature/contrast` | `contrast_*` | `ContrastScheduler` | ✘ | P2 (cần gói nội dung được duyệt trước) |
| Bài tập ngữ pháp | `GrammarExerciseCard` | không lưu | | ✘ | Không có dữ liệu để đồng bộ |
| Luyện tập (không SRS) | `feature/practice` | không lưu | | ✘ | Không có dữ liệu |
| JLPT AI Review | Cài đặt → mục JLPT | `synced_*` | `AndroidSyncClient` | ✔ pull + outbox | Đã có |

**Vòng đời dữ liệu, không trộn chung một bảng đồng bộ:**
1. Nội dung gốc: bất biến theo phiên bản gói.
2. Nội dung người học tạo: id `user-…`, sửa/xóa được.
3. Chỉnh sửa trên nội dung gốc: overlay theo `(item_type, item_id, field)`.
4. Tiến độ cá nhân: SRS, lịch sử, đánh dấu, phiên.

Khóa ổn định chung là `(item_type, item_id)`. Thời gian lưu dạng epoch millis UTC. Liên kết bài qua `lesson_id`.

## C. Dữ liệu đã đồng bộ
- `review_records` → `/sync/push` (`A/data/sync/AndroidSyncClient.kt`, `ReviewEventUploader.kt`).
- `learning_progress` (+ `lesson_id`) và `review_sessions` → `/sync/learning-progress/snapshots` (`ProgressSnapshotUploader.kt`).
- JLPT outbox `synced_review_events` → `/sync/push`.
- Pull: nội dung, lượt làm, kiến thức, review item của Web, bản sao `android_review_event`.

## D. Dữ liệu chưa đồng bộ
- Hàng đợi và vị trí phiên ôn (chưa được lưu ở đâu cả).
- Cài đặt SRS.
- Đánh dấu.
- Nội dung người học tạo hoặc sửa; trạng thái SAVED.
- Thi thử, sổ lỗi, Contrast Lab.
- Câu trả lời trên Web đưa về Android.

## E. Web phải xây thêm (tóm tắt; chi tiết trong hai tài liệu kia)
- API phiên ôn liên thiết bị và màn "Tiếp tục phiên học".
- Chạy SRS bằng **cài đặt của Android** (ladder, múi giờ, giới hạn đếm chung mọi thiết bị).
- Phát câu trả lời trên Web vào feed cho Android.
- Nội dung người học: từ tự thêm, chỉnh sửa, đánh dấu.
- Báo "nội dung không có trên Web" cho từng vị trí thẻ, thay vì tự sắp lại hàng đợi.
