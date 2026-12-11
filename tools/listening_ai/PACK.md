# Gói bài nghe (.n3lpack): tạo, kiểm tra, cài vào app (giai đoạn 4.2)

Gói bài nghe là cách duy nhất đưa nội dung từ pipeline AI vào app Android. Không có backend: gói được đóng kèm APK hoặc người học nhập từ tệp trên máy.

```
drafts → review.py (APPROVED) → audio.py (audio + timestamp) → pack.py build → <packId>-v<N>.n3lpack → app
```

## Cấu trúc gói

Zip đuôi `.n3lpack`. Schema: [`docs/listening/listening-archive.schema.json`](../../docs/listening/listening-archive.schema.json) cho manifest và [`docs/listening/listening-pack.schema.json`](../../docs/listening/listening-pack.schema.json) cho `pack.json`.

| Entry | Nội dung |
|---|---|
| `manifest.json` (entry đầu) | `format: n3sensei-listening-archive`, `archiveVersion: 1`, `packFormatVersion: 1`, `packId`, `contentVersion`, `production`, `createdBy`, `files[]` gồm `{path, bytes, sha256}` của **mọi** file khác |
| `pack.json` | Thông tin gói (id, tiêu đề, cấp, `contentVersion`, license/nguồn, `aiGenerated`, `generator` với TTS và credit), danh sách bài: câu hỏi, phương án, transcript, bản dịch, chunk, mốc audio, metadata audio (`durationMs`, `bytes`, `sha256`), hình ảnh nếu có, trạng thái duyệt |
| `audio/*.opus` | Audio bài (hoặc `.m4a`, `.ogg`, `.mp3`) |
| `images/*.webp` | Hình ảnh nếu dạng bài cần (`.webp`, `.png`, `.jpg`) |

Zip có thể tái tạo: thứ tự entry cố định, ngày giờ cố định 1980-01-01, quyền 0644. JSON được nén deflate, audio và ảnh lưu nguyên (đã nén sẵn). Cùng đầu vào thì ra cùng byte và cùng sha256.

## Tạo gói production

Điều kiện:
- Mọi bài phải APPROVED bởi người duyệt có tên (`review.status`, `reviewedBy`, `approvedAt`), nghĩa là đi qua `review.py export` rồi `audio.py build`.
- Audio phải là giọng thật. Báo cáo audio có `mock: true` sẽ bị từ chối.
- File audio phải khớp sha256 và bytes ghi trong bài, mỗi file tối đa 64 MiB.
- `pack.json` phải hợp lệ schema và quy tắc dạng đề.

```bash
cd tools/listening_ai
python3 pack.py build \
  --audio local-content/listening-audio/b001 [--audio local-content/listening-audio/b002 ...] \
  --id n3-listening-core --title "Nghe N3" --content-version 1 \
  --license "Nội dung: N3 Sensei (AI hỗ trợ, người duyệt). Audio: VOICEVOX:…" \
  [--license-verified]                 # chỉ khi đã có người xác minh mọi điều khoản (kể cả giọng TTS)
python3 pack.py verify local-content/listening-packs/n3-listening-core-v1.n3lpack
```

Kết quả nằm ở `local-content/listening-packs/`. Thư mục này không commit.

## Cập nhật gói

- Tăng `--content-version` và truyền `--previous <gói cũ>`. Script sẽ kiểm tra:
  - `contentVersion` mới phải lớn hơn bản cũ;
  - mọi bài của bản cũ còn trong bản mới. **ID bài và ID câu hỏi là ổn định**, vì lịch sử luyện nghe khóa theo ID. Muốn gỡ bài có chủ ý thì thêm `--allow-removal`; app giữ lịch sử của bài đã gỡ;
  - bài đổi nội dung (mọi thứ người học thấy hoặc nghe) thì phải tăng `revision`;
  - ID câu hỏi của bài cũ không được biến mất.
- Không dùng lại ID cũ cho nội dung khác.
- Một bài chỉ thuộc một gói. App từ chối gói có ID bài hoặc câu hỏi đã thuộc gói khác (`ID_OF_ANOTHER_PACK`).

Trên app:
- cài lại cùng version: báo "đã có", không ghi gì;
- cài version cũ hơn: bị từ chối;
- cập nhật: thay nội dung trong một transaction, **không xóa lịch sử luyện nghe**.

## Gói thử nghiệm

`--test-only` cho phép audio mock và bài chưa duyệt. Mọi bài bị đặt `review.status = IN_REVIEW` (gói thử không bao giờ tự nhận đã duyệt), và manifest ghi `production: false`. **Bản release của app từ chối gói này** (`TEST_PACK_REFUSED`); bản debug nhận được.

Gói mẫu của bản debug được tạo như sau, từ 5 bài b001 với audio mock:

```bash
python3 audio.py build --approved <bản xuất thử> --out <dir> --lesson n3l-task-b001-001 --lesson n3l-point-b001-001 \
  --lesson n3l-summary-b001-001 --lesson n3l-expression-b001-001 --lesson n3l-response-b001-001
python3 pack.py build --audio <dir> --id sample-listening-mock --title "Bộ bài nghe mẫu (audio mock)" --content-version 1 \
  --license "Nội dung thử nghiệm … Audio mock, không phải giọng nói." --test-only --out ../../app/src/debug/assets/listening-packs
```

Sau đó gói mẫu được bổ sung bằng script (không đổi `contentVersion`): chunk drill, câu nghe chép, và 10 bài QUICK_RESPONSE có nhãn `tags.functions` (audio mock từ `audio.py build --provider mock` trên một bản xuất **chỉ để thử**, ghi rõ chưa được duyệt; gói thử luôn đặt bài về IN_REVIEW).

Sau khi tạo lại gói mẫu, chạy `./gradlew :app:testDebugUnitTest --tests '*ListeningArchiveImporterTest*'`, vì test dùng chính file này.

## Đưa gói vào app

- **Đóng kèm APK:** chép file vào `app/src/main/assets/listening-packs/`. Chỉ dùng gói production; gói thử chỉ để ở `src/debug`. Asset này được lưu không nén. Màn Nghe hiện nút "Cài gói đi kèm ứng dụng".
- **Nhập từ tệp:** chép file vào máy (ví dụ thư mục Download), rồi vào màn Nghe → Gói bài nghe → "Nhập gói từ tệp". Không cần Internet và không cần quyền bộ nhớ.

App kiểm tra lại mọi thứ, không tin pipeline (chi tiết ở `docs/LISTENING_ARCHITECTURE.md` §11):
- giải nén an toàn: chặn path traversal, giới hạn dung lượng và số file;
- manifest và version;
- sha256 và kích thước từng file;
- audio phát được và đúng thời lượng;
- schema và quy tắc của pack.json;
- trạng thái duyệt;
- version.

Mọi lỗi đều không thay đổi gì trên máy. Thành công thì file nằm ở `filesDir/listening/packs/<packId>/<version>-<rand>/` và nội dung nằm trong Room.

## Mã lỗi khi cài (app)

| Mã | Nghĩa |
|---|---|
| `NOT_A_ZIP` | Không đọc được zip |
| `UNSAFE_PATH`, `UNEXPECTED_FILE`, `DUPLICATE_ENTRY` | Entry nguy hiểm, không được phép, hoặc lặp |
| `TOO_LARGE`, `TOO_MANY_FILES` | Vượt giới hạn giải nén |
| `MISSING_MANIFEST`, `INVALID_MANIFEST`, `MANIFEST_PACK_MISMATCH` | Manifest thiếu, sai, hoặc không khớp pack.json |
| `UNSUPPORTED_ARCHIVE_VERSION`, `UNSUPPORTED_FORMAT` | Phiên bản định dạng app chưa hỗ trợ |
| `TEST_PACK_REFUSED` | Gói thử nghiệm trên bản release |
| `MISSING_FILE`, `UNLISTED_FILE`, `SIZE_MISMATCH`, `CHECKSUM_MISMATCH`, `AUDIO_NOT_IN_ARCHIVE` | File thiếu, thừa, hoặc bị sửa |
| `INCOMPATIBLE_AUDIO`, `INCOMPATIBLE_IMAGE` | Audio hoặc ảnh không hợp lệ hay sai thời lượng |
| `NOT_APPROVED`, `MISSING_APPROVAL`, `ID_OF_ANOTHER_PACK`, … | Quy tắc nội dung (ListeningPackValidator) |
| `STORAGE_ERROR` | Không ghi được bộ nhớ |

## Test

- Python: `python3 -m unittest discover -s tools/listening_ai/tests -t tools/listening_ai/tests` (`test_pack.py`).
- JVM: `./gradlew :app:testDebugUnitTest --tests '*ListeningArchiveImporterTest*'`. Bao gồm gói hợp lệ, gói lỗi, path traversal, zip bomb, checksum sai, schema không tương thích, import trùng, cập nhật, rollback khi DB lỗi và dọn thư mục mồ côi.
- Thiết bị: `ListeningArchiveInstallTest` với Room thật, MediaExtractor, cài lại không trùng, cập nhật giữ lịch sử, gói hỏng không đổi gì.
