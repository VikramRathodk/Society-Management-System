# Dashboard and stats (module 28, `reporting`)

Exact headline counts for the dashboard in one call, and time series for graphs (money and operations).
Planned 2026-11-24 on `feature/dashboard-stats` in both repos. Category: Foundation (the screens are the
dashboard and a Stats page).

## Before

- The web dashboard (`features/dashboard/dashboard.ts`) makes about 10 calls and counts the rows it gets
  back. Visitor and complaint lists are paged at 100 rows with no total, so it shows "100+" and can't
  say more. Users, wings, staff, vehicles and parking reports download whole lists just to count them.
- "Visitors logged today" is worked out in the browser.
- No stats endpoints, no chart library in the web, no graphs anywhere.
- `DASHBOARD.OVERVIEW.VIEW` was planned in `society_planning.md` but never seeded.

## Decisions (proposed 2026-11-24; the product owner asked to plan and build, change any of these)

1. **The backend counts, the web draws.** Every number and series is computed in the database; the web
   only renders it.
2. **No new permission.** Each count and each graph needs the permission its own module already uses
   for that data, so per-society role editing keeps working. `DASHBOARD.OVERVIEW.VIEW` is not seeded.
3. **Same scoping as the lists.** A resident's counts cover their own flat(s); a guard's visitor counts
   follow the guard view of the gate log; society-wide roles see the whole society. Each module computes
   its own counts with the rules its list endpoint uses, so the two can't disagree.
4. **The plan is respected without errors.** A paid module outside the society's plan is left out of the
   dashboard (the field is `null`), never a 402. A stats endpoint for such a module answers 402 like the
   module's own endpoints.
5. **Stats are society-wide only** (committee and above): residents get no graphs in this round.
6. **Ranges are in the societies' time zone** (`app.report.zone`): months (1–24, default 12) for money
   and complaints, days (7–90, default 30) for visitors and staff. Every month or day in the range is
   returned, with zeros when nothing happened, so charts have no gaps.
7. **The dashboard keeps its short lists** (latest visitors, open complaints, notices, meetings) from the
   existing endpoints, asking for 5–6 rows instead of 100.
8. **Web:** Chart.js (4.4.7) behind a small wrapper (`shared/chart.ts`) instead of `ng2-charts`, so there is no
   Angular-version coupling; colours from the theme so charts work in light and dark. A new
   **Stats** page (`/stats`, under Dashboard in the sidebar) for society-wide roles, and two small charts
   on the committee dashboard that link to it.

## Who sees what (within one society)

| Part | Needs (existing permission) | Scope |
|---|---|---|
| Visitors waiting / inside / logged today | `VISITOR.ENTRY.VIEW` | as the visitor list: own flat, guard view, or society |
| Open / in-progress complaints | `COMPLAINT.TICKET.VIEW` | own flat or society |
| Dues outstanding / overdue / flats with dues | `MAINTENANCE.BILL.VIEW` | own flat or society |
| Users | `USER.ACCOUNT.VIEW` | society |
| Wings | `FLAT.DIRECTORY.VIEW` | own wings or society |
| Policies to approve | `POLICY.RULE.APPROVE` | society |
| Staff to verify | `STAFF.DIRECTORY.VIEW` (society-wide) | society |
| Staff inside | `STAFF.ENTRY.VIEW` (society-wide) | society |
| Vehicles to approve | `PARKING.ADMIN.VIEW` + `PARKING.VEHICLE.APPROVE` (society-wide) | society |
| Open parking reports | `PARKING.VIOLATION.DECIDE` (society-wide) | society |
| Maintenance stats | `MAINTENANCE.BILL.VIEW` society-wide | society |
| Finance stats | `FINANCE.REPORT.VIEW` | society (books must be started) |
| Complaint stats | `COMPLAINT.TICKET.VIEW` society-wide | society |
| Visitor stats | `VISITOR.HISTORY.VIEW` society-wide | society |
| Staff stats | `STAFF.DIRECTORY.VIEW` society-wide | society |
| Parking stats | `PARKING.ADMIN.VIEW` society-wide | society |

## API

### Dashboard (DS1)

`GET /api/societies/{societyId}/dashboard` — any member of the society. Each field is `null` when the
caller may not see it (or the plan leaves the module out), so the web shows only the cards it gets.

```json
{
  "visitors": { "waiting": 3, "inside": 14, "loggedToday": 41 },
  "complaints": { "open": 152, "inProgress": 9 },
  "dues": { "outstanding": 184500.00, "overdue": 92000.00, "flatsWithDues": 37 },
  "users": 212,
  "wings": 4,
  "policiesToApprove": 1,
  "staffToVerify": 2,
  "staffInside": 11,
  "vehiclesToApprove": 0,
  "openParkingReports": 1
}
```

### Stats (DS2 money, DS3 operations)

All under `/api/societies/{societyId}/stats/…`, society-wide roles only.

| Endpoint | Returns |
|---|---|
| `maintenance?months=12` | per month: billed (bills of regular cycles by period start, not cancelled), collected (recorded payments by paid-on date), collected by method (cash, cheque, UPI, bank transfer, online); and dues ageing now: amount and flats 0–30, 31–60, 61–90, 90+ days past the due date |
| `finance?months=12` | per month: income and expenditure (posted vouchers on Income / Expense accounts); expenses by account for the whole range (top 8, the rest as "Other") |
| `complaints?months=12` | per month: opened and resolved (first move to RESOLVED); open now by category |
| `visitors?days=30` | per day: logged, entered, rejected |
| `staff?days=30` | per day: staff who checked in (distinct people) |
| `parking` | now, per vehicle type: resident slots, allotted, free, waitlist; visitor slots in use |

Example (`maintenance`):

```json
{
  "from": "2025-12", "to": "2026-11",
  "months": [ { "month": "2026-11", "billed": 210000.00, "collected": 195500.00,
                "byMethod": { "CASH": 12000.00, "UPI": 60500.00, "ONLINE": 123000.00 } } ],
  "ageing": [ { "bucket": "0-30", "amount": 92500.00, "flats": 21 } ]
}
```

## Module dependencies

`reporting` uses `common`, `authorization`, `society`, `user`, `visitor`, `complaint`, `maintenance`,
`finance`, `policy`, `staff`, `parking`. Nothing depends on `reporting`, so the graph stays acyclic.
Each module adds the count and series queries for its own tables (with its own scoping); `reporting`
checks access, applies the plan, and shapes the responses. No cross-module SQL.

## Build steps

| Step | What | Repo |
|---|---|---|
| DS1 | Dashboard endpoint: counts in each module (visitor and complaint `count` queries; the others from existing services), `reporting` module, plan handling, tests | backend |
| DS2 | Money stats: maintenance (billed, collected, by method, ageing) and finance (income vs expenditure, expenses by account), tests | backend |
| DS3 | Operations stats: complaints, visitors, staff, parking, tests | backend |
| DS4 | Web: dashboard uses DS1 (exact counts, recent list at 6 rows); Chart.js wrapper; Stats page and two dashboard charts; sidebar entry | web |
| DS5 | Postman folder 27 "Dashboard & stats" (cleanup becomes 28), docs (FEATURES.md, MODULES.md) | backend |

## Not in this round

- Graphs for residents (their own payment history), custom date pickers, CSV of the stats.
- Caching: counts are cheap single queries; add a short cache only if a big society needs it.
- A platform-wide dashboard for the super admin across societies.

## Progress

- 2026-11-24: planned.
- 2026-11-24: DS1 written, not compiled or run yet. `reporting` package (`DashboardController`,
  `DashboardService`, `DashboardResponse`) and `ModuleDependencyTest` entry. Visitor and complaint lists
  now take their scoping from `visitorSearchFor` / `complaintSearchFor`, which the dashboard counts reuse;
  both repositories gained `count` (where clause shared with `search`). Users, wings, policies, staff,
  vehicles and parking reports are counted from their existing unpaged services. Tests:
  `DashboardIntegrationTest` (exact count past 100, resident scope, visitor statuses, guard view,
  non-member 403).
- 2026-11-25: DS2–DS5 written, not compiled or run (the product owner runs the app themselves).
  - DS2: `MaintenanceStats` (billed by period start, collected by paid-on date and method, ageing
    not-due / 1-30 / 31-60 / 61-90 / 90+), `FinanceStats` (income and expenditure per month from the in-books
    totals, expenses by account; top 8 plus "Other").
  - DS3: `ComplaintStats` (raised per day, first resolution per day, open by category), `VisitorStats`
    (logged, let in, turned away per day), `StaffStats` (distinct people checked in per day),
    `ParkingStats` (resident slots, allotted, free and waiting per vehicle type; visitor slots in use).
  - `reporting`: `StatsService` (society-wide check, ranges in `app.report.zone`, months 1–24, days 7–90, full
    series with zeros) and `StatsController`; `StatsIntegrationTest`.
  - DS4 (web, `feature/dashboard-stats`): `ReportingApi` and models; the dashboard's cards read the counts
    (no more "100+"; users, wings, staff, vehicles, parking reports and the committee's dues list are no
    longer fetched); `DashboardTrends` (two 6-month charts for the committee); `/stats` page with Money and
    Operations sections and range toggles; "Stats" in the sidebar under Dashboard; `chart.js` 4.4.7 added;
    dashboard spec updated.
  - DS5: Postman folder 27 "Dashboard & stats" (13 requests), cleanup is now 28.
