# Báo cáo kiểm thử module Nghe (AI Listening)

Ngày chạy: 2026-12-11. Commit nền: `716bb72`, cộng thêm các thay đổi chưa commit liệt kê ở §9. Người chạy: Claude Code (vai QA/AI engineer).

**Quy ước:**
- **Passed:** đã chạy và đạt.
- **Failed:** đã chạy và không đạt.
- **Not Run:** chưa chạy, kèm lý do.

Mọi mục Passed đều có bằng chứng: lệnh, số liệu, hoặc file kết quả. File kết quả thô nằm trong thư mục scratchpad của phiên làm việc (`/tmp/claude-1000/s/489176123377/scratchpad/qa/`), là thư mục tạm, không commit.

## 1. Môi trường

| Mục | Giá trị |
|---|---|
| Máy build | Linux 6.8, JDK của Gradle wrapper, Android SDK cục bộ |
| Thiết bị | Chỉ emulator `emulator-5554` (AVD Pixel_8, Android 16, 1080×2400, 420 dpi), chạy `-no-window -no-audio -no-snapshot-save`. Không dùng điện thoại thật |
| Chuẩn bị emulator | `cmd connectivity airplane-mode enable`; `sys_storage_threshold_percentage 1`, `sys_storage_threshold_max_bytes 52428800` (emulator đầy bộ nhớ ảo) |
| Trả lại sau khi chạy | Tắt chế độ máy bay, xóa 2 cài đặt, `uimode night no`, `font_scale 1.0`, `adb emu kill` (đã làm và kiểm tra lại) |
| Python | 3.x, `unittest` (không dùng pytest), `jsonschema`, `ffmpeg`/`ffprobe` |
| Giọng TTS thật | Từ 2026-12-11: VOICEVOX Nemo 0.26.0 (Docker chính thức, CPU, chỉ `127.0.0.1:50021`), xem §11. Các mục §1–§10 chạy trước đó với audio mock |

## 2. Tổng hợp

| Nhóm | Kết quả |
|---|---|
| JVM unit test (debug / release) | **Passed:** 836/836 và 836/836 |
| Python pipeline | **Passed:** 143/143 (`tools/listening_ai`) + 11/11 (`tools/content/listening/test_pack_schema.py`) |
| Lint (debug) | **Passed:** 0 lỗi, 29 cảnh báo (phiên bản thư viện, 2 UseKtx, 1 TypographyFractions báo nhầm "Câu 1/2"); 0 UnusedResources |
| assembleDebug / assembleRelease / assembleDebugAndroidTest | **Passed** |
| Bộ test thiết bị đầy đủ (lần 1) | **Failed:** 531 test, 2 lỗi, 3 bỏ qua. Cả 2 lỗi là bug thật trong kế hoạch ngày (§3.4), **đã sửa** |
| Test thiết bị của module Nghe sau khi sửa | **Passed:** `feature.listening` 63/63; ArchiveInstall, Media3 player, Migration, Repository, LearnHub 41/41; audit sáng 1.0 và tối 1.5: 3/3 + 5/5 |
| Bộ test thiết bị đầy đủ sau khi sửa | **Not Run:** chỉ chạy lại các gói liên quan đến Nghe. Các lần sửa chỉ chạm vào code Nghe và test của nó |

## 3. Android

### 3.1 Migration và nâng cấp từ bản cũ

| Test | Kết quả | Bằng chứng |
|---|---|---|
| `ListeningMigrationTest` (21→22→…→28, schema đã export) | Passed | Có trong 41/41 |
| **Nâng cấp thật v21 → v28** | Passed | Build commit `100669b` (DB v21), cài lên emulator, ôn 6 thẻ qua giao diện, chụp DB, `adb install -r` bản hiện tại, mở app. `user_version 21 → 28`, integrity ok, **65/65 bảng cũ giống từng byte** (6 `review_records`, 6 `learning_progress`), thêm 18 bảng `listening_*`. Trang chủ hiện "Mục mới: 6 / 40". Không crash |
| **Nâng cấp thật v23 → v28** (đã có module Nghe đầu tiên) | Passed | Build commit `60b87b1`, ôn 4 thẻ, cài gói mẫu, làm 1 câu nghe. Sau khi nâng cấp: **78/78 bảng cũ giữ nguyên**; `listening_lessons` chỉ thêm 2 cột (cột cũ giống hệt); lượt nghe cũ được dựng thành hồ sơ kỹ năng (8 dòng) và phân tích lỗi (9 dòng); kế hoạch AI hiện ngay |
| Hạ cấp | Not Run | Android không cho cài `versionCode` thấp hơn mà giữ dữ liệu; thiết kế không hỗ trợ (kiến trúc §17) |

### 3.2 Điều hướng, chế độ học, trạng thái

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Học → Nghe; 5 dạng đề; danh sách bài; phiên luyện; Luyện nghe theo cụm; Nghe chép chính tả; Phản xạ tức thời; Hồ sơ kỹ năng; Phân tích lỗi; mở mục từ kế hoạch | Passed | `ListeningAppAuditTest.everyListeningScreen_passesTheAudit_andThePlanOpensAPractice`: chạy trong app thật, cài gói qua giao diện, 10 màn hình |
| Các dạng câu hỏi (課題/ポイント/概要/発話/即時応答), xem lại, tổng kết, tự ghi nhận | Passed | `feature.listening` 63/63 |
| Chunk, Dictation (chấm kana/kanji, diff), Quick Response (có đo giờ) | Passed | JVM + `feature.listening` |
| Theo dõi kỹ năng sau khi trả lời; mục kế hoạch được đánh dấu xong | Passed | `anAnswerToAPlanItem_marksItDoneOnTheHome` |
| Trạng thái trống (chưa có gói), lỗi import, gói đang cài | Passed | `ListeningScreensTest`; kiểm tra tay trên emulator (§3.5) |
| Ô "Luyện nghe cá nhân hóa" | **Failed → đã sửa → Passed** | Trước đây luôn ghi "Chưa có" dù đã có kế hoạch. Nay mở mục kế tiếp; test `aFinishedPlan_leavesThePersonalizedRow_withoutAnAction` |

### 3.3 Audio và vòng đời

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Media3 phát asset và file, clip đúng khoảng, tốc độ | Passed | `Media3ListeningAudioPlayerTest` |
| Audio dừng khi app vào nền | Passed | `sessionAudio_stopsWhenTheAppGoesToTheBackground` (`AudioManager.isMusicActive` trước và sau `moveToState(CREATED)`; không bị bỏ qua) |
| **Process death giữa phiên** | Passed | Kiểm tra tay: mở bằng intent launcher, phiên 5 câu, câu 1 đã nộp, sang câu 2, Home, `am kill`, pid mất, mở lại từ launcher → đúng "Bài 2/5". Lặp lại ở câu 1/5: khôi phục đúng |
| Khôi phục phiên dở sau khi khởi động lại app | Passed | Thẻ "Phiên luyện nghe đang dở · đã làm 0/5 bài · Tiếp tục" sau force-stop |
| Audio focus khi có app khác phát nhạc, tai nghe rút ra | Not Run | Emulator không có audio thật (`-no-audio`); cần thiết bị thật |

### 3.4 Kế hoạch AI trên thiết bị: bug tìm thấy

| Bug | Trạng thái |
|---|---|
| **Kế hoạch rỗng bị lưu cả ngày:** mở màn Nghe trước khi cài gói thì `ListeningPlanService.today()` lưu một kế hoạch rỗng. Sau khi cài gói, kế hoạch vẫn rỗng đến hết ngày (khóa cache chỉ gồm phiên bản cấu hình, thời lượng và số câu trả lời). Làm hỏng 2 test thiết bị trong lần chạy đầu | **Đã sửa**: lập lại khi kế hoạch rỗng mà nay đã có bài, hoặc khi kế hoạch trỏ tới bài đã gỡ. Test mới: `aPlanMadeBeforeAnyPackWasInstalled_isRemade_onceLessonsExist`, `aPlanPointingAtARemovedLesson_isRemade`. Trên emulator: nhập gói qua bộ chọn tệp thì kế hoạch hiện ngay |

### 3.5 Nhập gói nội dung mới (qua giao diện thật)

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Debug: nhập `qa-b001-mock-v1.n3lpack` (25 bài, 5,45 MB) qua bộ chọn tệp hệ thống | Passed | "Đã cài gói qa-b001-mock, phiên bản 1: 25 bài."; kế hoạch hiện ngay |
| Release: cùng gói đó | Passed (từ chối đúng) | "Không cài được gói. Bài nghe và lịch sử luyện nghe trên máy không thay đổi. • Đây là gói thử nghiệm, không cài được trên bản chính thức" |
| Gói trùng ID bài với gói đã cài | Passed (từ chối đúng) | Liệt kê `lessons[0].id`, `lessons[5].id`, …; không ghi gì |
| Zip-slip, zip bomb, checksum sai, file lạ, audio giả, rollback | Passed | 19 test importer (JVM) + `ListeningArchiveInstallTest` |
| Nhập một gói production thật | Not Run | Chưa có gói production (§7) |

### 3.6 Offline, giao diện tối, cỡ chữ, trợ năng

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Toàn bộ test thiết bị trong chế độ máy bay | Passed | Bật trước khi chạy, kiểm tra `airplane_mode_on=1`; module Nghe không có lời gọi mạng (grep: không có `HttpURLConnection`, OkHttp, `Log.*` trong `feature/listening`, `domain/listening`) |
| Nhãn cho mọi nút bấm được; vùng chạm ≥ 48 dp | Passed | Audit đo kích thước layout node (Material tự nới vùng chạm của chip 32 dp và nút 40 dp lên 48 dp). Lần đầu audit báo nhầm vì đo phần vẽ; đã sửa cách đo |
| Giao diện tối + cỡ chữ 1,5 | Passed | Audit chạy lại với `uimode night yes`, `font_scale 1.5`: 3/3; thẻ kế hoạch 5/5. Sửa 1 test chỉ đúng khi màn đủ cao (thẻ dài hơn màn ở cỡ chữ lớn) |
| Xem ảnh chụp màn hình | Passed (có sửa) | Thống nhất tên chế độ: "Chunk Listening" / "Chép chính tả" trong phân tích lỗi và kế hoạch → "Luyện nghe theo cụm" / "Nghe chép chính tả" như trên màn chính. Chủ đề `health`, `hobby-event` hiện thô → "Sức khỏe", "Sở thích, sự kiện"; chip chủ đề trong kế hoạch dùng cùng tên |
| TalkBack đọc thật | Not Run | Cần thao tác tay có loa; audit chỉ kiểm nhãn |

## 4. Hồi quy

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Các chức năng cũ (SRS, phiên ôn, Contrast, nhắc học, widget, Dịch nhanh, sao lưu, N2) | Passed | Bộ thiết bị đầy đủ lần 1: 529/531 đạt; 2 lỗi chỉ ở test Nghe mới. Bỏ qua: 2 MlKit (cần mạng), 1 ContrastScreenshotTour (cần cờ) |
| 5 chức năng đã gỡ vẫn không còn (Thi thử, Sổ lỗi sai, Phân tích JLPT, JLPT AI Review, Đồng bộ/Ghép nối/QR) | Passed | grep route, string, dependency: không còn; `LearnHubScreenTest` |
| Dữ liệu học cũ được giữ | Passed | §3.1 |

## 5. Pipeline AI và nội dung

Kết quả do `tools/listening_ai/qa.py` tự tính lại. Script không tin kết luận của validator hay AI reviewer.

| Chỉ số | b001 (25 bản nháp) | Gói mẫu debug (15 bài) | Gói thử `qa-b001-mock` (25 bài) |
|---|---|---|---|
| Schema | 0 lỗi | 0 lỗi | 0 lỗi |
| Tỷ lệ sinh thành công | 25/25 lần đầu (provider `manual`: viết tay, **không phải API**) | — | — |
| Validator loại | 0 % (0 REJECTED; 25 NEEDS_REVIEW; 4 INFO) | — | — |
| AI reviewer lớp 2 | **Not Run**: chưa có reviewer độc lập, chưa có ngân sách | — | — |
| Đáp án nhất quán | ok, vị trí cân bằng | **Cảnh báo:** 3 phương án, đáp án ở vị trí 1 trong 8/12 câu (các bài QR `b901` luôn đặt đáp án đúng ở #1; app không xáo; nguồn b901 không có trong repo) | ok |
| Trùng lặp (Jaccard 3-gram) | max 0,232; không trùng | ok | ok |
| Audio có mặt, sha256, độ dài ±150 ms | chưa có audio | 15/15, 1.812.608 byte | 25/25, 5.454.647 byte, 1.315 giây |
| Căn chỉnh transcript | — | 138 segment ok | 334 segment ok |
| Toàn vẹn gói (manifest) | — | ok | ok; `pack.py verify` ok |

- **Quy trình lấy mẫu cho người:** `qa.py sample` (phân tầng dạng đề × độ khó, mỗi giọng ít nhất 1 bài, phiếu tiếng Việt), mô tả ở CONTENT_GENERATION_GUIDE §5. Đã tạo phiếu cho b001 (6/25) và cho gói mẫu (7/15). **Chưa có người duyệt điền phiếu**, nên không kết luận gì về chất lượng nội dung.
- **Chất lượng nội dung (độ tự nhiên, đúng cấp N3, phát âm):** Not Run. Cần người duyệt và giọng thật.

## 6. Bảo mật

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Không có API key trong APK | Passed | Tìm mẫu `sk-ant`, `AKIA`, `AIza`, private key, `ghp_`, `xox` trong APK debug và release (giải nén toàn bộ, kể cả dex và asset): không có |
| Không có secret trong repo | Passed | Cùng mẫu trên mọi file được track và **toàn bộ lịch sử git**: không có; không có file kiểu secret được track |
| Gói nội dung không tin cậy | Passed | §3.5; giới hạn 4.096 entry, 64 MB/file, 512 MB tổng, 16 MB JSON |
| Quyền truy cập file | Passed | Nhập qua SAF (không xin quyền bộ nhớ); gói giải nén vào bộ nhớ riêng của app; không component Nghe nào exported |
| Thu thập dữ liệu | Passed | Không có thư viện analytics; module Nghe không có mạng; báo cáo content gap chỉ chứa số đếm và ngày; cloud backup loại trừ toàn bộ |
| Gói mẫu và fixture debug không lọt vào release | Passed | Liệt kê asset của APK release: không có `listening-packs`, `listening-dev-fixture`, contrast preview |
| Log debug thừa | Passed | Chỉ còn `Log.e/i/w` vận hành của `AndroidContentImportRepository` (có từ trước, không chứa dữ liệu người học) |

## 7. Ngân hàng nội dung: số lượng thật

| Hạng mục | Mục tiêu MVP | Thực tế đủ điều kiện phát hành |
|---|---|---|
| 課題理解 / ポイント理解 / 概要理解 / 発話表現 | 25 mỗi dạng | **0** |
| 即時応答 | 50 | **0** |
| Luyện nghe theo cụm | 50 | **0** |
| Nghe chép chính tả | 50 | **0** |
| Tổng | 250 | **0** bài APPROVED; audio giọng thật chỉ có cho 10 bản nháp thử (§11), không dùng cho release |

**Có nhưng không đưa vào release:**
- b001: 25 bản nháp (5 mỗi dạng), viết tay, AI_GENERATED/NEEDS_REVIEW; không có chunk drill hay dictation; 116 chunk câu.
- Gói mẫu debug: 15 bài (1 mỗi dạng 課題/ポイント/概要/発話 + 11 即時応答), 2 chunk drill, 5 dictation, audio mock.
- Fixture debug: 5 bài.
- Gói thử `qa-b001-mock`: 25 bài, audio mock, chỉ để test.

**Lý do chưa đạt:**
- chưa có giọng TTS thật (cần cho phép tải VOICEVOX, hoặc ngân sách TTS);
- chưa có ngân sách gọi Claude API để sinh và review;
- chưa có người duyệt;
- pipeline chưa sinh chunk drill và dictation;
- chưa xác minh giấy phép giọng đọc.

Không tạo dữ liệu giả để đạt chỉ tiêu.

## 8. Hiệu năng (đo trên emulator, không phải benchmark giả)

Đo bằng `ListeningPerformanceTest` (log `N3Perf`) và `am start -W`. Emulator chạy x86_64 trên máy build, nên số tuyệt đối không đại diện cho điện thoại thật. Nên dùng để so sánh trước và sau.

| Chỉ số | Kết quả |
|---|---|
| Cold start (`TotalTime`, trung vị 7 lần, force-stop trước mỗi lần) | debug 593 ms (lần đầu 1.008 ms do dexopt); release (ký tạm bằng debug key) **445 ms** |
| Mở màn Nghe (lần đầu / lặp lại, trung vị) | 205 / 96 ms (lần 1); 370–393 / 204–227 ms (các lần sau; emulator chậm hơn đều ở mọi chỉ số, kể cả phần không đổi code) |
| Import gói 15 bài (lần đầu / cài lại) | 47 / 56 ms (lần 1); 143–155 / 83–90 ms (các lần sau) |
| Bắt đầu phát audio (Media3 ready / start) | 26–31 / 103–104 ms |
| Truy vấn (2.000 câu trả lời) | danh sách bài 0,2–0,6 ms; chi tiết bài 1,1–2,6 ms; mọi câu trả lời 13–15 ms; tổng kết 0,7–0,8 ms; ghi một câu trả lời 0,5 ms |
| Hồ sơ kỹ năng (đầu / cache) | 179–233 / 14–16 ms |
| Phân tích lỗi (đầu / cache) | 51–70 / 1,1–1,4 ms |
| **Lập kế hoạch mới: A/B cùng môi trường** | N+1 cũ **62,5 ms** → bộ nhớ đệm theo contentHash **45,3 ms** (2 lần chạy mỗi bên) |
| Dung lượng audio | 15 file, 1,81 MB, 479 giây, 30 kb/s; 25 bài b001: 5,45 MB, 1.315 giây; ước tính 150 bài: khoảng 29 MB (opus 32k) / khoảng 22 MB (`opus-speech`) |
| Kích thước APK | debug 89,2 MB, release chưa ký 79,3 MB (phần lớn là dữ liệu từ vựng/kanji và ML Kit có từ trước) |

## 9. Người học giả lập (adaptive)

`SimulatedLearnerProfilesTest` (JVM, 9 test, Passed). Mỗi test chạy hết chuỗi: người học giả lập → bằng chứng → `SkillTrackingEngine` → phân tích lỗi → bộ đề xuất. Kho gồm 24 bài, mỗi dạng 6 bài, có chunk và dictation.

| Hồ sơ | Kỳ vọng | Kết quả |
|---|---|---|
| Yếu một kỹ năng (lần lượt từng kỹ năng) | Mục trọng tâm luyện đúng kỹ năng đó, kèm lý do "cần cải thiện" | Passed |
| Cân bằng, khá (khoảng 83 %) | Không bị gọi là yếu | **Failed → đã sửa → Passed** (trước đây hiện "cần cải thiện" cho kỹ năng Khá) |
| Yếu hai kỹ năng | Cả hai có trong kế hoạch | Passed |
| Cold start / dữ liệu thưa | Có bài kiểm tra/exploration, không kết luận yếu | Passed |
| Trả lời có trợ giúp | Không tính là thành thạo | Passed |
| Làm lại nhiều lần | Bằng chứng giảm dần, không thổi phồng | Passed |
| Kỹ năng yếu nhất đã gặp hết bài | Vẫn là trọng tâm đầu tiên | **Failed → đã sửa → Passed** (Dictation mới của kỹ năng khác từng chiếm chỗ) |
| Cùng người học, hôm sau | Bài chưa làm hôm qua lên trước | **Failed → đã sửa → Passed** (điểm lặp lại kiểu bậc thang cho ra cùng kế hoạch mỗi ngày) |

**Giới hạn:** người học giả lập chỉ chứng minh hệ thống *phản ứng khác nhau* với các hồ sơ khác nhau và tuân theo luật đã thiết kế. **Không chứng minh người học thật tiến bộ.** Điều đó cần dữ liệu người dùng thật theo thời gian.

## 10. Chưa chạy (tổng hợp)

- Bộ test thiết bị đầy đủ (531) sau các lần sửa: chỉ chạy lại các gói Nghe.
- Thiết bị thật, Android khác 16, máy yếu hoặc ít RAM.
- TalkBack thao tác tay; audio focus và tai nghe.
- AI reviewer lớp 2; người duyệt; chất lượng nội dung; giọng thật.
- Nhập gói production; bản release ký bằng khóa thật (chưa có khóa, không tự tạo).
- Phát hành Play Store (không thuộc phạm vi, không được yêu cầu).

## 11. Audio giọng thật: VOICEVOX Nemo (2026-12-11/12)

| Test | Kết quả | Bằng chứng |
|---|---|---|
| Môi trường trước khi tải | Passed | Ổ `/` còn trống 15 GB, RAM 15 GB (đã dừng 2 Gradle daemon của chính lần build trước), RTX 4070 không dùng, Docker 29 |
| Engine chạy cục bộ | Passed | `voicevox/voicevox_engine:cpu-latest` 0.26.2 (2,4 GB) và `voicevox/voicevox_nemo_engine:cpu-latest` 0.26.0 (433 MB), chạy lần lượt; `ss` chỉ thấy `127.0.0.1:50021`; không có API key; app không có backend |
| Khảo sát giọng qua API | Passed | VOICEVOX 44 nhân vật / 128 style; Nemo 9 giọng; số đo F0, độ dao động, tốc độ (tools/listening_ai/AUDIO.md §Chọn giọng) |
| Điều khoản từng giọng | Passed (còn 1 câu hỏi pháp lý) | `policy` qua `/speaker_info` + trang chính thức. Loại No.7 (phi thương mại), 青山龍星 và もち子さん (cần xin phép). Nemo: credit "VOICEVOX Nemo", cấm dùng cho học máy. **Chưa rõ:** đóng gói audio vào app có bị coi là phân phối lại không |
| Adapter `VoicevoxTTS` | Passed | 24 test trong test_audio (fake engine): tên sản phẩm trong khóa cache, hệ số tốc độ, semitone, khoảng nghỉ, thử lại khi 503 |
| Audio thật cho 10 bài (2 mỗi dạng, bản nháp b001) | Passed | 10/10 bài, 0 lỗi; 489 giây; 1,69 MB (27,7 kb/s); sinh từ đầu 306 giây, dựng lại từ cache 10 giây; loudness −20,4 đến −22,1 LUFS, peak ≤ −1 dBFS |
| Cách đọc số, ngày, kanji (bộ thử 40 câu) | Passed 38/40 | 十分待って → じゅうぶん (sai ngữ cảnh), nay được báo `READING_CHOSEN`; 二十歳 → にじゅっさい (hợp lệ) |
| Lỗi pipeline tìm thấy và đã sửa | Passed | (1) báo nhầm cách đọc vì cách ghi nguyên âm dài (ジョオズ); (2) mốc chunk luôn ước lượng: nay 47/49 theo mora thật; (3) cảnh báo tốc độ nhầm với từ 1 mora; (4) từ nhiều cách đọc được coi là đạt dù engine có thể chọn sai; (5) **cổng production nhận bài "duyệt" bởi `TEST-ONLY-NOT-REVIEWED`** khi audio không còn là mock: nay phải là người duyệt đã đăng ký và có `canApprove` |
| Gói thử giọng thật trong app | Passed | `qa-b001-nemo-v1.n3lpack` (1,71 MB, `--test-only`): `pack.py verify`, `qa.py metrics` đạt; nhập qua bộ chọn tệp trên emulator; Media3 phát (AudioTrack started, mono, `CONTENT_TYPE_SPEECH`); chế độ máy bay |
| Credit trong app | Passed | Mục "Gói bài nghe" hiện "Nguồn và giấy phép: … Audio: VOICEVOX Nemo"; test `packs_installedPacks_showTheirSourceAndLicense_withTheVoiceCredit`; `feature.listening` 64/64 |
| Gói production | Not Run (bị chặn đúng) | 0 bài APPROVED; lệnh build production bị từ chối |
| Nghe thử bằng tai người (độ tự nhiên, ngữ điệu, phát âm từng giọng) | Not Run | Cần người nghe; phiếu `local-content/listening-audio/b001-nemo-test/listening-sample.md` (6/10 bài, đủ 7 giọng) |
| ASR kiểm độ rõ | Not Run | Cần tải model Whisper (chưa được cho phép) |
