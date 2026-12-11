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
    - Thời điểm chunk, theo thứ tự ưu tiên:
      1. `engine-units`: đơn vị thời gian của engine khớp từng ký tự với text đã gửi (khi câu được gửi bằng kana);
      2. `engine-morae`: câu gửi bằng kanji. Câu được chia thành các đoạn (khoảng trống, chunk, khoảng trống…), engine cho số mora của từng đoạn (`audio_query`, không sinh âm; lưu cache ở `morae/`). Tổng phải bằng đúng số mora đã đọc; khi đó chunk lấy mốc mora thật của nó;
      3. `estimated`: ước lượng theo độ dài ký tự, kèm INFO `CHUNK_TIME_ESTIMATED`.
    - Với 10 bài b001 giọng Nemo: 47/49 chunk theo `engine-morae`, 2 ước lượng. Trước khi có bước 2 thì cả 49 đều là ước lượng.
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
  - So sánh ở cả dạng gốc lẫn dạng chuẩn hóa nguyên âm dài: VOICEVOX ghi じょうず là ジョオズ, せんせい là センセエ. Chỉ dùng dạng chuẩn hóa thì "で＋いっしゅうかん" lại thành "でえっしゅう".
  - Từ nhiều cách đọc (十分, 一日, 一時, 明日, 上手…): engine chọn một cách đọc hợp lệ, nhưng chỉ ngữ cảnh mới biết cách nào đúng. Báo REVIEW `READING_CHOSEN` kèm lựa chọn của engine. Người duyệt xác nhận, hoặc thêm `reading` kana cho câu. Ví dụ đã gặp: 「十分待って」 (mười phút) bị đọc じゅうぶん.
- Nếu không có cả hai, báo REVIEW `READING_UNCONFIRMED`. Khi đó cần thêm `reading` cho câu hoặc người nghe kiểm tra.
- Tên riêng và chữ Latin không có cách đọc tính sẵn. Chỉ được xác nhận khi câu có `reading`.

`audio.py risks` liệt kê các mục này trước khi sinh audio, để người duyệt bổ sung `reading` vào nội dung (việc này cần duyệt lại vì hash thay đổi).

## ASR

Nếu có ASR (`asr.ASRProvider`), mỗi câu được phiên âm lại và so CER với script. CER > 0,25 sẽ báo REVIEW `ASR_MISMATCH`.

CER thấp **không chứng minh** phát âm hay trọng âm đúng, vì ASR có xu hướng sửa về câu hợp lý nhất. Đây chỉ là bộ lọc lỗi thô như đọc nhầm hay bỏ cụm. Hiện máy chưa có ASR. Cài Whisper hoặc faster-whisper cần tải model lớn, nên phải được cho phép trước.

## Engine VOICEVOX / VOICEVOX Nemo (từ 2026-12-11)

Chạy bằng Docker image **chính thức**, bản CPU, chỉ mở cổng trên localhost. Không cần API key, không gọi dịch vụ ngoài, app Android không có backend.

```bash
# VOICEVOX Nemo: bộ giọng đang dùng trong data/voices.json
docker run -d --name n3s-nemo --rm -p 127.0.0.1:50021:50121 --cpus=8 --memory=4g voicevox/voicevox_nemo_engine:cpu-latest
# VOICEVOX (giọng nhân vật), chỉ khi cần; chạy lần lượt trên cùng cổng, không chạy song song
docker run -d --name n3s-voicevox --rm -p 127.0.0.1:50021:50021 --cpus=8 --memory=4g voicevox/voicevox_engine:cpu-latest
curl -s http://127.0.0.1:50021/version
python3 audio.py voices --approved FILE --provider voicevox --check     # style id phải có trên engine đang chạy
docker stop n3s-nemo                                                     # khi xong
```

- Hai engine dùng cùng API, nên cùng một adapter `VoicevoxTTS`. Fingerprint gồm tên sản phẩm (`/engine_manifest`) và phiên bản, không gồm URL. Nhờ vậy audio của hai engine không bao giờ lẫn trong cache, còn đổi cổng thì không làm mất cache.
- Dùng CPU (`--cpus=8`), không dùng GPU, để không ảnh hưởng tác vụ khác. Đo trên i7-14700HX: Nemo sinh khoảng 0,45 lần thời lượng audio khi model đã nạp. 10 bài (489 giây audio) sinh từ đầu mất 306 giây, kể cả nạp model. Dựng lại từ cache mất 10 giây. RAM của engine khoảng 0,9 GB.
- Dung lượng image: VOICEVOX 2,4 GB, Nemo 433 MB (0,2 GB nén).
- Adapter hỗ trợ:
  - tốc độ (`speedScale` = hệ số style × độ khó × `voicevoxSpeedFactor` của giọng);
  - cao độ (semitone, đổi sang log F0);
  - ngữ điệu (`intonationScale`);
  - khoảng nghỉ trong câu (`pauseLengthScale` qua `voicevoxPauseScale`);
  - thử lại khi engine bận (5xx hoặc mất kết nối).
  
  Khoảng nghỉ giữa các lượt và hội thoại nhiều người do bộ ghép đảm nhận (`timing` trong `voices.json`).

## Chọn giọng (2026-12-11)

Khảo sát qua API: VOICEVOX 0.26.2 có 44 nhân vật, 128 style; Nemo 0.26.0 có 9 giọng (6 nữ, 3 nam). Cùng một câu hội thoại N3 được đọc với style thường của từng giọng. Từ `audio_query`, mình đo cao độ trung vị, độ dao động cao độ (semitone) và tốc độ (mora/giây).

| Giọng | F0 | Dao động | mora/s | Đánh giá |
|---|---|---|---|---|
| Nemo 女声1 / 女声6 / 女声3 | 229 / 244 / 245 Hz | 2,4 / 2,8 / 2,7 | 8,3 / 8,0 / 7,4 | **Chọn** (f-adult-1/2/3) |
| Nemo 女声2 | 244 Hz | 1,9 (phẳng nhất) | 6,8 | **Chọn**, narrator |
| Nemo 男声2 / 男声3 | 129 / 132 Hz | 3,7 / 3,0 | 8,2 / 8,7 | **Chọn** (m-adult-1/2) |
| Nemo 男声1 | 153 Hz | 2,9 | 10,1 | **Chọn** (m-adult-3), `voicevoxSpeedFactor` 0,88 |
| Nemo 女声4 / 女声5 | 190 / 230 Hz | 3,3 / 3,1 | 6,9 / 7,6 | Dự phòng |
| 春日部つむぎ, 春歌ナナ, 東北ずん子, 四国めたん, 小夜 | 302–365 Hz | — | — | Loại: chất giọng nhân vật anime |
| 青山龍星「しっとり」 | 81 Hz | 13,9 | — | Loại: ngữ điệu cường điệu |
| 九州そら | 257 Hz | 2,9 | 5,9 | Loại: quá chậm |
| No.7 | 247 Hz | 2,9 | 8,6 | Loại: điều khoản (bên dưới) |

Chọn **Nemo** vì ba lý do:
- giọng không gắn nhân vật, gần với phong cách đề JLPT thật;
- mọi giọng dùng thương mại được với một dòng credit;
- chỉ cần một engine.

**Số đo không thay được tai người.** Phải nghe qua phiếu `qa.py sample` (mỗi giọng ít nhất một bài) trước khi chốt.

## Cách đọc thực tế của Nemo (bộ thử 40 câu, `audio_query`)

38/40 đúng: ngày (ついたち, よっか, ようか, はつか, ここのか, じゅうよっか), giờ (よじ, しちじ, くじ), âm biến (いっぷん, ろっぴゃく, はっぴゃく, さんがい, いっかい), ふたり/ひとり, năm-tháng-ngày, "3時15分", "10%".
- 二十歳 → にじゅっさい: hợp lệ.
- 十分待って → じゅうぶん: **sai ngữ cảnh**. Nay được bắt bằng `READING_CHOSEN`.

## Giấy phép và điều khoản audio

Đọc ngày 2026-12-11, gồm `policy` của từng giọng qua API `/speaker_info` và trang chính thức. **Đây không phải tư vấn pháp lý.**

**VOICEVOX Nemo** (https://voicevox.hiroshiba.jp/nemo/term/), áp dụng cho mọi giọng đang dùng:
- Được dùng thương mại và phi thương mại nếu ghi credit **「VOICEVOX Nemo」**.
- Cấm:
  1. dùng không ghi credit;
  2. dùng trái thuần phong mỹ tục;
  3. dùng làm tổn hại uy tín hay hình ảnh của VOICEVOX hoặc người cho giọng;
  4. dùng xâm phạm quyền của người khác;
  5. ghi sai thông tin tác quyền;
  6. dùng để tiếp tay cho tội phạm;
  7. **dùng cho học máy**: không dùng audio này để huấn luyện model.
- VOICEVOX có thể yêu cầu ngừng công bố audio. Điều khoản có thể thay đổi.

**Phần mềm VOICEVOX** (https://voicevox.hiroshiba.jp/term/):
- Dùng thương mại được.
- Phải ghi credit cho biết có dùng VOICEVOX.
- Cấm tái phân phối phần mềm.
- Nếu trao quyền dùng audio cho người khác thì phải buộc họ tuân theo các điều kiện trên.

**Các giọng không dùng vì điều khoản:**
- No.7: phi thương mại; dùng thương mại phải hỏi trước No.7製作委員会.
- 青山龍星, もち子さん: phải hỏi trước nếu có doanh nghiệp tham gia. Riêng もち子さん còn loại trừ "tác phẩm audio, tư liệu audio, game".

Bản ghi `policy` của 21 giọng VOICEVOX và 9 giọng Nemo được lưu khi khảo sát (không commit).

**Còn chưa rõ, chủ dự án phải xác nhận trước khi phát hành:**
- Điều khoản không nói rõ việc đóng file audio tạo sẵn vào app (APK hoặc gói `.n3lpack`) có bị coi là phân phối lại hay không. Đề xuất hỏi VOICEVOX qua kênh chính thức.
- Chỗ ghi credit: điều khoản Nemo không quy định vị trí. App phải hiện "VOICEVOX Nemo" ở chỗ người học thấy được, ví dụ thông tin gói trong màn Nghe hoặc mục Giới thiệu. Hiện `pack.generator.tts.credits` đã có dòng này, nhưng app **chưa hiển thị** credit.
- `license.verified` để `false` cho đến khi có người xác nhận.

## Giới hạn hiện tại

- Chưa có bài APPROVED. Audio giọng thật hiện chỉ có cho 10 bản nháp b001, dùng để kiểm tra chất lượng (gói `--test-only`).
- Cổng production giờ yêu cầu người phê duyệt có trong `local-content/listening-reviewers.json` với `canApprove`. Trước đây khi audio không còn là mock, chỉ cần một file export tự viết là build được gói production (lỗi đã sửa).
- Chưa có ASR. Tải Whisper là tải model lớn, cần được cho phép riêng.
- Mức −20 dBFS RMS mỗi đoạn và các khoảng nghỉ là giá trị khởi điểm. Cần chỉnh sau khi người nghe.
