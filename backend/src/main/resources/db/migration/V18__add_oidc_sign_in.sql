-- Sign-in with external OpenID Connect providers (Microsoft first). See Docs/OAuth-Integration-Design.md.

-- Accounts created through a provider have no password. Password login rejects them explicitly.
ALTER TABLE app_user ALTER COLUMN password_hash DROP NOT NULL;

-- Links a provider account to a KnowledgeBridge user. The provider's issuer and permanent subject identify the
-- person; email is deliberately not stored or used for matching.
CREATE TABLE user_identity (
    id BIGSERIAL PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    provider VARCHAR(32) NOT NULL,
    issuer TEXT NOT NULL,
    subject VARCHAR(255) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at TIMESTAMPTZ,
    CONSTRAINT uq_user_identity_subject UNIQUE (provider, issuer, subject),
    CONSTRAINT uq_user_identity_user_provider UNIQUE (user_id, provider)
);

-- One in-progress sign-in. state_hash ties the provider redirect to this row, and browser_binding_hash ties it to the
-- browser that started it (an HttpOnly cookie), which blocks login forgery. After a successful callback the row
-- carries a one-time handoff code the frontend exchanges for a session JWT. Only hashes of state, binding, and handoff
-- values are stored. Rows are short-lived and deleted when used or expired.
CREATE TABLE oidc_login_attempt (
    id BIGSERIAL PRIMARY KEY,
    state_hash CHAR(64) NOT NULL UNIQUE,
    browser_binding_hash CHAR(64) NOT NULL,
    provider VARCHAR(32) NOT NULL,
    code_verifier VARCHAR(128) NOT NULL,
    nonce VARCHAR(128) NOT NULL,
    frontend_origin VARCHAR(255) NOT NULL,
    handoff_code_hash CHAR(64) UNIQUE,
    user_id BIGINT REFERENCES app_user(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_oidc_login_attempt_handoff CHECK ((handoff_code_hash IS NULL) = (user_id IS NULL))
);

CREATE INDEX idx_oidc_login_attempt_expires_at ON oidc_login_attempt (expires_at);
