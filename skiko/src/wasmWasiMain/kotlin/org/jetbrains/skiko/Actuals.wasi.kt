package org.jetbrains.skiko

import kotlin.time.TimeSource

// BrowserOS は Linux と同じ形の OS
actual val hostOs: OS = OS.Linux

actual val hostArch: Arch = Arch.Unknown

actual val hostId by lazy { "${hostOs.id}-${hostArch.id}" }

actual val kotlinBackend: KotlinBackend
    get() = KotlinBackend.Wasm

actual val currentSystemTheme: SystemTheme
    get() = SystemTheme.UNKNOWN

internal actual inline fun <R> maybeSynchronized(lock: Any, block: () -> R): R = block()

private val startMark = TimeSource.Monotonic.markNow()

// WASI の clock_time_get（monotonic）から
actual fun currentNanoTime(): Long = startMark.elapsedNow().inWholeNanoseconds

// 窓・貼り付け板・カーソルは BrowserOS の windowserver につなぐまで何もしない
internal actual fun URIHandler_openUri(uri: String) {}

internal actual fun ClipboardManager_setText(text: String) {}

internal actual fun ClipboardManager_getText(): String? = null

internal actual fun ClipboardManager_hasText(): Boolean = false

actual typealias Cursor = String

internal actual fun getCursorById(id: PredefinedCursorsId): Cursor =
    when (id) {
        PredefinedCursorsId.DEFAULT -> "default"
        PredefinedCursorsId.CROSSHAIR -> "crosshair"
        PredefinedCursorsId.HAND -> "pointer"
        PredefinedCursorsId.TEXT -> "text"
    }

internal actual fun CursorManager_setCursor(component: Any, cursor: Cursor) {}

internal actual fun CursorManager_getCursor(component: Any): Cursor? = null

internal actual fun loadOpenGLLibrary() {}

// TODO: WASI の path_open・fd_read で読む（今は import を増やさないため未実装）
actual suspend fun loadBytesFromPath(path: String): ByteArray =
    throw UnsupportedOperationException("loadBytesFromPath is not supported on wasmWasi yet: $path")
