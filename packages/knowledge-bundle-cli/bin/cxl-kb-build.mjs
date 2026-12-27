#!/usr/bin/env node
import path from 'node:path'
import { pathToFileURL } from 'node:url'
import { buildKnowledgeBundle } from '../src/index.mjs'

const configArg = process.argv[2] || 'knowledge.config.mjs'
const configPath = path.resolve(process.cwd(), configArg)
const loaded = await import(pathToFileURL(configPath).href)
const config = loaded.default ?? loaded.config

await buildKnowledgeBundle(config, path.dirname(configPath))
