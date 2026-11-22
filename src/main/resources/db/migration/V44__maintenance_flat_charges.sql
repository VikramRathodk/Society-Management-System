-- Parking step PK3, in maintenance and finance: one-off charges waiting for a flat's next bill (parking
-- fines, visitor overstay, anything the committee adds), bill lines for them and for parking slots, and
-- the income ledgers they credit. Maintenance knows nothing of parking: parking adds its slot lines
-- through a hook and its one-off charges through this table.

CREATE TABLE maintenance_flat_charge (
    id              BIGSERIAL     PRIMARY KEY,
    society_id      BIGINT        NOT NULL REFERENCES society(id),
    flat_id         BIGINT        NOT NULL REFERENCES flat(id),
    description     VARCHAR(200)  NOT NULL,
    amount          NUMERIC(12, 2) NOT NULL CHECK (amount > 0),
    -- PARKING_FINE | VISITOR_OVERSTAY | OTHER; decides the income ledger it credits.
    kind            VARCHAR(20)   NOT NULL,
    -- Where it came from (PARKING, or null for one the committee added by hand) and that record's id.
    source          VARCHAR(30),
    source_id       BIGINT,
    -- PENDING waits for the next bill; BILLED is on one; CANCELLED never will be.
    status          VARCHAR(10)   NOT NULL DEFAULT 'PENDING',
    bill_id         BIGINT        REFERENCES maintenance_bill(id),
    created_by      BIGINT        REFERENCES users(id),
    created_at      TIMESTAMP     NOT NULL,
    cancelled_by    BIGINT        REFERENCES users(id),
    cancelled_at    TIMESTAMP,
    cancel_reason   VARCHAR(500),
    CONSTRAINT maintenance_flat_charge_kind_check CHECK (kind IN ('PARKING_FINE', 'VISITOR_OVERSTAY', 'OTHER')),
    CONSTRAINT maintenance_flat_charge_status_check CHECK (status IN ('PENDING', 'BILLED', 'CANCELLED')),
    CONSTRAINT maintenance_flat_charge_billed_check CHECK ((status = 'BILLED') = (bill_id IS NOT NULL))
);
CREATE INDEX maintenance_flat_charge_pending_idx ON maintenance_flat_charge (society_id, flat_id) WHERE status = 'PENDING';
CREATE INDEX maintenance_flat_charge_bill_idx ON maintenance_flat_charge (bill_id) WHERE bill_id IS NOT NULL;
-- One charge per source record (a fine is charged once).
CREATE UNIQUE INDEX maintenance_flat_charge_source ON maintenance_flat_charge (source, source_id)
    WHERE source IS NOT NULL AND status <> 'CANCELLED';

-- Bill lines gain PARKING (a slot's monthly charge) and CHARGE (a one-off flat charge, pointed to here).
-- charge_kind copies the charge's kind, so finance picks the income ledger from the line alone.
ALTER TABLE maintenance_bill_line
    ADD COLUMN flat_charge_id BIGINT REFERENCES maintenance_flat_charge(id),
    ADD COLUMN charge_kind    VARCHAR(20);

-- Income ledgers for parking, in every chart that already exists (new charts get them from DefaultChart):
-- under the Maintenance income group when it still has code 4100, else under the Income root. A ledger
-- of the same name the society made itself is adopted instead of duplicated.
DO $$
DECLARE
    s RECORD;
    acct RECORD;
    parent BIGINT;
    wanted_code VARCHAR(20);
BEGIN
    FOR acct IN SELECT * FROM (VALUES
        ('PARKING_INCOME', 'Parking charges', '4130'),
        ('FINES_INCOME', 'Fines & penalties', '4140')
    ) AS t(system_key, name, code) LOOP
        FOR s IN SELECT DISTINCT society_id FROM finance_account LOOP
            CONTINUE WHEN EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND system_key = acct.system_key);
            IF EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND lower(name) = lower(acct.name)
                       AND NOT is_group AND type = 'INCOME' AND system_key IS NULL) THEN
                UPDATE finance_account SET system_key = acct.system_key, active = true
                WHERE society_id = s.society_id AND lower(name) = lower(acct.name);
                CONTINUE;
            END IF;
            SELECT id INTO parent FROM finance_account
            WHERE society_id = s.society_id AND code = '4100' AND is_group AND type = 'INCOME';
            IF parent IS NULL THEN
                SELECT id INTO parent FROM finance_account WHERE society_id = s.society_id AND type = 'INCOME' AND parent_id IS NULL;
            END IF;
            wanted_code := acct.code;
            IF EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND code = wanted_code) THEN
                wanted_code := acct.code || '-P';
            END IF;
            -- A clashing name that isn't an income ledger gets a suffix.
            INSERT INTO finance_account (society_id, code, name, type, parent_id, is_group, system_key, created_at)
            VALUES (
                s.society_id, wanted_code,
                CASE WHEN EXISTS (SELECT 1 FROM finance_account WHERE society_id = s.society_id AND lower(name) = lower(acct.name))
                     THEN acct.name || ' (parking)' ELSE acct.name END,
                'INCOME', parent, false, acct.system_key, now()
            );
        END LOOP;
    END LOOP;
END $$;
