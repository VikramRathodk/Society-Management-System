-- Staff management step ST2: the gate log. A guard checks a person in with their entry code (or QR, or
-- by name) and out again; attendance is computed from these rows. The permissions were seeded in V40.

CREATE TABLE staff_entry (
    id            BIGSERIAL PRIMARY KEY,
    staff_id      BIGINT    NOT NULL REFERENCES staff_member(id),
    society_id    BIGINT    NOT NULL REFERENCES society(id),
    in_at         TIMESTAMP NOT NULL,
    in_by         BIGINT    NOT NULL REFERENCES users(id),
    out_at        TIMESTAMP,
    -- Null when the job checked them out.
    out_by        BIGINT    REFERENCES users(id),
    auto_checkout BOOLEAN   NOT NULL DEFAULT false,
    CONSTRAINT staff_entry_out_check CHECK (out_at IS NULL OR out_at >= in_at),
    CONSTRAINT staff_entry_auto_check CHECK (NOT auto_checkout OR (out_at IS NOT NULL AND out_by IS NULL))
);
-- At most one open entry per person.
CREATE UNIQUE INDEX staff_entry_one_open ON staff_entry (staff_id) WHERE out_at IS NULL;
CREATE INDEX staff_entry_society_idx ON staff_entry (society_id, in_at);
CREATE INDEX staff_entry_staff_idx ON staff_entry (staff_id, in_at);
CREATE INDEX staff_entry_open_idx ON staff_entry (society_id) WHERE out_at IS NULL;
