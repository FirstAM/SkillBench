package skillbench.proxy.infrastructure

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

internal class CodexCli(
    private val binary: String,
    isolatedHome: Path? = null,
) {
    private val projectHome = isolatedHome?.toAbsolutePath()?.normalize()
    val home: Path? = projectHome ?: inheritedPath("CODEX_HOME")

    fun command(arguments: List<String>): ProcessBuilder {
        val builder = ProcessBuilder(listOf(binary) + arguments)
        val environment = builder.environment()
        if (home != null) {
            environment["CODEX_HOME"] = home.toString()
        }
        if (projectHome != null) {
            createHome(projectHome)
            environment.remove("CODEX_SQLITE_HOME")
        } else {
            inheritedPath("CODEX_SQLITE_HOME")?.let { environment["CODEX_SQLITE_HOME"] = it.toString() }
        }
        return builder
    }

    // Both backends run in temporary directories, so resolve relative paths before changing directory.
    private fun inheritedPath(name: String): Path? {
        val value = System.getenv(name)?.takeIf { it.isNotBlank() }
            ?: return null
        return Path.of(value).toAbsolutePath().normalize()
    }

    private fun createHome(home: Path) {
        if ("posix" in home.fileSystem.supportedFileAttributeViews()) {
            val ownerOnly = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------"))
            Files.createDirectories(home, ownerOnly)
        } else {
            Files.createDirectories(home)
        }
    }
}
