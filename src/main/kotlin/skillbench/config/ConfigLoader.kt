package skillbench.config

import com.charleskorn.kaml.Yaml
import skillbench.error.ConfigError
import java.io.File

class ConfigLoader(private val yamlParser: Yaml) {

    fun load(path: String): RunConfig {
        val configFile = File(path)
        if (!configFile.isFile) {
            throw ConfigError("config it's not a file or doesn't exist: $path")
        }

        val dto = try {
            yamlParser.decodeFromString(RunConfigFile.serializer(), configFile.readText())
        } catch (e: Exception) {
            throw ConfigError("invalid config $path: ${e.message}", e)
        }

        val datasetPath = resolve(dto.datasetPath).also { requireFile(it, "dataset") }
        val skillPath = dto.skillPath?.let { resolve(it).also { p -> requireFile(p, "skill file") } }

        return RunConfig(
            skill = dto.skill,
            datasetPath = datasetPath,
            orchestrator = dto.orchestrator,
            harnesses = dto.harnesses,
            debug = dto.debug,
            skillPath = skillPath,
            autotuneMaxIterations = dto.autotuneMaxIterations,
        )
    }

    private fun resolve(path: String): String =
        if (File(path).isAbsolute) path else File(System.getProperty("user.dir"), path).path

    private fun requireFile(path: String, what: String) {
        if (!File(path).isFile) throw ConfigError("$what not found: $path")
    }
}
