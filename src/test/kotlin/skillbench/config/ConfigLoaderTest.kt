package skillbench.config

import com.charleskorn.kaml.Yaml
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigLoaderTest {

    @Test
    fun resolvesRelativePathsAgainstWorkingDirNotConfigDir() {
        val configDir = File(System.getProperty("java.io.tmpdir"), "skillbench-config-test").apply { mkdirs() }
        val configFile = File(configDir, "config.yaml").apply {
            writeText(
                """
                skill: eval-probe-pass
                dataset: example/datasets-examples/eval-probe-pass.json
                orchestrator:
                  client: claude-code
                  model: sonnet
                harnesses:
                  - client: opencode
                    model: test-model
                """.trimIndent(),
            )
            deleteOnExit()
        }

        val config = ConfigLoader(Yaml.default).load(configFile.path)

        val expected = File(System.getProperty("user.dir"), "example/datasets-examples/eval-probe-pass.json").path
        assertEquals(expected, config.datasetPath)
    }
}
