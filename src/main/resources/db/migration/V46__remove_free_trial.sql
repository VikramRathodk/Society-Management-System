-- No more free trial: the Free plan is how a society tries the platform. A society that goes live starts
-- on Free (or, when it has more flats than Free allows, on the plan recommended for its size, invoiced at
-- once).
-- Societies in a trial today keep the free time they were promised: they become ACTIVE with the same
-- current period and the same first-invoice date.
UPDATE subscription SET status = 'ACTIVE', updated_at = now() WHERE status = 'TRIAL';

ALTER TABLE subscription DROP CONSTRAINT subscription_status_check;
ALTER TABLE subscription ADD CONSTRAINT subscription_status_check
    CHECK (status IN ('ACTIVE', 'PAST_DUE', 'SUSPENDED', 'CANCELLED'));
ALTER TABLE subscription DROP COLUMN trial_ends_on;

ALTER TABLE plan DROP CONSTRAINT plan_trial_check;
ALTER TABLE plan DROP COLUMN trial_days;
