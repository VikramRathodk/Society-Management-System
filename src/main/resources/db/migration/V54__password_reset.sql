-- Forgot password by email, and ending old sessions when a password changes.

-- When the password last changed; sign-in tokens issued before it stop working. Null = never changed since.
ALTER TABLE users ADD COLUMN password_changed_at TIMESTAMPTZ;

-- A reset link sent to the account's confirmed email. Only the token's SHA-256 is kept.
CREATE TABLE password_reset (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash  CHAR(64)    NOT NULL UNIQUE,
    created_at  TIMESTAMPTZ NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    used_at     TIMESTAMPTZ
);

CREATE INDEX password_reset_user_idx ON password_reset (user_id, created_at DESC);
