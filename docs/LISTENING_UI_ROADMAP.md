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
| D2 | Đổi nhãn "AI đề xuất hôm nay" thành "Gợi ý hôm nay"? | **Đã chốt 17/12/2026: "Lộ trình hôm nay"**, đã áp dụng | GĐ 3 |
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
  - D1, D2 chưa áp dụng lúc đó (D2 áp dụng ngày 17/12/2026: "Lộ trình hôm nay").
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

- GĐ 5 (phần Audio Player): **xong** (2026-12-15, chưa commit).
  - Mapping state → UI: `PlaybackState.status` IDLE/LOADING/READY/PLAYING/ENDED/ERROR → huy hiệu `ListeningPlaybackStatus` (Đang tải / Đang phát / Tạm dừng / Đã phát xong / Lỗi) và nút lớn 64 dp; `positionMs`/`durationMs` của player → thanh tua và hai mốc thời gian (không đoán thời lượng: chưa biết thì "–:––"); `speed` của máy trạng thái → nút tốc độ (menu, chỉ các mức `allowsSpeed`).
  - Mapping event: Phát → `play()`, Tạm dừng → `pause()`, Nghe lại → `replay()` (`SessionEvent.Replay`), tua → `seekTo(vị trí thật = tỉ lệ × durationMs)`, tốc độ → `setSpeed` (`SessionEvent.SpeedChanged`), lỗi → `retryAudio`/`skip`. Không timer, không waveform (pack không có dữ liệu biên độ).
  - Player phiên JLPT (`PlayerCard`) dùng `ListeningAudioControls` (thêm `ListeningAudioTags` để giữ tag cũ `listening_play`, `listening_seek`…). Như đề thi: không tua (thanh chỉ đọc), không nghe lại, không đổi tốc độ.
  - Nút câu thoại / cụm / phương án: icon + trạng thái, cao ≥ 48 dp; chỉ clip đang nạp trong player hiện "đang phát" (`segmentPlayState`).
  - `PlaybackProgress` (Chunk, Dictation, Quick Response, Answer Review) dùng cùng thanh tiến độ và huy hiệu. Nút phát chính của 4 màn này có icon, ≥ 48 dp; logic giữ nguyên.
  - Giới hạn engine (không sửa): `PlaybackState` không có `playWhenReady`, nên LOADING không phân biệt "đang buffer khi phát" với "đang chuẩn bị, chưa phát". Màn phiên tự quyết (`loadingPlays`): trước lần Phát đầu, LOADING hiện nút Phát. Muốn chính xác ở mọi màn: thêm cờ `playRequested` vào `PlaybackState` (thay đổi engine, chờ duyệt).
  - Test: `ListeningAudioPlayerUiTest` (mọi trạng thái, hành động với giá trị thật, chạm thật không bị che, hit target, recomposition không gọi hành động, chỉ clip đang phát hiện Playing), `SeedLessonsDeviceTest` (audio thật offline, mọi bài JLPT: phát/dừng/tiếp/nghe lại/tua/tốc độ; mọi chunk drill…).

- GĐ 5 (phần màn luyện năm dạng JLPT): **xong** (2026-12-15, chưa commit).
  - Bố cục chung (`ListeningSessionScreen`): header riêng không cuộn (nút Thoát phiên, "Bài n/N", chế độ, thanh tiến độ); thân cuộn (dạng đề + độ khó + tên bài, hướng dẫn, hình 発話表現, player GĐ 5, câu hỏi và phương án, lời thoại theo quy tắc cũ, phần nhận xét sau trả lời); thanh hành động cố định ở đáy, nằm dưới nội dung chứ không đè (Nộp câu trả lời / Đang lưu / Bài tiếp theo).
  - App bar chung ẩn riêng ở màn này (`AppScreen.ownsTopBar`, chỉ `LISTENING_SESSION`); nút Back hệ thống vẫn như cũ. Thoát không mất bài: phiên vẫn được lưu để học tiếp như trước.
  - Phương án: `ListeningAnswerOption` cho mọi dạng, đúng số phương án của nội dung (3 hoặc 4). Trạng thái mặc định / đã chọn / đúng / chưa đúng / đáp án đúng / bị khóa, mỗi trạng thái có icon và chữ (không chỉ màu); khi bị khóa có dòng giải thích.
  - Theo dạng: 課題理解 hiện câu hỏi và phương án in sẵn theo schema; ポイント理解 đặt câu hỏi trọng điểm lên đầu, chữ lớn; 概要理解 không hiện câu hỏi, chữ phương án hay lời thoại trước khi trả lời (theo quy tắc cũ); 発話表現 hình giữ tỉ lệ, không crop (Fit, tối đa 360 dp), chạm hoặc "Phóng to" mở toàn màn hình, chụm hai ngón để zoom (1x–4x); 即時応答 và các dạng phương án đọc: nút nghe tròn 48 dp nằm cạnh, ngoài vùng chọn đáp án; nghe không chọn đáp án.
  - Không đổi: đáp án, chấm điểm, giới hạn nghe lại, thứ tự phát, thời điểm hiện lời thoại, cách lưu attempt, session engine.
  - Test: `ListeningPracticeTypesDeviceTest` (25 bài JLPT thật của gói seed, năm dạng, player thật, offline: bố cục, quy tắc từng dạng, số phương án, nút nghe tách khỏi đáp án, chọn, nộp, trạng thái sau chấm, đúng 1 attempt mỗi bài), `ListeningPracticeLayoutTest` (trạng thái bằng chữ, 3/4 phương án, cỡ chữ 200%: cuộn được, thanh hành động không che phương án).

- GĐ 6 (phần Chunk Listening): **xong** (2026-12-15, chưa commit).
  - Thanh bước theo engine thật (`ChunkStep`): Từng cụm → Ghép cụm (chỉ khi bài có nhóm) → Nghe chậm (bước 3 tùy chọn của engine) → Cả câu → Câu mới (chỉ khi có transfer exercise). Đánh số theo các bước bài thật sự có ("Bước n/N"); mỗi bước ghi Đã xong / Đang làm / Chưa tới. Engine không đổi.
  - Thẻ cụm: số thứ tự, player dùng chung (`ListeningAudioControls`, không tua, chọn tốc độ qua menu), chữ tiếng Nhật và nghĩa chỉ mở sau khi đã nghe và bật công tắc (mặc định tắt, như logic cũ), trạng thái đang phát, Hiểu rồi / Chưa chắc.
  - Dải "Các cụm trong câu": cụm đang làm có khung, cụm đang phát có icon và "Đang phát", cụm đã tự đánh giá có ✓ hoặc ?.
  - Ghép cụm phát đúng khoảng timestamp của nhóm (`ChunkMap.rangeOf`); bài thiếu audio của cụm vẫn bị chặn như trước (`CHUNK_WITHOUT_AUDIO`), không thay bằng audio cả bài.
  - Cả câu: player, chữ cả câu theo công tắc, câu hỏi kiểm tra bằng `ListeningAnswerOption`. Câu mới: chỉ khi ngân hàng có transfer; chữ ẩn đến khi trả lời.
  - Test: `ChunkListeningScreensTest` (bước, trạng thái, menu tốc độ, đáp án, ảnh sáng/tối), `SeedLessonsDeviceTest` (5 drill thật, offline: mỗi cụm/nhóm/câu/câu mới phát đúng độ dài khoảng của nó ±250 ms, thanh bước đúng bước engine, bật/tắt chữ, số attempt lưu đúng bằng số mục).

- GĐ 6 (phần Dictation): **xong** (2026-12-15, chưa commit).
  - Bố cục: tiêu đề câu + thanh tiến độ → player dùng chung (không tua; tốc độ theo điều kiện, mọi tốc độ sau khi trả lời; trạng thái Đang phát / Tạm dừng / Đã phát xong) → hướng dẫn ngắn → ô nhập tiếng Nhật → kết quả → lời thoại, bản dịch, cách viết tương đương → thanh hành động cố định (Kiểm tra / Tiếp tục / Làm lại – Xong) nằm ngoài vùng cuộn, nên luôn ở trên bàn phím (app đã có `imePadding`).
  - Ô nhập giữ `TextFieldValue` riêng (`rememberSaveable`): cụm kana đang gõ không bị ghi đè khi state từ ViewModel về trễ; giữ qua xoay màn hình; ViewModel vẫn lưu cho trường hợp process bị hủy. Tắt autocorrect.
  - Kết quả lấy nguyên từ `DictationChecker`: hai điểm số thật, dấu từng ký tự, số đoạn Đúng (đếm chuỗi dấu đúng) / Thiếu / Sai / Thừa / Khác cách viết / "Chưa đủ dữ liệu để kết luận" (lỗi UNKNOWN, không bao giờ gọi là lỗi nghe), danh sách lỗi kèm bằng chứng. Cách viết tương đương lấy từ `DictationTarget` (cách đọc, biến thể đã kiểm định). Không so chuỗi trong UI, không đổi normalization/tokenization/edit distance.
  - Test: `DictationScreensTest` (14: gõ kana rồi kanji, state về trễ, khôi phục state, cửa sổ thấp như khi có bàn phím, đếm đoạn, lỗi chưa phân loại, bản dịch, ảnh sáng/tối), `DictationAppDeviceTest` (app thật, offline, audio thật: nghe, nghe lại, bàn phím mềm mở, nút Kiểm tra ở trên bàn phím, xoay ngang rồi dọc vẫn giữ chữ và số lần nghe, nộp, lưu attempt, sang câu tương tự với ô trống, quay lại danh sách).

- GĐ 6 (phần Quick Response): **xong** (2026-12-15, chưa commit).
  - Bố cục: "Câu n/N" + dạng bài (Phản hồi tức thời) + chế độ + thanh tiến độ → thẻ "Câu nói" (nút phát/tạm dừng lớn, thứ tự phát Câu nói → Phương án 1 → 2 → 3 theo hàng đợi thật với Đã xong / Đang phát / Chưa tới, thanh vị trí, số lần nghe, menu tốc độ khi chế độ cho phép, đồng hồ Thử thách) → các phương án → thanh hành động cố định (Trả lời ở chế độ Cơ bản; gợi ý "chạm là trả lời" ở chế độ một chạm; Câu tiếp).
  - Phương án dùng `ListeningAnswerOption` (số, chữ khi chế độ in chữ, đã chọn, "Đang đọc"); nút nghe riêng nằm ngoài vùng chọn và chỉ có khi engine cho nghe riêng (đang trả lời, lượt nghe không giới hạn = Cơ bản). Ba chế độ dùng chung component, render theo state.
  - Đồng hồ chỉ đọc `remainingMs` của ViewModel (bắt đầu sau phương án cuối, như cũ); không tạo countdown, không đổi giới hạn nghe, chấm điểm, thời gian phản hồi hay cách chuyển câu (vẫn bấm Câu tiếp). Không hiện transcript trước khi trả lời (không chế độ nào cho phép).
  - Test: `QuickResponseScreensTest` (thứ tự phát, đang đọc, nghe phương án không chọn, chế độ không có nút nghe riêng, màn hình nhỏ 320×480 dp, kết quả sai/đúng, ảnh sáng/tối), `SeedLessonsDeviceTest` (audio thật: phiên 5 câu bấm từ màn hình, tạm dừng/tiếp tục phiên, thứ tự phát theo hàng đợi; Thử thách: đồng hồ thật chỉ chạy khi đã nghe xong, chạm một lần là trả lời, thời gian phản hồi được lưu và không vượt giới hạn).
- GĐ 7 (Answer Review và Session Summary): **xong** (2026-12-16, chưa commit).
  - Answer Review (dùng chung trong phiên và màn xem lại), theo thứ tự ưu tiên:
    1. Đúng/sai bằng chữ và icon, kèm câu hỏi và trợ giúp đã dùng.
    2. Đáp án đã chọn.
    3. Đáp án đúng. Cả hai dùng `ListeningAnswerOption` (không bấm được), có nút nghe riêng và bản dịch nếu có.
    4. Giải thích: chỉ phần nội dung bài có (`explanationVi`, ghi chú của đáp án đúng); với phương án khác, chỉ liệt kê phương án có giải thích riêng. Không còn câu "chưa có giải thích riêng".
    5. Lời thoại có audio cả bài (Nghe lại toàn bài, Luyện theo cụm, vị trí, tốc độ) và audio từng câu, từng cụm.
    6. Dẫn chứng: chỉ khi `evidenceUtterances` trỏ đúng câu có trong lời thoại. Câu đó được đánh dấu và trích lại kèm nút nghe.
    7. Công tắc bản dịch: chỉ hiện khi bài có bản dịch.
    8. Từ vựng và ngữ pháp: từ điển của app như cũ.
    9. Khó khăn tự ghi nhận.
    10. Màn xem lại có thanh cố định: "Câu tiếp theo" (câu kế tiếp của cùng phiên, theo vị trí; câu mới thay câu cũ nên Back vẫn về tổng kết) hoặc "Về tổng kết" ở câu cuối. Trong phiên, nút Câu tiếp vẫn là nút của phiên.
  - Session Summary:
    - Lời chúc nhẹ khi xong, hoặc "Phiên chưa hoàn thành" (đã trả lời x/N, có thể tiếp tục từ trang Nghe hiểu). Lấy từ `session.status`.
    - Bốn ô số liệu thật: số câu hoàn thành, số câu đúng, tỷ lệ đúng ("—" khi chưa trả lời câu nào), thời gian luyện.
    - Độ chính xác lần đầu chỉ khi có câu làm lần đầu.
    - Theo dạng bài: chỉ đếm, kèm câu "chưa đủ để đánh giá năng lực".
    - Trợ giúp, khó khăn tự ghi nhận, từng câu (nhãn Đúng/Chưa đúng).
    - "Gợi ý tiếp theo": mục đầu tiên chưa làm của kế hoạch hôm nay mà recommender đã lưu. Chỉ đọc kế hoạch, không tạo mới; không có kế hoạch thì ẩn. Mở bằng `openPractice` như thẻ kế hoạch ở Home.
    - Thanh cố định: "Về tổng quan" (về Home có sẵn trong back stack, chuyển sang tab Tổng quan; không có thì mở Home) và "Tiếp tục luyện" (quay lại nơi bắt đầu, như nút Xong cũ).
    - Không có điểm, badge, streak hay XP.
  - Không đổi DB, cách chấm, cách lưu attempt, engine hay recommender. Không thêm route mới; điều hướng chỉ trong Listening.
  - Test:
    - Unit `ListeningReviewTest`: phiên chưa xong, đếm theo dạng, gợi ý từ kế hoạch đã lưu (đọc, không lưu lại), câu tiếp theo theo vị trí.
    - `ListeningReviewScreensTest`: sai/đúng; dữ liệu thiếu thì ẩn section; Câu tiếp theo / Về tổng kết; tổng kết đầy đủ; tổng kết chưa xong hoặc rỗng; ảnh sáng/tối trong `qa/review`.
    - `ListeningNavigationEndToEndTest` (app thật): tổng kết đọc từ attempt vừa lưu, mở xem lại, Câu tiếp theo, Back về tổng kết, Tiếp tục luyện, Về tổng quan đến tab Tổng quan.
- GĐ 8 (Tiến độ và Lịch sử luyện nghe): **xong** (2026-12-16, chưa commit).
  - Chỉ dùng dữ liệu có sẵn (`attemptsBetween`, hồ sơ kỹ năng, kế hoạch hôm nay đã lưu). Không có bảng mới, không đổi schema, thuật toán năng lực hay recommender. Mọi số liệu chỉ thuộc Listening.
  - Tab Tiến độ:
    - Chọn khoảng: 7 ngày, 30 ngày, Tất cả.
    - Số liệu: thời gian luyện (thời gian ở foreground, không có thì lấy thời gian phản hồi, như phần tổng kết), bài đã luyện kèm số câu trả lời, tỷ lệ đúng trên các câu có đáp án ("—" khi chưa có), đúng lần đầu không trợ giúp.
    - Biểu đồ thời gian luyện: dùng `DailyBarChart` có sẵn (Canvas, không thêm thư viện). Theo ngày; "Tất cả" theo tuần, tối đa 12 tuần. Có empty state, màu theo theme sáng/tối, mô tả cho TalkBack.
    - Hồ sơ 8 kỹ năng: chỉ hiện mức; "Chưa đủ dữ liệu" khi bằng chứng còn ít. Không hiện điểm hay xác suất. Ghi rõ là tính trên toàn bộ lịch sử.
    - Gợi ý cải thiện: các mục chưa làm của kế hoạch hôm nay, kèm lý do; không có thì ẩn.
    - Lối vào Lịch sử và Phân tích nguyên nhân lỗi (đã có từ trước).
  - Lịch sử (route mới `ListeningHistoryRoute`, chỉ đọc):
    - Gom các attempt đã lưu thành từng mục: mỗi phiên một mục; ngoài phiên thì gom theo chế độ, bài và ngày.
    - Nhóm theo ngày (Hôm nay, Hôm qua, dd/MM/yyyy), mới nhất trước. Mỗi mục có loại bài hoặc chế độ, tên bài, số câu, thời gian, kết quả (Đúng a/b, hoặc "Tự đánh giá" khi không có đáp án để chấm).
    - LazyColumn cho danh sách dài.
    - Chỉ mở được khi đã có màn: phiên JLPT và Quick Response mở Tổng kết phiên; một câu JLPT ngoài phiên mở Xem lại câu trả lời; Chunk và Dictation không bấm được.
    - Không xoá gì.
  - Test:
    - Unit `ListeningProgressTest`: không có dữ liệu, một tuần, Tất cả theo tuần (có giới hạn), cách nhóm lịch sử, 300 phiên, ViewModel đổi khoảng và chỉ đọc.
    - `ListeningProgressScreensTest`: chưa có dữ liệu (8 kỹ năng đều "Chưa đủ dữ liệu", không có biểu đồ), ít dữ liệu, lịch sử rỗng / theo ngày / 400 phiên, ảnh sáng/tối trong `qa/progress`.
    - `ListeningNavigationEndToEndTest` (app thật): Tiến độ → Lịch sử → Tổng kết phiên → Back → Back về tab Tiến độ.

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
- **Đã làm (16/12/2026):** UI QA cho 12 nhóm màn trên 5 biến thể (Light/Dark, cỡ chữ 1.3/2.0, màn 360 dp) bằng `ListeningUiQaDeviceTest` và `ListeningStatesQaScreenshotTest`. Đã sửa: nhãn công tắc, skeleton cho mọi trạng thái tải, bỏ phần lặp trong Answer Review khi đang ở trong phiên. Kết quả và việc còn lại (TalkBack thủ công, đo tương phản) nằm trong `LISTENING_UI_QA_REPORT.md`.
- **Regression cuối (17/12/2026):** so với bản trước redesign `e56679e` bằng cách cài đè từ bản cũ, giữ dữ liệu. Kết quả:
  - DB và tệp nội dung giống byte; `domain/`, `data/` và schema không đổi;
  - kỹ năng, chẩn đoán và kế hoạch tính ra giống bản cũ;
  - 35 bài chạy được với audio thật ở cả hai bản;
  - toàn bộ 606 test thiết bị: 0 lỗi, 3 test tùy chọn không chạy; 887 unit test đạt;
  - chạy offline, không có VOICEVOX.

  Chi tiết: `LISTENING_UI_QA_REPORT.md` mục 9, `LISTENING_UI_RELEASE_NOTES.md`.
- **Phase 8, Final UI Completion (17/12/2026):** redesign 5 route còn lại, Listening đạt 14/14 route cùng giao diện:
  - danh sách Chunk và danh sách Dictation: phần đầu màn có glyph 句/書, ô số liệu (`ListeningStatTile`) chỉ lấy từ câu trả lời đã lưu, thẻ bài `ListeningLessonItem` bấm cả thẻ, có độ khó, nhãn trạng thái và lý do khi bài không dùng được;
  - trang chủ Quick Response: thẻ tiếp tục phiên (`ListeningCoachCard`), một thẻ thiết lập (chế độ, tình huống, số câu), nút `ListeningPrimaryButton`, phân tích bằng ô số liệu và nhãn trạng thái;
  - Hồ sơ kỹ năng chi tiết: tóm tắt (số kỹ năng đủ dữ liệu, số câu trả lời đã dùng), mỗi kỹ năng một thẻ có nhãn mức, không hiện xác suất;
  - Phân tích nguyên nhân: tóm tắt số giả thuyết, nhóm theo trạng thái, trạng thái bằng `ListeningStateBadge` (biểu tượng + chữ).
  - Component dùng chung mới: `ListeningStatTile`/`ListeningStatRow` (thay hai bản `StatTile` riêng ở Tiến độ và Tổng kết), `ListeningScreenHeader`; `ListeningLessonItem` thêm `onClick`/`actionHint`.
  - Thiết lập phiên theo hành vi đã duyệt: chip số câu lớn hơn số bài sẵn sàng bị khóa, có câu giải thích; nếu số đã chọn vượt số bài (sau khi đổi bộ lọc) thì hiện cảnh báo, phiên chỉ gồm số bài có thật, không nhân bản bài.
  - Đổi "AI đề xuất hôm nay" thành "Lộ trình hôm nay" (D2).
  - Không đổi domain, DB, schema, cách chấm, dữ liệu hay audio.
- **Chưa làm:** TalkBack thủ công; đo tương phản bằng công cụ; duyệt nội dung 35 bài; cấu hình ký bản release.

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
