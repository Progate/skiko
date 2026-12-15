// skiko_smoke（wasm32-unknown-linux-musl の動的なプログラム）を、node の中の BrowserOS で走らせる。
// browser-os の conformance/linux.test.ts の runOnBrowserOS と同じ組み立て。
//
//   BROWSER_OS=<packages>/packages/browser-os \
//   tsx browseros/run-smoke.mts <out（libskiko.so・skiko_smoke のある所）> <sysroot の lib> <日本語の書体>
//
// ワーカーの入口は <out>/node-worker-entry.mjs に組む（browser-os の buildNodeWorkerEntry）。
import {readFileSync, writeFileSync} from 'node:fs'
import {join} from 'node:path'

const browserOs = process.env.BROWSER_OS
if (!browserOs) throw new Error('BROWSER_OS に packages/browser-os の場所を渡すこと')
const [, , outDir, sysLibDir, fontPath] = process.argv

const {buildNodeWorkerEntry} = await import(join(browserOs, 'scripts/build-node-worker.mjs'))
const workerEntry = join(outDir, 'node-worker-entry.mjs')
await buildNodeWorkerEntry(workerEntry)
const {BrowserOSMemoryFileSystem} = await import(join(browserOs, 'src/fs/memory'))
const {createNodeWorkerFactory} = await import(join(browserOs, 'src/node'))
const {BrowserOS} = await import(join(browserOs, 'src/process/kernel'))

const lib = '/usr/lib/wasm32-linux-musl'
const files: Record<string, Uint8Array | string> = {
  '/work/skiko_smoke': readFileSync(join(outDir, 'skiko_smoke')),
  [`${lib}/libskiko.so`]: readFileSync(join(outDir, 'libskiko.so')),
  '/work/font.otf': readFileSync(fontPath),
  '/tmp/.keep': '',
}
for (const name of ['libc.so', 'libc++.so', 'libc++abi.so', 'libunwind.so', 'libatomic.so']) {
  files[`${lib}/${name}`] = readFileSync(join(sysLibDir, name))
}
const fs = new BrowserOSMemoryFileSystem({files})
fs.chmod('/work/skiko_smoke', 0o755)
const os = new BrowserOS({fs, cwd: '/tmp', env: {HOME: '/tmp'}, createWorker: createNodeWorkerFactory({entry: workerEntry})})
const started = performance.now()
const child = os.spawn('/work/skiko_smoke', {args: ['/tmp/smoke.png', '/work/font.otf']})
let output = ''
const decoder = new TextDecoder()
child.onOutput((chunk: Uint8Array) => (output += decoder.decode(chunk, {stream: true})))
child.stdin.close()
const code = await child.exited
console.log(output)
console.log(`exit ${code} (${Math.round(performance.now() - started)} ms)`)
try {
  const png = fs.readAll('/tmp/smoke.png')!
  writeFileSync(join(outDir, 'smoke.png'), png)
  console.log(`saved ${join(outDir, 'smoke.png')} (${png.length} bytes)`)
} catch (error) {
  console.log(`no png: ${error}`)
}
os.dispose()
process.exit(code === 0 ? 0 : 1)
