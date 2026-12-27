import { createHash } from 'node:crypto'
import { gzipSync } from 'node:zlib'
import { mkdir, writeFile } from 'node:fs/promises'
import path from 'node:path'

/**
 * 配置驱动的 KnowledgeBundle 编译器骨架（后续从 ld-car-dealership-erp/scripts/build-knowledge-bundle.mjs 迁入核心切片、清洗与门禁逻辑）。
 */
export async function buildKnowledgeBundle(config, rootDir = process.cwd()) {
  if (!config || !config.outDir) {
    throw new Error('knowledge.config.mjs must export { outDir, ... }')
  }
  const bundle = {
    version: config.version ?? '1.0.0',
    chunks: [],
    routes: config.routes ?? [],
    glossary: [],
    unsupported: config.unsupported ?? [],
    guards: config.guards ?? [],
  }
  const payload = JSON.stringify(bundle)
  const gzipped = gzipSync(Buffer.from(payload, 'utf8'), { level: 9, mtime: 0 })
  const sha256 = createHash('sha256').update(payload, 'utf8').digest('hex')

  const outDir = path.resolve(rootDir, config.outDir)
  await mkdir(outDir, { recursive: true })
  await writeFile(path.join(outDir, 'knowledge-bundle.json.gz'), gzipped)
  await writeFile(
    path.join(outDir, 'manifest.json'),
    JSON.stringify(
      {
        version: bundle.version,
        sha256,
        payloadBytes: Buffer.byteLength(payload, 'utf8'),
        bundleBytes: gzipped.byteLength,
        chunkCount: bundle.chunks.length,
        routeCount: bundle.routes.length,
      },
      null,
      2,
    ) + '\n',
    'utf8',
  )
  return { outDir, sha256 }
}
