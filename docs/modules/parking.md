# Parking management (module 17)

Who parks where: the society's slots and who they are allotted to, a waitlist for flats without one,
residents' vehicles with approved stickers the guard can look up at the gate, monthly parking charges
on the maintenance bill, visitor parking with overstay alerts, and wrong-parking reports the committee
can fine. Planned 2026-11-19, built after [staff](staff.md) on backend branch `feature/parking` off
master; build steps PK1–PK6 below. A **paid module** (Standard and Premium).
Status: **PK1 done 2026-11-22** (slots, allotment, waitlist, V42); **PK2 done 2026-11-22** (vehicles,
stickers, gate search, V43); **PK3 done 2026-11-22** (slot charges on the bill, one-off flat charges,
finance ledgers, V44); **PK4 done 2026-11-22** (visitor parking, overstay, violations, V45); **PK5 done
2026-11-22** (web, branch `feature/parking`); **PK6 done 2026-11-22** (Postman folder 25 "Parking", 48
requests; cleanup is now 26; full run on a test server: 619 requests, 963 assertions, 1 failure, the old
one).

## Before

`parking_slot` existed in `society` as schema only (V1: slot number unique per society, optional flat,
vehicle type) with a bare repository and no endpoints. Allotments lived in a register or a spreadsheet,
the guard couldn't tell a resident's car from an outsider's, and fines were argued about on WhatsApp.

## Decisions (product owner, 2026-11-19)

1. **Slots.** The committee defines slots: number (unique), area/level ("Basement 1", "Open — Wing
   A"), vehicle type (CAR | BIKE | OTHER), covered or open, and purpose — **RESIDENT** (allottable to a
   flat) or **VISITOR**. Slots can be added in bulk from a pattern (`B1-001…B1-060`) and taken out of
   use (not deleted once ever allotted).
2. **Allotment by the committee, requests with a waitlist.** The committee allots a resident slot to a
   flat (from a date, with an optional note) and can release it; every allotment is kept as history.
   A flat can **request** a slot of a vehicle type (optionally covered); requests wait in a
   **first-come waitlist** per vehicle type, shown to the committee with the position, and the committee
   allots from it (normally the top, skipping with a reason) or rejects with a reason. A flat can
   withdraw its request or **surrender** a slot. Limits per flat are settings.
3. **Vehicle registry and stickers.** Residents register their flat's vehicles (registration number,
   normalised `MH12AB1234`; type; make/model; colour; optional RC scan). The committee approves (or
   rejects) and the vehicle gets a **sticker number** (`P-0001`, per society); a vehicle can be linked
   to the flat's allotted slot. The guard searches by full or partial number and sees: flat, slot,
   sticker, status — or "not registered".
4. **Parking charges on the maintenance bill.** Each allotted slot carries a monthly charge (a default
   per vehicle type and covered/open in the settings, overridable per slot; the first N slots of a flat
   can be free). When maintenance bills are issued, every flat with an allotment on the issue date gets
   a "Parking" line per slot for the cycle's months (no part-month proration in V1). Fines and overstay
   charges are added as one-off lines on the next bill. In the books they credit **Parking income** and
   **Fines & penalties**.
5. **Visitor parking with an overstay limit.** When logging a visitor the guard can note a vehicle
   number and assign a free VISITOR slot; it is freed when the visitor is marked exited (or manually).
   After `visitorParkingHours` the guard and the host flat get an overstay push; past the limit an
   optional per-hour charge goes on the host flat's next bill (off by default).
6. **Violation reports, the committee decides.** A guard or resident reports wrong parking: vehicle
   number, slot or place, kind (WRONG_SLOT, NO_PARKING_ZONE, DOUBLE_PARKING, UNREGISTERED, OTHER),
   photo, note. If the number matches a registered vehicle, the flat gets a push and can add one
   explanation. The committee **dismisses**, **warns** or **fines** (default amount from a setting,
   editable per report); a fine becomes a one-off charge on that flat's next bill. The flat's offence
   count over the last 12 months is shown with each report. Reports on unregistered vehicles stay as a
   gate record.
7. **Paid module.** `PARKING` joins the plan modules in **Standard and Premium** (Premium has ALL); in
   other plans every parking endpoint answers 402 and the web hides it. While a subscription is
   suspended, the gate keeps working (vehicle search, visitor slots, violation reports) but allotments,
   approvals and fines stop, like the other paid modules.

## Who may do what (within one society)

| Action | Who | Permission |
|---|---|---|
| See own flat's slots, requests, vehicles, charges and reports against it; request, withdraw, surrender; register vehicles; reply to a report | residents on their own flat | `PARKING.SLOT.VIEW` / `PARKING.REQUEST.CREATE` / `PARKING.VEHICLE.CREATE` (flat-scoped) |
| Report wrong parking | residents and GUARD and above | `PARKING.VIOLATION.CREATE` |
| Search vehicles, assign and free visitor slots, see slot occupancy | GUARD and above | `PARKING.GATE.VIEW` / `PARKING.VISITOR.UPDATE` |
| Manage slots, allot and release, work the waitlist, approve vehicles and stickers, decide reports | COMMITTEE and above | `PARKING.SLOT.MANAGE` / `PARKING.VEHICLE.APPROVE` / `PARKING.VIOLATION.DECIDE` |
| See every slot, allotment, vehicle and report; export | COMMITTEE and above | `PARKING.ADMIN.VIEW` / `PARKING.ADMIN.EXPORT` |

Suspended subscription: `PARKING.VIOLATION.CREATE` and `PARKING.VISITOR.UPDATE` join
`app.billing.suspended-allowed`; resident and committee writes stop.

## Settings (new group "Parking")

- `maxCarSlotsPerFlat` (1), `maxBikeSlotsPerFlat` (2) — allotments plus open requests; 0 = no limit.
- `maxVehiclesPerFlat` (4; 0 = no limit).
- `vehicleApprovalRequired` (true) — off: vehicles get a sticker on registration.
- `parkingChargeCarCovered` (0), `parkingChargeCarOpen` (0), `parkingChargeBike` (0),
  `parkingChargeOther` (0) — rupees per month, defaults for slots without their own charge.
- `freeSlotsPerFlat` (0) — the cheapest N allotted slots of each flat aren't charged.
- `visitorParkingHours` (4; 0 = no limit), `visitorOverstayHourlyCharge` (0 = none).
- `violationFineAmount` (500) — the suggested fine.

## Data (V42 built; V43–V45 planned)

- `parking_slot` (moved from `society` to the new `parking` package; altered): + area, covered,
  purpose (RESIDENT | VISITOR), monthly charge (null = setting), active, created by; `vehicle_type`
  becomes an enum; `flat_id` is dropped in favour of allotments (existing values are migrated into
  allotments).
- `parking_allotment`: slot, flat, from, to (null = current), allotted by, released by, note, source
  request — at most one current allotment per slot (partial unique index).
- `parking_request`: flat, vehicle type, covered preferred, status (WAITING | ALLOTTED | REJECTED |
  WITHDRAWN), requested at/by, decided at/by, reason, allotment.
- `vehicle` (V43): flat, registration number (normalised, unique per society among active vehicles),
  type, make, model, colour, RC attachment, status (PENDING | APPROVED | REJECTED | REMOVED), sticker
  number, slot, approved by/at.
- **Maintenance (V44):** `maintenance_flat_charge` — a one-off charge waiting for a flat's next bill:
  flat, description, amount, kind (PARKING_FINE | VISITOR_OVERSTAY | …), source module and id, status
  (PENDING | BILLED | CANCELLED), bill line. Plus a `BillLineContributor` hook in maintenance that
  parking implements for the recurring slot lines, so maintenance never depends on parking. Bill line
  types gain `PARKING` and `CHARGE`; finance credits `PARKING_INCOME` and `FINES_INCOME` (new accounts,
  added to existing charts).
- `visitor_entry` + vehicle number (in `visitor`); `visitor_parking` (V45): slot, visitor entry, host
  flat, from, to, overstay notified at, charge raised. Visitor publishes a `VisitorExited` event that
  parking listens to.
- `parking_violation` (V45): society, reported by, vehicle number, matched vehicle and flat, slot or
  place, kind, photo, note, flat reply, status (OPEN | DISMISSED | WARNED | FINED), fine amount, decided
  by/at, flat charge id.
- Plan module `PARKING` (subscription: enum, permission prefix mapping, Standard's module list).

## What PK1 does (as built, V42)

- **Permissions:** the V2-reserved `PARKING.SLOT.CREATE/UPDATE/DELETE/ASSIGN` are dropped (unused);
  RESIDENT gets `PARKING.SLOT.VIEW` and `PARKING.REQUEST.CREATE` (COMMITTEE inherits them for every
  flat); COMMITTEE `PARKING.SLOT.MANAGE`, `PARKING.ADMIN.VIEW`, `PARKING.ADMIN.EXPORT`. The vehicle,
  gate, visitor and violation codes come with their steps. Standard's plan gains `PARKING`.
- **Slots:** number unique per society ignoring case, at most 20 characters; bulk from a prefix and a
  range zero-padded to `digits` (default: as wide as `to`), at most 500, all or nothing. Vehicle type
  and purpose can't change while allotted. Deactivate only when free; delete only a slot never
  allotted. List filters: purpose, type, area, state (`FREE` | `ALLOTTED` | `INACTIVE`).
- **Allotment:** only active RESIDENT slots; from a day (default today; after the slot's last
  allotment ended); release on a day not in the future and not before it began. A slot has one current
  allotment (partial unique index). The flat **surrenders** its own slot (today; no push to it).
- **Waitlist:** WAITING requests queue per vehicle type by request time; each shows its position.
  Allotting with `requestId` turns the request ALLOTTED and links the allotment; allotting past the
  head of the slot type's queue (another request or none at all) needs a `note`, kept as the
  request's reason. A request must match the slot's type and flat. Withdraw (the flat), reject with a
  reason (the committee).
- **Limits:** `maxCarSlotsPerFlat` (1) and `maxBikeSlotsPerFlat` (2) count slots held plus WAITING
  requests of the type, for a new request and for a direct allotment (converting a request keeps the
  count); OTHER vehicles have no limit; 0 = no limit. The other settings come with their steps.
- **Export:** `GET …/parking/export?what=allotments` (CSV: slot, area, vehicle type, covered, flat,
  from, to, surrendered, note); vehicles and violations later.
- The V1 `flat_id` → current allotment migration is in V42; the app never created such rows, so no
  test covers it beyond the migration running.

## What PK2 does (as built, V43)

- **Permissions:** RESIDENT `PARKING.VEHICLE.CREATE` (own flat); COMMITTEE `PARKING.VEHICLE.APPROVE`;
  GUARD (and so SECRETARY and above) `PARKING.GATE.VIEW`.
- **Numbers:** capitals and digits only (`mh 12 ab-1234` → `MH12AB1234`), 5–11 characters with at
  least one letter and one digit (BH series too). One live vehicle (PENDING or APPROVED) per number in
  the society (partial unique index); rejected and removed vehicles free it.
- **Registering** (`POST /api/flats/{flatId}/vehicles`, multipart fields + optional `rc` part — PDF or
  image): `maxVehiclesPerFlat` (4; 0 = no limit) counts live vehicles. PENDING unless
  `vehicleApprovalRequired` is off or the committee registers it. Optionally linked to a slot allotted to
  the flat now; a released or surrendered slot unlinks its vehicles.
- **Approval:** approve gives the society's next sticker number (`P-0001`, one counter per society,
  `parking_sticker_counter`, taken atomically; a re-approved vehicle keeps its sticker); reject needs a
  reason and only a pending vehicle. Pushes `VEHICLE_PENDING` (approvers), `VEHICLE_APPROVED` with the
  sticker / `VEHICLE_REJECTED` with the reason (the flat).
- **Changes:** the flat changes make, model, colour, slot and RC at any time; the number and type only
  until approved (a rejected vehicle changed by its flat goes back to PENDING). The committee changes
  anything. Removing keeps the row (REMOVED) and its sticker isn't reused.
- **Who sees what:** FULL (committee) with who added and approved; FLAT (the vehicle's flat) with the RC
  and rejection reason; GATE (guards, `GET …/vehicles/search?number=` with 3+ letters or digits, live
  vehicles, at most 20) — number, type, make/model/colour, flat, slot, sticker, status only. The RC
  file: committee and the flat. An empty search result means "not registered".
- `GET /api/flats/{flatId}/parking` now includes the flat's vehicles (removed ones left out);
  `…/parking/export?what=vehicles` (CSV: number, type, make, model, colour, flat, slot, sticker, status).

## What PK3 does (as built, V44)

- `ParkingBillLines` (a maintenance `BillLineContributor`): every RESIDENT slot a flat holds **on the
  day the bills are issued** (from ≤ today ≤ to, or no end) adds a line "Parking · slot C-1", type
  `PARKING`: rate = the slot's `monthlyCharge`, else `parkingChargeCarCovered` / `parkingChargeCarOpen` /
  `parkingChargeBike` / `parkingChargeOther` (whole rupees, default 0); quantity = the cycle's whole months
  (a quarterly cycle is 3); note "Covered car slot · 3 months". The preview shows the same lines.
  `freeSlotsPerFlat` (0) skips the flat's cheapest N slots; a slot costing nothing adds no line.
- One-off charges (fines in PK4, visitor overstay) go through maintenance's `maintenance_flat_charge`
  (see [maintenance](maintenance.md#other-modules-lines-and-one-off-charges-v44-with-parking-pk3)): billed
  once on the next bill, freed again if that cycle is cancelled.
- Finance: slot lines and overstay → **Parking charges** (`PARKING_INCOME`, 4130); fines → **Fines &
  penalties** (`FINES_INCOME`, 4140); both are new system ledgers in the default chart and were added to
  existing charts by V44.

## What PK4 does (as built, V45)

- **Permissions:** `PARKING.VISITOR.UPDATE` (GUARD), `PARKING.VIOLATION.CREATE` (RESIDENT and GUARD;
  COMMITTEE inherits it), `PARKING.VIOLATION.DECIDE` (COMMITTEE). The two gate writes are in
  `app.billing.suspended-allowed`, so they work while a subscription is suspended (with
  `PARKING.GATE.VIEW`, a read); allotment, approval and decisions stop with 402.
- **Visitor vehicle:** the visitor log takes an optional `vehicleNumber` (normalised), shown in visitor
  responses. Marking a visitor exited publishes `VisitorExited` (visitor module); parking frees the
  visitor's slot in the same transaction.
- **Visitor slots:** `GET /api/societies/{id}/parking/visitor-slots` (active VISITOR slots, who is in them,
  overstaying or not); `POST /api/visitors/{visitorId}/parking {slotId, vehicleNumber?}` while the visitor
  is pending, approved or inside; one visitor per slot and one slot per visitor (partial unique indexes);
  `GET /api/visitors/{visitorId}/parking`; `POST /api/parking/visitor/{id}/free`.
- **Overstay:** `VisitorOverstayJob` (`app.parking.overstay-interval`, 10 minutes) flags each parking past
  `visitorParkingHours` (4; 0 = no limit) once and pushes `VISITOR_PARKING_OVERSTAY` to the visitor-slot
  holders and the host flat. When the slot is freed, with `visitorOverstayHourlyCharge` set, every started
  hour past the limit becomes a `VISITOR_OVERSTAY` flat charge on the host flat's next bill.
- **Violations:** `POST /api/societies/{id}/parking/violations` (multipart: number, kind, slot or place,
  note, `photo`); the number is matched to a live registered vehicle and its flat. The committee lists
  them (`?status=`) with the reporter and the flat's offences over 12 months (warnings + fines); the flat
  sees its own (`GET /api/flats/{flatId}/parking/violations`) and replies once while open; the reporter
  sees their report; nobody but the committee sees who reported. `POST …/{id}/decide {outcome: DISMISS |
  WARN | FINE, amount?, note?}`: warn and fine need a matched flat; a fine (default
  `violationFineAmount`, 500) becomes a `PARKING_FINE` flat charge, credited to Fines & penalties.
  Pushes `PARKING_VIOLATION_REPORTED` (committee, and the matched flat without the reporter) and
  `PARKING_VIOLATION_DECIDED` (the flat, for a warning or a fine).
- `…/parking/export?what=violations` (CSV with the reporter, for the committee).
- `PARKING_VIOLATION_REPORTED` carries `audience` (`COMMITTEE` | `FLAT`) so the app opens the right page.

## Web (PK5, as built)

All behind the `PARKING` plan module (hidden and 402-guarded on plans without it).

- **Parking** (`/parking`, `PARKING.ADMIN.VIEW`): tabs Slots (tiles by area: free, allotted with the flat,
  visitor, out of use; a menu per slot to allot, release, see the history, edit, take out of use or
  delete; **Add slots**, one or a numbered range), Waitlist (by position, allot to a free slot of the type
  — covered first when preferred — or reject with a reason), Vehicles (to approve by default, with the RC;
  approve gives the sticker, reject with a reason), Reports (open by default, with the photo, the flat's
  reply and earlier offences; decide dismiss / warn / fine). Export menu: allotments, vehicles, reports.
- **My parking** (`/my-parking`, residents with a flat): slots (give up), requests with the place in the
  queue (withdraw), vehicles (register with the RC and slot, change, remove), reports about the flat's
  vehicles (reply once), and "Report wrong parking".
- **Parking at the gate** (`/gate/parking`, `PARKING.GATE.VIEW`): vehicle search by any part of the number
  ("Not registered" offers a report), visitor slots with who is in them, overstays highlighted, Free.
- **Visitor log**: optional vehicle number and, with `PARKING.VISITOR.UPDATE`, a free visitor slot; the
  visitor is parked right after being logged (best effort).
- Dashboard cards "Vehicles to approve" and "Open parking reports" (committee); push taps open the waitlist,
  vehicles, reports, My parking or the parking gate.

## Pushes

`PARKING_REQUEST_RECEIVED` (committee), `PARKING_ALLOTTED` / `PARKING_RELEASED` /
`PARKING_REQUEST_REJECTED` (the flat), `VEHICLE_PENDING` (committee), `VEHICLE_APPROVED` /
`VEHICLE_REJECTED` (the flat), `VISITOR_PARKING_OVERSTAY` (guards and the host flat),
`PARKING_VIOLATION_REPORTED` (the matched flat, and the committee), `PARKING_VIOLATION_DECIDED` (the
flat: warning or fine with amount).

## Endpoints (planned)

- Slots: `GET|POST /api/societies/{id}/parking/slots` (filters: purpose, type, area, free/allotted),
  `POST …/slots/bulk {prefix, from, to, …}`, `PUT /api/parking/slots/{id}`, `POST …/{id}/deactivate`.
- Allotments: `POST /api/parking/slots/{id}/allot {flatId, from, note, requestId?}`,
  `POST /api/parking/slots/{id}/release {on}`, `GET /api/parking/slots/{id}/history`,
  `GET /api/flats/{flatId}/parking` (slots, requests, vehicles, charges).
- Requests: `POST /api/flats/{flatId}/parking/requests`, `POST /api/parking/requests/{id}/withdraw`,
  `GET /api/societies/{id}/parking/waitlist?type=`, `POST /api/parking/requests/{id}/reject {reason}`,
  `POST /api/parking/slots/{id}/surrender` (the flat).
- Vehicles: `POST /api/flats/{flatId}/vehicles` (multipart), `PUT /api/vehicles/{id}`,
  `DELETE /api/vehicles/{id}` (removed), `POST /api/vehicles/{id}/approve|reject`,
  `GET /api/societies/{id}/vehicles?status=&q=`, gate `GET /api/societies/{id}/vehicles/search?number=`.
- Visitor parking: `GET /api/societies/{id}/parking/visitor-slots` (free/occupied with overstay),
  `POST /api/visitors/{visitorId}/parking {slotId}`, `POST /api/parking/visitor/{id}/free`.
- Violations: `POST /api/societies/{id}/parking/violations` (multipart), `GET …/violations?status=`,
  `GET /api/parking/violations/{id}`, `/photo`, `POST …/{id}/reply {text}` (the flat),
  `POST …/{id}/decide {outcome: DISMISS|WARN|FINE, amount?, note}`.
- CSV: `GET /api/societies/{id}/parking/export?what=allotments|vehicles|violations`.

## Module dependencies

`parking` → `common`, `authorization`, `society`, `user`, `notification`, `maintenance` (flat charges,
the bill line hook), `visitor` (visitor entries, the exit event). Neither `maintenance` nor `visitor`
uses `parking`. `subscription` only gains the `PARKING` module code.

## Build steps

| Step | What | Done when |
|---|---|---|
| PK1 ✅ | V42: move `ParkingSlot` into `parking`; slots and bulk create, deactivate, allot/release with history, requests and waitlist, surrender, limits, settings, pushes; `PARKING` plan module (Standard + Premium) | Tests: one current allotment per slot; waitlist order per type; limits per flat; residents only on their own flat; 402 on Basic; old `flat_id` values migrated to allotments |
| PK2 ✅ | V43: vehicle registry, approval, stickers, link to the flat's slot, gate search by partial number, CSV | Tests: number normalised and unique among active vehicles; sticker numbers per society; approval off per setting; guards see flat/slot/sticker only |
| PK3 ✅ | V44: maintenance flat charges and the bill line hook; slot charges at issue (per-slot / setting, free slots, cycle months), one-off charges billed once; finance accounts and postings | Tests: lines on issue only for current allotments; free slots skip the cheapest; a charge is billed once and frees on a cancelled bill; postings to Parking income / Fines |
| PK4 ✅ | V45: visitor vehicle number and visitor slots, freed on exit (event), overstay job with pushes and optional hourly charge; violations: report with photo, flat match, reply, dismiss/warn/fine → flat charge, offence count | Tests: a slot holds one visitor; exit frees it; overstay pushed once, charge per started hour; fine lands on the next bill; reply only by the matched flat; gate actions allowed while suspended |
| PK5 ✅ | Web: Parking (slot map/grid by area with free/allotted, bulk add, allot from the waitlist, history), "My parking" (slots, request, vehicles, charges, reports), vehicle approvals, gate "Vehicle search" and visitor slot picker in the visitor log, violations (report with photo, decide) | Unit tests, build |
| PK6 ✅ | Postman folder, docs | Full Postman run |

Each step ends with the suite passing and its own commit.

## Answered questions (product owner, 2026-11-19)

1. **Allotment:** committee allots; residents request and wait in a first-come waitlist.
2. **Extras in V1:** vehicle registry with stickers, parking charges through maintenance, visitor
   parking, violation reports.
3. **Plans:** parking is paid, in Standard and Premium; staff stays core.
4. **Fines:** the committee decides per report (dismiss, warn or fine with a default amount); fines go
   on the next maintenance bill.
5. **Visitor overstay:** time limit setting (4 h) with pushes and an optional per-hour charge.
6. **Order:** one branch, staff first, then parking.

My calls (say if you want them changed): no part-month proration of slot charges; allotment on the
issue date decides the charge; no lottery allotment in V1; a resident may report a violation but only
the committee sees reporters' names; sticker numbers are one sequence per society, not per type.
