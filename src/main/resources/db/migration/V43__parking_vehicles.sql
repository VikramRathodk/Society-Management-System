-- Parking step PK2: the vehicle registry. Residents register their flat's vehicles; the committee
-- approves them and each approved vehicle gets a sticker number (P-0001, one sequence per society);
-- the guard looks vehicles up by number at the gate.

CREATE TABLE vehicle (
    id                  BIGSERIAL    PRIMARY KEY,
    society_id          BIGINT       NOT NULL REFERENCES society(id),
    flat_id             BIGINT       NOT NULL REFERENCES flat(id),
    -- Normalised: capitals and digits only, e.g. MH12AB1234.
    registration_number VARCHAR(15)  NOT NULL,
    vehicle_type        VARCHAR(10)  NOT NULL,
    make                VARCHAR(40),
    model               VARCHAR(40),
    colour              VARCHAR(30),
    rc_key              VARCHAR(100),
    rc_name             VARCHAR(255),
    rc_type             VARCHAR(100),
    rc_size             INTEGER,
    status              VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    sticker_number      VARCHAR(10),
    -- The flat's allotted slot this vehicle uses, if any.
    slot_id             BIGINT       REFERENCES parking_slot(id),
    approved_by         BIGINT       REFERENCES users(id),
    approved_at         TIMESTAMP,
    rejection_reason    VARCHAR(500),
    rejected_by         BIGINT       REFERENCES users(id),
    rejected_at         TIMESTAMP,
    removed_by          BIGINT       REFERENCES users(id),
    removed_at          TIMESTAMP,
    created_by          BIGINT       NOT NULL REFERENCES users(id),
    created_at          TIMESTAMP    NOT NULL,
    updated_by          BIGINT       REFERENCES users(id),
    updated_at          TIMESTAMP,
    CONSTRAINT vehicle_type_check CHECK (vehicle_type IN ('CAR', 'BIKE', 'OTHER')),
    CONSTRAINT vehicle_status_check CHECK (status IN ('PENDING', 'APPROVED', 'REJECTED', 'REMOVED')),
    CONSTRAINT vehicle_number_check CHECK (registration_number ~ '^[A-Z0-9]{4,15}$'),
    CONSTRAINT vehicle_sticker_check CHECK (status <> 'APPROVED' OR sticker_number IS NOT NULL)
);
-- A number belongs to one live vehicle per society (rejected and removed ones can be registered again).
CREATE UNIQUE INDEX vehicle_number_active ON vehicle (society_id, registration_number) WHERE status IN ('PENDING', 'APPROVED');
CREATE UNIQUE INDEX vehicle_sticker ON vehicle (society_id, sticker_number) WHERE sticker_number IS NOT NULL;
CREATE INDEX vehicle_flat_idx ON vehicle (flat_id);
CREATE INDEX vehicle_slot_idx ON vehicle (slot_id) WHERE slot_id IS NOT NULL;

-- The last sticker number given out in each society.
CREATE TABLE parking_sticker_counter (
    society_id BIGINT  PRIMARY KEY REFERENCES society(id) ON DELETE CASCADE,
    last_value INTEGER NOT NULL
);

INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('PARKING','VEHICLE',NULL,'CREATE','PARKING.VEHICLE.CREATE','Register the flat''s vehicles, change and remove them'),
('PARKING','VEHICLE',NULL,'APPROVE','PARKING.VEHICLE.APPROVE','Approve or reject vehicles and give stickers'),
('PARKING','GATE',NULL,'VIEW','PARKING.GATE.VIEW','Look vehicles up by number at the gate');

-- RESIDENT on their own flat; COMMITTEE approves; GUARD (and so SECRETARY and above) searches.
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PARKING.VEHICLE.CREATE' WHERE r.code = 'RESIDENT';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PARKING.VEHICLE.APPROVE' WHERE r.code = 'COMMITTEE';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code = 'PARKING.GATE.VIEW' WHERE r.code = 'GUARD';
