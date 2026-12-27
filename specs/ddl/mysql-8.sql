-- cxl-ai-copilot-kit 标准建表脚本（MySQL 8.0）
-- 宿主项目可直接并入自身 Flyway 基线或增量迁移

CREATE TABLE IF NOT EXISTS ai_assistant_session (
    id BIGINT NOT NULL COMMENT '雪花主键ID',
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default' COMMENT '租户ID（单租户为default）',
    user_id VARCHAR(64) NOT NULL COMMENT '用户ID',
    audience VARCHAR(32) NOT NULL DEFAULT 'DEFAULT' COMMENT '通道/受众标识',
    title VARCHAR(128) NOT NULL COMMENT '会话标题',
    last_page_path VARCHAR(256) NULL COMMENT '最近页面路径',
    message_count INT NOT NULL DEFAULT 0 COMMENT '消息总数',
    deleted TINYINT(1) NOT NULL DEFAULT 0 COMMENT '逻辑删除标志',
    extra_json JSON NULL COMMENT '预留扩展JSON',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ai_session_owner (tenant_id, user_id, deleted, updated_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI帮助助手会话表';

CREATE TABLE IF NOT EXISTS ai_assistant_message (
    id BIGINT NOT NULL COMMENT '雪花主键ID',
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default' COMMENT '租户ID',
    session_id BIGINT NOT NULL COMMENT '会话ID',
    user_id VARCHAR(64) NOT NULL COMMENT '归属用户ID',
    role VARCHAR(16) NOT NULL COMMENT '消息角色：USER/ASSISTANT',
    content MEDIUMTEXT NOT NULL COMMENT '消息正文',
    page_path VARCHAR(256) NULL COMMENT '提问所在页面路径',
    references_json JSON NULL COMMENT '命中知识引用JSON',
    routes_json JSON NULL COMMENT '授权站内路由JSON',
    model VARCHAR(128) NULL COMMENT '模型名称',
    prompt_tokens INT NOT NULL DEFAULT 0 COMMENT '输入Token数',
    completion_tokens INT NOT NULL DEFAULT 0 COMMENT '输出Token数',
    latency_ms INT NOT NULL DEFAULT 0 COMMENT '响应耗时毫秒',
    fallback_mode VARCHAR(32) NOT NULL DEFAULT 'LLM' COMMENT '模式：LLM/OFFLINE_SEARCH/LLM_ERROR',
    feedback VARCHAR(16) NULL COMMENT '反馈：UP/DOWN',
    feedback_reason VARCHAR(256) NULL COMMENT '点踩原因',
    extra_json JSON NULL COMMENT '预留扩展JSON',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    KEY idx_ai_msg_session (tenant_id, session_id, id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='AI帮助助手消息表';

CREATE TABLE IF NOT EXISTS agt_oauth_client (
    id BIGINT NOT NULL COMMENT '雪花主键ID',
    tenant_id VARCHAR(64) NULL COMMENT '所属租户ID（NULL表示全局客户端）',
    client_id VARCHAR(128) NOT NULL COMMENT 'OAuth客户端ID',
    client_name VARCHAR(128) NOT NULL COMMENT '客户端名称',
    redirect_uris_json JSON NOT NULL COMMENT '允许回调URI列表',
    allowed_scopes_json JSON NOT NULL COMMENT '允许申请的Scope列表',
    dcr_registered TINYINT(1) NOT NULL DEFAULT 0 COMMENT '是否DCR动态注册',
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE/DISABLED',
    extra_json JSON NULL COMMENT '预留扩展JSON',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_agt_oauth_client_id (client_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='外部Agent OAuth客户端表';

CREATE TABLE IF NOT EXISTS agt_oauth_grant (
    id BIGINT NOT NULL COMMENT '雪花主键ID',
    tenant_id VARCHAR(64) NOT NULL DEFAULT 'default' COMMENT '租户ID',
    user_id VARCHAR(64) NOT NULL COMMENT '授权用户ID',
    client_id VARCHAR(128) NOT NULL COMMENT 'OAuth客户端ID',
    scopes_json JSON NOT NULL COMMENT '已授权Scope列表',
    resource_scopes_json JSON NULL COMMENT '委托资源子集JSON（如shop/warehouse/store）',
    refresh_token_hash VARCHAR(128) NOT NULL COMMENT 'Refresh Token SHA-256哈希',
    status VARCHAR(32) NOT NULL DEFAULT 'ACTIVE' COMMENT '状态：ACTIVE/REVOKED',
    expires_at DATETIME(3) NOT NULL COMMENT '过期时间',
    last_used_at DATETIME(3) NULL COMMENT '最近使用时间',
    revoked_at DATETIME(3) NULL COMMENT '撤销时间',
    extra_json JSON NULL COMMENT '预留扩展JSON',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) COMMENT '创建时间',
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3) COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_agt_grant_refresh_hash (refresh_token_hash),
    KEY idx_agt_grant_owner (tenant_id, user_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci COMMENT='外部Agent OAuth授权记录表';
