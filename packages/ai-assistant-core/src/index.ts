export interface AssistantContentSegment {
  type: 'text' | 'link'
  text: string
  path?: string
}

export interface AssistantQuestion {
  id: string
  question: string
}

export interface AssistantSuggestions {
  questions: AssistantQuestion[]
  mode: 'online' | 'offline'
  currentPath: string
}

export interface AssistantSessionSummary {
  id: string
  title: string
  lastPagePath?: string
  messageCount: number
  createdAt: string
  updatedAt: string
}

export interface AssistantReference {
  docId: string
  docTitle: string
  sectionId: string
  sectionTitle: string
  source: string
}

export interface AssistantRoute {
  path: string
  title: string
  module: string
}

export interface AssistantMessage {
  id: string
  sessionId: string
  role: 'USER' | 'ASSISTANT'
  content: string
  pagePath?: string
  references: AssistantReference[]
  routes: AssistantRoute[]
  model?: string
  promptTokens: number
  completionTokens: number
  latencyMs: number
  fallbackMode?: string
  feedback?: 'UP' | 'DOWN' | null
  feedbackReason?: string | null
  createdAt?: string
}

export interface AssistantSessionDetail {
  session: AssistantSessionSummary
  messages: AssistantMessage[]
}

export interface AssistantChatRequest {
  sessionId?: string
  question: string
  currentPath?: string
  audience?: string
}

export interface AssistantStreamDone {
  messageId: string
  sessionId: string
  fallbackMode: string
  model: string
  latencyMs: number
  mode: 'online' | 'offline'
  content?: string
}

export interface AssistantStreamHandlers {
  onMeta?: (meta: { sessionId: string; userMessageId: string; mode: 'online' | 'offline' }) => void
  onDelta?: (delta: string) => void
  onReferences?: (references: AssistantReference[]) => void
  onRoutes?: (routes: AssistantRoute[]) => void
  onDone?: (done: AssistantStreamDone) => void
  onError?: (message: string) => void
}

export interface AssistantFeedbackPayload {
  feedback: 'UP' | 'DOWN'
  reason?: string
}

export interface AssistantStreamRequest {
  url: string
  headers: Record<string, string>
  body: string
  signal?: AbortSignal
  onChunk: (chunk: string) => void
}

export interface StreamTransportResponse {
  status: number
  retryAfter?: string | null
  bodyText?: string
}

/**
 * 可插拔流式传输接口：Web 默认使用 fetch ReadableStream；uni-app / 微信小程序可提供 enableChunked 适配实现。
 */
export interface StreamTransport {
  stream(request: AssistantStreamRequest): Promise<StreamTransportResponse>
}

export class AssistantApiError extends Error {
  readonly status: number
  readonly retryAfter?: number
  readonly code?: string

  constructor(status: number, message: string, options: { retryAfter?: number; code?: string } = {}) {
    super(message)
    this.name = 'AssistantApiError'
    this.status = status
    this.retryAfter = options.retryAfter
    this.code = options.code
  }
}

export function validateQuestion(question: string): string | null {
  const trimmed = (question ?? '').trim()
  if (!trimmed) {
    return '请输入您想了解的问题'
  }
  if (trimmed.length > 1000) {
    return '问题不能超过 1000 字'
  }
  return null
}

export function splitAssistantContent(content: string): AssistantContentSegment[] {
  const segments: AssistantContentSegment[] = []
  const source = content ?? ''
  const pattern = /\[([^\]]+)\]\((\/(?!\/)[^)\s\\]*)\)/g
  let lastIndex = 0
  let match: RegExpExecArray | null
  while ((match = pattern.exec(source)) !== null) {
    if (match.index > lastIndex) {
      segments.push({ type: 'text', text: source.slice(lastIndex, match.index) })
    }
    segments.push({ type: 'link', text: match[1], path: match[2] })
    lastIndex = match.index + match[0].length
  }
  if (lastIndex < source.length) {
    segments.push({ type: 'text', text: source.slice(lastIndex) })
  }
  return segments
}

export function parseSseBlock(block: string): { event: string; data: unknown } | null {
  let event = 'message'
  const dataLines: string[] = []
  for (const rawLine of block.split('\n')) {
    const line = rawLine.trimEnd()
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
    } else if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }
  if (dataLines.length === 0) return null
  const rawData = dataLines.join('\n')
  try {
    return { event, data: JSON.parse(rawData) }
  } catch {
    return { event, data: rawData }
  }
}

export function createSseParser(onEvent: (event: string, data: unknown) => void) {
  let buffer = ''
  return {
    push(chunk: string) {
      buffer += chunk
      buffer = buffer.replace(/\r\n?/g, '\n')
      let separator = buffer.indexOf('\n\n')
      while (separator >= 0) {
        const block = buffer.slice(0, separator)
        buffer = buffer.slice(separator + 2)
        const parsed = parseSseBlock(block)
        if (parsed) onEvent(parsed.event, parsed.data)
        separator = buffer.indexOf('\n\n')
      }
    },
    flush() {
      if (!buffer.trim()) return
      const parsed = parseSseBlock(buffer)
      buffer = ''
      if (parsed) onEvent(parsed.event, parsed.data)
    },
  }
}

export function createFetchStreamTransport(fetchImpl?: typeof fetch): StreamTransport {
  return {
    async stream(request: AssistantStreamRequest): Promise<StreamTransportResponse> {
      const fetcher = fetchImpl ?? globalThis.fetch
      if (!fetcher) {
        throw new AssistantApiError(500, '当前环境不支持流式请求')
      }
      const response = await fetcher(request.url, {
        method: 'POST',
        headers: request.headers,
        body: request.body,
        signal: request.signal,
      })
      const retryAfter = response.headers.get('Retry-After')
      if (!response.ok) {
        const bodyText = await response.text().catch(() => '')
        return { status: response.status, retryAfter, bodyText }
      }
      if (!response.body) {
        return { status: 200, retryAfter }
      }
      const reader = response.body.getReader()
      const decoder = new TextDecoder('utf-8')
      while (true) {
        const { value, done } = await reader.read()
        if (done) break
        if (value) {
          request.onChunk(decoder.decode(value, { stream: true }))
        }
      }
      request.onChunk(decoder.decode())
      return { status: response.status, retryAfter }
    },
  }
}

export const fetchStreamTransport: StreamTransport = createFetchStreamTransport()

export interface AssistantClientOptions {
  baseUrl?: string
  basePath?: string
  audience?: string
  getHeaders?: () => Record<string, string>
  transport?: StreamTransport
  fetchImpl?: typeof fetch
}

export interface AssistantClient {
  fetchSuggestions(currentPath?: string): Promise<AssistantSuggestions>
  listSessions(): Promise<AssistantSessionSummary[]>
  getSession(sessionId: string): Promise<AssistantSessionDetail>
  createSession(payload: { title?: string; lastPagePath?: string }): Promise<AssistantSessionSummary>
  deleteSession(sessionId: string): Promise<void>
  submitFeedback(
    messageId: string,
    payload: AssistantFeedbackPayload,
  ): Promise<{ messageId: string; feedback: string; reason?: string }>
  streamChat(
    payload: AssistantChatRequest,
    handlers: AssistantStreamHandlers,
    signal?: AbortSignal,
  ): Promise<void>
}

function parseRetryAfterSeconds(value: string | null | undefined): number | undefined {
  if (!value) return undefined
  const trimmed = value.trim()
  const numeric = Number(trimmed)
  if (Number.isFinite(numeric) && numeric >= 0) {
    return Math.ceil(numeric)
  }
  const date = Date.parse(trimmed)
  if (!Number.isNaN(date)) {
    return Math.max(0, Math.ceil((date - Date.now()) / 1000))
  }
  return undefined
}

function joinUrl(baseUrl: string | undefined, path: string): string {
  const base = (baseUrl ?? '').replace(/\/+$/, '')
  const normalizedPath = path.startsWith('/') ? path : `/${path}`
  return `${base}${normalizedPath}`
}

function createAbortError(): Error {
  if (typeof DOMException !== 'undefined') {
    return new DOMException('The operation was aborted.', 'AbortError')
  }
  const error = new Error('The operation was aborted.')
  error.name = 'AbortError'
  return error
}

function extractErrorMessage(status: number, body: unknown): string {
  if (body && typeof body === 'object') {
    const record = body as Record<string, unknown>
    const candidate = record.message ?? record.error_description ?? record.error
    if (typeof candidate === 'string' && candidate.trim()) {
      return candidate
    }
  }
  return `HTTP ${status}`
}

function unwrap<T>(body: unknown): T {
  if (body && typeof body === 'object') {
    const record = body as Record<string, unknown>
    if ('code' in record && 'data' in record && 'message' in record) {
      return record.data as T
    }
  }
  return body as T
}

async function parseResponseBody(response: Response): Promise<unknown> {
  const text = await response.text().catch(() => '')
  if (!text) return undefined
  try {
    return JSON.parse(text)
  } catch {
    return text
  }
}

export function createAssistantClient(options: AssistantClientOptions = {}): AssistantClient {
  const baseUrl = options.baseUrl
  const basePath = options.basePath ?? '/api/assistant'
  const getHeaders = options.getHeaders ?? (() => ({}))
  const transport = options.transport ?? createFetchStreamTransport(options.fetchImpl)
  const fetcher = options.fetchImpl ?? globalThis.fetch

  const resourceUrl = (suffix: string) => joinUrl(baseUrl, `${basePath}${suffix}`)

  async function requestJson<T>(suffix: string, init: RequestInit = {}): Promise<T> {
    if (!fetcher) {
      throw new AssistantApiError(500, '当前环境不支持网络请求')
    }
    const headers: Record<string, string> = {
      Accept: 'application/json',
      ...getHeaders(),
      ...(init.headers as Record<string, string> | undefined),
    }
    if (init.body && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json'
    }
    const response = await fetcher(resourceUrl(suffix), { ...init, headers })
    const body = await parseResponseBody(response)
    if (!response.ok) {
      throw new AssistantApiError(response.status, extractErrorMessage(response.status, body))
    }
    return unwrap<T>(body)
  }

  return {
    fetchSuggestions(currentPath = '') {
      const query = encodeURIComponent(currentPath || '')
      return requestJson<AssistantSuggestions>(`/suggestions?currentPath=${query}`)
    },
    listSessions() {
      return requestJson<AssistantSessionSummary[]>('/sessions')
    },
    getSession(sessionId: string) {
      return requestJson<AssistantSessionDetail>(`/sessions/${encodeURIComponent(sessionId)}`)
    },
    createSession(payload) {
      return requestJson<AssistantSessionSummary>('/sessions', {
        method: 'POST',
        body: JSON.stringify(payload),
      })
    },
    async deleteSession(sessionId: string) {
      await requestJson<void>(`/sessions/${encodeURIComponent(sessionId)}`, { method: 'DELETE' })
    },
    submitFeedback(messageId, payload) {
      return requestJson<{ messageId: string; feedback: string; reason?: string }>(
        `/messages/${encodeURIComponent(messageId)}/feedback`,
        { method: 'POST', body: JSON.stringify(payload) },
      )
    },
    async streamChat(payload, handlers, signal) {
      if (signal?.aborted) {
        throw createAbortError()
      }
      const headers: Record<string, string> = {
        'Content-Type': 'application/json',
        Accept: 'text/event-stream',
        ...getHeaders(),
      }
      const requestBody: AssistantChatRequest = {
        ...payload,
        ...(options.audience && !payload.audience ? { audience: options.audience } : {}),
      }
      const parser = createSseParser((event, data) => {
        if (!data || typeof data !== 'object') return
        if (event === 'meta') {
          const meta = data as { sessionId: string; userMessageId: string; mode: 'online' | 'offline' }
          handlers.onMeta?.(meta)
        } else if (event === 'delta') {
          const delta = (data as { delta?: string }).delta ?? ''
          if (delta) handlers.onDelta?.(delta)
        } else if (event === 'references') {
          handlers.onReferences?.((data as { references?: AssistantReference[] }).references ?? [])
        } else if (event === 'routes') {
          handlers.onRoutes?.((data as { routes?: AssistantRoute[] }).routes ?? [])
        } else if (event === 'done') {
          handlers.onDone?.(data as AssistantStreamDone)
        } else if (event === 'error') {
          handlers.onError?.((data as { message?: string }).message ?? '帮助助手暂时无法回答')
        }
      })
      const response = await transport.stream({
        url: resourceUrl('/chat/stream'),
        headers,
        body: JSON.stringify(requestBody),
        signal,
        onChunk: (chunk) => parser.push(chunk),
      })
      if (response.status === 429) {
        const retryAfter = parseRetryAfterSeconds(response.retryAfter)
        const message = retryAfter
          ? `提问过于频繁，请 ${retryAfter} 秒后再试`
          : '提问过于频繁，请稍后再试'
        throw new AssistantApiError(429, message, { retryAfter })
      }
      if (response.status < 200 || response.status >= 300) {
        let body: unknown
        if (response.bodyText) {
          try {
            body = JSON.parse(response.bodyText)
          } catch {
            body = response.bodyText
          }
        }
        throw new AssistantApiError(response.status, extractErrorMessage(response.status, body))
      }
      if (signal?.aborted) {
        throw createAbortError()
      }
      parser.flush()
    },
  }
}

export interface AgentResourceScopeOption {
  dimension: string
  value: string
  label: string
}

export interface ConsentContext {
  clientId: string
  clientName: string
  workspaceName: string
  scopes: string[]
  resourceScopeOptions: Record<string, AgentResourceScopeOption[]>
  defaultResourceScopes: Record<string, string[]>
  state: string | null
  redirectUri: string
}

export interface ConsentContextQuery {
  clientId: string
  redirectUri: string
  scope?: string
  state?: string
}

export interface AuthorizeDecisionRequest {
  clientId: string
  redirectUri: string
  scope: string
  state?: string
  codeChallenge: string
  codeChallengeMethod: string
  approved: boolean
  resourceScopes: Record<string, string[]>
}

export interface AuthorizeDecisionResponse {
  approved: boolean
  redirectUrl: string | null
  code: string | null
  state: string | null
  error: string | null
  errorDescription: string | null
}

export type AgentGrantStatus = 'ACTIVE' | 'REVOKED'

export interface AgentGrantView {
  id: number | string
  clientId: string
  clientName: string
  scopes: string[]
  resourceScopes: Record<string, string[]>
  status: AgentGrantStatus
  createdAt: string | null
  lastUsedAt: string | null
  revokedAt: string | null
  expiresAt: string | null
}

export interface AgentOAuthClientOptions {
  baseUrl?: string
  getHeaders?: () => Record<string, string>
  fetchImpl?: typeof fetch
}

export interface AgentOAuthClient {
  fetchConsentContext(query: ConsentContextQuery): Promise<ConsentContext>
  submitAuthorizeDecision(request: AuthorizeDecisionRequest): Promise<AuthorizeDecisionResponse>
  listGrants(): Promise<AgentGrantView[]>
  revokeGrant(grantId: number | string): Promise<unknown>
}

export function createAgentOAuthClient(options: AgentOAuthClientOptions = {}): AgentOAuthClient {
  const baseUrl = options.baseUrl
  const getHeaders = options.getHeaders ?? (() => ({}))
  const fetcher = options.fetchImpl ?? globalThis.fetch

  async function request<T>(path: string, init: RequestInit = {}): Promise<T> {
    if (!fetcher) {
      throw new AssistantApiError(500, '当前环境不支持网络请求')
    }
    const headers: Record<string, string> = {
      Accept: 'application/json',
      ...getHeaders(),
      ...(init.headers as Record<string, string> | undefined),
    }
    if (init.body && !headers['Content-Type']) {
      headers['Content-Type'] = 'application/json'
    }
    const response = await fetcher(joinUrl(baseUrl, path), { ...init, headers })
    const body = await parseResponseBody(response)
    if (!response.ok) {
      throw new AssistantApiError(response.status, extractErrorMessage(response.status, body))
    }
    return unwrap<T>(body)
  }

  return {
    fetchConsentContext(query) {
      const params = new URLSearchParams()
      params.set('clientId', query.clientId)
      params.set('redirectUri', query.redirectUri)
      if (query.scope) params.set('scope', query.scope)
      if (query.state) params.set('state', query.state)
      return request<ConsentContext>(`/api/agent/oauth/consent-context?${params.toString()}`)
    },
    submitAuthorizeDecision(decision) {
      return request<AuthorizeDecisionResponse>('/oauth/authorize/decision', {
        method: 'POST',
        body: JSON.stringify(decision),
      })
    },
    listGrants() {
      return request<AgentGrantView[]>('/api/agent/grants')
    },
    revokeGrant(grantId) {
      return request<unknown>(`/api/agent/grants/${encodeURIComponent(String(grantId))}/revoke`, {
        method: 'POST',
      })
    },
  }
}
