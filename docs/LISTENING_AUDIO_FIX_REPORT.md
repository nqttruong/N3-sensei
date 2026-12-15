# Báo cáo sửa lỗi audio của chức năng Nghe

Ngày: 2026-12-12. Kiểm thử trên emulator Pixel_8 (`emulator-5554`, Android 14, chế độ máy bay). Không dùng thiết bị thật.

Cách đánh dấu: **PASS** chỉ khi đã thử thực tế trên emulator, có log `N3Audio` hoặc trạng thái AudioTrack (`dumpsys media.audio_flinger`). Build thành công không được tính là bằng chứng audio hoạt động.

Giới hạn của cách kiểm: emulator chạy `-no-audio` nên không ai nghe bằng tai. "Phát được" nghĩa là:
- ExoPlayer ở trạng thái PLAYING;
- có một AudioTrack *active* đang ghi khung âm thanh;
- vị trí phát tăng theo thời gian;
- file và đoạn cắt có tín hiệu thật (đo bằng ffmpeg, mục 5).

## 1. Nguyên nhân gốc của từng lỗi

| # | Lỗi người dùng thấy | Nguyên nhân gốc (đã xác minh) |
|---|---|---|
| 1 | Audio không nghe được, nút Phát không bấm được | "Bộ bài mẫu" (fixture, nút "Nạp bộ bài mẫu" của bản debug) khai báo 5 file `audio/dev-*.opus` **không tồn tại** (fixture viết tay, checksum giả). App vẫn mở bài như bài dùng được. Bấm Phát thì ExoPlayer báo `ERROR_CODE_IO_FILE_NOT_FOUND` (logcat: `FileNotFoundException: listening-dev-fixture/audio/dev-task-0001.opus`). Màn hình vừa ghi "Nhấn Phát để nghe bài." vừa khóa nút Phát. |
| 2 | Không biết audio là VOICEVOX hay mock | (a) Gói đi kèm bản debug duy nhất là `sample-listening-mock-v1`: 15 file **âm tổng hợp**, không phải giọng nói. Chỉ tiêu đề gói ghi "(audio mock)", màn luyện không nói gì. (b) Gói mock và gói giọng thật dựng từ **cùng bản nháp b001 nên trùng 6 mã bài**. App từ chối gói thứ hai (`ID_OF_ANOTHER_PACK`): đã cài gói mock thì không cài được gói giọng thật cho 6 bài đó, và không có chức năng gỡ gói. |
| 3 | Nút từng câu/cụm/phương án "bấm không phản hồi" | (a) Nút chỉ khởi động lại clip, không có tạm dừng/nghe tiếp. Nhãn "Đang phát" vẫn còn khi đã tạm dừng. (b) **Bố cục nhảy**: khi một câu bắt đầu phát, thẻ player đổi từ thanh tua sang dòng "Đang phát đoạn". Lời thoại bên dưới bị đẩy lên khoảng 95 px, nên lần chạm thứ hai (để dừng) rơi vào chỗ khác. Đã đo trên emulator: nút từ y=1104 nhảy lên y=1009. |
| 4 | Luyện cụm / Chép chính tả không có lỗi hiển thị | Hai màn này không hiển thị trạng thái lỗi của player. File thiếu thì nút Phát im lặng. Chép chính tả còn **tính một lượt nghe** trước khi biết audio có phát được không. |
| 5 | Tạm dừng rồi bấm Phát ở Luyện cụm / Chép chính tả | Phát lại từ đầu và tính thêm một lượt nghe, thay vì nghe tiếp. |
| 6 | "Nghe lại toàn bài" trong màn giải thích | Gọi `play()`, tức phát tiếp từ vị trí cũ (ví dụ giữa hội thoại), không phát từ đầu. |
| 7 | Nút Phát xám trong lúc trả lời | Ở pha ANSWERING, nút Phát bị khóa nằm cạnh "Nghe lại", trông như bấm được. Thanh tiến độ là của phần cuối (phương án 3) nhưng nhãn không nói phần nào. |
| 8 | Thông báo "Hãy cài lại gói" không có tác dụng | Cài lại cùng phiên bản trả về "đã có trên máy, không có gì thay đổi" và không chép lại file bị mất. |
| 9 | Không truy vết được | Player không có log nào (audio id, URI, đoạn cắt, trạng thái, mã lỗi). |

Đã kiểm và **không phải lỗi**:
- Định dạng: Ogg Opus 48 kHz mono, Android phát được.
- Đường dẫn `file:` và `asset:///`.
- Một player cho mỗi màn, giải phóng ở `onCleared`.
- Audio focus và ngắt khi rút tai nghe.
- Đoạn cắt (`ClippingConfiguration`) trên file Opus: thời lượng clip đo được khớp với mốc trong gói.

## 2. Danh sách nút phát đã kiểm

| Vị trí | Trước khi sửa | Sau khi sửa |
|---|---|---|
| Luyện nghe 5 dạng: Phát / Tạm dừng / Tiếp tục | Bài fixture: nút khóa, không lý do | Thiếu file: thẻ "File audio của bài không có trên máy…" kèm Bỏ qua, không có nút Phát. Lỗi khác: mã lỗi, Thử lại, Bỏ qua |
| Nghe lại (toàn câu hỏi) | Hoạt động | Hoạt động (PASS) |
| Tua (Slider) | Hoạt động theo từng phần | Hoạt động. Nhãn cho biết phần nào ("Phần 3/5 · Hội thoại") |
| Tốc độ 0.75–1.25x | Hoạt động | Hoạt động (PASS) |
| Nút "Nghe câu" (lời thoại) | Chỉ phát lại, bố cục nhảy | Phát / Tạm dừng / Nghe tiếp ngay trên nút, bố cục không đổi |
| Chip cụm | Chỉ phát lại | Như trên, chip được chọn khi đang phát hoặc tạm dừng |
| "Nghe" phương án (発話表現, 即時応答) | Chỉ phát lại | Phát / Tạm dừng / Nghe tiếp |
| Màn giải thích: Nghe lại toàn bài | Phát tiếp từ vị trí cũ | Phát từ đầu; chỉ phát tiếp nếu người học vừa tạm dừng ở đây (nhãn "Nghe tiếp") |
| Màn giải thích: Luyện theo cụm | Hoạt động | Hoạt động, có thanh tiến độ thật |
| Phản xạ tức thời: Nghe, Nghe lại câu nói, Nghe phương án | Không có tiến độ, nút không trạng thái | Có thanh tiến độ; nút câu/phương án có trạng thái |
| Luyện cụm: Nghe cụm / ghép / câu / câu mới | Không báo lỗi; tạm dừng rồi Phát thì phát lại và tính lượt | Báo lỗi; tạm dừng → "Nghe tiếp" (cùng một lượt) |
| Chép chính tả: Phát câu | Không báo lỗi; tính lượt nghe dù audio không phát | Kiểm audio trước khi tính; "Nghe tiếp" không tính lượt mới |
| Luyện nghe cá nhân hóa ("AI đề xuất hôm nay" → Mở bài) | Mở đúng màn | Mở đúng màn và phát được (PASS) |

Mọi nút đều có `onClick` gọi tới ViewModel. Không tìm thấy nút nào chỉ có giao diện mà không có chức năng. Lỗi nằm ở trạng thái, ở file thiếu và ở bố cục nhảy.

## 3. File đã sửa

**Android:**
- Player:
  - `app/audio/Media3ListeningAudioPlayer.kt`: log `N3Audio` (hàng đợi với id, file, đoạn cắt; mỗi lần đổi trạng thái kèm vị trí, thời lượng, tốc độ; lỗi kèm mã Media3, id và URI); `missingSources()` kiểm file `asset:///` và `file:` ngoài main thread;
  - `domain/listening/player/ListeningAudioPlayer.kt`: thêm `missingSources()` và `PlaybackState.fileMissing`.
- Kiểm tra bài:
  - `domain/listening/session/ListeningTypeSpec.kt`, `chunk/ChunkDrillPlan.kt`, `dictation/DictationPlan.kt`: lý do mới `AUDIO_FILE_MISSING`;
  - `feature/listening/ListeningLessonAudio.kt`: `files`, `filesMissing()`, `mockAudio`.
- UI phát:
  - `feature/listening/ListeningPlaybackControls.kt` (mới): trạng thái nút từng đoạn (Sẵn sàng / Đang tải / Đang phát / Tạm dừng / Lỗi), `SegmentButton` với chiều rộng tối thiểu cố định, `ChunkChip`, `PlaybackProgress` dùng vị trí và thời lượng thật của player, `AudioErrorText`;
  - `ListeningSessionComponents.kt`: bố cục thẻ player cố định, lỗi kèm lý do, ẩn Phát khi lỗi hoặc đang trả lời, "Phát lại từ đầu", nhãn audio mock.
- ViewModel và màn hình:
  - `ListeningSessionViewModel.kt`, `ListeningSessionScreen.kt`;
  - `ListeningAnswerReview.kt`, `ListeningAnswerReviewScreen.kt`;
  - `QuickResponseViewModel.kt`, `QuickResponseScreen.kt`;
  - `ChunkDrillViewModel.kt`, `ChunkDrillScreen.kt`;
  - `DictationViewModel.kt`, `DictationScreen.kt`.
- Nhận biết gói mock:
  - `domain/listening/ListeningContentModels.kt`: `ListeningPackInfo.mockAudio` đọc từ `generator.tts.provider`;
  - `ListeningHomeViewModel.kt`, `ListeningHomeScreen.kt`;
  - `ListeningLessonListViewModel.kt`, `ListeningLessonListScreen.kt`: nhãn "Audio mock".
- Sửa chữa gói:
  - `data/importing/ListeningArchiveImporter.kt`: cài lại đúng gói cùng phiên bản (cùng `pack.json`) sẽ chép lại file thiếu hoặc sai kích thước, không động vào database;
  - `domain/repository/ListeningRepositories.kt`: kết quả `REPAIRED`.
- `res/values/strings.xml`: chuỗi trạng thái và lỗi mới. Nhãn nút fixture đổi thành "Nạp bộ bài mẫu không có audio (chỉ bản debug, để thử giao diện)". Bỏ chuỗi `listening_audio_error` không còn dùng.
- `app/src/debug/assets/listening-packs/qa-nemo-voice-v2.n3lpack` (mới, **chỉ bản debug**, 1,7 MB): 10 bài giọng thật VOICEVOX Nemo, gói thử chưa duyệt.

**Test:**
- `test/.../ListeningAudioAvailabilityTest.kt` (mới, 6 test);
- `FakeListeningStore.kt`: `RecordingPlayer(missingFiles)`;
- `ListeningArchiveImporterTest.kt`: test sửa chữa;
- androidTest: `ListeningScreensTest.kt` (test mới, cập nhật test lỗi audio), `ListeningReviewScreensTest.kt`, `ListeningArchiveInstallTest.kt`.

**Pipeline (`tools/listening_ai`):**
- `pack.py` và `listening_pack/archive.py`: thêm hai tùy chọn, **chỉ cho gói thử** (gói production bị từ chối):
  - `--qa-practice`: bài chép chính tả và luyện cụm tối thiểu trên mỗi câu có audio;
  - `--id-suffix`: đổi mã bài và câu hỏi để không trùng gói khác.
- `tests/test_pack.py`: thêm 2 test.
- `audio_audit.py` (mới): kiểm audio của gói mà không tin metadata.

## 4. Tổng số bài nghe

| Gói | Có trong | Bài | Ghi chú |
|---|---|---|---|
| `qa-nemo-voice` v2 | debug | 10 (2 mỗi dạng) + 57 bài chép chính tả + 21 bài luyện cụm | Giọng thật VOICEVOX Nemo; bản nháp **chưa duyệt** |
| `sample-listening-mock` v1 | debug | 15 | Âm tổng hợp (mock), giữ lại cho test tự động |
| `listening-dev-fixture` | debug | 5 | Không có file audio (chỉ để thử giao diện) |
| Bản release | release | **0** | `mergeReleaseAssets`: không có gói, file audio, mock hay fixture nào |

Ngân hàng bài **đã duyệt vẫn là 0**, nên chưa có gói production và chưa có audio production.

## 5. File audio: tổng số, hợp lệ, thiếu hoặc lỗi

Lệnh: `python3 tools/listening_ai/audio_audit.py <gói…>`. Script giải nén, kiểm kích thước và sha256, `ffprobe` (codec, thời lượng), độ to bằng `volumedetect`, rồi cắt từng clip câu/cụm/phương án theo mốc và đo độ to của từng clip.

| Gói | File khai báo | Hợp lệ | Thiếu | Lỗi | Im lặng | Clip (câu/cụm/phương án) | Clip im lặng / ngoài file | Thời lượng | Dung lượng |
|---|---|---|---|---|---|---|---|---|---|
| qa-nemo-voice v2 | 10 | **10** | 0 | 0 | 0 | 126 | 0 / 0 | 488,8 s | 1,69 MB |
| sample-listening-mock v1 | 15 | 15 (mock) | 0 | 0 | 0 | 134 | 0 / 0 | 479,4 s | 1,81 MB |
| listening-dev-fixture | 5 | 0 | **5** | — | — | 33 | — | — | — |

Định dạng: Ogg Opus 48 kHz mono, khoảng 28 kb/s. Gói giọng thật có nguồn `provider: voicevox`; audio tạo bằng VOICEVOX Nemo 0.26.0, CPU, `127.0.0.1:50021` (xem `tools/listening_ai/AUDIO.md`). Kiểm độ to chỉ phân biệt có tín hiệu hay im lặng; âm mock cũng "có tín hiệu", nên app nhận biết mock qua metadata của gói.

Audio từng câu và từng cụm (Task 4):
- Là **đoạn cắt từ file bài** theo mốc. Mốc cụm lấy từ mora thật của engine (47/49 cụm), 2 cụm là ước lượng.
- 126/126 clip nằm trong file và có tín hiệu.
- Trên emulator, mỗi lần bấm phát đúng đoạn tương ứng. Ví dụ `c5-1` 30552–31479 ms (927 ms) và `u6` 33890–37670 ms.
- Không có chỗ nào thay chunk thiếu bằng cả hội thoại: không có mốc thì không có nút.
- Không cần tạo lại audio bằng VOICEVOX. Lần này engine **không được khởi động**.

## 6. Kết quả kiểm thử từng màn hình (emulator, chế độ máy bay, không container VOICEVOX nào chạy)

| Kịch bản | Kết quả | Bằng chứng |
|---|---|---|
| Phát lần đầu (課題理解, giọng thật) | PASS | `PLAYING q0 0/2560ms` → `d2 …/49760ms`; AudioTrack 1 active, 48 kHz |
| Tạm dừng / tiếp tục | PASS | `READY d2 3086ms` → `PLAYING d2 3206ms` |
| Tua | PASS | kéo thanh → `PLAYING d2 27120/49760ms` |
| Đổi tốc độ | PASS | `x0.75` trong log và đồng hồ |
| Nghe lại | PASS | hàng đợi từ `#0` (câu hỏi) |
| Phát từng câu | PASS | `u0 400–7220ms` (6820 ms ở 0.75x), `u1 8120–13580ms` |
| Tạm dừng / nghe tiếp trên nút câu | PASS | cùng tọa độ: PLAYING → READY 796 ms → PLAYING 968 ms; AudioTrack 1 → 0 → 1 |
| Phát từng cụm | PASS | `c5-1 30552–31479ms`, `c6-0`, `c6-1`, `c5-0` |
| Bấm nhiều nút liên tiếp | PASS | 4 nút trong khoảng 1 s: mỗi lần thay hàng đợi, luôn 1 AudioTrack, không chồng tiếng |
| Thoát màn hình khi đang phát | PASS | tạm dừng, AudioTrack được giải phóng (không còn track) |
| Quay lại màn hình | PASS (theo thiết kế) | phiên mở lại ở đầu câu chưa trả lời, trạng thái sẵn sàng |
| Màn giải thích: Nghe lại toàn bài, Luyện theo cụm | PASS (phát được) | hàng đợi 5 mục; hàng đợi 16 mục (cụm + khoảng lặng). Lần thử tay này diễn ra **trước** khi sửa "phát từ đầu" (`replayAll`). Hành vi mới chỉ được kiểm bằng unit test, chưa thử lại trên emulator |
| Màn trả lời: không còn nút Phát xám, nhãn "Phần x/y" | Chưa thử tay | chỉ được phủ bằng androidTest (533/533) |
| 発話表現: phương án đọc bằng giọng, nút "Nghe" | PASS | `o1 7680–11470ms`, tạm dừng được |
| Phản xạ tức thời | PASS | phát câu nói và phương án, tạm dừng / nghe tiếp trên nút câu |
| Luyện cụm (mở từ "AI đề xuất") | PASS | `chunk/0 2787–4560ms`, tạm dừng → "Nghe tiếp · Đã tạm dừng", nghe tiếp từ 565 ms |
| Chép chính tả (mở từ "AI đề xuất") | PASS | `dictation/main 400–4620ms`; tạm dừng / nghe tiếp: vẫn "Đã nghe 2 lần" |
| Luyện nghe cá nhân hóa | PASS | thẻ đề xuất mở đúng bài luyện cụm và chép chính tả, cả hai phát được |
| File audio không tồn tại (fixture) | PASS | thẻ lý do kèm Bỏ qua, không nút Phát; log `missing audio: asset:///…` |
| File bị xóa khỏi gói đã cài | PASS | xóa `n3l-task-b001-002.opus` → bài báo thiếu file; cài lại đúng gói → "đã khôi phục các file audio bị thiếu", bài phát lại được |
| Phản xạ tức thời với câu thiếu file | PASS | "Câu này thiếu…" kèm lý do và Bỏ qua |
| Gói mock được ghi rõ | PASS | danh sách gói, danh sách bài và màn luyện đều hiện "Audio mock: âm tổng hợp…" |
| Gói mock và gói giọng thật cùng cài | PASS | sau khi đổi mã bài của gói giọng thật (`-nemo`), cả hai cài được; bài giọng thật không có nhãn mock |
| Không Internet | PASS | toàn bộ chạy ở chế độ máy bay |
| VOICEVOX Engine đã dừng | PASS | `docker ps` không có container nào; audio phát từ file trong gói |
| 概要理解, ポイント理解 | Chưa thử tay | cùng player và cùng thẻ phát với 課題理解 (đã PASS); chỉ được phủ bằng androidTest |

## 7. Kết quả build và test

| Lệnh | Kết quả |
|---|---|
| `./gradlew :app:testDebugUnitTest` | **843/843** đạt (trước: 836; thêm 7 test) |
| `./gradlew :app:lintDebug` | 0 lỗi, 29 cảnh báo (như trước khi sửa: phiên bản thư viện, `Uri.parse` cũ) |
| `./gradlew :app:assembleDebug :app:assembleDebugAndroidTest` | Thành công |
| `./gradlew :app:mergeReleaseAssets` | Không có gói hay audio nào trong bản release |
| androidTest toàn bộ trên emulator-5554 | **533/533** đạt (5 phút 22 giây) |
| Python `python3 -m unittest discover -s tests -t tests` | **150/150** đạt |

Không đổi schema Room (vẫn v28), không có migration, không xóa dữ liệu người dùng. Sửa chữa gói chỉ chép file, không ghi vào database.

## 8. Những vấn đề chưa giải quyết

1. **0 bài đã duyệt**: chưa có audio production và gói production. Gói giọng thật chỉ có trong bản debug, đánh dấu chưa duyệt.
2. **Chưa có người nghe bằng tai**: emulator chạy không âm thanh. Độ tự nhiên, phát âm và ngữ điệu cần người nghe theo phiếu `local-content/listening-audio/b001-nemo-test/listening-sample.md`.
3. Bài chép chính tả và luyện cụm trong gói giọng thật là **bài QA tự động** (chỉ mã và câu): không có từ khóa, quan hệ mệnh đề, câu hỏi kiểm tra hay câu mới. Pipeline vẫn chưa sinh nội dung thật cho hai dạng này.
4. Fixture vẫn không có audio (giữ cho test giao diện). App nói rõ điều này và nhãn nút đã ghi "không có audio".
5. App **không có chức năng gỡ gói**. Hai gói khác nhau trùng mã bài thì gói sau bị từ chối (có báo lỗi). Đã tránh cho hai gói đi kèm bản debug.
6. Thanh tiến độ ở màn luyện là của **từng phần** (câu hỏi, hội thoại, từng phương án), có nhãn phần. Chưa có thanh cho cả câu hỏi gộp.
7. Rời màn luyện rồi quay lại thì câu chưa trả lời bắt đầu lại từ đầu (thiết kế hiện tại), không nhớ vị trí phát.
8. Ở màn Chép chính tả, sau lượt nghe đầu tiên dòng "đã khóa cách nghe" xuất hiện phía trên làm nút Phát dịch xuống một lần. Có từ trước, không ảnh hưởng chức năng.
9. Việc đóng gói audio VOICEVOX Nemo vào app phát hành vẫn cần xác nhận với VOICEVOX (xem `tools/listening_ai/AUDIO.md`).
10. Ngoài ứng dụng: thiết bị thật chưa được kiểm (theo quy tắc chỉ dùng emulator).
