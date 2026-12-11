# Audio Generation Pipeline (giai đoạn 4.1)

Sinh audio cho các bài nghe **đã APPROVED** (đầu ra của `review.py export`), ghép thành file hoàn chỉnh, gắn timestamp cho từng câu, chunk, phương án và câu hỏi. Kiểm tra chất lượng, mã hóa cho Android và xuất bài theo schema pack giai đoạn 2.

```
local-content/listening-approved/<batch>.json   (chỉ APPROVED; hash nội dung phải khớp approval)
        │  audio.py build --provider mock|voicevox|openjtalk
        ▼
local-content/listening-audio/<batch>/
  audio/<lessonId>.opus      audio bài (Ogg Opus mono 32 kb/s; hoặc --format m4a = AAC)
  wav/<lessonId>.wav         bản master 24 kHz mono để nghe kiểm
  lessons/<lessonId>.json    bài theo schema pack: audio[], range của câu/chunk/phương án/câu hỏi
  manifest/<lessonId>.json   giọng đã gán, timeline, cache key, engine, các phát hiện
  pack.json                  pack gồm các bài không có lỗi ERROR, đã kiểm bằng pack schema + rule
  audio-report.{json,md}     báo cáo: lỗi, chỗ cần người nghe, loudness, credit
```

## Lệnh

```bash
cd tools/listening_ai
python3 audio.py risks  --approved local-content/listening-approved/b001.json            # rủi ro cách đọc, chưa sinh audio
python3 audio.py voices --approved FILE [--provider voicevox --check]                    # giọng gán cho từng người nói
python3 audio.py build  --approved FILE --provider voicevox [--format m4a] [--lesson ID]
python3 -m unittest discover -s tests
```

Mã thoát của `build`:
- 0: mọi bài có audio và pack hợp lệ;
- 1: có bài lỗi hoặc pack sai schema;
- 2: đầu vào không phải bản xuất APPROVED;
- 3: engine TTS không chạy hoặc chưa cài.

Công cụ không tự cài hay tải engine/model và không gọi dịch vụ trả phí.

## Kiến trúc (`listening_audio/`)

| Module | Vai trò |
|---|---|
| `tts.py` | Giao diện `TTSProvider`: `synthesize(SynthesisRequest) -> SynthesisResult` (audio, các đơn vị có thời gian nếu engine cung cấp, và kana engine đã đọc). Thêm `fingerprint()` để đưa vào cache key. |
| `providers.py` | Các adapter độc lập: `MockTTS` (âm tổng hợp, **không phải giọng nói**), `VoicevoxTTS` (HTTP API cục bộ), `OpenJTalkTTS` (CLI). Thêm engine cloud chỉ cần viết thêm một class, không đổi content schema. |
| `voices.py` + `data/voices.json` | Cấu hình giọng (id ổn định, giới tính, vai trò, tham số theo từng engine, credit), hệ số theo speech style và độ khó, khoảng nghỉ, mức âm lượng. |
| `cache.py` | Cache theo `sha256(cache version, provider, fingerprint engine, voice id + tham số, text gửi đi, speed, pitch, intonation, sample rate)`. |
| `build.py` | Bộ ghép một bài: tổng hợp, cắt im lặng, chuẩn hóa mức, nối kèm khoảng nghỉ, tính timestamp, kiểm ranh giới chunk, kiểm chất lượng, mã hóa và xuất bài pack. |
| `readings.py` | Rủi ro phát âm: số + từ đếm (ngày, tháng, giờ, phút, người, tuổi, yên, lần, tầng, cái), từ nhiều cách đọc, tên riêng, chữ Latin. |
| `dsp.py` | Đọc/ghi WAV (qua ffmpeg), RMS, peak, trim, giới hạn peak, đo im lặng, snap điểm cắt vào chỗ yên nhất. |
| `metadata.py` | Mã hóa Opus/AAC, ffprobe (thời lượng, codec, bytes, sha256), giải mã thử toàn file, đo loudness EBU R128. |
| `asr.py` | Khe cắm ASR và CER. Hiện chưa cài ASR nào. |
| `batch.py` | Chạy cả bản xuất: manifest, pack, báo cáo. |

## Cách đáp ứng từng yêu cầu

1. **Hội thoại nhiều người nói.** Mỗi câu được tổng hợp bằng giọng của người nói đó. Câu dẫn, câu hỏi và số thứ tự phương án dùng giọng narrator.
2. **Speaker ID → giọng ổn định.** Giọng được chọn theo `hash(lessonId/speakerId)` trong nhóm cùng giới tính. Hai người trong một bài không trùng giọng. Trường `voice` của speaker được ưu tiên nếu khớp giới tính. Kết quả gán ghi vào manifest và pack (`generator.tts`).
3. **Giọng nam và nữ.** `voices.json` có 2 giọng nữ, 2 giọng nam và 1 narrator.
4. **Độc thoại.** Bài chỉ có một người nói (SUMMARY) chạy cùng đường đi.
5. **Tốc độ, khoảng nghỉ, phong cách.**
   - `styles` (casual/polite/mixed/formal/narrator) đặt speed, intonation, pitch. Giá trị lấy từ `spec.speechStyle`, nhân thêm `difficultySpeed`.
   - `timing` đặt từng khoảng nghỉ: giữa lượt nói, trước/sau câu hỏi, giữa các phương án, thời gian trả lời.
6. **Audio cho hướng dẫn, câu hỏi, phương án.** Đi theo `audioScript`.
   - Phương án SPOKEN được đọc dạng "いち、<phương án>". Số do narrator đọc, nội dung do người sẽ nói câu đó trong đề đọc: người đáp trong QUICK_RESPONSE, người được chỉ định trong EXPRESSION, narrator trong SUMMARY.
   - Phương án PRINTED không có audio.
7. **Audio từng câu.** Mỗi câu được tổng hợp riêng và cache riêng. Range `{audioId,startMs,endMs}` lưu trong bài pack.
8. **File hoàn chỉnh.** Một file `main` cho mỗi bài.
9. **Timestamp từng câu.** Lấy chính xác từ lúc ghép, không phải ước lượng.
10. **Chunk.**
    - Chunk **không bao giờ được tổng hợp riêng** để giữ ngữ điệu tự nhiên của câu tiếng Nhật. Chunk là một khoảng thời gian bên trong câu.
    - Thời điểm chunk lấy từ đơn vị thời gian của engine (VOICEVOX trả mora), nếu các đơn vị đó khớp đúng với text đã gửi. Nếu không khớp thì ước lượng theo mora và ghi INFO `CHUNK_TIME_ESTIMATED`.
    - Sau đó điểm cắt được snap vào chỗ yên nhất trong ±80 ms. Nếu điểm cắt vẫn rơi vào chỗ còn tiếng (mức âm cách mức trung bình của câu dưới 10 dB), báo REVIEW `CHUNK_BOUNDARY_IN_SOUND` để người nghe kiểm tra.
    - Ranh giới văn tiết (文節) thường không có khoảng lặng, nên chỉ yêu cầu điểm cắt nằm ở chỗ âm lượng giảm rõ.
    - Nếu câu có `reading` kana thì nên thêm `reading` cho chunk để căn chính xác.
11. **Âm lượng.**
    - Mỗi đoạn được cắt im lặng đầu/cuối và đưa về RMS −20 dBFS. Cả file được giới hạn peak dưới −1 dBFS, nên không bị clipping.
    - Báo cáo ghi loudness EBU R128 (LUFS).
    - Các lỗi được phát hiện:
      - im lặng dài bất thường trong một câu (REVIEW);
      - im lặng trong file dài hơn khoảng nghỉ dài nhất đã cấu hình cộng một khoảng chuyển tiếp (ERROR);
      - file quá nhỏ tiếng (ERROR);
      - còn sample bị clipping (ERROR);
      - tốc độ nói ngoài khoảng 3,5–11 mora/giây (REVIEW).
12. **Định dạng cho Android.**
    - Mặc định Ogg Opus mono. Media3 ExoPlayer phát được trên minSdk 26 của app.
    - Tùy chọn AAC trong M4A, phát được bằng mọi trình phát Android.
    - Mỗi file đều được giải mã thử từ đầu đến cuối, và so thời lượng sau mã hóa với bản ghép.

## Cách đọc kanji, số, ngày tháng và tên riêng

`readings.py` đánh dấu các token dễ đọc sai và tính cách đọc mong đợi, ví dụ 四日→よっか, 一日→ついたち/いちにち, 二十日→はつか, 九時→くじ, 十分→じゅっぷん, 二人→ふたり, 二十歳→はたち. Sau đó đối chiếu như sau:

- Nếu câu có `reading` kana, engine đọc theo kana đó (cách đọc đã được người duyệt). Kana phải chứa một cách đọc mong đợi, nếu không thì báo REVIEW `READING_MISMATCH`.
- Nếu câu không có `reading` nhưng engine trả lại kana đã đọc (VOICEVOX), kana đó phải chứa cách đọc mong đợi.
- Nếu không có cả hai, báo REVIEW `READING_UNCONFIRMED`. Khi đó cần thêm `reading` cho câu hoặc người nghe kiểm tra.
- Tên riêng và chữ Latin không có cách đọc tính sẵn. Chỉ được xác nhận khi câu có `reading`.

`audio.py risks` liệt kê các mục này trước khi sinh audio, để người duyệt bổ sung `reading` vào nội dung (việc này cần duyệt lại vì hash thay đổi).

## ASR

Nếu có ASR (`asr.ASRProvider`), mỗi câu được phiên âm lại và so CER với script. CER > 0,25 sẽ báo REVIEW `ASR_MISMATCH`.

CER thấp **không chứng minh** phát âm hay trọng âm đúng, vì ASR có xu hướng sửa về câu hợp lý nhất. Đây chỉ là bộ lọc lỗi thô như đọc nhầm hay bỏ cụm. Hiện máy chưa có ASR. Cài Whisper hoặc faster-whisper cần tải model lớn, nên phải được cho phép trước.

## Khảo sát provider (2026-12-10)

Môi trường hiện tại:
- Có ffmpeg/ffprobe (libopus, aac) và numpy.
- **Không có** engine TTS tiếng Nhật nào: VOICEVOX, Open JTalk, Piper, espeak-ng đều không có.
- Không có SDK TTS cloud và không có ASR.

Vì vậy chưa sinh được giọng nói thật. Mọi audio hiện tại đến từ `MockTTS` và được ghi rõ "MOCK AUDIO … never release" trong pack và báo cáo.

| Provider | Loại | Chất lượng tiếng Nhật | Timestamp | Chi phí | Ghi chú |
|---|---|---|---|---|---|
| **VOICEVOX** (đề xuất) | Local, engine HTTP | Tự nhiên, nhiều giọng nam/nữ | Có, mora + độ dài, kèm kana đã đọc | Miễn phí | Engine khoảng 1–2 GB (cần cho phép tải). Có điều khoản theo từng giọng. |
| Open JTalk + HTS voice | Local, CLI | Máy móc, ít giọng | Không (adapter hiện tại) | Miễn phí | Nhỏ. Giọng mei/nitech có giấy phép riêng. |
| Google Cloud TTS | Cloud | Tốt (Neural2/WaveNet) | Có: `<mark>` + `TimepointType SSML_MARK` (v1beta1) | Trả phí, chưa xác minh mức miễn phí | Cần tài khoản, key, cho phép trả phí. |
| Azure AI Speech | Cloud | Tốt, nhiều giọng ja-JP | Có (word boundary events) | Trả phí | Chưa xác minh điều khoản. |
| Amazon Polly | Cloud | Khá (Neural ja-JP ít giọng) | Có (speech marks) | Trả phí | Chưa xác minh điều khoản. |

Đề xuất dùng **VOICEVOX** vì bốn lý do: miễn phí, chạy offline, giọng tự nhiên, và trả về mora kèm thời gian và kana. Nhờ vậy timestamp chunk chính xác và đối chiếu được cách đọc. Các provider cloud có thể thêm sau bằng một adapter, không cần đổi schema.

## Giấy phép và điều khoản audio

Đã đọc ngày 2026-12-10. **Đây không phải tư vấn pháp lý. Cần đọc lại bản hiện hành trước khi phát hành.**

**Phần mềm VOICEVOX** (https://voicevox.hiroshiba.jp/term/):
- Được dùng cho cả mục đích thương mại và phi thương mại.
- Audio tạo ra phải tuân theo điều khoản của từng thư viện giọng.
- **Bắt buộc ghi credit** cho thấy đã dùng VOICEVOX.
- Cấm tái phân phối phần mềm và cấm dịch ngược.
- Nếu trao quyền dùng audio cho người khác thì phải buộc họ tuân theo các điều kiện trên.

**Ví dụ giọng ずんだもん, 四国めたん, 春日部つむぎ… (nhóm 東北ずん子)** (https://zunko.jp/con_ongen_kiyaku.html):
- Được dùng thương mại và phi thương mại, với điều kiện ghi credit dạng `VOICEVOX:ずんだもん`.
- Với app, ghi ở màn hình giới thiệu hoặc chỗ dễ tìm.
- Dùng thương mại không ghi credit thì phải ký hợp đồng 400.000 yên (chưa thuế) mỗi nhân vật.
- Cấm dùng trái thuần phong mỹ tục, cho chính trị hay tôn giáo, nội dung giả mạo, kinh doanh 情報商材, ngành giải trí người lớn, hoặc tổ chức phản xã hội.

**Còn chưa rõ:**
- Điều khoản không nói rõ việc đóng gói file audio tạo sẵn vào app có bị coi là "tái phân phối" hay không.
- Mỗi giọng khác trong `voices.json` (No.7, 冥鳴ひまり, 玄野武宏, 青山龍星…) có điều khoản riêng **chưa được đọc**.
- Style id VOICEVOX trong `voices.json` thay đổi theo phiên bản engine. Phải chạy `audio.py voices --provider voicevox --check` trước khi dùng.
- Phải đọc điều khoản của từng giọng trước khi dùng và thay giọng nếu điều khoản không phù hợp.

**Bắt buộc khi dùng VOICEVOX:**
- Thêm màn hình hoặc mục credit trong app, ghi các dòng `credits` trong `audio-report.json` hay `pack.generator.tts.credits`.
- Pack `license.verified` để `false` cho đến khi có người xác nhận điều khoản.

**Google Cloud TTS:** audio thuộc quyền dùng của khách hàng theo Service Terms. Chưa xác minh chi tiết và mức miễn phí, vì trang giá không tải được.

## Giới hạn hiện tại

- Chưa có audio giọng nói thật. Cần được cho phép trước một trong hai việc: tải và chạy VOICEVOX engine, hoặc dùng TTS cloud trả phí.
- Chưa có bài APPROVED thật. Batch b001 đang chờ reviewer người, nên lần chạy thử dùng bản xuất APPROVED giả trong thư mục tạm, chỉ để kiểm tra pipeline.
- App chưa có Media3 và chưa phát audio. Đó là việc của giai đoạn sau.
- Mức −20 dBFS RMS/đoạn và các khoảng nghỉ là giá trị khởi điểm. Cần chỉnh lại sau khi nghe giọng thật.
