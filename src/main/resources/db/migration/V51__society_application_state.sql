-- The state the registering society is in, from the registration form (one of india_state's names; free text
-- so a renamed state never breaks old rows). Null for registrations made before the form asked for it.
ALTER TABLE society_application ADD COLUMN state VARCHAR(60);
