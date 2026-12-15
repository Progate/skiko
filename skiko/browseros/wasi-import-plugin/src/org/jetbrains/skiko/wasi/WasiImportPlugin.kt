package org.jetbrains.skiko.wasi

import org.jetbrains.kotlin.backend.common.extensions.IrGenerationExtension
import org.jetbrains.kotlin.backend.common.extensions.IrPluginContext
import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOption
import org.jetbrains.kotlin.compiler.plugin.CliOptionProcessingException
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.ir.IrStatement
import org.jetbrains.kotlin.ir.declarations.IrFunction
import org.jetbrains.kotlin.ir.declarations.IrModuleFragment
import org.jetbrains.kotlin.ir.expressions.IrConst
import org.jetbrains.kotlin.ir.expressions.impl.IrAnnotationImpl
import org.jetbrains.kotlin.ir.expressions.impl.IrConstImpl
import org.jetbrains.kotlin.ir.expressions.impl.fromSymbolOwner
import org.jetbrains.kotlin.ir.util.constructors
import org.jetbrains.kotlin.ir.util.defaultType
import org.jetbrains.kotlin.ir.util.getAnnotation
import org.jetbrains.kotlin.ir.visitors.IrElementTransformerVoid
import org.jetbrains.kotlin.ir.visitors.transformChildrenVoid
import org.jetbrains.kotlin.name.ClassId
import org.jetbrains.kotlin.name.FqName

/**
 * wasmWasi 用: `@ExternalSymbolName("x") external fun` に `@WasmImport(<module>, "x")` を足す
 * IR のプラグイン（wasmJs の import-generator が `@JsName` から `@WasmImport("./skiko.mjs", x)` を
 * 足すのと同じ役）。
 *
 * wasmWasi では FIR の検査（WASI_EXTERNAL_FUNCTION_WITHOUT_IMPORT）がこのプラグインより先に
 * 走るので、組む側（build-kotlin-wasi.mjs）が commonMain の写しに
 * `@file:Suppress("WASI_EXTERNAL_FUNCTION_WITHOUT_IMPORT")` を足してから渡す。
 * NativePointer などの expect の型は、IR の段では actual の Int になっているので、
 * `@WasmImport` の型の制約もここで満たされる。
 *
 * import-generator とは別に置くのは、使うコンパイラ（2.4 系）の IR の API に合わせて
 * 組むため（import-generator は skiko 本体の Kotlin の版で組まれる）
 */
private val MODULE = CompilerConfigurationKey.create<String>("skiko wasi import module")
private const val PLUGIN_ID = "org.jetbrains.skiko.wasi.imports"

@OptIn(ExperimentalCompilerApi::class)
class WasiImportCommandLineProcessor : CommandLineProcessor {
    override val pluginId = PLUGIN_ID
    override val pluginOptions = listOf(MODULE_OPTION)

    override fun processOption(option: AbstractCliOption, value: String, configuration: CompilerConfiguration) =
        when (option) {
            MODULE_OPTION -> configuration.put(MODULE, value)
            else -> throw CliOptionProcessingException("Unknown option: ${option.optionName}")
        }

    companion object {
        val MODULE_OPTION = CliOption("module", "<name>", "module name of @WasmImport", required = false)
    }
}

@OptIn(ExperimentalCompilerApi::class)
class WasiImportRegistrar : CompilerPluginRegistrar() {
    override val pluginId: String = PLUGIN_ID
    override val supportsK2: Boolean = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        IrGenerationExtension.registerExtension(WasiImportExtension(configuration.get(MODULE) ?: "skiko"))
    }
}

internal class WasiImportExtension(private val module: String) : IrGenerationExtension {
    override fun generate(moduleFragment: IrModuleFragment, pluginContext: IrPluginContext) {
        val wasmImport = pluginContext.referenceClass(ClassId.fromString("kotlin/wasm/WasmImport"))
            ?: error("kotlin.wasm.WasmImport is not found: compile with -Xwasm-target=wasm-wasi")
        val ctor = wasmImport.owner.constructors.first()
        val stringType = pluginContext.irBuiltIns.stringType

        moduleFragment.transformChildrenVoid(object : IrElementTransformerVoid() {
            override fun visitFunction(declaration: IrFunction): IrStatement {
                val result = super.visitFunction(declaration)
                if (!declaration.isExternal) return result
                if (declaration.getAnnotation(WASM_IMPORT) != null) return result
                val symbolName = declaration.getAnnotation(EXTERNAL_SYMBOL_NAME) ?: return result
                val name = (symbolName.arguments[0] as IrConst).value as String
                val start = declaration.startOffset
                val end = declaration.endOffset
                val call = IrAnnotationImpl.fromSymbolOwner(start, end, wasmImport.owner.defaultType, ctor.symbol)
                call.arguments[0] = IrConstImpl.string(start, end, stringType, module)
                call.arguments[1] = IrConstImpl.string(start, end, stringType, name)
                declaration.annotations += call
                return result
            }
        })
    }

    private companion object {
        val EXTERNAL_SYMBOL_NAME = FqName("org.jetbrains.skia.ExternalSymbolName")
        val WASM_IMPORT = FqName("kotlin.wasm.WasmImport")
    }
}
