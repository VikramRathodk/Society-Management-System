-- Online payments (module 16), step OP3: refunds through Razorpay, the society's report, the platform's lists.

-- A refund through the gateway. PAYMENT: a recorded online payment, refunded in full (the maintenance payment
-- is voided; Razorpay takes the society's share back from its linked account). ORDER: money taken for an order
-- that couldn't be recorded (a PROBLEM order), refunded in full. Above the society's approval limit a second
-- person approves first.
CREATE TABLE payment_gateway_refund (
    id                      BIGSERIAL     PRIMARY KEY,
    society_id              BIGINT        NOT NULL REFERENCES society (id),
    online_order_id         BIGINT        NOT NULL REFERENCES maintenance_online_order (id),
    maintenance_payment_id  BIGINT        REFERENCES maintenance_payment (id),
    kind                    VARCHAR(10)   NOT NULL CHECK (kind IN ('PAYMENT', 'ORDER')),
    gateway_payment_id      VARCHAR(40)   NOT NULL,
    -- Rupees: what goes back to the resident.
    amount                  NUMERIC(12,2) NOT NULL CHECK (amount > 0),
    reason                  VARCHAR(500)  NOT NULL,
    status                  VARCHAR(20)   NOT NULL CHECK (status IN ('PENDING_APPROVAL', 'REQUESTED', 'PROCESSED', 'FAILED', 'REJECTED')),
    razorpay_refund_id      VARCHAR(40),
    error                   VARCHAR(500),
    requested_by            BIGINT        NOT NULL REFERENCES users (id),
    requested_at            TIMESTAMPTZ   NOT NULL,
    decided_by              BIGINT        REFERENCES users (id),
    decided_at              TIMESTAMPTZ,
    decision_reason         VARCHAR(500),
    updated_at              TIMESTAMPTZ
);
-- One live refund per gateway payment.
CREATE UNIQUE INDEX payment_gateway_refund_live_uq ON payment_gateway_refund (gateway_payment_id)
    WHERE status IN ('PENDING_APPROVAL', 'REQUESTED', 'PROCESSED');

INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('PAYMENT','ONLINE',NULL,'VIEW','PAYMENT.ONLINE.VIEW','See the society''s online payments: fees, commission, transfers and refunds'),
('PAYMENT','ONLINE',NULL,'EXPORT','PAYMENT.ONLINE.EXPORT','Export the society''s online payments'),
('PAYMENT','REFUND',NULL,'CREATE','PAYMENT.REFUND.CREATE','Refund an online payment through the gateway, and approve such refunds');

-- COMMITTEE sees and exports (SECRETARY and CHAIRMAN inherit); the SECRETARY refunds.
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN ('PAYMENT.ONLINE.VIEW', 'PAYMENT.ONLINE.EXPORT') WHERE r.code = 'COMMITTEE';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PAYMENT.REFUND.CREATE' WHERE r.code = 'SECRETARY';
