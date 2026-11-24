-- Online payments (module 16), step OP1: each society's Razorpay Route linked account, created
-- automatically from the secretary's form. The bank account number and PAN go to Razorpay and are not
-- kept: only what the society needs to recognise them (last 4 digits, IFSC, masked PAN).
CREATE TABLE payment_linked_account (
    id                   BIGSERIAL    PRIMARY KEY,
    society_id           BIGINT       NOT NULL UNIQUE REFERENCES society (id),
    -- Razorpay's ids, each saved as soon as it comes back, so a setup that failed halfway resumes.
    razorpay_account_id  VARCHAR(40),
    stakeholder_id       VARCHAR(40),
    product_id           VARCHAR(40),
    status               VARCHAR(20)  NOT NULL,
    -- Razorpay's error, or the platform's reason for suspending.
    reason               VARCHAR(500),
    -- What Razorpay still needs, one per line ("settlements.account_number: document_not_valid").
    requirements         TEXT,
    legal_name           VARCHAR(200) NOT NULL,
    business_type        VARCHAR(30)  NOT NULL,
    contact_name         VARCHAR(100) NOT NULL,
    email                VARCHAR(150) NOT NULL,
    phone                VARCHAR(15)  NOT NULL,
    street1              VARCHAR(200) NOT NULL,
    street2              VARCHAR(200),
    city                 VARCHAR(100) NOT NULL,
    state                VARCHAR(100) NOT NULL,
    postal_code          VARCHAR(10)  NOT NULL,
    pan_masked           VARCHAR(10)  NOT NULL,
    bank_last4           VARCHAR(4)   NOT NULL,
    ifsc                 VARCHAR(11)  NOT NULL,
    beneficiary_name     VARCHAR(120) NOT NULL,
    submitted_by         BIGINT       NOT NULL REFERENCES users (id),
    submitted_at         TIMESTAMPTZ  NOT NULL,
    activated_at         TIMESTAMPTZ,
    suspended_by         BIGINT       REFERENCES users (id),
    suspended_at         TIMESTAMPTZ,
    updated_at           TIMESTAMPTZ,
    CONSTRAINT payment_linked_account_status_check CHECK (status IN
        ('SUBMITTED', 'UNDER_REVIEW', 'NEEDS_CLARIFICATION', 'ACTIVATED', 'FAILED', 'SUSPENDED'))
);
CREATE UNIQUE INDEX payment_linked_account_razorpay_uq ON payment_linked_account (razorpay_account_id)
    WHERE razorpay_account_id IS NOT NULL;

-- The platform's cut of each online payment, per plan (0 for every plan at launch).
ALTER TABLE plan ADD COLUMN online_payment_commission_percent NUMERIC(5, 2) NOT NULL DEFAULT 0;
ALTER TABLE plan ADD CONSTRAINT plan_commission_check CHECK (online_payment_commission_percent BETWEEN 0 AND 100);

INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('PAYMENT','ACCOUNT',NULL,'VIEW','PAYMENT.ACCOUNT.VIEW','See whether the society takes online payments and its linked account''s status'),
('PAYMENT','ACCOUNT',NULL,'MANAGE','PAYMENT.ACCOUNT.MANAGE','Enable online payments: submit or correct the society''s linked-account details');

-- COMMITTEE sees it (SECRETARY and CHAIRMAN inherit); the SECRETARY sets it up.
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PAYMENT.ACCOUNT.VIEW' WHERE r.code = 'COMMITTEE';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PAYMENT.ACCOUNT.MANAGE' WHERE r.code = 'SECRETARY';

-- Paid module: Standard gains online payments (Premium has ALL; Free and Basic don't).
UPDATE plan SET modules = modules || ',ONLINE_PAYMENTS'
WHERE code = 'STANDARD' AND modules <> '' AND position('ONLINE_PAYMENTS' IN modules) = 0;
