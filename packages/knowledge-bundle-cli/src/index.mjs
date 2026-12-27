import { createHash } from 'node:crypto'
import { gzipSync } from 'node:zlib'
import { mkdir, readFile, readdir, rm, writeFile } from 'node:fs/promises'
import path from 'node:path'

const DEFAULT_MAX_CHUNK_CHARS = 1400
const DEFAULT_SPEC_CHUNK_CHARS = 900
const DEFAULT_MIN_SPEC_CHARS = 30

const DEFAULT_ALLOWED_LATIN = [
  'AI', 'API', 'APP', 'CSV', 'CLI', 'DCR', 'HTTP', 'HTTPS', 'ID', 'IP', 'JSON', 'JWT',
  'L0', 'L1', 'L2', 'L3', 'MCP', 'OAUTH', 'PDF', 'PII', 'PKCE', 'RBAC', 'REST', 'SDK',
  'SSO', 'TOKEN', 'UID', 'UI', 'URL', 'UX',
]

const DEFAULT_REPLACEMENTS = [
  [/\bNon-?goals?\b/gi, '非目标'],
  [/\bGoals\b/gi, '目标'],
  [/\bApproved\b/gi, '已批准'],
  [/\bDraft\b/gi, '草稿'],
  [/\bDemo\b/gi, '演示'],
  [/\bAgent\b/gi, '智能体'],
  [/\bToken\b/gi, '令牌'],
  [/\bAppend-only\b/gi, '只追加'],
  [/\bfail-closed\b/gi, '默认拒绝'],
  [/\bnull\b/gi, '空值'],
  [/\btrue\b/gi, '是'],
  [/\bfalse\b/gi, '否'],
]

const DEFAULT_TECHNICAL_TOKENS = [
  /\b[a-z]{2,5}_[a-z0-9_]{2,}\b/gi,
  /\b[A-Z][a-z0-9]+(?:[A-Z][a-z0-9]+){1,}\b/g,
  /\b(?:SELECT|INSERT|UPDATE|DELETE|CREATE|ALTER|DROP)\b[\s\S]*?(?:;|$)/gi,
  /\b(?:GET|POST|PUT|PATCH|DELETE)\s+\/api\/[A-Za-z0-9_\-/{}:.]+/g,
  /`\/api\/[A-Za-z0-9_\-/{}:.]+`/g,
  /`(?:classpath:|jdbc:)[^`]+`/g,
]

const DEFAULT_UNSUPPORTED_HEADINGS = /^(?:Non-?goals?|目标与非目标|非目标|不支持范围|暂不支持范围)/i
const DEFAULT_UNSUPPORTED_SKIP_BULLETS = /(二期规划|二期扩展|二期按需|尚未实现)/
const DEFAULT_DEPRIORITIZED_SPEC_SECTION = /成功指标|开放问题|验收标准|依赖、风险|目标与非目标|背景、问题|目标用户|Goals|规划|尚未实现/
const DEFAULT_PLANNED_LINE = /(二期|尚未实现|规划)/
const DEFAULT_GLOSSARY_ENTRY = /^\*\*(.+?)\s*\((.+?)\)\*\*:\s*$/

function stableCompare(a, b) {
  return a < b ? -1 : a > b ? 1 : 0
}

function sha256(text) {
  return createHash('sha256').update(text, 'utf8').digest('hex')
}

function normalizeNewlines(text) {
  return text.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
}

function slugify(name) {
  return name
    .toLowerCase()
    .replace(/[^a-z0-9\u4e00-\u9fa5]+/g, '-')
    .replace(/^-+|-+$/g, '')
}

function toGlobalRegex(pattern) {
  if (pattern instanceof RegExp) {
    const flags = pattern.flags.includes('g') ? pattern.flags : `${pattern.flags}g`
    return new RegExp(pattern.source, flags)
  }
  return pattern
}

function normalizeStringList(value, fallback = []) {
  if (value == null) return [...fallback]
  if (Array.isArray(value)) {
    return value.map((item) => String(item).trim()).filter(Boolean)
  }
  if (typeof value === 'string') {
    return value.split(/[,\s]+/).map((item) => item.trim()).filter(Boolean)
  }
  return [...fallback]
}

function parseFrontmatter(raw) {
  const text = normalizeNewlines(raw)
  if (!text.startsWith('---\n')) {
    return { meta: {}, body: text }
  }
  const end = text.indexOf('\n---', 4)
  if (end < 0) {
    return { meta: {}, body: text }
  }
  const header = text.slice(4, end)
  const body = text.slice(end + 4).replace(/^\n/, '')
  const meta = {}
  for (const line of header.split('\n')) {
    const match = /^([A-Za-z0-9_-]+)\s*:\s*(.*)$/.exec(line.trim())
    if (!match) continue
    const key = match[1].trim().toLowerCase()
    let value = match[2].trim()
    if (value.startsWith('[') && value.endsWith(']')) {
      value = value.slice(1, -1).split(',').map((item) => item.trim().replace(/^['"]|['"]$/g, '')).filter(Boolean)
    } else if ((value.startsWith('"') && value.endsWith('"')) || (value.startsWith("'") && value.endsWith("'"))) {
      value = value.slice(1, -1)
    }
    meta[key] = value
  }
  return { meta, body }
}

function createSanitizer(config = {}) {
  const sanitizeConfig = config.sanitize ?? {}
  const gateConfig = typeof config.languageGate === 'object' && config.languageGate ? config.languageGate : {}
  const allowedList = [
    ...DEFAULT_ALLOWED_LATIN,
    ...normalizeStringList(sanitizeConfig.allowedLatin),
    ...normalizeStringList(config.allowedLatin),
    ...normalizeStringList(gateConfig.allowedLatin),
  ]
  const allowedLatin = new Set(allowedList.map((token) => token.toUpperCase()))
  const replacements = [
    ...DEFAULT_REPLACEMENTS,
    ...(sanitizeConfig.replacements ?? []).map(([pattern, replacement]) => [toGlobalRegex(pattern), replacement]),
  ]
  const technicalTokens = [
    ...DEFAULT_TECHNICAL_TOKENS,
    ...(sanitizeConfig.technicalTokens ?? []),
  ]
  const keepCodeBlocks = Boolean(sanitizeConfig.keepCodeBlocks)

  function sanitizeForBusiness(input) {
    let output = normalizeNewlines(input ?? '')
    if (!keepCodeBlocks) {
      output = output.replace(/```[\s\S]*?```/g, '')
    } else {
      output = output.replace(/```[a-zA-Z0-9_-]*\n?([\s\S]*?)```/g, (_, body) => body)
    }
    output = output.replace(/<!--[\s\S]*?-->/g, '')
    output = output.replace(/^>.*$/gm, '')
    output = output.replace(/^#{1,6}\s+/gm, '')
    output = output.replace(/^[ \t]*\|?[ \t:|-]+\|[ \t:|-]*$/gm, '')
    output = output.replace(/\|/g, ' ')
    output = output.replace(/!\[[^\]]*\]\([^)]*\)/g, '')
    output = output.replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    output = output.replace(/`([^`]+)`/g, (_, inner) =>
      /[\u4e00-\u9fa5]{2,}/.test(inner) ? inner : ' ')
    output = output.replace(/([A-Za-z0-9])[（(]([^）)\n]{1,40})[）)]/g, (_, prefix, inner) => {
      if (/[\u4e00-\u9fa5]{2,}/.test(inner)) return `${prefix}（${inner}）`
      return prefix
    })
    output = output.replace(/[（(][^）)\n]{0,60}[）)]/g, (group) => {
      if (/[\u4e00-\u9fa5]{2,}/.test(group) && !/`/.test(group)) return group
      return ''
    })
    output = output.replace(/\b[a-z]+(?:[A-Z][a-z0-9]+)+\b/g, ' ')
    for (const [pattern, replacement] of replacements) {
      output = output.replace(pattern, replacement)
    }
    output = output.replace(/[A-Za-z][A-Za-z0-9'-]*/g, (token) =>
      allowedLatin.has(token.toUpperCase()) ? token : ' ')
    for (const pattern of technicalTokens) {
      output = output.replace(toGlobalRegex(pattern), ' ')
    }
    output = output.replace(/\b[A-Z][A-Z0-9_]{2,}\b/g, (token) =>
      allowedLatin.has(token.toUpperCase()) ? token : ' ')
    output = output.replace(/`/g, '')
    output = output.replace(/[*_~]{1,3}/g, '')
    output = output.replace(/[（(][^\u4e00-\u9fa5\n]{0,8}[）)]/g, '')
    output = output.replace(/[（(]\s*[）)]/g, '')
    output = output.replace(/([，、；：])\s*([，。；：])/g, '$2')
    output = output.replace(/([（(])\s*([，。；：、\/])/g, '$1')
    output = output.replace(/([，。；：、\/])\s*([）)])/g, '$2')
    output = output.replace(/[，、；：]{2,}/g, (match) => match[0])
    output = output.replace(/^[ \t]*[-*][ \t]*[，。；：、\/` ]*$/gm, '')
    output = output.replace(/[ \t]+/g, ' ')
    output = output.replace(/ \.(?:md|java|vue|json|js|ts)\b/g, ' ')
    output = output
      .split('\n')
      .filter((line) => {
        const cjk = (line.match(/[\u4e00-\u9fa5]/g) ?? []).length
        return cjk >= 4 || /[0-9]/.test(line) || /^#{1,6}\s/.test(line)
      })
      .join('\n')
    output = output.replace(/\n{3,}/g, '\n\n')
    return output.trim()
  }

  function findDisallowedLatin(text) {
    const found = new Set()
    for (const token of String(text ?? '').match(/[A-Za-z][A-Za-z0-9-]{0,}/g) ?? []) {
      if (!allowedLatin.has(token.toUpperCase())) {
        found.add(token)
      }
    }
    return [...found].sort(stableCompare)
  }

  return { sanitizeForBusiness, findDisallowedLatin, allowedLatin }
}

function splitByHeading(markdown, maxChars) {
  const lines = normalizeNewlines(markdown).split('\n')
  const sections = []
  let title = ''
  let buffer = []
  let currentLevel = 0

  const flush = () => {
    const body = buffer.join('\n').trim()
    if (body) {
      sections.push({ title, body, level: currentLevel })
    }
    buffer = []
  }

  for (const line of lines) {
    const heading = /^(#{1,4})\s+(.+?)\s*$/.exec(line)
    if (heading) {
      const level = heading[1].length
      if (level === 1 || level === 2 || level === 3) {
        flush()
        title = heading[2].replace(/`/g, '').trim()
        currentLevel = level
        continue
      }
    }
    buffer.push(line)
  }
  flush()

  const chunks = []
  for (const section of sections) {
    const paragraphs = section.body.split(/\n\s*\n/).map((p) => p.trim()).filter(Boolean)
    let current = ''
    for (const paragraph of paragraphs) {
      const candidate = current ? `${current}\n\n${paragraph}` : paragraph
      if (candidate.length > maxChars && current) {
        chunks.push({ title: section.title, body: current, level: section.level })
        current = paragraph
      } else {
        current = candidate
      }
    }
    if (current) {
      chunks.push({ title: section.title, body: current, level: section.level })
    }
  }
  return chunks
}

async function listMarkdown(dir) {
  const entries = await readdir(dir, { withFileTypes: true }).catch(() => [])
  return entries
    .filter((entry) => entry.isFile() && entry.name.endsWith('.md'))
    .map((entry) => entry.name)
    .sort(stableCompare)
}

function matchesStatusFilter(status, raw, meta, filter) {
  if (filter == null || filter === false) return true
  if (typeof filter === 'function') return Boolean(filter(status, raw, meta))
  return String(status ?? '').trim().startsWith(String(filter).trim())
}

function resolveModule({ meta, fileName, prefixes, moduleRules, moduleFor }) {
  if (meta?.module) return String(meta.module).trim().toLowerCase()
  if (prefixes) {
    const matched = prefixes.find(([prefix]) => fileName.startsWith(prefix))
    if (matched) return String(matched[1]).trim().toLowerCase()
  }
  if (moduleRules) {
    const matched = moduleRules.find((rule) => Array.isArray(rule) && fileName.includes(rule[0]))
    if (matched) return String(matched[1]).trim().toLowerCase()
  }
  if (typeof moduleFor === 'function') {
    const resolved = moduleFor(fileName, meta)
    if (resolved) return String(resolved).trim().toLowerCase()
  }
  return 'general'
}

function resolveAudience(meta, defaults, documentAudience, docId) {
  if (meta?.audience != null) return normalizeStringList(meta.audience)
  if (documentAudience && Array.isArray(documentAudience[docId])) {
    return normalizeStringList(documentAudience[docId])
  }
  if (documentAudience && typeof documentAudience[docId] === 'string') {
    return normalizeStringList(documentAudience[docId])
  }
  return normalizeStringList(defaults)
}

function extractUnsupportedTriggers(text, triggerGroups) {
  const triggers = new Set()
  for (const group of triggerGroups ?? []) {
    for (const keyword of group) {
      if (keyword && text.includes(keyword)) triggers.add(keyword)
    }
  }
  if (triggers.size === 0) {
    triggers.add(text.slice(0, 8))
  }
  return [...triggers].sort(stableCompare)
}

async function buildHelpDocs({ config, rootDir, sanitize }) {
  const helpConfig = config.helpDocs
  if (!helpConfig || !helpConfig.dir) return { chunks: [], docs: [] }
  const dir = path.resolve(rootDir, helpConfig.dir)
  const maxChars = helpConfig.maxChunkChars ?? DEFAULT_MAX_CHUNK_CHARS
  const files = await listMarkdown(dir)
  const chunks = []
  const docs = []
  for (const file of files) {
    if (Array.isArray(helpConfig.ignore) && helpConfig.ignore.includes(file)) continue
    const raw = normalizeNewlines(await readFile(path.join(dir, file), 'utf8'))
    const { meta, body } = parseFrontmatter(raw)
    const status = meta.status ?? (/^- 状态：(.+)$/m.exec(body)?.[1] ?? '')
    if (!matchesStatusFilter(status, raw, meta, helpConfig.statusFilter)) continue
    const docId = meta.id ? String(meta.id).trim() : file.replace(/\.md$/, '')
    const title = sanitize.sanitizeForBusiness(
      (meta.title ?? /^#\s+(.+)$/m.exec(body)?.[1] ?? file).trim(),
    )
    const module = resolveModule({
      meta,
      fileName: docId,
      prefixes: helpConfig.modulePrefixes,
      moduleRules: helpConfig.moduleRules,
      moduleFor: helpConfig.moduleFor,
    })
    const audience = resolveAudience(meta, helpConfig.defaultAudience, helpConfig.audience, docId)
    docs.push({ docId, title, module, source: 'help', audience })
    const sections = splitByHeading(body, maxChars)
    sections.forEach((section, index) => {
      const id = `${docId}#${index + 1}`
      const content = sanitize.sanitizeForBusiness(section.body)
      if (!content) return
      const sectionTitle = sanitize.sanitizeForBusiness(section.title || title)
      chunks.push({
        id,
        docId,
        docTitle: title,
        sectionId: `section-${index + 1}`,
        sectionTitle,
        module,
        source: 'help',
        priority: Number(meta.priority ?? helpConfig.priority ?? 3),
        audience,
        content,
      })
    })
  }
  return { chunks, docs }
}

async function buildSpecDocs({ config, rootDir, sanitize, sanitizerConfig }) {
  const specConfig = config.specs
  if (!specConfig || !specConfig.dir) return { chunks: [], docs: [], approvedDocs: [] }
  const dir = path.resolve(rootDir, specConfig.dir)
  const maxChars = specConfig.maxChunkChars ?? DEFAULT_SPEC_CHUNK_CHARS
  const statusFilter = specConfig.statusFilter === undefined ? 'Approved' : specConfig.statusFilter
  const ignore = new Set(['index.md', ...(specConfig.ignore ?? [])])
  const skipSectionPatterns = specConfig.skipSectionPatterns ?? DEFAULT_DEPRIORITIZED_SPEC_SECTION
  const plannedLinePatterns = specConfig.plannedLinePatterns ?? DEFAULT_PLANNED_LINE
  const skipAcceptance = specConfig.skipAcceptanceCriteria !== false
  const minChars = specConfig.minChars ?? DEFAULT_MIN_SPEC_CHARS
  const files = await listMarkdown(dir)
  const chunks = []
  const docs = []
  const approvedDocs = []
  for (const file of files) {
    if (ignore.has(file)) continue
    const raw = normalizeNewlines(await readFile(path.join(dir, file), 'utf8'))
    const { meta, body } = parseFrontmatter(raw)
    const status = meta.status ?? (/^- 状态：(.+)$/m.exec(body)?.[1] ?? '')
    if (!matchesStatusFilter(status, raw, meta, statusFilter)) continue
    const docId = meta.id ? String(meta.id).trim() : file.replace(/\.md$/, '')
    const rawTitle = (meta.title ?? /^#\s+(.+)$/m.exec(body)?.[1] ?? file).trim()
    const title = sanitize.sanitizeForBusiness(rawTitle)
    const module = resolveModule({
      meta,
      fileName: docId,
      prefixes: specConfig.modulePrefixes,
      moduleRules: specConfig.moduleRules ?? specConfig.moduleRules,
      moduleFor: specConfig.moduleFor,
    })
    const audience = resolveAudience(meta, specConfig.defaultAudience, specConfig.audience, docId)
    docs.push({ docId, title, module, source: 'spec', audience })
    approvedDocs.push({ docId, rawTitle, meta, body, module, audience })
    const sections = splitByHeading(body, maxChars)
    sections.forEach((section, index) => {
      if (index === 0 && specConfig.skipMetadataSection !== false
          && /状态：|最近更新：|关联文档：/.test(section.body)) return
      if (skipSectionPatterns) {
        const patterns = Array.isArray(skipSectionPatterns) ? skipSectionPatterns : [skipSectionPatterns]
        if (patterns.some((pattern) => pattern.test(section.title))) return
      }
      if (skipAcceptance && (/^AC-\d+/.test(section.title) || /Given .*When .*Then|AC-\d/i.test(section.body))) {
        return
      }
      const planned = Array.isArray(plannedLinePatterns) ? plannedLinePatterns : [plannedLinePatterns]
      const stripped = normalizeNewlines(section.body)
        .split('\n')
        .filter((line) => !planned.some((pattern) => pattern.test(line)))
        .join('\n')
        .replace(/\n{3,}/g, '\n\n')
        .trim()
      const cleaned = sanitize.sanitizeForBusiness(stripped)
      if (cleaned.length < minChars) return
      const sectionTitle = sanitize.sanitizeForBusiness(section.title || title)
      chunks.push({
        id: `${docId}#${index + 1}`,
        docId,
        docTitle: title,
        sectionId: `section-${index + 1}`,
        sectionTitle,
        module,
        source: 'spec',
        priority: Number(meta.priority ?? specConfig.priority ?? 2),
        audience,
        content: cleaned,
      })
    })
  }
  return { chunks, docs, approvedDocs }
}

function extractBulletItems(text) {
  return text
    .split('\n')
    .map((line) => line.trim())
    .filter((line) => /^[-*]\s+/.test(line))
    .map((line) => line.replace(/^[-*]\s+/, '').trim())
    .filter(Boolean)
}

async function buildUnsupportedItems({ config, sanitize, approvedDocs }) {
  const unsupportedConfig = config.unsupported ?? {}
  const headingPatterns = Array.isArray(unsupportedConfig.headingPatterns)
    ? unsupportedConfig.headingPatterns
    : [unsupportedConfig.headingPatterns ?? DEFAULT_UNSUPPORTED_HEADINGS]
  const skipBullets = Array.isArray(unsupportedConfig.skipBulletPatterns)
    ? unsupportedConfig.skipBulletPatterns
    : [unsupportedConfig.skipBulletPatterns ?? DEFAULT_UNSUPPORTED_SKIP_BULLETS]
  const triggerGroups = unsupportedConfig.triggerGroups ?? []
  const items = []
  for (const doc of approvedDocs) {
    const lines = doc.body.split('\n')
    let inNonGoals = false
    let buffer = []
    const flush = () => {
      if (!inNonGoals) return
      for (const bullet of extractBulletItems(buffer.join('\n'))) {
        if (skipBullets.some((pattern) => pattern.test(bullet))) continue
        const text = sanitize.sanitizeForBusiness(bullet)
        if (!text) continue
        items.push({
          id: `${doc.docId}-${items.length + 1}`,
          docTitle: doc.title,
          module: doc.module,
          text,
          triggers: extractUnsupportedTriggers(text, triggerGroups),
        })
      }
      buffer = []
    }
    for (const line of lines) {
      if (/^#{1,4}\s+/.test(line)) {
        flush()
        const heading = line.replace(/^#{1,4}\s+/, '').trim()
        inNonGoals = headingPatterns.some((pattern) => pattern.test(heading))
        continue
      }
      if (inNonGoals) buffer.push(line)
    }
    flush()
  }
  for (const curated of unsupportedConfig.curated ?? []) {
    const text = sanitize.sanitizeForBusiness(curated.text ?? '')
    if (!text || items.some((existing) => existing.text === text)) continue
    items.push({
      id: curated.id ?? `curated-${items.length + 1}`,
      docTitle: curated.docTitle ?? '',
      module: curated.module ?? 'general',
      text,
      triggers: normalizeStringList(curated.triggers).length > 0
        ? normalizeStringList(curated.triggers).sort(stableCompare)
        : extractUnsupportedTriggers(text, triggerGroups),
    })
  }
  items.sort((a, b) => stableCompare(a.id, b.id))
  return items
}

async function buildGlossary({ config, rootDir, sanitize }) {
  const glossaryConfig = typeof config.glossary === 'string'
    ? { path: config.glossary }
    : (config.glossary ?? {})
  if (!glossaryConfig.path && typeof glossaryConfig.extractor !== 'function') return []
  let raw
  if (typeof glossaryConfig.extractor === 'function') {
    raw = await glossaryConfig.extractor({
      rootDir,
      readFile: (file) => readFile(path.resolve(rootDir, file), 'utf8'),
    })
  } else {
    const glossaryPath = path.resolve(rootDir, glossaryConfig.path)
    raw = await readFile(glossaryPath, 'utf8')
  }
  const entryPattern = glossaryConfig.pattern ?? DEFAULT_GLOSSARY_ENTRY
  const lines = normalizeNewlines(raw).split('\n')
  const terms = []
  for (let index = 0; index < lines.length; index += 1) {
    const match = entryPattern.exec(lines[index].trim())
    if (!match) continue
    const term = match[1].trim()
    const english = match[2].trim()
    let description = ''
    for (let i = index + 1; i < lines.length; i += 1) {
      const next = lines[i].trim()
      if (/^\*\*.+\*\*:\s*$/.test(next) || next.startsWith('#')) break
      if (next && !next.startsWith('_Avoid_')) {
        description = sanitize.sanitizeForBusiness(next)
        break
      }
    }
    if (description) {
      const termEntry = {
        id: slugify(term),
        term,
        english,
        description,
      }
      if (glossaryConfig.module) termEntry.module = glossaryConfig.module
      terms.push(termEntry)
    }
  }
  terms.sort((a, b) => stableCompare(a.id, b.id))
  return terms
}

async function buildRoutes({ config, rootDir, sanitize }) {
  let source = config.routes
  if (source && !Array.isArray(source) && typeof source !== 'function' && typeof source.extractor === 'function') {
    source = source.extractor
  }
  let rawRoutes
  if (typeof source === 'function') {
    rawRoutes = await source({
      rootDir,
      readFile: (file) => readFile(path.resolve(rootDir, file), 'utf8'),
      readdir: (dir) => readdir(path.resolve(rootDir, dir)),
      path,
    })
  } else if (Array.isArray(source)) {
    rawRoutes = source
  } else {
    rawRoutes = []
  }
  const seen = new Map()
  const routes = []
  for (const raw of rawRoutes ?? []) {
    if (!raw || !raw.path) continue
    const routePath = String(raw.path).trim().startsWith('/') ? String(raw.path).trim() : `/${String(raw.path).trim()}`
    if (seen.has(routePath)) {
      throw new Error(`Duplicate route: ${routePath}`)
    }
    const authorities = normalizeStringList(raw.authorities ?? raw.roles)
    const audience = normalizeStringList(raw.audience)
    const route = {
      path: routePath,
      title: String(raw.title ?? routePath),
      module: String(raw.module ?? routePath.split('/').filter(Boolean)[0] ?? 'general').trim().toLowerCase(),
      authorities: [...new Set(authorities)].sort(stableCompare),
      audience,
    }
    const suggested = normalizeStringList(raw.suggestedQuestions)
    if (suggested.length > 0) route.suggestedQuestions = suggested
    if (raw.dynamic === true) route.dynamic = true
    if (raw.public === true) route.public = true
    seen.set(routePath, route)
    routes.push(route)
  }
  routes.sort((a, b) => stableCompare(a.path, b.path))
  return routes
}

async function buildGuards({ config, sanitize }) {
  let source = config.guards
  if (source && !Array.isArray(source) && typeof source !== 'function' && typeof source.extractor === 'function') {
    source = source.extractor
  }
  let rawGuards
  if (typeof source === 'function') {
    rawGuards = await source({
      rootDir: config.__rootDir,
      readFile: (file) => readFile(path.resolve(config.__rootDir, file), 'utf8'),
      sanitize,
    })
  } else if (Array.isArray(source)) {
    rawGuards = source
  } else {
    rawGuards = []
  }
  const guards = []
  ;(rawGuards ?? []).forEach((raw, index) => {
    if (!raw || typeof raw.answer !== 'string') return
    const guard = {
      id: String(raw.id ?? `guard-${index + 1}`),
      module: String(raw.module ?? 'general').trim().toLowerCase(),
      triggers: [...new Set(normalizeStringList(raw.triggers))].sort(stableCompare),
      answer: sanitize.sanitizeForBusiness(raw.answer),
    }
    if (raw.triggerText != null) guard.triggerText = String(raw.triggerText)
    guards.push(guard)
  })
  guards.sort((a, b) => stableCompare(a.id, b.id))
  return guards
}

function assertCoverage({ config, help, spec, routes, glossary }) {
  const coverage = config.coverage ?? {}
  const errors = []
  const requiredDocs = coverage.requiredDocs ?? config.requiredDocs ?? []
  const requiredModules = coverage.requiredModules ?? config.requiredModules ?? []
  const requiredRoutes = coverage.requiredRoutes ?? config.requiredRoutes ?? []

  const helpIds = new Set(help.docs.map((doc) => doc.docId))
  for (const required of requiredDocs) {
    if (!helpIds.has(required)) {
      errors.push(`missing help document: ${required}`)
    }
  }
  const modules = new Set([...help.docs, ...spec.docs].map((doc) => doc.module))
  for (const required of requiredModules) {
    if (!modules.has(String(required).trim().toLowerCase())) {
      errors.push(`missing coverage for module: ${required}`)
    }
  }
  const routePaths = new Set(routes.map((route) => route.path))
  for (const required of requiredRoutes) {
    if (!routePaths.has(required)) {
      errors.push(`missing route: ${required}`)
    }
  }
  for (const prefix of coverage.forbiddenRoutePrefixes ?? []) {
    if (routes.some((route) => route.path.startsWith(prefix))) {
      errors.push(`forbidden route prefix exposed: ${prefix}`)
    }
  }
  if (new Set(routes.map((route) => route.path)).size !== routes.length) {
    errors.push('duplicate route paths')
  }
  const requireExplicitAuthorities = coverage.requireExplicitRouteAuthorities !== undefined
    ? coverage.requireExplicitRouteAuthorities
    : (config.requireExplicitRouteAuthorities !== undefined ? config.requireExplicitRouteAuthorities : true)
  if (requireExplicitAuthorities) {
    const publicRoutes = new Set(coverage.publicRoutes ?? config.publicRoutes ?? [])
    for (const route of routes) {
      if (route.authorities.length === 0 && route.public !== true && !publicRoutes.has(route.path)) {
        errors.push(`route missing explicit authorities: ${route.path}`)
      }
    }
  }
  if (coverage.requireGlossary && glossary.length === 0) {
    errors.push('glossary is empty')
  }
  if (errors.length > 0) {
    throw new Error(`KnowledgeBundle coverage check failed:\n- ${errors.join('\n- ')}`)
  }
  return routes.map(({ public: _public, ...rest }) => rest)
}

function assertPublicLanguage({ config, help, spec, routes, glossary, unsupported, guards, sanitize }) {
  const gate = config.languageGate
  const mode = typeof gate === 'object' && gate ? (gate.mode ?? 'zh-CN-strict') : (gate ?? 'zh-CN-strict')
  if (mode === 'off') return
  if (mode !== 'zh-CN-strict') {
    throw new Error(`Unknown language gate mode: ${mode}`)
  }
  const errors = []
  const check = (label, text) => {
    const found = sanitize.findDisallowedLatin(text)
    if (found.length > 0) {
      errors.push(`${label}: ${found.join(', ')}`)
    }
  }
  for (const doc of help.docs) check(`help title ${doc.docId}`, doc.title)
  for (const chunk of help.chunks) {
    check(`help ${chunk.id} title`, chunk.sectionTitle)
    check(`help ${chunk.id}`, chunk.content)
  }
  for (const doc of spec.docs) check(`spec title ${doc.docId}`, doc.title)
  for (const chunk of spec.chunks) {
    check(`spec ${chunk.id} title`, chunk.sectionTitle)
    check(`spec ${chunk.id}`, chunk.content)
  }
  for (const route of routes) check(`route ${route.path}`, route.title)
  for (const term of glossary) check(`glossary ${term.id}`, `${term.term} ${term.description}`)
  for (const item of unsupported) check(`unsupported ${item.id}`, item.text)
  for (const rule of guards) check(`guard ${rule.id}`, rule.answer)
  if (errors.length > 0) {
    throw new Error(`KnowledgeBundle language check failed (zh-CN-strict):\n- ${errors.join('\n- ')}`)
  }
}

export async function buildKnowledgeBundleArtifacts(config, rootDir = process.cwd()) {
  if (!config || !config.outDir) {
    throw new Error('knowledge.config.mjs must export { outDir, ... }')
  }
  const resolvedRoot = path.resolve(rootDir)
  const configWithRoot = { ...config, __rootDir: resolvedRoot }
  const sanitize = createSanitizer(configWithRoot)
  const [help, spec, glossary, rawRoutes, guards] = await Promise.all([
    buildHelpDocs({ config: configWithRoot, rootDir: resolvedRoot, sanitize }),
    buildSpecDocs({ config: configWithRoot, rootDir: resolvedRoot, sanitize }),
    buildGlossary({ config: configWithRoot, rootDir: resolvedRoot, sanitize }),
    buildRoutes({ config: configWithRoot, rootDir: resolvedRoot, sanitize }),
    buildGuards({ config: configWithRoot, sanitize }),
  ])
  const unsupported = await buildUnsupportedItems({
    config: configWithRoot,
    sanitize,
    approvedDocs: spec.approvedDocs,
  })
  const routes = assertCoverage({ config: configWithRoot, help, spec, routes: rawRoutes, glossary })
  const chunks = [...help.chunks, ...spec.chunks].sort((a, b) => {
    if (a.priority !== b.priority) return b.priority - a.priority
    return stableCompare(a.id, b.id)
  })
  assertPublicLanguage({
    config: configWithRoot,
    help,
    spec,
    routes,
    glossary,
    unsupported,
    guards,
    sanitize,
  })
  const bundle = {
    schemaVersion: 2,
    version: config.version ?? '1.0.0',
    generator: config.generator ?? '@cxl-ai/knowledge-bundle-cli',
    chunks,
    routes,
    glossary,
    unsupported,
    guards,
  }
  const payloadText = JSON.stringify(bundle)
  const compressed = gzipSync(Buffer.from(payloadText, 'utf8'), { level: 9, mtime: 0 })
  const bundleFile = 'knowledge-bundle.json.gz'
  const manifest = {
    version: bundle.version,
    generator: bundle.generator,
    bundleFile,
    chunkCount: chunks.length,
    helpDocCount: help.docs.length,
    specDocCount: spec.docs.length,
    routeCount: routes.length,
    glossaryCount: glossary.length,
    unsupportedCount: unsupported.length,
    guardCount: guards.length,
    bundleBytes: compressed.length,
    payloadBytes: Buffer.byteLength(payloadText, 'utf8'),
    sha256: sha256(payloadText),
  }
  return { bundle, payloadText, compressed, manifest, outDir: path.resolve(resolvedRoot, config.outDir) }
}

export async function buildKnowledgeBundle(config, rootDir = process.cwd()) {
  const artifacts = await buildKnowledgeBundleArtifacts(config, rootDir)
  await rm(artifacts.outDir, { recursive: true, force: true })
  await mkdir(artifacts.outDir, { recursive: true })
  await writeFile(path.join(artifacts.outDir, artifacts.manifest.bundleFile), artifacts.compressed)
  await writeFile(
    path.join(artifacts.outDir, 'manifest.json'),
    JSON.stringify(artifacts.manifest, null, 2) + '\n',
    'utf8',
  )
  return {
    outDir: artifacts.outDir,
    sha256: artifacts.manifest.sha256,
    bundle: artifacts.bundle,
    manifest: artifacts.manifest,
  }
}
