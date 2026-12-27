export {
  splitAssistantContent,
  createSseParser,
  parseSseBlock,
  type AssistantContentSegment,
  type StreamTransport,
} from '@cxl-ai/ai-assistant-core'

export interface UseAssistantOptions {
  baseUrl?: string
  audience?: string
  getHeaders: () => Record<string, string>
  onNavigate?: (path: string) => void
}
