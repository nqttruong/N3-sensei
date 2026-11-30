# Kiểm tra dữ liệu N2 (tự sinh bởi tools/content/n2_anki/build_dataset.py)

Phiên bản dataset: `af82dd817c59abda` · công cụ `n2-anki/1`. Không sửa tay: chạy lại công cụ.

## Trước và sau

| | Nguồn (Anki) | Gói chuẩn hóa | Loại ra | Cần kiểm tra |
|---|---|---|---|---|
| Từ vựng | 1229 note | 1228 mục, 1509 câu ví dụ, 10 bài | 1 | 42 |
| Ngữ pháp | 139 note | 138 mẫu, 122 câu ví dụ, 20 bài | 1 | 12 |
| Kanji | 2278 note | 448 chữ, 1808 từ ví dụ, 18 bài (gói staging, tools/content/n2_kanji) | 1 note | xem review.tsv |
| Media | 642 file | 0 (không đưa vào gói) | | |

Nguồn: 3646 note, 3646 thẻ, 48 deck con, 6175 lượt ôn (chỉ đếm, không xuất).

## Nhóm dữ liệu có thật trong nguồn

| Nhóm | Số lượng | Căn cứ |
|---|---|---|
| vocabulary | 1229 | deck N2::Từ Vựng N2::*, note types TuVungN2_Model/TuVungN2_Visual_Model |
| kanji | 2278 | deck N2::Kanji N2::* (tools/content/n2_kanji) |
| grammar | 139 | deck N2::Ngữ Pháp N2::* |
| reading | 0 | không có deck/note đọc hiểu (deck khớp: []) |
| listening | 0 | không có audio: 0 tham chiếu [sound:], 0 file audio (deck khớp: []) |
| examQuestions | 0 | không có câu hỏi trắc nghiệm có đáp án; note type không dùng: []; deck khớp: [] |
| explanation | 139 | giải thích ngữ pháp nằm trong mặt sau thẻ ngữ pháp (Ý nghĩa, Cách chia, Bối cảnh, Mẹo nhớ); không có lời giải đề thi |
| mediaAssets | 642 | ảnh minh họa (HinhMinhHoa của từ vựng, ảnh trong thẻ Kanji); không đưa vào gói |
| other | 0 | [] |

## Vấn đề theo mã

| Nhóm | Mức:mã | Số |
|---|---|---|
| vocabulary | `error:duplicate-entry` | 1 |
| vocabulary | `info:also-in-n3` | 7 |
| vocabulary | `info:no-furigana-alignment` | 51 |
| vocabulary | `info:reading-whitespace-removed` | 9 |
| vocabulary | `info:same-word-other-meaning` | 11 |
| vocabulary | `warning:example-translation-count-mismatch` | 1 |
| vocabulary | `warning:example-without-translation` | 3 |
| vocabulary | `warning:expression-has-annotation` | 7 |
| vocabulary | `warning:no-example` | 31 |
| grammar | `error:missing-structure` | 1 |
| grammar | `info:also-in-n3` | 23 |
| grammar | `info:cloze-sentence` | 20 |
| grammar | `info:label-repeated` | 7 |
| grammar | `warning:example-without-translation` | 1 |
| grammar | `warning:pattern-from-structure` | 4 |
| grammar | `warning:pattern-repeated` | 7 |
| grammar | `warning:structure-unlabeled` | 2 |
| grammar | `warning:translation-unlabeled` | 1 |

## Media

642 file, định dạng {'jpeg': 4, 'png': 638}, nén 409,430,533 byte, giải nén 415,336,432 byte. Vấn đề: không có.

## ID

Tiền tố: {'vocabulary': 'n2v-v<note id>', 'vocabularyExample': 'n2v-x-<note id>-<n>', 'grammar': 'n2g-g<note id>', 'grammarExample': 'n2g-x-<note id>-<n>', 'lessons': 'n2v-lNN / n2g-lNN'}. Trùng với gói đi kèm (mimikara-n3-vocab, n2-kanji, n3-grammar, n3-kanji, n3sensei-illustration): 0.

Trùng nội dung với N3 (thông tin, vẫn giữ): 7 từ, 23 mẫu ngữ pháp.

Bố cục thẻ ngữ pháp: {'back-pattern': 12, 'back-pattern-line': 4, 'back-structure': 1, 'front-pattern': 112, 'front-structure': 6, 'structure-field': 4}.

## Kanji N2 (gói staging so với gói đang phát hành)

- Chữ Hán: 448 (đang phát hành 448), cùng id: True, cùng id bài: True.
- Từ ví dụ: 1808 (đang phát hành 1811); không còn trong bản xuất mới: 3; mới: 0; nội dung đổi do sửa trong Anki: 20.
- Chữ Hán có dữ liệu đổi: 3 (n2k-k05727, n2k-k06fc3, n2k-k08d8a).
- Note bị bỏ qua: ["note 1788073144365 (味が入濃い): no reading: ['Nồng', 'あじが iri こい', 'Giàu hương vị']"].
- Không đưa vào vì đã có ở N3: 祭調殺寝脂.

## Bản ghi lỗi / cần kiểm tra (83 dòng, đầy đủ ở review.tsv)

- **grammar · missing-structure** `n2g-g1791901427445` (note 1791901427445, Chương 02): 〜だけに — 
- **kanji · kanji-note-skipped** `` (note 1788073144365, ):  — note 1788073144365 (味が入濃い): no reading: ['Nồng', 'あじが iri こい', 'Giàu hương vị']
- **vocabulary · duplicate-entry** `n2v-v1795672111981` (note 1795672111981, Bài 07 - Katakana (7章)): マーク — trùng n2v-v1795672111631

## Checksum

| File | SHA-256 | Byte |
|---|---|---|
| kanji/n2-kanji.json | `9c51ce73e631afa06fa7ef2b62c7c6ea746d3bce2dee1c24ab3833bc44c2760a` | 1,046,909 |
| kanji/report.json | `ac29e14a5ccb6592d0b1b8b690586cd124f22d46fca7d8d8999606f0c5d7b673` | 7,553 |
| media-manifest.json | `4dacceb8b5156186ebfeb6654959e45c674f56ed4cf7eff2a1915c380db4bbad` | 252,505 |
| n2-dataset.json | `53ec549973d0fe74f922687f38fd6a304cc6e83543235ffa98822bc074fac905` | 2,004,826 |
| n2-grammar.json | `2c1dcfea3084dcbdb690becba0fad0c5007dca14f698ba0e57f8e153889f97aa` | 204,699 |
| n2-vocab.json | `07843311d1a29280d738d0cc2b48615792d8b46bc367ea959ef880814a0c0fb3` | 1,409,012 |
| review.tsv | `00ec7d81e1b26699646aafc188c8f84d989f44bc7c2065022c113d8eaf6e0727` | 13,819 |
| stats.json | `ff4347d7eb8ce90c5739b2e96336840b72ec7a435c6636a48d3b93c3a4085a2e` | 637 |
| validation-report.json | `3d2f49c12334c77199c9087e8c8d4a4f122bf960797bf874c60f89392690a2c1` | 3,355 |

Nguồn: collection.anki21b `6ad58a34cec9a44e…`, collection.anki2 `7e5012fe8d9f446b…`, media `a9a17413511bd620…`, meta `2d88972e9536ba54…`; bộ media `22d70ad76abe86c9…` (642 file).
