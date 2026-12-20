package skillbench.proxy.infrastructure

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.WRITE

internal fun Path.replaceAtomically(contents: String) {
    val temp = Files.createTempFile(parent, ".proxy-", ".tmp")
    try {
        Files.writeString(temp, contents)
        FileChannel.open(temp, WRITE).use { it.force(true) }
        Files.move(temp, this, ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(temp)
    }
}
