# Listening UI Redesign Roadmap

Tham chiếu: `LISTENING_UI_AUDIT.md` (hiện trạng), `LISTENING_UI_DESIGN_SPEC.md` (thiết kế).
Trạng thái: **kế hoạch, chưa triển khai.**

## Nguyên tắc chung cho mọi giai đoạn

- Mỗi giai đoạn là một (hoặc vài) commit nhỏ, build xanh và test xanh trước khi sang giai đoạn sau.
- Chỉ đổi tầng Compose UI và điều hướng nội bộ module Nghe. **Không đổi:**
  - ViewModel public API (trừ khi được ghi rõ);
  - domain machine, thuật toán chấm và adaptive;
  - repository, DAO, Room schema;
  - player; dữ liệu và ID.
- Giữ mọi testTag hiện có. Tag mới thêm vào `ListeningTags`.
- Mỗi giai đoạn chạy:
  - `./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug`;
  - test thiết bị của phần liên quan trên emulator-5554 (bật airplane mode, đặt ngưỡng storage, khôi phục và `adb emu kill` sau khi chạy);
  - `ListeningAppAuditTest` ở Light và Dark để chụp ảnh so sánh và kiểm vùng chạm, nhãn.
- Không commit hay push khi chưa được yêu cầu.

## Quyết định cần chủ dự án chốt trước khi làm

| # | Câu hỏi | Đề xuất | Ảnh hưởng |
|---|---|---|---|
| D1 | Ẩn thanh tab chính trong màn luyện (`isFocusSession = true` cho 4 route luyện)? | Có, nhất quán với Practice | GĐ 2 |
| D2 | Đổi nhãn "AI đề xuất hôm nay" thành "Gợi ý hôm nay"? | Có | GĐ 3 |
| D3 | Lịch sử phiên: (a) thêm query đọc `listening_sessions` hay (b) nhóm `attemptsBetween` ở UI, hay chưa làm? | Chưa làm trong đợt này; nếu làm thì (a) | GĐ 8 |
| D4 | Tìm kiếm theo tiêu đề trong Thư viện (lọc phía client)? | Tùy chọn, ưu tiên thấp | GĐ 4 |

## Giai đoạn

### GĐ 0: Chuẩn bị (không đổi giao diện)

- Chụp ảnh baseline bằng `ListeningAppAuditTest` (Light/Dark, font 1.0/1.3), lưu ngoài repo.
- Lập danh sách testTag đang được androidTest dùng (grep `ListeningTags.` trong `app/src/androidTest`) làm checklist "không được mất".
- Sửa sai sót tài liệu: `LISTENING_CONTENT_FIX_REPORT.md` ghi 概要理解 3 phương án, đúng là 4.
- Xong khi: có baseline và checklist; không có thay đổi code.

### GĐ 1: Component nền (`feature/listening/ui/`)

- Tạo `StateScaffold`, `LessonRow`, `TypeTile`, `ModeTile`, `StatTile`, `ResultBadge`, `PlaybackGuard`, `SegmentTrackList`, `NowPlayingPanel` (stateless, nhận state + lambda).
- Chỉ dùng token và component có sẵn trong `core/designsystem`.
- Thêm `@Preview` Light/Dark cho từng component. Unit test Compose cho: ẩn tua, tốc độ, nghe lại khi `ListeningSessionRules` không cho phép; nút Play giữ nguyên kích thước giữa các trạng thái.
- Chưa gắn vào màn nào. Rủi ro thấp.
- Xong khi: build, unit test, lint xanh.

### Trạng thái (cập nhật 2026-12-15)

- GĐ 1: **xong** (token `ListeningTheme`, component trong `feature/listening/ui/`, test `ListeningColorsContrastTest`, `ListeningTokenGalleryTest`, `ListeningComponentsTest`).
- GĐ 2 + GĐ 3: **xong phần Home** (chưa commit). Ghi chú:
  - Ba tab nằm **trên đầu** nội dung (dưới thanh tiêu đề "Luyện nghe"), không đặt cuối trang: tránh chồng với thanh điều hướng chính của app.
  - Tab giữ bằng `rememberSaveable`; chọn tab ban đầu qua tham số `initialTab` của `ListeningHomeContent`. **Chưa** thêm tham số `tab` cho `ListeningHomeRoute` (chưa có nơi nào cần mở thẳng tab).
  - Mỗi tab là một `LazyColumn` (`ListeningTags.HOME_LIST`), không cuộn lồng nhau.
  - Tổng quan: banner bài chưa kiểm định → tiêu đề 聴解トレーニング → "Kế hoạch hôm nay" (tiến độ thật của kế hoạch, chỉ khi kế hoạch có bài) → thẻ Coach (`DailyPlanCard` dựng trên `ListeningCoachCard`, giữ mọi `PlanTags`) → thẻ học tiếp → lưới kỹ năng 2 cột → 5 dạng đề JLPT.
  - Thẻ Coach chỉ hiện đề xuất thật từ `ListeningPlanService`. Kế hoạch rỗng: lời mời "Bắt đầu luyện nghe cơ bản", mở dạng đề đầu tiên có bài. Người học chưa có câu trả lời: thêm ghi chú "Gợi ý sẽ sát hơn…". Không có điểm, thời gian hay nhận xét tự tạo.
  - "Hiểu câu dài" không có ô riêng: dùng ô Luyện nghe theo cụm (mô tả "Hiểu câu dài theo từng cụm ý."). Ô thứ tư là Kế hoạch cá nhân (mở bài kế tiếp).
  - Số bài của dạng đề lấy từ `lessonsByType`, đã loại bài thiếu/lỗi audio.
  - Không có nút Lịch sử trên thanh tiêu đề: chưa có màn Lịch sử (chờ D3).
  - D1, D2 chưa áp dụng (vẫn chữ "AI đề xuất hôm nay").
  - GĐ 2 navigation nội bộ: **xong** (2026-12-15, chưa commit).
    - Ba tab là một destination (`ListeningHomeRoute`); không thêm route, không đổi route cũ. Học vẫn là lối vào.
    - Tab và vị trí cuộn của từng tab nằm trong `ListeningHomeNavState` (rememberSaveable, đặt trên nhánh Loading): giữ khi chuyển tab, khi quay lại từ màn con (kể cả khi Home nạp lại dữ liệu), khi xoay màn và khi process bị tắt.
    - Bộ lọc của danh sách bài (`SessionSetup`) lưu vào `SavedStateHandle`.
    - D1 áp dụng cho 4 màn luyện của Listening (`LISTENING_SESSION`, `CHUNK_DRILL`, `DICTATION`, `QUICK_RESPONSE_SESSION`): ẩn thanh điều hướng chính để không lỡ tay rời phiên; tab nội bộ vốn chỉ ở Home nên không hiện trong màn luyện.
    - Tab Thư viện chưa có ô tìm kiếm/bộ lọc riêng (D4); không thêm dữ liệu giả.
    - Test: `ListeningNavigationTest` (unit), `ListeningHomeTabsTest`, `ListeningNavigationEndToEndTest.theThreeTabs_keepTheirPlace_throughPractice_backAndRecreation`.

- GĐ 4 (phần Thư viện): **xong** (2026-12-15, chưa commit).
  - Tab Thư viện = tiêu đề, ô tìm kiếm, bộ lọc dạng bài / độ khó / chủ đề / trạng thái, số bài khả dụng, danh sách bài, rồi Gói bài nghe. Danh sách dạng đề và chế độ luyện đã bỏ khỏi tab này (vẫn ở Tổng quan).
  - `ListeningLibraryViewModel` chỉ đọc dữ liệu có sẵn (`lessons`, `unavailableLessons`, `attemptsOfMode(EXAM)`, `openSession`); không đổi schema, không sửa nội dung bài.
  - Chỉ liệt kê bài qua readiness check; số bài bị loại được ghi rõ.
  - Trạng thái học: Hoàn thành = đã trả lời mọi câu hiện có của bài trong phiên JLPT; Đang học = có câu đã trả lời hoặc bài nằm trong phiên đang dở; còn lại Chưa học.
  - Tìm kiếm ở tầng giao diện (tối đa vài chục bài): tên bài, tên dạng đề, chủ đề, lời thoại và cách đọc; không phân biệt dấu tiếng Việt, katakana/hiragana, độ rộng ký tự.
  - Bộ lọc và từ khóa lưu trong `SavedStateHandle`.
  - Thời lượng lấy từ pack (đã đối chiếu với tệp Opus khi cài); ẩn nếu bằng 0.
  - Không có nghe thử (chưa có use case).
  - Lọc một dạng bài hiện nút mở màn tạo phiên nhiều bài có sẵn (`ListeningLessonsRoute`).
  - Test: `ListeningLibraryTest` (unit), `ListeningLibraryScreenTest`, `ListeningNavigationEndToEndTest`.

- GĐ 4 (phần Session Setup cho phiên JLPT nhiều bài): **xong** (2026-12-15, chưa commit).
  - Màn `ListeningLessonListScreen`: tên dạng bài (tiếng Nhật + tiếng Việt), mô tả kỹ năng, số bài luyện được (và số bài chưa đủ điều kiện), rồi thẻ thiết lập: Chế độ (Luyện tập / Như đề thi), Độ khó (`DifficultyBand`), Chủ đề (khi có từ 2 chủ đề), Số câu, Tốc độ phát ban đầu, tóm tắt "Phiên gồm n câu", nút "Bắt đầu luyện nghe". Bên dưới vẫn có danh sách bài để luyện riêng một bài.
  - Chỉ có lựa chọn engine hỗ trợ: không thêm chế độ, độ khó hay tốc độ mới. Tốc độ = `PlaybackSpeed` mà `ListeningSessionRules.PRACTICE` cho phép; ở Như đề thi chỉ ghi "1.0x, không đổi được".
  - Số câu: chỉ hiện các mốc `SessionSetup.COUNTS` nhỏ hơn số bài luyện được khớp bộ lọc, cộng "Tất cả (n)". Đổi bộ lọc thì số bài, các mốc và tóm tắt cập nhật; mốc đã chọn mà vượt số bài thì thành "Tất cả" (`SetupPlan`). Độ khó/chủ đề không còn bài luyện được thì bị khóa.
  - Không đủ bài: hai thông báo riêng (dạng bài chưa có bài luyện được / bộ lọc không khớp bài nào), nút Bắt đầu bị khóa.
  - Bắt đầu: vẫn là `ListeningSessionRoute` → `ListeningSessionViewModel.openOrPlan()` như trước. Chạm lần đầu khóa mọi nút bắt đầu và hiện vòng chờ; NavHost chỉ điều hướng khi màn đang `RESUMED` (chặn chạm đôi cả ở Home/Thư viện).
  - Tốc độ ban đầu: tham số `speed` (tùy chọn) của `ListeningSessionRoute`; ViewModel phát `SessionEvent.SpeedChanged` một lần khi vừa lập phiên mới (không áp dụng khi mở lại phiên dở; luật Như đề thi từ chối). Cách ghi tốc độ vào câu trả lời không đổi.
  - Sửa lỗi lập phiên: trước đây bài chưa đủ điều kiện vẫn chiếm chỗ trong `take(count)` rồi mới bị loại, nên phiên có thể ít câu hơn số đã chọn dù còn bài tốt. Nay lọc bài chưa đủ điều kiện trước khi lấy số câu.
  - Không đổi chấm điểm, lưu phiên hay database. Tốc độ đã chọn lưu trong `SavedStateHandle`.
  - Test: `ListeningSessionSetupTest` (unit), `ListeningSessionSetupScreenTest`, `ListeningScreensTest`, `ListeningNavigationEndToEndTest` (chạm đôi chỉ tạo 1 phiên, tốc độ 0.8x được áp dụng).

### GĐ 2: Khung điều hướng ba tab

- Thêm `ListeningTab` và tham số tùy chọn `tab` (mặc định OVERVIEW) cho `ListeningHomeRoute`. Route cũ vẫn chạy.
- `ListeningHomeScreen` thành vỏ chứa `ListeningTabs`.
  - Ban đầu ba tab chỉ chia lại nội dung **đang có**: Tổng quan = banner + resume + kế hoạch; Thư viện = dạng đề + chế độ + gói; Tiến độ = tiến độ + hồ sơ + chẩn đoán.
  - Không đổi ViewModel: cả ba tab đọc cùng `ListeningHomeUiState`.
- Áp dụng D1 nếu được duyệt.
- Test:
  - cập nhật `ListeningNavigationEndToEndTest` và các test Home cho thao tác chọn tab trước khi tìm tag;
  - thêm test giữ tab qua xoay màn hoặc khi process bị tắt.
- Xong khi: mọi test Home và điều hướng xanh, nút Back hoạt động đúng.

### GĐ 3: Tổng quan (Coach)

- `CoachCard` thay `DailyPlanCard` (giữ `PlanTags` và `PlanCallbacks`), `ResumeCard`, hàng `ModeTile`, thẻ tiến độ nhỏ.
- Áp dụng D2 (chỉ đổi chuỗi).
- Trạng thái trống (`StateScaffold`) cho: chưa có gói, có gói nhưng 0 bài luyện được, bản release.
- Test: `ListeningPlanUiTest`, các test Home trống và không có bài sẵn sàng; chụp ảnh Light/Dark.

### GĐ 4: Thư viện (Lab) và Session Setup

- Lưới `TypeTile` (khóa khi 0 bài luyện được), `ModeTile`, `PackSection`.
- `ListeningLessonListScreen` dùng `LessonRow` và `SetupSheet`; giữ `updateSetup` và `onStart`.
- `ChunkListeningListScreen`, `DictationListScreen` dùng `LessonRow`. Không có nút với bài `usable = false`.
- `QuickResponseHomeScreen` dùng `SetupSheet`.
- D4 nếu được duyệt.
- Test: các test danh sách hiện có, readiness (bài hỏng không có nút Bắt đầu), test chọn chế độ.

### GĐ 5: Màn luyện JLPT với Now Playing

- Bố cục mới cho `ListeningSessionScreen`: `NowPlayingPanel` ghim đáy, `AnswerOptionList`, khối trợ giúp, khối sau trả lời với `SegmentTrackList`.
- Không đổi `ListeningSessionViewModel`.
- Kiểm tra kỹ:
  - 5 dạng đề × PRACTICE/EXAM: phần tử bị cấm đúng là bị ẩn;
  - nút Play không đổi vị trí khi đổi trạng thái;
  - `Background`/`Foreground` vẫn tạm dừng và tiếp tục;
  - lỗi lưu, lỗi audio.
- Test: các test phiên hiện có, `SeedLessonsDeviceTest` (35 bài phát được), `ListeningAppAuditTest`.
- Đây là giai đoạn rủi ro cao nhất: tách thành 2 commit (player trước, phần đáp án sau).

### GĐ 6: Chunk, Dictation, Quick Response

- Ba màn dùng `NowPlayingPanel` gọn, `PlaybackGuard`, stepper (Chunk), ô nhập và kết quả (Dictation), đồng hồ vòng (Quick, có số).
- Giữ nguyên các ViewModel.
- Test: các test thiết bị của Chunk, Dictation, Quick; giới hạn 3 lần nghe ở TEST; CHALLENGE ẩn phương án khi tạm dừng; Reduce motion.
- Mỗi màn một commit.

### GĐ 7: Answer Review và Session Summary

- Hero tổng kết, `ResultBadge`, danh sách câu → Review.
- Review: `NowPlayingPanel` gọn, `SegmentTrackList`, tự đánh giá, lưu từ, luyện cụm.
- Tổng kết trong màn của Chunk/Dictation/Quick dùng cùng bố cục hero.
- Test: các test Summary/Review hiện có.

### GĐ 8: Tiến độ (và Lịch sử nếu D3 được duyệt)

- Tab Tiến độ: `StatTile`, hồ sơ kỹ năng nhúng (giữ `ProfileTags`), thẻ chẩn đoán, thống kê theo chế độ, `ContentGapReport`.
- Lịch sử: **chỉ làm nếu D3 = (a) hoặc (b)**.
  - Với (a): query mới + unit test repository + migration test xác nhận schema không đổi.
  - Nếu không được duyệt: bỏ qua, giữ "lịch sử theo tuần" trong Hồ sơ kỹ năng.

### GĐ 9: Hoàn thiện và kiểm định

- Chụp `ListeningAppAuditTest` cho Light/Dark × font 1.0/1.3/2.0, so với baseline GĐ 0.
- TalkBack thủ công trên emulator: tên phần tử, tiếng Nhật đọc bằng giọng Nhật.
- Kiểm tra độ tương phản bằng Accessibility Scanner (hoặc tính tay theo token).
- Chạy toàn bộ: unit, lint, connected, Python.
- Cập nhật `LISTENING_UI_AUDIT.md` mục "hiện trạng" và ghi chú phát hành.

## Phụ thuộc chưa sẵn sàng (không làm trong đợt này)

| Hạng mục | Thiếu gì | Ghi chú |
|---|---|---|
| Lịch sử phiên | query liệt kê phiên (D3) | không đổi schema nếu làm (a) |
| Mini-player toàn cục, phát nền, điều khiển màn khóa | player dùng chung, `MediaSessionService`, quyền `FOREGROUND_SERVICE` | mâu thuẫn luật thi (dừng khi rời màn); cần quyết định sản phẩm riêng |
| Xem lại Chunk/Dictation ngoài màn của chúng | route và truy vấn theo `requestId` cho các mode này | |
| Ảnh bìa bài nghe | dữ liệu ảnh trong pack | chỉ 発話表現 có hình |
| Nội dung cho bản release | bài đã duyệt (`APPROVED`) + quy trình đóng gói | cần reviewer; release hiện 0 bài |

## Rủi ro và cách giảm

| Rủi ro | Giảm thiểu |
|---|---|
| Mất testTag → hàng trăm test hỏng | checklist GĐ 0; component mới nhận `Modifier.testTag` từ màn gọi |
| Ba tab đổi cách tìm phần tử trong test | helper chung `openListeningTab(tab)` trong androidTest |
| Lộ điều khiển bị cấm ở EXAM | test cho cả 5 dạng × 2 chế độ ở GĐ 1 và GĐ 5 |
| Nút phát nhảy vị trí, bấm trượt | kích thước cố định, test vị trí trước/sau khi đổi trạng thái |
| Hiểu nhầm "AI" | D2; giữ câu "tính trên máy" |
| Tương phản kém ở Dark | chỉ dùng `colorScheme`; kiểm GĐ 9 |
| Màn trống ở release | GĐ 3 thiết kế riêng trạng thái trống cho release |
| Phình phạm vi sang logic | mỗi PR liệt kê file đổi; mọi thay đổi ngoài `feature/listening` và navigation phải có lý do ghi rõ |

## Ước lượng thứ tự và quy mô

| GĐ | Quy mô | Rủi ro |
|---|---|---|
| 0 | nhỏ | thấp |
| 1 | vừa | thấp |
| 2 | vừa | trung bình (test điều hướng) |
| 3 | vừa | thấp |
| 4 | vừa | trung bình |
| 5 | lớn | **cao** |
| 6 | lớn | trung bình |
| 7 | vừa | thấp |
| 8 | nhỏ–vừa | thấp (không tính Lịch sử) |
| 9 | vừa | thấp |
