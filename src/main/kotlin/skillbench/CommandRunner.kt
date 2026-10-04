package skillbench

import skillbench.autotune.AutoTuner
import skillbench.benchmark.BenchmarkRunner
import skillbench.cli.Command
import skillbench.config.RunConfig
import skillbench.dataset.Dataset
import skillbench.error.ConfigError
import skillbench.orchestrator.Orchestrator
import skillbench.report.ReportWriter
import skillbench.session.SessionLogs
import java.io.File

class CommandRunner(
    private val benchmarkRunner: BenchmarkRunner,
    private val reportWriter: ReportWriter,
    private val orchestrator: Orchestrator,
    private val sessionLogs: SessionLogs,
) {
    fun run(command: Command, config: RunConfig, dataset: Dataset) {
        when (command) {
            Command.RUN -> runBenchmark(config, dataset)
            Command.TUNE -> tune(config, dataset)
        }
    }

    private fun runBenchmark(config: RunConfig, dataset: Dataset) {
        val scored = benchmarkRunner.runSkillBenchmark(config, dataset)
        println("report: ${reportWriter.write(scored).path}")
    }

    private fun tune(config: RunConfig, dataset: Dataset) {
        val skillPath = config.skillPath
            ?: throw ConfigError("для команды tune нужен skill_path в конфиге")
        val skillFile = File(skillPath)
        if (!skillFile.isFile) throw ConfigError("skill file not found: $skillPath")

        val autoTuner = AutoTuner(benchmarkRunner, orchestrator, skillFile, sessionLogs, config.autotuneMaxIterations)
        val result = autoTuner.tune(config, dataset)

        println("autotune: passed=${result.passed} iterations=${result.iterations}")
        println("report: ${reportWriter.write(result.finalReport).path}")
    }
}
