import { computed, getCurrentScope, onScopeDispose, ref } from 'vue'
import {
  AssistantApiError,
  createAssistantClient,
  splitAssistantContent,
  createSseParser,
  parseSseBlock,
  validateQuestion,
  type AgentGrantView,
  type AssistantChatRequest,
  type AssistantClient,
  type AssistantClientOptions,
  type AssistantFeedbackPayload,
  type AssistantMessage,
  type AssistantQuestion,
  type AssistantReference,
  type AssistantRoute,
  type AssistantSessionDetail,
  type AssistantSessionSummary,
  type AssistantStreamDone,
  type AssistantStreamHandlers,
  type AssistantSuggestions,
  type StreamTransport,
} from '@cxl-ai/ai-assistant-core'

export {
  AssistantApiError,
  createAssistantClient,
  splitAssistantContent,
  createSseParser,
  parseSseBlock,
  validateQuestion,
  type AssistantChatRequest,
  type AssistantClient,
  type AssistantClientOptions,
  type AssistantFeedbackPayload,
  type AssistantMessage,
  type AssistantQuestion,
  type AssistantReference,
  type AssistantRoute,
  type AssistantSessionDetail,
  type AssistantSessionSummary,
  type AssistantStreamDone,
  type AssistantStreamHandlers,
  type AssistantSuggestions,
  type AgentGrantView,
  type StreamTransport,
}

export interface AssistantBubble {
  id: string
  role: 'USER' | 'ASSISTANT'
  content: string
  references: AssistantReference[]
  routes: AssistantRoute[]
  fallbackMode?: string | undefined
  model?: string | undefined
  feedback?: 'UP' | 'DOWN' | null | undefined
  feedbackReason?: string | null | undefined
  streaming?: boolean | undefined
  error?: string | undefined
  retryQuestion?: string | undefined
}

export interface UseAssistantOptions {
  baseUrl?: string
  basePath?: string
  audience?: string
  getHeaders?: () => Record<string, string>
  onNavigate?: (path: string) => void
  getCurrentPath?: () => string
  client?: AssistantClient
  transport?: StreamTransport
  fetchImpl?: typeof fetch
  now?: () => number
}

export function useAssistant(options: UseAssistantOptions = {}) {
  const clientOptions: AssistantClientOptions = {}
  if (options.baseUrl !== undefined) clientOptions.baseUrl = options.baseUrl
  if (options.basePath !== undefined) clientOptions.basePath = options.basePath
  if (options.audience !== undefined) clientOptions.audience = options.audience
  if (options.getHeaders !== undefined) clientOptions.getHeaders = options.getHeaders
  if (options.transport !== undefined) clientOptions.transport = options.transport
  if (options.fetchImpl !== undefined) clientOptions.fetchImpl = options.fetchImpl
  const client = options.client ?? createAssistantClient(clientOptions)
  const now = options.now ?? (() => Date.now())
  const getCurrentPath = options.getCurrentPath ?? (() => '')

  const suggestions = ref<AssistantQuestion[]>([])
  const mode = ref<'online' | 'offline'>('offline')
  const sessions = ref<AssistantSessionSummary[]>([])
  const activeSessionId = ref('')
  const bubbles = ref<AssistantBubble[]>([])
  const question = ref('')
  const loading = ref(false)
  const sending = ref(false)
  const error = ref<string | null>(null)
  let streamAbort: AbortController | null = null

  const modeLabel = computed(() => (mode.value === 'online' ? 'AI 在线回答' : '离线检索模式'))
  const canSend = computed(() => !sending.value && validateQuestion(question.value) === null)

  function findBubble(id: string): AssistantBubble | undefined {
    return bubbles.value.find((item) => item.id === id)
  }

  async function loadSuggestions(currentPath?: string) {
    const path = currentPath ?? getCurrentPath()
    try {
      const response = await client.fetchSuggestions(path)
      suggestions.value = response.questions ?? []
      mode.value = response.mode
      return response
    } catch (err) {
      suggestions.value = []
      return null
    }
  }

  async function loadSessions() {
    try {
      sessions.value = await client.listSessions()
      return sessions.value
    } catch {
      sessions.value = []
      return sessions.value
    }
  }

  async function selectSession(sessionId: string) {
    if (sending.value) return
    activeSessionId.value = sessionId
    loading.value = true
    error.value = null
    try {
      const detail = await client.getSession(sessionId)
      bubbles.value = (detail.messages ?? []).map((item) => ({
        id: item.id,
        role: item.role,
        content: item.content,
        references: item.references ?? [],
        routes: item.routes ?? [],
        fallbackMode: item.fallbackMode,
        model: item.model,
        feedback: item.feedback ?? null,
        feedbackReason: item.feedbackReason ?? null,
        streaming: false,
      }))
      return detail
    } catch (err) {
      error.value = err instanceof Error ? err.message : '加载会话失败'
      return null
    } finally {
      loading.value = false
    }
  }

  function cancel() {
    if (streamAbort) {
      streamAbort.abort()
      streamAbort = null
    }
  }

  function startNewSession() {
    if (sending.value) return
    cancel()
    activeSessionId.value = ''
    bubbles.value = []
    question.value = ''
    error.value = null
  }

  async function deleteSession(sessionId: string) {
    if (sending.value) return false
    try {
      await client.deleteSession(sessionId)
      sessions.value = sessions.value.filter((item) => item.id !== sessionId)
      if (activeSessionId.value === sessionId) {
        startNewSession()
      }
      return true
    } catch (err) {
      error.value = err instanceof Error ? err.message : '删除会话失败'
      return false
    }
  }

  async function ask(text?: string, currentPath?: string) {
    if (sending.value) return
    const target = (text ?? question.value).trim()
    const validation = validateQuestion(target)
    if (validation) {
      error.value = validation
      return
    }
    error.value = null
    if (text !== undefined) {
      question.value = text
    }
    const currentPathValue = currentPath ?? getCurrentPath()
    const stamp = now()
    const userId = `local-user-${stamp}`
    const assistantId = `local-assistant-${stamp + 1}`
    bubbles.value.push(
      {
        id: userId,
        role: 'USER',
        content: target,
        references: [],
        routes: [],
      },
      {
        id: assistantId,
        role: 'ASSISTANT',
        content: '',
        references: [],
        routes: [],
        streaming: true,
        retryQuestion: target,
      },
    )
    question.value = ''
    sending.value = true

    if (!activeSessionId.value) {
      try {
        const created = await client.createSession({
          title: target.slice(0, 32) || '新会话',
          lastPagePath: currentPathValue,
        })
        activeSessionId.value = created.id
        sessions.value = [created, ...sessions.value.filter((item) => item.id !== created.id)]
      } catch {
        // Session creation is retried implicitly by chat/stream when no sessionId is sent.
      }
    }

    streamAbort = new AbortController()
    const signal = streamAbort.signal
    let finalMessageId = ''
    const handlers: AssistantStreamHandlers = {
      onMeta(meta) {
        if (meta.sessionId) {
          activeSessionId.value = meta.sessionId
          if (!sessions.value.some((item) => item.id === meta.sessionId)) {
            const timestamp = new Date().toISOString()
            sessions.value = [
              {
                id: meta.sessionId,
                title: target.slice(0, 32),
                lastPagePath: currentPathValue,
                messageCount: 2,
                createdAt: timestamp,
                updatedAt: timestamp,
              },
              ...sessions.value,
            ]
          }
        }
        mode.value = meta.mode
      },
      onDelta(delta) {
        const bubble = findBubble(assistantId)
        if (bubble) bubble.content += delta
      },
      onReferences(references) {
        const bubble = findBubble(assistantId)
        if (bubble) bubble.references = references
      },
      onRoutes(routes) {
        const bubble = findBubble(assistantId)
        if (bubble) bubble.routes = routes
      },
      onDone(done) {
        const bubble = findBubble(assistantId)
        finalMessageId = done.messageId
        if (bubble) {
          bubble.id = done.messageId
          if (typeof done.content === 'string') {
            bubble.content = done.content
          }
          bubble.fallbackMode = done.fallbackMode
          bubble.model = done.model
          bubble.streaming = false
        }
        mode.value = done.mode
        void loadSessions()
      },
      onError(message) {
        const bubble = findBubble(assistantId)
        if (bubble) {
          bubble.error = message || '帮助助手暂时无法回答'
          bubble.streaming = false
        }
        error.value = message || '帮助助手暂时无法回答'
      },
    }
    try {
      const chatPayload: AssistantChatRequest = {
        question: target,
        currentPath: currentPathValue,
      }
      if (activeSessionId.value) chatPayload.sessionId = activeSessionId.value
      await client.streamChat(chatPayload, handlers, signal)
    } catch (err) {
      const bubble = findBubble(assistantId)
      if (bubble) {
        bubble.streaming = false
        if ((err as { name?: string })?.name === 'AbortError') {
          if (!bubble.content) {
            bubble.content = '已取消本次回答。'
          }
        } else if (err instanceof AssistantApiError) {
          bubble.error = err.message
          error.value = err.message
        } else {
          const message = err instanceof Error ? err.message : '请求失败，请稍后重试'
          bubble.error = message
          error.value = message
        }
      }
    } finally {
      sending.value = false
      streamAbort = null
      const bubble = findBubble(assistantId) ?? findBubble(finalMessageId)
      if (bubble) {
        const canRetryOffline = bubble.fallbackMode === 'OFFLINE_SEARCH'
          || bubble.fallbackMode === 'LLM_ERROR'
        bubble.retryQuestion = (!finalMessageId || canRetryOffline) ? target : undefined
      }
    }
  }

  async function retry(bubbleId: string) {
    if (sending.value) return
    const bubble = findBubble(bubbleId)
    if (!bubble?.retryQuestion) return
    const index = bubbles.value.findIndex((item) => item.id === bubbleId)
    const retryQuestion = bubble.retryQuestion
    if (index >= 0) {
      bubbles.value.splice(index, 1)
      if (index > 0 && bubbles.value[index - 1]?.role === 'USER') {
        bubbles.value.splice(index - 1, 1)
      }
    }
    await ask(retryQuestion)
  }

  async function submitFeedback(
    messageId: string,
    feedback: 'UP' | 'DOWN',
    reason?: string,
  ) {
    const target = findBubble(messageId)
    if (target?.streaming) {
      return null
    }
    try {
      const result = await client.submitFeedback(messageId, { feedback, reason })
      const bubble = findBubble(messageId)
      if (bubble) {
        bubble.feedback = feedback
        bubble.feedbackReason = reason ?? null
      }
      return result
    } catch (err) {
      error.value = err instanceof Error ? err.message : '提交反馈失败'
      return null
    }
  }

  function navigate(route: AssistantRoute | string) {
    const path = typeof route === 'string' ? route : route.path
    options.onNavigate?.(path)
  }

  function dispose() {
    cancel()
  }

  if (getCurrentScope()) {
    onScopeDispose(dispose)
  }

  return {
    client,
    suggestions,
    mode,
    modeLabel,
    sessions,
    activeSessionId,
    bubbles,
    question,
    loading,
    sending,
    error,
    canSend,
    loadSuggestions,
    loadSessions,
    selectSession,
    startNewSession,
    deleteSession,
    ask,
    cancel,
    retry,
    submitFeedback,
    navigate,
    dispose,
  }
}
