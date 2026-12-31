package com.music.bitchord.extension.hook

import java.io.Closeable
import java.io.File
import java.util.zip.ZipFile

/** A method by its dex names: `Lcom/a/B;`, `play`, `(I)V`. */
internal data class MethodRef(val owner: String, val name: String, val signature: String)

/** [units] is the size of the code in 16-bit units; [alwaysThrows] means it never returns normally. */
internal data class MethodCode(val units: Int, val alwaysThrows: Boolean)

/** A call to a method found in [method], made through [referencedClass], which may be a subclass. */
internal class CallSite(val referencedClass: String, val method: MethodRef, val code: MethodCode)

internal interface CallIndex {
    fun code(method: MethodRef): MethodCode?
    fun callersOf(name: String, signature: String): List<CallSite>
}

/** The app's own calls, read from the dex files in [apks]. Holds them in native memory until closed. */
internal class DexCallIndex(apks: List<File>) : CallIndex, Closeable {
    private var handle = NativeHooks.openIndex()

    init {
        for (apk in apks) {
            ZipFile(apk).use { zip ->
                zip.entries().asSequence()
                    .filter { DEX_NAME.matches(it.name) }
                    .forEach { entry -> NativeHooks.addDex(handle, zip.getInputStream(entry).use { it.readBytes() }) }
            }
        }
    }

    override fun code(method: MethodRef): MethodCode? =
        NativeHooks.findCode(handle, method.owner, method.name, method.signature)?.let(::parseCode)

    override fun callersOf(name: String, signature: String): List<CallSite> =
        NativeHooks.callersOf(handle, name, signature).map { row ->
            val (referenced, owner, caller, callerSignature, code) = row.split('\t')
            CallSite(referenced, MethodRef(owner, caller, callerSignature), parseCode(code))
        }

    override fun close() {
        if (handle != 0L) NativeHooks.closeIndex(handle)
        handle = 0L
    }

    private fun parseCode(text: String) = MethodCode(text.removeSuffix("!").toInt(), text.endsWith("!"))

    private companion object {
        val DEX_NAME = Regex("classes\\d*\\.dex")
    }
}
