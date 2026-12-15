@file:OptIn(ExperimentalWasmInterop::class)

package org.jetbrains.skia.impl

internal actual class InteropScope actual constructor() {
    private val elements = mutableListOf<NativePointer>()
    private var callbacksInitialized = false

    actual fun toInterop(string: String?): InteropPointer =
        if (string != null) toInterop(convertToZeroTerminatedString(string)) else 0

    private fun alloc(bytes: Int): NativePointer {
        val data = _malloc(bytes)
        elements.add(data)
        return data
    }

    private fun toInterop(array: ByteArray?, copy: Boolean): InteropPointer =
        if (array != null && array.isNotEmpty()) alloc(array.size).also { if (copy) toWasm(it, array) } else 0

    actual fun toInterop(array: ByteArray?): InteropPointer = toInterop(array, true)
    actual fun toInteropForResult(array: ByteArray?): InteropPointer = toInterop(array, false)
    actual fun InteropPointer.fromInterop(result: ByteArray) = fromWasm(this, result)

    private fun toInterop(array: ShortArray?, copy: Boolean): InteropPointer =
        if (array != null && array.isNotEmpty()) alloc(array.size * 2).also { if (copy) toWasm(it, array) } else 0

    actual fun toInterop(array: ShortArray?): InteropPointer = toInterop(array, true)
    actual fun toInteropForResult(array: ShortArray?): InteropPointer = toInterop(array, false)
    actual fun InteropPointer.fromInterop(result: ShortArray) = fromWasm(this, result)

    private fun toInterop(array: IntArray?, copy: Boolean): InteropPointer =
        if (array != null && array.isNotEmpty()) alloc(array.size * 4).also { if (copy) toWasm(it, array) } else 0

    actual fun toInterop(array: IntArray?): InteropPointer = toInterop(array, true)
    actual fun toInteropForResult(array: IntArray?): InteropPointer = toInterop(array, false)
    actual fun InteropPointer.fromInterop(result: IntArray) = fromWasm(this, result)

    // wasm32 の .so では Long は 2 つの Int（下位が先）で並ぶ
    actual fun toInterop(array: LongArray?): InteropPointer {
        if (array == null || array.isEmpty()) return 0
        val data = alloc(array.size * 8)
        var address = data
        for (value in array) {
            skia_memSetInt(address, value.toInt())
            skia_memSetInt(address + 4, (value ushr 32).toInt())
            address += 8
        }
        return data
    }

    actual fun InteropPointer.fromInterop(result: LongArray) {
        var address = this
        for (index in result.indices) {
            val lo = skia_memGetInt(address).toLong() and 0xFFFFFFFFL
            val hi = skia_memGetInt(address + 4).toLong()
            result[index] = (hi shl 32) or lo
            address += 8
        }
    }

    private fun toInterop(array: FloatArray?, copy: Boolean): InteropPointer =
        if (array != null && array.isNotEmpty()) alloc(array.size * 4).also { if (copy) toWasm(it, array) } else 0

    actual fun toInterop(array: FloatArray?): InteropPointer = toInterop(array, true)
    actual fun toInteropForResult(array: FloatArray?): InteropPointer = toInterop(array, false)
    actual fun InteropPointer.fromInterop(result: FloatArray) = fromWasm(this, result)

    private fun toInterop(array: DoubleArray?, copy: Boolean): InteropPointer =
        if (array != null && array.isNotEmpty()) alloc(array.size * 8).also { if (copy) toWasm(it, array) } else 0

    actual fun toInterop(array: DoubleArray?): InteropPointer = toInterop(array, true)
    actual fun toInteropForResult(array: DoubleArray?): InteropPointer = toInterop(array, false)
    actual fun InteropPointer.fromInterop(result: DoubleArray) = fromWasm(this, result)

    private fun toInterop(array: NativePointerArray?, copy: Boolean): InteropPointer =
        if (array != null && array.size > 0) alloc(array.size * 4).also { if (copy) toWasm(it, array.backing) } else 0

    actual fun toInterop(array: NativePointerArray?): InteropPointer = toInterop(array, true)
    actual fun toInteropForResult(array: NativePointerArray?): InteropPointer = toInterop(array, false)
    actual fun InteropPointer.fromInterop(result: NativePointerArray) = fromWasm(this, result.backing)

    actual fun toInterop(stringArray: Array<String>?): InteropPointer =
        if (stringArray != null && stringArray.isNotEmpty()) {
            toInterop(stringArray.map { toInterop(it) }.toIntArray())
        } else 0

    actual fun InteropPointer.fromInteropNativePointerArray(): NativePointerArray {
        TODO("implement wasm fromInteropNativePointerArray")
    }

    actual inline fun <reified T> InteropPointer.fromInterop(decoder: ArrayInteropDecoder<T>): Array<T> {
        val size = decoder.getArraySize(this)
        val result = Array(size) { decoder.getArrayElement(this, it) }
        decoder.disposeArray(this)
        return result
    }

    actual fun toInteropForArraysOfPointers(interopPointers: Array<InteropPointer>): InteropPointer =
        toInterop(interopPointers.toIntArray())

    actual fun booleanCallback(callback: (() -> Boolean)?): NativePointer {
        if (callback == null) return 0
        initCallbacks()
        return SkikoCallbacks.register(callback, global = false)
    }

    actual fun intCallback(callback: (() -> Int)?): NativePointer {
        if (callback == null) return 0
        initCallbacks()
        return SkikoCallbacks.register(callback, global = false)
    }

    actual fun nativePointerCallback(callback: (() -> NativePointer)?): NativePointer {
        if (callback == null) return 0
        initCallbacks()
        return SkikoCallbacks.register(callback, global = false)
    }

    actual fun interopPointerCallback(callback: (() -> InteropPointer)?): NativePointer {
        if (callback == null) return 0
        initCallbacks()
        return SkikoCallbacks.register(callback, global = false)
    }

    actual fun callback(callback: (() -> Unit)?): InteropPointer {
        if (callback == null) return 0
        initCallbacks()
        return SkikoCallbacks.register(callback, global = false)
    }

    actual fun virtual(method: () -> Unit): InteropPointer = SkikoCallbacks.register(method, global = true)
    actual fun virtualBoolean(method: () -> Boolean): InteropPointer = SkikoCallbacks.register(method, global = true)
    actual fun virtualInt(method: () -> Int): InteropPointer = SkikoCallbacks.register(method, global = true)
    actual fun virtualNativePointer(method: () -> NativePointer): InteropPointer = SkikoCallbacks.register(method, global = true)
    actual fun virtualInteropPointer(method: () -> InteropPointer): InteropPointer = SkikoCallbacks.register(method, global = true)

    actual fun release() {
        elements.forEach { _free(it) }
        elements.clear()
        if (callbacksInitialized) {
            SkikoCallbacks.releaseLocalScope()
            callbacksInitialized = false
        }
    }

    private fun initCallbacks() {
        if (!callbacksInitialized) {
            SkikoCallbacks.createLocalScope()
            callbacksInitialized = true
        }
    }
}

/**
 * 呼び戻しの表。wasmJs 版の skikoCallbacks.js（Scope・_registerCallback・_callCallback）を
 * Kotlin に移したもの。libskiko.so は番号だけを持ち、呼ぶときは `skiko_call*Callback`
 * （アプリが SkikoWasiCallbacks を包んで出す）を import として呼ぶ
 */
internal object SkikoCallbacks {
    private class Scope {
        var nextId = 1
        val map = HashMap<Int, () -> Any?>()
        fun add(cb: () -> Any?): Int {
            val id = nextId++
            map[id] = cb
            return id
        }
    }

    private val globalScope = Scope()
    private var scope = globalScope

    fun register(cb: () -> Any?, global: Boolean): Int = (if (global) globalScope else scope).add(cb)

    fun createLocalScope() {
        check(scope === globalScope) { "attempted to overwrite local scope" }
        scope = Scope()
    }

    fun releaseLocalScope() {
        check(scope !== globalScope) { "attempted to release global scope" }
        scope = globalScope
    }

    fun call(id: Int): Any? {
        val cb = scope.map[id] ?: throw IllegalStateException(
            if (id == 0) "attempted to call a callback at NULL" else "attempted to call an uninitialized callback"
        )
        return cb()
    }

    fun dispose(id: Int) {
        scope.map.remove(id)
    }
}

private inline fun <T> guarded(default: T, block: () -> T): T =
    try {
        block()
    } catch (e: Throwable) {
        println("skiko callback failed: $e")
        default
    }

/**
 * libskiko.so が import する呼び戻しの本体。Kotlin/Wasm はライブラリ（klib）の `@WasmExport` を
 * 出さず、主モジュール（アプリ）のものだけを出すので、アプリの側が次の 6 つを
 * `@WasmExport fun skiko_callVoidCallback(id: Int) = SkikoWasiCallbacks.callVoid(id)` のように
 * 出す（Compose の入口のひな形に入れる）
 */
object SkikoWasiCallbacks {
    fun dispose(id: Int) = SkikoCallbacks.dispose(id)
    fun callVoid(id: Int) = guarded(Unit) { SkikoCallbacks.call(id); Unit }
    fun callBoolean(id: Int): Boolean = guarded(false) { SkikoCallbacks.call(id) as Boolean }
    fun callInt(id: Int): Int = guarded(0) { SkikoCallbacks.call(id) as Int }
    fun callNativePointer(id: Int): Int = guarded(0) { SkikoCallbacks.call(id) as Int }
    fun callInteropPointer(id: Int): Int = guarded(0) { SkikoCallbacks.call(id) as Int }
}
