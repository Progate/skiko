package org.jetbrains.skia

// wasmWasi では commonMain の `@ExternalSymbolName("x") external fun` を、ビルドの段で
// `@WasmImport("skiko", "x")` に書き換えてから組む（browseros/build-kotlin-wasi.mjs）。
// この注釈は書き換え後のソースでは使われないが、expect の相手として要る
actual annotation class ExternalSymbolName(actual val name: String)

internal actual fun <R> commonSynchronized(lock: Any, block: () -> R) {
    block()
}

actual class Pattern constructor(regex: String) {
    private val _regex = Regex(regex)

    actual fun split(input: CharSequence): Array<String> = _regex.split(input).toTypedArray()
    actual fun matcher(input: CharSequence): Matcher = Matcher(_regex, input)
}

actual class Matcher constructor(private val regex: Regex, private val input: CharSequence) {
    private val matches: Boolean by lazy { regex.matches(input) }
    private val groups: MatchGroupCollection? by lazy { regex.matchEntire(input)?.groups }

    actual fun group(ix: Int): String? = groups?.get(ix)?.value
    actual fun matches(): Boolean = matches
}

// TODO: LANG などの環境変数から取る（WASI の environ_get が要る）
actual fun defaultLanguageTag(): String = "en-US"

actual fun compilePattern(regex: String): Pattern = Pattern(regex)
