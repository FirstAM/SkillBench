package skillbench.report

import kotlinx.serialization.json.Json
import skillbench.judge.ScoredReport
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class ReportWriter(
    private val json: Json,
    private val outputDir: String = "result",
) {
    fun write(report: ScoredReport): File {
        val dir = File(outputDir).apply { mkdirs() }
        val timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val file = File(dir, "${report.skill}-$timestamp.json")
        file.writeText(json.encodeToString(ScoredReport.serializer(), report))
        return file
    }
}
