-- Staff management (module 11, step ST1): one registry of the society's domestic help and its own staff.
-- Residents add their help and link it to their flat; the committee verifies, rejects and blocks; every
-- person has a 6-digit entry code for the gate (check-in comes in ST2). The V1 table had no workflow and
-- no endpoints, so it is reshaped here rather than recreated.

-- V1 rows (none are created by the app) without a society can't belong anywhere.
DELETE FROM staff_member WHERE society_id IS NULL;

ALTER TABLE staff_member
    ALTER COLUMN society_id SET NOT NULL,
    ALTER COLUMN created_at SET NOT NULL,
    ALTER COLUMN name TYPE VARCHAR(100),
    ADD COLUMN kind             VARCHAR(10)  NOT NULL DEFAULT 'DOMESTIC',
    ADD COLUMN status           VARCHAR(10)  NOT NULL DEFAULT 'PENDING',
    ADD COLUMN rejection_reason VARCHAR(500),
    ADD COLUMN verified_at      TIMESTAMP,
    ADD COLUMN verified_by      BIGINT       REFERENCES users(id),
    ADD COLUMN rejected_at      TIMESTAMP,
    ADD COLUMN rejected_by      BIGINT       REFERENCES users(id),
    ADD COLUMN blocked          BOOLEAN      NOT NULL DEFAULT false,
    ADD COLUMN block_reason     VARCHAR(500),
    ADD COLUMN blocked_at       TIMESTAMP,
    ADD COLUMN blocked_by       BIGINT       REFERENCES users(id),
    ADD COLUMN entry_code       VARCHAR(6),
    ADD COLUMN photo_key        VARCHAR(100),
    ADD COLUMN photo_type       VARCHAR(100),
    ADD COLUMN id_type          VARCHAR(20),
    ADD COLUMN id_last4         VARCHAR(4),
    ADD COLUMN id_proof_key     VARCHAR(100),
    ADD COLUMN id_proof_name    VARCHAR(255),
    ADD COLUMN id_proof_type    VARCHAR(100),
    ADD COLUMN id_proof_size    INTEGER,
    -- Society staff only.
    ADD COLUMN designation      VARCHAR(100),
    ADD COLUMN shift_start      TIME,
    ADD COLUMN shift_end        TIME,
    ADD COLUMN monthly_salary   NUMERIC(12, 2),
    ADD COLUMN joined_on        DATE,
    ADD COLUMN left_on          DATE,
    ADD COLUMN user_id          BIGINT       REFERENCES users(id),
    ADD COLUMN created_by       BIGINT       REFERENCES users(id),
    ADD COLUMN updated_at       TIMESTAMP,
    ADD COLUMN updated_by       BIGINT       REFERENCES users(id);

-- Old rows: the type as written, or OTHER; a phone of their own if they had none.
UPDATE staff_member SET staff_type = 'OTHER'
WHERE staff_type IS NULL OR upper(staff_type) NOT IN (
    'MAID', 'COOK', 'DRIVER', 'NANNY', 'CLEANER', 'GUARD', 'HOUSEKEEPING', 'GARDENER', 'PLUMBER',
    'ELECTRICIAN', 'MANAGER', 'OTHER'
);
UPDATE staff_member SET staff_type = upper(staff_type);
UPDATE staff_member SET kind = CASE WHEN flat_id IS NULL THEN 'SOCIETY' ELSE 'DOMESTIC' END,
                        status = 'VERIFIED', verified_at = created_at;

-- Work links: which flats a person works for. Ending one keeps it as history.
CREATE TABLE staff_flat_link (
    id         BIGSERIAL    PRIMARY KEY,
    staff_id   BIGINT       NOT NULL REFERENCES staff_member(id),
    flat_id    BIGINT       NOT NULL REFERENCES flat(id) ON DELETE CASCADE,
    work       VARCHAR(100),
    -- Comma-separated MON..SUN; empty means not said.
    days       VARCHAR(30)  NOT NULL DEFAULT '',
    time_from  TIME,
    time_to    TIME,
    notify     BOOLEAN      NOT NULL DEFAULT true,
    started_on DATE         NOT NULL,
    ended_on   DATE,
    added_by   BIGINT       NOT NULL REFERENCES users(id),
    added_at   TIMESTAMP    NOT NULL,
    ended_by   BIGINT       REFERENCES users(id)
);
CREATE UNIQUE INDEX staff_flat_link_active ON staff_flat_link (staff_id, flat_id) WHERE ended_on IS NULL;
CREATE INDEX staff_flat_link_flat_idx ON staff_flat_link (flat_id);

-- The V1 flat becomes the person's first link. Nobody recorded who added it, so the first user stands in
-- (the app never created such rows; this only keeps hand-made ones).
INSERT INTO staff_flat_link (staff_id, flat_id, started_on, added_by, added_at)
SELECT s.id, s.flat_id, s.created_at::date, u.id, s.created_at
FROM staff_member s CROSS JOIN LATERAL (SELECT min(id) AS id FROM users) u
WHERE s.flat_id IS NOT NULL AND u.id IS NOT NULL;

-- Random unique codes for old rows.
DO $$
DECLARE
    r RECORD;
    candidate VARCHAR(6);
BEGIN
    FOR r IN SELECT id, society_id FROM staff_member WHERE entry_code IS NULL LOOP
        LOOP
            candidate := lpad((100000 + floor(random() * 900000))::int::text, 6, '0');
            EXIT WHEN NOT EXISTS (SELECT 1 FROM staff_member WHERE society_id = r.society_id AND entry_code = candidate);
        END LOOP;
        UPDATE staff_member SET entry_code = candidate WHERE id = r.id;
    END LOOP;
END $$;

-- Old phones that clash within a society keep only the first one.
UPDATE staff_member s SET phone = NULL
WHERE phone IS NOT NULL AND EXISTS (
    SELECT 1 FROM staff_member o WHERE o.society_id = s.society_id AND o.phone = s.phone AND o.id < s.id
);

ALTER TABLE staff_member
    DROP COLUMN flat_id,
    DROP COLUMN photo_url,
    DROP COLUMN id_proof_url,
    DROP COLUMN is_active,
    ALTER COLUMN staff_type SET NOT NULL,
    ALTER COLUMN staff_type TYPE VARCHAR(20),
    ALTER COLUMN entry_code SET NOT NULL,
    ADD CONSTRAINT staff_member_kind_check CHECK (kind IN ('DOMESTIC', 'SOCIETY')),
    ADD CONSTRAINT staff_member_status_check CHECK (status IN ('PENDING', 'VERIFIED', 'REJECTED')),
    ADD CONSTRAINT staff_member_type_check CHECK (staff_type IN (
        'MAID', 'COOK', 'DRIVER', 'NANNY', 'CLEANER', 'GUARD', 'HOUSEKEEPING', 'GARDENER', 'PLUMBER',
        'ELECTRICIAN', 'MANAGER', 'OTHER'
    )),
    ADD CONSTRAINT staff_member_id_type_check CHECK (
        id_type IS NULL OR id_type IN ('AADHAAR', 'PAN', 'DRIVING_LICENCE', 'VOTER_ID', 'PASSPORT', 'OTHER')
    ),
    ADD CONSTRAINT staff_member_code_check CHECK (entry_code ~ '^[0-9]{6}$');

-- The entry code and the phone number identify a person within their society.
CREATE UNIQUE INDEX staff_member_code ON staff_member (society_id, entry_code);
CREATE UNIQUE INDEX staff_member_phone ON staff_member (society_id, phone) WHERE phone IS NOT NULL;
CREATE INDEX staff_member_society_idx ON staff_member (society_id, status);

-- Every block and unblock, newest last.
CREATE TABLE staff_block_event (
    id       BIGSERIAL    PRIMARY KEY,
    staff_id BIGINT       NOT NULL REFERENCES staff_member(id),
    blocked  BOOLEAN      NOT NULL,
    reason   VARCHAR(500),
    by_user  BIGINT       NOT NULL REFERENCES users(id),
    at       TIMESTAMP    NOT NULL
);
CREATE INDEX staff_block_event_staff_idx ON staff_block_event (staff_id, at);

-- V2 reserved STAFF.MEMBER.CREATE/VIEW/UPDATE/DELETE without giving them to anyone. DELETE stays unused
-- (people are rejected, blocked or unlinked, never deleted).
UPDATE permission SET description = 'Add domestic help to the flat and link a registered person' WHERE code = 'STAFF.MEMBER.CREATE';
UPDATE permission SET description = 'See the flat''s domestic help and their details' WHERE code = 'STAFF.MEMBER.VIEW';
UPDATE permission SET description = 'Change the flat''s work links and the details of help one added' WHERE code = 'STAFF.MEMBER.UPDATE';

INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('STAFF','DIRECTORY',NULL,'VIEW','STAFF.DIRECTORY.VIEW','See the society''s whole staff registry and the verification queue'),
('STAFF','MEMBER',NULL,'VERIFY','STAFF.MEMBER.VERIFY','Verify or reject staff, regenerate entry codes, see ID proofs'),
('STAFF','MEMBER',NULL,'BLOCK','STAFF.MEMBER.BLOCK','Block and unblock staff society-wide'),
('STAFF','SOCIETY',NULL,'MANAGE','STAFF.SOCIETY.MANAGE','Add and edit the society''s own staff, with shift and salary'),
('STAFF','ENTRY',NULL,'VIEW','STAFF.ENTRY.VIEW','Look staff up at the gate and see who is inside'),
('STAFF','ENTRY',NULL,'CREATE','STAFF.ENTRY.CREATE','Check staff in and out at the gate'),
('STAFF','ATTENDANCE',NULL,'EXPORT','STAFF.ATTENDANCE.EXPORT','Export staff entries and attendance');

-- RESIDENT on their own flat (COMMITTEE inherits it for every flat); COMMITTEE runs the registry;
-- SECRETARY (and so ADMIN) manages society staff; GUARD (and SECRETARY, who inherits it) works the gate.
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN (
    'STAFF.MEMBER.VIEW', 'STAFF.MEMBER.CREATE', 'STAFF.MEMBER.UPDATE'
) WHERE r.code = 'RESIDENT';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN (
    'STAFF.DIRECTORY.VIEW', 'STAFF.MEMBER.VERIFY', 'STAFF.MEMBER.BLOCK', 'STAFF.ATTENDANCE.EXPORT'
) WHERE r.code = 'COMMITTEE';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN ('STAFF.SOCIETY.MANAGE') WHERE r.code = 'SECRETARY';

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON p.code IN ('STAFF.ENTRY.VIEW', 'STAFF.ENTRY.CREATE') WHERE r.code = 'GUARD';
