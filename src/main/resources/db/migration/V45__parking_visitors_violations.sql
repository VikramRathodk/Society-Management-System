-- Parking step PK4: visitor parking at the gate (a VISITOR slot lent to a visitor until they leave, an
-- overstay push and an optional per-hour charge) and wrong-parking reports the committee decides.

-- The visitor's vehicle, noted when logged (in the visitor module; parking reads it).
ALTER TABLE visitor_entry ADD COLUMN vehicle_number VARCHAR(15);

-- A visitor in a visitor slot, from when the guard parked them until the slot was freed.
CREATE TABLE visitor_parking (
    id                   BIGSERIAL   PRIMARY KEY,
    society_id           BIGINT      NOT NULL REFERENCES society(id),
    slot_id              BIGINT      NOT NULL REFERENCES parking_slot(id),
    visitor_entry_id     BIGINT      NOT NULL REFERENCES visitor_entry(id) ON DELETE CASCADE,
    -- The flat they came to; any overstay charge goes on its bill.
    flat_id              BIGINT      NOT NULL REFERENCES flat(id),
    vehicle_number       VARCHAR(15),
    from_at              TIMESTAMP   NOT NULL,
    to_at                TIMESTAMP,
    assigned_by          BIGINT      NOT NULL REFERENCES users(id),
    -- Null when the visitor's exit freed it.
    freed_by             BIGINT      REFERENCES users(id),
    overstay_notified_at TIMESTAMP,
    flat_charge_id       BIGINT      REFERENCES maintenance_flat_charge(id),
    CONSTRAINT visitor_parking_dates_check CHECK (to_at IS NULL OR to_at >= from_at)
);
-- A slot holds one visitor, and a visitor one slot, at a time.
CREATE UNIQUE INDEX visitor_parking_slot_open ON visitor_parking (slot_id) WHERE to_at IS NULL;
CREATE UNIQUE INDEX visitor_parking_visitor_open ON visitor_parking (visitor_entry_id) WHERE to_at IS NULL;
CREATE INDEX visitor_parking_open_idx ON visitor_parking (society_id) WHERE to_at IS NULL;

-- A wrong-parking report. A registered vehicle's flat is matched from the number.
CREATE TABLE parking_violation (
    id               BIGSERIAL     PRIMARY KEY,
    society_id       BIGINT        NOT NULL REFERENCES society(id),
    reported_by      BIGINT        NOT NULL REFERENCES users(id),
    reported_at      TIMESTAMP     NOT NULL,
    vehicle_number   VARCHAR(15)   NOT NULL,
    vehicle_id       BIGINT        REFERENCES vehicle(id),
    flat_id          BIGINT        REFERENCES flat(id),
    slot_id          BIGINT        REFERENCES parking_slot(id),
    place            VARCHAR(100),
    kind             VARCHAR(20)   NOT NULL,
    note             VARCHAR(500),
    photo_key        VARCHAR(100),
    photo_type       VARCHAR(100),
    -- The matched flat's one explanation.
    reply            VARCHAR(1000),
    replied_by       BIGINT        REFERENCES users(id),
    replied_at       TIMESTAMP,
    status           VARCHAR(10)   NOT NULL DEFAULT 'OPEN',
    fine_amount      NUMERIC(10, 2),
    decision_note    VARCHAR(500),
    decided_by       BIGINT        REFERENCES users(id),
    decided_at       TIMESTAMP,
    flat_charge_id   BIGINT        REFERENCES maintenance_flat_charge(id),
    CONSTRAINT parking_violation_kind_check CHECK (kind IN ('WRONG_SLOT', 'NO_PARKING_ZONE', 'DOUBLE_PARKING', 'UNREGISTERED', 'OTHER')),
    CONSTRAINT parking_violation_status_check CHECK (status IN ('OPEN', 'DISMISSED', 'WARNED', 'FINED')),
    CONSTRAINT parking_violation_fine_check CHECK ((status = 'FINED') = (fine_amount IS NOT NULL))
);
CREATE INDEX parking_violation_society_idx ON parking_violation (society_id, status, reported_at);
CREATE INDEX parking_violation_flat_idx ON parking_violation (flat_id, reported_at) WHERE flat_id IS NOT NULL;

INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('PARKING','VISITOR',NULL,'UPDATE','PARKING.VISITOR.UPDATE','Park visitors in visitor slots and free the slots'),
('PARKING','VIOLATION',NULL,'CREATE','PARKING.VIOLATION.CREATE','Report a wrongly parked vehicle'),
('PARKING','VIOLATION',NULL,'DECIDE','PARKING.VIOLATION.DECIDE','Dismiss, warn or fine wrong-parking reports');

-- Residents report and reply for their flat; GUARD (and so SECRETARY and above) parks visitors and
-- reports; COMMITTEE decides (and reports, inheriting RESIDENT).
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PARKING.VIOLATION.CREATE' WHERE r.code IN ('RESIDENT', 'GUARD');

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PARKING.VISITOR.UPDATE' WHERE r.code = 'GUARD';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PARKING.VIOLATION.DECIDE' WHERE r.code = 'COMMITTEE';
