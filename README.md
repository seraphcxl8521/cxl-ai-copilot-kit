# cxl-ai-copilot-kit

跨项目可复用的应用内 AI 帮助助手与外部 Agent MCP 网关基础库（Monorepo）。

## 模块矩阵

- `specs/`：跨语言契约（KnowledgeBundle JSON Schema、SSE 事件协议、MySQL 8 / PostgreSQL 标准 DDL）
- `packages/ai-assistant-core`：纯 TS Headless 核心（POST SSE 解析、可插拔 `StreamTransport` 兼容 Web/uni-app、安全链接分段）
- `packages/ai-assistant-vue`：无 UI 库强绑定的 Vue 3 Composable 适配层（兼容 Element Plus / Ant Design Vue）
- `packages/knowledge-bundle-cli`：配置驱动的构建期知识包编译器（确定性 gzip JSON + manifest SHA-256 + 门禁）
- `java/ai-runtime-core`：共享内核（`PrincipalContext` / `AiTool` SPI / PII 脱敏 / 零框架 OpenAI Client / 限流与审计 SPI）
- `java/ai-runtime-autoconfigure`：公共运行时自动配置（跨 Starter 共享 Bean，避免重复注册）
- `java/ai-runtime-satoken`：Sa-Token + Redisson 轻量桥接（面向 DMS / 电商 ERP 等项目开箱即用）
- `java/ai-assistant-spring-boot-starter`：应用内帮助助手 Starter（知识包加载、BM25、离线降级、SSE、JdbcClient 默认存储）
- `java/agent-mcp-spring-boot-starter`：外部 Agent MCP Streamable HTTP 网关 Starter
- `java/agent-oauth-spring-boot-starter`：可选内嵌 OAuth 2.1 / PKCE / 受控 DCR / 授权撤销 Starter

## 兼容性矩阵

| 组件 | 支持范围 | 说明 |
| --- | --- | --- |
| Java | 21+（字节码基线 Java 21） | 构建与测试使用 JDK 25，产物可在 Java 21 宿主运行 |
| Spring Boot | 3.4.x / 3.5.x | 自动配置排序使用 `afterName` 兼容 3.x；暂未支持 Spring Boot 4（Jackson 3 / 包路径迁移） |
| Node.js | >= 20 | 前端包与知识包 CLI 均为纯 ESM |
| pnpm | 11+ | workspace 管理 |

## 快速开始（Java 宿主）

```yaml
cxl:
  ai:
    runtime:
      node-id: 1                  # 多实例部署时 0-255 各实例必须不同
    assistant:
      enabled: true
      base-path: /api/assistant
      knowledge-dir: /opt/app/knowledge   # 缺省回退 classpath:/knowledge-bundle/
      fail-fast: true             # 启动时加载知识包并校验 sha256，失败直接启动失败
      verify-checksum: true
      fail-on-checksum-mismatch: true
      base-url: https://llm.example.com/v1
      api-key: ${LLM_API_KEY}
      model: gpt-4o-mini
      temperature: 0.2
      timeout-seconds: 60
    mcp:
      enabled: true
      path: /mcp
      rate-limit:
        per-minute: 30
        per-day: 1000
    oauth:
      enabled: true
      issuer: https://erp.example.com
      jwt-secret: ${OAUTH_JWT_SECRET}   # 至少 32 字节
      jwt-expected-audience: ""         # 可选：强制校验 aud
      allowed-redirect-hosts:
        - agent.example.com
      trust-forwarded-headers: false    # 仅在可信反向代理后开启
      consent-origin-check-enabled: true
```

数据库表结构见 `specs/ddl/mysql-8.sql` 与 `specs/ddl/postgresql.sql`；不引入 JDBC 时默认使用内存实现（仅建议开发/单实例）。

### 安全基线

- 默认 fail-closed：知识包校验失败默认拒绝加载；OAuth 同意/撤销接口默认做同源校验（`Origin`/`Referer`）。
- `cxl.ai.oauth.trust-forwarded-headers` 默认关闭，DCR 限流按真实 `remoteAddr` 计数。
- JWT 支持 `iss`、`aud`、`exp` 校验与时钟偏移容忍；密钥至少 32 字节。
- 所有工具输出与助手回答经过 PII 脱敏（默认手机号、15/18 位身份证；银行卡需显式开启）；回答中的站内链接按授权路由白名单过滤。
- 公共运行时 Bean（`ObjectMapper`、`PiiSanitizer`、`AiRateLimiter`、`EphemeralStateStore`、`IdGenerator`、`PrincipalResolver`、`AiToolRegistry`、`AiAuditSink`）均可由宿主覆盖。

## 本地联调（阶段 1：免远程发包）

```bash
make install-local
```

- Java 宿主项目直接引入 `com.cxl.ai:*:0.1.0-SNAPSHOT`（读取本机 `~/.m2`；Java 包名为 `com.cxl.ai.copilot.*`）
- 前端宿主项目通过 `pnpm` 本地 `file:` / `link:` 引用 `packages/*`

常用命令：

```bash
make verify         # 全量构建并执行 JS + Java 测试
make build-js       # 构建全部 npm 包
make test-java      # 运行 Java 测试
make clean          # 清理构建产物
```

## License

[MIT](./LICENSE)
