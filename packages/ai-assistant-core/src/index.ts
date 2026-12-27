export interface AssistantContentSegment {
  type: 'text' | 'link'
  text: string
  path?: string
}

export interface AssistantStreamRequest {
  url: string
  headers: Record<string, string>
  body: string
  signal?: AbortSignal
  onChunk: (chunk: string) => void
}

/**
 * 可插拔流式传输接口：Web 默认使用 fetch ReadableStream；uni-app / 微信小程序可提供 enableChunked 适配实现。
 */
export interface StreamTransport {
  stream(request: AssistantStreamRequest): Promise<{ status: number; retryAfter?: string | null }>
}

export function splitAssistantContent(content: string): AssistantContentSegment[] {
  const segments: AssistantContentSegment[] = []
  const pattern = /\[([^\]]+)\]\((\/[^)\s]*)\)/g
  let lastIndex = 0
  let match: RegExpExecArray | null
  while ((match = pattern.exec(content)) !== null) {
    if (match.index > lastIndex) {
      segments.push({ type: 'text', text: content.slice(lastIndex, match.index) })
    }
    segments.push({ type: 'link', text: match[1], path: match[2] })
    lastIndex = match.index + match[0].length
  }
  if (lastIndex < content.length) {
    segments.push({ type: 'text', text: content.slice(lastIndex) })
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
      buffer += chunk.replace(/\r\n/g, '\n')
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
