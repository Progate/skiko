@file:OptIn(ExperimentalWasmInterop::class)

package org.jetbrains.skia.impl

import kotlin.wasm.WasmImport

actual abstract class Native actual constructor(ptr: NativePointer) {
    actual var _ptr: NativePointer

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (null == other) return false
        if (other !is Native) return false
        return if (_ptr == other._ptr) true else nativeEquals(other)
    }

    override fun hashCode(): Int = _ptr

    internal actual open fun nativeEquals(other: Native?): Boolean = false

    actual companion object {
        actual val NullPointer: NativePointer
            get() = 0
    }

    actual override fun toString(): String =
        this::class.simpleName + "(_ptr=0x" + _ptr.toString(16) + ")"

    init {
        if (ptr == NullPointer) throw RuntimeException("Can't wrap nullptr")
        _ptr = ptr
    }
}

internal actual fun reachabilityBarrier(obj: Any?) {}

// libskiko.so（wasm32）のポインター。Kotlin の線形メモリーとは別のメモリーを指す
actual typealias NativePointer = Int
actual typealias InteropPointer = Int

private val INTEROP_SCOPE = InteropScope()
private var interopScopeCounter = 0

internal actual inline fun <T> interopScope(block: InteropScope.() -> T): T {
    try {
        interopScopeCounter++
        return INTEROP_SCOPE.block()
    } finally {
        interopScopeCounter--
        if (interopScopeCounter == 0) {
            INTEROP_SCOPE.release()
        }
    }
}

actual class NativePointerArray actual constructor(size: Int) {
    internal val backing = IntArray(size)
    actual operator fun get(index: Int): NativePointer = backing[index]
    actual operator fun set(index: Int, value: NativePointer) {
        backing[index] = value
    }
    actual val size: Int
        get() = backing.size
}

// libskiko.so が出す確保と読み書き（common_interop.cc の SKIKO_BROWSEROS の節）
@WasmImport("skiko", "skiko_malloc")
internal external fun _malloc(size: Int): NativePointer

@WasmImport("skiko", "skiko_free")
internal external fun _free(ptr: NativePointer)

@WasmImport("skiko", "skia_memSetByte")
external fun skia_memSetByte(address: NativePointer, value: Byte)

@WasmImport("skiko", "skia_memGetByte")
external fun skia_memGetByte(address: NativePointer): Byte

// Char は @WasmImport の引数にできないので Short で渡す（C の側は KChar = uint16_t）
@WasmImport("skiko", "skia_memSetChar")
private external fun skia_memSetCharRaw(address: NativePointer, value: Short)

@WasmImport("skiko", "skia_memGetChar")
private external fun skia_memGetCharRaw(address: NativePointer): Short

fun skia_memSetChar(address: NativePointer, value: Char) = skia_memSetCharRaw(address, value.code.toShort())

fun skia_memGetChar(address: NativePointer): Char = skia_memGetCharRaw(address).toInt().and(0xFFFF).toChar()

@WasmImport("skiko", "skia_memSetShort")
external fun skia_memSetShort(address: NativePointer, value: Short)

@WasmImport("skiko", "skia_memGetShort")
external fun skia_memGetShort(address: NativePointer): Short

@WasmImport("skiko", "skia_memSetInt")
external fun skia_memSetInt(address: NativePointer, value: Int)

@WasmImport("skiko", "skia_memGetInt")
external fun skia_memGetInt(address: NativePointer): Int

@WasmImport("skiko", "skia_memSetFloat")
external fun skia_memSetFloat(address: NativePointer, value: Float)

@WasmImport("skiko", "skia_memGetFloat")
external fun skia_memGetFloat(address: NativePointer): Float

@WasmImport("skiko", "skia_memSetDouble")
external fun skia_memSetDouble(address: NativePointer, value: Double)

@WasmImport("skiko", "skia_memGetDouble")
external fun skia_memGetDouble(address: NativePointer): Double

// 配列の写しは 1 要素ずつ .so の口を呼ぶ（wasmJs 版と同じ形。まとめて写す口は次の段）
internal fun toWasm(dest: NativePointer, src: ByteArray) {
    var address = dest
    for (value in src) { skia_memSetByte(address, value); address += Byte.SIZE_BYTES }
}

internal fun toWasm(dest: NativePointer, src: ShortArray) {
    var address = dest
    for (value in src) { skia_memSetShort(address, value); address += Short.SIZE_BYTES }
}

internal fun toWasm(dest: NativePointer, src: CharArray) {
    var address = dest
    for (value in src) { skia_memSetChar(address, value); address += Char.SIZE_BYTES }
}

internal fun toWasm(dest: NativePointer, src: IntArray) {
    var address = dest
    for (value in src) { skia_memSetInt(address, value); address += Int.SIZE_BYTES }
}

internal fun toWasm(dest: NativePointer, src: FloatArray) {
    var address = dest
    for (value in src) { skia_memSetFloat(address, value); address += Float.SIZE_BYTES }
}

internal fun toWasm(dest: NativePointer, src: DoubleArray) {
    var address = dest
    for (value in src) { skia_memSetDouble(address, value); address += Double.SIZE_BYTES }
}

internal fun fromWasm(src: NativePointer, result: ByteArray) {
    var address = src
    for (index in result.indices) { result[index] = skia_memGetByte(address); address += Byte.SIZE_BYTES }
}

internal fun fromWasm(src: NativePointer, result: ShortArray) {
    var address = src
    for (index in result.indices) { result[index] = skia_memGetShort(address); address += Short.SIZE_BYTES }
}

internal fun fromWasm(src: NativePointer, result: IntArray) {
    var address = src
    for (index in result.indices) { result[index] = skia_memGetInt(address); address += Int.SIZE_BYTES }
}

internal fun fromWasm(src: NativePointer, result: FloatArray) {
    var address = src
    for (index in result.indices) { result[index] = skia_memGetFloat(address); address += Float.SIZE_BYTES }
}

internal fun fromWasm(src: NativePointer, result: DoubleArray) {
    var address = src
    for (index in result.indices) { result[index] = skia_memGetDouble(address); address += Double.SIZE_BYTES }
}
