import test from 'node:test'
import assert from 'node:assert/strict'
import { mkdtemp, mkdir, writeFile, readFile, rm } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { buildKnowledgeBundle } from '../src/index.mjs'

async function createFixture(overrides = {}) {
  const root = await mkdtemp(path.join(os.tmpdir(), 'kb-cli-'))
  await mkdir(path.join(root, 'docs/help'), { recursive: true })
  await mkdir(path.join(root, 'docs/specs'), { recursive: true })
  await writeFile(path.join(root, 'docs/help/orders.md'), `---
module: orders
audience: [TENANT]
title: 订单管理帮助
---
# 订单管理帮助

## 创建订单

请先选择客户并填写商品数量，确认库存后提交订单。订单提交后进入待审核状态。

## 审核订单

审核人员核对金额与数量无误后点击通过，审核记录会保留在操作日志中。
`)
  await writeFile(path.join(root, 'docs/help/warehouse.md'), `---
module: warehouse
audience: [DISTRIBUTOR]
title: 仓储管理帮助
---
# 仓储管理帮助

## 入库流程

货物到达仓库后登记入库单并核对批次数量，确认无误后完成入库操作。
`)
  await writeFile(path.join(root, 'docs/specs/orders-spec.md'), `---
status: Approved
module: orders
audience: [TENANT]
---
# 订单规格说明

## 背景与目标

订单模块支持创建、审核与关闭订单。

## 订单流程

订单创建后需要经过审核，审核通过后进入履约阶段，履约完成后自动关闭订单。

## 非目标

- 不支持批量导入历史订单
- 二期规划支持自动审批
`)
  await writeFile(path.join(root, 'docs/specs/draft-spec.md'), `---
status: Draft
module: warehouse
---
# 草稿规格说明

## 流程

草稿中的内容不应被导入到知识包内。
`)
  await writeFile(path.join(root, 'GLOSSARY.md'), `# 术语表

**订单 (Order)**:
订单是客户提交的购买请求记录。
_Avoid_: 单据

**库存 (Stock)**:
库存表示仓库中当前可用的商品数量。
`)
  const config = {
    outDir: 'dist/kb',
    version: '1.2.3',
    helpDocs: {
      dir: 'docs/help',
      maxChunkChars: 80,
    },
    specs: {
      dir: 'docs/specs',
      maxChunkChars: 120,
    },
    glossary: { path: 'GLOSSARY.md' },
    unsupported: {
      triggerGroups: [['批量导入'], ['自动审批']],
    },
    routes: [
      { path: '/orders', title: '订单列表', module: 'orders', authorities: ['ORDER_VIEW'], audience: ['TENANT'], suggestedQuestions: ['如何创建订单？'] },
      { path: '/', title: '工作台', module: 'dashboard', authorities: [], public: true },
    ],
    guards: [
      { id: 'guard-1', module: 'orders', triggers: ['审核', '金额'], answer: '金额填写有误时请核对订单明细后重新提交。' },
    ],
    coverage: {
      requiredDocs: ['orders', 'warehouse'],
      requiredModules: ['orders', 'warehouse'],
      requiredRoutes: ['/', '/orders'],
      requireExplicitRouteAuthorities: true,
    },
    languageGate: 'zh-CN-strict',
    sanitize: {
      allowedLatin: ['ORDER'],
    },
    ...overrides,
  }
  return { root, config }
}

test('builds deterministic bundle with slices, audience, glossary, unsupported and guards', async () => {
  const { root, config } = await createFixture()
  try {
    const first = await buildKnowledgeBundle(config, root)
    const firstBundleGz = await readFile(path.join(first.outDir, 'knowledge-bundle.json.gz'))
    const firstManifest = await readFile(path.join(first.outDir, 'manifest.json'), 'utf8')

    const second = await buildKnowledgeBundle(config, root)
    const secondBundleGz = await readFile(path.join(second.outDir, 'knowledge-bundle.json.gz'))
    const secondManifest = await readFile(path.join(second.outDir, 'manifest.json'), 'utf8')

    assert.equal(first.sha256, second.sha256)
    assert.deepEqual(firstBundleGz, secondBundleGz)
    assert.equal(firstManifest, secondManifest)

    const bundle = first.bundle
    assert.equal(bundle.schemaVersion, 2)
    assert.equal(bundle.version, '1.2.3')
    assert.ok(bundle.chunks.length >= 4)
    assert.ok(bundle.chunks.some((chunk) => chunk.source === 'help' && chunk.audience.includes('TENANT')))
    assert.ok(bundle.chunks.some((chunk) => chunk.source === 'help' && chunk.audience.includes('DISTRIBUTOR')))
    assert.ok(bundle.chunks.every((chunk) => chunk.source !== 'spec' || !chunk.docId.includes('draft')))
    assert.ok(bundle.chunks.some((chunk) => chunk.content.length <= 80))

    assert.deepEqual(bundle.routes.map((route) => route.path), ['/', '/orders'])
    assert.equal(bundle.routes.find((route) => route.path === '/').public, undefined)
    assert.equal(bundle.guards[0].answer, '金额填写有误时请核对订单明细后重新提交。')
    assert.equal(bundle.glossary.length, 2)
    assert.ok(bundle.unsupported.some((item) => item.text.includes('批量导入')))
    assert.ok(!bundle.unsupported.some((item) => item.text.includes('二期规划')))
    assert.equal(first.manifest.sha256, second.manifest.sha256)
    assert.equal(first.manifest.chunkCount, bundle.chunks.length)
  } finally {
    await rm(root, { recursive: true, force: true })
  }
})

test('sanitizes technical tokens and supports custom replacement dictionary', async () => {
  const { root, config } = await createFixture({
    helpDocs: {
      dir: 'docs/help',
      maxChunkChars: 400,
      modulePrefixes: [['orders', 'orders'], ['warehouse', 'warehouse']],
    },
    specs: { dir: 'docs/specs', statusFilter: 'Approved' },
    glossary: { path: 'GLOSSARY.md' },
    languageGate: 'off',
    sanitize: {
      replacements: [[/\bLegacy\b/gi, '旧版']],
    },
  })
  await writeFile(path.join(root, 'docs/help/orders.md'), `# 订单管理帮助

## 接口说明

请调用 GET /api/orders/list 并检查 order_item 表，Legacy 字段已经移除。系统使用 SQL 查询后返回结果。
`)
  try {
    const result = await buildKnowledgeBundle(config, root)
    const chunk = result.bundle.chunks.find((item) => item.docId === 'orders' && item.source === 'help')
    assert.ok(chunk)
    assert.match(chunk.content, /旧版/)
    assert.doesNotMatch(chunk.content, /order_item|SELECT|GET \/api|Legacy/)
  } finally {
    await rm(root, { recursive: true, force: true })
  }
})

test('blocks build when coverage or explicit route authorities fail', async () => {
  const { root, config } = await createFixture()
  try {
    await assert.rejects(
      () => buildKnowledgeBundle({ ...config, coverage: { ...config.coverage, requiredDocs: ['missing-doc'] } }, root),
      /missing help document: missing-doc/,
    )
    await assert.rejects(
      () => buildKnowledgeBundle({
        ...config,
        routes: [{ path: '/workspace', title: '管理台', module: 'orders', authorities: [] }],
      }, root),
      /route missing explicit authorities: \/workspace/,
    )
  } finally {
    await rm(root, { recursive: true, force: true })
  }
})

test('blocks build under zh-CN-strict language gate and can be turned off', async () => {
  const { root, config } = await createFixture()
  try {
    await assert.rejects(
      () => buildKnowledgeBundle({
        ...config,
        routes: [
          ...config.routes,
          { path: '/pending', title: '待办 Pending 列表', module: 'orders', authorities: ['ORDER_VIEW'] },
        ],
        languageGate: 'zh-CN-strict',
        sanitize: { allowedLatin: [] },
      }, root),
      /language check failed/,
    )
    const result = await buildKnowledgeBundle({
      ...config,
      routes: [
        ...config.routes,
        { path: '/pending', title: '待办 Pending 列表', module: 'orders', authorities: ['ORDER_VIEW'] },
      ],
      languageGate: 'off',
    }, root)
    assert.ok(result.bundle.chunks.length > 0)
  } finally {
    await rm(root, { recursive: true, force: true })
  }
})

test('supports function extractors for routes and guards', async () => {
  const { root, config } = await createFixture({
    routes: async () => [
      { path: '/orders', title: '订单列表', module: 'orders', authorities: ['ORDER_VIEW'] },
    ],
    guards: async () => [
      { id: 'guard-custom', module: 'orders', triggers: ['拦截'], answer: '该操作被规则拦截时请联系管理员处理。' },
    ],
    coverage: { requiredDocs: ['orders'], requiredModules: ['orders'], requiredRoutes: ['/orders'] },
  })
  try {
    const result = await buildKnowledgeBundle(config, root)
    assert.equal(result.bundle.routes.length, 1)
    assert.equal(result.bundle.guards[0].id, 'guard-custom')
  } finally {
    await rm(root, { recursive: true, force: true })
  }
})
