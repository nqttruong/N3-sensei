# Android ↔ Web review-session continuity (Room v19)

> **Lưu ý (2026-12-10):** Đồng bộ JLPT AI Review và mục JLPT AI Review đã được gỡ khỏi app Android (giai đoạn 1.2). Tài liệu này chỉ còn giá trị lịch sử. Xem `docs/APP_AUDIT.md` §5.4–5.5 và `docs/LISTENING_ROADMAP.md` M2.

Status: **Android client implemented and tested against a backend-faithful fake. Not yet tested against the real server with a real phone.**
Contract: Web `docs/CROSS_DEVICE_SYNC_API_CONTRACT.md` (`learning-session-sync/1`), as implemented in Web Alembic 0016.
Source of truth: `backend/app/sync/learning_sessions.py` and `session_schemas.py`.
This document contains no credentials, tokens or learning data.

## 1. What it does

1. Android builds the queue once, when a session starts.
2. Before the first card is shown, it stores the queue in Room in one transaction. The stored data is:
   - the position of each card;
   - the item;
   - a `slot_id` and a `request_id` (UUIDs);
   - the content pin (pack and hash);
   - the reason the card is in the session;
   - the frozen ladder and time zone.
3. Reopening the review screen in the same scope continues that session at its first pending slot. The Review screen also lists in-progress sessions with "Tiếp tục" and "Để sau".
4. Sync uploads the manifest. Answers given on Android after the manifest are sent through `/answers`.
5. Answers given on Web come back through the session feed. They are applied locally, so Android continues after them.

## 2. Room v18 → v19 (additive, `N3Migrations.MIGRATION_18_19`)

| Table | Change |
|---|---|
| `review_sessions` | New columns: `scope_key`, `status` (default `LEGACY`), `ladder`, `time_zone`, `revision`, `sync_state` (default `LOCAL_ONLY`), `sync_server`, `remote_status`, `sync_error`, `manifest_hash`. New index on `status`. |
| `review_session_slots` (new) | Primary key `(session_id, position)`. Unique `slot_id` and unique `request_id`. Columns: item, `source_pack_id`, `content_hash`, `reason`, `outcome` (PENDING/ANSWERED/SKIPPED_LIMIT/UNAVAILABLE), `answer_origin` (ANDROID/WEB), server status and reason, `answer_sync`, `conflict`, the server's rating and schedule, `srs_divergent`. |
| `session_sync_outbox` (new) | One row per operation: `operation_id`, kind (MANIFEST/ANSWER/PAUSE/RESUME), fixed payload, state (PENDING/ACKED/CONFLICT/REJECTED), attempts, last error. Rows are never deleted. |
| `session_sync_cursor` (new) | Feed cursor per server. It moves only in the same transaction as the page it applies. |

What the migration does not touch:
- No row of `learning_progress`, `review_records`, `item_marks` or any other table changes.
- Old sessions become `LEGACY`. They are never resumed or uploaded, because their counters cannot rebuild a queue.

## 3. Mapping: Android → contract → backend

| Android (Room) | Contract / request field | Backend model |
|---|---|---|
| `review_sessions.id` (UUID) | path `session_id` | `LearningSyncSession.id` |
| `scope_key` (`SCHEDULED:ALL`, `DUE_ONLY:KANJI`…) | `scope.content_types` (lower case) | `scope` |
| `ladder`, `time_zone` | `algorithm.ladder`, `algorithm.time_zone` (IANA), `version=ladder-v1` | `algorithm` |
| sha256(`ladder|zone`)[:16] | `algorithm.settings_revision` | `algorithm` |
| `started_at` | `client_created_at` (UTC, milliseconds, `Z`) | `client_created_at` |
| `slot.position` / `slot_id` / `request_id` | `slots[].position` / `slot_id` / `request_id` | `LearningSyncSessionSlot` |
| `item_type` / `item_id` | `content_type` (lower case) / `source_item_id` | `item_type` / `source_item_id` |
| `source_pack_id` / `content_hash` | `source_pack_id` / `content_hash` | `source_pack_id` / `source_content_hash` |
| `outcome` at manifest build | `status`: `answered` (Android, event already pushed), `skipped_limit`, otherwise `pending` | `status` |
| `review_records` (rating, `reviewed_at`) | `/answers`: `rating`, `occurred_at`, plus `expected_revision` and `operation_id` | `LearningSyncSessionAnswer` |
| `revision`, `remote_status` | response `revision` / `status`, feed `session` entries | `revision` / `status` |
| PAUSE / RESUME operation | `PATCH {status: paused}` / `POST …/resume {lease_seconds: 30}` | `LearningSyncSessionOperation` |

### Content hash

Web stores `canonical_hash(item)`, defined in `learning_content/source.py`:

```python
sha256(json.dumps(item, ensure_ascii=False, sort_keys=True, separators=(",", ":")))
```

It is computed over the raw item object of the Git-tracked asset packs. `data/sync/ContentPins.kt` reproduces this byte for byte. `ContentPinsTest` checks it against Python on 11 sample items and on a digest covering all 1,959 bundled items.

When a pack changes, regenerate `ALL_ITEMS_DIGEST` with:

```python
import json,hashlib
h=lambda v: hashlib.sha256(json.dumps(v,ensure_ascii=False,sort_keys=True,separators=(",",":")).encode()).hexdigest()
lines=[]
for f in ["n3sensei-illustration","mimikara-n3-vocab","n3-grammar","n3-kanji","n2-kanji"]:
    d=json.load(open(f"app/src/main/assets/content/{f}.json"))
    for l in d["lessons"]:
        for t in ("vocabulary","kanji","grammar"):
            for it in l.get(t,[]): lines.append(f'{t.upper()}\t{it["id"].strip()}\t{d["pack"]["id"]}\t{h(it)}')
lines.sort(); print(hashlib.sha256("\n".join(lines).encode()).hexdigest())
```

Known cases where the Android hash differs from Web's. In each case Web reports the slot `unavailable` (`content_version_mismatch`), the slot keeps its position, and nothing is replaced:
- An item that has an example whose source is not approved on Web. Web filters `examples` before hashing.
- The Web-side override for `n3k-k04f38`.
- An installed pack that differs from the commit Web imported.
- Items outside the bundled packs (user words, imported files). These get the local pin `android-local`, and Web reports `content_not_found`.

## 4. Resume algorithm

1. The review screen asks for the stored session: the one named in the route, or the latest ACTIVE session of the same scope with a pending slot.
2. Before showing it, Android repairs any interrupted answer: a pending slot whose `request_id` already has a review record becomes ANSWERED.
3. If the session is synced, Android pulls the session feed, best effort, with a 4 s limit.
4. The cards are the PENDING slots, in frozen order. Each card uses its own `request_id`. Content missing on this device marks the slot UNAVAILABLE in place, and the card is not shown.
5. An answer goes through `SubmitReviewUseCase` with the session's frozen ladder and zone. Then the slot is settled:
   - ANSWERED only if the record exists (the SQL checks it with `EXISTS`);
   - SKIPPED_LIMIT if the daily new-item limit was reached.
   - If a Web answer was already applied for that slot, the submit returns DUPLICATE and the screen says so. The local rating is not recorded.
6. When no slot is pending, the session becomes COMPLETED. If Web completed it, the screen says so ("đã hoàn thành trên Web") instead of starting a new queue.

## 5. Sync order and rules (`data/sync/SessionSyncer.kt`)

The order inside `syncNow` is:
1. content pull;
2. history `/sync/push`;
3. progress snapshot;
4. sessions:
   1. pull the session feed;
   2. build manifests;
   3. send manifests;
   4. queue answers;
   5. send answers and pause/resume, in order.

The session step makes no network call at all when there is no v19 session to sync.

A manifest is built once, and only when both of these hold:
- every Android-answered slot's record is already acknowledged by `/sync/push`. The server links these answers to the existing events and does not run SRS a second time.
- a snapshot has been acknowledged for the current pairing (`srs_ready`). A new pairing re-sends the current snapshot first.

Its body is stored and retried exactly. A lost response returns `duplicate`.

How each operation type is retried:

| Operation | What is fixed | What a retry sends |
|---|---|---|
| ANSWER | `operation_id` and the semantic payload | Same `operation_id` and payload. `expected_revision` is filled at send time, because the server's payload hash excludes it. |
| PAUSE / RESUME | `expected_revision` is stored before the first send, because the server hashes it | On `revision_conflict` the operation is closed as REJECTED. A new operation with a new ID is queued, only if the change still matters. |

How each server answer is handled:

| Server answer | Android action |
|---|---|
| `applied` / `duplicate` | ACKED; revision updated. The server schedule is compared with the local one. A difference sets `srs_divergent`; nothing is overwritten. |
| 409 `revision_conflict` | Refresh (GET detail plus feed), then retry once with the same operation ID. |
| 409 `session_not_active` | Resume the session on the server (lease 30 s), then retry. |
| 409 `slot_conflict`, `request_id_conflict`, `slot_identity_conflict`, `session_completed` | Refresh. If the slot is unavailable on the server: NOT_SENDABLE. If the slot is still pending behind an earlier slot: wait. Otherwise: CONFLICT. |
| 409 `srs_snapshot_required` | Wait, and show the reason. |
| 409 `content_unavailable` | REJECTED; slot NOT_SENDABLE. |
| 409 `session_claimed` | Wait. Web is holding the lease. |
| 409 `session_manifest_conflict` | Session CONFLICT. It continues on this device only, with a new ID needed for any new work; the queue is never overwritten. |
| 409 `answered_event_not_received` | The manifest stays PENDING and is retried after the history upload. |
| 401 | Sync stops. Outbox, records and credential are kept. |
| 403 / 404 / 422 | REJECTED with the server message. Not retried automatically. |
| 429 / 5xx / network | Kept as PENDING. The same IDs are sent next time. |

### Web answers and conflicts (no last-write-wins)

- **Web answered a slot with no local answer.**
  - Android writes one review record with the slot's `request_id`.
  - It schedules the item with the session's frozen ladder and zone (ladder-v1).
  - The record is never sent back through `/sync/push`; those queries exclude `answer_origin='WEB'`.
  - If the local schedule is already newer than the Web answer, only the history record is written and the slot is marked divergent.
- **The feed has an answer for a slot that Android answered differently.**
  - The server keeps the answer that committed first.
  - The local answer, its record and its local SRS effect stay. The slot is marked `conflict`.
  - The Sync section shows it. "Đã hiểu, giữ cả hai" acknowledges it without changing either side.
- **The feed has an answer equal to Android's own.** Android treats it as ACKED; there is no second send.

## 6. SRS authority

| Data | Authoritative source |
|---|---|
| Android `learning_progress` | The Android scheduler, applied to local answers and to Web answers. |
| Web shared projection (`learning_sync_progress`) | The server. |

Rules:
- The two schedulers are the same algorithm: ladder-v1, with vectors V01–V17 passing on both sides.
- Each session freezes its ladder and zone, and both sides schedule its answers with them.
- A difference is recorded (`srs_divergent`), never copied.
- The server never re-runs SRS for answers linked at manifest time.
- Android answers after the manifest produce one `/sync/push` history event and one session answer. The server makes one shared transition; `/sync/push` does not schedule.

## 7. What Web should fix or add

1. **Content hash portability.** Web filters `examples` by approved sources and applies a Web-only override before hashing. Android cannot reproduce that, so affected slots become unavailable. Suggestions:
   - hash the raw source item;
   - or expose `content_hash` per item to devices.
2. **No way to record a skip after the manifest.** A slot skipped on Android for the daily limit after upload stays pending on the server, and Web will offer it.
3. **Pagination.** The session list has no pagination.
4. **Feed scope.** The change feed returns every session. Android ignores sessions created on other devices; adopting them is not implemented.
5. **`srs_ready` is fixed at manifest time.** If the snapshot arrives late, that session can never be answered on Web. Android works around this by waiting for the snapshot before building the manifest.
6. **Answer request schema.** `SessionAnswerIn` does not accept the client's own transition (`schedule_before`/`after`, `step_after`). Android answers are re-scheduled on the server from the shared projection, so divergence can only be detected, not prevented.
7. **Seeding of the shared projection.** It is seeded once, from the Android snapshot or from an earlier shared value. Later Android-only reviews of the same item, outside sessions, are not reflected. This needs an explicit Web policy.

## 8. Tests

- **JVM:**
  - `ContentPinsTest` checks the Python-equivalent hash, including all 1,959 items.
  - `ReviewSessionResumeTest` covers 8 resume cases.
  - Existing tests are unchanged.
- **Emulator:** `SessionContinuitySyncTest` runs 16 cases against `SessionEndpointFake`, which follows `learning_sessions.py`. They map to the 14 required cases:
  1. 12/30, then Web resumes at slot 13;
  2. Web answers slot 13, Android continues at 14;
  3. manifest retry is not duplicated;
  4. answer retry is not duplicated;
  5. a completed session takes no answers and is not resumable;
  6. network lost after commit, retried after an app restart;
  7. Android offline while Web answers;
  8. two devices answer one slot;
  9. a changed content version stays unavailable in place;
  10. app restart, plus repair of an interrupted answer;
  11. migration 18→19;
  12. a revoked credential;
  13. a legacy session without a queue;
  14. no double SRS transition, including a full feed replay.

  Plus: the manifest waits for history and snapshot, and pause/resume.

## 9. Manual E2E (real phone or emulator with a real server)

1. Pair with QR (existing flow). Start a mixed review and answer 12 cards. Leave the screen.
2. In Settings → Đồng bộ, press "Đồng bộ ngay". Expected: "phiên học: 1 phiên mới…"; the Phiên ôn line shows 1 synced.
3. On Web → Reviews → resume. Expected: the session shows 12/30 and opens on card 13. Answer cards 13 to 17.
4. On Android, open Ôn tập. The "Phiên đang dở" card shows the session. Press "Tiếp tục". Expected:
   - the first card is 18, numbered "18 / 30";
   - the banner says 5 cards were answered on Web.
5. Answer card 18 and sync. On Web, the session continues at 19.
6. Conflict check: turn the phone offline and answer card 19. On Web, answer 19 differently. Bring the phone online and sync. Expected:
   - Sync shows 1 conflict;
   - the phone keeps its answer;
   - Web keeps its answer.

Do not report E2E as PASS until these steps were run with the real server.
