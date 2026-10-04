package skillbench.cli

enum class Command(val cli: String) {
    RUN("run"),
    TUNE("tune");

    companion object {
        fun from(value: String?): Command? = entries.firstOrNull { it.cli == value }
    }
}
