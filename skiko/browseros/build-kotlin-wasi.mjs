#!/usr/bin/env node
// skiko の Kotlin 側を wasmWasi（WasmGC）の klib に組む。
//
// commonMain の `@ExternalSymbolName("x") external fun` は wasmJs では `@JsName` になり、
// import-generator が `@WasmImport("./skiko.mjs", "x")` を足す。wasmWasi では同じ役を
// wasi-import-plugin（IR のプラグイン）が `@WasmImport("skiko", "x")` で受け持つ。
// ただ FIR の検査（WASI_EXTERNAL_FUNCTION_WITHOUT_IMPORT）がプラグインより先に走るので、
// commonMain の写しの各ファイルにその Suppress を足してから組む（commonMain 自体は変えない）。
// ソースで `@WasmImport` に書き換えないのは、commonMain の段では NativePointer が expect の
// 型のままで、`@WasmImport` の型の検査を通らないため。import の名前は libskiko.so の export と
// 同じ（org_jetbrains_*）。
//
// 使い方:
//   node browseros/build-kotlin-wasi.mjs --kotlin-home <kotlinc> --out <dir> \
//     --lib <kotlinx-coroutines-core-wasm-wasi.klib> --lib <atomicfu-wasm-wasi.klib>
// 出力: <out>/skiko-wasm-wasi.klib（展開した形のディレクトリ）

import { spawnSync } from 'node:child_process'
import { cpSync, mkdirSync, readdirSync, readFileSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const skikoDir = resolve(here, '..')

const args = process.argv.slice(2)
const opt = (name) => {
  const i = args.indexOf(name)
  return i >= 0 ? args[i + 1] : undefined
}
const opts = (name) => args.flatMap((a, i) => (a === name ? [args[i + 1]] : []))

const kotlinHome = opt('--kotlin-home') ?? process.env.KOTLIN_HOME
const out = resolve(opt('--out') ?? join(skikoDir, 'build', 'wasi'))
const libs = opts('--lib')
if (!kotlinHome) throw new Error('--kotlin-home（kotlinc の展開先）が要る')

const ktFiles = (dir) =>
  readdirSync(dir, { recursive: true })
    .map((f) => join(dir, f))
    .filter((f) => f.endsWith('.kt') && statSync(f).isFile())

// IR のプラグイン（wasi-import-plugin）を、使うコンパイラの版に合わせて組む
const javaHome = process.env.JAVA_HOME
const pluginDir = join(out, 'wasi-import-plugin')
rmSync(pluginDir, { recursive: true, force: true })
{
  const r = spawnSync(
    join(kotlinHome, 'bin', 'kotlinc-jvm'),
    ['-nowarn', '-cp', join(kotlinHome, 'lib', 'kotlin-compiler.jar'), '-d', pluginDir,
      ...ktFiles(join(here, 'wasi-import-plugin', 'src'))],
    { stdio: 'inherit', env: { ...process.env, JAVA_HOME: javaHome } },
  )
  if (r.status !== 0) process.exit(r.status ?? 1)
  cpSync(join(here, 'wasi-import-plugin', 'resources'), pluginDir, { recursive: true })
}

// commonMain・nativeJsMain の写しを作り、external を持つファイルに Suppress を足す
const SUPPRESS = 'WASI_EXTERNAL_FUNCTION_WITHOUT_IMPORT'
let touched = 0
const genCopy = (sourceSet) => {
  const dest = join(out, 'gen', sourceSet)
  rmSync(dest, { recursive: true, force: true })
  mkdirSync(dest, { recursive: true })
  cpSync(join(skikoDir, 'src', sourceSet, 'kotlin'), dest, { recursive: true })
  for (const f of ktFiles(dest)) {
    const src = readFileSync(f, 'utf8')
    if (!/\bexternal fun\b/.test(src)) continue
    touched++
    const next = /@file:Suppress\(/.test(src)
      ? src.replace(/@file:Suppress\(/, `@file:Suppress("${SUPPRESS}", `)
      : `@file:Suppress("${SUPPRESS}")\n${src}`
    writeFileSync(f, next)
  }
  return dest
}
const genCommon = genCopy('commonMain')
const genNativeJs = genCopy('nativeJsMain')
console.log(`added @file:Suppress to ${touched} files`)

const fragments = [
  { name: 'commonMain', dir: genCommon, refines: [] },
  { name: 'nativeJsMain', dir: genNativeJs, refines: ['commonMain'] },
  { name: 'wasmWasiMain', dir: join(skikoDir, 'src', 'wasmWasiMain', 'kotlin'), refines: ['nativeJsMain'] },
]

const stdlib = join(kotlinHome, 'lib', 'kotlin-stdlib-wasm-wasi.klib')
const argv = [
  '-Xwasm-target=wasm-wasi',
  '-Xmulti-platform',
  '-Xexpect-actual-classes',
  '-opt-in=kotlin.wasm.ExperimentalWasmInterop',
  '-nowarn',
  `-Xplugin=${pluginDir}`,
  '-P', 'plugin:org.jetbrains.skiko.wasi.imports:module=skiko',
  '-libraries', [stdlib, ...libs].join(':'),
  '-ir-output-dir', join(out, 'skiko-wasm-wasi.klib'),
  '-ir-output-name', 'skiko',
  '-Xir-module-name=skiko',
  '-nopack',
  `-Xfragments=${fragments.map((f) => f.name).join(',')}`,
  ...fragments.flatMap((f) => f.refines.map((r) => `-Xfragment-refines=${f.name}:${r}`)),
]
for (const f of fragments) {
  for (const file of ktFiles(f.dir)) {
    argv.push(`-Xfragment-sources=${f.name}:${file}`, file)
  }
}
mkdirSync(out, { recursive: true })
const argFile = join(out, 'kotlinc.args')
writeFileSync(argFile, argv.map((a) => JSON.stringify(a)).join('\n'))
const r = spawnSync(join(kotlinHome, 'bin', 'kotlinc-wasm'), [`@${argFile}`], { stdio: 'inherit' })
process.exit(r.status ?? 1)
