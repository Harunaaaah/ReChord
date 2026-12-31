package com.music.bitchord.extension.hook

/**
 * Which methods may hold their own copy of another one.
 *
 * ART copies a small method into the code that calls it. A copy made before the
 * method was changed keeps running the old code, so those callers have to give
 * up their compiled code. A caller small enough to be copied itself passes the
 * problem on to its own callers, and so on up.
 *
 * A method that only ever throws is treated the same whatever its size: ART
 * drops everything after a call to one, so returning into it would crash.
 */
internal class InlinedCallers(
    private val index: CallIndex,
    /** Whether a call made through the first class can end up in a method of the second. */
    private val related: (String, String) -> Boolean,
) {
    /** Throws [IllegalStateException] for a method that can't be changed without crashing its callers. */
    fun of(target: MethodRef): Set<MethodRef> {
        val code = index.code(target)
        // No code found means a method of Android itself, whose size isn't known here.
        if (code != null && !code.alwaysThrows && code.units > MAX_COPIED_UNITS) return emptySet()

        val found = LinkedHashSet<MethodRef>()
        val pending = ArrayDeque(listOf(target))
        while (pending.isNotEmpty() && found.size < MAX_CALLERS) {
            val callee = pending.removeFirst()
            for (site in index.callersOf(callee.name, callee.signature)) {
                if (site.method == target || !reaches(site.referencedClass, callee)) continue
                if (!found.add(site.method)) continue
                if (site.code.units <= MAX_COPIED_UNITS) pending += site.method
                if (found.size >= MAX_CALLERS) break
            }
        }
        check(code?.alwaysThrows != true || found.size < MAX_CALLERS) {
            "${target.owner}${target.name} only throws and has too many callers to change safely"
        }
        return found
    }

    private fun reaches(referenced: String, callee: MethodRef): Boolean = when {
        referenced == callee.owner -> true
        callee.name == "<init>" -> false
        else -> related(referenced, callee.owner)
    }

    companion object {
        /** ART's own limit is 32; the margin covers devices that raise it a little. */
        const val MAX_COPIED_UNITS = 48

        /** Only something like `StringBuilder.append` has more, and undoing those would slow the whole app. */
        const val MAX_CALLERS = 1_000
    }
}
