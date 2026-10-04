package skillbench.cli

data class CliArgs(
    val command: Command,
    val configPath: String,
    val judgePrompt: String? = null, // in case the default prompt is overridden
)

class ArgsParser(
    private val defaultConfigPath: String = "skillbench.yaml",
) {

    fun parse(args: Array<String>): CliArgs {
        val command = Command.from(args.firstOrNull())
            ?: throw IllegalArgumentException("usage: skillbench <run|tune> [-c skillbench.yaml] [-j prompts/judge.md]")

        var configPath = defaultConfigPath
        var judgePrompt: String? = null
        var i = 1
        while (i < args.size) {
            when (args[i]) {
                "-c", "--config" -> {
                    configPath = args.getOrNull(i + 1)
                        ?: throw IllegalArgumentException("после ${args[i]} ожидается путь")
                    i += 2
                }

                "-j", "--judge-prompt" -> {
                    judgePrompt = args.getOrNull(i + 1)
                        ?: throw IllegalArgumentException("после ${args[i]} ожидается путь")
                    i += 2
                }

                else -> i++
            }
        }

        return CliArgs(command = command, configPath = configPath, judgePrompt = judgePrompt)
    }
}
