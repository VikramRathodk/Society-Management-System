# Improvement Backlog

What to improve in the modules we already have, **in priority order**. New modules wait for phase 3
(listed at the end). Gaps come from [FEATURES.md](FEATURES.md) and the [module docs](modules/); update
this list when an item is done or the order changes.

Updated 2026-11-25.

## 1. Run every test and fix what fails — next

Master holds code that has never been run together: online payments (module 16) and the dashboard and
stats (module 28, never compiled).

- Full backend suite (`gradlew test`); not run since parking PK2 (low memory).
- Web tests and build.
- The whole Postman collection with newman (backend on port 8081), including folder 27 Dashboard & stats.
- Fix every compile error and failure before building anything new on top.

## 2. Browser walkthrough

Never clicked through in the running app:

- Staff: registry, verification, gate check-in/out, attendance.
- Parking: slots, allotment and waitlist, vehicles, visitor parking, violations.
- Online payments: linked-account setup, paying dues, refunds, platform lists.
- Stats page and the committee dashboard charts, in light and dark mode; the dashboard as committee,
  resident and guard.

## 3. Small gaps

| Item | Module |
|---|---|
| Allow clearing a flat's area (`PATCH /api/flats/{id}` treats a missing `areaSqft` as "keep") | Society |
| Financial-year prefix for receipt numbers, as a society setting | Maintenance |

## 4. UI (web)

In place: Angular Material with the modernised theme, light/dark mode (follows the OS, can be pinned),
loading and empty states on most screens, `aria-*` labels, sidebar grouped by category, 12 Playwright e2e
specs (auth, complaints, finance, maintenance, notices, onboarding, passwords, permissions,
reconciliation, visitors, layout, screens).

- **Phone layouts:** only 18 style files have responsive rules for 63 feature screens; staff, parking,
  online payments, subscription, users, invitations and notices have none. Check every screen at phone
  width, gate screens first (guards use phones).
- **E2E tests** missing for staff, parking, online payments, policies, governance, subscription,
  invitations, structure, stats.
- **Accessibility check:** keyboard use, contrast, screen-reader labels.
- **Languages:** English only; decide whether Hindi/Marathi are needed (a product decision).

## 5. Medium gaps

| Item | Module |
|---|---|
| Push to more than one device per user (today the last registered token wins) | User / Notifications |
| Sign out everywhere; old tokens stop working after a password change (stateless JWT today) | Auth |
| Partial refunds of online payments (whole refunds only today) | Online payments |
| Excel import for residents and bank statements (CSV only today) | Onboarding / Finance |

## 6. Waiting on a decision or a provider

| Item | Needs |
|---|---|
| Forgot password (self-service reset) | The OTP / identity-proof decision |
| SMS / WhatsApp delivery of invitations and resident links | An SMS/WhatsApp provider |

## 7. Thin tests

- Backend: auth has 3 tests, notifications 4.
- Web specs: none for notices, payments, subscription, profile, auth, stats; 1–2 for maintenance,
  finance, parking, staff, policies, governance.

## On hold

- Finance V1.1: financial-year closing, recurring expense templates, cheque lifecycle, petty cash,
  financial reminders, multiple voucher attachments. Later: GST/TDS, FD register, budgets, fixed assets
  (see [finance-upgrades](modules/finance-upgrades.md)).

## Phase 3 (not built, on hold)

Vendor (12), Facility & Amenities (18), Asset (19), Work Order (20), Incident & Emergency (21),
Communication/chat (23), Document Management (25), Integration Management (32). Also the partly built
areas: resident membership workflow (9), notification inbox and preferences (27), global audit log (29).

## Done

- 2026-11-25: Landing page rebuilt for conversion (web `feature/landing-refresh`): 10 sections down to 6
  (outcome hero with one action, before/after, three differentiators with live miniatures, everything
  included at a glance, pricing with a button per plan, five objection FAQs), "Start free" only when a
  free plan exists, a sticky action bar on phones, a section menu and Log in kept on phones, a skip link,
  headings clear of the sticky header, 44px tap targets, paid plans now list parking and online
  payments. A proof section (quote, figures) stays hidden until real ones are filled in `LANDING.proof`.
- 2026-11-25: Dashboard counts and Stats graphs (module 28; [dashboard](modules/dashboard.md)), merged,
  not tested yet (see 1).
- 2026-11-24: Module categories in the web sidebar and the docs.
