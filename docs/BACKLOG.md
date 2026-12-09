# Pending Work

Everything still to do, in priority order: launch readiness first, then billing, quality, gaps in the
modules we have, and the modules not built yet (each with its proposed features and sub-features).
Module numbers and categories are those in [MODULES.md](MODULES.md); what is already built, feature by
feature, is in [FEATURES.md](FEATURES.md). Tick items here as they are done and move them to **Done**.

Updated 2026-12-05.

**Who:** 🧑 you (server, accounts, decisions, content) · 🤖 code work · **Priority:** 🔴 before launch ·
🟠 first weeks · 🟡 later

---

## 1. Launch readiness

### 🔴 Before real societies use it

| | Task | Who |
|---|---|---|
| ☐ | Push both masters (module catalog: backend `4b758ea`, web `faac8ad`); this also fixes master's failing `ModuleDependencyTest` | 🧑 |
| ☐ | Run the full backend suite with the local backend stopped (it locks the local DB); fix what fails | 🤖 |
| ☐ | Database backups: `deploy/backup.sh` runs nightly by cron, copies leave the server, **one restore tried** | 🧑 |
| ☐ | Privacy and terms pages: fill every [placeholder], add a grievance contact (DPDP Act 2023) | 🧑 |
| ☐ | Email: set SMTP in the server's `.env` (mail mode `log` sends nothing: invitations, receipts, reminders) | 🧑 |
| ☐ | Secrets and server: strong JWT secret and DB password; Oracle firewall only 22/80/443; SSH key login only | 🧑 |
| ☐ | Super admin: new password in a password manager, and a second super admin | 🧑 |
| ☐ | End-to-end check on the live site: register → wings and flats → invite a resident → guard logs a visitor → resident approves → bill → pay (test mode) → notice | 🧑🤖 |

### 🟠 First weeks

| | Task | Who |
|---|---|---|
| ☐ | Uptime and error alerts: UptimeRobot on `/actuator/health`, error tracking (e.g. Sentry) | 🧑🤖 |
| ☐ | Push notifications: Firebase keys on the server, one test push to a phone | 🧑 |
| ☐ | Own domain instead of duckdns: Caddy host, `WEB_BASE_URL`, `og:url` / `og:image` | 🧑🤖 |
| ☐ | Oracle cost: the E5.Flex shape is not free tier; check the bill or move shape | 🧑 |
| ☐ | Password recovery process until OTP exists: committee resets residents, platform resets secretaries | 🧑 |
| ☐ | Watch self-signup (instant, 5 per network per hour); `SELF_SIGNUP_AUTO_APPROVE=false` if spam appears | 🧑 |
| ☐ | Brand name decision, before anything is printed | 🧑 |

---

## 2. Plans and billing — planned for Sat 2026-12-05

Today `BILLING_ENABLED=false`: no society has a subscription, so every society gets every module free.
With it on, a society over the Free plan's 30 flats (15 until 2026-12-08) would be put on a paid plan at go-live and invoiced
without choosing one.

| | Feature | Sub-features | Who | Pri |
|---|---|---|---|---|
| ☐ | **Plan choice at go-live** | Plans priced for the society's own flat count in the setup wizard's last step · recommended one first · Free only when it fits · nothing billed without a choice · the choice recorded as a subscription event | 🤖 | 🔴 |
| ☐ | **Self-serve upgrade** | "Upgrade" on the Subscription page switches at once · pro-rated invoice paid by Razorpay · downgrades from the next period · email to the platform | 🤖 | 🔴 |
| ☐ | **Free trial** (optional) | N days of the chosen paid plan, then the first invoice · reminder before it ends (trials were removed in V46) | 🤖 | 🟠 |
| ☐ | **Per-flat pricing** | Free up to 20 flats · Essential ₹9/flat (min ₹299) adds maintenance + online payments · Complete ₹15 (min ₹599) adds accounts, policies, parking · Premium ₹22 (min ₹999) everything · set in Billing → Plans (min = price, included = min ÷ rate, extra = rate, yearly = ×10) · check competitors first | 🧑 | 🔴 |
| ☐ | **Card wording** | Lead with "₹15 / flat a month, minimum ₹599" instead of included-plus-extra flats | 🤖 | 🟠 |
| ☐ | **Plan descriptions** | Basic says "with online payment" but doesn't include it; fix in Billing → Plans | 🧑 | 🔴 |
| ☐ | **Switch billing on** | GSTIN, legal name, address, live Razorpay keys (`RAZORPAY_MODE=live`), then `BILLING_ENABLED=true` | 🧑 | 🔴 |
| ☐ | **Honest "Start free"** | "Free up to 20 flats · larger societies choose a plan when they go live" on the landing page | 🤖 | 🔴 |
| ☐ | **Drop the old `plan.modules` column** | A migration once the module catalog has run live for a while | 🤖 | 🟡 |

---

## 3. Onboarding flow fixes

Found 2026-12-02 reviewing the sign-up → setup → go-live flow. Self-signup is instant (auto-approve) and
nothing about the applicant is checked yet.

Emails to the applicant (2026-12-05): welcome with the setup link on instant sign-up; "received", "approved" and
"not approved" with manual approval (`OnboardingEmails`, after commit, best-effort). They go out once SMTP is set
(Brevo free, 300/day; a Gmail sender for now, so they may land in spam until the own domain).

**Quick safeguard until OTP exists:** set `SELF_SIGNUP_AUTO_APPROVE=false` on the server, so each
registration waits and the society is confirmed on a call (covers 1, 2, 3 and 7 for now).

| | # | Flaw | Fix | Who | Pri |
|---|---|---|---|---|---|
| ☐ | 1 | Anyone becomes a society's Secretary at once: no phone or email check, no proof they are on the committee; a stranger can register a real society and send official-looking invitations | Phone OTP before the society is created (needs module 37) · "Unverified" badge on self-signed-up societies until confirmed · a "claim this society" route for the real committee | 🤖🧑 | 🔴 |
| ☐ | 2 | The same society can be registered twice by different people (society names aren't unique; nothing compares name, city and PIN) | Warn on a close name match in the same city; send likely duplicates to the platform for review instead of creating them | 🤖 | 🔴 |
| ☐ | 3 | Any signed-in account (a guard, a resident) can create societies without limit and becomes Secretary of each; the limit is per network, not per person | A limit per account (e.g. one unverified society at a time); registrations from existing accounts go to manual approval | 🤖 | 🔴 |
| ☐ | 4 | Residents may never get their invitations: go-live "sends" them, but SMS/WhatsApp isn't built and email is off (`log` mode); the secretary must hand out links or QR cards and the wizard doesn't say so | A "Share invitations" step at go-live (WhatsApp share link per flat, printable QR sheet) · switch email on · SMS later (module 37) | 🤖🧑 | 🟠 |
| ☐ | 5 | A society can go live empty: go-live only needs the profile, so zero flats and residents is allowed | Require wings/flats before go-live, or confirm "Go live without residents?" with a warning | 🤖 | 🟠 |
| ☐ | 6 | With billing on, a society can get stuck: no flat limit during setup; one that goes live small lands on Free, then adding flats past 15 is refused and an upgrade is only a request to the platform (a larger one gets a paid plan it never chose) | Plan choice at go-live and self-serve upgrade (section 2) · warn during setup when the flat count passes the Free limit | 🤖 | 🟠 |
| ◐ | 7 | A mistyped mobile number or forgotten password locks the secretary out: no OTP, no "forgot password" (2026-12-08: mobile numbers are now checked, and "Forgot password?" emails a link to a confirmed email; still no OTP) | OTP at sign-up (as 1) · until then a "confirm mobile number" field and a support contact on the success screen | 🤖 | 🟠 |
| ☐ | 8 | Societies abandoned in setup pile up: no reminders, no tidy-up | Reminders after 2 and 7 days · a "stuck in setup" list for the platform · archive after ~60 days without going live | 🤖 | 🟠 |
| ☐ | 9 | "Check status" is a main tab on the register page though instant approval makes it mostly pointless | Show it only when auto-approve is off, or as a small link | 🤖 | 🟡 |
| ☐ | 10 | Auto-approve is a server setting: switching it off during a spam wave needs a redeploy | A toggle in the super admin's screens (small platform settings table) | 🤖 | 🟡 |
| ☐ | 11 | 5 registrations per network per hour may block real users behind mobile carriers' shared addresses (CGNAT); the real client address is read correctly behind the proxy | Limit per verified phone once OTP exists; keep a looser per-address limit | 🤖 | 🟡 |
| ✅ | 12 | The applicant's email isn't verified; invoices and notices may go to a typo | See **Email confirmation** below (built 2026-12-06) | 🤖 | 🟡 |
| ✅ | 13 | Any 10 to 14 digits were accepted as a mobile number, so a typo (an 11-digit number) became the sign-in | One rule (`common/Phones.kt`, `core/phone.ts`): an Indian mobile is 10 digits starting 6–9, stored as those digits however typed (+91, 0, spaces); others are + and 10–14 digits. Registration, platform-created societies, invitations and new users; sign-in finds either form (2026-12-08) | 🤖 | 🔴 |

### Simpler setup: one sheet, three steps, invites over WhatsApp — planned 2026-12-08

**Why.** Setup is five steps today (profile → wings & flats → residents → committee & rules → go live), and
the residents step only works once the flats exist and match exactly: the secretary builds wings from "floors
× flats per floor" first, then uploads a CSV, then fixes "No flat A-101 in this society" rows and uploads again.
Most societies already have a sheet of flats and owners (the maintenance register), so that sheet should
build everything. Invitations go out as one-time links the secretary must spread through a links CSV or
printed QR cards (flaw 4).

**Setup becomes three steps.**

| | Step | What changes |
|---|---|---|
| ✅ | 1. Society | The profile, already filled in from registration; only what's missing is asked |
| ✅ | 2. Flats & residents | 2026-12-08: built; "Build the flats from floors" opens the generator in the same step. One upload builds the wings and flats **and** stages the residents (below). "No sheet? Build from floors" keeps today's generator as the other way in |
| ◐ | 3. Review & go live | 2026-12-08: built except plan choice (waits for the billing work). The committee is picked by searching the sheet's ready rows (Chairman, one only; Committee member), stored on the row (`committee_role`, V55) and invited at go-live as a second invitation next to the flat's; the person accepts it from their invitations list after joining. Old links `?step=structure` / `?step=committee` open steps 2 / 3. Totals (3 wings · 120 flats · 214 residents · 4 rows to fix) · committee picked from the residents just uploaded (a role menu on each row: Chairman, Secretary, Treasurer, Member) instead of separate invitations · plan choice (section 2) · go live sends everything. Rules leave setup: defaults apply, changed later in Settings |

**The sheet (step 2).**

| | Item | Detail |
|---|---|---|
| ◐ | Builds the structure | 2026-12-08: built as "Create these flats" on the residents step (`create-flats`), rows that only miss their flat show as waiting, not as problems; floors not yet. Every distinct wing + flat in the sheet becomes a wing and a flat; floor taken from a Floor column, or from the number (101 → 1, 1203 → 12). A row with only wing and flat makes an empty flat. Existing wings/flats are matched, never duplicated, so a second upload adds the missing ones |
| ✅ | Preview before saving | "Creates wings A, B, C (40 flats each) · 214 residents ready · 4 rows to fix"; nothing is created until "Looks right" |
| ☐ | Fix in place | A row with a problem gets editable cells (flat, name, phone, type) in the table; no re-upload for a typo |
| ◐ | Looser flat matching | `A-101`, `A/101`, `A 101` already worked; `A101` added 2026-12-08; still to do: `Flat 101, A wing` all mean wing A flat 101 (extends `ResidentSheet.splitFlat`) |
| ☐ | Excel files | .xlsx as well as .csv (first sheet; a small reader such as FastExcel, not all of Apache POI) |
| ☐ | Same person, two flats | Allowed (one owner of two flats); same flat and phone twice is still a duplicate |
| ☐ | Template | Wing · Flat · Floor (optional) · Name · Phone · Type, with one filled example per type |

**Invitations.**

| | Item | Detail |
|---|---|---|
| ☐ | WhatsApp per resident | After go-live, each row has "Send on WhatsApp": opens WhatsApp to that resident's number with the message and their link filled in. Free, no SMS provider; works on the phone and on WhatsApp Web |
| ☐ | Who has joined | "86 of 214 joined" with filters: joined · not joined · link expired; "Remind" opens WhatsApp again (a new link, as Resend does today) |
| ☐ | One link for the society (after Firebase, section D) | One link for the society's WhatsApp group: a resident enters their mobile, proves it with the SMS code, and joins the flat the sheet lists for that number. Not before the SMS code: without it anyone in the group could claim someone else's number |
| ☐ | Fixes flaw 4 and 5 | WhatsApp sending is the "share" step flaw 4 asks for; go-live with no flats asks "Go live without residents?" (flaw 5) |

**Order and size** (about a day and a half): sheet builds wings and flats, with preview (backend + web, ~½ day) →
three-step wizard and committee from rows (~½ day) → fix-in-place and .xlsx (~¼ day) → WhatsApp send and
"who has joined" (~¼ day). The single society link waits for Firebase (section D).

### Email confirmation, forgot password, email login — planned for Mon 2026-12-07

Decided 2026-12-06. Login stays **phone + password** for now; the email is confirmed so it can later be a
second login and the way to reset a password. Pattern as Stripe/Shopify/Razorpay: the account is created at
once, the email is confirmed afterwards, and **Go live** waits for it. No OTP yet: the mobile parts are built
behind an interface that only logs, and switched on once an SMS provider is chosen.

**A. Email confirmation (build first)**

| | Feature | Sub-features | Who | Pri |
|---|---|---|---|---|
| ✅ | Stored confirmation | `users.email_verified_at`; `email_confirmation` table (user, email, token hash, expires in 7 days, used at); Flyway V53 | 🤖 | 🔴 |
| ✅ | One confirmed email per account | Unique index on `lower(email)` where confirmed; confirming an address another account already confirmed is refused | 🤖 | 🔴 |
| ✅ | Confirm link | In the welcome email (**Confirm your email**); public page `/confirm-email/<token>`: "Email confirmed" / "Link expired, send a new one"; works signed out | 🤖 | 🔴 |
| ✅ | Resend | "Resend" in the banner (`POST /api/users/me/email-confirmation`), not yet on the profile page; at most 3 an hour per account; a new link cancels the old one | 🤖 | 🔴 |
| ✅ | Change email | Banner "Change email" (`PUT /api/users/me/email`); a profile edit of the email goes the same way: the new address is pending until confirmed; the old confirmed one stays in use until then | 🤖 | 🟠 |
| ✅ | Banner | Every page while setting up a society: "Confirm your email to go live" · Resend · Change email; a pending change shows to anyone | 🤖 | 🔴 |
| ✅ | Go live waits | Backend refuses go-live (and sending invitations at go-live) until the secretary's email is confirmed; the wizard says why | 🤖 | 🔴 |
| ◐ | Platform override | Super admin can mark an email confirmed (after a call): API done (`POST /api/users/{id}/email-confirmation/confirmed`); button on Registrations still to do | 🤖 | 🟠 |
| ☐ | Reminders | Not confirmed after 2 and 7 days: reminder email (with flaw 8's setup reminders) | 🤖 | 🟡 |
| ☐ | Everyone else | Residents, guards and committee can add and confirm an email from their profile (optional now, needed for email login) | 🤖 | 🟡 |
| ✅ | Existing societies | Societies already live are not blocked; their secretaries see the banner only | 🤖 | 🟠 |

**B. Forgot password**

| | Feature | Sub-features | Who | Pri |
|---|---|---|---|---|
| ✅ | By email | "Forgot password?" on sign-in → phone or email → a reset link to the **confirmed** email (valid 30 min, used once, only its hash stored) → choose a new password | 🤖 | 🔴 |
| ✅ | No account guessing | Always the same answer ("If an account matches, we've sent a link"); at most 3 requests an hour per account and per network | 🤖 | 🔴 |
| ✅ | Old sessions end | `users.password_changed_at`; tokens issued before it stop working (also after "change password") | 🤖 | 🔴 |
| ☐ | By mobile (later) | Same screen, a 6-digit SMS code instead of a link: now planned with Firebase (section D), no SMS provider or DLT registration of our own | 🤖🧑 | 🟠 |
| ✅ | No confirmed email, no SMS | The screen says to ask the society's secretary; they already can reset a member's password (`POST /api/users/{id}/password`) | 🤖 | 🟠 |
| ✅ | Emails | "Reset your password" (link) and "Your password was changed" (so a stranger's reset is noticed) | 🤖 | 🔴 |

**C. Email login (later, small once A is done)**

| | Feature | Sub-features | Who | Pri |
|---|---|---|---|---|
| ☐ | Phone or email | The sign-in box takes either; email works only when confirmed | 🤖 | 🟡 |
| ☐ | Token by user id | JWT subject becomes the user id (today it is the phone), so changing a phone or email never signs anyone out | 🤖 | 🟡 |
| ☐ | Invitations | The person accepting adds their email; still matched to the invited phone (as today) | 🤖 | 🟡 |

**D. Phone verification with Firebase (planned 2026-12-06)**

Firebase Phone Auth sends the SMS code itself, so there is no SMS provider to sign up with. Both apps
already use Firebase (push), so no new library either. The web signs in to Firebase with the phone and the
6-digit code; the backend only checks Firebase's ID token (`FirebaseAuth.verifyIdToken`) and reads its
`phone_number`. Firebase's own sign-in is thrown away: our JWT stays the session.

| | Feature | Sub-features | Who | Pri |
|---|---|---|---|---|
| ☐ | Firebase project setup | Enable Phone sign-in; add `sahvasa.duckdns.org` (and later the real domain) to authorized domains; SMS region policy: India only; Blaze plan (SMS is paid per message; check the current India price); App Check with reCAPTCHA | 🧑 | 🔴 |
| ☐ | Backend check | `PhoneProofs.verify(idToken)`: Firebase Admin verifies the token (signature, project, not older than 5 minutes) → the phone as our 10 digits (+91 stripped). Needs the Firebase app to load without push too (today it only loads with `app.push.provider=fcm`). Off by default (`app.phone-verification=firebase`), so tests and dev need no Firebase | 🤖 | 🔴 |
| ☐ | Proven phone | `users.phone_verified_at` (Flyway); set whenever a token proves the number | 🤖 | 🟠 |
| ☐ | Forgot password by mobile | Replaces the log-only `OtpSender` in B: "Forgot password?" → mobile → reCAPTCHA → code → new password; `POST /api/auth/password-reset/phone {idToken, newPassword}`; same answer whether or not an account exists; ends old sessions (`password_changed_at`); "password changed" email if confirmed | 🤖 | 🔴 |
| ☐ | Registration proves the phone | Register society: code sent to the mobile before submitting; the application keeps the proof; stops sign-ups with someone else's number | 🤖 | 🟠 |
| ☐ | Sign in with a code (optional) | "Sign in with OTP instead" on the login page, for people who forget passwords; same token check, then our JWT | 🤖 | 🟡 |
| ☐ | Change phone | New number proven by a code before it replaces the old one | 🤖 | 🟡 |
| ☐ | Abuse limits | Firebase's own limits plus ours: at most 5 codes an hour per number and per network; reCAPTCHA (invisible) on every send | 🤖 | 🔴 |
| ☐ | Fallback | No SMS arriving: "Send again" after 30 s; still nothing → ask the secretary (existing admin reset) | 🤖 | 🟠 |

To check before building: Firebase's current SMS price and daily limits for India, and whether India's DLT
rules need anything from us when Firebase is the sender.

Open questions for tomorrow: should a self-signup be cleared out if its email is never confirmed (e.g. after
60 days, with flaw 8)? Should the Free plan's limits differ before confirmation?

---

## 4. Quality

### 🔴 Run everything

- [ ] Full backend suite (`gradlew test`), with the local backend stopped.
- [ ] Web tests and production build (last run: 272 passing).
- [x] The whole Postman collection with newman (backend on port 8081): 668 requests, 1,058 checks, 0 failures (2026-12-02).

### 🟠 Browser walkthrough (never clicked through in the running app)

- [ ] **Staff:** registry, verification, gate check-in/out, attendance.
- [ ] **Parking:** slots, allotment and waitlist, vehicles, visitor parking, violations.
- [ ] **Online payments:** linked-account setup, paying dues, refunds, platform lists.
- [ ] **Stats and dashboards:** committee charts in light and dark mode; dashboard as committee, resident, guard.
- [ ] **Modules page** (Platform → Modules): filters, edit, add, choose plans.
- [ ] **Pricing cards:** the new "Includes" list on the live landing page.
- [ ] **App screens after the navy colour change** (only landing, login and register were checked).

### 🟡 Thin tests

- [ ] Backend: auth has 3 tests, notifications 4.
- [ ] Web specs: none for notices, payments, subscription, profile, auth, stats; 1–2 for maintenance, finance, parking, staff, policies, governance.
- [ ] E2E (Playwright) missing for staff, parking, online payments, policies, governance, subscription, invitations, structure, stats.

---

## 5. Gaps in the modules we have

| | Module | Feature | Sub-features | Pri |
|---|---|---|---|---|
| ☐ | 2 Auth | Forgot password | OTP to the registered phone · reset link by email · rate limit · needs module 37 (messaging) | 🔴 |
| ☐ | 2 Auth | Sign out everywhere | Old tokens stop working after a password change (token version per user) | 🟠 |
| ☐ | 2 Auth | 2-step sign-in for the platform | OTP or authenticator for super admin and committee | 🟠 |
| ☐ | 3 User / 27 Notifications | Several devices per user | Keep every device's push token, not only the last one | 🟠 |
| ☐ | 5–6 Society | Clearing a flat's area | `PATCH /api/flats/{id}` treats a missing `areaSqft` as "keep" | 🟡 |
| ☐ | 7 Onboarding / 15 Finance | Excel import | Residents and bank statements from .xlsx (CSV only today) | 🟠 |
| ☐ | 7 Onboarding | Opening dues import | Past dues and ledger balances from the old system, so switching is easy | 🟠 |
| ☐ | 8 Invitations | Sending | By SMS / WhatsApp (needs 37) · a society-wide join QR | 🟠 |
| ☐ | 10 Visitors | Pre-approved guests | Invite code / daily pass from the resident · frequent visitors · check whether partly there | 🟠 |
| ☐ | 13 Complaints | Assignment | Assign to staff or a vendor (`COMPLAINT.RESOLUTION.ASSIGN`) · needs 12 / 20 | 🟡 |
| ☐ | 14 Maintenance | Receipt numbers | Financial-year prefix as a society setting | 🟡 |
| ☐ | 16 Online payments | Partial refunds | Refund part of a payment (whole refunds only today) | 🟡 |
| ☐ | 28 Reporting | Tests | Dashboard and stats merged but never tested | 🟠 |
| ☐ | 31 Platform admin | Support inbox | A society raises a ticket to the platform from the app | 🟡 |
| ☐ | Web (all) | Phone layouts | Staff, parking, online payments, subscription, users, invitations, notices have no phone rules; gate screens first | 🟠 |
| ☐ | Web (all) | Accessibility | Keyboard use, contrast, screen-reader labels | 🟡 |
| ☐ | Web (all) | Languages | Hindi / Marathi (the landing fonts already support Devanagari) — a product decision | 🟡 |

### Growth (landing page)

| | Task | Sub-features | Who | Pri |
|---|---|---|---|---|
| ☐ | Analytics | GA4 + cookie consent banner · events on Start free, WhatsApp, call · needs the Measurement ID | 🧑🤖 | 🟠 |
| ☐ | Callback form | Name, phone, society, flats · stored in the backend · listed for the platform | 🤖 | 🟠 |
| ☐ | Proof | Real screenshots (sample data) · one customer quote with society, city, flats | 🧑 | 🟠 |
| ☐ | Search engines | See **SEO plan** below | 🧑🤖 | 🟠 |
| ☐ | Speed | Initial bundle 731 kB (budget 500) · hero video 3.7 MB on computers | 🤖 | 🟡 |
| ☐ | Hero video | LODHA branding visible on two towers; replace the clip if it matters | 🧑 | 🟡 |

### SEO plan

Deployed 2026-12-05: robots.txt and sitemap.xml served by Caddy from `DOMAIN`, an
X-Robots-Tag noindex header and a noindex meta tag on every app page, per-page titles, descriptions and
canonical links (`AppTitleStrategy`, route `data.seo`), `en-IN`, icons and manifest, `SoftwareApplication`
and `FAQPage` structured data, the Search Console verification file. robots.txt also allows `/sitemap.xml`
(it was blocked at first, so Search Console said "Couldn't fetch"). Still to do: the domain move (then the URLs in `src/index.html`), the
items below that are not ticked, and checking Google's Rich Results Test after deploying.

Checked 2026-12-02 on the live site: social preview tags, page titles and favicon are in place; nothing else.
`robots.txt` and `sitemap.xml` answer with the app's HTML page (the SPA fallback), so search engines get no
rules and no sitemap. Do it **after the move to the own domain**: rankings belong to the address.

| | Task | Detail | Who | Pri |
|---|---|---|---|---|
| ☐ | Own domain first | Rankings built on sahvasa.duckdns.org are lost when the address changes | 🧑 | 🔴 |
| ✅ | Real `robots.txt` | In `public/`: allow the public pages; disallow `/dashboard`, `/invite`, `/login` and the other app routes; `Sitemap:` line | 🤖 | 🔴 |
| ✅ | Real `sitemap.xml` | In `public/`: `/`, `/register-society`, `/privacy`, `/terms`, with the domain | 🤖 | 🔴 |
| ✅ | Landing title and description | e.g. "Sahvasa – Housing Society Management Software in India | Start Free"; ~150-character description naming visitors, maintenance, accounts, AGMs (`src/index.html`) | 🤖 | 🔴 |
| ✅ | Canonical and noindex | `<link rel="canonical">` on public pages; `noindex` on every signed-in page (via `AppTitleStrategy` or an `X-Robots-Tag` header in Caddy) | 🤖 | 🔴 |
| ✅ | Structured data | JSON-LD `SoftwareApplication` (India, price from ₹0, category) and `FAQPage` from the landing FAQ | 🤖 | 🔴 |
| ✅ | Small head fixes | `lang="en-IN"`, Apple touch icon, web manifest | 🤖 | 🟠 |
| ☐ | Pre-render public pages | Build-time prerender of `/`, `/register-society`, `/privacy`, `/terms` (Angular `outputMode`); guard browser-only code (video, theme, Firebase) | 🤖 | 🟠 |
| ☐ | Real 404s | Unknown addresses answer 404 from Caddy instead of the app page with 200 (soft 404s) | 🤖 | 🟠 |
| ☐ | Speed | Preload the hero poster, trim the 731 kB initial bundle (Core Web Vitals count for ranking) | 🤖 | 🟠 |
| ☐ | Search consoles | Google Search Console and Bing Webmaster Tools: verify the domain, submit the sitemap, watch indexing · Google verified for sahvasa.duckdns.org and the sitemap submitted 2026-12-05 (waiting for Google to re-read robots.txt); Bing not yet | 🧑 | 🔴 |
| ☐ | Listings | Google Business Profile (optional); software directories (G2, Capterra India, Indian SaaS lists) | 🧑 | 🟡 |
| ☐ | Content | Pages per city ("Society management software in Pune") and per feature (maintenance billing, visitor management) | 🧑🤖 | 🟡 |

---

## 6. Modules not built yet

Each with the features and sub-features proposed for it; numbers match [MODULES.md](MODULES.md) and the
`app_module` table. In priority order.

### 🔴/🟠 Next

**37 SMS & WhatsApp messaging** (Foundation) — unblocks forgot password and invitations.
| Feature | Sub-features |
|---|---|
| Provider | One SMS/WhatsApp provider behind an interface · templates (DLT registration in India) · delivery status |
| OTP | Send and verify · expiry and retry limits · used by sign-in and forgot password |
| Messages | Visitor approval links · invitation links · dues reminders · per-society on/off and monthly cap |

**18 Facilities & amenities** (Facilities & operations) — top resident request.
| Feature | Sub-features |
|---|---|
| Amenities | Clubhouse, gym, hall, court · capacity · open hours · rules and photos |
| Booking | Slots by the hour or day · approval when required · cancellation window · waitlist |
| Charges | Free or charged · deposit · charge added to the maintenance bill or paid online |
| Calendar | Society calendar of bookings · push reminders |

**33 Parcels & deliveries** (Gate & security) — daily use, builds on visitors.
| Feature | Sub-features |
|---|---|
| Logging | Guard logs a parcel with a photo and courier · push to the flat |
| Collection | Resident collects with a code · who collected and when · reminders for uncollected parcels |
| Instructions | "Leave at gate" / "Send up" per flat · history and CSV |

**34 Polls & surveys** (Community) — small, reuses governance voting.
| Feature | Sub-features |
|---|---|
| Polls | Question with options · one vote per flat or per person · open and close dates · anonymous or named |
| Results | Live or after closing · export · posted to the notice board |

### 🟡 Later

**25 Documents** (Community)
| Feature | Sub-features |
|---|---|
| Library | Folders (bye-laws, minutes, NOCs, receipts) · upload with versions · who can see each folder |
| Requests | NOC request from a resident · committee issues it as a PDF |

**21 Incidents & emergencies** (Gate & security)
| Feature | Sub-features |
|---|---|
| SOS | Panic button for residents · alert to guard and committee · location (flat) |
| Incident log | Guard records incidents with photos · follow-up and closure · emergency contacts list |

**35 Statutory registers** (Society setup) — for Maharashtra co-operative housing societies.
| Feature | Sub-features |
|---|---|
| Members | I-Form member register · J-Register · admission and cessation |
| Shares | Share certificates · transfers · nominations |
| Output | Print-ready registers · history of changes |

**36 Utility metering** (Money)
| Feature | Sub-features |
|---|---|
| Meters | Water and electricity meters per flat · readings by staff or residents with a photo |
| Billing | Rate slabs · consumption charge on the maintenance bill · common-area meters |

**12 Vendors + 20 Work orders** (Facilities & operations) — build together.
| Feature | Sub-features |
|---|---|
| Vendors | Directory · contracts and AMC dates · ratings |
| Work orders | From a complaint or planned · assign to staff or vendor · status and photos · cost posted to finance |

**19 Assets** (Facilities & operations)
| Feature | Sub-features |
|---|---|
| Register | Lifts, pumps, DG sets, CCTV · purchase and warranty · location |
| Service | AMC and service due dates · reminders · service history (links to work orders) |

**9 Residents & membership** (partly built)
| Feature | Sub-features |
|---|---|
| Move-in / move-out | Request and approval · dues clearance before move-out · history per flat |
| Tenancy | Tenant agreements and dates · police verification document · owner contact |

**27 Notifications** (partly built)
| Feature | Sub-features |
|---|---|
| Inbox | In-app list of every notification · read / unread · history |
| Preferences | Per person: which notifications, push or email |

**29 Audit log** (partly built)
| Feature | Sub-features |
|---|---|
| Global log | Who changed what, across modules (`AUDIT_LOG.VIEW`) · filters · CSV |

**32 Integrations** — only if integrations become configurable per society.

**23 Chat** — left out on purpose; WhatsApp groups do this.

### Not a module

- [ ] **Mobile app** (residents and guards) — the planned next phase; gate approvals and push work best in an app.

---

## On hold

- Finance V1.1: financial-year closing, recurring expense templates, cheque lifecycle, petty cash,
  financial reminders, multiple voucher attachments. Later: GST/TDS, FD register, budgets, fixed assets
  (see [finance-upgrades](modules/finance-upgrades.md)).
- Staff: payroll, leave, advances (decided: later).
- Governance: elections (decided: later).

## Done

- 2026-12-06: After registering, the applicant is no longer signed in automatically: a "Your society is
  registered" page with **Sign in** (mobile number filled in), then the dashboard. Email sending switched on
  (Brevo); fixed the SMTP mailer (text + HTML needs multipart); super admin **Send test email** on Billing;
  stale tabs after a deploy (404 for old bundles, one reload); deploy.sh runs one deploy at a time.
- 2026-12-05: Onboarding emails (welcome, received, approved, not approved); SMTP through Brevo set on the
  server. SEO basics deployed (robots.txt, sitemap, noindex on app pages, titles, canonicals, structured
  data, icons); Google Search Console verified.
- 2026-12-02: Postman collection updated (registration needs state and email; folder 19 follows either
  approval mode; new folder 28 Locations & module catalog; cleanup is now 29) and run in full with newman.
  It found a live bug, fixed (uncommitted): the platform's registrations list and a single registration
  answered 500 once a registration had a reviewer (lazy reviewer read after the transaction).
- 2026-12-02: Module catalog (`app_module`, plans linked by `plan_module`, V52); super admin Modules page;
  pricing cards list each plan's modules; sidebar and docs regrouped into 8 categories. Merged locally,
  not pushed.
- 2026-12-01: Instant society sign-up (auto-approve, V51), India's states and main cities (V50), two-step
  register page, login and register redesigned; deployed.
- 2026-11-29: Landing page redesign (Society Navy palette, Mumbai hero video, pricing, FAQ), deployed.
- 2026-11-25: Dashboard counts and Stats graphs (module 28), merged, not tested yet (see 4).
- 2026-11-24: Module categories in the web sidebar and the docs.
