#!/usr/bin/env node
/**
 * Skiko の C++ の層（Skia とネイティブのブリッジ）を、BrowserOS のターゲット
 * wasm32-unknown-linux-musl の共有ライブラリ libskiko.so として組む。
 * Kotlin（wasmWasi）からは `@WasmImport("skiko", "<名前>")` で呼ぶ想定。
 *
 *   1. ツールチェーン（clang・sysroot）を browser-system-libs の sdk() で用意する
 *   2. Skia（gradle.properties の dependencies.skia が指す JetBrains/skia）と、
 *      使う third_party だけを取る
 *   3. Skia を Skia 自身の GN で静的に組む（CPU のラスターだけ。GL・Ganesh は切る）
 *   4. ブリッジ（src/commonMain/cpp/common・src/nativeJsMain/cpp・埋め込みの Roboto）を
 *      ninja で -fPIC のまま組み、-shared で libskiko.so にリンクする
 *
 * 使い方:
 *   BROWSER_SYSTEM_LIBS=<packages>/packages/browser-system-libs \
 *   BROWSER_HOST_LLVM=<host-llvm>/build \
 *   node browseros/build.mjs --out <作業場> [--toolchain <sdk() の置き場>] [--test]
 *
 *   --test を付けると、.so の export を直接呼んで矩形と文字を描き、PNG に書く
 *   小さな実行ファイル（skiko_smoke）も組む。
 *
 * 出来るもの: <作業場>/out/libskiko.so（--test なら <作業場>/out/skiko_smoke も）
 */
import {execFileSync} from 'node:child_process'
import {chmodSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync} from 'node:fs'
import {cpus} from 'node:os'
import {dirname, join, relative, resolve} from 'node:path'
import {fileURLToPath} from 'node:url'

const here = dirname(fileURLToPath(import.meta.url))
const skikoDir = resolve(here, '..') // skiko/

const args = process.argv.slice(2)
const option = (name) => {
  const i = args.indexOf(name)
  return i >= 0 ? args[i + 1] : undefined
}
const work = resolve(option('--out') ?? join(process.cwd(), 'skiko-browseros'))
const withTest = args.includes('--test')

const run = (command, commandArgs, options = {}) => {
  console.log(`$ ${[command, ...commandArgs].join(' ')}`)
  execFileSync(command, commandArgs, {stdio: 'inherit', ...options})
}

// ---------------------------------------------------------------------------
// 1. ツールチェーン
// ---------------------------------------------------------------------------
const systemLibs = process.env.BROWSER_SYSTEM_LIBS
if (!systemLibs || !existsSync(join(systemLibs, 'sdk.mjs'))) {
  throw new Error('BROWSER_SYSTEM_LIBS に packages/browser-system-libs の場所を渡すこと')
}
const {sdk, ensureWasiSdk} = await import(join(systemLibs, 'sdk.mjs'))
// --toolchain で、前に sdk() で用意した置き場を使い回せる（sysroot の組み立てに数分かかる）
const toolRoot = resolve(option('--toolchain') ?? join(work, 'toolchain'))
const tools = sdk({wasiSdk: ensureWasiSdk({buildRoot: toolRoot}), buildRoot: toolRoot})

// GN と ninja に渡す包み。的・sysroot・スレッド版（BrowserOS の libc.so は共有メモリの 1 本だけ）
const tc = join(work, 'tc')
mkdirSync(tc, {recursive: true})
const wrap = (name, tool, flags) => {
  const file = join(tc, name)
  writeFileSync(file, `#!/bin/sh\nexec ${tool} ${flags.join(' ')} "$@"\n`)
  chmodSync(file, 0o755)
  return file
}
const targetFlags = [...tools.cflags, '-fwasm-exceptions', '-matomics', '-mbulk-memory']
const cc = wrap('cc', tools.cc, targetFlags)
const cxx = wrap('cxx', tools.cxx, targetFlags)
const ar = wrap('ar', tools.ar, [])

// ---------------------------------------------------------------------------
// 2. Skia と third_party
// ---------------------------------------------------------------------------
// gradle.properties の dependencies.skia（m132-a00c390e98-1）は JetBrains/skia-pack の版で、
// skia-pack はその短い SHA の JetBrains/skia を組む。浅く取るには全桁が要るのでここに書く
const SKIA_COMMITS = {
  'm132-a00c390e98-1': 'a00c390e98b1a8741f11774c742ff60d767365ac',
}
const skiaVersion = readFileSync(join(skikoDir, 'gradle.properties'), 'utf8').match(/^dependencies\.skia=(\S+)$/m)[1]
const skiaRevision = SKIA_COMMITS[skiaVersion]
if (!skiaRevision) throw new Error(`dependencies.skia=${skiaVersion} の JetBrains/skia の SHA を SKIA_COMMITS に足すこと`)
const skiaDir = join(work, 'skia')

const shallowFetch = (dir, url, revision) => {
  if (existsSync(join(dir, '.git'))) {
    const head = execFileSync('git', ['-C', dir, 'rev-parse', 'HEAD'], {encoding: 'utf8'}).trim()
    if (head === revision) return
    rmSync(dir, {recursive: true, force: true})
  }
  mkdirSync(dir, {recursive: true})
  run('git', ['-C', dir, 'init', '-q'])
  run('git', ['-C', dir, 'remote', 'add', 'origin', url])
  run('git', ['-C', dir, 'fetch', '-q', '--depth', '1', 'origin', revision])
  run('git', ['-C', dir, 'checkout', '-q', 'FETCH_HEAD'])
}

shallowFetch(skiaDir, 'https://github.com/JetBrains/skia', skiaRevision)

// skia の DEPS のうち、組むのに使うものだけを取る
const externals = ['expat', 'freetype', 'harfbuzz', 'icu', 'libjpeg-turbo', 'libpng', 'libwebp', 'wuffs', 'zlib']
const skiaDeps = readFileSync(join(skiaDir, 'DEPS'), 'utf8')
for (const name of externals) {
  const m = skiaDeps.match(new RegExp(`"third_party/externals/${name}"\\s*:\\s*"([^@"]+)@([0-9a-f]+)"`))
  if (!m) throw new Error(`skia の DEPS に ${name} が無い`)
  shallowFetch(join(skiaDir, 'third_party', 'externals', name), m[1], m[2])
}
if (!existsSync(join(skiaDir, 'bin', 'gn'))) run('python3', [join(skiaDir, 'bin', 'fetch-gn')], {cwd: skiaDir})

// target_os="linux" と target_cpu="wasm" を両立させる（Skia は wasm なら target_os を
// "wasm" に決め打ちする）
const buildConfig = join(skiaDir, 'gn', 'BUILDCONFIG.gn')
const buildConfigText = readFileSync(buildConfig, 'utf8')
const pinned = 'if (target_cpu == "wasm") {\n  target_os = "wasm"'
if (buildConfigText.includes(pinned)) {
  writeFileSync(buildConfig, buildConfigText.replace(pinned, 'if (target_cpu == "wasm" && target_os == "") {\n  target_os = "wasm"'))
}

// ---------------------------------------------------------------------------
// 3. Skia を GN で組む
// ---------------------------------------------------------------------------
const skiaOut = join(skiaDir, 'out', 'browseros')
mkdirSync(skiaOut, {recursive: true})
const gnString = (value) => JSON.stringify(value)
// skia-pack（script/build.py）の wasm の設定から、GL と emscripten の旗を除いたもの
const skiaArgs = {
  target_os: 'linux',
  target_cpu: 'wasm',
  is_official_build: true,
  is_component_build: false,
  cc,
  cxx,
  ar,
  // 共有ライブラリに入れるので全体を -fPIC。setjmp/longjmp は wasm の例外で（libpng・libjpeg）
  extra_cflags: ['-fPIC', '-DSK_DISABLE_LEGACY_SHADERCONTEXT', '-mllvm', '-wasm-enable-sjlj'],
  extra_cflags_cc: ['-fno-exceptions', '-fno-rtti'],
  // GPU は後で足す。今は CPU のラスターだけ
  skia_use_gl: false,
  skia_enable_ganesh: false,
  skia_enable_graphite: false,
  skia_use_vulkan: false,
  skia_use_webgl: false,
  skia_use_webgpu: false,
  skia_use_angle: false,
  skia_use_fontconfig: false,
  skia_use_x11: false,
  skia_use_perfetto: false,
  skia_use_partition_alloc: false,
  skia_use_system_expat: false,
  skia_use_system_freetype2: false,
  skia_use_system_harfbuzz: false,
  skia_use_system_icu: false,
  skia_use_system_libjpeg_turbo: false,
  skia_use_system_libpng: false,
  skia_use_system_libwebp: false,
  skia_use_system_zlib: false,
  skia_enable_tools: false,
  skia_enable_pdf: false,
  skia_use_dng_sdk: false,
  skia_use_lua: false,
  skia_use_piex: false,
  skia_use_libavif: false,
  skia_use_libjxl_decode: false,
  skia_use_libgrapheme: false,
  skia_use_fontations: false,
  skia_pdf_subset_harfbuzz: false,
  skia_use_icu: true,
  skia_use_harfbuzz: true,
  skia_use_freetype: true,
  skia_use_expat: true, // svg が使う
  skia_use_wuffs: true,
  skia_use_zlib: true,
  skia_use_libjpeg_turbo_decode: true,
  skia_use_libjpeg_turbo_encode: true,
  skia_use_libpng_decode: true,
  skia_use_libpng_encode: true,
  skia_use_libwebp_decode: true,
  skia_use_libwebp_encode: true,
  skia_enable_fontmgr_custom_directory: false,
  skia_enable_fontmgr_custom_embedded: true,
  skia_enable_fontmgr_custom_empty: true,
  skia_enable_skottie: true,
  skia_enable_svg: true,
  skia_enable_skshaper: true,
  skia_enable_skparagraph: true,
  skia_enable_skunicode: true,
}
const gnArgs = Object.entries(skiaArgs)
  .map(([k, v]) => `${k} = ${Array.isArray(v) ? `[${v.map(gnString).join(', ')}]` : typeof v === 'string' ? gnString(v) : v}`)
  .join('\n')
writeFileSync(join(skiaOut, 'args.gn'), gnArgs + '\n')
run(join(skiaDir, 'bin', 'gn'), ['gen', relative(skiaDir, skiaOut)], {cwd: skiaDir})
const skiaTargets = ['skia', 'skshaper', 'skunicode', 'skparagraph', 'svg', 'skottie', 'sksg', 'skresources']
run('ninja', ['-C', skiaOut, ...skiaTargets])

// skiko の Gradle と同じく、出来た .a を全部リンクに渡す（--start-group で順は問わない）
const skiaLibs = readdirSync(skiaOut)
  .filter((name) => name.endsWith('.a'))
  .sort()
  .map((name) => join(skiaOut, name))

// Skia の公開の定義（SK_R32_SHIFT・ICU の名前の付け方など、見出しの中身が変わるもの）を
// Skia 自身の ninja から写す。Skia と食い違う定義（SK_GANESH・SK_GL など）を混ぜないため、
// skiko の Gradle の旗（skiaPreprocessorFlags）は使わない
const definesOf = (ninjaFile) => readFileSync(join(skiaOut, ninjaFile), 'utf8').match(/^defines = (.*)$/m)[1].split(/\s+/).filter(Boolean)
const skiaDefines = [
  ...new Set([
    ...definesOf('obj/modules/skparagraph/skparagraph.ninja'),
    ...definesOf('obj/modules/svg/svg.ninja'),
    ...definesOf('obj/modules/skottie/skottie.ninja'),
    // ICU の名前の付け方（U_LIB_SUFFIX_C_NAME=_skiko など）
    ...definesOf('obj/modules/skunicode/skunicode_icu.ninja'),
  ]),
].filter((d) => !/^-DSKIA_IMPLEMENTATION|^-DSK_.*_IMPLEMENTATION|^-DSKSHAPER_IMPLEMENTATION|^-DSKUNICODE_IMPLEMENTATION/.test(d))

// ---------------------------------------------------------------------------
// 4. ブリッジを組む
// ---------------------------------------------------------------------------
const src = join(skikoDir, 'src')
const listSources = (dir) => {
  const result = []
  for (const name of readdirSync(dir)) {
    const path = join(dir, name)
    if (statSync(path).isDirectory()) result.push(...listSources(path))
    else if (/\.(cc|cpp)$/.test(name)) result.push(path)
  }
  return result
}
const sources = [
  ...listSources(join(src, 'commonMain/cpp/common')),
  ...listSources(join(src, 'nativeJsMain/cpp')),
  // 既定の書体（Roboto）。jsWasmMain/cpp/wrapper.cc は emscripten の WebGL の文脈作りなので外す
  join(src, 'jsWasmMain/cpp/Roboto-Regular.ttf.cc'),
].sort()

// skiko の skiaHeadersDirs と同じ（ブリッジは "SkData.h" のように平たく読む）
const skiaHeaderDirs = [
  '',
  'include',
  'include/core',
  'include/gpu',
  'include/effects',
  'include/pathops',
  'include/utils',
  'include/codec',
  'include/svg',
  'modules/skottie/include',
  'modules/skparagraph/include',
  'modules/skshaper/include',
  'modules/skunicode/include',
  'modules/sksg/include',
  'modules/svg/include',
  'third_party/externals/harfbuzz/src',
  'third_party/icu',
  'third_party/externals/icu/source/common',
].map((d) => join(skiaDir, d))

const out = join(work, 'out')
mkdirSync(out, {recursive: true})
const cxxflags = [
  '-std=c++17',
  '-fPIC',
  '-O3',
  '-DNDEBUG',
  '-fno-exceptions',
  '-fno-rtti',
  // 出すのは SKIKO_EXPORT（visibility("default")）の C の関数だけ
  '-fvisibility=hidden',
  '-fvisibility-inlines-hidden',
  '-Wno-deprecated-declarations',
  '-DSKIKO_WASM',
  '-DSKIKO_BROWSEROS',
  // skiko の skiaPreprocessorFlags の共通部分のうち、Skia の組み方に依らないもの
  '-DSK_ALLOW_STATIC_GLOBAL_INITIALIZERS=1',
  '-DSK_FORCE_DISTANCE_FIELD_TEXT=0',
  '-DSK_GAMMA_APPLY_TO_A8',
  '-DSK_GAMMA_SRGB',
  '-DSK_SCALAR_TO_FLOAT_EXCLUDED',
  '-DSK_SUPPORT_OPENCL=0',
  ...skiaDefines,
  `-I${join(src, 'nativeJsMain/cpp')}`,
  `-I${join(src, 'jsWasmMain/cpp')}`,
  `-I${join(src, 'commonMain/cpp/common/include')}`,
  ...skiaHeaderDirs.map((d) => `-I${d}`),
]
const objOf = (source) => join(out, 'obj', relative(src, source).replace(/\.(cc|cpp)$/, '.o'))
const ninjaLines = [
  `cxx = ${cxx}`,
  `cxxflags = ${cxxflags.join(' ')}`,
  'rule cxx',
  '  command = $cxx -MMD -MF $out.d $cxxflags -c $in -o $out',
  '  depfile = $out.d',
  '  deps = gcc',
  '  description = CXX $out',
  'rule link',
  '  command = $cxx $ldflags $in $libs -o $out',
  '  description = LINK $out',
]
const objects = []
for (const source of sources) {
  const object = objOf(source)
  objects.push(object)
  ninjaLines.push(`build ${object}: cxx ${source}`)
}
const so = join(out, 'libskiko.so')
const exportsRsp = join(out, 'exports.rsp')
// libc++.so・libc.so は NEEDED に残し、世界の共有のものを使う。自分の定義へは
// -Bsymbolic で結ぶ（同じ名前のものが別の .so から横取りされないように）。
// -shared の wasm-ld は既定の可視性の名前を全部 export する（FreeType の FT_* など）ので、
// --no-export-dynamic にして、ブリッジの C の関数（exports.rsp）だけを出す
ninjaLines.push(`build objects: phony ${objects.join(' ')}`)
ninjaLines.push(`build ${so}: link ${objects.join(' ')} | ${skiaLibs.join(' ')} ${exportsRsp}`)
ninjaLines.push(`  ldflags = -shared -fPIC -Wl,-Bsymbolic -Wl,-soname,libskiko.so -Wl,--no-export-dynamic @${exportsRsp}`)
ninjaLines.push(`  libs = -Wl,--start-group ${skiaLibs.join(' ')} -Wl,--end-group`)
const targets = [so]
if (withTest) {
  const smoke = join(out, 'skiko_smoke')
  const smokeObject = join(out, 'obj', 'skiko_smoke.o')
  ninjaLines.push(`build ${smokeObject}: cxx ${join(here, 'smoke.cc')}`)
  ninjaLines.push(`build ${smoke}: link ${smokeObject} | ${so}`)
  // 呼び戻し（skiko_call*Callback）は実行ファイルが定義し、.so から見えるように出す
  ninjaLines.push(`  ldflags = -fPIC -Wl,--export-dynamic`)
  ninjaLines.push(`  libs = -L${out} -lskiko`)
  targets.push(smoke)
}
writeFileSync(join(out, 'build.ninja'), ninjaLines.join('\n') + '\n')
const jobs = String(cpus().length)
run('ninja', ['-C', out, '-j', jobs, 'objects'])

// ブリッジの .o が定義する C の関数（C++ の名前は _Z で始まる）を export にする
const bridgeObjects = objects.filter((object) => !object.endsWith('Roboto-Regular.ttf.o'))
const defined = execFileSync(tools.nm, ['--defined-only', '--extern-only', ...bridgeObjects], {
  encoding: 'utf8',
  maxBuffer: 64 * 1024 * 1024,
})
  .split('\n')
  .map((line) => line.trim().split(/\s+/))
  .filter((cols) => cols.length === 3 && cols[1] === 'T' && !cols[2].startsWith('_Z'))
  .map((cols) => cols[2])
const rsp = [...new Set(defined)].sort().map((name) => `-Wl,--export=${name}`).join('\n') + '\n'
if (!existsSync(exportsRsp) || readFileSync(exportsRsp, 'utf8') !== rsp) writeFileSync(exportsRsp, rsp)

run('ninja', ['-C', out, '-j', jobs, ...targets])
console.log(`built ${so}`)
