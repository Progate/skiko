package org.jetbrains.skiko

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.PixelGeometry

/**
 * wasmWasi には画面が無い。Compose は SkiaLayer を使わず、Raster の Surface に描く
 * （ComposeScene を直に回す）。窓は BrowserOS の windowserver につなぐ段で足す
 */
actual open class SkiaLayer {
    actual var renderApi: GraphicsApi = GraphicsApi.SOFTWARE_FAST
    actual val contentScale: Float get() = 1f
    actual val pixelGeometry: PixelGeometry get() = PixelGeometry.UNKNOWN
    actual var fullscreen: Boolean = false
    actual var transparency: Boolean = false
    actual val component: Any? get() = null
    actual var renderDelegate: SkikoRenderDelegate? = null
    actual fun attachTo(container: Any) {}
    actual fun detach() {}
    actual fun needRedraw() {}
    internal actual fun draw(canvas: Canvas) {
        renderDelegate?.onRender(canvas, 0, 0, currentNanoTime())
    }
}
