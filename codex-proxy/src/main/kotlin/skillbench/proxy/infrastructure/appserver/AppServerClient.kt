package skillbench.proxy.infrastructure.appserver

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.slf4j.LoggerFactory
import skillbench.proxy.application.SavedThread
import skillbench.proxy.application.SessionStore
import skillbench.proxy.application.ThreadClient
import skillbench.proxy.application.ThreadManager
import skillbench.proxy.application.UsageStore
import skillbench.proxy.domain.AvailableModel
import skillbench.proxy.domain.CodexFailure
import skillbench.proxy.domain.CompletionRequest
import skillbench.proxy.domain.CompletionResult
import skillbench.proxy.domain.WeeklyLimit
import skillbench.proxy.domain.ThreadConfig
import skillbench.proxy.infrastructure.CodexCli
import skillbench.proxy.infrastructure.StructuredOutput

internal class AppServerClient(codex: CodexCli, private val store: SessionStore, usageStore: UsageStore) : ThreadClient, AutoCloseable {
    private val process = AppServerProcess(codex)
    private val threads = ThreadManager(this, store, usageStore, StructuredOutput::decode)
    private val startup = Mutex()
    private var initialized = false
    private val ids = AtomicLong()

    // A request ID matches one command to its acknowledgement, not a conversation.
    private val pendingReplies = ConcurrentHashMap<Long, CompletableDeferred<AppServerProtocol.Message>>()

    val running: Boolean get() = process.running

    init {
        process.start(::receive, ::disconnected)
    }

    suspend fun complete(request: CompletionRequest, effort: String?): CompletionResult {
        initialize()
        return threads.complete(request, effort)
    }

    suspend fun weeklyLimit(): WeeklyLimit? {
        initialize()
        return AppServerProtocol.weeklyLimit(exchange("account/rateLimits/read", buildJsonObject {}))
    }

    suspend fun listModels(): List<AvailableModel> {
        initialize()
        val models = mutableListOf<AvailableModel>()
        val seen = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val result = exchange("model/list", AppServerProtocol.modelList(cursor))
            val page = try {
                AppServerProtocol.modelPage(result)
            } catch (_: IllegalArgumentException) {
                throw CodexFailure("Invalid model list from Codex")
            }
            for (model in page.data) {
                if (!model.hidden) {
                    models.add(AvailableModel(model.id, model.displayName ?: model.id))
                }
            }
            cursor = page.nextCursor
            if (cursor != null && !seen.add(cursor)) {
                throw CodexFailure("Repeated model list cursor from Codex")
            }
        } while (cursor != null)
        return models
    }

    private suspend fun initialize() = startup.withLock {
        if (initialized) {
            return@withLock
        }
        try {
            call("initialize", AppServerProtocol.initialize)
            send(AppServerProtocol.encode("initialized", buildJsonObject {}))
            initialized = true
        } catch (e: Exception) {
            close()
            throw e
        }
    }

    override suspend fun startThread(config: ThreadConfig, persistent: Boolean): String {
        val result = call("thread/start", AppServerProtocol.threadStart(config, persistent))
        val id = result.thread?.id
            ?: throw CodexFailure("Missing app-server thread ID")
        // The writer queues this before turn/start. An unsupported naming command must not fail the turn.
        if (persistent && config.name != null) {
            sendBestEffort("thread/name/set", AppServerProtocol.threadName(id, config.name))
        }
        return id
    }

    override suspend fun resumeThread(thread: SavedThread, config: ThreadConfig): Boolean {
        return try {
            val result = call("thread/turns/list", AppServerProtocol.latestTurn(thread.id))
            val latest = result.data?.singleOrNull()
            if (latest?.id != thread.lastTurnId || latest.status != "completed") {
                return false
            }
            // The previous server's temporary working directory may no longer exist.
            val params = AppServerProtocol.threadResume(thread.id, config, process.workingDirectory)
            val resumed = call("thread/resume", params).thread
            resumed?.id == thread.id
        } catch (e: CodexFailure) {
            if (!running) {
                throw e
            }
            false
        }
    }

    override suspend fun startTurn(threadId: String, request: CompletionRequest, effort: String?): String {
        val params = AppServerProtocol.turnStart(threadId, request, effort)
        val result = try {
            call("turn/start", params)
        } catch (rejection: CodexFailure) {
            if (!rejection.inputTooLarge) throw rejection
            // Injection changes history without completing a turn. Never resume the old
            // checkpoint if the process stops between injection and the next completed turn.
            request.conversation?.let { store.invalidate(it.context, threadId) }
            LoggerFactory.getLogger(AppServerClient::class.java).warn(
                "[proxy] thread=${threadId.takeLast(8)} ${rejection.message} | using thread/inject_items",
            )
            try {
                exchange("thread/inject_items", AppServerProtocol.injectPrompt(threadId, request.prompt))
            } catch (failure: CodexFailure) {
                throw CodexFailure(
                    "${rejection.message}. ${failure.message}",
                    inputTooLarge = failure.inputTooLarge || failure.rpcCode == -32601,
                    rpcCode = failure.rpcCode,
                )
            }
            val followUp = request.copy(prompt = "Respond to the preceding harness request using the required output schema.")
            call("turn/start", AppServerProtocol.turnStart(threadId, followUp, effort))
        }
        return result.turn?.id ?: throw CodexFailure("Missing app-server turn ID")
    }

    override fun interrupt(threadId: String, turnId: String) {
        sendBestEffort("turn/interrupt", buildJsonObject {
            put("threadId", threadId)
            put("turnId", turnId)
        })
    }

    override fun unsubscribe(threadId: String) {
        sendBestEffort("thread/unsubscribe", buildJsonObject { put("threadId", threadId) })
    }

    private suspend fun call(method: String, params: JsonObject): AppServerProtocol.Result {
        val result = exchange(method, params)
        return try {
            AppServerProtocol.result(result)
        } catch (_: IllegalArgumentException) {
            throw CodexFailure("Invalid response to $method")
        }
    }

    private suspend fun exchange(method: String, params: JsonObject): JsonObject {
        val id = ids.incrementAndGet()
        val reply = CompletableDeferred<AppServerProtocol.Message>()
        pendingReplies[id] = reply
        try {
            send(AppServerProtocol.encode(method, params, id))
            val response = reply.await()
            if (response.error != null) {
                throw response.error.failure(method)
            }
            return response.result
                ?: throw CodexFailure("Invalid response to $method")
        } finally {
            pendingReplies.remove(id)
        }
    }

    private fun send(line: String) {
        if (!process.trySend(line)) {
            throw CodexFailure("Codex app-server unavailable")
        }
    }

    private fun sendBestEffort(method: String, params: JsonObject) {
        process.trySend(AppServerProtocol.encode(method, params, ids.incrementAndGet()))
    }

    private fun receive(line: String) {
        val message = AppServerProtocol.decode(line)
        when {
            message.method == null -> receiveReply(message)
            message.method == "item/tool/call" && message.id != null ->
                process.replyToTool { AttachmentTool.reply(message.id, message.params, threads) }
            // The harness owns tool execution and approvals.
            message.id != null -> process.trySend(AppServerProtocol.reject(message.id))
            message.params != null -> receiveNotification(message.method, message.params)
        }
    }

    private fun receiveReply(message: AppServerProtocol.Message) {
        val id = message.id?.longOrNull
            ?: return
        val reply = pendingReplies[id]
        if (reply != null) {
            reply.complete(message)
        } else {
            // thread/start may return after its caller timed out.
            val result = message.result
                ?: return
            if ("thread" in result) {
                AppServerProtocol.result(result).thread?.id?.let(::unsubscribe)
            }
        }
    }

    private fun receiveNotification(method: String, params: JsonObject) {
        val threadId = params["threadId"]?.jsonPrimitive?.contentOrNull
            ?: return
        when (method) {
            "thread/tokenUsage/updated" -> {
                val update = AppServerProtocol.usage(params)
                    ?: return
                threads.onTokenUsage(threadId, update.turnId, update.tokenUsage.total, update.tokenUsage.last)
            }
            "item/completed" -> {
                val item = params["item"]?.jsonObject
                    ?: return
                val turnId = params["turnId"]?.jsonPrimitive?.contentOrNull
                    ?: return
                when (item["type"]?.jsonPrimitive?.content) {
                    "agentMessage" -> threads.onAgentMessage(threadId, turnId, item["text"]?.jsonPrimitive?.contentOrNull)
                    "contextCompaction" -> threads.onCompaction(threadId, turnId)
                }
            }
            "turn/completed" -> {
                val turn = AppServerProtocol.completedTurn(params)
                    ?: return
                threads.onTurnCompleted(threadId, turn.id, turn.failure())
            }
        }
    }

    private fun disconnected(failure: CodexFailure) {
        pendingReplies.values.forEach { it.completeExceptionally(failure) }
        threads.onDisconnect(failure)
    }

    @Synchronized
    override fun close() {
        process.close()
        disconnected(CodexFailure("Codex app-server disconnected"))
    }
}
