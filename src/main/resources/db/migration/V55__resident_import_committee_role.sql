-- Committee picked from the residents sheet during setup: the role (CHAIRMAN or COMMITTEE) a row's person is
-- also invited to at go-live, besides their flat.
ALTER TABLE resident_import_row ADD COLUMN committee_role VARCHAR(30);
