package skillbench

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import io.github.oshai.kotlinlogging.KotlinLogging
import skillbench.benchmark.BenchmarkRunner
import skillbench.cli.ArgsParser
import skillbench.config.ConfigLoader
import skillbench.dataset.Dataset
import skillbench.dataset.DatasetLoader
import skillbench.error.SkillbenchError
import skillbench.harness.HarnessFactory
import skillbench.health.OrchestratorApiCheck
import skillbench.health.verifyHarnessBackends
import skillbench.judge.BenchJudge
import skillbench.judge.JudgePromptFile
import skillbench.orchestrator.OrchestratorFactory
import skillbench.report.ReportWriter
import skillbench.session.SessionLogs
import skillbench.session.WorkspaceCleaner
import skillbench.shell.ProcessShellRunner
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess

private val logger = KotlinLogging.logger {}

fun main(args: Array<String>) {
    val cliArgs = try {
        ArgsParser().parse(args)
    } catch (e: IllegalArgumentException) {
        System.err.println(e.message)
        exitProcess(2)
    }

    val json = defaultSerializer
    val yamlParser = Yaml(configuration = YamlConfiguration(strictMode = false))
    val shellExecutor = ProcessShellRunner()
    val configLoader = ConfigLoader(yamlParser)
    val datasetLoader = DatasetLoader(json)
    val harnessFactory = HarnessFactory(shellExecutor)
    val orchestratorFactory = OrchestratorFactory(shellExecutor)
    val reportWriter = ReportWriter(json)

    try {
        val config = configLoader.load(cliArgs.configPath)
        logger.info { "[config] ${cliArgs.configPath} (skill: ${config.skill}, dataset: ${config.datasetPath})" }

        if (config.debug) {
            WorkspaceCleaner().clean()
        }
        // Health checks before the run (in any mode): local model servers of the
        // harnesses and the HTTP API of the judge/tuner — fail fast rather than mid-benchmark.
        verifyHarnessBackends(config.harnesses)
        OrchestratorApiCheck().verify(config.orchestrator)

        val sessionLogs = SessionLogs(File("logs", "${sanitize(config.skill)}-${sessionId()}"))
        val orchestrator = orchestratorFactory.create(config.orchestrator)
        val judge = BenchJudge(orchestrator, JudgePromptFile.resolve(cliArgs.judgePrompt), sessionLogs)
        val benchmarkRunner = BenchmarkRunner(harnessFactory, judge, sessionLogs)
        val dataset: Dataset = datasetLoader.load(config.datasetPath)

        CommandRunner(benchmarkRunner, reportWriter, orchestrator, sessionLogs).run(cliArgs.command, config, dataset)
        println("logs: ${sessionLogs.dirPath}")
    } catch (e: SkillbenchError) {
        System.err.println("ошибка: ${e.message}")
        exitProcess(1)
    }
}

private fun sessionId(): String =
    LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))

// A skill name may contain '/', replace it with '-' for the directory name.
private fun sanitize(name: String): String = name.replace('/', '-').replace('\\', '-')
