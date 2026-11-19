-- Society permissions: a society adjusts what a role may do there, and what one person may do there, on
-- top of the platform's role defaults. Effective = role default -> society role adjustment -> person
-- adjustment; the layer closest to the person wins. See docs/modules/society-permissions.md.

-- What a role may do in one society, besides the platform default: GRANT adds a code, REVOKE takes one away.
-- Applies to that role only (roles that inherit it keep the default).
CREATE TABLE society_role_permission (
    id BIGSERIAL PRIMARY KEY,
    society_id BIGINT NOT NULL REFERENCES society(id) ON DELETE CASCADE,
    role_code VARCHAR(50) NOT NULL REFERENCES role(code) ON DELETE CASCADE ON UPDATE CASCADE,
    permission_code VARCHAR(100) NOT NULL REFERENCES permission(code) ON DELETE CASCADE ON UPDATE CASCADE,
    effect VARCHAR(10) NOT NULL CHECK (effect IN ('GRANT', 'REVOKE')),
    changed_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (society_id, role_code, permission_code)
);

-- Ready-made sets of person adjustments a society keeps ("Treasurer", "Gate supervisor").
CREATE TABLE permission_preset (
    id BIGSERIAL PRIMARY KEY,
    society_id BIGINT NOT NULL REFERENCES society(id) ON DELETE CASCADE,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(500),
    created_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (society_id, name)
);

CREATE TABLE permission_preset_item (
    preset_id BIGINT NOT NULL REFERENCES permission_preset(id) ON DELETE CASCADE,
    permission_code VARCHAR(100) NOT NULL REFERENCES permission(code) ON DELETE CASCADE ON UPDATE CASCADE,
    effect VARCHAR(10) NOT NULL CHECK (effect IN ('GRANT', 'REVOKE')),
    PRIMARY KEY (preset_id, permission_code)
);

-- What one person may do in one society, on top of their roles there.
CREATE TABLE user_permission_override (
    id BIGSERIAL PRIMARY KEY,
    society_id BIGINT NOT NULL REFERENCES society(id) ON DELETE CASCADE,
    user_id BIGINT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    permission_code VARCHAR(100) NOT NULL REFERENCES permission(code) ON DELETE CASCADE ON UPDATE CASCADE,
    effect VARCHAR(10) NOT NULL CHECK (effect IN ('GRANT', 'REVOKE')),
    -- Set when the change came from applying a preset; no live link (editing the preset changes nothing here).
    preset_id BIGINT REFERENCES permission_preset(id) ON DELETE SET NULL,
    changed_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (society_id, user_id, permission_code)
);
CREATE INDEX idx_user_permission_override_user ON user_permission_override (user_id);

-- Every change, for the society's history. Codes are kept as text so the history outlives a removed code.
CREATE TABLE permission_change_log (
    id BIGSERIAL PRIMARY KEY,
    society_id BIGINT NOT NULL REFERENCES society(id) ON DELETE CASCADE,
    target_type VARCHAR(10) NOT NULL CHECK (target_type IN ('ROLE', 'USER')),
    role_code VARCHAR(50),
    user_id BIGINT REFERENCES users(id) ON DELETE CASCADE,
    permission_code VARCHAR(100),
    change VARCHAR(10) NOT NULL CHECK (change IN ('GRANTED', 'REVOKED', 'RESET')),
    reason VARCHAR(500),
    changed_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    changed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK ((target_type = 'ROLE' AND role_code IS NOT NULL AND user_id IS NULL)
        OR (target_type = 'USER' AND user_id IS NOT NULL AND role_code IS NULL))
);
CREATE INDEX idx_permission_change_log_society ON permission_change_log (society_id, changed_at DESC);
CREATE INDEX idx_permission_change_log_user ON permission_change_log (user_id) WHERE user_id IS NOT NULL;

-- Committee and above see the matrix and history; secretary and above change it.
INSERT INTO permission (module, feature, subfeature, action, code, description) VALUES
('SOCIETY','PERMISSION',NULL,'VIEW','SOCIETY.PERMISSION.VIEW','See what each role and person may do in the society, and the history of changes'),
('SOCIETY','PERMISSION',NULL,'UPDATE','SOCIETY.PERMISSION.UPDATE','Change what lower roles and people may do in the society');

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM role r JOIN permission p ON (r.code, p.code) IN (
    ('COMMITTEE', 'SOCIETY.PERMISSION.VIEW'),
    ('SECRETARY', 'SOCIETY.PERMISSION.UPDATE')
);
