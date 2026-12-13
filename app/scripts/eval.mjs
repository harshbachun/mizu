// Run a throwaway experiment against the app's TypeScript modules:
//   node scripts/eval.mjs path/to/experiment.mjs
// The experiment default-exports async (load) => result; load('/src/...') imports a module.
import { createServer } from 'vite'
import { pathToFileURL } from 'node:url'
import { resolve } from 'node:path'

const server = await createServer({ server: { middlewareMode: true }, appType: 'custom', logLevel: 'error' })
try {
  const mod = await import(pathToFileURL(resolve(process.argv[2])).href)
  const out = await mod.default((p) => server.ssrLoadModule(p))
  if (out !== undefined) console.log(typeof out === 'string' ? out : JSON.stringify(out, null, 2))
} finally {
  await server.close()
}
