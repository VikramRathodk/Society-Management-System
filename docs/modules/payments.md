# Online maintenance payments (module 16)

Residents pay their maintenance dues online, by UPI, card or netbanking, from the bill screen. The
platform collects the money through its own Razorpay account. **Razorpay Route** then passes each
payment on to the society's own linked account. The payment lands on the bills straight away, the
receipt comes out at once, and the books are posted automatically.

This plan was written on 2026-11-22 on backend branch `feature/online-payments`. Build steps OP1–OP5
are below. It is a **paid module** (Standard and Premium).

Status: **OP1 done 2026-11-22** (shared Razorpay code, automatic linked accounts, settings, plan module, commission; V47);
**OP2 done 2026-11-22** (residents pay online, recorded once, transfers with retry, books; V48);
**OP3 done 2026-11-22** (gateway refunds, report and CSV, platform lists and retry; V49). Tests for OP2–OP3
written; the OP2 suite passed (174/175, the one fixed), OP3 not run yet.
V46 is used by removing the free trial (see [subscription](subscription.md)).

## Before

Maintenance only takes **offline** payments: CASH, CHEQUE, UPI and BANK_TRANSFER, recorded by the
secretary or the treasurer. The society's UPI id and payee name settings put a QR code on bills, but
someone still has to match each transfer and record it by hand.

Razorpay already exists, but only in `subscription`, for the society paying the **platform's**
invoices. That code already has:
- **Settings:** `RazorpaySettings` holds the key id, key secret, webhook secret and mode.
- **Client:** `HttpRazorpayClient.createOrder` creates orders.
- **Payments:** `OnlinePaymentService` checks the checkout signature and handles the signed
  `payment.captured` / `payment.failed` webhook, recording each payment only once.
- **Tables:** `razorpay_order` and `razorpay_webhook_event`.
- **Endpoint:** the public webhook `/api/webhooks/razorpay`.

## Decisions (product owner, 2026-11-22)

1. **The platform collects and routes the money (Razorpay Route).**
   - Every payment goes through the platform's Razorpay account.
   - Once it is captured, the backend creates a **transfer** of the society's share to the society's
     **linked account** (`acc_…`). Razorpay settles it to the society's bank account on its usual
     schedule.
   - The platform never keeps a society's money beyond that settlement delay.
   - Route must be enabled on the platform's Razorpay account. That is a one-time step with Razorpay.
2. **Linked accounts are set up automatically, with no admin step** (changed 2026-11-22).
   - **The form.** The secretary clicks **Enable online payments** and fills one form:
     - the society's legal name, with business type "society"
     - the society's PAN
     - the registered address, filled in from the society's address
     - a contact person with email and phone
     - the **bank account**: number, IFSC and beneficiary name
   - **The Razorpay calls.** The backend then creates the linked account through Razorpay's Route API,
     in four calls:
     1. `POST /v2/accounts` (`type: route`), which returns the account id (`acc_…`)
     2. `POST /v2/accounts/{id}/stakeholders`
     3. `POST /v2/accounts/{id}/products` (`route`, terms accepted)
     4. `PATCH /v2/accounts/{id}/products/{productId}` with the settlement bank account
   - **Resuming after a failure.** Each id is saved as soon as Razorpay returns it, so a failure halfway
     resumes from that call on the next try. Every society gets its own linked account, and so its own
     money.
   - **Razorpay checks the details.** Razorpay checks the details and the bank account itself, with a
     penny drop. That takes minutes or days. Its `product.route.*` webhooks move the status:
     - SUBMITTED, then UNDER_REVIEW
     - NEEDS_CLARIFICATION, with Razorpay's reasons; the secretary corrects the form and resubmits
     - ACTIVATED
     - or FAILED, when Razorpay refuses a call; the message is kept
   - **What is stored.** The bank account number and the PAN are **sent to Razorpay and not stored**.
     The app keeps the bank's last 4 digits, the IFSC and a masked PAN, for display only.
   - **The platform admin.** No admin step is needed. The platform admin sees every linked account with
     its status, and can **suspend** one (no new online payments) or resume it.
   - **Prerequisite.** Razorpay must enable Route **and the linked-account API** on the platform's
     account, a one-time request to Razorpay. Until then everything is built and tested with a fake
     client. The profile category and subcategory sent to Razorpay are deployment settings: default
     `housing` and `facility_management`, to be confirmed with Razorpay.
   - **Platform invoices are unaffected.** Subscription payments are paid straight to the platform's own
     Razorpay account, with no transfer, the same as today.
3. **Who pays the gateway fee is a society setting** (`onlinePaymentFeeMode`):
   - `SOCIETY_ABSORBS` (the default): the resident pays exactly the dues, and Razorpay's fee plus GST
     comes out of the society's share.
   - `CONVENIENCE_PERCENT` or `CONVENIENCE_FIXED`: the resident pays the dues plus a convenience fee
     (`onlinePaymentConveniencePercent` or `onlinePaymentConvenienceFixed`), shown before paying, and the society gets the dues in full. The
     convenience fee covers the gateway's fee and does not go on any bill.
4. **The resident chooses how much to pay, up to the dues.**
   - **Amount.** The default is the total outstanding. The resident can lower it to any amount of at least
     `onlinePaymentMinimum` (default ₹100, or less if less is owed).
   - **How it is split.** It goes to the bills oldest first, exactly like an offline payment, or to the
     chosen bill first.
   - **No overpaying online.** An amount above what is owed is refused, even when advance payments are on.
     Advances stay offline in V1.
5. **Refunds go back through the gateway.**
   - **Who refunds.** The secretary or treasurer refunds an online payment: the full amount, or part of it.
   - **What happens.** The payment is voided, or reduced, on the bills, and Razorpay refunds the resident
     with `reverse_all`, which pulls the money back from the society's linked account.
   - **Approval.** It uses the existing two-person refund approval when the society has it on.
   - **The fee is not returned.** Razorpay keeps its fee on a refund, so the society absorbs it.
6. **Platform commission: configurable, default 0%** (my suggestion, accepted).
   - **The setting.** The platform admin sets `onlinePaymentCommissionPercent` on each **plan**, so
     Premium can be cheaper. It is 0 for every plan when launched.
   - **How it is taken.** The commission is kept from the transfer and shown on the society's
     online-payments report.
7. **Paid module, in Standard and Premium** (my suggestion, accepted).
   - **Plans.** `ONLINE_PAYMENTS` joins the plan modules; Premium has ALL. In other plans the endpoints
     answer 402 and the web shows only the offline UPI QR code.
   - **While suspended.** Residents can still pay their dues online, and the money still goes to the
     society (added to `app.billing.suspended-allowed`). Refunds and fee settings stop, as with the other
     paid modules.

## Money flow (one payment)

```
Resident pays ₹(dues + convenience fee) ──► platform's Razorpay account (captured)
   Razorpay keeps its fee + GST (from the platform's balance)
   backend, on capture: POST /payments/{id}/transfers  →  society linked account:
      SOCIETY_ABSORBS:  dues − Razorpay fee (GST included) − commission
      CONVENIENCE_*:    dues − commission
   Razorpay settles the transfer to the society's bank (T+2-ish)
```

- **Why the transfer waits for capture.** The transfer is made after capture, not as part of the order,
  so the real fee (`payment.fee`, `payment.tax`) is known. If the transfer fails, the payment is still
  recorded on the bills, and the transfer is retried by a job and shown to the platform admin.

## Books (finance)

The bills are paid with the full **dues** amount.

**On capture** (deposit = new system ledger **"Online collections (gateway)"**, 1130, a clearing asset):
- Debit Online collections, credit Member dues (as now).
- With `SOCIETY_ABSORBS`: debit **Bank charges** (5440, made a system account `BANK_CHARGES`), credit
  Online collections, by the fee (GST included) + commission. With a convenience fee only the commission
  (if any) is booked; the convenience fee itself never reaches the society's books.

**On settlement:** the bank statement line is matched in bank reconciliation, which debits Bank and
credits Online collections. Nothing is automatic in V1.

**On a refund:** debit Member dues, or Advance for a part already applied as credit, and credit Online
collections.

## Who may do what (within one society)

| Action | Who |
|---|---|
| Pay own flat's dues online | Resident (owner or tenant on the flat), with `MAINTENANCE.PAY_ONLINE` |
| See whether online payments are set up and the account's status | Committee and above (`PAYMENT.ACCOUNT.VIEW`) |
| Enable online payments (submit or resubmit the linked-account form) | Secretary and above (`PAYMENT.ACCOUNT.MANAGE`) |
| Fee mode, convenience value, minimum (settings) | Secretary and above |
| See online payments report and transfer status | Committee and above (`PAYMENT.ONLINE.VIEW`, OP3) |
| Refund an online payment | Secretary or treasurer (`PAYMENT.REFUND`), with approval if that setting is on |
| See every linked account, suspend or resume one; set commission per plan; retry transfers | Platform admin |

## Settings (new group "Online payments")

| Key | Type | Default |
|---|---|---|
| `onlinePaymentsEnabled` | BOOLEAN | false (takes effect only once the linked account is ACTIVATED) |
| `onlinePaymentFeeMode` | CHOICE: SOCIETY_ABSORBS, CONVENIENCE_PERCENT, CONVENIENCE_FIXED | SOCIETY_ABSORBS |
| `onlinePaymentConveniencePercent` | TEXT, 0–19.99 (e.g. `1.95`) | 2 |
| `onlinePaymentConvenienceFixed` | INTEGER ₹ (0–1,000) | 10 |
| `onlinePaymentMinimum` | INTEGER ₹ (1–100,000) | 100 |

The offline UPI QR code keeps following the existing maintenance UPI settings.

## Data (planned)

**V47 `payment_linked_account`**:
- `society_id` (unique)
- the Razorpay ids, each saved as soon as it comes back so a half-done setup resumes:
  `razorpay_account_id`, `stakeholder_id`, `product_id`
- `status` (DRAFT | SUBMITTED | UNDER_REVIEW | NEEDS_CLARIFICATION | ACTIVATED | FAILED | SUSPENDED),
  `reason` (Razorpay's requirements or error)
- what the society submitted, minus secrets: legal name, business type, contact name, email, phone,
  address, `pan_masked`, `bank_last4`, `ifsc`, beneficiary name
- `submitted_by`/`submitted_at`, `activated_at`, `suspended_by`/`suspended_at`, `updated_at`
- `plan.online_payment_commission_percent` NUMERIC(5,2) default 0
- the permissions above, and `ONLINE_PAYMENTS` added to Standard

**V48 `maintenance_online_order`**:
- `society_id`, `flat_id`, `bill_id` (optional "pay this first")
- the amounts: `dues_amount`, `convenience_fee` and `amount`, in paise
- Razorpay ids: `order_id` (unique) and `payment_id`
- `status` (CREATED | PAID | FAILED | PROBLEM), `error`, `payment_id_fk` → maintenance_payment
- the actual `gateway_fee`/`gateway_tax`
- `created_by`, `created_at`, `updated_at`

**V48 `payment_transfer`**:
- `online_order_id`, `razorpay_transfer_id`, `amount`, `commission`
- `status` (PENDING | CREATED | PROCESSED | FAILED | REVERSED)
- `attempts`, `error`

**V48 `maintenance_payment`**:
- `method` gains **ONLINE**
- new column `gateway_payment_id` (unique where not null)
- the online-collections and bank-charges ledgers are added to existing charts in a DO block, like V44

**V49 `payment_gateway_refund`**:
- `payment_id`, `amount`, `razorpay_refund_id`, `status` (PENDING_APPROVAL | REQUESTED | PROCESSED |
  FAILED)
- `reason`, `requested_by`, `approved_by`
- or the existing `maintenance_refund` gains these columns; I'll choose in OP3 after reading
  CreditService again

## What OP1 does (as built, V47)

- **Shared Razorpay code.** `common.razorpay` holds the keys, the signature checks, the client and the webhook.
  - **Settings.** `RazorpaySettings` now also has the Route profile (`app.razorpay.route.category` / `subcategory`, default `housing` / `facility_management`).
  - **Client.** `RazorpayClient` adds the four Route calls: `createLinkedAccount`, `updateLinkedAccount`, `createStakeholder`, `requestRouteProduct` and `updateRouteProduct`. They have default bodies, so a fake that only creates orders still compiles. A Razorpay 4xx becomes a `RazorpayApiException` carrying Razorpay's description and field.
  - **Webhook.** `/api/webhooks/razorpay` lives in `RazorpayWebhookController`. `RazorpayWebhookService` checks the signature, handles each event once and keeps it, then offers it to every `RazorpayWebhookHandler`; the first non-null answer wins, otherwise "ignored".
  - **Subscription.** `OnlinePaymentService` is the handler for platform invoices' `payment.*` events, for its own orders only. Behaviour is unchanged, except that an unknown order is now "ignored".
- **Linked accounts.** These are in the `payment` module (`PaymentAccountService`, table `payment_linked_account`).
  - **The form.** POST or PUT `/api/societies/{id}/payment-account` is checked first: PAN, IFSC, a 9–18 digit account number, a 10-digit phone, a 6-digit PIN and the business type.
  - **The calls.** It then runs account (or update, when one exists), stakeholder, product and settlement. Each Razorpay id is saved, with a flush, as it comes back.
  - **When Razorpay refuses.** The status becomes FAILED with Razorpay's reason, and the response is 200 so the form can show it. Sending the form again resumes from the missing step and never creates a second account (`reference_id = society-{id}`).
  - **What comes back.** The response has only masked details: the PAN as `******234C` and the bank's last 4 digits. The Razorpay account id is shown to the platform only.
  - **`accepting`.** It is true when the account is ACTIVATED and `onlinePaymentsEnabled` is on.
- **Razorpay's verdict.** `product.route.*` webhooks are matched by product id, then by account id. Their `activation_status` becomes our status:
  - `activated` → ACTIVATED (`activatedAt` set)
  - `needs_clarification` → NEEDS_CLARIFICATION, with `requirements` such as "settlements.account_number: document_not_valid"
  - `rejected` → FAILED
  - `suspended` → SUSPENDED
  - anything else → UNDER_REVIEW
  - **Pushes.** A change of status pushes `PAYMENT_ACCOUNT_STATUS` to the holders of `PAYMENT.ACCOUNT.MANAGE`. It is sent at once when not in a transaction.
- **Platform.** `GET /api/platform/payment-accounts` lists every account. `POST …/{societyId}/suspend` takes a reason and `/resume` goes back to ACTIVATED (or to review).
  - **While suspended.** The form answers 409, and Razorpay's webhooks are ignored.
- **Plans.** The plan module `ONLINE_PAYMENTS` is gated by permission prefix `PAYMENT`, so outside the plan the answer is 402. Standard gains it.
  - **Commission.** `plan.online_payment_commission_percent` (0–100, default 0) is in the plan request and response.
- **Tests.** `PaymentAccountIntegrationTest` uses a fake Route client. It covers:
  - the four calls and masked details
  - webhooks moving the status
  - correction and resume
  - who may act
  - the 400 for a bad form and the 402 on Basic
  - platform suspend and resume

## What OP2 does (as built, V48)

- **Resident endpoints.** These are under `/api/flats/{flatId}/online-payments`, for anyone with `PAYMENT.ONLINE.CREATE` on the flat (RESIDENT; COMMITTEE inherits it). They answer 402 outside the plan and still work while the subscription is suspended.
  - **`GET options`.** Answers `accepting` and the default quote. `accepting` is false when the society isn't activated or enabled, or when nothing is owed.
  - **`POST quote` `{amount?, billId?}`.** Answers owed, minimum, amount, convenience fee and total.
    - The amount can be up to what is owed, and at least the minimum (or the whole amount when less is owed); otherwise the answer is 400.
    - A percentage convenience fee is rounded to paise.
  - **`POST order`.** Answers 409 when the society isn't accepting payments. It creates a Razorpay order for the total, with notes `kind=MAINTENANCE`, `societyId` and `flatId`.
    - The fee mode and the plan's commission % are frozen on the order.
    - An open order the same person made for the same amounts in the last 30 minutes is reused.
  - **`POST verify`.** Checks the checkout signature, then records the payment. It answers 409 when the money was taken but can't be recorded.
- **Recording.** A payment is recorded once, by whichever comes first: the checkout signature or the `payment.captured` webhook. The order is locked, and the gateway payment id is unique on `maintenance_payment`.
  - **What is recorded.** `PaymentService.record` takes the dues part as method **ONLINE**, recorded by the payer, with `gatewayPaymentId` and `keepExcessAsCredit`. Whatever the bills no longer need, because they were paid another way meanwhile, stays as the flat's credit. A chosen bill that is no longer open is dropped from the payment.
  - **Problems.** A wrong amount, or a second payment for a paid order, makes the order **PROBLEM** with a message saying to refund (OP3).
  - **Elsewhere.** `payment.failed` makes the order FAILED. Offline recording refuses the ONLINE method (400).
- **Transfer.** Recording queues a `payment_transfer` (PENDING).
  - **When it is attempted.** Right after commit, then every minute (`app.payments.transfer-interval`), with waits of 1, 5, 15 and 60 minutes, then 4, 12 and 24 hours. After that it is FAILED and waits for the platform's retry (OP3).
  - **How much.** Absorbing the fee: dues − Razorpay's `fee` (GST included; fetched from `/v1/payments/{id}` if the checkout came back first) − commission. Convenience fee: dues − commission.
  - **The call.** `POST /v1/payments/{id}/transfers` to the society's ACTIVATED account. `transfer.processed` / `transfer.failed` webhooks then make it PROCESSED or FAILED.
- **Books.** `MaintenancePostings` puts ONLINE receipts in the new system ledger **Online collections (gateway)** (1130, under Cash & bank). `GatewayPostings.charges` books what the society bears (Dr **Bank charges**, now system ledger `BANK_CHARGES`; Cr Online collections).
  - **Once, separately.** The charges are booked once per payment, in their own step after the transfer exists (`charges_posted`), so a booking problem never makes a transfer twice.
  - **Existing charts.** These get both ledgers from V48.
- **Pushes.** `MAINTENANCE_ONLINE_PAID` goes to the payer ("₹X received online. Receipt R-…"). The treasurer gets the existing "payment recorded" push.
- **Tests.** `OnlineMaintenancePaymentIntegrationTest` uses a fake gateway. It covers:
  - quotes and fee modes
  - checkout, then webhook: recorded once, order reused
  - a webhook alone, with a frozen commission
  - transfer retry with back-off
  - the flat's credit when the dues were paid meanwhile
  - the PROBLEM on a wrong amount
  - who may pay, the switch-off (409) and Basic (402)
  - ONLINE refused offline
  - the books: Online collections and Bank charges

## What OP3 does (as built, V49)

- **Refunds through Razorpay, always of the whole amount** (`payment_gateway_refund`). Partial refunds are left out: Razorpay would have to refund a part of one payment's credit, which the existing credit refunds don't do per payment.
  - **A recorded ONLINE payment.** `POST /api/societies/{id}/maintenance/payments/{paymentId}/gateway-refund {reason}` needs `PAYMENT.REFUND.CREATE` (SECRETARY). It:
    - voids the maintenance payment, so the bills are owed again;
    - refunds the dues part with `reverse_all` when the transfer was made, so Razorpay takes the society's share back;
    - otherwise cancels the pending transfer, as FAILED "Refunded before it was transferred";
    - undoes the charges booked for the payment (`GATEWAY_CHARGES_REVERSED`), so Online collections returns to 0.
  - **A PROBLEM order.** The money was taken but couldn't be recorded. It is refunded whole, by the society (`POST /api/societies/{id}/online-orders/{orderId}/refund`) or the platform (`POST /api/platform/online-orders/{orderId}/refund`).
  - **Approval.** Above `financeApprovalAbove` (as for other refunds), the refund waits as PENDING_APPROVAL. Someone other than the requester approves (`/api/gateway-refunds/{id}/approve`) or rejects it.
  - **If Razorpay refuses.** Nothing changes, and the answer is 409 with Razorpay's reason.
  - **Limits.** A payment has at most one live refund.
  - **Webhooks.** `refund.processed` → PROCESSED, which pushes `PAYMENT_REFUND_PROCESSED` to the payer and the requester. `refund.failed` → FAILED; the payment stays void for the platform to sort out.
  - **Who carries the fee.** Razorpay keeps its fee on a refunded payment, and the platform bears it (open point: charge it to the society).
- **Report.** `GET /api/societies/{id}/online-payments?from&to` (COMMITTEE: `PAYMENT.ONLINE.VIEW`; default the last 30 days) lists paid and problem orders. Each row has:
  - the flat, the payer and the receipt
  - dues, convenience fee and fee mode
  - Razorpay's fee and the commission
  - the transfer amount and status, and the refund status
  - **Also:** `/export` gives the same rows as CSV (`PAYMENT.ONLINE.EXPORT`), and `GET /api/societies/{id}/gateway-refunds` lists the refunds.
- **Platform.** `GET /api/platform/online-payments/problems` lists PROBLEM orders, and `GET /api/platform/payment-transfers` lists failed and still-retrying transfers. `POST /api/platform/payment-transfers/{id}/retry` puts a FAILED one back to PENDING and tries it at once.
- **Pushes.** `PAYMENT_REFUND_APPROVAL` goes to the other refunders.
- **Tests.** `GatewayRefundIntegrationTest` uses the same fake gateway. It covers:
  - reversal when the transfer was made, cancellation when it wasn't
  - approval above the limit, and a Razorpay refusal changing nothing
  - problem-order refunds by the platform
  - the report, CSV and permissions
  - a transfer given up and then retried by the platform

## Design notes

- **One Razorpay integration, shared.** The Razorpay pieces move from `subscription` to
  `common.razorpay`, so both modules can use them without depending on each other:
  - `RazorpaySettings` and the signature checks
  - `RazorpayClient`, which gains `createTransfer`, `refund` and `fetchPayment`
  - the webhook event store
- **One webhook, routed by order.** `/api/webhooks/razorpay` stays where it is. A
  `RazorpayWebhookDispatcher` hands each event to the `RazorpayOrderHandler` that owns that `order_id`
  (subscription or payment). The orders carry `notes.kind = "PLATFORM_INVOICE" | "MAINTENANCE"`. New
  events handled: `transfer.processed` / `transfer.failed` and `refund.processed` / `refund.failed`.
- **Recorded once, as before.** The checkout signature or `payment.captured`, whichever comes first,
  locks the order, records through `PaymentService.record(method = ONLINE, gatewayPaymentId)`, and
  creates the transfer row in the same transaction. The Razorpay transfer call happens **after
  commit** (a job picks up PENDING transfers, retrying with backoff), so a Razorpay outage never rolls
  back a recorded payment.
- **The dues changed while paying.** If the bills were paid another way in the meantime, so that the
  amount is now more than is owed, the part that no longer fits is kept as the flat's credit, like an
  advance. It is not refused, because the money is already taken. The secretary sees it flagged and
  can refund it through the gateway.
- **Orders are reused.** An open order for the same flat and amount, made in the last 30 minutes, is
  reused, the same as for platform invoices.
- **A fake client in tests.** It answers order, transfer and refund ids. Webhooks are tested with
  bodies signed by the test webhook secret.

## Pushes

| Event | To |
|---|---|
| `MAINTENANCE_ONLINE_PAID` | the payer: "₹X received, receipt R-…" (the existing payment push goes to the treasurer) |
| `PAYMENT_TRANSFER_FAILED` | platform admin (email), and the secretary if not fixed within a day |
| `PAYMENT_REFUND_PROCESSED` | the payer, and the person who requested the refund |
| `PAYMENT_ACCOUNT_STATUS` | secretary, when the linked account is ACTIVATED, NEEDS_CLARIFICATION or FAILED, or is suspended |

## Endpoints (planned)

**Resident**
- `POST /api/flats/{flatId}/online-payments/quote` with `{amount, billId?}` → dues, convenience fee and
  total to pay
- `POST /api/flats/{flatId}/online-payments/order` → `{keyId, orderId, amount, currency, merchantName}`
- `POST /api/flats/{flatId}/online-payments/verify` with `{orderId, paymentId, signature}` → receipt

**Society**
- `GET /api/societies/{id}/payment-account`: the status, the masked details and Razorpay's
  requirements
- `POST /api/societies/{id}/payment-account` with the form: creates or resumes the linked account.
  `PUT` is the same form, to resubmit after NEEDS_CLARIFICATION or FAILED, and updates the bank account
  on Razorpay too
- `GET /api/societies/{id}/online-payments?from&to`: payments with fee, commission, transfer status and
  CSV
- `POST /api/maintenance/payments/{id}/gateway-refund` with `{amount, reason}`, then approve or reject
  through the existing refund approval

**Platform admin**
- `GET /api/platform/payment-accounts`: every society's linked account and status
- `POST /api/platform/payment-accounts/{societyId}/suspend` and `/resume`, with a reason
- `POST /api/platform/payment-transfers/{id}/retry`, and `GET` for failed or stuck transfers
- `PUT /api/platform/plans/{id}`: gains the commission %

**Webhook:** `/api/webhooks/razorpay`, the same endpoint, now routed.

## Module dependencies

- **New module `payment`.** It depends on `maintenance` (recording, refunds), `finance` (postings, via
  events as now), `subscription` (the plan gate and commission), `society` and `common`.
- **`common.razorpay`.** It depends on nothing; `subscription` and `payment` both use it.
- **ModuleDependencyTest.** It gains the `payment` rules. `maintenance` must **not** depend on
  `payment`: maintenance only knows the `ONLINE` method and the `gatewayPaymentId` field.

## Build steps

| Step | What | Branch |
|---|---|---|
| **OP1** ✅ | Move Razorpay into `common.razorpay` and route the webhook by order, with no change in behaviour; the subscription tests must still pass. Automatic linked accounts (V47): the society form, the four Route API calls with resume, the `product.route.*` webhooks, the status push, the platform admin list with suspend and resume, settings group, `ONLINE_PAYMENTS` plan module, commission % on plans. | backend `feature/online-payments` |
| **OP2** ✅ | Resident quote, order, verify and webhook capture (V48), `ONLINE` method, oldest-first allocation, convenience fee or the society absorbing the fee, the post-commit transfer job with retry, the transfer webhooks, ledgers and postings, pushes. Integration tests with the fake client, including a duplicate webhook, signature first and then the webhook, and a dues change while paying. | backend |
| **OP3** ✅ | Gateway refunds, full or partial (V49), with approval, `reverse_all`, the refund webhooks and postings. Online payments report and CSV, and the platform admin's failed-transfer list with retry. Docs. | backend |
| **OP4** | Web: **Pay online** on the dues and bill screens (amount, fee preview, Razorpay Checkout, the receipt after); the secretary's "Online payments" settings and the enable form with status and resubmit; the online payments report; refund from a payment; the platform admin's linked accounts (suspend, resume) and failed transfers; plan commission field; push routes. | web `feature/online-payments` |
| **OP5** | Postman folder 27 "Online payments" (setup, quote, the 409 when the account is not ACTIVE, the 402 on a plan without the module, a signed webhook capture with the test secret, refund request). Cleanup moves to 28. Full newman run, full Gradle suite. | backend |

## Open points (to check while building, not product decisions)

- **Route on the platform account.** Route has to be enabled on the platform's Razorpay account, and
  linked accounts in **test mode** need test KYC. This is to be confirmed with Razorpay before OP2 is
  tested end to end with real test keys; the fake client covers it until then.
- **GST on the commission.** If the commission is ever set above 0, the platform must charge GST on it.
  That belongs in the platform's own invoicing and is out of scope for V1.
