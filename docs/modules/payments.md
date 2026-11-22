# Online maintenance payments (module 16)

Residents pay their maintenance dues online, by UPI, card or netbanking, from the bill screen. The
platform collects the money through its own Razorpay account. **Razorpay Route** then passes each
payment on to the society's own linked account. The payment lands on the bills straight away, the
receipt comes out at once, and the books are posted automatically.

This plan was written on 2026-11-22 on backend branch `feature/online-payments`. Build steps OP1–OP5
are below. It is a **paid module** (Standard and Premium).

Status: **planned**. Nothing is built yet.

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
2. **Linked accounts: the society asks, the platform admin sets it up** (my suggestion, accepted).
   - **The society asks.** The secretary submits an "Enable online payments" request from the society
     settings: legal name, contact person, email and phone, PAN and business type.
   - **No bank details are stored.** The app never stores bank account numbers. Razorpay collects them,
     and the KYC, on its own onboarding form.
   - **The platform admin finishes the setup.** They create the linked account in the Razorpay dashboard,
     paste the `acc_…` id into the platform admin screen, and switch it to **ACTIVE** once Razorpay
     activates it.
   - **What the society sees.** The status (REQUESTED → IN_REVIEW → ACTIVE, or REJECTED with a reason) and
     the bank's last 4 digits, which the admin types in so the society can confirm the account.
   - **Suspending.** The admin can suspend a linked account, which stops new online payments.
3. **Who pays the gateway fee is a society setting** (`onlinePaymentFeeMode`):
   - `SOCIETY_ABSORBS` (the default): the resident pays exactly the dues, and Razorpay's fee plus GST
     comes out of the society's share.
   - `CONVENIENCE_PERCENT` or `CONVENIENCE_FIXED`: the resident pays the dues plus a convenience fee
     (`onlinePaymentConvenienceValue`), shown before paying, and the society gets the dues in full. The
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
      SOCIETY_ABSORBS:  dues − Razorpay fee − GST − commission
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
  Online collections, by fee + GST + commission.

**On settlement:** the bank statement line is matched in bank reconciliation, which debits Bank and
credits Online collections. Nothing is automatic in V1.

**On a refund:** debit Member dues, or Advance for a part already applied as credit, and credit Online
collections.

## Who may do what (within one society)

| Action | Who |
|---|---|
| Pay own flat's dues online | Resident (owner or tenant on the flat), with `MAINTENANCE.PAY_ONLINE` |
| Request linked-account setup, see status | Secretary and above (`PAYMENT.SETUP`) |
| Fee mode, convenience value, minimum (settings) | Secretary and above |
| See online payments report and transfer status | Committee and above (`PAYMENT.VIEW`) |
| Refund an online payment | Secretary or treasurer (`PAYMENT.REFUND`), with approval if that setting is on |
| Create, edit and suspend linked accounts; set commission per plan; retry transfers | Platform admin |

## Settings (new group "Online payments")

| Key | Type | Default |
|---|---|---|
| `onlinePaymentsEnabled` | BOOLEAN | false (can be switched on only once the linked account is ACTIVE) |
| `onlinePaymentFeeMode` | ENUM: SOCIETY_ABSORBS, CONVENIENCE_PERCENT, CONVENIENCE_FIXED | SOCIETY_ABSORBS |
| `onlinePaymentConvenienceValue` | DECIMAL (% or ₹) | 2.0 |
| `onlinePaymentMinimum` | DECIMAL ₹ | 100 |
| `onlinePaymentShowUpiQr` | BOOLEAN | true (also keep the offline QR code on bills) |

## Data (planned)

**V46 `payment_linked_account`**:
- `society_id` (unique), `razorpay_account_id` (nullable until set up), `status` (REQUESTED |
  IN_REVIEW | ACTIVE | SUSPENDED | REJECTED), `reason`
- what the society submitted: legal name, contact, email, phone, PAN, business type
- `bank_last4`, `requested_by`/`requested_at`, `activated_at`, `updated_at`
- `plan.online_payment_commission_percent` NUMERIC(5,2) default 0
- the permissions above, and `ONLINE_PAYMENTS` added to Standard

**V47 `maintenance_online_order`**:
- `society_id`, `flat_id`, `bill_id` (optional "pay this first")
- the amounts: `dues_amount`, `convenience_fee` and `amount`, in paise
- Razorpay ids: `order_id` (unique) and `payment_id`
- `status` (CREATED | PAID | FAILED | PROBLEM), `error`, `payment_id_fk` → maintenance_payment
- the actual `gateway_fee`/`gateway_tax`
- `created_by`, `created_at`, `updated_at`

**V47 `payment_transfer`**:
- `online_order_id`, `razorpay_transfer_id`, `amount`, `commission`
- `status` (PENDING | CREATED | PROCESSED | FAILED | REVERSED)
- `attempts`, `error`

**V47 `maintenance_payment`**:
- `method` gains **ONLINE**
- new column `gateway_payment_id` (unique where not null)
- the online-collections and bank-charges ledgers are added to existing charts in a DO block, like V44

**V48 `payment_gateway_refund`**:
- `payment_id`, `amount`, `razorpay_refund_id`, `status` (PENDING_APPROVAL | REQUESTED | PROCESSED |
  FAILED)
- `reason`, `requested_by`, `approved_by`
- or the existing `maintenance_refund` gains these columns; I'll choose in OP3 after reading
  CreditService again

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
| `PAYMENT_ACCOUNT_STATUS` | secretary, when the linked account becomes ACTIVE or REJECTED |

## Endpoints (planned)

**Resident**
- `POST /api/flats/{flatId}/online-payments/quote` with `{amount, billId?}` → dues, convenience fee and
  total to pay
- `POST /api/flats/{flatId}/online-payments/order` → `{keyId, orderId, amount, currency, merchantName}`
- `POST /api/flats/{flatId}/online-payments/verify` with `{orderId, paymentId, signature}` → receipt

**Society**
- `GET` / `POST /api/societies/{id}/payment-account`: the status, and the request to enable online
  payments
- `GET /api/societies/{id}/online-payments?from&to`: payments with fee, commission, transfer status and
  CSV
- `POST /api/maintenance/payments/{id}/gateway-refund` with `{amount, reason}`, then approve or reject
  through the existing refund approval

**Platform admin**
- `GET /api/platform/payment-accounts` and `PUT /api/platform/payment-accounts/{societyId}`: the
  `acc_` id, last 4 digits, status and reason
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
| **OP1** | Move Razorpay into `common.razorpay` and route the webhook by order, with no change in behaviour; the subscription tests must still pass. Linked accounts (V46): the society request, the platform admin screen and endpoints, the status push, settings group, `ONLINE_PAYMENTS` plan module, commission % on plans. | backend `feature/online-payments` |
| **OP2** | Resident quote, order, verify and webhook capture (V47), `ONLINE` method, oldest-first allocation, convenience fee or the society absorbing the fee, the post-commit transfer job with retry, the transfer webhooks, ledgers and postings, pushes. Integration tests with the fake client, including a duplicate webhook, signature first and then the webhook, and a dues change while paying. | backend |
| **OP3** | Gateway refunds, full or partial (V48), with approval, `reverse_all`, the refund webhooks and postings. Online payments report and CSV, and the platform admin's failed-transfer list with retry. Docs. | backend |
| **OP4** | Web: **Pay online** on the dues and bill screens (amount, fee preview, Razorpay Checkout, the receipt after); the secretary's "Online payments" settings and request card with status; the online payments report; refund from a payment; platform admin linked accounts and failed transfers; plan commission field; push routes. | web `feature/online-payments` |
| **OP5** | Postman folder 27 "Online payments" (setup, quote, the 409 when the account is not ACTIVE, the 402 on a plan without the module, a signed webhook capture with the test secret, refund request). Cleanup moves to 28. Full newman run, full Gradle suite. | backend |

## Open points (to check while building, not product decisions)

- **Route on the platform account.** Route has to be enabled on the platform's Razorpay account, and
  linked accounts in **test mode** need test KYC. This is to be confirmed with Razorpay before OP2 is
  tested end to end with real test keys; the fake client covers it until then.
- **GST on the commission.** If the commission is ever set above 0, the platform must charge GST on it.
  That belongs in the platform's own invoicing and is out of scope for V1.
