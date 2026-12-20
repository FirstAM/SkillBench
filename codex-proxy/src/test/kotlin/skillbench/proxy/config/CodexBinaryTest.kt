package skillbench.proxy.config

import java.nio.file.Files
import kotlin.test.*

class CodexBinaryTest {
    @Test
    fun selectsConfiguredThenBundledThenPathBinary() {
        val dir = Files.createTempDirectory("codex-selection").toFile()
        try {
            val cli = dir.resolve("codex")
            assertEquals("codex", resolveCodexBinary(null, true, cli))
            assertEquals("codex", resolveCodexBinary(null, true, dir))
            cli.writeText("#!/bin/sh")
            assertEquals("codex", resolveCodexBinary(null, true, cli))
            assertTrue(cli.setExecutable(true))
            assertEquals("custom", resolveCodexBinary("custom", true, cli))
            assertEquals(cli.absolutePath, resolveCodexBinary(null, true, cli))
            assertEquals(cli.absolutePath, resolveCodexBinary("  ", true, cli))
            assertEquals("codex", resolveCodexBinary(null, false, cli))
        } finally {
            dir.deleteRecursively()
        }
    }
}
