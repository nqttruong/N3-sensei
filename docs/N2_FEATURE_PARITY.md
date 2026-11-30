# N3/N2 feature parity

Every learning feature uses the same engine at both levels. Content queries, lists and counts are filtered by the level chosen on Home (`StudyLevels.selected`, the DataStore key `study_level`); an item's level is the level of its lesson. This page records what works with N2, what has no data, and what is still missing. It reflects 2026-11-27.

## Data actually available

| Content | N3 | N2 | Note |
|---|---|---|---|
| Vocabulary | 910 (880 Mimikara + illustration pack) | 1228 | N2: all have a reading and a Vietnamese meaning; 1193 have an example |
| Vocabulary examples | 870 | 1509 | Every one has `translationVi` |
| Kanji | 393 | 448 | N2: 447/448 have on readings, 372 have kun readings, all have Hán Việt and stroke count |
| Grammar | 174 | 138 | N2: 137 have usage; 121 have examples (17 have none in the source); none has `cautionNote` |
| Grammar exercises (`exercises`) | 7 | 0 | The 7 are in the N3 illustration pack; the N3 grammar pack and the N2 packs have none; none were made up |
| Exam sets (`exam_sets`) | 0 | 0 | No production code writes sets (only tests). The engine supports any level |
| JLPT AI Review (Web) | depends on Web | depends on Web | `synced_exams.jlpt_level` comes from Web |
| Contrast Lab | yes | no | N3 content only |

## Answer index convention (verified, no conversion)

All three question sources are **0-based** into `options`:
- local exam engine: `ExamGrading.isCorrect` checks `input.index == answerIndex`; the validator requires `answerIndex in options.indices`;
- content-pack exercises: `ContentPackValidator` requires `answerIndex in options.indices`;
- Web: `AndroidSyncClient` rejects a verified `answer_index` outside `0 until options.length()`; `JlptQuestion.verifiedAnswerIndex` keeps it as is.

The N3 and N2 question structures are the same (same DTO, same fields). Tests: `exams_errors_andAnalysis_followTheLevel_andAnswerIndexIsZeroBased` and `webAiReview_showsTheStudyLevel_andEntriesOfUnknownLevel`.

## Parity table

✅ works with N2 · ⚪ no data (same code, nothing to show) · ⚠️ limitation

| # | Feature | N3 | N2 | How it follows the level | Tests |
|---|---|---|---|---|---|
| 1 | Vocabulary list | ✅ | ✅ | `ItemBrowserViewModel(studyLevel)`; vocabulary groups numbered per level | `StudyLevelSwitchTest` |
| 2 | Vocabulary detail | ✅ | ✅ | By id; N2 examples and translations | `details_ofN2Items_…` |
| 3 | Japanese / Vietnamese search | ✅ | ✅ | `ItemQuery(text, jlptLevel)` over `search_text` (expression, reading, meaning) | `search_inJapaneseAndVietnamese_…` |
| 4 | Kanji and readings | ✅ | ✅ | Lists, details, N2 course | `details_…`, `StudyLevelSwitchTest` |
| 5 | Grammar and examples | ✅ | ✅ (121/138 have examples) | Lists, details, N2 course | `details_…` |
| 6 | Flashcards (Practice) | ✅ | ✅ | Course lesson by `courseLevel`; marked items by `PracticeRoute.level` | `markedFlashcards_ofN2_…`, `flashcards_andMarks_…` |
| 7 | Multiple-choice quiz | ✅ (7 grammar exercises, illustration lesson) | ⚪ | Questions come from exam sets (none at either level) and grammar exercises (7 in the N3 illustration pack, none in N2) | `EndToEndTest.grammarExercise_…`; engine: `exams_errors_…` |
| 8 | Reading | ⚪ | ⚪ | An exam skill (`ExamSkill.READING`); no set | same |
| 9 | Listening | ⚪ | ⚪ | An exam skill; no set and no audio | same |
| 10 | Exam practice | ⚪ | ⚪ | List filter defaults to the level; JLPT analysis and weak points count sets of the level | `exams_errors_…` |
| 11 | Bookmarks (marked) | ✅ | ✅ | `observeMarkedCount(level)`, marked list per level | `flashcards_andMarks_…` |
| 11b | Favourites (words saved from "Dịch nhanh") | ✅ | ✅ | Belong to "Từ của tôi", at every level (on purpose) | — |
| 12 | Attempt history | ✅ | ✅ | Per exam set (one level each); recent review sessions on Home per level | `exams_errors_…` |
| 13 | Review wrong answers | ✅ | ✅ | Error notebook defaults to the level (survives process death); due count and error review session per level; unknown level counts as N3 | `errorNotebook_…`, `exams_errors_…` |
| 14 | Answers and explanations | ✅ | ✅ | Stored with the question; Web mistakes and AI review filtered by level (unknown level shown at every level) | `webMistakes_…`, `webAiReview_…` |
| 15 | Resume | ✅ | ✅ | Review session: N3 keeps key `SCHEDULED:ALL`, N2 uses `…:N2`; exam attempts per set | `ReviewSessionResumeTest`, `ExamEngineTest` |
| — | Contrast Lab | ✅ | ⚪ | Disabled at N2 with a message | — |

## Remaining limitations

1. **No exam sets in production** (N3 and N2): the quiz, reading, listening and exam practice depend on them. An import path for exam sets is needed (with no generated content).
2. **Practice (flashcards) does not resume** after the app is closed, at either level. The review session does.
3. **Widget and reminders** stay on the N3 course, because their saved choices are lesson numbers.
4. **17 N2 grammar points have no example and none has `cautionNote`** (source data); the screens show what exists.
5. **"Từ của tôi"** shows at every level.
6. **N2 is offline only (PR 8).** N2 progress, answers and sessions are never sent to JLPT AI Review; N3 sync is unchanged. See `docs/PR8_ANDROID_OFFLINE_REPORT.md`.
