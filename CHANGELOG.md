# Changelog

## 0.1.0

### 兼容性与构建

- 字节码基线调整为 Java 21（构建与测试仍使用 JDK 25），降低公共 SDK 的宿主接入门槛。
- 新增 `ai-runtime-autoconfigure` 模块，集中注册跨 Starter 共享 Bean，移除三个 Starter 中的重复定义。
- 自动配置排序统一改为 `afterName`，避免编译期引用 Spring Boot 内部类。
- 补充 Maven sources/javadoc 产物、`spring-boot-configuration-processor` 配置元数据与 MIT LICENSE。
- npm 包补充 `files` / `engines` / `license` / `sideEffects` / `publishConfig` 元数据。

### 安全与正确性

- 助手流式 `delta` 与终态 `done.content` 统一经过输出净化，避免流式阶段泄漏内部路径/标识符。
- 助手 SSE 超时按 LLM 超时与工具调用轮数动态计算；聊天线程池改用虚拟线程并支持关闭。
- OpenAI 兼容客户端：超时后主动关闭响应流；tool_call 不再依赖 id 字段；`temperature` 与请求路径可配置；错误响应体读取上限 4KB。
- OAuth 同意与授权撤销接口增加同源校验；DCR 限流默认忽略 `X-Forwarded-For`。
- JWT 增加 `iss` 校验、时钟偏移容忍与可选的 `aud` 校验。
- 内存限流器与临时状态存储增加过期清理；Redisson 限流改为 Lua 原子脚本。
- `DefaultIdGenerator` 支持 8 位节点号（`cxl.ai.runtime.node-id`），多实例不再同毫秒撞 ID。
- 知识包校验失败默认 fail-closed，并支持启动时加载（`fail-fast`）；外部目录缺失日志只提示一次。
- JDBC 会话清理改为批量 SQL 并支持事务；OAuth 客户端批量查询改为单条 `IN` 查询。
- 截断逻辑按码点处理，避免截断 emoji 代理对。
- PII 脱敏默认覆盖 15 位身份证号；`KnowledgeSearchService.search` 对 `limit` 做下限保护。

### 前端

- 修复 SSE 解析在 CRLF 跨 chunk 时的误分帧问题，并按 SSE 规范保留 `data:` 内容空格。
- `createAssistantClient` / `createAgentOAuthClient` 支持 `credentials` 与 `requestInit`；错误响应解析 `code`。
- `useAssistant` 在流式未完成时阻止提交反馈，并同步 `onError` 到顶层错误状态。
- TypeScript 开启 `noUncheckedIndexedAccess` 与 `exactOptionalPropertyTypes`。
