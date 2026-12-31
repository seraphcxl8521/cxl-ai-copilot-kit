import test from 'node:test'
import assert from 'node:assert/strict'
import {
  AssistantApiError,
  createAgentOAuthClient,
  createAssistantClient,
  createSseParser,
  parseSseBlock,
  splitAssistantContent,
  validateQuestion,
} from '../dist/index.js'

test('parseSseBlock and createSseParser handle split chunks and multiple data lines', () => {
  const parsed = parseSseBlock('event: meta\ndata: {"sessionId":"s1"}\ndata: {"extra":1}')
  assert.deepEqual(parsed, {
    event: 'meta',
    data: '{"sessionId":"s1"}\n{"extra":1}',
  })
  const events = []
  const parser = createSseParser((event, data) => events.push({ event, data }))
  parser.push('event: meta\r\ndata: {"sessionId":"s1"}\r\n\r\nevent: del')
  parser.push('ta\ndata: {"delta":"你好"}\n\n')
  parser.flush()
  assert.deepEqual(events, [
    { event: 'meta', data: { sessionId: 's1' } },
    { event: 'delta', data: { delta: '你好' } },
  ])
})

test('splitAssistantContent only turns internal safe paths into links', () => {
  const segments = splitAssistantContent(
    '查看[订单列表](/orders)或[外部](https://evil.example.com)以及[协议](//evil.example.com)。',
  )
  assert.deepEqual(segments, [
    { type: 'text', text: '查看' },
    { type: 'link', text: '订单列表', path: '/orders' },
    { type: 'text', text: '或[外部](https://evil.example.com)以及[协议](//evil.example.com)。' },
  ])
})

test('validateQuestion rejects empty and overlong questions', () => {
  assert.equal(validateQuestion('   '), '请输入您想了解的问题')
  assert.equal(validateQuestion('a'.repeat(1001)), '问题不能超过 1000 字')
  assert.equal(validateQuestion('合法问题'), null)
})

test('assistant client parses stream events and surfaces 429 retry-after', async () => {
  const chunks = [
    'event: meta\ndata: {"sessionId":"s1","userMessageId":"u1","mode":"online"}\n\n',
    'event: delta\ndata: {"delta":"查看"}\n\n',
    'event: delta\ndata: {"delta":"[订单](/orders)"}\n\n',
    'event: references\ndata: {"references":[{"docId":"d1"}]}\n\n',
    'event: routes\ndata: {"routes":[{"path":"/orders","title":"订单","module":"orders"}]}\n\n',
    'event: done\ndata: {"messageId":"m1","sessionId":"s1","fallbackMode":"LLM","model":"m","latencyMs":12,"mode":"online","content":"查看[订单](/orders)"}\n\n',
  ]
  const seen = { meta: null, delta: '', references: [], routes: [], done: null, error: '' }
  const transport = {
    async stream(request) {
      for (const chunk of chunks) request.onChunk(chunk)
      return { status: 200 }
    },
  }
  const client = createAssistantClient({
    baseUrl: 'http://localhost:8080',
    getHeaders: () => ({ Authorization: 'Bearer token' }),
    audience: 'TENANT',
    transport,
  })
  await client.streamChat(
    { question: '怎么查看订单', currentPath: '/orders' },
    {
      onMeta: (meta) => { seen.meta = meta },
      onDelta: (delta) => { seen.delta += delta },
      onReferences: (refs) => { seen.references = refs },
      onRoutes: (routes) => { seen.routes = routes },
      onDone: (done) => { seen.done = done },
      onError: (message) => { seen.error = message },
    },
  )
  assert.deepEqual(seen.meta, { sessionId: 's1', userMessageId: 'u1', mode: 'online' })
  assert.equal(seen.delta, '查看[订单](/orders)')
  assert.equal(seen.references.length, 1)
  assert.equal(seen.routes[0].path, '/orders')
  assert.equal(seen.done.messageId, 'm1')

  const limitedClient = createAssistantClient({
    transport: {
      async stream() {
        return { status: 429, retryAfter: '7' }
      },
    },
  })
  await assert.rejects(
    () => limitedClient.streamChat({ question: 'hi' }, {}),
    (error) => {
      assert.ok(error instanceof AssistantApiError)
      assert.equal(error.status, 429)
      assert.equal(error.retryAfter, 7)
      assert.match(error.message, /7 秒/)
      return true
    },
  )
})

test('assistant client supports abort signal before streaming and REST unwrapping', async () => {
  const calls = []
  const fetchImpl = async (url, init) => {
    calls.push({ url, init })
    if (url.includes('/sessions')) {
      return new Response(JSON.stringify({ code: 0, message: 'ok', data: [{ id: 's1', title: '会话', messageCount: 1, createdAt: '', updatedAt: '' }] }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      })
    }
    return new Response(JSON.stringify({ code: 0, message: 'ok', data: { messageId: 'm1', feedback: 'UP' } }), {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
    })
  }
  const client = createAssistantClient({ fetchImpl, getHeaders: () => ({ 'X-Trace': 't1' }) })
  const sessions = await client.listSessions()
  assert.equal(sessions[0].id, 's1')
  const feedback = await client.submitFeedback('m1', { feedback: 'UP' })
  assert.equal(feedback.feedback, 'UP')
  assert.equal(calls[0].init.headers['X-Trace'], 't1')
  assert.match(calls[0].url, /\/api\/assistant\/sessions$/)

  const controller = new AbortController()
  controller.abort()
  await assert.rejects(
    () => client.streamChat({ question: 'hi' }, {}, controller.signal),
    (error) => error.name === 'AbortError',
  )
})

test('agent oauth client covers consent, decision, grants and revoke endpoints', async () => {
  const calls = []
  const fetchImpl = async (url, init) => {
    calls.push({ url, init })
    if (url.includes('consent-context')) {
      return new Response(JSON.stringify({
        code: 0,
        message: 'ok',
        data: {
          clientId: 'c1',
          clientName: '客户端',
          workspaceName: '工作区',
          scopes: ['agent:read'],
          resourceScopeOptions: { region: [{ dimension: 'region', value: 'r1', label: '区域一' }] },
          defaultResourceScopes: { region: ['r1'] },
          state: 's',
          redirectUri: 'http://localhost/cb',
        },
      }), { status: 200 })
    }
    if (url.endsWith('/api/agent/grants')) {
      return new Response(JSON.stringify({ code: 0, message: 'ok', data: [{ id: 1, clientId: 'c1', clientName: '客户端', scopes: ['agent:read'], resourceScopes: { region: ['r1'] }, status: 'ACTIVE', createdAt: null, lastUsedAt: null, revokedAt: null, expiresAt: null }] }), { status: 200 })
    }
    if (url.includes('/revoke')) {
      return new Response(JSON.stringify({ code: 0, message: 'ok', data: null }), { status: 200 })
    }
    return new Response(JSON.stringify({ code: 0, message: 'ok', data: { approved: true, redirectUrl: 'http://localhost/cb?code=1', code: '1', state: 's', error: null, errorDescription: null } }), { status: 200 })
  }
  const client = createAgentOAuthClient({ baseUrl: 'http://localhost:8080', fetchImpl, getHeaders: () => ({ Authorization: 'Bearer t' }) })
  const consent = await client.fetchConsentContext({ clientId: 'c1', redirectUri: 'http://localhost/cb' })
  assert.equal(consent.workspaceName, '工作区')
  assert.equal(consent.resourceScopeOptions.region[0].value, 'r1')
  const decision = await client.submitAuthorizeDecision({
    clientId: 'c1',
    redirectUri: 'http://localhost/cb',
    scope: 'agent:read',
    state: 's',
    codeChallenge: 'challenge',
    codeChallengeMethod: 'S256',
    approved: true,
    resourceScopes: { region: ['r1'] },
  })
  assert.equal(decision.approved, true)
  const grants = await client.listGrants()
  assert.equal(grants[0].resourceScopes.region[0], 'r1')
  await client.revokeGrant(1)
  assert.ok(calls.some((call) => call.url.endsWith('/api/agent/grants/1/revoke')))
})

test('createSseParser handles CRLF split across chunk boundaries and preserves data spaces', () => {
  const events = []
  const parser = createSseParser((event, data) => events.push({ event, data }))
  parser.push('event: delta\r')
  parser.push('\ndata: {"delta":"x"}\r\n\r\n')
  parser.flush()
  assert.deepEqual(events, [{ event: 'delta', data: { delta: 'x' } }])
  assert.deepEqual(parseSseBlock('data: hello '), { event: 'message', data: 'hello ' })
  assert.deepEqual(parseSseBlock(': comment\nevent: ping\ndata: 1'), { event: 'ping', data: 1 })
})

test('assistant client surfaces error code from response body', async () => {
  const fetchImpl = async () => new Response(JSON.stringify({ code: 'E_RATE', message: 'too many' }), {
    status: 400,
    headers: { 'Content-Type': 'application/json' },
  })
  const client = createAssistantClient({ fetchImpl })
  await assert.rejects(
    () => client.listSessions(),
    (error) => {
      assert.ok(error instanceof AssistantApiError)
      assert.equal(error.code, 'E_RATE')
      assert.equal(error.message, 'too many')
      return true
    },
  )
})
