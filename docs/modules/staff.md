# Staff management (module 11)

Who works in the society and when they come and go: **domestic help** that residents employ (maids,
cooks, drivers, nannies — often working for several flats) and the **society's own staff** (guards,
housekeeping, gardener, plumber, electrician, manager). One registry, verified by the committee, with a
personal entry code for each person so the guard checks them in and out in seconds and the flats they
work for get a push. Planned 2026-11-19 (the plan was merged to master with society permissions);
built on backend branch `feature/staff` off master, steps ST1–ST4 below, then [parking](parking.md).
Status: **ST1 done 2026-11-22** (registry, V40); **ST2 done 2026-11-22** (gate, V41); **ST3 done
2026-11-22** (web, branch `feature/staff` in the web repo); **ST4 done 2026-11-22** (Postman folder 24
"Staff", 57 requests; cleanup is now folder 25). Full newman run on a test server (8081): 571 requests,
891 assertions, 1 failure, the old one (cleanup can't delete the test resident, who has history).

## Before

`staff_member` existed in `society` as schema only (V1: name, phone, photo URL, type, ID proof URL,
optional flat, active) with a bare repository and no endpoints. Domestic help came in through the
visitor flow every single day — logged, approved and marked in like a stranger — or wasn't logged at
all. Nobody knew who the society's sweeper was or whether the cook's ID was ever checked.

## Decisions (product owner, 2026-11-19)

1. **Two kinds of staff, one registry.** *Domestic* staff work for one or more flats; *society* staff
   are employed by the society. Both have a name, phone, photo, staff type (maid, cook, driver, nanny,
   cleaner, guard, housekeeping, gardener, plumber, electrician, manager, other), ID proof and an entry
   code.
2. **Residents add their own help; the committee verifies.** A resident registers a person for their
   flat with photo and ID proof (Aadhaar/PAN/DL/other, number masked to the last 4 digits, plus a
   scan). The person is **PENDING** until a committee member **verifies** (or **rejects** with a reason)
   after checking the ID; only verified staff can check in with their code (setting below). If the
   phone number is already in the society's registry, the resident **links** the existing person to
   their flat instead of creating a duplicate (they see name, photo and type, never the other flats);
   a link to an already verified person needs no new verification.
3. **Work links.** A domestic staff member's link to a flat has the work (e.g. "cooking"), usual days
   and time window (shown to the guard, not enforced), a start date and whether the flat wants arrival
   pushes. Ending the link ("no longer works for us") keeps the history. A person with no active link
   can't check in.
4. **Blocking.** The committee can **block** anyone society-wide with a reason (theft, misconduct);
   the guard sees a red "Blocked — do not allow" when the code or name is entered, and every linked
   flat gets a push. Unblock is recorded too.
5. **Passcode check-in/out at the gate.** Each person has a **6-digit entry code** (unique within the
   society, regenerated on demand) and a printable ID card with photo and QR. The guard types the code
   (or scans the QR, or searches by name/phone as a fallback): the app shows photo, type and the flats
   served, and the guard marks **IN**; later **OUT**. Flats with arrival pushes on get
   `STAFF_ARRIVED` / `STAFF_LEFT`. Unverified, blocked or unlinked people are refused with the reason.
   Open entries are closed automatically at the end of the day (marked "auto check-out") so attendance
   never shows someone in for a week.
6. **Attendance comes for free.** From the gate log: days present and hours per person per month,
   visible to the flats they work for (only their own staff) and to the committee for everyone; CSV.
7. **Society staff without payroll.** For society staff the secretary records designation, shift
   (start/end), monthly salary, joining and leaving dates, and optionally links the person to an app
   user (a guard who signs in). They are verified when added. **Salary is still paid through Finance
   payments** as today; payroll, leave and advances are later.
8. **Core module.** Staff sits with the gate, so it is in **every plan** (no 402) and keeps working
   while a subscription is suspended.

## Who may do what (within one society)

| Action | Who | Permission |
|---|---|---|
| See own flat's staff, their entries and attendance; add, link, edit, end links; turn arrival pushes on/off | residents (owner and tenant side) on their own flat | `STAFF.MEMBER.VIEW` / `STAFF.MEMBER.CREATE` / `STAFF.MEMBER.UPDATE` (flat-scoped) |
| See the whole registry, verification queue, every entry and attendance; export | COMMITTEE and above | `STAFF.DIRECTORY.VIEW` / `STAFF.ATTENDANCE.EXPORT` |
| Verify or reject; block and unblock; regenerate a code | COMMITTEE and above | `STAFF.MEMBER.VERIFY` / `STAFF.MEMBER.BLOCK` |
| Add and edit society staff (designation, shift, salary, leaving) | SECRETARY and above | `STAFF.SOCIETY.MANAGE` |
| Look up by code/name, check in and out; see who is inside now | GUARD and above | `STAFF.ENTRY.CREATE` / `STAFF.ENTRY.VIEW` |

Guards see photo, type, flats served (flat numbers only) and status — not the ID proof, salary or
phone. Phone numbers are visible to the flats the person works for and to the committee.

## Settings (new group "Staff & domestic help")

- `staffVerificationRequired` (true) — off: residents' additions are verified at once.
- `staffArrivalPushDefault` (true) — default for new work links' arrival pushes.
- `staffAutoCheckoutTime` ("23:00", report zone; empty = never) — when open entries are closed.
- `maxStaffPerFlat` (10; 0 = no limit) — active work links per flat.

## Data (V40–V41)

V38–V39 went to society permissions, so staff starts at V40.

- `staff_member` (moved from `society` to the new `staff` package; the V1 table is altered, not
  recreated, V40): + kind (DOMESTIC | SOCIETY), status (PENDING | VERIFIED | REJECTED), rejection
  reason, verified by/at, rejected by/at, blocked (bool), block reason, blocked by/at, entry code (6
  digits, unique per society), photo (key/type) and ID proof (key/name/type/size; the V1 URL columns,
  `flat_id` and `is_active` are dropped), ID type and last 4 characters, phone unique per society
  (normalised to 10 digits), created/updated by and at. Society staff only: designation, shift
  start/end, monthly salary, joined on, left on, user id. A V1 row's flat became its first link.
- `staff_flat_link` (V40): staff, flat (cascade with the flat), work, days (MON..SUN), time from/to,
  notify, started on, ended on/by, added by/at — one active link per staff and flat (partial unique
  index).
- `staff_block_event` (V40): staff, blocked/unblocked, reason, by, at (history).
- `staff_entry` (V41, ST2): staff, society, in at, in by (guard), out at, out by (null for an
  automatic one), auto check-out (bool) — at most one open entry per person (partial unique index);
  attendance is computed from it.
- Permissions (V40, all of them, ST2's gate ones too): RESIDENT gets the V2-reserved
  `STAFF.MEMBER.VIEW/CREATE/UPDATE` (COMMITTEE inherits them society-wide); COMMITTEE
  `STAFF.DIRECTORY.VIEW`, `STAFF.MEMBER.VERIFY`, `STAFF.MEMBER.BLOCK`, `STAFF.ATTENDANCE.EXPORT`;
  SECRETARY `STAFF.SOCIETY.MANAGE`; GUARD (and so SECRETARY and above) `STAFF.ENTRY.VIEW/CREATE`.
  `STAFF.MEMBER.DELETE` stays unused: people are rejected, blocked or unlinked, never deleted.

## What ST1 does (as built)

- **Adding help** (`POST /api/flats/{flatId}/staff`, multipart form fields + optional `photo` and
  `idProof` parts): phone required (Indian mobile; +91, spaces and dashes dropped); an ID number keeps
  only its last 4 characters and needs an ID type. A phone already in the society answers 409 ("link
  them instead"). PENDING unless `staffVerificationRequired` is off **or the one adding is the committee**
  (their additions are verified at once). Pending people are pushed to everyone with
  `STAFF.MEMBER.VERIFY`.
- **Linking** a registered person (after `GET …/staff/lookup?phone=&flatId=`, which shows only name,
  type, photo, verified, blocked and whether this flat already has them): refused for blocked,
  rejected and departed (left on) people and when the flat already has them; `maxStaffPerFlat` counts
  active links. `notify` defaults to `staffArrivalPushDefault`.
- **Editing**: the committee anyone; the secretary society staff (and only they change employment
  details); a resident only DOMESTIC help they added that isn't verified yet. A resident's change to a
  REJECTED person (details, photo or ID proof) sends them back to PENDING for the committee.
- **Verify / reject / block / unblock / regenerate code**: reject needs a reason and only a pending
  person (a verified one is blocked instead); verify also works on a rejected person; block needs a
  reason, unblock may give one; both go to the history shown on the person's page. Reviews push the
  resident who added them; a block pushes the residents of every flat with an active link.
- **What each caller sees** (`view` in the response): FULL for the committee (and the secretary for
  society staff) — salary only for `STAFF.SOCIETY.MANAGE`; FLAT for residents of a flat the person
  works or worked for — phone, entry code and rejection reason, only that flat's links, never the ID;
  GATE for guards — name, type, status, block reason and the active flats; never phone, ID, code,
  salary or employment details. The ID proof file is committee only.
- **ID card** (`GET /api/staff/{id}/card`): committee, secretary and the person's flats; the QR payload
  is `STAFF:<societyId>:<entry code>`. Codes never start with 0.

## What ST2 does (as built)

- **Gate lookup** (`STAFF.ENTRY.VIEW`, guard and secretary and above; the committee doesn't work the
  gate): by the 6 digits or the card's QR text (a card of another society finds nobody), or by name
  (2+ characters) or 4+ digits of the phone, at most 20 people. Each result has the gate view of the
  person, `allowed`, the `refusal` reason and whether they are inside.
- **Refusals**, in this order: blocked ("do not allow" with the reason), rejected (with the reason),
  pending ("the committee has to check their ID first"), society staff after their leaving day,
  domestic help with no active link. Check-in answers 409 with the same text; so does a second
  check-in ("already inside since 08:05"). Check-out always works for someone inside, even blocked.
- **Pushes** `STAFF_ARRIVED` / `STAFF_LEFT` go to the residents of the flats whose active link has
  notify on, with the local time.
- **Auto check-out** (`StaffAutoCheckoutJob`, every `app.staff.auto-checkout-interval`, default 10
  minutes): an open entry is closed at the first `staffAutoCheckoutTime` after its check-in (that day's,
  or the next day's for someone who came later), with `autoCheckout` set and no `outBy`. An empty time
  never closes them. No push for automatic check-outs.
- **Log and attendance**: the committee sees every entry and everyone (optionally narrowed by flat or
  person); a resident gives their `flatId` and sees only visits made while the person worked for that
  flat. Attendance per month: days with a check-in, minutes (an open visit counts up to now), visits and
  the days. For a flat it lists everyone who worked for it that month, zeros included; for the society,
  everyone verified plus anyone with a visit. CSV (committee): `staff_id, name, kind, type,
  days_present, hours, visits, days`.

## Web (ST3, as built)

- **My staff** (`/my-staff`, residents with a flat; a chip per flat when they have several): a card per
  person with photo, state, schedule, entry code, phone and this month's days and hours; the
  notification toggle; change days and times, print the ID card (verified only), "no longer works for
  us"; people who left behind a toggle. **Add staff** asks for the mobile number first: someone
  registered is shown (name, photo, type, verified) and linked; otherwise name, type, ID type and
  number, photo (camera on phones) and ID scan, plus the work details.
- **Staff** (`/staff`, committee): views To verify (default), Everyone, Domestic help, Society staff,
  Blocked; search by name, phone or code; type filter; attendance CSV for a month; the secretary adds
  society staff (designation, shift, salary, dates).
- **A person** (`/staff/:id`, anyone who may see them): photo, state with the block or rejection reason,
  entry code; details (ID last 4, employment, who added and verified); the flats they work for (edit or
  end your own flat's link); visits by month with days and hours; block history. Actions by
  permission: verify, reject with a reason, block and unblock with a reason, new entry code, edit,
  photo and ID proof upload, view the ID proof, print the ID card.
- **Staff at the gate** (`/gate/staff`, `STAFF.ENTRY.VIEW`): a 6-digit code field (looks up as soon as
  6 digits are typed), **Scan card** with the camera where the browser has `BarcodeDetector` (Chrome,
  Edge, Android), and search by name; each result says why they may not come in, or offers Check in /
  Check out; below, who is inside, refreshed every 15 s. The visitor gate links to it with the inside
  count; guards without the visitor gate get "Staff gate" in the menu.
- **Dashboard** cards: "Staff to verify" (committee) and "Staff inside" (staff gate). Push taps open the
  person (`STAFF_VERIFICATION_PENDING`, `_VERIFIED`, `_REJECTED`, `_BLOCKED`) or My staff
  (`STAFF_ARRIVED`, `STAFF_LEFT`).
- The ID card prints in a new window: society, photo, name, designation or type, flats, a QR of
  `STAFF:<societyId>:<code>` and the code in large digits.

## Pushes

`STAFF_VERIFICATION_PENDING` (COMMITTEE and above), `STAFF_VERIFIED` / `STAFF_REJECTED` (the adding
resident), `STAFF_BLOCKED` (every linked flat), `STAFF_ARRIVED` / `STAFF_LEFT` (linked flats with
notify on).

## Endpoints

Built in ST1:

- `GET /api/societies/{id}/staff?kind=&status=&type=&blocked=&q=` — directory (committee; q matches
  name, phone or the exact code) · `GET /api/flats/{flatId}/staff?includeEnded=` — a flat's staff with
  that flat's links.
- `POST /api/flats/{flatId}/staff` (multipart: fields, `photo`, `idProof`) — add domestic help;
  `GET /api/societies/{id}/staff/lookup?phone=&flatId=` — the existing person to link, or 404;
  `POST /api/flats/{flatId}/staff/{staffId}/link`, `PUT …/link`, `POST …/link/end`.
- `POST /api/staff/{id}/verify`, `/reject {reason}`, `/block {reason}`, `/unblock {reason?}`,
  `/regenerate-code`.
- `POST /api/societies/{id}/staff/society` (secretary) and `PUT /api/staff/{id}` (details; `society`
  object for employment details); `PUT /api/staff/{id}/photo`, `PUT /api/staff/{id}/id-proof`
  (multipart `file`).
- `GET /api/staff/{id}`, `/photo`, `/id-proof` (committee only), `/card` (ID card data with QR payload).

Built in ST2:

- Gate: `GET /api/societies/{id}/staff/gate?code=|q=` (lookup with the refusal reason, if any),
  `POST /api/staff/{id}/check-in`, `POST /api/staff/{id}/check-out`,
  `GET /api/societies/{id}/staff/inside` (who is in now, longest first).
- `GET /api/societies/{id}/staff/entries?from=&to=&staffId=&flatId=` (local days, inclusive, at most
  366 days and 10,000 rows), `GET /api/societies/{id}/staff/attendance?month=2026-11&flatId=`,
  `…/attendance/export?month=&flatId=` (CSV, committee).

## Module dependencies

`staff` → `common`, `authorization`, `society`, `user`, `notification`. It doesn't use `visitor`: staff
entries are their own log; the gate screen shows both side by side in the web.

## Build steps

| Step | What | Done when |
|---|---|---|
| ST1 ✅ | V40: move `StaffMember` out of `society` into `staff`; kinds, registry, photo and ID proof, link-by-phone, work links, verification, block/unblock with history, entry codes, society staff details, settings, pushes, `ModuleDependencyTest` | Tests: residents only on their own flat; duplicate phone links instead of duplicating; verification required/not per setting; rejected/blocked visible with reason; guards never see ID proof or salary; code unique per society and regenerated |
| ST2 ✅ | V41: gate lookup by code/QR/name, check-in/out, refusals (pending, rejected, blocked, no active link), one open entry per person, arrival/leave pushes per link, auto check-out job, inside-now, entries, monthly attendance, CSV | Tests: refusals with reasons; double check-in 409; pushes only to linked flats with notify on; auto check-out closes yesterday's entries; attendance days/hours; residents see only their staff |
| ST3 ✅ | Web: "My staff" (add with photo/ID, link existing, work details, end, pushes toggle, attendance); committee Staff directory with verification queue, block/unblock, ID card print; society staff (secretary); gate "Staff" tab (code pad, QR scan, inside now, in/out); dashboard card "Staff inside" for guards | Unit tests, build |
| ST4 ✅ | Postman folder, docs | Full Postman run |

Each step ends with the suite passing and its own commit.

## Answered questions (product owner, 2026-11-19)

1. **Scope:** domestic help and society staff, one registry.
2. **Gate:** passcode (6-digit code / QR card) check-in and out, with arrival pushes; attendance from it.
3. **Registration:** residents add their own help, the committee verifies; an existing person is linked.
4. **Payroll:** not now — salary and shift are recorded, paid through Finance.
5. **Plans:** staff is core (every plan).

My calls (say if you want them changed): one person, many flats, keyed by phone within a society; 6-digit codes; auto check-out at 23:00; ID numbers kept only as the last 4 digits; time windows
shown to the guard but not enforced; no ratings/reviews or "find a maid" directory in V1.

Calls made while building ST1 (say if you want them changed): a phone number is required for everyone
(it is what links one person to many flats); help the committee adds is verified at once; a resident
may fix help they added until it is verified, and fixing a rejected person asks the committee again;
rejected or blocked people can't be linked to another flat; salary is visible to the secretary and
above only (committee members see designation and shift); guards see the block reason.
