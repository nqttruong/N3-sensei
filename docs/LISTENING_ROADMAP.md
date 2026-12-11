# Nghe (Listening): lộ trình triển khai

Ngày 2026-12-10. Thiết kế ở [LISTENING_ARCHITECTURE.md](LISTENING_ARCHITECTURE.md); khảo sát và quyết định đã chốt ở [APP_AUDIT.md](APP_AUDIT.md) §9.

## 0. Trạng thái (cập nhật 2026-12-11)

**Giai đoạn 1 (M1 + M2) đã xong, kiểm thử hồi quy và commit (`30c56d9`). Giai đoạn 2 (nền tảng dữ liệu Nghe) và 2.2 (mục "Nghe" trong Học, màn chính, fixture debug) đã xong và kiểm thử; chưa commit.** Giai đoạn 5.1 (trình phát Media3 và phiên luyện nghe theo dạng đề), 5.2 (5 dạng đề JLPT N3) và 5.3 (xem lại đáp án, tự ghi nhận khó khăn, tổng kết phiên; Room v23) đã xong và kiểm thử; chưa commit. Chưa gọi AI API.

| Mốc | Trạng thái |
|---|---|
| M1: Gỡ Thi thử JLPT, Sổ lỗi sai, Phân tích JLPT | Xong (giai đoạn 1.1) |
| M2: Gỡ Đồng bộ JLPT AI Review và JLPT AI Review | Xong (giai đoạn 1.2) |
| M3: Dữ liệu Nghe | Phần dữ liệu xong (giai đoạn 2): model, Room v22, repository, importer pack.json, schema JSON. Còn: zip và file audio, gói khởi đầu, mục nhập gói trong Cài đặt |
| M4 trình phát + phiên (giai đoạn 5.1) | Media3 ExoPlayer 1.11.1 sau interface `ListeningAudioPlayer`; state machine phiên `IDLE → PLAYING → ANSWERING → SUBMITTED → REVIEW → COMPLETED`; hai điều kiện Luyện tập / Như đề thi; ghi số lần nghe, tốc độ, lời thoại, thời gian trả lời chỉ ở foreground; resume từ Room và qua process death. Chưa có CHUNK/DICTATION/QUICK_RESPONSE, "Đề mô phỏng", Adaptive Engine |
| M4 (một phần, giai đoạn 2.2) | Đã có mục "Nghe" trong Học, `ListeningHomeScreen` (5 dạng đề, 4 chế độ ghi "Chưa có", tiến độ thật), danh sách bài theo dạng đề (chỉ đọc), trạng thái trống và lỗi, fixture chỉ ở bản debug. Chưa có trình phát và chế độ EXAM |
| M3 gói nghe (giai đoạn 4.2) | Gói `.n3lpack` (zip + manifest có sha256 từng file), script `tools/listening_ai/pack.py` (build/verify, cổng production, kiểm ID ổn định và revision), importer Android `ListeningArchiveImporter` (giải nén an toàn, giới hạn dung lượng, checksum, kiểm audio, đổi thư mục nguyên tử + transaction Room, rollback, dọn thư mục mồ côi), nhập từ tệp (SAF) và gói đi kèm APK, tiến trình/lỗi/trạng thái trống trên màn Nghe. Gói mẫu chỉ ở bản debug (audio mock). Chưa có gói production (chưa có bài APPROVED và giọng thật), chưa có nút xóa gói |
| P2 audio (giai đoạn 4.1) | Pipeline audio `tools/listening_ai/listening_audio` + CLI `audio.py`: interface TTSProvider, adapter mock / VOICEVOX / Open JTalk, gán giọng ổn định, cache theo hash, ghép + timestamp câu/chunk/phương án/câu hỏi, kiểm cách đọc, kiểm chất lượng, Opus/M4A, xuất bài pack. Chưa có giọng nói thật (máy không có engine TTS tiếng Nhật; cần cho phép tải VOICEVOX hoặc dùng TTS trả phí) |
| P2 (một phần, giai đoạn 3.3) | Kiểm định hai lớp `tools/listening_ai/listening_review` + CLI `review.py`: quy tắc, AI reviewer (giải mù rồi phê bình), 5 trạng thái, ledger phê duyệt, lấy mẫu cho người, cổng production. b001: lớp 1 sạch, lớp 2 chưa chạy (chưa có reviewer độc lập), 0 bài APPROVED |
| P1 (một phần, giai đoạn 3.2) | Pipeline sinh bản nháp `tools/listening_ai/listening_gen` + CLI `generate.py`: provider mock / manual / anthropic, retry, timeout, giới hạn sinh lại, resume, batch, log; batch thử b001 gồm 25 bài viết thủ công (chưa duyệt, chưa có audio). Chưa gọi Claude API (chưa được duyệt ngân sách) |
| P1 (một phần, giai đoạn 3.1) | Knowledge Base `tools/listening_ai/`: trích xuất, chuẩn hóa, gộp trùng, kiểm tra; mục biên soạn cho nghe; quyền theo nguồn; cơ chế import nguồn bổ sung; 41 unit test. Chưa có bước sinh bài, chưa gọi Claude API |
| M5 (giai đoạn 6.x), M6 (giai đoạn 7.1–7.3) | Xong, xem 0.12–0.17 |
| M8 QA và hoàn thiện (giai đoạn 7.4) | Phần app xong, xem 0.18; còn ký bản release, `versionCode`, thiết bị thật |
| M0 (chốt TTS, ngân sách, người duyệt), M7 (nội dung thật) | Chưa bắt đầu: chờ quyết định của chủ dự án |

### 0.18. Giai đoạn 7.4: QA toàn module và hoàn thiện MVP (2026-12-11, chưa commit)

- **QA** (chi tiết ở [LISTENING_TEST_REPORT.md](LISTENING_TEST_REPORT.md)):
  - JVM 836/836 (debug và release), Python 143/143 + 11/11, lint 0 lỗi;
  - bộ thiết bị đầy đủ 531 test: 2 lỗi đều do bug thật, đã sửa; các gói Nghe chạy lại đều đạt;
  - đã kiểm tra: nâng cấp thật v21→v28 và v23→v28 giữ nguyên dữ liệu; process death; nhập gói qua bộ chọn tệp; offline; giao diện tối và cỡ chữ 1,5; bảo mật APK/repo.
- **Bug đã sửa:**
  - kế hoạch rỗng bị lưu cả ngày;
  - lý do "cần cải thiện" hiện cho kỹ năng Khá;
  - kế hoạch lặp lại qua nhiều ngày;
  - kỹ năng yếu nhất không được luyện;
  - ô "Luyện nghe cá nhân hóa" ghi "Chưa có";
  - tên chế độ và chủ đề không thống nhất.
- **Tối ưu:** lập kế hoạch 62,5 → 45,3 ms (A/B trên emulator); `opus-speech` (−25 % dung lượng audio, chờ nghe thử giọng thật).
- **Công cụ:** `qa.py` (chỉ số độc lập + phiếu lấy mẫu theo dạng × độ khó × giọng).
- **Tài liệu:** CONTENT_GENERATION_GUIDE, CONTENT_PACK_GUIDE, LISTENING_TEST_REPORT, LISTENING_RELEASE_NOTES.
- **Nội dung: 0/250 bài tập đủ điều kiện phát hành.** Chặn bởi: giọng TTS thật (chờ cho phép VOICEVOX hoặc ngân sách TTS), ngân sách Claude API, người duyệt, bước sinh chunk drill / dictation. Hiện có 25 bản nháp b001, chưa duyệt.

**Việc tiếp theo, theo thứ tự đề xuất:**
1. Chốt giọng TTS và giấy phép (M0).
2. Thêm bước sinh và kiểm định `chunkDrills` / `dictations` vào pipeline (từ chunk câu sẵn có và từ điển cách đọc của KB).
3. Duyệt ngân sách; sinh 25×4 + 50 bài theo lô 25, chạy `qa.py` và lấy mẫu cho người sau mỗi lô.
4. Người duyệt; build gói production `n3-listening-core`; khoảng 30 bài vào APK, phần còn lại phát hành dạng file.
5. Keystore phát hành, `versionCode`, cân nhắc bật R8; chạy lại bộ thiết bị đầy đủ và thử trên thiết bị thật (audio focus, TalkBack).

### 0.17. Kết quả giai đoạn 7.3: Adaptive Listening Recommendation Engine (2026-12-11)

- Chọn bài tiếp theo và lập kế hoạch ngày (Kiểm tra, Trọng tâm, Củng cố, Nội dung mới) cho phiên 5/10/15/20/30 phút.
  - Dựa trên hồ sơ kỹ năng, phân tích lỗi, lịch sử, độ khó, lần ôn gần nhất, chủ đề yêu thích và kho bài.
  - Hoàn toàn offline. Hàm điểm và trọng số nằm trong `RecommendationConfig`; mỗi đề xuất kèm lý do bằng lời dễ hiểu (kiến trúc §13).
- Có exploration cho kỹ năng chưa đủ dữ liệu, tránh lặp bài, và kiểm tra chuyển giao bằng bài mới cùng cấu trúc ngữ pháp.
- Thiếu bài thì chọn bài thay thế và ghi content gap; xuất báo cáo JSON cho pipeline sinh bài.
- Màn Nghe có thẻ "AI đề xuất hôm nay" (chọn thời lượng, chủ đề yêu thích, "Đề xuất lại"). Kế hoạch tự cập nhật sau mỗi bài đã luyện.
- Màn mới "Hồ sơ kỹ năng nghe" có tiến bộ theo tuần.
- Room v28: thêm 1 bảng.
- **Kiểm thử:**
  - JVM: `ListeningRecommenderTest` (16: cold start, kho rỗng, yếu câu dài, yếu phản xạ, dữ liệu thưa, kho nhỏ, tránh lặp, củng cố, chuyển giao có và không có bài cùng cấu trúc, mọi thời lượng, chủ đề yêu thích, chuẩn hóa và cấu hình, mức độ khó, tính tất định, loại trừ bài đã làm), `ListeningPlanServiceTest` (4), `SkillProgressTest`, mapper;
  - instrumented trên emulator: migration 27→28, kế hoạch qua Room thật, thẻ kế hoạch, màn hồ sơ.
- **Giới hạn:**
  - Trọng số là giá trị khởi đầu, chưa hiệu chỉnh.
  - "Tương tự cấu trúc" dựa trên `grammarTags` của gói bài.
  - Thời lượng là ước tính.
  - Gói mẫu hiện chỉ có 15 bài nên gap sẽ xuất hiện nhiều.

### 0.16. Kết quả giai đoạn 7.2: Listening Error Diagnosis Engine (2026-12-11)

- Phân tích nguyên nhân có khả năng gây lỗi nghe, theo 9 giả thuyết, từ:
  - câu trả lời, Chunk, Dictation, Phản xạ tức thời và lý do tự chọn;
  - việc xem lời thoại, tốc độ phát, thời gian đáp, độ khó và skill tag.
- Luật và ngưỡng có tên, giải thích được (kiến trúc §13). Mỗi giả thuyết lưu: trạng thái, bằng chứng ủng hộ và ngược lại, mức tin cậy, số quan sát, bài kiểm tra gợi ý.
- Không nêu giả thuyết từ một câu sai; thiếu dữ liệu thì hiện "Chưa đủ dữ liệu" kèm điều cần thêm.
- Bài kiểm tra giả thuyết là bài mới, tương đương, từ bài khác với bài làm bằng chứng.
- Room v27: thêm 1 bảng cache. Màn "Phân tích nguyên nhân lỗi nghe" mở từ màn Nghe.
- **Kiểm thử:**
  - JVM: `ListeningDiagnosisEngineTest` (23), gồm người học giả lập yếu từ vựng, âm thanh, tốc độ, câu dài, ý chính, ghi nhớ, phản xạ, rút gọn; người học cân bằng; người mới; một câu sai; làm lại; ranh giới trạng thái; bằng chứng cũ; chọn bài kiểm tra. Thêm `ListeningDiagnosisServiceTest` (2) và mapper;
  - instrumented trên emulator: migration 26→27, cache qua Room thật, màn phân tích.
- **Giới hạn:**
  - Ngưỡng và trọng số là giá trị khởi đầu, chưa hiệu chỉnh bằng dữ liệu thật.
  - Gói nội dung chưa có cặp "câu rút gọn – câu chuẩn tương đương", nên phép so sánh rút gọn dùng câu gắn tag và câu không gắn tag.
  - Làm lại cùng câu ở tốc độ chậm không được dùng làm bằng chứng tốc độ, vì người học đã xem đáp án.

### 0.15. Kết quả giai đoạn 7.1: Listening Skill Tracking Engine (2026-12-11)

- Ước lượng 8 kỹ năng nghe từ lịch sử luyện, hoàn toàn offline.
  - Dùng EMA có prior. Điểm quan sát dựng từ kết quả lần đầu, độ khó, trọng số kỹ năng, số lần nghe, tốc độ, lời thoại, gợi ý và thời gian đáp khi có nghĩa.
  - Tách thành tích độc lập với có trợ giúp; làm lại được tính ít hơn.
  - Lưu hồ sơ và diễn biến điểm. Chi tiết ở kiến trúc §13.
- Room v26: thêm 2 bảng cache, không đổi dữ liệu có sẵn.
- Màn Nghe có thẻ "Hồ sơ kỹ năng nghe": hiện mức độ bằng chữ và độ mạnh bằng chứng, không hiện phần trăm.
- **Kiểm thử:**
  - JVM: `SkillTrackingEngineTest` (12: cold start, đúng/sai, độ khó, trợ giúp, điều kiện dễ hơn, nhiều kỹ năng, tốc độ xử lý, làm lại, giá trị biên, band, diễn biến, dựng bằng chứng), `ListeningSkillTrackerTest` (3), mapper;
  - instrumented trên emulator Pixel_8, chế độ máy bay: migration 25→26, cache qua Room thật, thẻ trên màn Nghe.
- **Giới hạn:** các hằng số (prior 0.6, trọng số, mức trừ, ngưỡng band) là giá trị khởi đầu có lý do, chưa hiệu chỉnh bằng dữ liệu người học. Chưa có màn xem diễn biến (dữ liệu đã lưu). Lịch ôn và chọn bài theo kỹ năng thuộc phần còn lại của M6.

### 0.14. Kết quả giai đoạn 6.3: Quick Response Training (2026-12-11)

- Luyện phản xạ 即時応答: ba chế độ (Cơ bản, Tiêu chuẩn, Thử thách), phiên 5/10/20 câu, thời gian đáp đo từ lúc phương án cuối phát xong, tạm dừng/tiếp tục, giải thích ngữ cảnh, phân tích theo độ khó. Tái dùng session engine, audio player và bảng phiên. Không đổi schema Room. Chi tiết ở kiến trúc §12.
- Pack: nhãn tùy chọn `tags.functions`.
- Gói mẫu debug: thêm 10 bài QUICK_RESPONSE (4 bài từ drafts b001, 6 bài viết tay minh họa), audio mock. Tổng 11 câu phủ đủ 9 tình huống, độ khó 2–4. `contentVersion` vẫn là 1.
- **Kiểm thử:**
  - JVM: `QuickResponseTest` (11: chế độ, timer, hết giờ, nghe lại, trả lời sớm, chọn câu, điểm, câu sai nhanh, trung vị theo độ khó), `QuickResponseViewModelTest` (8: lưu điểm và thời gian, hết giờ, tạm dừng/tiếp tục, nghe lại, xác nhận ở chế độ Cơ bản, lưu lỗi rồi thử lại, process death, mở lại phiên), `QuickResponseMockPackTest`, cùng validator và mapper;
  - Python: `test_response_functions`;
  - instrumented trên emulator Pixel_8, chế độ máy bay: phiên phản xạ không làm mất phiên đề thi, lưu câu hết giờ, `QuickResponseScreensTest` (9).
- **Giới hạn:** ngưỡng thời gian (giới hạn Thử thách, 1,5 giây, 3 giây) là giá trị khởi đầu, chưa hiệu chỉnh bằng dữ liệu người học. Pipeline nội dung chưa sinh `tags.functions`.

### 0.13. Kết quả giai đoạn 6.2: Dictation (2026-12-11)

- Nghe chép chính tả chấm offline: chuẩn hóa văn bản, căn chỉnh ký tự trên các cách viết đã kiểm định, phân loại lỗi có bằng chứng (không đủ thì UNKNOWN), tách lỗi nghe và lỗi viết, lưu điểm và bằng chứng. Room v25 (chỉ thêm). Chi tiết ở kiến trúc §12 và §16.
- Gói mẫu debug có thêm 5 câu (2 câu có câu tương tự); docs sample có 2 câu.
- **Kiểm thử:**
  - JVM: `DictationCheckerTest` (14: kanji, kana, dấu câu, độ rộng, từ đồng âm, cách viết tương đương, trợ từ, âm, rút gọn, dạng chia, lỗi sát nhau), `DictationFlowTest` (7), `DictationViewModelTest` (7), `DictationMockPackTest`, cùng parser, validator, mapper, schema;
  - Python: `test_dictation_rules`;
  - instrumented trên emulator Pixel_8, chế độ máy bay: migration 24→25, lưu qua repository thật (không trùng), `DictationScreensTest` (9).
- **Giới hạn:** không có từ điển nên kana của từ chưa có reading kiểm định chỉ được báo "chưa xác nhận"; dạng chia chỉ nhận khi có gốc kanji/katakana; nhầm âm chỉ nhận các khác biệt đục/trong, kana nhỏ, っ, trường âm. Pipeline nội dung chưa sinh `dictations`.

### 0.12. Kết quả giai đoạn 6.1: Chunk Listening (2026-12-11)

- Bài luyện 5 bước, dữ liệu drill trong gói nội dung, lưu từng phần thành attempt mode CHUNK, quy tắc chỉ tính câu mới gặp lần đầu, tích hợp màn Nghe. Room v24 (chỉ thêm cột). Chi tiết ở kiến trúc §12 và §16.
- Gói mẫu debug (`sample-listening-mock-v1.n3lpack`, vẫn content version 1) có thêm 2 drill; cụm của 2 câu được chia lại với mốc ước lượng theo mora như pipeline. Nội dung mẫu chưa duyệt, audio mock.
- **Kiểm thử:**
  - JVM: `ChunkMappingTest` (10), `ChunkDrillMachineTest` (9), `ChunkListeningRecordsTest` (7), `ChunkDrillViewModelTest` (9), cùng các test parser, validator, mapper, schema;
  - Python: `test_pack_schema.py` thêm luật drill;
  - instrumented trên emulator Pixel_8, chế độ máy bay: migration 23→24, lưu drill và attempt CHUNK qua repository thật, `ChunkListeningScreensTest` (10 test giao diện), các test Nghe cũ.
- **Chưa làm:** nghe thử bằng tai với giọng thật; drill cho nội dung production (pipeline cần sinh `chunkDrills`); Adaptive Engine dùng `ChunkListeningEvidence`.

### 0.11. Kết quả giai đoạn 5.3: xem lại đáp án và tổng kết phiên (2026-12-11)

- Màn xem lại (trong phiên và từ tổng kết), tự ghi nhận khó khăn, tổng kết phiên, migration v22→v23 chỉ thêm. Chi tiết ở kiến trúc §12 và §16.
- **Kiểm thử:**
  - JVM: `ListeningReviewTest` (tra từ điển sẵn có, lưu "Từ của tôi" kể cả trùng và lỗi, lưu/tải lại/lỗi self-report, tổng kết phiên thường và rỗng, VM tổng kết, VM xem lại: nghe toàn bài/từng câu/luyện cụm/tốc độ, bài đã đổi, không tìm thấy; trong phiên: thời gian foreground được lưu, kết thúc kèm id phiên), test đồng hồ `activeMs` trong `ListeningSessionMachineTest`;
  - Room trên emulator: migration 22→23, lưu `active_ms` và self-report qua repository thật;
  - Compose: `ListeningReviewScreensTest` (màn xem lại đủ các phần, không tìm thấy, tổng kết);
  - Media3 thật: hàng đợi clip + khoảng lặng phát đúng thứ tự tới hết, bắt đầu giữa hàng đợi.
  - Toàn bộ unit test debug + release, assembleDebug/Release, lintDebug, `compileDebugAndroidTestKotlin`: đạt. Instrumented các lớp Nghe trên emulator Pixel_8, chế độ máy bay: 52/52 đạt.
- **Chưa làm:** nghe thử bằng tai với giọng thật; dùng self-report cho Adaptive Engine (chưa có engine).

### 0.10. Kết quả giai đoạn 5.2: 5 dạng đề JLPT N3 (2026-12-11)

- Cấu hình theo dạng (`ListeningTypeSpec`), hàng đợi theo dạng (`ListeningPlaybackPlan`), kiểm bài (`ListeningLessonCheck`), thiết lập phiên (độ khó, chủ đề, số câu), chung một ViewModel và một màn hình. Chi tiết ở kiến trúc §12.
- **Kiểm thử:** `ListeningTypeSpecTest` (mỗi dạng: một bài hợp lệ đúng thứ tự phát, một bài lỗi; lọc thiết lập), `ListeningSessionViewModelTest` cập nhật; Compose `everyType_…` (mỗi dạng: hướng dẫn, phương án đúng số lượng, không lộ chữ/transcript khi thi, bài lỗi có nút bỏ qua); thiết lập phiên trên danh sách bài.

### 0.9. Kết quả giai đoạn 5.1: trình phát và phiên luyện nghe (2026-12-11)

- **Trình phát:** `domain/listening/player/ListeningAudioPlayer` và `app/audio/Media3ListeningAudioPlayer`, chi tiết ở kiến trúc §8. Hỗ trợ play / pause / replay, seek, tiến độ, thời lượng, 5 tốc độ, phát cả bài, từng câu, từng cụm (clip theo timestamp), hàng đợi, audio focus, tháo tai nghe, lỗi và thử lại, release.
- **Phiên:** `domain/listening/session/ListeningSessionMachine`, `feature/listening/ListeningSessionViewModel` và `ListeningSessionScreen`, chi tiết ở kiến trúc §12.
  - Route `ListeningSessionRoute(type, lessonId, conditions, resume)`;
  - danh sách bài có nút "Luyện tập" và "Như đề thi" (cho từng bài và cho cả dạng);
  - màn Nghe có thẻ "Tiếp tục" cho phiên đang dở.
- **Kiểm thử:**
  - JVM: `ListeningSessionMachineTest` (15 test), `ListeningSessionViewModelTest` (11 test, player giả: background không tính giờ, release khi clear, process death khi đang nghe / đang trả lời / sau khi nộp, resume, slot UNAVAILABLE);
  - toàn bộ unit test debug + release, assembleDebug / assembleRelease, lintDebug: đạt;
  - instrumented trên emulator Pixel_8 (API 36), **bật chế độ máy bay**: 41/41 đạt. Trong đó `Media3ListeningAudioPlayerTest` dùng Media3 thật với gói mẫu debug: thời lượng, phát, tốc độ, seek, clip câu tới hết, file thiếu báo lỗi rồi phục hồi, release; cùng 3 test Compose mới cho màn session (luyện tập, như đề thi, lỗi / gián đoạn / hoàn thành).
- **Chưa làm:**
  - chưa nghe thử bằng tai trên máy thật (gói mẫu dùng audio mock);
  - chưa kiểm tay luồng tháo tai nghe / cuộc gọi trên thiết bị (chỉ đi qua cấu hình Media3 và hiển thị lý do);
  - CHUNK, DICTATION, QUICK_RESPONSE, "Đề mô phỏng", Adaptive Engine, màn kết quả chi tiết.

### 0.8. Kết quả giai đoạn 4.2: gói nội dung nghe (2026-12-10)

- **Python:** 133/133 test (`test_pack.py` mới 7 test): gói production từ chối audio mock và bài chưa duyệt; zip tái tạo đúng từng byte; manifest liệt kê đủ file; gói thử không tự nhận đã duyệt; verify bắt được file bị sửa, thừa, thiếu; cập nhật kiểm `contentVersion`, ID bài và câu hỏi ổn định, revision.
- **JVM:** `ListeningArchiveImporterTest` 19 test:
  - gói hợp lệ kèm tiến trình; gói thử bị bản release từ chối; gói production bắt buộc APPROVED;
  - 7 kiểu path traversal, không file nào ra ngoài vùng lưu trữ; 6 kiểu file không được phép;
  - zip bomb (giới hạn theo file, tổng, số entry); không phải zip; thiếu hoặc sai manifest;
  - checksum sai (so với manifest, và so với pack.json khi manifest đã được tính lại); thiếu, thừa, sai kích thước file; audio không phát được dù checksum khớp;
  - schema không tương thích (archiveVersion, packFormatVersion, formatVersion trong pack.json, manifest lệch pack.json);
  - import trùng (UP_TO_DATE, không ghi); cài lại có chủ ý; cập nhật v2 xóa file cũ; về version cũ bị từ chối; DB lỗi thì rollback và giữ file version cũ;
  - dọn staging và thư mục mồ côi; thời lượng Opus; schema manifest khớp hằng số Kotlin.
  - `ListeningViewModelsTest` thêm 1 test luồng nhập gói. Toàn bộ `testDebugUnitTest` và `testReleaseUnitTest` xanh.
- **Thiết bị** (emulator Pixel_8 API 36, **chế độ máy bay, đã xác nhận không có mạng**): 38/38 test instrumented Nghe xanh, trong đó `ListeningArchiveInstallTest` 5 test:
  - gói đi kèm cài được; MediaExtractor mở cả 5 file, nhận đúng track `audio/opus`, đúng thời lượng;
  - cài trùng không tạo dòng trùng;
  - cập nhật v2 giữ 2 lượt trả lời cũ, ID bài và câu hỏi không đổi;
  - gói hỏng (checksum) không đổi gì;
  - cấu hình release từ chối gói thử.
  - `ListeningScreensTest` thêm 4 test cho phần gói (nút, tiến trình, lỗi, đã có).
- **Thử tay offline** trên app debug: cài gói đi kèm qua giao diện cho 5 bài, mỗi dạng một bài. Nhập gói b001 (25 bài) từ Download qua trình chọn tệp thì bị từ chối đúng (`ID_OF_ANOTHER_PACK`, vì 5 bài trùng ID với gói mẫu); màn hình hiện lỗi và dữ liệu cũ giữ nguyên.
- **Chưa làm:** gói production (cần bài APPROVED và giọng thật), nút xóa gói trong Cài đặt. Trình phát: xong ở giai đoạn 5.1.

### 0.7. Kết quả giai đoạn 4.1: pipeline audio (2026-12-10)

- **Unit test:** `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests` đạt 126/126 (22 test audio mới):
  - DSP (trim, chuẩn hóa, limiter, snap điểm cắt);
  - cách đọc số + từ đếm, rủi ro, đối chiếu với reading và kana engine;
  - gán giọng ổn định / khác nhau / theo giới tính;
  - cache key và cache hit;
  - adapter VOICEVOX với engine HTTP giả (tham số query, mora → timestamp, kana), engine không chạy;
  - ghép 5 dạng đề bằng mock thành Opus thật qua ffmpeg: pack hợp lệ schema, range trong thời lượng và đúng thứ tự, chunk nằm trong câu, peak ≤ −1 dBFS, giọng phương án;
  - M4A + cache khi build lại; nội dung đổi sau duyệt bị từ chối; reading sai bị báo; engine clipping bị khử; khoảng lặng trong câu bị báo; ASR giả lệch bị báo; CLI chỉ nhận bản xuất APPROVED.
- **Chạy thử 25 bài b001** (bản xuất APPROVED giả trong thư mục tạm, chỉ để thử pipeline): 25/25 có audio, 0 lỗi, pack 0 lỗi schema, loudness −22…−21 LUFS, peak ≤ −14 dBFS, 5,3 MB. 46 mục REVIEW `READING_UNCONFIRMED` (số, ngày, tên riêng chưa có reading và mock không trả kana).
- **Chưa làm:** giọng nói thật (chưa có engine), ASR thật, phát audio trong app (Media3).

### 0.6. Kết quả giai đoạn 3.3: kiểm định nội dung (2026-12-10)

- **Unit test:** `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests` đạt 104/104 (29 test mới; chạy riêng từng file cũng đạt):
  - lớp 1 với từng trường hợp cố ý sai (schema, ID trùng, dạng đề, độ khó, số phương án, đáp án, speaker, transcript, chunk, trích dẫn, 6 kiểu đường dẫn không an toàn, trùng / gần trùng / trùng với kho đã duyệt, metadata mâu thuẫn, bản dịch);
  - độ giống nội dung;
  - prompt giải mù không lộ đáp án;
  - thứ tự hai pha, ghi nhận cùng họ model;
  - Claude reviewer với client giả (hai request, không có lịch sử chung);
  - bảng quyết định, trạng thái và ledger;
  - lấy mẫu; vòng duyệt đầy đủ; mẫu hỏng thì chuyển phần còn lại sang duyệt toàn bộ; nội dung đổi sau khi duyệt;
  - CLI;
  - end-to-end sinh (mock) → kiểm định → lấy mẫu → ký → xuất. Test này cũng cho thấy lớp 1 bắt được các bài trùng do mock sinh ra.
- **b001 thật:** lớp 1 có 0 ERROR, 0 REVIEW. Lớp 2 chưa chạy, nên 25/25 bài ở NEEDS_REVIEW và 0 bài APPROVED. Đã xuất prompt giải mù.
- **Batch cố ý sai qua CLI:** 6/8 bài REJECTED với đúng mã lỗi, 2 bài NEEDS_REVIEW.
- **Chưa chạy:** AI reviewer thật (cần API key và ngân sách, hoặc một phiên reviewer độc lập); duyệt bởi người có năng lực tiếng Nhật.

### 0.5. Kết quả giai đoạn 3.2: pipeline sinh nội dung (2026-12-10)

- **Unit test:** `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests` đạt 75/75 (41 test KB, 34 test pipeline). Các test pipeline gồm:
  - schema và schema gửi API;
  - planner có seed;
  - prompt cho 5 dạng;
  - các quy tắc chất lượng;
  - sinh lại khi nội dung không đạt, retry khi lỗi tạm thời, resume;
  - provider manual;
  - chặn gọi API trả phí và kiểm quyền file secret;
  - provider Claude với client giả;
  - batch b001: tái tạo được từ seed, đạt kiểm tra, chuyển được thành gói giai đoạn 2, vị trí đáp án cân bằng, không nằm trong app.
- **Batch b001:** 25 bài (5 bài mỗi dạng) do Claude Code viết thủ công rồi nhập qua provider `manual`.
  - 25/25 đạt;
  - `packcheck`: 0 lỗi theo schema gói nghe;
  - 4 cảnh báo có chủ đích (mẫu ngữ pháp mục tiêu không dùng vì sẽ thành câu gượng).
- **Không chạy:**
  - Claude API (không có key, và chưa được duyệt ngân sách);
  - sinh audio;
  - duyệt bởi người;
  - nhập vào app.

### 0.4. Kết quả giai đoạn 3.1: Knowledge Base (2026-12-10)

- `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests`: 41/41 đạt. Test build chạy trên dữ liệu thật của repository và kiểm SHA-256 của các gói nội dung không đổi; hai lần build cho ra cùng byte.
- `python3 tools/listening_ai/build_kb.py`: 10.358 bản ghi (gộp 1.355 bản trùng), 0 lỗi, 1 cảnh báo (một cách đọc có chữ số trong bộ thẻ N2; dữ liệu nguồn không bị sửa).
- **Còn thiếu:**
  - từ vựng và ngữ pháp N5/N4;
  - từ vựng N3 có quyền dùng để sinh bài mới khoảng 1.239 từ; danh sách Mimikara N3 chưa có giấy phép nên mặc định không dùng;
  - trọng âm, tần suất văn nói, corpus hội thoại có audio.
  Chi tiết ở `tools/listening_ai/README.md`.
- Không có thay đổi nào trong app Android ở giai đoạn này.

### 0.3. Kết quả kiểm thử giai đoạn 2.2 (2026-12-10)

Chạy trên máy dev và `emulator-5554` (AVD Pixel_8, Android 16, headless). Chưa chạy trên điện thoại thật.

**Đã chạy và đạt:**
- `compileDebugKotlin`, `compileReleaseKotlin`, `assembleDebug`: build thành công. Assets đã merge của bản release không có `listening-dev-fixture`; bản debug có.
- `testDebugUnitTest`: 606/606 (599 + 7 mới trong `ListeningViewModelsTest`: đếm bài theo dạng, cờ bài chưa duyệt, lỗi rồi Thử lại hồi phục, gói mới làm mới màn hình, nạp fixture thành công hoặc thất bại, danh sách bài trống / dạng lạ / lỗi, định dạng thời lượng). `AppScreenTest` đã thêm 2 route mới. `ArchitectureRulesTest` đạt: feature Nghe không chạm data hay navigation.
- `lintDebug`: 0 lỗi; vẫn chỉ có cảnh báo phiên bản dependency có từ trước.
- `connectedDebugAndroidTest`: 455 test, 0 lỗi, 3 bỏ qua (cùng 3 test như trước). Mới hoặc sửa:
  - `ListeningScreensTest` (10): đủ 5 dạng đề; dạng có bài mở được, dạng không có bài bị vô hiệu; 4 chế độ hiện "Chưa có" và **không có hành động click**; tiến độ chỉ hiện số liệu thật; trạng thái trống; nút fixture chỉ có khi được truyền vào (bản debug) và báo lỗi khi nạp hỏng; banner chưa kiểm duyệt; trạng thái lỗi có Thử lại; **dark mode**; không nhắc tới 3 chức năng đã gỡ; danh sách bài chỉ đọc; trống, dạng lạ và lỗi của danh sách (dark mode);
  - `ListeningNavigationEndToEndTest` (2), trên `MainActivity` thật: Học → Nghe → trạng thái trống → nạp fixture (5 bài) → 課題理解 → danh sách; **`recreate()` giữ nguyên màn hình và dữ liệu**; **Back** hệ thống: danh sách → Nghe → Học; **nút Up**: danh sách → Nghe; duyệt không ghi dữ liệu người học. Ở cấp N2, mục Nghe bị làm mờ;
  - `LearnHubScreenTest`: hub Học có thêm "Nghe", mở đúng đích, 3 mục đã gỡ vẫn không có.
- **Xem screenshot trên emulator** (cài bản debug, thao tác bằng uiautomator): hub Học có "Nghe" ở cuối, cùng kiểu với các mục khác; màn Nghe trống, sau khi nạp fixture, phần dưới và danh sách bài, ở cả sáng và tối. Đổi sáng/tối khi đang mở (activity được tạo lại) không mất màn hình. Không thấy lỗi bố cục.

**Thất bại:** không có test nào. Sự cố môi trường: emulator thiếu dung lượng khi `installDebug` (còn khoảng 340 MB). Đã tạm hạ ngưỡng dung lượng dự phòng của emulator để cài, rồi xóa ngay hai giá trị đó (đã kiểm còn 0 dòng).

**Chưa chạy:** điện thoại thật; khôi phục sau khi process bị hệ thống kill (chỉ kiểm `recreate()`; các route chỉ mang tham số kiểu chuỗi nên Navigation tự khôi phục được, nhưng chưa thử thật).

### 0.2. Kết quả kiểm thử giai đoạn 2 (2026-12-10)

Chạy trên máy dev và `emulator-5554` (AVD Pixel_8, Android 16, headless). Chưa chạy trên điện thoại thật.

**Đã chạy và đạt:**
- `compileDebugKotlin`, `assembleDebug`, `compileDebugAndroidTestKotlin`: build thành công.
- `testDebugUnitTest`: 599/599 (570 cũ + 29 mới):
  - `ListeningModelsTest` (9): bảng 5 dạng đề, tên 8 kỹ năng, trợ giúp và điều kiện nghe, phân loại lần đầu / sau trợ giúp / làm lại, phiên, hồ sơ năng lực, `contentHash` ổn định và đổi theo nội dung;
  - `ListeningPackValidatorTest` (9): gói hợp lệ đủ 5 dạng; ID, cấp, số và cách trình bày phương án, đáp án, mốc audio, đường dẫn và checksum, người nói, tag, duyệt, xung đột với gói đã cài;
  - `ListeningPackSchemaContractTest` (6): enum, hằng số định dạng và bảng quy tắc dạng đề trong schema khớp Kotlin; gói mẫu parse và validate được; parser chặt như schema;
  - `ListeningMappersTest` (5): mọi bài, attempt, phiên, lịch ôn, kỹ năng đi qua entity rồi quay về không mất gì;
  - `ArchitectureRulesTest`: domain Listening thuần Kotlin, data không phụ thuộc UI.
- `python3 tools/content/listening/test_pack_schema.py`: 8/8 (gói mẫu hợp lệ; hằng số Python khớp schema; field lạ, enum lạ, thiếu field, sai `formatVersion`, đường dẫn và checksum sai bị từ chối; quy tắc dạng đề).
- `lintDebug`: 0 lỗi; chỉ còn cảnh báo phiên bản dependency có từ trước.
- `connectedDebugAndroidTest`: 443 test, 0 lỗi, 3 bỏ qua (cùng 3 test như giai đoạn 1: `MlKitTranslationDeviceTest` ×2, `ContrastScreenshotTour`). 17 test mới:
  - `ListeningMigrationTest` (3): v21 với dữ liệu ở cả 65 bảng → v22, SHA-256 từng bảng cũ giống hệt, 12 bảng mới rỗng, khóa ngoại và `integrity_check` đạt; chuỗi 16 → 22 giữ dữ liệu v16; DB đã migrate mở bằng Room, nhập gói mẫu và ghi attempt mà dữ liệu cũ không đổi;
  - `ListeningRepositoryTest` (14): nhập và đọc lại từng bài đúng như parse; lọc theo dạng, độ khó, kỹ năng, tag; cùng version / cũ hơn không cài lại trừ khi xác nhận; gói lỗi không ghi gì và giữ nội dung cũ; bản release từ chối bài chưa duyệt; ID thuộc gói khác bị từ chối; **nhập lại bản mới giữ mọi dòng người học, kể cả của bài bị gỡ khỏi gói**; slot của bài đã đổi hoặc bị gỡ chuyển UNAVAILABLE; xóa gói giữ tiến độ; attempt đánh số theo câu hỏi, chống trùng `request_id`, giữ đủ chi tiết; tổng hợp tách lần đầu / sau trợ giúp / làm lại / điều kiện như đề thật; slot chỉ trả lời được một lần trong cùng transaction; phiên mới bỏ phiên đang mở; lịch ôn đến hạn và hồ sơ năng lực.

**Thất bại:** không có.

**Chưa chạy / chưa có:**
- Nhận zip, kiểm file audio thật, gói khởi đầu, giao diện: chưa xây (ngoài phạm vi giai đoạn 2).
- Test hiệu năng planner trên 2.000 bài / 20.000 attempt: chưa làm (M8).
- Điện thoại thật: không làm (chỉ test trên emulator).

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

### M3: Dữ liệu Nghe — 🟡 Phần dữ liệu xong (giai đoạn 2, 2026-12-10)

**Đã làm ở giai đoạn 2** (chi tiết ở ARCHITECTURE §4–§6, §11, §16):
- domain model nội dung và người học, 5 dạng đề, 8 kỹ năng, trạng thái kiểm định, `ListeningContentHash`, `ListeningPackValidator`;
- Room v22: 12 bảng `listening_*`, `ListeningDao`, `MIGRATION_21_22` (chỉ thêm), `22.json`;
- `ListeningContentRepository`, `ListeningProgressRepository`, `ListeningPackInstaller` và bản cài đặt Room, khai báo trong `AppContainer`;
- `ListeningPackParser` + `ListeningPackImporter` cho pack.json (chưa nhận zip, chưa kiểm file audio);
- schema JSON có version `docs/listening/listening-pack.schema.json`, gói mẫu, và `tools/content/listening/pack_schema.py` cho phía Python.

**Còn lại của M3** (chưa làm):

- `ListeningAudioStore`: nhận zip (an toàn zip-slip, zip bomb, giới hạn dung lượng), kiểm sha256 từng file audio/ảnh, đổi thư mục, dọn thư mục mồ côi.
- Cài gói khởi đầu lúc khởi động, cùng lượt với gói nội dung; bỏ qua nếu checksum không đổi.
- Cài đặt → Nội dung:
  - "Nhập gói nghe (.zip)" qua SAF, có màn xem trước;
  - danh sách gói nghe kèm dung lượng;
  - xóa gói.
- **Gói fixture** `listening-fixture` (test-only, 5 bài, mỗi dạng 1 bài, audio ngắn tổng hợp sẵn) đặt trong `androidTest/assets`, **không** vào `app/src/main`.
- **Test còn thiếu:** zip-slip, zip bomb, checksum file sai, importer tất cả-hoặc-không ở mức thư mục, dọn thư mục mồ côi. *(Đã có: `ListeningMigrationTest`; validator ID, mốc thời gian, cấp độ, dạng đề; importer tất cả-hoặc-không ở mức Room; cập nhật và xóa gói giữ tiến độ.)*
- **Xong khi:** gói fixture (zip có audio) nhập được trên emulator; không có UI Nghe nào hiện ra.

### M4: Trình phát và chế độ EXAM — 🟡 Trình phát và phiên theo dạng đề xong (giai đoạn 5.1, 2026-12-11)
- `domain/listening/AudioPlayer` + `app/audio/Media3AudioPlayer`. Thêm dependency `media3-exoplayer` và `androidResources.noCompress += "opus"`.
- `ListeningHomeScreen` (mục 聴 ở hub Học, làm mờ ở N2), `ListeningPracticeScreen` chế độ EXAM cho 5 dạng (PRINTED và SPOKEN), `ListeningResultScreen`, `ListeningItemReviewScreen` (script, furigana, dịch, đoạn bằng chứng).
- Phiên: `listening_sessions` + slot đóng băng; ghi attempt idempotent; resume; slot UNAVAILABLE khi hash lệch.
- Tùy chọn: "như đề thật" (nghe 1 lần) và "Đề mô phỏng" (28 câu, trọng số 6/6/3/4/9).
- **Test:**
  - ViewModel (JVM, fake `AudioPlayer`);
  - Compose UI đi hết một phiên mỗi dạng với gói fixture;
  - kill process rồi resume;
  - `Media3AudioPlayer` instrumented (clip ≤ 50 ms, tốc độ, `ON_STOP`).

### M5: Chunk Listening, Dictation, Quick Response — ✅ xong (giai đoạn 6.1, 6.2, 6.3, 2026-12-11)
- Các chế độ CHUNK, DICTATION, QUICK_RESPONSE trong cùng `ListeningPracticeViewModel` (state machine).
- `DictationScorer` và `DictationInput` (IME tiếng Nhật của máy; hiện diff).
- `ResponseTimer` cho Quick Response; ghi `response_ms`.
- **Test:**
  - `DictationScorer` (bảng ca: kana/kanji, NFKC, katakana/hiragana, `ー`, dấu câu, câu rỗng);
  - timer;
  - UI mỗi chế độ.

### M6: Adaptive Engine, lịch ôn, Insights — 🟡 Skill Tracking (7.1), Error Diagnosis (7.2), Recommendation và kế hoạch ngày (7.3) xong (2026-12-11)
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
