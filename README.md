# cxl-ai-copilot-kit

跨项目可复用的应用内 AI 帮助助手与外部 Agent MCP 网关基础库（Monorepo）。

## 模块矩阵

- `specs/`：跨语言契约（KnowledgeBundle JSON Schema、SSE 事件协议、MySQL 8 / PostgreSQL 标准 DDL）
- `packages/@cxl-ai/knowledge-bundle-cli`：配置驱动的构建期知识包编译器（确定性 gzip JSON + manifest SHA-256 + 门禁）
- `packages/@cxl-ai/ai-assistant-core`：纯 TS Headless 核心（POST SSE 解析、可插拔 `StreamTransport` 兼容 Web/uni-app、安全链接分段）
- `packages/@cxl-ai/ai-assistant-vue`：无 UI 库强绑定的 Vue 3 Composable 适配层（兼容 Element Plus / Ant Design Vue）
- `java/ai-runtime-core`：共享内核（`PrincipalContext` / `AiTool` SPI / PII 脱敏 / 零框架 OpenAI Client / 限流与审计 SPI）
- `java/ai-runtime-satoken`：Sa-Token + Redisson 轻量桥接（面向 DMS / 电商 ERP 等项目开箱即用）
- `java/ai-assistant-spring-boot-starter`：应用内帮助助手 Starter（知识包加载、BM25、离线降级、SSE、JdbcClient 默认存储）
- `java/agent-mcp-spring-boot-starter`：外部 Agent MCP Streamable HTTP 网关 Starter
- `java/agent-oauth-spring-boot-starter`：可选内嵌 OAuth 2.1 / PKCE / 受控 DCR / 授权撤销 Starter

## 本地联调（阶段 1：免远程发包）

```bash
make install-local
```

- Java 宿主项目直接引入 `com.cxl.ai:*:0.1.0-SNAPSHOT`（读取本机 `~/.m2`；Java 包名为 `com.cxl.ai.copilot.*`）
- 前端宿主项目通过 `pnpm` 本地 `file:` / `link:` 引用 `packages/*`
