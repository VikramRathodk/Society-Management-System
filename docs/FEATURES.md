# Features Catalog

Every built module broken into **features** and **sub-features**, with what exists on the backend, on the
web, and in tests. Use it to find gaps while improving the modules we have. Unbuilt modules are on hold
for phase 3 (listed at the end).

Built from the code on master on 2026-11-24 (after the online-payments merge): controllers, permission
codes, society settings, push types and scheduled jobs, plus the "known limits / follow-ups" in each
[module doc](modules/). [MODULES.md](MODULES.md) is the module list; this file goes one level deeper.

**Status:** ✅ built · 🟡 partly built · ❌ not built (a known gap) · ⏸ on hold (decided)

**Web:** the Angular route that covers the feature, or — when there is no screen.

**Tests** in the summary are counts of `@Test` methods (backend), `*.spec.ts` files (web) and requests in
the Postman collection. The full backend suite, web tests and newman have **not** been run together since
online payments merged — see [Improvement backlog](#improvement-backlog).

## Summary

Categories match the web sidebar, plus Foundation for modules with no screen of their own; the
full list, including unbuilt modules, is in [MODULES.md](MODULES.md#categories).

| # | Module | Category | Features | Backend tests | Web specs | Postman folder (requests) | Main gaps |
|---|---|---|---|---|---|---|---|
| 1 | Common | Foundation | 6 | 5 | — | — | — |
| 2 | Auth | Foundation | 2 | 3 | 0 | 1 (4) | Forgot password, sign out everywhere |
| 3 | User | Residents & property | 5 | 34 | 1 | 5, 6, 10 | One push device per user, self-registration |
| 4 | Authorization & Roles | Foundation | 4 | 45 | 3 | 11, 12, 23 | — |
| 5–6 | Society & Structure | Administration / Residents & property | 5 | 46 | 4 | 2–4, 13, 15 | Clearing a flat's area |
| 7 | Onboarding | Administration | 5 | 30 | 6 | 19 (34) | Excel import, SMS/WhatsApp |
| 8 | Invitations | Residents & property | 5 | 22 | 5 | 16 (18) | SMS/WhatsApp sending, society join QR |
| 9 | Resident & Membership | Residents & property | 1 | — | — | — | Move-in/out, tenancy (⏸) |
| 10 | Visitors | Gate & security | 4 | 30 | 2 | 7 (24) | — |
| 11 | Staff | Residents & property | 4 | 24 | 1 | 24 (57) | Payroll, leave (⏸ later) |
| 13 | Complaints | Community | 4 | 23 | 1 | 9 (17) | Assigning to staff/vendors |
| 14 | Maintenance | Money | 7 | 58 | 1 | 14 (52) | Financial-year receipt prefix |
| 15 | Finance | Money | 8 | 96 | 2 | 17 (27), 18 (22) | V1.1 items (⏸) |
| 16 | Online payments | Money | 6 | 19 | 0 | 26 (19) | Partial refunds; not tested end to end |
| 17 | Parking | Residents & property | 6 | 31 | 1 | 25 (48) | — |
| 22 | Notices | Community | 2 | 18 | 0 | 8 (9) | — |
| 24 | Policies | Community | 4 | 28 | 1 | 20 (74) | — |
| 26 | Governance | Community | 4 | 28 | 1 | 21 (50) | Elections (⏸ later) |
| 27 | Notifications | Foundation | 3 | 4 | — | — | Inbox, preferences, multi-device |
| 30 | Subscription & billing | Administration | 5 | 45 | 0 | 22 (63) | — |
| 28/29/31 | Reporting, audit, platform admin | Foundation / Administration | 5 | — | 1 | — | Dashboard API, stats and graphs, global audit log |

---

## 1. Common (`common`)

Cross-cutting code only, no business rules.

| Feature | Sub-features | Status |
|---|---|---|
| Configuration | Security wiring, CORS, properties | ✅ |
| Errors | Shared exceptions and one error response shape | ✅ |
| File storage | Photo/document storage used by visitors, staff, parking, policies, minutes, finance | ✅ |
| CSV export | Shared `Csv` writer behind every export endpoint | ✅ |
| Razorpay client | `common.razorpay`, shared by subscription and online payments; webhooks routed by order | ✅ |
| Scheduling | `SchedulingConfig` turns on the jobs (one app instance assumed) | ✅ |

## 2. Auth (`auth`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Sign in | Login with JWT, Spring Security, permission-based routing | ✅ | `/login` |
| Session | Token stays valid until it expires, even after a password change; no refresh endpoint | 🟡 | — |
| Forgot password | Self-service reset by OTP | ❌ blocked on the identity-proof (OTP) decision | — |

## 3. User Management (`user`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Own profile | View me, edit profile, change own password | ✅ | `/profile` |
| Accounts | Create, list, view, edit, activate/deactivate, delete; admin password reset | ✅ | `/users`, `/users/new`, `/users/:id` |
| Role assignments | Assign/remove roles (with flat), list a user's roles and effective permissions | ✅ | `/users/:id` |
| Per-person permissions | Adjust one member's permissions, reset, copy from another member, apply a preset; history with CSV | ✅ | `/users/:id/permissions`, `/permissions` |
| Push device | FCM token on the user | 🟡 one token per user, so only the last device gets pushes | — |
| Self-registration | Joining without an invitation | ❌ by design, people join through invitations | — |

## 4. Authorization & Roles (`authorization`)

Permission codes follow `MODULE.FEATURE[.SUBFEATURE].ACTION`.

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Permission catalog | Hierarchical codes, `@RequiresPermission`, `Access` | ✅ | — |
| Role definitions (super admin) | Create, edit, delete dynamic roles; set permissions; inheritance; assignable roles | ✅ | `/roles`, `/roles/:code` |
| Per-society role permissions | Society catalog, change a role's permissions within a ceiling, reset to default | ✅ | `/permissions` |
| Presets | Create, edit, delete permission presets per society | ✅ | `/permissions` |

## 5–6. Society & Structure (`society`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Complexes (super admin) | Create, list, view, edit, delete | ✅ | `/societies` |
| Societies | Create, list, view, edit, delete; logo upload/remove | ✅ | `/societies` |
| Society settings | Per-society settings in groups: Maintenance, Membership & invitations, Finance, Rules & policies, Meetings & governance, Staff, Parking, Online payments | ✅ | `/societies/:id/settings` |
| Wings | Add, list, rename, delete | ✅ | `/structure` |
| Flats | Add, list by wing, view, edit, delete; flat directory scoped to the user | 🟡 a flat's area can be changed but not cleared | `/structure` |

## 7. Onboarding (`onboarding`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Platform-led creation | Super admin creates the society with the secretary's invitation | ✅ | `/societies` |
| Self-signup | Public registration form (on/off per deployment), status check, super-admin approve/reject, limit per address | ✅ | `/register-society`, `/registrations` |
| Setup and go-live | Setup checklist, Setup → Live (flat roles wait for go-live), society profile and logo | ✅ | `/societies/:id/setup` |
| Structure generator | Wings and flats from a pattern: preview, generate | ✅ | `/societies/:id/setup` |
| Resident import | CSV upload, staged rows, remove row, discard, send at go-live; links CSV + QR cards | 🟡 CSV only (no Excel); no SMS/WhatsApp delivery | `/societies/:id/setup` |

## 8. Invitations (`invitation`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Send | Invite by rank, or a resident onto their own flat; invitable roles; flat options; per-flat limit | ✅ | `/invitations` |
| Manage | List, view, resend/renew, revoke, expiry | ✅ | `/invitations` |
| Committee approval | Approve/reject resident invites (setting) | ✅ | `/invitations` |
| Accept | By link token (new or existing user), preview, accept, decline; in-app "mine" list | ✅ | `/invite/:token` |
| Delivery | Link + QR shared by the inviter; pushes | 🟡 no SMS/WhatsApp sending; society join QR is "later" | — |

## 9. Resident & Membership (in `user`)

| Feature | Sub-features | Status |
|---|---|---|
| Residency | A role assignment with a flat is the residency; `resident_type` on the user | 🟡 |
| Move-in / move-out, tenancy workflow | — | ⏸ phase 3 |

## 10. Visitors (`visitor`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Gate log | Guard logs a visitor with photo | ✅ | `/visitors/new`, `/gate` |
| Approval | Resident approves/rejects; secretary and above can override for a flat; pushes | ✅ | `/gate`, `/visitors` |
| Entry and exit | Mark entered, mark exited, delete | ✅ | `/gate` |
| Records | List, view, photo, CSV export | ✅ | `/visitors` |

Visitor parking is in [Parking](#17-parking-parking).

## 11. Staff (`staff`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Registry | Domestic help added by residents, society staff by the committee; one person linked to many flats (link, update, end); lookup; photo, ID proof, ID card; per-flat limit | ✅ | `/staff`, `/staff/:id`, `/my-staff` |
| Verification and safety | Verify/reject (setting), block/unblock, regenerate the 6-digit code | ✅ | `/staff/:id` |
| Gate | Find by code/QR, check in, check out, who is inside, entries, arrival pushes | ✅ | `/gate/staff` |
| Attendance | Attendance report, CSV, automatic check-out job | ✅ | `/staff` |
| Payroll, leave, advances | — | ⏸ later (decided) | — |

## 13. Complaints (`complaint`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Tickets | Raise (flat-owned), list, view, edit, withdraw | ✅ | `/complaints`, `/complaints/new`, `/complaints/:id` |
| Workflow | Start, resolve, close, reopen; pushes on raise and status change | ✅ | `/complaints/:id` |
| History | Activity timeline | ✅ | `/complaints/:id` |
| Export | CSV | ✅ | `/complaints` |
| Assignment | Assign to staff or a vendor (`COMPLAINT.RESOLUTION.ASSIGN`) | ❌ waits for work orders / vendors (phase 3) | — |

## 14. Maintenance (`maintenance`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Configuration | Settings, charge heads (add, edit, delete), late fees | ✅ | `/maintenance/settings` |
| Billing cycles | Next period, preview, issue, cancel, CSV; lines from other modules (parking) | ✅ | `/maintenance/cycles` |
| Bills | List, view (frozen lines), waive; one-off flat charges (add, cancel) | ✅ | `/maintenance/bills` |
| Opening balances | Enter balances before the first cycle | ✅ | `/maintenance/opening-balances` |
| Offline payments | Record, receipts, void, CSV; paid oldest-first | 🟡 receipt numbers run forever (no financial-year prefix) | `/maintenance/payments` |
| Credit and refunds | Advance payments kept as credit (setting), refund requests with approve/reject/withdraw/void | ✅ | `/maintenance/refunds` |
| Dues | Dues and defaulters report, CSV, reminders (push) | ✅ | `/maintenance` |

## 15. Finance & Accounting (`finance`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Books setup | Seed chart of accounts, start the books, openings and corrections | ✅ | `/finance/settings` |
| Accounts | Groups and accounts (add, edit, delete), bank accounts, ledgers with CSV | ✅ | `/finance/accounts`, `/finance/accounts/:id` |
| Vouchers | Receipt, payment, transfer (contra), journal; edit; approval above a limit (withdraw, approve, reject); void by reversal; documents; search; lock date; defaults | ✅ | `/finance/entries`, `/finance/entries/:id` |
| Day books | Day book with CSV, cash & bank summary (incl. Online collections) | ✅ | `/finance` |
| Maintenance link | Automatic postings, charge-head → account mapping, maintenance check | ✅ | `/finance/settings` |
| Reports | Trial balance, I&E, R&P, balance sheet, resident summary (setting); CSV for each | ✅ | `/finance/reports` |
| Bank reconciliation | Statement CSV mapping and preview, statements, imports, auto/manual matching, exclude, voucher from a line, pairs, BRS with CSV, complete/reopen | 🟡 CSV only (no Excel/PDF), no bank feeds | `/finance/reconcile` |
| Audit | Finance audit log | ✅ | `/finance/audit` |
| V1.1 upgrades | Financial-year closing, recurring expense templates, cheque lifecycle, petty cash, financial reminders, multiple voucher attachments (check what documents already cover) | ⏸ on hold | — |
| Later | GST/TDS, FD/investment register, budgets vs actual, fixed assets | ⏸ later | — |

## 16. Online payments (`payment`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Linked account | Secretary submits/resubmits bank details (sent to Razorpay Route, shown masked), status | ✅ | `/online-payments/setup` |
| Resident payment | Options, quote with fee preview (absorbed or convenience fee setting), order, Checkout, verify, `payment.captured` webhook; any amount up to the dues, excess kept as credit | ✅ | `/maintenance` (Pay online) |
| Transfers | Society share sent to the linked account after commit, retry job with back-off, transfer webhooks; Online collections and Bank charges in the books | ✅ | — |
| Society report | Online payments list and CSV | ✅ | `/online-payments` |
| Gateway refunds | Refund a payment or a problem order through Razorpay (asked first, a refusal changes nothing), approval above the limit, refund webhooks | 🟡 whole refunds only | `/online-payments` |
| Platform operations | Linked accounts list, suspend/resume, problem orders, stuck transfers with retry, platform refund, commission per plan | ✅ | `/platform-payments` |

Not yet: the OP3 tests, full suite and newman run; never tested in a browser.

## 17. Parking (`parking`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Slots | Create, bulk create, edit, activate/deactivate, delete, history, CSV | ✅ | `/parking` |
| Allotment | Allot, release, surrender; requests and waitlist (withdraw, reject); limits per flat; pushes | ✅ | `/parking`, `/my-parking` |
| Vehicles | Register with RC, edit, remove, approve/reject (setting), stickers, gate search | ✅ | `/my-parking`, `/gate/parking` |
| Charges | Slot charges on the maintenance bill, free slots, Parking income / Fines ledgers | ✅ | `/parking` |
| Visitor parking | Visitor slots, park, free, overstay job with hourly charge | ✅ | `/gate/parking`, `/gate` |
| Violations | Report with photo, flat's reply, decide, fines | ✅ | `/parking`, `/my-parking` |

## 22. Notices (`notice`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Notice board | Post, list, view, edit, delete; own-post rule; push on post | ✅ | `/notices` |
| Moderation | Secretary and above edit/delete anyone's notice (`NOTICE.POST.MODERATE`) | ✅ | `/notices` |

## 24. Rules & Policies (`policy`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Categories | List, create, edit | ✅ | `/policies` |
| Policies | Create, edit, delete, archive, restore | ✅ | `/policies`, `/policies/new`, `/policies/:id/edit` |
| Versions | Drafts, attachment, submit/withdraw, approve/send back (chairman+, self-approve setting), publish with push, effective dates | ✅ | `/policies/:id` |
| Acknowledgements | Acknowledge, pending list, per-flat report, reminders, CSV | ✅ | `/policies/:id/acknowledgements` |

## 26. Meetings & Governance (`governance`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Meetings | AGM/SGM/committee: create, edit, delete, agenda, send notice (notice periods), cancel, adjourn, RSVP, reminder job | ✅ | `/meetings`, `/meetings/new`, `/meetings/:id` |
| Proceedings | Attendance, quorum, hold | ✅ | `/meetings/:id/attendance` |
| Resolutions | Open/close secret e-voting (one vote per member flat), defer, numbered resolutions, register | ✅ | `/meetings/:id`, `/resolutions` |
| Minutes | Draft, attachment, submit, send back, approve (not by the drafter), addenda, announce on the notice board | ✅ | `/meetings/:id/minutes` |
| Elections | — | ⏸ later (decided) | — |

## 27. Notifications (`notification`)

| Feature | Sub-features | Status |
|---|---|---|
| Push | FCM delivery, about 60 event types sent by the modules | ✅ |
| Email | SMTP, used for platform billing | ✅ |
| Devices | One token per user | 🟡 |
| Inbox, history, preferences | — | ❌ (phase 3) |

## 30. Subscription & Billing (`subscription`)

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Plans | Public plans and quote, create/edit (super admin), modules per plan, price per society, Free plan, featured plan (no trial since 2026-11-22) | ✅ | `/` (landing), `/billing` |
| Subscriptions | Start (and start all), change plan, request change, discount, cancel, recommendation, billing contact | ✅ | `/subscription`, `/billing` |
| Plan enforcement | Access check per module, suspension | ✅ | — |
| Invoices | Issue due, GST invoices, manual payments, credit notes, billing run job, email and push reminders | ✅ | `/subscription/invoices/:id`, `/billing` |
| Online payment | Razorpay order and verify for platform invoices | ✅ | `/subscription/invoices/:id` |

## 28 / 29 / 31. Reporting, Audit, Platform admin

| Feature | Sub-features | Status | Web |
|---|---|---|---|
| Exports | CSV in visitors, complaints, maintenance, finance, staff, parking, policies, payments, permissions | ✅ | per module |
| Dashboard | Exact counts per role in one call (`GET /api/societies/{id}/dashboard`), same scoping as the lists; committee trend charts | ✅ written 2026-11-25, not tested | `/dashboard` |
| Stats and graphs | Maintenance billed vs collected, by method, dues ageing; income vs expenditure, expenses by account; complaints, visitors, staff, parking occupancy (`/api/societies/{id}/stats/…`) | ✅ written 2026-11-25, not tested | `/stats` |
| Audit | Module-local only: finance audit log, permission history, complaint timeline, visitor override; no global audit log | 🟡 (global log ⏸ phase 3) | `/finance/audit` |
| Platform admin | Super-admin endpoints live in their own modules (societies, roles, registrations, billing, payments) | 🟡 | several |

## Scheduled jobs

| Job | Module | Default |
|---|---|---|
| Meeting reminders | governance | every 10 min |
| Staff auto check-out | staff | every 10 min |
| Visitor parking overstay | parking | every 10 min |
| Transfer retry | payment | every 1 min |
| Billing run | subscription | daily 06:00 |

---

## Improvement backlog

From the tables above, for the "improve what we have" phase. Not in priority order.

**Quality**
- Run the full backend suite, web tests and build, and the whole Postman collection on master; fix failures.
  Not done since online payments merged (full suite not run since parking PK2).
- Browser-test staff, parking and online payments.
- Web specs are thin or missing for notices, payments, subscription, profile, auth (0), and maintenance,
  finance, parking, staff, policies, governance (1–2 each).
- Auth has 3 backend tests and notifications 4.

**Gaps in built modules**
- Auth: forgot password (OTP decision); sign out everywhere / invalidate tokens on password change.
- User/notifications: more than one push device per user.
- Society: allow clearing a flat's area.
- Maintenance: financial-year prefix for receipt numbers (setting).
- Online payments: partial refunds.
- Onboarding/reconciliation: Excel import; Excel/PDF bank statements.
- Invitations/onboarding: SMS/WhatsApp delivery (needs a provider).

**UI (web)**

In place: Angular Material with the modernised theme, light/dark mode (follows the OS, can be pinned),
loading and empty states on most screens, `aria-*` labels, 12 Playwright e2e specs (auth, complaints,
finance, maintenance, notices, onboarding, passwords, permissions, reconciliation, visitors, layout, screens).
- Phone layouts: only 18 style files have responsive rules for 63 feature screens; staff, parking, online
  payments, subscription, users, invitations and notices have none. Check every screen at phone width,
  gate screens first (guards use phones).
- E2E tests missing for staff, parking, online payments, policies, governance, subscription, invitations,
  structure.
- Browser walkthrough of staff, parking and online payments (never done).
- Accessibility check: keyboard use, contrast, screen-reader labels.
- Languages: English only; decide whether Hindi/Marathi are needed.
- Charts: see "Dashboard and stats" below.

**Dashboard and stats (graphs)** — built on `feature/dashboard-stats` (see [dashboard](modules/dashboard.md)); not tested yet.

The backend does the counting and grouping in the database; the web only draws. Endpoints check
permissions per role, so a Flutter app can reuse them.
- Dashboard endpoint `GET /api/societies/{id}/dashboard` (`DASHBOARD.OVERVIEW.VIEW`): headline counts for
  the user's role in one call. Today the web makes about 10 calls and counts lists of at most 100 rows,
  so counts above 100 are wrong.
- Stats endpoints (time series and breakdowns for charts):
  - Money: maintenance billed vs collected per month, dues and defaulters over time, collections by mode
    (cash/cheque/online), expenses by category, income vs expenditure per month.
  - Operations: complaints opened vs resolved per month (and by category/status), visitors per day,
    staff attendance, parking occupancy.
- Web: add a chart library (Chart.js via `ng2-charts`, or ECharts) and a stats section on the
  dashboard; none exists today.

**On hold**
- Finance V1.1 and "later" items (listed in section 15).

## Phase 3 (on hold)

Not built: Vendor (12), Facility & Amenities (18), Asset (19), Work Order (20), Incident & Emergency (21),
Communication/chat (23), Document Management (25), Integration Management (32). Also the partly built
areas: resident membership workflow (9), notification inbox and preferences (27), global audit log (29).
