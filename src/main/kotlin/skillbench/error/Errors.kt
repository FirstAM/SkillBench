package skillbench.error

open class SkillbenchError(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

class ExecutorError(message: String, cause: Throwable? = null) : SkillbenchError(message, cause)

class HarnessError(message: String, cause: Throwable? = null) : SkillbenchError(message, cause)

class ConfigError(message: String, cause: Throwable? = null) : SkillbenchError(message, cause)

class DatasetError(message: String, cause: Throwable? = null) : SkillbenchError(message, cause)

class BackendError(message: String, cause: Throwable? = null) : SkillbenchError(message, cause)
