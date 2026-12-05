CREATE TABLE IF NOT EXISTS workspace_invitations (
    id BIGSERIAL PRIMARY KEY,
    workspace_id BIGINT NOT NULL REFERENCES workspaces(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL UNIQUE,
    member_role VARCHAR(16) NOT NULL CHECK (member_role IN ('MANAGER', 'MEMBER', 'VIEWER')),
    created_by BIGINT NOT NULL REFERENCES users(id) ON DELETE RESTRICT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL,
    accepted_at TIMESTAMPTZ,
    accepted_by BIGINT REFERENCES users(id) ON DELETE SET NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT chk_invitation_expiry CHECK (expires_at > created_at)
);

CREATE INDEX IF NOT EXISTS idx_workspace_invitations_active
    ON workspace_invitations(workspace_id, expires_at)
    WHERE accepted_at IS NULL AND revoked_at IS NULL;
