package sunny.app.sb.vapo.i18n

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards the glossary (docs/design-system.md): the same thing has the same word. Lives in the
 * desktop tests because it walks all texts by reflection.
 */
class GlossaryTest {

    /** All texts of [strings] without arguments, and those that only take numbers. */
    private fun texts(strings: Strings): Map<String, String> {
        val result = mutableMapOf<String, String>()
        for (method in strings.javaClass.methods) {
            if (method.returnType != String::class.java || method.declaringClass == Any::class.java)
                continue
            val types = method.parameterTypes
            if (types.any { it != Int::class.javaPrimitiveType })
                continue
            for (number in listOf(1, 2)) {
                val arguments = Array<Any>(types.size) { number }
                @Suppress("SpreadOperator") // test calls every text by reflection
                runCatching { method.invoke(strings, *arguments) as String }
                    .onSuccess { result["${method.name}($number)"] = it }
            }
        }
        return result
    }

    @Test
    fun germanUsesGermanWords() {
        val all = texts(De)
        assertTrue(all.size > 200, "reflection found only ${all.size} texts")
        val forbidden = Regex("""\b(Workflows?|Sessions?|Balloons|BLE-Log|Soll)\b""")
        assertEquals(emptyMap(), all.filterValues { forbidden.containsMatchIn(it) })
    }

    @Test
    fun englishSaysDraw() {
        val forbidden = Regex("""\b[Hh]its?\b""")
        assertEquals(emptyMap(), texts(En).filterValues { forbidden.containsMatchIn(it) })
    }
}
