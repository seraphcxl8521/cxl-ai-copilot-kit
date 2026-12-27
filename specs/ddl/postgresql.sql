-- cxl-ai-copilot-kit 标准建表脚本（PostgreSQL 15+）

CREATE TABLE IF NOT EXISTS ai_assistant_session (
    id BIGINT PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    user_id VARCHAR(64) NOT NULL,
    audience VARCHAR(32) NOT NULL DEFAULT 'DEFAULT',
    title VARCHAR(128) NOT NULL,
    last_page_path VARCHAR(256),
    message_count INT NOT NULL DEFAULT 0,
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    extra_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_ai_session_owner ON ai_assistant_session (tenant_id, user_id, deleted, updated_at DESC);

CREATE TABLE IF NOT EXISTS ai_assistant_message (
    id BIGINT PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    session_id BIGINT NOT NULL,
    user_id VARCHAR(64) NOT NULL,
    role VARCHAR(16) NOT NULL,
    content TEXT NOT NULL,
    page_path VARCHAR(256),
    references_json JSONB,
    routes_json JSONB,
    model VARCHAR(128),
    prompt_tokens INT NOT NULL DEFAULT 0,
    completion_tokens INT NOT NULL DEFAULT 0,
    latency_ms INT NOT NULL DEFAULT 0,
    fallback_mode VARCHAR(32) NOT NULL DEFAULT 'LLM',
    feedback VARCHAR(16),
    feedback_reason VARCHAR(256),
    extra_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_ai_msg_session ON ai_assistant_message (tenant_id, session_id, id);

CREATE TABLE IF NOT EXISTS agt_oauth_client (
    id BIGINT PRIMARY KEY,
    tenant_id VARCHAR(64),
    client_id VARCHAR(128) NOT NULL UNIQUE,
    client_name VARCHAR(128) NOT NULL,
    redirect_uris_json JSONB NOT NULL,
    allowed_scopes_json JSONB NOT NULL,
    dcr_registered BOOLEAN NOT NULL DEFAULT FALSE,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    extra_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS agt_oauth_grant (
    id BIGINT PRIMARY KEY,
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default',
    user_id VARCHAR(64) NOT NULL,
    client_id VARCHAR(128) NOT NULL,
    scopes_json JSONB NOT NULL,
    resource_scopes_json JSONB,
    refresh_token_hash VARCHAR(128) NOT NULL UNIQUE,
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE',
    expires_at TIMESTAMPTZ NOT NULL,
    last_used_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    extra_json JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX IF NOT EXISTS idx_agt_grant_owner ON agt_oauth_grant (tenant_id, user_id, status);
