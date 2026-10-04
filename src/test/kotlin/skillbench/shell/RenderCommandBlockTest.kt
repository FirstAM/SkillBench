package skillbench.shell

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RenderCommandBlockTest {

    @Test
    fun rendersEnvBinaryAndFlagsOnSeparateLines() {
        val block = renderCommandBlock(
            cmd = listOf("opencode", "run", "-m", "ollama-cpp/gemma", "<prompt>"),
            env = mapOf("OPENCODE_CONFIG" to "/tmp/oc.json"),
        )
        val expected = """
            |    OPENCODE_CONFIG=/tmp/oc.json \
            |    opencode run \
            |      -m ollama-cpp/gemma \
            |      <prompt>
        """.trimMargin()
        assertEquals(expected, block)
    }

    @Test
    fun keepsFlagValuesOnTheFlagLine() {
        val block = renderCommandBlock(
            listOf("pi", "--print", "--no-session", "--provider", "llamacpp", "--model", "gemma", "<prompt>"),
        )
        assertTrue("      --provider llamacpp \\" in block, "значение флага должно остаться на его строке")
        assertTrue("      --print \\" in block, "флаг без значения — отдельной строкой")
    }

    @Test
    fun quotesArgsWithSpacesAndEscapesNewlines() {
        val block = renderCommandBlock(listOf("claude", "--model", "m", "проверь зонд\nprobe"))
        assertTrue("'проверь зонд\\nprobe'" in block)
        assertTrue("\nпроверь" !in block, "перевод строки внутри аргумента не должен ломать разметку")
    }
}
