-- Online payments (module 16), step OP2: residents pay their maintenance through Razorpay; the payment is
-- recorded on the bills at once and the society's share is transferred to its Route linked account.

-- A Razorpay order for part or all of a flat's dues. Amounts in rupees for the dues and the convenience fee
-- (what the resident saw), the order itself in paise. The fee mode and the commission are frozen when the
-- order is made.
CREATE TABLE maintenance_online_order (
    id                      BIGSERIAL     PRIMARY KEY,
    society_id              BIGINT        NOT NULL REFERENCES society (id),
    flat_id                 BIGINT        NOT NULL REFERENCES flat (id),
    bill_id                 BIGINT        REFERENCES maintenance_bill (id),
    dues_amount             NUMERIC(12,2) NOT NULL CHECK (dues_amount > 0),
    convenience_fee         NUMERIC(12,2) NOT NULL DEFAULT 0 CHECK (convenience_fee >= 0),
    amount                  BIGINT        NOT NULL CHECK (amount > 0),
    fee_mode                VARCHAR(20)   NOT NULL,
    commission_percent      NUMERIC(5,2)  NOT NULL DEFAULT 0,
    order_id                VARCHAR(40)   NOT NULL UNIQUE,
    payment_id              VARCHAR(40),
    status                  VARCHAR(10)   NOT NULL CHECK (status IN ('CREATED', 'PAID', 'FAILED', 'PROBLEM')),
    error                   VARCHAR(500),
    maintenance_payment_id  BIGINT        REFERENCES maintenance_payment (id),
    -- Razorpay's fee (its GST included) and that GST, in paise, once known.
    gateway_fee             BIGINT,
    gateway_tax             BIGINT,
    created_by              BIGINT        NOT NULL REFERENCES users (id),
    created_at              TIMESTAMPTZ   NOT NULL,
    updated_at              TIMESTAMPTZ
);
CREATE INDEX maintenance_online_order_flat_idx ON maintenance_online_order (flat_id, status);

-- The society's share of a paid order, moved to its linked account after the payment is recorded (by a job,
-- retried with a back-off, so a Razorpay outage never undoes a recorded payment). Paise.
CREATE TABLE payment_transfer (
    id                    BIGSERIAL    PRIMARY KEY,
    online_order_id       BIGINT       NOT NULL UNIQUE REFERENCES maintenance_online_order (id),
    society_id            BIGINT       NOT NULL REFERENCES society (id),
    gateway_payment_id    VARCHAR(40)  NOT NULL,
    -- Worked out when made: the society's share, the platform's commission, and what the society bears
    -- (Razorpay's fee when it absorbs it, plus the commission).
    amount                BIGINT,
    commission            BIGINT,
    charges               BIGINT,
    razorpay_transfer_id  VARCHAR(40),
    status                VARCHAR(10)  NOT NULL CHECK (status IN ('PENDING', 'CREATED', 'PROCESSED', 'FAILED')),
    -- The charges are booked (Bank charges out of Online collections) in their own step, after the transfer
    -- is made, so a booking problem never makes a transfer twice.
    charges_posted        BOOLEAN      NOT NULL DEFAULT false,
    attempts              INTEGER      NOT NULL DEFAULT 0,
    next_attempt_at       TIMESTAMPTZ  NOT NULL,
    error                 VARCHAR(500),
    created_at            TIMESTAMPTZ  NOT NULL,
    updated_at            TIMESTAMPTZ
);
CREATE INDEX payment_transfer_due_idx ON payment_transfer (status, next_attempt_at);

-- Maintenance payments: the ONLINE method, and the gateway's payment id (one payment per gateway payment).
ALTER TABLE maintenance_payment DROP CONSTRAINT maintenance_payment_method_check;
ALTER TABLE maintenance_payment ADD CONSTRAINT maintenance_payment_method_check
    CHECK (method IN ('CASH', 'CHEQUE', 'UPI', 'BANK_TRANSFER', 'ONLINE'));
ALTER TABLE maintenance_payment ADD COLUMN gateway_payment_id VARCHAR(40);
CREATE UNIQUE INDEX maintenance_payment_gateway_uq ON maintenance_payment (gateway_payment_id)
    WHERE gateway_payment_id IS NOT NULL;

-- A resident pays their own flat's dues online (COMMITTEE inherits it society-wide).
INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('PAYMENT','ONLINE',NULL,'CREATE','PAYMENT.ONLINE.CREATE','Pay the flat''s maintenance dues online');
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PAYMENT.ONLINE.CREATE' WHERE r.code = 'RESIDENT';

-- The books: Online collections (a cash & bank ledger the gateway's money waits in until it is settled to
-- the bank) and Bank charges (now a system ledger: gateway fees and commission), for charts that exist.
DO $$
DECLARE
    acct   RECORD;
    s      RECORD;
    parent BIGINT;
    wanted_code VARCHAR(20);
BEGIN
    FOR acct IN SELECT * FROM (VALUES
        ('ONLINE_COLLECTIONS', 'Online collections (gateway)', '1130', 'ASSET', 'CASH_AND_BANK', '1100'),
        ('BANK_CHARGES', 'Bank charges', '5440', 'EXPENSE', NULL, '5400')
    ) AS t(system_key, name, code, type, parent_key, parent_code) LOOP
        FOR s IN SELECT DISTINCT society_id FROM finance_account LOOP
            CONTINUE WHEN EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND system_key = acct.system_key);
            IF EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND lower(name) = lower(acct.name)
                       AND NOT is_group AND type = acct.type AND system_key IS NULL) THEN
                UPDATE finance_account SET system_key = acct.system_key, active = true
                WHERE id = (SELECT min(id) FROM finance_account WHERE society_id = s.society_id AND lower(name) = lower(acct.name)
                            AND NOT is_group AND type = acct.type AND system_key IS NULL);
                CONTINUE;
            END IF;
            parent := NULL;
            IF acct.parent_key IS NOT NULL THEN
                SELECT id INTO parent FROM finance_account WHERE society_id = s.society_id AND system_key = acct.parent_key;
            END IF;
            IF parent IS NULL THEN
                SELECT id INTO parent FROM finance_account
                WHERE society_id = s.society_id AND code = acct.parent_code AND is_group AND type = acct.type;
            END IF;
            IF parent IS NULL THEN
                SELECT id INTO parent FROM finance_account WHERE society_id = s.society_id AND type = acct.type AND parent_id IS NULL;
            END IF;
            wanted_code := acct.code;
            IF EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND code = wanted_code) THEN
                wanted_code := acct.code || '-G';
            END IF;
            INSERT INTO finance_account (society_id, code, name, type, parent_id, is_group, system_key, created_at)
            VALUES (
                s.society_id, wanted_code,
                CASE WHEN EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND lower(name) = lower(acct.name))
                     THEN acct.name || ' (online)' ELSE acct.name END,
                acct.type, parent, false, acct.system_key, now()
            );
        END LOOP;
    END LOOP;
END $$;
