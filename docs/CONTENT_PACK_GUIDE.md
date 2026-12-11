# Hướng dẫn gói bài nghe: đóng gói, cài vào app, cập nhật kho, build APK và kiểm thử

Cập nhật 2026-12-11. Định dạng chi tiết và quy tắc đầy đủ ở [`tools/listening_ai/PACK.md`](../tools/listening_ai/PACK.md). Các bước trước đó (sinh bài, duyệt, audio) ở [CONTENT_GENERATION_GUIDE.md](CONTENT_GENERATION_GUIDE.md).

## 1. Gói `.n3lpack` là gì

- Zip gồm `manifest.json` (sha256 của từng file), `pack.json` (bài, câu hỏi, transcript, mốc audio), `audio/*` và có thể có `images/*`. Schema: `docs/listening/listening-archive.schema.json` và `listening-pack.schema.json`.
- Zip tái tạo được: cùng đầu vào cho ra cùng byte.
- Không có backend. Gói đến được app theo hai đường: **đóng kèm APK** (`app/src/main/assets/listening-packs/`) hoặc **người học nhập từ tệp** (màn Nghe → "Nhập gói từ tệp", qua bộ chọn tệp hệ thống, không cần quyền bộ nhớ).

## 2. Đóng gói

```bash
cd tools/listening_ai
# production: mọi bài APPROVED, audio giọng thật
python3 pack.py build --audio local-content/listening-audio/b002 --id n3-listening-core \
  --title "Nghe N3" --content-version 1 --license "Nội dung: … Audio: VOICEVOX:<giọng> …" [--license-verified]
python3 pack.py verify local-content/listening-packs/n3-listening-core-v1.n3lpack
python3 qa.py metrics --archive local-content/listening-packs/n3-listening-core-v1.n3lpack

# thử nghiệm: cho phép bài chưa duyệt và audio mock; bản release của app từ chối gói này
python3 pack.py build --audio … --id qa-b001-mock --title "QA" --content-version 1 --license "test" --test-only
python3 pack.py verify --test-only <file>
```

**Ranh giới:** gói `--test-only` không bao giờ được đặt vào `app/src/main/assets`; script từ chối ghi vào `app/src/main`. Gói mẫu của bản debug nằm ở `app/src/debug/assets/listening-packs/` và không có trong APK release (đã kiểm tra, xem LISTENING_TEST_REPORT §6).

## 3. Cập nhật kho bài

- **Một kho, một `packId`.** Muốn thêm bài, sửa bài hoặc bỏ bài thì build lại cùng `--id` với `--content-version` lớn hơn, và truyền `--previous <gói cũ>` để script kiểm tra:
  - ID bài và ID câu hỏi giữ nguyên;
  - bài đổi nội dung phải tăng `revision`;
  - không làm mất bài, trừ khi có `--allow-removal`.
- **ID bài là duy nhất trên toàn máy.** App từ chối gói có ID bài hoặc ID câu hỏi đã thuộc một gói khác, kèm thông báo "Bài hoặc câu hỏi trùng ID với một gói khác đã cài". Ví dụ đã gặp lúc QA: gói `qa-b001-mock` bị từ chối trên máy đã cài gói mẫu `sample-listening-mock`, vì gói mẫu chứa vài bài b001 cùng ID. Muốn chuyển bài sang gói khác thì phải gỡ khỏi gói cũ trước.
- **Trên app:**
  - cài lại cùng version: không ghi gì;
  - version cũ hơn: bị từ chối;
  - version mới hơn: thay nội dung trong một transaction. Lịch sử luyện nghe, hồ sơ kỹ năng và kế hoạch được giữ; kế hoạch tự lập lại nếu trỏ tới bài đã bị gỡ.
- **Khi import:**
  - lỗi ở bất kỳ bước nào thì không có gì thay đổi; màn hình báo "Bài nghe và lịch sử luyện nghe trên máy không thay đổi" kèm danh sách lỗi;
  - **giới hạn an toàn:** 4.096 entry, 64 MB mỗi file, 512 MB tổng, 16 MB JSON; chặn zip-slip và đường dẫn tuyệt đối; kiểm checksum và kiểm audio giải mã được.

## 4. Đóng gói kèm APK (gói khởi đầu)

1. Build gói production (§2), rồi chạy `pack.py verify` và `qa.py metrics`; mọi kiểm tra phải đạt.
2. Chép gói vào `app/src/main/assets/listening-packs/<packId>-v<N>.n3lpack`. Kiểm tra dung lượng APK; đề xuất gói khởi đầu khoảng 30 bài, khoảng 6 MB.
3. Người học bấm "Cài gói đi kèm ứng dụng" trên màn Nghe. Gói không tự cài, để người học chủ động.
4. Ghi giấy phép giọng đọc vào `--license` và vào ghi chú phát hành.

Hiện **chưa có gói production** vì chưa có bài APPROVED và chưa có giọng thật, nên `app/src/main/assets/listening-packs/` chưa tồn tại.

## 5. Build APK

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug     # debug, có gói mẫu và nút "Nạp bộ bài mẫu"
./gradlew :app:testReleaseUnitTest :app:assembleRelease                 # release (chưa ký)
```

- Bản release **chưa cấu hình ký** (xem README). `app-release-unsigned.apk` không cài được trực tiếp; muốn thử trên emulator thì ký **bản sao** bằng debug keystore trong thư mục tạm:
  ```bash
  BT=$(ls -d ~/Android/Sdk/build-tools/* | sort -V | tail -1)
  $BT/zipalign -f -p 4 app/build/outputs/apk/release/app-release-unsigned.apk /tmp/x/aligned.apk
  $BT/apksigner sign --ks ~/.android/debug.keystore --ks-pass pass:android --out /tmp/x/release-test.apk /tmp/x/aligned.apk
  ```
  Bản ký này chỉ để thử. Phát hành thật cần keystore riêng, do chủ dự án tạo và giữ ngoài repo.
- `isMinifyEnabled = false`, `versionCode 1`. Trước khi phát hành phải tăng `versionCode` mỗi bản và cân nhắc bật R8 (kiểm tra lại toàn bộ test sau khi bật).

## 6. Kiểm thử sau khi thay đổi gói hoặc kho

| Kiểm tra | Lệnh / cách làm |
|---|---|
| Pipeline | `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests`; `python3 -m unittest tools/content/listening/test_pack_schema.py` |
| Gói | `pack.py verify`, `qa.py metrics` (mọi nhóm phải ok; đọc kỹ cảnh báo `answer_bias`) |
| Người duyệt | `qa.py sample`: phiếu kiểm tra theo dạng × độ khó × giọng |
| JVM | `./gradlew :app:testDebugUnitTest` (importer: zip-slip, zip bomb, checksum, file lạ, audio giả, rollback; engine đề xuất và người học giả lập) |
| Emulator (chỉ `emulator-5554`) | `./gradlew :app:connectedDebugAndroidTest` khi bật chế độ máy bay. Riêng module nghe: `adb shell am instrument -w -e package com.n3sensei.app.feature.listening com.n3sensei.app.test/androidx.test.runner.AndroidJUnitRunner` |
| Nhập thật | Đẩy gói vào `/sdcard/Download/`, mở Nghe → "Nhập gói từ tệp", chọn tệp; kiểm tra thông báo "Đã cài gói …: N bài", kế hoạch AI hiện ngay, mỗi dạng có đúng số bài |
| Hiệu năng | `ListeningPerformanceTest`: log `N3Perf`, kết quả ở `files/qa/perf.json`; ghi lại thời gian import và dung lượng audio |

Chuẩn bị emulator trước khi chạy test và trả lại sau đó: xem LISTENING_TEST_REPORT §1.
