package com.rechord.extension

import java.lang.reflect.Executable

/**
 * Changes how any method or constructor of the running app behaves.
 *
 * `docs/EXTENSIONS.md` has the limits worth knowing before relying on it.
 */
interface MethodHooks {
    /** False on a device where Android doesn't allow it; [intercept] throws there. */
    val isAvailable: Boolean

    /** Runs [interceptor] in place of [method] until the result is closed. The latest one runs first. */
    fun intercept(method: Executable, interceptor: MethodInterceptor): AutoCloseable

    /**
     * Makes [caller] notice changes to the methods it calls.
     *
     * ReChord does this for its own code. It is only needed for a caller it
     * doesn't know about, such as one in another extension.
     */
    fun deoptimize(caller: Executable): Boolean
}

fun interface MethodInterceptor {
    /** Returns what the caller gets. [MethodCall.proceed] runs the original. */
    fun intercept(call: MethodCall): Any?
}

/** One call to a changed method. */
interface MethodCall {
    val method: Executable

    /** What the method was called on, or null for a static one. */
    val thisObject: Any?

    /** Changing an entry changes what the original gets. */
    val args: Array<Any?>

    /** Runs what is left of the chain, ending in the original, and returns its result. */
    fun proceed(): Any?
}
