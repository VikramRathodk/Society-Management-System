-- Email confirmation. The email stays a contact address (login is still the phone), but a confirmed one
-- can later be a second login and where a password reset is sent, so it must be proven first.

-- When the account's email was confirmed; null = not confirmed (every email before this migration).
ALTER TABLE users ADD COLUMN email_verified_at TIMESTAMPTZ;

-- One confirmed email per account: no two accounts may both have confirmed the same address.
CREATE UNIQUE INDEX users_confirmed_email_uq ON users (lower(email)) WHERE email_verified_at IS NOT NULL;

-- A link sent to an address. Only the token's SHA-256 is kept. `email` is the address being confirmed:
-- a change of address waits here until confirmed, and the account keeps its current one until then.
CREATE TABLE email_confirmation (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    email       VARCHAR(255) NOT NULL,
    token_hash  CHAR(64)     NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ  NOT NULL,
    expires_at  TIMESTAMPTZ  NOT NULL,
    used_at     TIMESTAMPTZ
);

CREATE INDEX email_confirmation_user_idx ON email_confirmation (user_id, created_at DESC);
