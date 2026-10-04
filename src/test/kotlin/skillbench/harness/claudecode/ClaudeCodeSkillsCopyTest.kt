package skillbench.harness.claudecode

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ClaudeCodeSkillsCopyTest {

    private fun tempDir() = Files.createTempDirectory("cc-skills-test").toFile().apply { deleteOnExit() }

    private fun skill(root: java.io.File, name: String, body: String) =
        java.io.File(root, name).apply { mkdirs() }.let { dir ->
            java.io.File(dir, "SKILL.md").writeText(body)
            dir
        }

    @Test
    fun copiesSkillsAndRefreshesStaleCopies() {
        val source = tempDir()
        val target = tempDir()
        skill(source, "probe", "v1")

        copySkillsToClaudeDir(source, target)
        assertEquals("v1", java.io.File(target, "probe/SKILL.md").readText())

        // autotune edits the source between iterations — the copy must be refreshed,
        // and files removed from the source skill must disappear from the copy
        skill(source, "probe", "v2")
        java.io.File(target, "probe/stale.md").writeText("stale")
        copySkillsToClaudeDir(source, target)

        assertEquals("v2", java.io.File(target, "probe/SKILL.md").readText())
        assertFalse(java.io.File(target, "probe/stale.md").exists(), "устаревший файл копии должен удаляться")
    }

    @Test
    fun deletesAllExistingSkillsBeforeCopying() {
        val source = tempDir()
        val target = tempDir()
        skill(source, "probe", "bench")
        skill(target, "leftover-skill", "from a previous run")

        copySkillsToClaudeDir(source, target)

        assertFalse(java.io.File(target, "leftover-skill").exists(), "старые скилы должны удаляться перед копированием")
        assertTrue(java.io.File(target, "probe/SKILL.md").isFile)
    }

    @Test
    fun replacesLeftoverSymlinkWithRealFolder() {
        val source = tempDir()
        val parent = tempDir()
        skill(source, "probe", "body")
        val link = java.io.File(parent, "skills")
        Files.createSymbolicLink(link.toPath(), source.toPath())

        copySkillsToClaudeDir(source, link)

        assertFalse(Files.isSymbolicLink(link.toPath()), "симлинк должен замениться папкой")
        assertEquals("body", java.io.File(link, "probe/SKILL.md").readText())
        // source must survive the replacement
        assertEquals("body", java.io.File(source, "probe/SKILL.md").readText())
    }
}
