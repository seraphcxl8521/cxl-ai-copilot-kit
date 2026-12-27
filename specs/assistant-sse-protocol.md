# Assistant POST SSE 协议规范（v1）

- 端点：`POST {basePath}/chat/stream`
- 请求体：`{ "sessionId"?: string, "question": string, "currentPath"?: string, "audience"?: string }`
- 响应：`Content-Type: text/event-stream; charset=utf-8`

## 事件列表

| event | payload | 说明 |
| --- | --- | --- |
| `meta` | `{ "sessionId", "userMessageId", "mode": "online" \| "offline" }` | 会话与模式元信息，最先下发 |
| `delta` | `{ "delta": string }` | 增量文本块（已过滤越权链接） |
| `references` | `{ "references": Reference[] }` | 命中的知识包引用章节 |
| `routes` | `{ "routes": Route[] }` | 当前用户有权访问的相关站内入口 |
| `done` | `{ "messageId", "sessionId", "fallbackMode", "model", "latencyMs", "mode", "content" }` | 终态完整内容与指标 |
| `error` | `{ "message", "fallbackMode" }` | 流式异常兜底通知 |

## 限流与错误

- 超出每分钟/每日限额返回 HTTP `429 Too Many Requests` 与 `Retry-After` 响应头。
