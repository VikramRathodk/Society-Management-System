# Backend Modules — Reference

The full target module list for the Society Management System backend, and where each one stands in
the code today. The backend is a modular monolith: one top-level package per module under
`org.devvikram.societymanagement`, each with `controller/ dto/ service/ model/ repository/`, and the
allowed dependencies between modules enforced by `ModuleDependencyTest` (see "Module Structure" in
`society_planning.md`).

A package is created only when its module's first feature is built, and is then added to
`ModuleDependencyTest`. Package names in *italics* are proposed, not created yet.

Each built module has its own doc in [docs/modules/](modules/) (rules, endpoints, permissions, tables):
[auth](modules/auth.md) · [authorization](modules/authorization.md) · [user](modules/user.md) ·
[society](modules/society.md) · [visitor](modules/visitor.md) · [notice](modules/notice.md) ·
[complaint](modules/complaint.md) · [maintenance](modules/maintenance.md) · [finance](modules/finance.md) · [finance-reconciliation](modules/finance-reconciliation.md) · [policy](modules/policy.md) · [staff](modules/staff.md) · [notification](modules/notification.md) · [invitation](modules/invitation.md) · [onboarding](modules/onboarding.md) · [governance](modules/governance.md) · [subscription](modules/subscription.md) · [parking](modules/parking.md) · [payments](modules/payments.md) · [society-permissions](modules/society-permissions.md).

Features and sub-features of every built module, with web screens, tests and gaps:
[FEATURES.md](FEATURES.md). What to improve next, in priority order: [BACKLOG.md](BACKLOG.md).

## Categories

Eight groups. The ones with screens match the web sidebar (`layout/shell.ts`, `NAV_GROUPS`); **Foundation**
holds the plumbing every module uses, and its few screens (users, permissions) sit under Society setup in
the sidebar. One exception the other way: a society's own Subscription page sits under Society setup, while
the Platform heading keeps the super admin's billing, registrations and roles. *Italics* = not built (phase 3).

| Category | Modules | What belongs here |
|---|---|---|
| Foundation | 1 Common · 2 Auth · 3 Users · 4 Authorization & Roles · 27 Notifications · 29 Audit · *32 Integration* · *37 SMS & WhatsApp* | Plumbing and identity: every module uses these |
| Society setup | 5 Society Management · 6 Society Structure · 7 Onboarding · 8 Invitations · 9 Resident & Membership · *35 Statutory Registers* | Getting a society, its flats and its people in place |
| Gate & security | 10 Visitors · 11 Staff · *21 Incident & Emergency* · *33 Parcels & Deliveries* | What happens at the gate, run by the guard |
| Community | 13 Complaints · 22 Notices · *23 Communication* · 24 Rules & Policies · *25 Documents* · 26 Meetings & Governance · *34 Polls & Surveys* | Residents and the committee talking and deciding together |
| Money | 14 Maintenance · 15 Finance & Accounting · 16 Online Payments · *36 Utility Metering* | Bills, the books and payments; each feeds the next |
| Facilities & operations | 17 Parking · *18 Facility & Amenities* · *19 Assets* · *12 Vendors* · *20 Work Orders* | Running and maintaining the building and its shared spaces |
| Insights | 28 Reporting & Analytics | Dashboards and charts for the committee |
| Platform | 30 Subscription & Billing · 31 Platform Administration | Running Sahvasa as a business: plans, invoices, the super admin's tools |

Judgement calls: **Staff** sits with the gate because its daily use is check-in and out there (the
directory and ID cards come with it). **Parking** is facilities, though it touches the gate (visitor
parking, gate search) and money (charges and fines on the maintenance bill). **Users** is identity, so
Foundation, even though residents are added through Society setup.

A new module picks one category here and, if it has a screen, the matching `group` in the sidebar.

### The module catalog (V52)

The list itself is data: table `app_module` (package `catalog`, read by `GET /api/modules` for any signed-in
user) holds every module above with its category, status, whether it is **paid**, and for paid modules the
**permission prefix** (`MAINTENANCE.BILL.VIEW` → `MAINTENANCE`). It is the source of truth for:

- **Which modules are paid.** A paid module works only when the society's plan includes it; the rest are in
  every plan. The subscription gate finds a permission's module by its prefix, so there is no fixed list in
  code any more (the old `PlanModule` enum is gone).
- **What each plan includes.** Table `plan_module` (plan ↔ module code), plus `plan.all_modules` for
  "everything, including modules added later". The old comma-separated `plan.modules` column is no longer
  read and will be dropped in a later migration.
- **Names.** The web's plan editor and subscription pages take module names and the paid list from the API.

Adding a module: a migration inserts its `app_module` row (and, if paid, its permission prefix) along with
its permissions; plans then pick it up from the super admin's plan editor. Keep this table and the row in
the catalog in step: the numbers here are the `number` column.

## Modules

**Status:** ✅ built · 🟡 partly built / folded into another module · ⏳ planned (blocked or deferred) · — not started

| # | Module | Category | Package | Status | Notes |
|---|---|---|---|---|---|
| 1 | Common | Foundation | `common` | ✅ | Cross-cutting only: config, exceptions, photo storage, CSV export, the shared Razorpay client (`common.razorpay`), scheduling. No business logic. |
| 2 | Auth & Authentication | Foundation | `auth` | ✅ | Login, JWT, Spring Security wiring. |
| 3 | User Management | Foundation | `user` | ✅ | User identity, profile, change own password, admin password reset, activate/deactivate/delete, FCM token. Self-service forgot-password not built (needs OTP). |
| 4 | Authorization & Roles | Foundation | `authorization` | ✅ | Dynamic roles, hierarchical permissions, `Access`, `@RequiresPermission`. Per-society role permissions and per-person adjustments edited in the web by the secretary/admin, with a ceiling, history and presets (A1–A4, merged 2026-11-22) — see [society-permissions](modules/society-permissions.md). |
| 5 | Society Management | Society setup | `society` | ✅ | Complex and society CRUD; per-society settings (V16). |
| 6 | Society Structure | Society setup | `society` | ✅ | Wings and flats; flat directory scoping. Shares the package with 5 for now; split only if it grows. |
| 7 | Society Onboarding | Society setup | `onboarding` | ✅ | V23–V25: Setup → Live (flat roles wait for go-live), society profile and logo, setup checklist; platform-led creation with the secretary's invitation; self-signup registrations with a per-address limit, approved at once by default (`SELF_SIGNUP_AUTO_APPROVE`, V51 adds the state) or by the super admin when that is off; India's states and main cities as public reference lists (V50, `location` package, `/api/public/locations/*`); wings and flats from a pattern; residents from a CSV staged and sent at go-live (links CSV + QR cards on the web). Web wizard, registration page, registrations list; Postman folder 19; Playwright e2e for both paths. See [onboarding](modules/onboarding.md). |
| 8 | Invitation Management | Society setup | `invitation` | ✅ | V17–V18: invite by rank or (residents) onto their own flat with committee approval, link + QR, accept as new or existing user, revoke, resend/renew, decline, expiry, per-flat limit, pushes; web screens. See [invitation](modules/invitation.md). |
| 9 | Resident & Membership | Society setup | `user` (`UserRole`) | 🟡 | A role assignment with a flat *is* the residency today; `resident_type` on the user. Move to *`resident`* when membership gets its own workflow (move-in/out, tenancy). |
| 10 | Visitor Management | Gate & security | `visitor` | ✅ | M3. Gate flow, approvals, override, photo, CSV export, push. |
| 11 | Staff Management | Gate & security | `staff` | ✅ | V40–V41, merged 2026-11-22: domestic help (residents add, committee verifies, one person linked to many flats) and society staff; photo, ID proof, ID card; 6-digit code / QR check-in and out at the gate with arrival pushes; block list; attendance with CSV and automatic check-out. Web pages; Postman folder 24. Core (every plan). See [staff](modules/staff.md). Not browser-tested. |
| 12 | Vendor Management | Facilities & operations | *`vendor`* | — | |
| 13 | Complaint Management | Community | `complaint` | ✅ | M5. Flat-owned tickets, status workflow, activity timeline, CSV export, push. |
| 14 | Maintenance Management | Money | `maintenance` | ✅ | M7a–M7c: settings and charge heads, billing cycles, bills with frozen lines, waive, offline payments with receipts and void, late fees, opening balances, dues/defaulters reports and reminders, CSV exports, push; advance payments kept as credit and refunds of credit (V21). Web screens (dues, bills, payments and receipts, cycles, opening balances, settings) and a Postman folder. See [maintenance.md](modules/maintenance.md). |
| 15 | Finance & Accounting | Money | `finance` | ✅ | All 6 steps done, backend and web: chart of accounts with groups, bank accounts, openings, ledgers, audit log (V19); receipts, payments, transfers, journals, approval, void by reversal, lock date, documents, day book, cash & bank summary (V20); maintenance credit and refunds (V21); maintenance posts to the books automatically, maintenance check; trial balance, I&E, R&P, balance sheet, resident summary, CSV. Bank reconciliation (V22, [finance-reconciliation](modules/finance-reconciliation.md)). V1.1 upgrades on hold. See [finance](modules/finance.md). |
| 16 | Payment Management | Money | `payment` | ✅ | V47–V49, merged 2026-11-24: residents pay maintenance online through Razorpay Route (platform collects, transfers to the society's linked account with retry), fee absorbed or convenience fee (setting), any amount up to the dues, whole refunds through the gateway with approval above a limit, society report and CSV, platform problem and stuck-transfer lists, commission per plan. Web screens; Postman folder 26. Paid (Standard, Premium). See [payments](modules/payments.md). Full test run and browser test pending. |
| 17 | Parking Management | Facilities & operations | `parking` | ✅ | V42–V45, merged 2026-11-22: slots, committee allotment with requests and a waitlist; vehicle registry with stickers and gate search; slot charges and fines on the maintenance bill (Parking income / Fines ledgers); visitor parking with overstay; violation reports. Web (PK5); Postman folder 25. Paid (Standard, Premium). See [parking](modules/parking.md). Not browser-tested. |
| 18 | Facility & Amenities | Facilities & operations | *`facility`* | — | Phase 2 (amenity/clubhouse booking). |
| 19 | Asset Management | Facilities & operations | *`asset`* | — | |
| 20 | Work Order Management | Facilities & operations | *`workorder`* | — | Pairs with `COMPLAINT.RESOLUTION.ASSIGN` once staff/vendors exist. |
| 21 | Incident & Emergency Management | Gate & security | *`incident`* | — | |
| 22 | Notice & Announcement | Community | `notice` | ✅ | M4. Notice board, own-post rule, moderation, push. (Was the `communication` package until 2026-10-30.) |
| 23 | Communication | Community | — | — | In-app chat/messaging is out of MVP scope. |
| 24 | Rules & Policies | Community | `policy` | ✅ | Built 2026-11-15 on `feature/policy` (V27): categories, versioned policies with approval by the chairman and above, publish with push, effective dates, archive, attachment. P2 acknowledgements, per-flat report, reminders, CSV; P3 web screens; P4 Postman folder 20. See [policy](modules/policy.md). |
| 25 | Document Management | Community | *`document`* | — | Could build on `common/storage/PhotoStorage`. |
| 26 | Meeting & Governance | Community | `governance` | ✅ | V29–V31, merged 2026-11-19: AGM/SGM/committee meetings, agendas, notices with notice periods, RSVP, cancel/adjourn, reminders; attendance and quorum, resolutions by secret online e-voting (one vote per member flat), numbered resolutions and a register; minutes approved by someone other than the drafter, corrections, notice-board announcement, policy references. Web screens; Postman folder 21. See [governance](modules/governance.md). |
| 27 | Notification Management | Foundation | `notification` | 🟡 | Delivery only (`PushNotifier`, FCM). Each module decides who to notify. Preferences, in-app inbox and history not built. |
| 28 | Reporting & Analytics | Insights | `reporting` | ✅ | Dashboard counts per role in one call and Stats series for charts (money and operations), written 2026-11-25 on `feature/dashboard-stats` in both repos, not tested or merged; no new permission. CSV exports stay in each module (shared `common/export/Csv`). See [dashboard](modules/dashboard.md). |
| 29 | Audit & Activity Logs | Foundation | *`audit`* | 🟡 | Only module-local history so far (complaint timeline, `updated_by`, visitor override flag). Global audit log (`AUDIT_LOG.VIEW`) is Phase 2. |
| 30 | Subscription & Billing | Platform | `subscription` | ✅ | Platform billing of societies, merged 2026-11-19 (S1–S8, V32+): plans with modules, a price per society, Free plan, featured plan and recommendation; subscriptions, plan changes, discounts; GST invoices, Razorpay and manual payments, credit notes, billing run; email and push reminders; suspension and plan enforcement. No free trial since 2026-11-22 (V46). Postman folder 22. See [subscription](modules/subscription.md). |
| 31 | Platform Administration | Platform | `society`, `authorization` | 🟡 | SUPER_ADMIN endpoints (complex/society create and delete, roles) live in their owning modules. |
| 32 | Integration Management | Foundation | *`integration`* | — | Firebase is configured in `notification`; a module only if integrations become configurable per society
| 33 | Parcels & Deliveries | Gate & security | *`parcel`* | — | Guard logs a parcel, the resident collects it. Builds on visitors. |
| 34 | Polls & Surveys | Community | *`poll`* | — | Quick polls outside meetings; can reuse governance's one-vote-per-flat ballot. |
| 35 | Statutory Registers | Society setup | *`statutory`* | — | Co-operative society registers (Maharashtra): members (I-Form), J-Register, share certificates, nominations. |
| 36 | Utility Metering | Money | *`utility`* | — | Water and electricity meter readings billed per flat on the maintenance bill. |
| 37 | SMS & WhatsApp Messaging | Foundation | *`messaging`* | — | OTP sign-in, visitor approvals and dues reminders by SMS or WhatsApp. |
## Communication (23) vs Notice & Announcement (22)

They are separate modules. Notices live in `notice`; the name `communication` is kept free for
in-app chat and messaging, which is out of MVP scope.
