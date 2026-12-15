@file:OptIn(ExperimentalWasmInterop::class)

package org.jetbrains.skia.impl

import kotlin.wasm.WasmImport

internal class FinalizationThunk(private val finalizer: NativePointer, private var obj: NativePointer) {
    fun clean() {
        if (obj != 0) _nInvokeFinalizer(finalizer, obj)
        obj = 0
    }
}

/**
 * wasmWasi（WasmGC）には FinalizationRegistry が無いので、GC に合わせた自動の解放は無い。
 * close() を呼ばれたものだけ .so の側を解放する（呼ばれないものは .so のメモリーに残る）
 */
actual abstract class Managed actual constructor(ptr: NativePointer, finalizer: NativePointer, managed: Boolean) : Native(ptr) {
    private var cleaner: FinalizationThunk? = null

    actual open fun close() {
        if (NullPointer == _ptr)
            throw RuntimeException("Object already closed: ${this::class.simpleName}, _ptr=$_ptr")
        else if (null == cleaner)
            throw RuntimeException("Object is not managed, can't close(): ${this::class.simpleName}, _ptr=$_ptr")
        else {
            cleaner!!.clean()
            cleaner = null
            _ptr = 0
        }
    }

    actual open val isClosed: Boolean
        get() = _ptr == NullPointer

    init {
        if (managed) {
            require(ptr != 0) { "Managed ptr is 0" }
            require(finalizer != 0) { "Managed finalizer is 0" }
            cleaner = FinalizationThunk(finalizer, ptr)
        }
    }
}

@WasmImport("skiko", "org_jetbrains_skia_impl_Managed__invokeFinalizer")
private external fun _nInvokeFinalizer(finalizer: NativePointer, obj: NativePointer)

actual abstract class RefCnt : Managed {
    actual protected constructor(ptr: NativePointer) : super(ptr, _FinalizerHolder.PTR, true)
    actual protected constructor(ptr: NativePointer, allowClose: Boolean) : super(ptr, _FinalizerHolder.PTR, allowClose)

    actual val refCount: Int
        get() {
            Stats.onNativeCall()
            return _nGetRefCount(_ptr)
        }

    override fun toString(): String {
        val s = super.toString()
        return s.substring(0, s.length - 1) + ", refCount=" + refCount + ")"
    }
}

private object _FinalizerHolder {
    val PTR = RefCnt_nGetFinalizer()
}

@WasmImport("skiko", "org_jetbrains_skia_impl_RefCnt__getFinalizer")
internal actual external fun RefCnt_nGetFinalizer(): NativePointer

@WasmImport("skiko", "org_jetbrains_skia_impl_RefCnt__getRefCount")
private external fun _nGetRefCount(ptr: NativePointer): Int

actual object Stats {
    actual fun onNativeCall() {}
    actual fun onAllocated(className: String) {}
    actual fun onDeallocated(className: String) {}
}

actual class Library {
    actual companion object {
        actual fun staticLoad() {}
    }
}
