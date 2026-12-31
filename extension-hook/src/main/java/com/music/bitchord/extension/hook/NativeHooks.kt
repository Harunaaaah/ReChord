package com.music.bitchord.extension.hook

import java.lang.reflect.Member
import java.lang.reflect.Method

/** librechord_hook.so. Loaded the first time [available] is read, which only an extension causes. */
internal object NativeHooks {
    /** False on a device whose ART LSPlant can't work with; hooks are then refused, never half-installed. */
    val available: Boolean by lazy {
        runCatching {
            System.loadLibrary("rechord_hook")
            isReady()
        }.getOrDefault(false)
    }

    @JvmStatic private external fun isReady(): Boolean

    /** Routes [target] to `owner.callback(Object[])` and returns a method that runs the original. */
    @JvmStatic external fun hook(target: Member, owner: Any, callback: Method): Method?

    /** Runs [method] interpreted from now on, so it holds no copies of the methods it calls. */
    @JvmStatic external fun deoptimize(method: Member): Boolean

    @JvmStatic external fun openIndex(): Long
    @JvmStatic external fun closeIndex(index: Long)
    @JvmStatic external fun addDex(index: Long, dex: ByteArray): Boolean
    @JvmStatic external fun findCode(index: Long, cls: String, name: String, signature: String): String?
    @JvmStatic external fun callersOf(index: Long, name: String, signature: String): Array<String>
}
