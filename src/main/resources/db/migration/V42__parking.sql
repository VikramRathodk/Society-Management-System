-- Parking management (module 17, step PK1): the society's slots, allotment to flats with history,
-- requests in a first-come waitlist per vehicle type, and surrender. Parking is a paid module
-- (Standard and Premium). The V1 table had no workflow and no endpoints, so it is reshaped here.

-- V1 rows (none are created by the app) without a society can't belong anywhere.
DELETE FROM parking_slot WHERE society_id IS NULL;

ALTER TABLE parking_slot
    ALTER COLUMN society_id SET NOT NULL,
    ALTER COLUMN created_at SET NOT NULL,
    ADD COLUMN area           VARCHAR(60),
    ADD COLUMN covered        BOOLEAN       NOT NULL DEFAULT false,
    -- RESIDENT slots are allotted to flats; VISITOR slots are lent to visitors at the gate.
    ADD COLUMN purpose        VARCHAR(10)   NOT NULL DEFAULT 'RESIDENT',
    -- Null: the society's default for the vehicle type (step PK3).
    ADD COLUMN monthly_charge NUMERIC(10, 2),
    ADD COLUMN active         BOOLEAN       NOT NULL DEFAULT true,
    ADD COLUMN created_by     BIGINT        REFERENCES users(id),
    ADD COLUMN updated_at     TIMESTAMP,
    ADD COLUMN updated_by     BIGINT        REFERENCES users(id);

UPDATE parking_slot SET vehicle_type = CASE
    WHEN upper(vehicle_type) IN ('CAR', 'FOUR_WHEELER', '4W') THEN 'CAR'
    WHEN upper(vehicle_type) IN ('BIKE', 'TWO_WHEELER', '2W', 'SCOOTER', 'MOTORCYCLE') THEN 'BIKE'
    WHEN vehicle_type IS NULL THEN 'CAR'
    ELSE 'OTHER'
END;

-- Who has had a slot and when. The current allotment has no end date; at most one per slot.
CREATE TABLE parking_allotment (
    id          BIGSERIAL    PRIMARY KEY,
    slot_id     BIGINT       NOT NULL REFERENCES parking_slot(id),
    flat_id     BIGINT       NOT NULL REFERENCES flat(id),
    from_date   DATE         NOT NULL,
    to_date     DATE,
    note        VARCHAR(500),
    -- Null only for allotments carried over from V1.
    allotted_by BIGINT       REFERENCES users(id),
    allotted_at TIMESTAMP    NOT NULL,
    released_by BIGINT       REFERENCES users(id),
    released_at TIMESTAMP,
    -- The flat gave it up itself.
    surrendered BOOLEAN      NOT NULL DEFAULT false,
    CONSTRAINT parking_allotment_dates_check CHECK (to_date IS NULL OR to_date >= from_date)
);
CREATE UNIQUE INDEX parking_allotment_current ON parking_allotment (slot_id) WHERE to_date IS NULL;
CREATE INDEX parking_allotment_flat_idx ON parking_allotment (flat_id);

-- A V1 slot's flat becomes its current allotment.
INSERT INTO parking_allotment (slot_id, flat_id, from_date, allotted_at, note)
SELECT id, flat_id, created_at::date, created_at, 'Carried over from the earlier slot register'
FROM parking_slot WHERE flat_id IS NOT NULL;

ALTER TABLE parking_slot
    DROP COLUMN flat_id,
    ALTER COLUMN vehicle_type SET NOT NULL,
    ALTER COLUMN vehicle_type SET DEFAULT 'CAR',
    ADD CONSTRAINT parking_slot_type_check CHECK (vehicle_type IN ('CAR', 'BIKE', 'OTHER')),
    ADD CONSTRAINT parking_slot_purpose_check CHECK (purpose IN ('RESIDENT', 'VISITOR')),
    ADD CONSTRAINT parking_slot_charge_check CHECK (monthly_charge IS NULL OR monthly_charge >= 0);
CREATE INDEX parking_slot_society_idx ON parking_slot (society_id, purpose, vehicle_type);

-- A flat asking for a slot. WAITING requests form a first-come queue per vehicle type.
CREATE TABLE parking_request (
    id                BIGSERIAL    PRIMARY KEY,
    society_id        BIGINT       NOT NULL REFERENCES society(id),
    flat_id           BIGINT       NOT NULL REFERENCES flat(id),
    vehicle_type      VARCHAR(10)  NOT NULL,
    covered_preferred BOOLEAN      NOT NULL DEFAULT false,
    note              VARCHAR(500),
    status            VARCHAR(10)  NOT NULL DEFAULT 'WAITING',
    requested_at      TIMESTAMP    NOT NULL,
    requested_by      BIGINT       NOT NULL REFERENCES users(id),
    decided_at        TIMESTAMP,
    decided_by        BIGINT       REFERENCES users(id),
    -- Why it was rejected, or why earlier requests were skipped when it was allotted.
    reason            VARCHAR(500),
    allotment_id      BIGINT       REFERENCES parking_allotment(id),
    CONSTRAINT parking_request_type_check CHECK (vehicle_type IN ('CAR', 'BIKE', 'OTHER')),
    CONSTRAINT parking_request_status_check CHECK (status IN ('WAITING', 'ALLOTTED', 'REJECTED', 'WITHDRAWN'))
);
CREATE INDEX parking_request_queue_idx ON parking_request (society_id, vehicle_type, requested_at) WHERE status = 'WAITING';
CREATE INDEX parking_request_flat_idx ON parking_request (flat_id);

-- V2 reserved PARKING.SLOT.* codes nobody used; parking's own codes replace them (VIEW stays).
DELETE FROM permission WHERE code IN ('PARKING.SLOT.CREATE', 'PARKING.SLOT.UPDATE', 'PARKING.SLOT.DELETE', 'PARKING.SLOT.ASSIGN');
UPDATE permission SET description = 'See the flat''s parking: slots, requests and their place in the waitlist'
WHERE code = 'PARKING.SLOT.VIEW';

INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('PARKING','REQUEST',NULL,'CREATE','PARKING.REQUEST.CREATE','Ask for a parking slot for the flat, withdraw the request, give a slot up'),
('PARKING','SLOT',NULL,'MANAGE','PARKING.SLOT.MANAGE','Add and change slots, allot and release them, work the waitlist'),
('PARKING','ADMIN',NULL,'VIEW','PARKING.ADMIN.VIEW','See every slot, allotment and request of the society'),
('PARKING','ADMIN',NULL,'EXPORT','PARKING.ADMIN.EXPORT','Export the society''s parking records');

-- RESIDENT on their own flat (COMMITTEE inherits it for every flat); COMMITTEE runs parking.
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN ('PARKING.SLOT.VIEW', 'PARKING.REQUEST.CREATE')
WHERE r.code = 'RESIDENT';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN (
    'PARKING.SLOT.MANAGE', 'PARKING.ADMIN.VIEW', 'PARKING.ADMIN.EXPORT'
) WHERE r.code = 'COMMITTEE';

-- Paid module: Standard gains parking (Premium has ALL; Free and Basic don't).
UPDATE plan SET modules = modules || ',PARKING'
WHERE code = 'STANDARD' AND modules <> '' AND position('PARKING' IN modules) = 0;
