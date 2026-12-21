package skillbench.proxy.infrastructure

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CodexCliTest {
    @Test
    fun keepsTheCallersProfileForBothBackends() {
        val cli = CodexCli("codex")
        for (backend in listOf("exec", "app-server")) {
            val environment = cli.command(listOf(backend)).environment()
            for (name in listOf("CODEX_HOME", "CODEX_SQLITE_HOME")) {
                val value = System.getenv(name)
                val expected = if (value.isNullOrBlank()) value else Path.of(value).toAbsolutePath().normalize().toString()
                assertEquals(expected, environment[name])
            }
        }
    }

    @Test
    fun createsAnIsolatedProfileWithoutSharingTheSqliteDirectory() {
        val root = Files.createTempDirectory("codex-profile")
        try {
            val home = root.resolve("home")
            val cli = CodexCli("codex", home)
            val environment = cli.command(listOf("app-server")).environment()
            assertTrue(Files.isDirectory(home))
            assertEquals(home.toString(), environment["CODEX_HOME"])
            assertNull(environment["CODEX_SQLITE_HOME"])
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
