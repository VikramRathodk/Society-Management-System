-- An optional email on an invitation: when given, the link is emailed as it is made (create or resend).
ALTER TABLE invitation ADD COLUMN email VARCHAR(255);

-- And on residents sheet rows: the email cell as written, and the address it was read as.
ALTER TABLE resident_import_row ADD COLUMN email_text VARCHAR(255);
ALTER TABLE resident_import_row ADD COLUMN email VARCHAR(255);
