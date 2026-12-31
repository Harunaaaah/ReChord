package com.music.bitchord.extension.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InlinedCallersTest {
    private val sizes = HashMap<MethodRef, MethodCode>()
    private val calls = ArrayList<Pair<MethodRef, CallSite>>()

    private fun method(owner: String, name: String, units: Int, throws: Boolean = false) =
        MethodRef("L$owner;", name, "()V").also { sizes[it] = MethodCode(units, throws) }

    private fun MethodRef.calls(callee: MethodRef, through: String = callee.owner) {
        this@InlinedCallersTest.calls += callee to CallSite(through, this, sizes.getValue(this))
    }

    private val index = object : CallIndex {
        override fun code(method: MethodRef) = sizes[method]
        override fun callersOf(name: String, signature: String) =
            calls.filter { it.first.name == name && it.first.signature == signature }.map { it.second }
    }

    private fun callersOf(target: MethodRef, vararg related: Pair<String, String>) =
        InlinedCallers(index) { a, b -> (a to b) in related || (b to a) in related }.of(target)

    @Test fun `a large method is never copied, so nobody needs undoing`() {
        val target = method("A", "big", 200)
        method("B", "caller", 100).calls(target)
        assertTrue(callersOf(target).isEmpty())
    }

    @Test fun `a small method is undone in its callers and, through small ones, further up`() {
        val target = method("A", "small", 5)
        val small = method("B", "small caller", 10).also { it.calls(target) }
        val large = method("C", "large caller", 300).also { it.calls(small) }
        val tooFar = method("D", "calls the large one", 10).also { it.calls(large) }
        assertEquals(setOf(small, large), callersOf(target))
        assertTrue(tooFar !in callersOf(target))
    }

    @Test fun `a method that only throws is undone whatever its size`() {
        val target = method("A", "fail", 200, throws = true)
        val caller = method("B", "caller", 100).also { it.calls(target) }
        assertEquals(setOf(caller), callersOf(target))
    }

    @Test fun `a method of Android itself is always undone in the app's callers`() {
        val target = MethodRef("Landroid/widget/TextView;", "setText", "()V")
        val caller = method("B", "caller", 100).also { it.calls(target) }
        assertEquals(setOf(caller), callersOf(target))
    }

    @Test fun `calls through a related class count and unrelated namesakes don't`() {
        val target = method("Base", "run", 5)
        val through = method("B", "through subclass", 100).also { it.calls(target, "LChild;") }
        method("C", "namesake", 100).calls(target, "LOther;")
        assertEquals(setOf(through), callersOf(target, "LChild;" to "LBase;"))
    }

    @Test fun `methods that call each other end`() {
        val a = method("A", "a", 5)
        val b = method("B", "b", 5).also { it.calls(a) }
        a.calls(b)
        b.calls(b)
        assertEquals(setOf(b), callersOf(a))
    }

    @Test fun `names match the dex format`() {
        val method = String::class.java.getDeclaredMethod("regionMatches", Int::class.java, String::class.java, Int::class.java, Int::class.java)
        assertEquals(MethodRef("Ljava/lang/String;", "regionMatches", "(ILjava/lang/String;II)Z"), method.toRef())
        val split = String::class.java.getDeclaredMethod("getChars", Int::class.java, Int::class.java, CharArray::class.java, Int::class.java)
        assertEquals("(II[CI)V", split.toRef().signature)
        assertEquals("[Ljava/lang/String;", descriptor(Array<String>::class.java))
        assertEquals(method, method.toRef().resolve(javaClass.classLoader!!))
        val constructor = StringBuilder::class.java.getDeclaredConstructor(String::class.java)
        assertEquals("<init>", constructor.toRef().name)
        assertEquals(constructor, constructor.toRef().resolve(javaClass.classLoader!!))
    }
}
