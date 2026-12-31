package com.music.bitchord.extension.hook

import com.rechord.extension.MethodCall
import com.rechord.extension.MethodHooks
import com.rechord.extension.MethodInterceptor
import java.io.File
import java.lang.reflect.Constructor
import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.CountDownLatch

private class Call(
    override val method: Executable,
    override val thisObject: Any?,
    override val args: Array<Any?>,
    private val hook: InstalledHook,
    private val chain: Array<MethodInterceptor>,
    private val position: Int,
) : MethodCall {
    override fun proceed(): Any? =
        if (position == chain.size) hook.callOriginal(thisObject, args)
        else chain[position].intercept(Call(method, thisObject, args, hook, chain, position + 1))
}

/**
 * Changes methods of the running app.
 *
 * A method is changed once and stays so until the process ends; removing the
 * last interceptor only empties its list. Taking a hook out while another
 * thread is inside it is not something ART allows for.
 */
class HookEngine(private val apks: List<File>, private val loader: ClassLoader) : MethodHooks {
    private val installed = HashMap<Executable, InstalledHook>()
    private var index: DexCallIndex? = null

    override val isAvailable: Boolean get() = NativeHooks.available

    @Synchronized
    override fun intercept(method: Executable, interceptor: MethodInterceptor): AutoCloseable {
        check(isAvailable) { "Methods can't be changed on this device" }
        require(!Modifier.isAbstract(method.modifiers)) { "$method has no code of its own; change the method that implements it" }
        val hook = installed[method] ?: run {
            // Looked up first: a method that can't be changed safely is refused before it is touched.
            val callers = callersWithCopies(method)
            InstalledHook(method).also {
                it.install()
                installed[method] = it
                callers.forEach(NativeHooks::deoptimize)
            }
        }
        hook.add(interceptor)
        return AutoCloseable { hook.remove(interceptor) }
    }

    override fun deoptimize(caller: Executable): Boolean = isAvailable && NativeHooks.deoptimize(caller)

    /** Drops the index built while hooking; the next hook builds it again. */
    @Synchronized
    fun releaseIndex() {
        index?.close()
        index = null
    }

    private fun callersWithCopies(method: Executable): List<Executable> {
        val calls = index ?: DexCallIndex(apks).also { index = it }
        return InlinedCallers(calls, ::related).of(method.toRef()).mapNotNull { it.resolve(loader) }
    }

    private fun related(a: String, b: String): Boolean {
        val first = classOf(a, loader) ?: return false
        val second = classOf(b, loader) ?: return false
        return first.isAssignableFrom(second) || second.isAssignableFrom(first)
    }
}

/** A changed method and everyone who wants a say in it. Kept for the life of the process. */
internal class InstalledHook(private val target: Executable) {
    @Volatile private var interceptors = emptyArray<MethodInterceptor>()
    @Volatile private var original: Method? = null
    private val installed = CountDownLatch(1)
    private val static = Modifier.isStatic(target.modifiers)

    fun install() {
        val backup = NativeHooks.hook(target, this, CALLBACK)
            ?: throw IllegalStateException("$target can't be changed on this device")
        backup.isAccessible = true
        original = backup
        installed.countDown()
    }

    /** In front, so the latest runs first. */
    @Synchronized fun add(interceptor: MethodInterceptor) { interceptors = arrayOf(interceptor, *interceptors) }

    @Synchronized fun remove(interceptor: MethodInterceptor) {
        interceptors = interceptors.filter { it !== interceptor }.toTypedArray()
    }

    /** Called by the native side in place of [target], with `this` first unless the method is static. */
    @Suppress("unused")
    fun call(args: Array<Any?>): Any? {
        val receiver = if (static) null else args[0]
        val rest = if (static) args else args.copyOfRange(1, args.size)
        return Call(target, receiver, rest, this, interceptors, 0).proceed()
    }

    fun callOriginal(receiver: Any?, args: Array<Any?>): Any? {
        // Another thread can get here in the moment between the switch and the assignment above.
        if (original == null) installed.await()
        return try {
            original!!.invoke(receiver, *args)
        } catch (thrown: InvocationTargetException) {
            throw thrown.targetException
        }
    }

    private companion object {
        val CALLBACK: Method = InstalledHook::class.java.getDeclaredMethod("call", Array<Any?>::class.java)
    }
}

internal fun Executable.toRef() = MethodRef(
    owner = descriptor(declaringClass),
    name = if (this is Constructor<*>) "<init>" else name,
    signature = parameterTypes.joinToString("", "(", ")", transform = ::descriptor) +
        if (this is Method) descriptor(returnType) else "V",
)

internal fun MethodRef.resolve(loader: ClassLoader): Executable? = runCatching {
    val cls = classOf(owner, loader) ?: return null
    if (name == "<init>") cls.declaredConstructors.firstOrNull { it.toRef() == this }
    else cls.declaredMethods.firstOrNull { it.name == name && it.toRef() == this }
}.getOrNull()

internal fun descriptor(type: Class<*>): String = when (type) {
    Void.TYPE -> "V"
    Boolean::class.javaPrimitiveType -> "Z"
    Byte::class.javaPrimitiveType -> "B"
    Short::class.javaPrimitiveType -> "S"
    Char::class.javaPrimitiveType -> "C"
    Int::class.javaPrimitiveType -> "I"
    Long::class.javaPrimitiveType -> "J"
    Float::class.javaPrimitiveType -> "F"
    Double::class.javaPrimitiveType -> "D"
    else -> if (type.isArray) type.name.replace('.', '/') else "L${type.name.replace('.', '/')};"
}

private fun classOf(descriptor: String, loader: ClassLoader): Class<*>? = runCatching {
    val name = if (descriptor.startsWith("L")) descriptor.substring(1, descriptor.length - 1) else descriptor
    Class.forName(name.replace('/', '.'), false, loader)
}.getOrNull()
