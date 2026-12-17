# Listening Redesign: báo cáo UI QA

Ngày kiểm: 16/12/2026 (UI QA), 17/12/2026 (regression cuối, mục 9). Phạm vi: 12 nhóm màn của spec §4 (`LISTENING_UI_DESIGN_SPEC.md`), theo lộ trình `LISTENING_UI_ROADMAP.md` (GĐ 9).
Mã được kiểm: `main` tại `1ea2690` cùng phần Tiến độ/Lịch sử (GĐ 8) chưa commit, và các sửa trong báo cáo này.

## 1. Cách kiểm

| Hạng mục | Công cụ |
|---|---|
| Đi qua app thật, đủ 12 nhóm | `ListeningUiQaDeviceTest` (mới): mở app thật, cài gói bài đi kèm bản debug, đi qua mọi nhóm màn và bấm các nút thật. Mỗi ảnh chụp kèm một lượt kiểm: mọi nút bấm được phải có nhãn đọc được và vùng chạm ≥ 48 dp. Lỗi được ghi vào `problems.txt` và test đỏ |
| Trạng thái tải / trống / lỗi | `ListeningStatesQaScreenshotTest` (mới): 13 trạng thái dựng từ UI state thật, kiểm thông báo/nút, chụp cả Light và Dark |
| Thiết bị | Emulator Pixel_8 (`emulator-5554`), Android 35, chế độ máy bay (không gọi mạng) |
| Biến thể | Light 1.0 · Dark 1.0 · Light cỡ chữ 1.3 · Light cỡ chữ 2.0 (cùng 411 dp) · màn nhỏ 360×640 dp (720×1280, 320 dpi). Mỗi biến thể được trả lại cài đặt gốc ngay sau khi chạy (night mode no, font 1.0, wm size/density reset) |
| Hồi quy | Toàn bộ test device của gói `feature.listening`, 887 unit test, lint |
| Quét tĩnh | `onClick = {}` rỗng, chuỗi cứng, màu cứng, chữ "mock/fake" trong mã production |

Ảnh chụp (204 ảnh) lưu ngoài Git ở `local-content/qa/listening-ui-2026-12-16/`:
- `qa-ui/<theme>-<font>-<width>dp/`: luồng app thật, tên ảnh theo nhóm (`01a-home-overview.png` … `12a-empty-no-lessons.png`).
- `qa-states/`: trạng thái tải/trống/lỗi, mỗi trạng thái có `-light` và `-dark`.
- `sheets/`: ảnh ghép để xem nhanh mỗi biến thể.

## 2. Kết quả theo nhóm màn

✅ = đạt ở cả 5 biến thể. Cột "Tương tác" liệt kê những gì test đã bấm thật trên app.

| # | Nhóm | Ảnh | Tương tác đã kiểm | Kết quả |
|---|---|---|---|---|
| 1 | Home Overview | 01a, 01b | mở Luyện nghe, chuyển tab, cuộn danh sách dạng đề | ✅ |
| 2 | Library | 02a–02c | tìm kiếm (bàn phím mở), từ khóa không khớp → "Không có bài phù hợp" + "Đặt lại bộ lọc", xóa tìm, lọc theo dạng ポイント理解 | ✅ |
| 3 | Session Setup | 03a, 03b | mở từ thư viện, chọn chế độ/độ khó/số câu/tốc độ, bắt đầu | ✅ |
| 4 | JLPT Practice | 04a–04c | Phát/Tạm dừng, trạng thái "Đang tải → Đang phát", tiến trình, menu tốc độ 0.75–1.25x, "Trả lời ngay", chọn đáp án, câu tiếp theo đến hết phiên | ✅ |
| 5 | Chunk | 05a–05c | mở danh sách, mở bài, phát từng cụm, tự đánh giá "Hiểu rồi / Chưa chắc", công tắc hiện chữ / nghĩa | ✅ (sau sửa F1) |
| 6 | Dictation | 06a–06e | mở bài, phát, gõ tiếng Nhật (bàn phím không che nút "Kiểm tra"), chấm, kết quả có tô màu kèm chữ, hộp thoại rời màn | ✅ |
| 7 | Quick Response | 07a–07e | mở, bắt đầu, bấm Phát (chuỗi câu nói → phương án), chọn câu đáp, Trả lời, kết quả + ngữ cảnh + nghe lại từng câu/phương án | ✅ |
| 8 | Answer Review | 08a–08d | sau khi trả lời trong phiên, bật lời thoại, bật bản dịch, phát từng câu thoại (u0), mở màn xem lại riêng từ tổng kết | ✅ (sau sửa F1, F3) |
| 9 | Session Summary | 09a, 09b | hoàn thành phiên, danh sách từng câu, mở lại một câu, "Về tổng quan" | ✅ |
| 10 | Progress | 10a–10c | tab Tiến độ, chọn kỳ 7 ngày / 30 ngày / Tất cả, biểu đồ thời gian luyện, hồ sơ kỹ năng, gợi ý | ✅ |
| 11 | History | 11a | mở Lịch sử, mở một phiên → Tổng kết → Back ×2 về tab Tiến độ | ✅ |
| 12 | Loading/Empty/Error | 12a + `qa-states/` | xem mục 3 | ✅ (sau sửa F2) |

Lưu ý: sau khi đổi trạng thái tải sang skeleton (F2), các ảnh `05a`, `06a`, `07a` của lần chạy cuối vẫn chụp được lúc đang tải. Đó là thời điểm chụp, không phải lỗi; các ảnh kế tiếp của cùng nhóm cho thấy nội dung.

### Các điểm đã soát trên ảnh

- **Light / Dark:** mọi màn dùng token theme hiện tại, không thấy màu cứng. Ở Dark, thẻ đúng/sai, Tag, biểu đồ và skeleton vẫn đủ tương phản khi nhìn.
- **Chữ tiếng Nhật:** không bị cắt ở 1.0 / 1.3 / 2.0 / 360 dp. Tiêu đề bài, câu hỏi, phương án, lời thoại và kết quả chính tả đều xuống dòng thay vì cắt.
- **Cỡ chữ 2.0:**
  - tab "Tổng quan" xuống hai dòng, hai tab còn lại một dòng;
  - nút "Về tổng quan / Tiếp tục luyện" xuống hai dòng;
  - không có chữ bị che.
- **Bàn phím:** ở Library và Dictation, nội dung được đẩy lên trên bàn phím; nút "Kiểm tra" vẫn bấm được.
- **System bar / inset:** thanh trạng thái và thanh điều hướng cử chỉ không che nội dung. Thanh hành động cố định nằm trên inset.
- **Màn nhỏ 360 dp:** hàng chip lọc cuộn ngang (chip cuối bị cắt mép để báo còn chip). Ở Quick, phương án nằm sát thanh "Trả lời" và cần cuộn một chút; vẫn dùng được.
- **Menu/hộp thoại:** menu tốc độ và hộp thoại rời Dictation hiển thị đúng ở mọi biến thể.
- **Dữ liệu giả:**
  - không có mock data, tiến độ giả, waveform giả hay nút chết trong production;
  - thanh tiến trình chạy theo vị trí phát thật;
  - nhãn "dữ liệu mẫu / chưa kiểm duyệt" chỉ hiện với gói mẫu của bản debug.
- **Không có số liệu bịa:** khi chưa đủ dữ liệu, Tiến độ hiện "Chưa có lượt luyện nghe nào…", hồ sơ kỹ năng hiện "Chưa đủ dữ liệu". Không hiện 0% hay xác suất.

## 3. Trạng thái tải / trống / lỗi (`qa-states/`)

| Ảnh | Trạng thái | Trình bày |
|---|---|---|
| 01 | Home đang tải | skeleton (trước đây: spinner trên màn trống) |
| 02 | Phiên đang tải | skeleton (trước đây: spinner) |
| 03 | Lịch sử đang tải | skeleton |
| 04 | Chưa có bài | "Chưa có bài nghe" + nhập gói; thẻ luyện kỹ năng hiện khóa kèm lý do |
| 05 | Lỗi đọc dữ liệu | "Không đọc được dữ liệu bài nghe." + "Thử lại" |
| 06 | Phiên không có bài | thông báo + "Quay lại" |
| 07 | Phiên không còn | thông báo + "Quay lại" |
| 08 | Thiếu tệp audio | thẻ "Bài này thiếu nội dung, không luyện được" + lý do + "Bỏ qua bài này" / "Quay lại" |
| 09 | Lỗi phát audio | nhãn "Lỗi audio", mã lỗi, "Thử lại" + "Bỏ qua bài này"; không còn nút Phát vô dụng |
| 10 | Chưa đủ dữ liệu thống kê | chữ giải thích thay cho số; biểu đồ báo "Chưa có thời gian luyện để vẽ biểu đồ" |
| 11 | Lịch sử trống | "Chưa có lịch sử" + giải thích |
| 12 | Tổng kết không tìm thấy | "Không tìm thấy phiên luyện nghe này." |
| 13 | Câu trả lời không còn | thông báo + "Quay lại" |

"Không có kết quả tìm kiếm" và "chưa có gói" trong app thật: ảnh `02b`, `12a`.

## 4. Lỗi đã sửa (trong phạm vi redesign)

| ID | Lỗi | Sửa | Tệp |
|---|---|---|---|
| F1 | 3 công tắc không có nhãn cho trình đọc màn hình: bản dịch trong Answer Review, "Hiện chữ tiếng Nhật" và "Nghĩa tiếng Việt" trong Chunk (cả màn ôn cuối). TalkBack chỉ đọc "Bật/Tắt" | gắn nhãn bằng chính chữ hiển thị cạnh công tắc (`contentDescription`) | `ListeningAnswerReview.kt`, `ChunkDrillScreen.kt` |
| F2 | Trạng thái tải dùng spinner trên màn trống, trái spec §4.12 ("skeleton theo khung của màn, không spinner giữa màn trắng"). Gặp ở Home, phiên JLPT, Chunk (danh sách + bài), Dictation (danh sách + bài), Quick (home + phiên), Answer Review, Tổng kết, Lịch sử, khối thống kê Tiến độ | thêm `ListeningScreenSkeleton` (dùng `ListeningLoadingSkeleton` sẵn có; đứng yên khi bật Reduce motion; TalkBack đọc "Đang tải") và dùng cho mọi trạng thái tải của Listening | `ui/ListeningStates.kt` và các màn kể trên |
| F3 | Answer Review trong phiên lặp lại câu hỏi và cả 4 phương án ngay dưới thẻ câu hỏi, dù thẻ câu hỏi đã đánh dấu đúng/sai. Màn dài gấp đôi, nút "Bài tiếp theo" xa | trong phiên (`inSession = true`) bỏ phần lặp: câu hỏi trong thẻ kết quả và danh sách phương án. Màn xem lại riêng vẫn hiện đủ | `ListeningAnswerReview.kt`, `ListeningSessionScreen.kt` |

Không đổi đáp án, chấm điểm, thứ tự audio, giới hạn nghe lại, lưu lượt trả lời hay engine.

## 5. Còn lại (nhỏ, chưa sửa, cần quyết định)

| ID | Ghi chú | Đề xuất |
|---|---|---|
| R1 | Theo spec, "Not found" có nút "Về Thư viện". Hiện tại phiên not-found có "Quay lại"; Tổng kết not-found chỉ có chữ, Back nằm trên thanh tiêu đề | giữ, hoặc thêm nút nếu muốn khớp spec |
| R2 | Theo spec, "chưa có gói" có minh họa 聴. Thẻ trống ở Home chưa có; ô "không có kết quả" của thư viện đã có | thêm nếu muốn đồng bộ |
| R3 | Ở cỡ chữ 2.0, tab "Tổng quan" xuống 2 dòng còn hai tab kia 1 dòng | chấp nhận được (không cắt chữ) |
| R4 | Chưa kiểm TalkBack thủ công và Accessibility Scanner (độ tương phản đo bằng số). Mục này đã có trong GĐ 9 | làm ở lượt kiểm định trước phát hành |

## 6. Ngoài phạm vi: logic nghiệp vụ / dữ liệu / phần khác của app

| ID | Vấn đề | Thuộc |
|---|---|---|
| O1 | Thanh điều hướng dưới của app (Trang chủ / Học / Ôn tập / Thống kê / Cài đặt) bị cắt nhãn ở cỡ chữ 2.0 ("Trang …", "Thống …") | điều hướng chung, không phải Listening; theo quy tắc không đổi navigation ngoài Listening |
| O2 | ~~Thẻ "AI đề xuất hôm nay": tên gọi chờ quyết định D2~~ **Đã xử lý 17/12/2026:** đổi thành "Lộ trình hôm nay" (mục 10) | quyết định sản phẩm |
| O3 | Tiêu đề Tổng kết luôn là "Hoàn thành phiên luyện nghe", kể cả khi đúng 1/7. Chữ đúng nghĩa (đã nghe xong), nhưng có thể cân nhắc lời động viên theo kết quả | nội dung/copy |
| O4 | 2 bài trong bộ cài thử không đủ điều kiện luyện (thiếu tệp hoặc chưa đạt kiểm tra) và được báo đúng trong Thư viện. Bộ 35 bài vẫn chờ duyệt nội dung | dữ liệu bài nghe |
| O5 | Gói `sample-listening-mock-v1` và nút "Nạp bộ bài mẫu không có audio" chỉ có trong bản debug (`src/debug/assets`). Đã xác nhận không vào bản release | không cần sửa, ghi để biết |
| O6 | `ui/ListeningTokenGallery.kt` có `onClick = {}`, nhưng chỉ dùng cho preview, không màn nào gọi tới | dọn sau nếu muốn |

## 7. Kết quả chạy

| Bộ | Kết quả |
|---|---|
| `ListeningUiQaDeviceTest` | đạt ở cả 5 biến thể (Light, Dark, font 1.3, font 2.0, 360 dp); 0 vấn đề nhãn/vùng chạm |
| `ListeningStatesQaScreenshotTest` | đạt; 26 ảnh |
| Toàn bộ test device gói `feature.listening` | 135 test: 134 đạt; 1 lỗi flaky (xem mục 8) |
| Unit test | 887/887 |
| Lint | 0 lỗi, 29 cảnh báo (không mới) |

## 8. Hồi quy toàn gói

Đã chạy toàn bộ 135 test device trong `com.n3sensei.app.feature.listening` sau mọi sửa đổi. Kết quả: 134 đạt.

Test không đạt là `ListeningNavigationEndToEndTest.theThreeTabs_keepTheirPlace_throughPractice_backAndRecreation`, với lỗi `IllegalArgumentException: Detected multithreaded access to SnapshotStateObserver`. Đây là lỗi luồng của bộ test Compose khi tạo lại Activity, không phải lỗi app. Khi chạy lại riêng lớp này hai lần, cả 3 test của lớp đều đạt cả hai lần.

## 9. Regression cuối (17/12/2026)

Mốc so sánh: commit `e56679e`, bản ngay trước redesign (35 bài, kiểm tra sẵn sàng, sửa phát giọng thật). Bản kiểm là `main` (`1ea2690`) cộng phần chưa commit (Tiến độ/Lịch sử và các sửa QA).

Cách làm:
- Build lại bản `e56679e` trong một git worktree tạm, chạy trên cùng emulator Pixel_8.
- Bật chế độ máy bay suốt lúc kiểm.
- VOICEVOX Engine đã dừng: cổng 50021 không có tiến trình nghe, `/version` không trả lời, không có tiến trình hay container VOICEVOX.

Bằng chứng (ngoài Git) ở `local-content/qa/regression-2026-12-17/`:
- dấu vân tay DB theo bảng (`snap.json`) và md5 tệp audio/hình;
- ảnh app mới mở Lịch sử và Tổng kết từ dữ liệu do bản cũ ghi;
- log test 35 bài của bản cũ;
- các script đã dùng.

### 9.1 Toàn vẹn dữ liệu

Cách kiểm: bản cũ cài gói đi kèm và trả lời 2 phiên thật (14 câu, cố ý đúng 4/7 mỗi phiên). Cài đè bản mới lên, giữ dữ liệu, rồi mở app. Sau đó so DB từng bảng (số dòng + SHA-256 toàn bộ dòng) và md5 từng tệp.

| Hạng mục | Trước (bản cũ) | Sau (bản mới) | Kết quả |
|---|---|---|---|
| Số bài nghe | seed-001: 35 · qa-nemo-voice: 10 | 35 · 10 | **Passed** |
| Stable ID | băm danh sách ID `327484fd4e4b` · `8bb740c98a8e` | giống | **Passed** |
| Số câu hỏi | 25 + 10 (`listening_questions` 35 dòng) | giống, cùng băm | **Passed** |
| Đáp án / phương án | `listening_options` 126 dòng `3ada2885f632` | giống | **Passed** |
| Transcript | `listening_utterances` 127 dòng `f9eadae1381b` | giống | **Passed** |
| Audio references | `listening_audio` 50 dòng `135eb6f522d4`; 59 tệp audio/hình md5 | giống; 59 tệp giống md5 | **Passed** |
| Content pack version | seed-001 v1 (format 1, sha `8c4c46599b89`), qa-nemo-voice v2 | giống | **Passed** |
| Tiến độ học tập | `listening_attempts` 14 dòng `4b9372f61ddd` | giống từng byte | **Passed** |
| Session history | `listening_sessions` 2 · `listening_session_slots` 14 | giống; app mới hiện Lịch sử "2 lượt luyện", mỗi phiên "Đúng 4/7 (57%)" và mở được Tổng kết (ảnh `up-04`, `up-05`) | **Passed** |
| Database schema | Room v29, identity `ba3af375…`, băm SQL schema `b4b68965bf98` | giống | **Passed** |
| Gói nội dung trong mã nguồn | cây `src/debug/assets/listening-packs` `2cde507c` | giống (Git tree hash) | **Passed** |

Không có bảng nào mất dòng. Các bảng khác lệch khi so "trước cài đè" với "sau khi mở app" là bảng app tự nạp hoặc tự tính lúc mở, không phải sửa dữ liệu:
- Từ vựng, Kanji, ngữ pháp, Contrast: nạp nội dung có sẵn lúc khởi động. Cả hai bản nạp ra giống nhau.
- Hồ sơ kỹ năng, chẩn đoán, kế hoạch ngày: được tính lại. Xem 9.2.

### 9.2 Logic nghiệp vụ

**Mã nguồn.** So với `e56679e`, các phần sau giống byte (Git tree hash):
- `domain/` (`8b54db28`): engine phiên, chấm đáp án, chấm chính tả, Chunk, Quick Response, gợi ý thích ứng, theo dõi kỹ năng, player;
- `data/` (`13ea17f0`);
- `app/schemas` (`2ccfd74c`).

Unit test của `domain` không bị sửa dòng nào và vẫn đạt: 177 test `domain.listening`, 242 test domain khác.

**Hành vi trên máy.** Chạy bản cũ rồi bản mới trên cùng một DB (đã xóa WAL), cùng thao tác mở Học → Nghe, sau đó so các bảng do logic tính ra:

| Bảng | Kết quả |
|---|---|
| `listening_skill_history` (30 dòng) | giống byte |
| `listening_skill_profiles` (8) | giống, chỉ khác cột `updated_at` |
| `listening_diagnoses` (9) | giống, chỉ khác cột `updated_at` |
| `listening_daily_plans` (1) | giống, chỉ khác cột `created_at` |

| Hạng mục | Bằng chứng | Kết quả |
|---|---|---|
| Answer scoring | mã không đổi; dữ liệu do bản cũ chấm được bản mới đọc ra đúng 4/7 | **Passed** |
| Dictation scoring | mã không đổi; `everyDictation_plays_andAcceptsItsLineInKana` đạt | **Passed** |
| Session engine | mã không đổi. Một thay đổi ở lớp lập phiên (ViewModel), xem bảng dưới | **Passed (có giải thích)** |
| Chunk progression | mã không đổi; `everyChunkDrill_…` chạy hết 5 bước của 5 bài | **Passed** |
| Quick Response timing | mã không đổi; `aChallengeLine_countsDownWithTheRealTimer_andStoresTheResponseTime` đạt | **Passed** |
| Adaptive recommendation | kế hoạch ngày và chẩn đoán giống bản cũ trên cùng dữ liệu | **Passed** |
| Skill tracking | hồ sơ và lịch sử kỹ năng giống bản cũ | **Passed** |
| Playback engine | mã không đổi; mục 9.3 | **Passed** |

**Thay đổi ngoài lớp giao diện** (`git diff e56679e`, ngoài `feature/listening/*Screen*`, các tệp `ui/` và chuỗi):

| Tệp | Thay đổi | Giải thích |
|---|---|---|
| `ListeningSessionViewModel.kt` | (1) lập phiên theo dạng đề: loại bài chưa sẵn sàng trước khi lấy n bài; (2) tốc độ chọn ở màn thiết lập gửi vào phiên mới bằng sự kiện `SpeedChanged` có sẵn, chỉ khi luyện tập | (1) để "Phiên gồm n câu" là thật; trước đây có thể ít hơn n. (2) cùng đường với người học bấm tốc độ, engine vẫn từ chối ở chế độ thi. Không đổi chấm điểm hay cách lưu |
| `ListeningLessonListViewModel.kt` | lựa chọn thiết lập và tốc độ lưu vào `SavedStateHandle` | chỉ là trạng thái màn hình |
| `QuickResponseViewModel.kt` | thêm thuộc tính đọc `canPlayOptionAlone` | đọc luật engine có sẵn để ẩn nút không dùng được |
| `N3SenseiApp.kt`, `AppScreen.kt`, `Routes.kt`, `N3SenseiNavHost.kt` | cờ `ownsTopBar` / `isFocusSession` cho màn phiên Listening; route Lịch sử; chặn bấm "Bắt đầu" hai lần; nhận tốc độ ban đầu | navigation cần cho redesign, chỉ các route Listening |
| `N3Icons.kt` | `materialIcon` private → internal | dùng lại hàm vẽ icon |
| `strings.xml` | chuỗi mới; "Nghe" → "Luyện nghe"; "Đi lại" → "Giao thông" | chỉ chữ |

### 9.3 Regression chức năng

Số bài thực tế:
- gói `seed-001` có **35 bài**: 25 bài JLPT (5 dạng × 5), 5 bài Chunk, 5 bài Dictation;
- gói `qa-nemo-voice-v2` có thêm 10 bài kiểm tra giọng.

Các test dưới đây chạy trên đủ 35 bài thật với tệp Opus thật và player Media3 thật, không chỉ build:

| Test | Bản cũ `e56679e` | Bản mới |
|---|---|---|
| `SeedLessonsDeviceTest.everyJlptLesson_plays_pauses_resumes_andReplays` (25 bài; 発話表現 có hình) | Passed | **Passed** |
| `…everyChunkDrill_playsEachChunk_eachRun_theSentence_andTheNewSentence` (5 bài) | Passed | **Passed** |
| `…everyDictation_plays_andAcceptsItsLineInKana` (5 bài) | Passed | **Passed** |
| `…aQuickResponseSession_playsItsFiveLines` | Passed | **Passed** |
| `…aChallengeLine_countsDownWithTheRealTimer_andStoresTheResponseTime` | (chưa có) | **Passed** |
| `SeedLessonsHomeTest` (mọi bài có nút bắt đầu, không bài nào bị khóa) | — | **Passed** |
| `BundledListeningPacksTest` (cài gói, mọi bài sẵn sàng, gói mock bị loại; xóa tệp audio → bài khóa, lần mở sau sửa lại) | — | **Passed** |

| Hạng mục | Kết quả |
|---|---|
| Toàn bộ test thiết bị của app (`connectedDebugAndroidTest`, mọi gói) | **606 test: 603 Passed, 0 Failed, 3 Skipped** |
| — trong đó Listening | 135/135 Passed |
| — Từ vựng / Ngữ pháp / Kanji / Cài đặt / Ôn tập / Thống kê / Contrast / dữ liệu / migration | 471 test, 0 Failed (gồm `EndToEndTest`, `KanjiN2EndToEndTest`, `N3GrammarImportTest`, `N3KanjiImportTest`, `SettingsWithoutSyncTest`, `LearnHubScreenTest`, `N3SenseiNavigationTest`, `N3DatabaseMigrationTest`, `ListeningMigrationTest`, `DataIntegrityTest`, …) |
| 3 test Skipped | `MlKitTranslationDeviceTest` ×2 (chỉ chạy với cờ `mlkit=true` và cần mạng tải model), `ContrastScreenshotTour` (chỉ chạy khi bật). Đều là test tùy chọn có từ trước, không liên quan Listening → **Not Run** |
| Unit test | **887/887 Passed** |
| Offline, VOICEVOX đã dừng | **Passed**: mọi test trên chạy với emulator ở chế độ máy bay và không có VOICEVOX; audio là tệp trong gói |
| Light/Dark | **Passed** (`ListeningUiQaDeviceTest` 5 biến thể, `ListeningStatesQaScreenshotTest`, `ListeningTokenGalleryTest`) |
| 5 chức năng JLPT cũ đã gỡ (commit `30c56d9`: Thi thử JLPT, Sổ lỗi sai, Phân tích JLPT, Đồng bộ JLPT, JLPT AI Review) | **Passed**: không có route, màn hay chuỗi nào được thêm lại kể từ `e56679e` (0 dòng thêm khớp); chỉ còn chú thích về các bảng được giữ |

### 9.4 Sẵn sàng phát hành

| Hạng mục | Kết quả |
|---|---|
| Build | **Passed**: `assembleDebug`, `assembleDebugAndroidTest`, `assembleRelease` (APK release chưa ký, đúng cấu hình hiện tại) |
| Unresolved reference | **Passed**: biên dịch debug và release không lỗi |
| Lint | **Passed**: debug và release đều 0 lỗi, 29 cảnh báo (như trước) |
| Không có nút giả | **Passed**: các `onClick = {}` còn lại là (a) `ListeningTokenGallery`, chỉ dùng cho `@Preview` và test; (b) hàng phương án chỉ để hiển thị trong kết quả, `enabled = false`, không bấm được. Test QA bấm thật mọi nút trên đường đi |
| Không có mock data trong production | **Passed**: APK release không có `listening-packs` nào, không có tệp chứa "mock". Gói mẫu chỉ nằm trong `src/debug` |
| Không mất dữ liệu | **Passed** (9.1) |
| Light/Dark | **Passed** |
| Audio ít nhất như bản trước | **Passed**: cùng bộ test 35 bài đạt ở cả bản cũ và bản mới; bản mới đạt thêm test đếm ngược Quick |
| Không phát sinh lỗi mới | **Passed** theo kết quả trên. Lần chạy gói Listening hôm 16/12 có 1 lỗi flaky (mục 8); lần chạy toàn bộ hôm nay không gặp |
| Publish / push | **Not Run** (theo yêu cầu, không làm) |

**Số màn hình thực tế** (tại thời điểm regression; sau Phase 8 là 14/14, xem mục 10). Listening có 14 route:
- **Redesign đầy đủ (9 route, 11 màn):**
  - trang Luyện nghe với 3 tab: Tổng quan, Thư viện, Tiến độ;
  - Thiết lập phiên;
  - Luyện JLPT (gồm xem lại trong phiên);
  - Chunk drill;
  - Dictation;
  - phiên Quick Response;
  - Xem lại câu trả lời;
  - Tổng kết phiên;
  - Lịch sử (màn mới).
- **Chỉ đổi trạng thái tải sang skeleton, giao diện cũ theo theme chung (3 route):**
  - danh sách Chunk;
  - danh sách Dictation;
  - trang chủ Quick Response.
- **Không redesign (2 route):**
  - Hồ sơ kỹ năng chi tiết;
  - Phân tích nguyên nhân lỗi nghe.
  - Chỉ thẻ lối vào của hai màn này trên tab Tiến độ được làm mới.

Cả 12 nhóm của spec §4 đều đã được kiểm. Nhóm 5, 6, 7 có màn danh sách/lối vào còn giao diện cũ (ở trên).

### 9.5 Vấn đề chưa xử lý

1. Nội dung 35 bài vẫn ở trạng thái `IN_REVIEW`, chỉ có trong bản debug. Bản release chưa có bài nghe đi kèm cho tới khi nội dung được duyệt.
2. Bản release chưa cấu hình ký. Theo quy định, tôi không tự thay đổi.
3. ~~Danh sách Chunk, danh sách Dictation, trang chủ Quick Response, Hồ sơ kỹ năng chi tiết và Phân tích nguyên nhân chưa được redesign (9.4).~~ Đã xong ở Phase 8 (mục 10).
4. R1–R4 ở mục 5:
   - Not found chưa có nút "Về Thư viện";
   - thẻ trống ở Home chưa có hình 聴;
   - tab xuống dòng ở cỡ chữ 2.0;
   - chưa kiểm TalkBack thủ công và chưa đo tương phản bằng công cụ.
5. O1–O3 ở mục 6:
   - thanh điều hướng chung bị cắt nhãn ở cỡ chữ 2.0;
   - ~~tên "AI đề xuất hôm nay" (D2)~~ đã đổi thành "Lộ trình hôm nay";
   - tiêu đề Tổng kết không đổi theo kết quả.
6. ~~Thay đổi cách lập phiên (9.2) là thay đổi hành vi có chủ đích, cần anh/chị xác nhận.~~ Đã được chấp thuận ngày 17/12/2026; màn thiết lập nay báo rõ giới hạn (mục 10).
7. Flaky `ListeningNavigationEndToEndTest` (mục 8): xảy ra 1 lần trong 3 lần chạy, do framework test.

### 9.6 Tệp thay đổi so với `e56679e`

76 tệp: 38 thêm mới (A), 38 sửa (M). Đường dẫn rút gọn:
- `main/` = `app/src/main/java/com/n3sensei/app/`;
- `androidTest/` và `test/` tương tự.

Gồm 4 commit `88b5141`, `20f8a34`, `de9fdfa`, `1ea2690` và phần chưa commit.

```
M androidTest/feature/listening/ChunkListeningScreensTest.kt
A androidTest/feature/listening/DictationAppDeviceTest.kt
M androidTest/feature/listening/DictationScreensTest.kt
M androidTest/feature/listening/ListeningAppAuditTest.kt
A androidTest/feature/listening/ListeningAudioPlayerUiTest.kt
A androidTest/feature/listening/ListeningHomeTabsTest.kt
A androidTest/feature/listening/ListeningLibraryScreenTest.kt
M androidTest/feature/listening/ListeningNavigationEndToEndTest.kt
M androidTest/feature/listening/ListeningPlanScreensTest.kt
A androidTest/feature/listening/ListeningPracticeLayoutTest.kt
A androidTest/feature/listening/ListeningPracticeTypesDeviceTest.kt
A androidTest/feature/listening/ListeningProgressScreensTest.kt
M androidTest/feature/listening/ListeningReviewScreensTest.kt
M androidTest/feature/listening/ListeningScreensTest.kt
A androidTest/feature/listening/ListeningSessionSetupScreenTest.kt
A androidTest/feature/listening/ListeningStatesQaScreenshotTest.kt
A androidTest/feature/listening/ListeningUiQaDeviceTest.kt
M androidTest/feature/listening/QuickResponseScreensTest.kt
M androidTest/feature/listening/SeedLessonsDeviceTest.kt
M androidTest/feature/listening/SeedLessonsHomeTest.kt
A androidTest/feature/listening/ui/ListeningComponentsTest.kt
A androidTest/feature/listening/ui/ListeningTokenGalleryTest.kt
A androidTest/testing/ListeningHomeScroll.kt
M main/app/N3SenseiApp.kt
M main/app/navigation/AppScreen.kt
M main/app/navigation/N3SenseiNavHost.kt
M main/app/navigation/Routes.kt
M main/core/designsystem/icon/N3Icons.kt
M main/feature/listening/ChunkDrillScreen.kt
M main/feature/listening/ChunkListeningListScreen.kt
M main/feature/listening/DictationListScreen.kt
M main/feature/listening/DictationScreen.kt
M main/feature/listening/ListeningAnswerReview.kt
M main/feature/listening/ListeningAnswerReviewScreen.kt
A main/feature/listening/ListeningHistoryScreen.kt
M main/feature/listening/ListeningHomeScreen.kt
A main/feature/listening/ListeningHomeSections.kt
M main/feature/listening/ListeningLessonListScreen.kt
M main/feature/listening/ListeningLessonListViewModel.kt
A main/feature/listening/ListeningLibrary.kt
A main/feature/listening/ListeningLibrarySection.kt
M main/feature/listening/ListeningPlanCard.kt
M main/feature/listening/ListeningPlaybackControls.kt
A main/feature/listening/ListeningProgressData.kt
A main/feature/listening/ListeningProgressSection.kt
M main/feature/listening/ListeningSessionComponents.kt
M main/feature/listening/ListeningSessionScreen.kt
M main/feature/listening/ListeningSessionSummaryScreen.kt
M main/feature/listening/ListeningSessionViewModel.kt
M main/feature/listening/ListeningSkillProfileCard.kt
M main/feature/listening/QuickResponseHomeScreen.kt
M main/feature/listening/QuickResponseScreen.kt
M main/feature/listening/QuickResponseViewModel.kt
A main/feature/listening/ui/ListeningAnswerOption.kt
A main/feature/listening/ui/ListeningAudioControls.kt
A main/feature/listening/ui/ListeningCards.kt
A main/feature/listening/ui/ListeningComponentPreviews.kt
A main/feature/listening/ui/ListeningStateBadge.kt
A main/feature/listening/ui/ListeningStates.kt
A main/feature/listening/ui/ListeningStructure.kt
A main/feature/listening/ui/ListeningTheme.kt
A main/feature/listening/ui/ListeningTokenGallery.kt
M app/src/main/res/values/strings.xml
M test/app/navigation/AppScreenTest.kt
A test/app/navigation/ListeningNavigationTest.kt
A test/feature/listening/ListeningLibraryTest.kt
A test/feature/listening/ListeningProgressTest.kt
M test/feature/listening/ListeningReviewTest.kt
A test/feature/listening/ListeningSessionSetupTest.kt
M test/feature/listening/ListeningViewModelsTest.kt
A test/feature/listening/ui/ListeningColorsContrastTest.kt
A docs/LISTENING_UI_AUDIT.md
A docs/LISTENING_UI_DESIGN_SPEC.md
A docs/LISTENING_UI_QA_REPORT.md
A docs/LISTENING_UI_RELEASE_NOTES.md
A docs/LISTENING_UI_ROADMAP.md
```

## 10. Phase 8: Final UI Completion (17/12/2026)

**Phạm vi.** Redesign 5 route còn lại, áp dụng thay đổi hành vi đã được chấp thuận, đổi tên D2. Chưa commit, chưa push.

### 10.1 Kết quả theo route

Listening đạt **14/14 route** dùng chung Hybrid Design System (màu thương hiệu, token và component `feature/listening/ui/`, Light/Dark).

| Route | Trước | Sau | Ảnh (light/ và dark/) |
|---|---|---|---|
| Danh sách Chunk | giao diện cũ, chỉ có skeleton | phần đầu màn có glyph 句; "Kết quả luyện theo cụm" gồm 4 ô số liệu và một thẻ ghi chú; thẻ bài `ListeningLessonItem` (độ khó dạng chấm, nhãn Chưa luyện/Đã luyện n lần, câu mới đúng/sai, bấm cả thẻ, "Bắt đầu"/"Luyện lại"); bài không dùng được có huy hiệu cảnh báo và không bấm được | 05a, 05a2; `qa-states/20-*` |
| Danh sách Dictation | như trên | glyph 書; ô số liệu: câu đã luyện (kèm số lần), nghe đúng và viết đúng trung bình lần đầu (chỉ hiện khi có); lỗi hay gặp; thẻ bài như Chunk, kèm "Lần đầu: nghe đúng n%" | 06a, 06a2; `qa-states/21-*` |
| Trang chủ Quick Response | như trên | glyph 速; thẻ "Phiên đang dở" (`ListeningCoachCard`, "Tiếp tục"); một thẻ "Thiết lập phiên" (chế độ, tình huống, số câu, nút `ListeningPrimaryButton`); thiếu câu thì có huy hiệu cảnh báo; phân tích gồm ô "Tỷ lệ đúng", ô "Thời gian đáp câu đúng (trung vị)", nhận xét và "trả lời nhanh nhưng sai" bằng `ListeningStateBadge` | 07a, 07a2; `qa-states/22-*`, `23-*` |
| Hồ sơ kỹ năng chi tiết | giao diện cũ | glyph 能; tóm tắt: số kỹ năng đã đủ dữ liệu (n/8) và số câu trả lời đã dùng; mỗi kỹ năng một thẻ có nhãn mức, bằng chứng, ô "Lần đầu đúng" và "Luyện gần nhất", số câu theo độ khó, đường diễn biến (không số), tiến bộ theo tuần; vẫn có báo cáo bài còn thiếu và "Xuất báo cáo (JSON)" | 13a, 13b |
| Phân tích nguyên nhân | giao diện cũ | glyph 因; tóm tắt số giả thuyết có dấu hiệu và số giả thuyết chưa đủ dữ liệu; nhóm theo trạng thái; trạng thái bằng `ListeningStateBadge` (biểu tượng + chữ, không chỉ màu); bằng chứng; bài kiểm tra giả thuyết (nút ≥ 48 dp) | 14a, 14b |

**Không tạo số liệu giả.** Mỗi ô số liệu lấy từ đối tượng mà ViewModel đã tính (`ChunkListeningStats`, `DictationStats`, `QuickResponseStats`, `SkillProfile`, `DiagnosisReport`). Khi chưa có câu trả lời, màn hiện một câu ("Bạn chưa luyện bài nào.", "Chưa có câu trả lời nào.") thay vì 0 hay 0/0. Tỷ lệ không có mẫu hiện "—". Mức kỹ năng không hiện dưới dạng xác suất.

**Component dùng chung mới / mở rộng.**
- `ListeningStatTile`, `ListeningStatRow`: thay hai bản `StatTile` riêng ở Tiến độ và Tổng kết; tag cũ giữ nguyên.
- `ListeningScreenHeader`.
- `ListeningLessonItem`: thêm `onClick`, `actionHint`. Thẻ chỉ bấm được khi bài dùng được.

**Tag test giữ nguyên:** `chunkDrill`, `dictationItem`, `CHUNK_STATS`, `DICTATION_STATS`, `QUICK_*`, `ProfileTags.*`, `DiagnosisTags.*`. Mới: `ProfileTags.SUMMARY`.

### 10.2 Thay đổi hành vi được chấp thuận: số câu của phiên

- Lập phiên vẫn như mục 9.2: loại bài chưa sẵn sàng trước khi lấy n bài. Không nhân bản bài để đủ số câu.
- Màn Thiết lập phiên:
  - chip 5/10/20 lớn hơn hoặc bằng số bài sẵn sàng phù hợp bị khóa, "Tất cả (n)" luôn chọn được;
  - có câu giải thích: "Có n bài sẵn sàng phù hợp nên phiên tối đa n câu. Ứng dụng không lặp lại bài để đủ số câu.";
  - nếu số đã chọn vượt số bài (sau khi đổi bộ lọc) thì hiện cảnh báo: "Bạn chọn a câu nhưng chỉ có b bài sẵn sàng phù hợp: phiên sẽ gồm b câu, không lặp lại bài." Nút bắt đầu vẫn ghi đúng số câu thật.
- Test: `ListeningSessionSetupScreenTest` kiểm chip bị khóa, câu giải thích và cảnh báo.
- Ảnh: 03a.

### 10.3 Đổi tên

"AI đề xuất hôm nay" thành "Lộ trình hôm nay" (`plan_title`). Ảnh: 01a. Không còn chỗ nào trong app dùng chữ cũ.

### 10.4 Không đổi

- Không thay đổi `domain/`, `data/`, `app/schemas`, ViewModel, navigation, scoring, dữ liệu hay audio. Chỉ sửa composable, chuỗi và test của Listening.
- Không khôi phục module JLPT cũ. Không thêm nút không có hành vi thật.

### 10.5 Kiểm tra

| Hạng mục | Kết quả |
|---|---|
| `compileDebugKotlin`, `compileDebugAndroidTestKotlin`, `assembleDebug` | **Passed** |
| Unit test (`testDebugUnitTest`) | **Passed**: 887 test, 0 lỗi |
| Lint debug | **Passed**: 0 lỗi, 29 cảnh báo (như trước, không có cảnh báo mới ở các tệp Listening) |
| Test thiết bị gói `feature.listening` (emulator Pixel_8) | **Passed**: 134/134 |
| `ListeningUiQaDeviceTest` Light và Dark (thêm bước 13 Hồ sơ, 14 Phân tích) | **Passed**, không ghi nhận vấn đề |
| `ListeningStatesQaScreenshotTest` (thêm ảnh danh sách có số liệu) | **Passed**: 2/2 |
| Toàn bộ test thiết bị (607 test, thêm 1 test ảnh so với 606) | **Passed (có ghi chú)**: 606 đạt, 1 lỗi `KanjiN2EndToEndTest.learnKanji_n3First_…` (hết 15 giây chờ nội dung Kanji nạp xong). Lỗi nằm ngoài Listening, mã Kanji không bị sửa. Chạy riêng lại lớp này 3 lần: 2/2 đạt cả 3 lần, nên coi là flaky. 3 test tùy chọn (MlKit ×2, ContrastScreenshotTour) bị bỏ qua như trước |

**Bằng chứng:** `local-content/qa/phase8-2026-12-17/`, gồm `light/` và `dark/` (41 ảnh mỗi chế độ) và `qa-states/` (ảnh Sáng/Tối của trạng thái tải/trống/lỗi và danh sách có số liệu).

### 10.6 Tệp thay đổi (chưa commit)

```
M main/feature/listening/ChunkListeningListScreen.kt
M main/feature/listening/DictationListScreen.kt
M main/feature/listening/QuickResponseHomeScreen.kt
M main/feature/listening/ListeningSkillProfileScreen.kt
M main/feature/listening/ListeningDiagnosisScreen.kt
M main/feature/listening/ListeningLessonListScreen.kt      (thông báo số câu)
M main/feature/listening/ListeningHomeScreen.kt            (tag mới)
M main/feature/listening/ListeningProgressSection.kt       (dùng ListeningStatTile)
M main/feature/listening/ListeningSessionSummaryScreen.kt  (dùng ListeningStatTile)
M main/feature/listening/ui/ListeningCards.kt
M main/feature/listening/ui/ListeningStructure.kt
M app/src/main/res/values/strings.xml
M androidTest/feature/listening/ChunkListeningScreensTest.kt
M androidTest/feature/listening/DictationScreensTest.kt
M androidTest/feature/listening/ListeningPlanScreensTest.kt
M androidTest/feature/listening/ListeningSessionSetupScreenTest.kt
M androidTest/feature/listening/ListeningStatesQaScreenshotTest.kt
M androidTest/feature/listening/ListeningUiQaDeviceTest.kt
M docs/LISTENING_UI_ROADMAP.md, docs/LISTENING_UI_QA_REPORT.md, docs/LISTENING_UI_RELEASE_NOTES.md
```

### 10.7 Còn lại

- R1–R4 (mục 5), O1, O3–O6 (mục 6): chưa đổi.
- Nội dung 35 bài chờ duyệt; bản release chưa cấu hình ký.
