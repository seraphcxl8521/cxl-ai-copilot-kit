import test from 'node:test'
import assert from 'node:assert/strict'
import { AssistantApiError } from '@cxl-ai/ai-assistant-core'
import { useAssistant } from '../dist/index.js'

function createFakeClient(overrides = {}) {
  const calls = { stream: [], feedback: [] }
  let createdSession = null
  const base = {
    async fetchSuggestions(currentPath) {
      return {
        questions: [{ id: 'q1', question: '如何创建订单？' }],
        mode: 'offline',
        currentPath,
      }
    },
    async listSessions() {
      const existing = [{ id: 's1', title: '旧会话', messageCount: 2, createdAt: 'a', updatedAt: 'b' }]
      return createdSession ? [createdSession, ...existing] : existing
    },
    async getSession(sessionId) {
      return {
        session: { id: sessionId, title: '旧会话', messageCount: 1, createdAt: 'a', updatedAt: 'b' },
        messages: [
          {
            id: 'm1',
            sessionId,
            role: 'USER',
            content: '问题',
            references: [],
            routes: [],
            promptTokens: 0,
            completionTokens: 0,
            latencyMs: 0,
          },
        ],
      }
    },
    async createSession(payload) {
      createdSession = { id: 's-new', title: payload.title, lastPagePath: payload.lastPagePath, messageCount: 0, createdAt: 'a', updatedAt: 'b' }
      return createdSession
    },
    async deleteSession() {},
    async submitFeedback(messageId, payload) {
      calls.feedback.push({ messageId, payload })
      return { messageId, feedback: payload.feedback, reason: payload.reason }
    },
    async streamChat(payload, handlers) {
      calls.stream.push(payload)
      handlers.onMeta?.({ sessionId: 's-new', userMessageId: 'u1', mode: 'online' })
      handlers.onDelta?.('根据帮助手册，')
      handlers.onDelta?.('请点击[订单列表](/orders)。')
      handlers.onReferences?.([{ docId: 'orders', docTitle: '订单', sectionId: 'section-1', sectionTitle: '创建', source: 'help' }])
      handlers.onRoutes?.([{ path: '/orders', title: '订单列表', module: 'orders' }])
      handlers.onDone?.({ messageId: 'm-done', sessionId: 's-new', fallbackMode: 'LLM', model: 'm', latencyMs: 20, mode: 'online', content: '根据帮助手册，请点击[订单列表](/orders)。' })
    },
    ...overrides,
  }
  return { client: base, calls }
}

test('useAssistant aggregates streaming bubbles, sessions and feedback', async () => {
  const { client, calls } = createFakeClient()
  const assistant = useAssistant({ client, getCurrentPath: () => '/orders', now: () => 100 })

  await assistant.loadSuggestions()
  assert.equal(assistant.suggestions.value.length, 1)
  assert.equal(assistant.mode.value, 'offline')
  await assistant.loadSessions()
  assert.equal(assistant.sessions.value.length, 1)

  await assistant.ask('如何创建订单？')
  assert.equal(calls.stream.length, 1)
  assert.equal(calls.stream[0].question, '如何创建订单？')
  assert.equal(calls.stream[0].currentPath, '/orders')
  assert.equal(assistant.sending.value, false)
  assert.equal(assistant.bubbles.value.length, 2)
  const assistantBubble = assistant.bubbles.value[1]
  assert.equal(assistantBubble.id, 'm-done')
  assert.equal(assistantBubble.streaming, false)
  assert.equal(assistantBubble.content, '根据帮助手册，请点击[订单列表](/orders)。')
  assert.equal(assistantBubble.model, 'm')
  assert.equal(assistantBubble.retryQuestion, undefined)
  assert.equal(assistantBubble.references.length, 1)
  assert.equal(assistantBubble.routes[0].path, '/orders')
  assert.equal(assistant.mode.value, 'online')
  assert.equal(assistant.activeSessionId.value, 's-new')
  assert.ok(assistant.sessions.value.some((session) => session.id === 's-new'))

  const feedback = await assistant.submitFeedback('m-done', 'UP')
  assert.equal(feedback.feedback, 'UP')
  assert.equal(assistant.bubbles.value[1].feedback, 'UP')
})

test('useAssistant supports cancel and retry', async () => {
  let aborted = false
  const { client } = createFakeClient({
    async streamChat(payload, handlers, signal) {
      handlers.onMeta?.({ sessionId: 's-new', userMessageId: 'u1', mode: 'online' })
      await new Promise((resolve, reject) => {
        signal.addEventListener('abort', () => {
          aborted = true
          const error = new Error('aborted')
          error.name = 'AbortError'
          reject(error)
        })
      })
    },
    async createSession(payload) {
      createdSession = { id: 's-new', title: payload.title, lastPagePath: payload.lastPagePath, messageCount: 0, createdAt: 'a', updatedAt: 'b' }
      return createdSession
    },
  })
  const assistant = useAssistant({ client, now: () => 200 })
  const pending = assistant.ask('等待取消的问题')
  await new Promise((resolve) => setTimeout(resolve, 10))
  assert.equal(assistant.sending.value, true)
  assistant.cancel()
  await pending
  assert.equal(aborted, true)
  assert.equal(assistant.sending.value, false)
  assert.equal(assistant.bubbles.value[1].content, '已取消本次回答。')
  assert.equal(assistant.bubbles.value[1].retryQuestion, '等待取消的问题')

  const retried = []
  const { client: retryClient } = createFakeClient()
  const original = retryClient.streamChat
  retryClient.streamChat = async (payload, handlers, signal) => {
    retried.push(payload.question)
    return original(payload, handlers, signal)
  }
  const retryAssistant = useAssistant({ client: retryClient, now: () => 300 })
  await retryAssistant.ask('第一次')
  retryAssistant.bubbles.value[1].fallbackMode = 'LLM_ERROR'
  retryAssistant.bubbles.value[1].retryQuestion = '第一次'
  await retryAssistant.retry(retryAssistant.bubbles.value[1].id)
  assert.deepEqual(retried, ['第一次', '第一次'])
})

test('useAssistant surfaces 429 errors on the bubble', async () => {
  const { client } = createFakeClient({
    async createSession(payload) {
      createdSession = { id: 's-new', title: payload.title, lastPagePath: payload.lastPagePath, messageCount: 0, createdAt: 'a', updatedAt: 'b' }
      return createdSession
    },
    async streamChat() {
      throw new AssistantApiError(429, '提问过于频繁，请 5 秒后再试', { retryAfter: 5 })
    },
  })
  const assistant = useAssistant({ client, now: () => 400 })
  await assistant.ask('频繁提问')
  assert.equal(assistant.error.value, '提问过于频繁，请 5 秒后再试')
  assert.equal(assistant.bubbles.value[1].error, '提问过于频繁，请 5 秒后再试')
  assert.equal(assistant.bubbles.value[1].streaming, false)
})
