package skillbench.harness

import skillbench.config.ClientType
import skillbench.model.RunResult

interface Harness {
    val type: ClientType
    val model: String
    fun setup(skillName: String)
    fun run(prompt: String, skillName: String?): RunResult
}
