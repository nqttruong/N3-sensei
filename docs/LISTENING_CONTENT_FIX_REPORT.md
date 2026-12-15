# Báo cáo sửa lỗi nội dung của chức năng Nghe ("Bài này thiếu nội dung, không luyện được")

Ngày: 2026-12-12. Nguồn nội dung: ngân hàng `N3_Sensei_Listening_35_Bai` gồm:
- `listening_seed.json`: 35 bài;
- `tts_requests.jsonl`: 253 yêu cầu;
- `images/`: 5 PNG.

Nội dung tiếng Nhật, bản dịch và đáp án được giữ nguyên, không sinh lại. Chỉ đổi định dạng sang dạng gói của app và sinh audio.

Môi trường kiểm thử:
- emulator Pixel_8 (`emulator-5554`, Android 14) ở chế độ máy bay;
- container VOICEVOX đã **dừng** trước khi kiểm thử;
- không dùng thiết bị thật.

Cách đánh dấu: **PASS** chỉ khi đã chạy thật trên emulator. Emulator chạy `-no-audio`, nên "phát được" nghĩa là:
- ExoPlayer ở trạng thái PLAYING;
- vị trí phát tăng (≥ 250 ms);
- clip phát đến ENDED;
- file có tín hiệu thật (đo bằng ffmpeg, mục 4).

Không ai nghe bằng tai.

## 1. Nguyên nhân gốc

Thông báo **"Bài này thiếu nội dung, không luyện được"** (`R.string.listening_content_unavailable`) chỉ có một nơi hiển thị: `ContentProblemCard` (`feature/listening/ListeningSessionComponents.kt`).

Chuỗi gọi như sau:
- `ListeningSessionScreen` / `QuickResponseScreen` nhận `ui.problems`, được tính trong `ListeningSessionViewModel.startSlot` / `QuickResponseViewModel.startSlot`.
- Hai hàm này gọi:
  - `ListeningLessonCheck.problems(lesson)` để kiểm tĩnh;
  - `ListeningLessonAudio.filesMissing(player)`, tức `Media3ListeningAudioPlayer.missingSources`, để kiểm file.
- Bài được đọc từ Room (`ListeningDao`), dữ liệu do `ListeningPackParser` + `ListeningPackImporter` ghi vào.

Điều kiện chính xác, mỗi điều kiện là một `LessonProblem`:

| Mã | Điều kiện |
|---|---|
| `NO_QUESTION` | Không có câu hỏi, hoặc `correctOptionId` không nằm trong các phương án |
| `WRONG_OPTION_COUNT` | Số phương án khác số của loại (課題/ポイント 4; 概要/発話/即時 3) |
| `NO_MAIN_AUDIO` | Bài không khai báo audio chính, hoặc hàng đợi phát rỗng |
| `SPOKEN_OPTION_WITHOUT_AUDIO` | Loại có phương án đọc to nhưng một phương án không có đoạn audio |
| `NO_SITUATION` | Bài 発話表現 không có hình (trước đây: không có hình *và* không có mô tả) |
| `AUDIO_FILE_MISSING` | File khai báo không có trên máy hoặc rỗng |

Màn Luyện cụm / Chép chính tả có thông báo tương ứng riêng: `chunk_drill_unusable_explained` và `dictation_unusable_explained`, lấy từ `ChunkDrillPlan.problems` và `DictationPlan.problems`.

Nguyên nhân gốc (đã xác minh):

| # | Nguyên nhân | Hậu quả |
|---|---|---|
| 1 | Bộ bài mẫu của bản debug ("Nạp bộ bài mẫu", `listening-dev-fixture`) khai báo file audio không tồn tại. App vẫn liệt kê các bài này như bài luyện được. | Người học mở bài rồi mới thấy "thiếu nội dung". |
| 2 | Kiểm tra chỉ chạy **sau khi** mở bài. Danh sách bài, số đếm ở Home, phiên ngẫu nhiên, kế hoạch hằng ngày, chẩn đoán và Quick Response đều chọn cả bài không luyện được. | Nút "Bắt đầu" dẫn tới bài hỏng; phiên có ô phải bỏ qua. |
| 3 | Không có nội dung thật: 0 bài đã duyệt. Gói đi kèm là âm mock hoặc bản nháp. Ngân hàng 35 bài không có audio. | Không có bài nào luyện được với giọng thật. |
| 4 | Lược đồ không tương thích: app chỉ có 5 loại JLPT (`questionType` bắt buộc). Ngân hàng có thêm loại `CHUNK_LISTENING` và `DICTATION` **không có câu hỏi JLPT**. Nếu ép vào enum cũ thì validator báo `NO_QUESTION`. | 10 bài luyện riêng không nhập được. |
| 5 | Mã nguồn dùng `_` (`n3-task_based-01`), app chỉ nhận `[a-z0-9-]`. Không có tiêu đề. Phương án mang id dài (`…-o2`). | Validator từ chối (`INVALID_ID`). |
| 6 | Nhóm cụm chỉ có 1 cụm (chunk-04, chunk-05) không hợp lệ trong app. | `ChunkDrillPlan` báo lỗi nhóm. |
| 7 | Bài chép chính tả chỉ có `reference_reading_kana` cho cả câu, không gắn cách đọc với từng kanji. | Không chấm được câu trả lời viết bằng kana. |
| 8 | Phải nhập gói bằng tay. Cài lại cùng phiên bản không sửa file mất (đã sửa ở báo cáo audio trước). | Sau khi cài app không có bài nào. |

Đã kiểm và **không phải lỗi**:
- validator không quá chặt: không bỏ quy tắc nào;
- enum `optionPresentation` của ngân hàng khớp quy tắc từng loại;
- câu hỏi, đáp án và ảnh của ngân hàng đều đủ.

## 2. Đã nhập vào app

Gói `n3-sensei-listening-seed-001`:
- contentVersion 1, **35 bài**, gói *thử nghiệm* (`production: false`);
- đi kèm bản debug: `app/src/debug/assets/listening-packs/n3-sensei-listening-seed-001-v1.n3lpack`, 2,2 MB.

| Loại | Bài | Dạng trong app |
|---|---|---|
| 課題理解 TASK_BASED | n3-task-based-01…05 | câu hỏi JLPT, phương án in |
| ポイント理解 POINT | n3-point-comprehension-01…05 | câu hỏi JLPT, phương án in |
| 概要理解 SUMMARY | n3-summary-comprehension-01…05 | câu hỏi JLPT, phương án đọc to |
| 発話表現 EXPRESSION | n3-expression-01…05 | câu hỏi JLPT, phương án đọc to, có hình |
| 即時応答 QUICK_RESPONSE | n3-quick-response-01…05 | câu hỏi JLPT, phương án đọc to; dùng cho cả màn Quick Response |
| Luyện cụm | n3-chunk-01…05 | bài luyện riêng `practice: CHUNK_LISTENING` |
| Chép chính tả | n3-dictation-01…05 | bài luyện riêng `practice: DICTATION` |

Cách chuyển đổi (`tools/listening_ai/listening_seed/adapter.py`; lệnh `seed.py check|build`):
- **Mã ổn định**: `n3-task_based-01` thành `n3-task-based-01`, phương án `…-o2` thành `2`, câu hỏi `<bài>-q`. Lần build sau ra đúng mã cũ, nên lịch sử học không mất.
- **Tiêu đề**: `<tên loại> <số> · <chủ đề>`.
- **Luyện cụm**:
  - chia cụm theo `chunks`, mốc thời gian đo trên audio thật;
  - nhóm cụm lấy từ `chunk_groups` (bỏ nhóm 1 cụm);
  - câu kiểm tra lấy từ `question`;
  - câu chuyển (`transfer`) thành câu thứ hai của bài, có câu hỏi riêng.
- **Chép chính tả**:
  - gắn furigana theo từng kanji từ `reference_reading_kana`, ví dụ `{資料|しりょう}は{机|つくえ}の{上|うえ}に{置|お}いといてくれる？`;
  - người học viết kanji hoặc kana đều đúng;
  - không cần câu hỏi trắc nghiệm.
- **Trạng thái duyệt**: mọi bài để `IN_REVIEW`. Ngân hàng ghi `DRAFT_PENDING_LANGUAGE_AND_AUDIO_REVIEW` và README yêu cầu "Set approval status only after actual validation", nên **không tự đặt APPROVED**.

Bài luyện riêng trong app:
- Room v29: thêm cột `practice_kind` (`MIGRATION_28_29`, chỉ `ALTER TABLE ADD COLUMN`, không xóa dữ liệu).
- `ListeningLesson.practice` và `LessonScope {JLPT, PRACTICE, ALL}`.
- Danh sách theo loại JLPT, phiên thi và Quick Response không bao giờ thấy bài luyện riêng.
- Lược đồ `docs/listening/listening-pack.schema.json`, `pack_schema.py`, `ListeningPackParser` và `ListeningPackValidator` (mã `BAD_PRACTICE_LESSON`) cùng một quy tắc: bài luyện riêng không có `questionType`/`optionPresentation`/câu hỏi và phải có drill hoặc mục chép.

**Bản release chưa có gói này.** Release từ chối gói thử nghiệm, và đây là chủ đích: chỉ nội dung đã được người duyệt phê duyệt mới vào bản release. Xem mục 10.

## 3. Bài có đầy đủ audio

**35/35.** Kiểm tra bằng `audio_audit.py` trên chính file `.n3lpack`, không tin metadata:
- 40/40 file hợp lệ;
- 0 thiếu, 0 hỏng, 0 im lặng;
- 138 đoạn cắt (câu, cụm, phương án) đều có tín hiệu, 0 đoạn nằm ngoài file;
- tổng 590,2 s; codec Opus.

## 4. File audio đã tạo

Nguồn: VOICEVOX Nemo Engine 0.26.0, chạy local trong Docker. Container đã dừng sau khi sinh.

Giọng:
- người dẫn = Nemo 女声2;
- nữ = 女声1;
- nam = 男声2.

Vai lấy theo `speaker_profiles` / `voice_role` của từng yêu cầu.

**253/253 đoạn** (`local-content/listening-audio/seed-001/segments/`; mỗi đoạn có `.wav` và `.opus`, đã decode lại để kiểm):

| Nhóm | Số đoạn | Giải mã được | Độ dài | Giọng |
|---|---|---|---|---|
| Câu thoại / độc thoại / câu chép (utterance) | 65 | 65/65 | 660–16 260 ms | nữ 45, nam 20 |
| Câu hỏi | 35 | 35/35 | 1 380–4 640 ms | người dẫn |
| Phương án | 120 | 120/120 | 540–5 100 ms | người dẫn |
| Cụm | 18 | 18/18 | 780–2 100 ms | nữ |
| Nhóm cụm | 10 | 10/10 | 1 400–4 260 ms | nữ |
| Câu chuyển (transfer) | 5 | 5/5 | 4 640–5 560 ms | nữ |

Ghép file theo `full_audio_assembly`:
- 400 ms đầu, khoảng lặng `gap_ms` giữa các đoạn, 600 ms cuối;
- chuẩn hóa RMS −20 dBFS, giới hạn đỉnh.

Kết quả là 40 file trong gói:
- 35 file chính;
- 5 file câu chuyển của bài Luyện cụm;
- âm lượng −22,3 … −20,0 LUFS.

Đường dẫn, thời lượng, mốc thời gian của từng câu/cụm/phương án và sha256 đều lấy từ file thật (`audio-report.json`, `mock: false`).

Kiểm tra: 0 lỗi; 21 mục "cần xem", đã xem từng mục:
- **15 × READING_CHOSEN**: engine chọn 明日→あした, 今日→きょう, 昨日→きのう, 行った→いった (câu 映画を見に行った). Đều đúng ngữ cảnh hội thoại.
- **6 × CHUNK_BOUNDARY_IN_SOUND** ở chunk-01 (洗濯機は|毛布も…) và chunk-02 (確認してもらってから、|参加者に|メールで…). Đây là chỗ nói liền, không có quãng lặng. Điểm cắt đặt theo ranh giới mora do engine trả về, nên khi phát từng cụm có thể nghe hơi gấp ở đầu/cuối. Cần người nghe lại khi duyệt.

Các đoạn riêng cho từng cụm/nhóm cụm và audio câu hỏi/phương án của drill Luyện cụm vẫn được sinh và kiểm. Tuy nhiên app phát cụm bằng **đoạn cắt từ câu nói tự nhiên** (theo `chunk_audio_strategy`), và câu hỏi drill hiển thị dạng chữ. Vì vậy các đoạn đó nằm trong `segments/` để dự phòng, không đưa vào gói.

## 5. Hình đã tích hợp

5/5 hình (`images/n3-expression-01…05.png`), mỗi bài 発話表現 một hình:
- id `scene`;
- mô tả thay thế lấy từ `description_vi`;
- sha256 nằm trong manifest.

Màn luyện hiển thị hình (`SITUATION_IMAGE`, PASS trên emulator cho cả 5 bài). Bài 発話表現 không có hình giờ bị coi là chưa luyện được (`NO_SITUATION`).

## 6. Bài luyện được theo từng loại

Sau khi cài trên emulator, kiểm bằng `unavailableLessons()`, `ListeningLessonCheck.readiness` và kiểm file thật:

| Loại | Luyện được |
|---|---|
| 課題理解 | 5/5 |
| ポイント理解 | 5/5 |
| 概要理解 | 5/5 |
| 発話表現 | 5/5 |
| 即時応答 (và màn Quick Response) | 5/5 |
| Luyện cụm | 5/5 drill |
| Chép chính tả | 5/5 mục |

Bộ kiểm tra theo loại (`ListeningLessonCheck.readiness`, `ListeningContentRepository.unavailableLessons/missingMedia`, file thật qua `AndroidListeningMediaFiles`):

| Loại | Cần có |
|---|---|
| Câu hỏi JLPT | câu hỏi và đáp án thuộc phương án; đúng số phương án; audio chính; audio từng phương án đọc to; 発話表現 có hình |
| Luyện cụm | ít nhất một drill có ≥ 2 cụm, tất cả có mốc thời gian, và audio (`ChunkDrillPlan.usable`); câu chuyển có audio |
| Chép chính tả | câu có audio và có chữ để viết (`DictationPlan.usable`); **không cần trắc nghiệm** |
| Mọi bài | mọi file audio/hình khai báo có trên máy và không rỗng (`AUDIO_FILE_MISSING`, `IMAGE_FILE_MISSING`) |

Không bỏ quy tắc kiểm tra nào. Kiểm tra được chạy **sớm hơn**, trước khi người học bấm vào bài. Bài không đạt:
- hiện trong danh sách kèm lý do, **không có nút Bắt đầu**;
- không được tính ở Home;
- không vào phiên ngẫu nhiên, Quick Response, kế hoạch hằng ngày hay chẩn đoán.

Lịch sử học của bài không bị xóa.

Cài tự động (`BundledListeningPacks`, gọi từ `MainViewModel` khi mở app, không cần mạng):
- gói trong `assets/listening-packs/` chưa cài, hoặc có bản mới hơn: tự cài qua installer bình thường (kiểm manifest, checksum, ghi trong một transaction Room);
- cùng phiên bản nhưng mất file: tự sửa (`REPAIRED`);
- đã đúng phiên bản: chỉ đọc manifest;
- gói âm mock (`sample-listening-mock`) không tự cài, vẫn cài tay được để thử;
- bản release chỉ cài gói production; hiện chưa có gói nào được duyệt.

## 7. Bài còn thiếu dữ liệu

**0/35** thiếu dữ liệu.

Bài cũ: các bài của bộ bài mẫu debug (`listening-dev-fixture`, file audio không tồn tại) không sửa được vì không có audio nguồn. Khi đã cài, chúng bị kiểm tra file đánh dấu `AUDIO_FILE_MISSING`, nên hiện kèm lý do và không có nút Bắt đầu. Đã kiểm bằng `BundledListeningPacksTest` (xóa file thật trên emulator); chưa mở lại riêng bộ bài mẫu cũ trên emulator. Lịch sử của chúng (nếu có) được giữ.

Ghi chú nội dung cho người duyệt, không chặn việc luyện:
- `n3-task-based-01` gắn thẻ ngữ pháp 「ことになる」, nhưng cụm này không xuất hiện trong bài.
- Bản dịch câu của bài Luyện cụm là các nghĩa cụm nối bằng `/`, không phải một câu dịch liền.
- Câu tình huống của 発話表現 do giọng nữ đọc, đúng như yêu cầu TTS, không phải giọng người dẫn.
- Phương án (kể cả 即時応答) do người dẫn đọc, đúng như yêu cầu TTS.

## 8. Kết quả kiểm thử từng màn hình

Emulator, chế độ máy bay, VOICEVOX đã dừng, app cài mới. Gói tự cài khi mở app.

| Màn / chức năng | Kiểm | Kết quả |
|---|---|---|
| Home Nghe (app thật, `SeedLessonsHomeTest`) | Tự cài 35 bài không cần thao tác; 5 loại JLPT mỗi loại có thẻ cho cả 5 bài với nút Bắt đầu, không bài nào "chưa luyện được"; Luyện cụm 5 drill bấm được; Chép chính tả 5 mục bấm được; Quick Response nút Bắt đầu bật | PASS |
| Phiên JLPT, 25 bài (`SeedLessonsDeviceTest`) | Từng bài: Phát → PLAYING và vị trí tăng; Tạm dừng → READY; Phát tiếp → vị trí tiếp tục tăng từ chỗ dừng; Nghe lại → phát lại. Không bài nào hiện thẻ "thiếu nội dung". 発話表現 hiện hình | PASS 25/25 |
| Luyện cụm, 5 drill | Bấm Phát cho từng cụm, từng nhóm cụm, cả câu và câu chuyển; mỗi clip phát tới ENDED (chunk-01…03: 8 clip; chunk-04, 05: 6 clip); tạm dừng/tiếp tục; trả lời câu kiểm tra và câu chuyển; kết quả được lưu | PASS 5/5 |
| Chép chính tả, 5 mục | Phát, tạm dừng, phát tiếp tới hết; nhập **toàn bộ bằng kana**; chấm đúng | PASS 5/5 |
| Quick Response | Phiên 5 câu; mỗi câu phát thật, nghe hết phương án, chọn, nộp, sang câu sau | PASS |
| Kế hoạch / chẩn đoán | Chỉ dùng bài luyện được (`ListeningPlanService` / `ListeningDiagnosisService` lọc bằng `unavailableLessons`; unit test `ListeningReadinessTest`) | PASS (unit) |
| Cài tự động (`BundledListeningPacksTest`) | Lần đầu cài gói 35 bài và gói QA giọng thật, bỏ qua gói mock; lần hai không làm gì; xóa file audio và hình của `n3-expression-01` thì bài thành "không luyện được" với đúng lý do, lần mở app sau tự sửa | PASS |
| Migration 28→29 (`ListeningMigrationTest`) | Mọi hàng v28 giữ nguyên (SHA-256 từng bảng); `practice_kind` NULL cho bài cũ; integrity_check ok | PASS |

Nhật ký từng bài: logcat tag `N3SeedWalk`, đủ 25 + 5 + 5 dòng PASS và 5 câu Quick Response.

## 9. Kết quả build

| Bước | Kết quả |
|---|---|
| `:app:compileDebugKotlin`, `assembleDebug`, `assembleDebugAndroidTest` | Thành công |
| Unit test JVM (`testDebugUnitTest`) | **853/853 PASS**, gồm `SeedListeningPackTest` (parser + validator của app trên gói 35 bài) và `ListeningReadinessTest` |
| Instrumented trên emulator (`connectedDebugAndroidTest`, toàn bộ) | **542 chạy, 0 lỗi**, 3 bỏ qua có chủ đích (`MlKitTranslationDeviceTest` cần cờ `mlkit=true`) |
| Lint (`lintDebug`) | 0 lỗi, 29 cảnh báo (như trước khi sửa) |
| Python `tools/listening_ai` | **156/156 PASS** (thêm `tests/test_seed.py`) |
| `seed.py check` | OK: 35 bài, 253 yêu cầu |
| `seed.py build` (VOICEVOX Nemo 0.26.0) | 253 đoạn, 35 bài, 0 lỗi, 21 cần xem (mục 4) |
| `pack.py verify --test-only` | OK |
| `pack.py verify` (production) | Từ chối đúng: chỉ vì bài chưa APPROVED và gói không phải production |
| `audio_audit.py` | 40/40 file hợp lệ, 138 đoạn cắt có tiếng, 0 lỗi |

Đã sửa 2 test cũ theo quy tắc mới (không bỏ kiểm tra):
- `ListeningTypeSpecTest`: bài 発話表現 cần hình;
- `ListeningNavigationEndToEndTest`: bộ bài mẫu không có audio nên hàng loại bị khóa, phần điều hướng chạy với gói 35 bài.

Room: v28 → v29 bằng `MIGRATION_28_29` (thêm cột), không dùng destructive migration, không xóa dữ liệu người dùng.

## 10. Vấn đề chưa giải quyết

1. **Chưa có bài nào được duyệt, nên bản release chưa có 35 bài này.** Gói hiện là gói thử nghiệm, chỉ đi kèm bản debug. Để đưa vào release:
   - một người duyệt (khai báo trong `local-content/listening-reviewers.json`, `canApprove: true`) nghe và duyệt từng bài;
   - sau đó build lại gói production (không `--test-only`) bằng `pack.py build` và đặt vào `app/src/main/assets/listening-packs/`.

   Bản release sẽ tự cài gói này cho người dùng (đã có cơ chế).
2. **6 điểm cắt cụm** rơi vào chỗ nói liền (chunk-01, chunk-02; mục 4). Cần người nghe lại; nếu chưa ổn thì chỉnh mốc trong bài.
3. **Giấy phép**: gói ghi "VOICEVOX:Nemo" nhưng `license.verified = false`. Người phụ trách cần đối chiếu điều khoản VOICEVOX Nemo trước khi phát hành.
4. Emulator chạy `-no-audio`: chất lượng giọng chưa được nghe bằng tai trên thiết bị (mới đo tín hiệu, độ dài và cách đọc của engine).
5. Bộ bài mẫu debug cũ (`listening-dev-fixture`) không có audio thật. Nút "Nạp bộ bài mẫu" vẫn còn trong bản debug; bài của nó được đánh dấu không luyện được, không còn mở ra màn "thiếu nội dung".
