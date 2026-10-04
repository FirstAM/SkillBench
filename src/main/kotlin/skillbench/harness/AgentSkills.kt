package skillbench.harness

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File
import java.nio.file.Files

private val logger = KotlinLogging.logger {}

// Agent-shared project-local skills folder: opencode and pi scan it natively; claude-code and
// cursor get a copy in their own folder. In Docker mounted at /work/.agents/skills (cwd=/work).
const val AGENTS_SKILLS_DIR = ".agents/skills"

// Copies all skills from the shared .agents/skills into the folder a CLI actually scans
// (.claude/skills, .cursor/skills). The target is wiped first (stale skills must not conflict),
// and a leftover symlink is replaced with a real folder, otherwise the copy would write into
// its own source. logTag — the harness name for the log lines.
fun copySkillsInto(sourceDir: File, targetDir: File, logTag: String) {
    val targetPath = targetDir.toPath()
    if (Files.isSymbolicLink(targetPath)) {
        logger.info { "[$logTag] $targetDir was a symlink (${Files.readSymbolicLink(targetPath)}) — replacing it with a real folder" }
        Files.delete(targetPath)
    }
    Files.createDirectories(targetPath)
    val existing = targetDir.listFiles { file: File -> file.isDirectory }.orEmpty()
    if (existing.isNotEmpty()) {
        logger.info { "[$logTag] deleting existing skills in $targetDir: ${existing.joinToString(", ") { it.name }}" }
        existing.forEach { it.deleteRecursively() }
    }
    sourceDir.listFiles { file: File -> file.isDirectory }?.forEach { skillDir ->
        skillDir.copyRecursively(File(targetDir, skillDir.name))
    }
    logger.info { "[$logTag] skills copied: $sourceDir -> $targetDir" }
}

// Looks up an executable like `which`: an explicit path is checked as-is, a bare name — through PATH.
fun findExecutable(command: String): File? {
    if (command.contains(File.separatorChar)) {
        return File(command).takeIf { it.canExecute() }
    }
    val path = System.getenv("PATH") ?: return null
    return path.split(File.pathSeparatorChar)
        .map { File(it, command) }
        .firstOrNull { it.canExecute() }
}
