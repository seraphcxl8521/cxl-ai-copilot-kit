# AGENTS.md

`cxl-ai-copilot-kit` 是跨项目可复用 AI 基础库，负责为多套业务系统（如 `ld-car-dealership-erp`、`ld-distro-dms`、`cxl-ecom-erp` 等）提供应用内帮助助手与外部 Agent MCP 网关能力。

## 硬约束

1. **零业务耦合**：禁止引入任何具体业务领域名词（如 4S 店、门店、分销商、淘宝店铺等）；所有范围维度一律抽象为 `PrincipalContext.resourceScopes`。
2. **零 ORM 强绑定**：Java Starter 默认存储使用 Spring `JdbcClient` + 标准 SQL DDL，不强制绑定 MyBatis-Plus 或 JPA。
3. **零重型 AI 框架**：LLM 客户端坚持纯 JDK `HttpClient` + Jackson（构建使用 JDK 25，字节码基线 Java 21），不引入 Spring AI / LangChain4j。
4. **前端无 UI 库绑死**：`@cxl-ai/ai-assistant-core` 零框架依赖，`@cxl-ai/ai-assistant-vue` 不绑死 Element Plus 或 Ant Design Vue。
5. **安全基线**：默认 `fail-closed`；所有工具输出过 PII 脱敏；回答中的站内链接必须按授权路由白名单过滤；禁止在数据库事务内发起同步外部 HTTP 请求。
6. **Git 规范**：提交信息与 PR 描述统一使用简体中文。

## 常用入口

- `make verify`：全量编译与测试（JS + Java）
- `make install-local`：构建 npm 包并将 Maven 模块安装到本机 `~/.m2`
