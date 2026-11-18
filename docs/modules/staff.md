# Staff management (module 11)

Who works in the society and when they come and go: **domestic help** that residents employ (maids,
cooks, drivers, nannies — often working for several flats) and the **society's own staff** (guards,
housekeeping, gardener, plumber, electrician, manager). One registry, verified by the committee, with a
personal entry code for each person so the guard checks them in and out in seconds and the flats they
work for get a push. Planned 2026-11-19 on backend branch `feature/staff-parking` (on top of
`feature/subscription`); build steps ST1–ST4 below, then [parking](parking.md) on the same branch.

## Today

`staff_member` exists in `society` as schema only (V1: name, phone, photo URL, type, ID proof URL,
optional flat, active) with a bare repository and no endpoints. Domestic help comes in through the
visitor flow every single day — logged, approved and marked in like a stranger — or isn't logged at
all. Nobody knows who the society's sweeper is or whether the cook's ID was ever checked.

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

## Data (V38–V39, planned)

- `staff_member` (moved from `society` to the new `staff` package; the V1 table is altered, not
  recreated): + kind (DOMESTIC | SOCIETY), status (PENDING | VERIFIED | REJECTED), rejection reason,
  verified by/at, blocked (bool), block reason, blocked by/at, entry code (unique per society), photo
  and ID proof stored like other attachments (key/name/type/size; the V1 URL columns are dropped), ID
  type and last 4 digits, phone unique per society (normalised), created/updated by and at.
  Society staff only: designation, shift start/end, monthly salary, joined on, left on, user id.
- `staff_flat_link`: staff, flat, work, days (set of weekdays), time from/to, notify on entry, started
  on, ended on, added by — one active link per staff and flat.
- `staff_block_event`: staff, blocked/unblocked, reason, by, at (history).
- `staff_entry` (V39): staff, society, in at, in by (guard), out at, out by, auto check-out (bool) — at
  most one open entry per person (partial unique index); attendance is computed from it.
- Permissions as in the table above, seeded by rank like the other modules.

## Pushes

`STAFF_VERIFICATION_PENDING` (COMMITTEE and above), `STAFF_VERIFIED` / `STAFF_REJECTED` (the adding
resident), `STAFF_BLOCKED` (every linked flat), `STAFF_ARRIVED` / `STAFF_LEFT` (linked flats with
notify on).

## Endpoints (planned)

- `GET /api/societies/{id}/staff?kind=&status=&type=&q=` — directory (committee) ·
  `GET /api/flats/{flatId}/staff` — a flat's staff with links.
- `POST /api/flats/{flatId}/staff` (multipart: details, photo, ID proof) — add domestic help;
  `GET /api/societies/{id}/staff/lookup?phone=` — the existing person to link, if any;
  `POST /api/flats/{flatId}/staff/{staffId}/link`, `PUT …/link`, `POST …/link/end`.
- `POST /api/staff/{id}/verify`, `/reject {reason}`, `/block {reason}`, `/unblock`, `/regenerate-code`.
- `POST /api/societies/{id}/staff/society` and `PUT /api/staff/{id}` — society staff (secretary).
- `GET /api/staff/{id}`, `/photo`, `/id-proof` (committee only), `/card` (ID card data with QR payload).
- Gate: `GET /api/societies/{id}/staff/gate?code=|q=` (lookup with the refusal reason, if any),
  `POST /api/staff/{id}/check-in`, `POST /api/staff/{id}/check-out`,
  `GET /api/societies/{id}/staff/inside` (who is in now).
- `GET /api/societies/{id}/staff/entries?from=&to=&staffId=&flatId=`,
  `GET /api/societies/{id}/staff/attendance?month=2026-11&flatId=`, `…/attendance/export` (CSV).

## Module dependencies

`staff` → `common`, `authorization`, `society`, `user`, `notification`. It doesn't use `visitor`: staff
entries are their own log; the gate screen shows both side by side in the web.

## Build steps

| Step | What | Done when |
|---|---|---|
| ST1 | V38: move `StaffMember` out of `society` into `staff`; kinds, registry, photo and ID proof, link-by-phone, work links, verification, block/unblock with history, entry codes, society staff details, settings, pushes, `ModuleDependencyTest` | Tests: residents only on their own flat; duplicate phone links instead of duplicating; verification required/not per setting; rejected/blocked visible with reason; guards never see ID proof or salary; code unique per society and regenerated |
| ST2 | V39: gate lookup by code/QR/name, check-in/out, refusals (pending, rejected, blocked, no active link), one open entry per person, arrival/leave pushes per link, auto check-out job, inside-now, entries, monthly attendance, CSV | Tests: refusals with reasons; double check-in 409; pushes only to linked flats with notify on; auto check-out closes yesterday's entries; attendance days/hours; residents see only their staff |
| ST3 | Web: "My staff" (add with photo/ID, link existing, work details, end, pushes toggle, attendance); committee Staff directory with verification queue, block/unblock, ID card print; society staff (secretary); gate "Staff" tab (code pad, QR scan, inside now, in/out); dashboard card "Staff inside" for guards | Unit tests, build |
| ST4 | Postman folder, docs | Full Postman run |

Each step ends with the suite passing and its own commit.

## Answered questions (product owner, 2026-11-19)

1. **Scope:** domestic help and society staff, one registry.
2. **Gate:** passcode (6-digit code / QR card) check-in and out, with arrival pushes; attendance from it.
3. **Registration:** residents add their own help, the committee verifies; an existing person is linked.
4. **Payroll:** not now — salary and shift are recorded, paid through Finance.
5. **Plans:** staff is core (every plan).

My calls (say if you want them changed): one person, many flats, keyed by phone within a society; 6-digit codes; auto check-out at 23:00; ID numbers kept only as the last 4 digits; time windows
shown to the guard but not enforced; no ratings/reviews or "find a maid" directory in V1.
