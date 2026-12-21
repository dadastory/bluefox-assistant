package ai.bluefox

import android.content.Context
import com.google.adk.kt.agents.Instruction
import com.google.adk.kt.agents.LlmAgent
import com.google.adk.kt.agents.RunConfig
import com.google.adk.kt.agents.StreamingMode
import com.google.adk.kt.agents.ToolExecutionMode
import com.google.adk.kt.models.openai.ChatCompletions
import com.google.adk.kt.runners.InMemoryRunner
import com.google.adk.kt.types.Content
import com.google.adk.kt.types.HttpOptions
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** One instance per provider configuration. Never reuse a session across credentials. */
internal class AssistantAgent(
    private val context: Context,
    baseUrl: String,
    model: String,
    apiKey: String,
    private val confirm: suspend (Op, String) -> Boolean,
    private val status: (String) -> Unit,
    testOnly: Boolean = false,
) : AutoCloseable {
    private val turns = Mutex()
    private val closed = AtomicBoolean()
    @Volatile private var active: Job? = null
    private val endpoint = try {
        URI(baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions"))
    } catch (_: java.net.URISyntaxException) {
        throw IllegalArgumentException(context.getString(R.string.agent_endpoint))
    }.apply {
        require(scheme.equals("https", true) && host != null && userInfo == null &&
            query == null && fragment == null) { context.getString(R.string.agent_endpoint) }
    }
    private val runner = InMemoryRunner(
        agent = LlmAgent(
            name = "bluefox",
            model = ChatCompletions(model, apiKey, HttpOptions(baseUrl = endpoint.toString())),
            instruction = Instruction(context.getString(R.string.agent_instruction)),
            tools = if (testOnly) emptyList() else DeviceTools(context,endpoint.host,confirm,status,::checkOpen).all(),
        ),
        appName = "bluefox",
    )

    suspend fun ask(text: String, onText: (String) -> Unit): String = turns.withLock {
        require(text.isNotBlank()) { context.getString(R.string.agent_empty) }
        coroutineScope {
            active = currentCoroutineContext().job
            try {
                checkOpen()
                withContext(Dispatchers.Main.immediate) { status(context.getString(R.string.agent_thinking)) }
                val answer = StringBuilder()
                var roundStart = 0
                runner.runAsync(
                    userId = "local",
                    sessionId = "conversation",
                    newMessage = Content.fromText("user", text),
                    runConfig = RunConfig(
                        streamingMode = StreamingMode.SSE,
                        toolExecutionMode = ToolExecutionMode.SEQUENTIAL,
                        maxLlmCalls = 10,
                    ),
                ).collect { event ->
                    checkOpen()
                    check(event.errorCode == null && event.errorMessage == null) { context.getString(R.string.agent_response_error) }
                    if (event.author != "bluefox") return@collect
                    val chunk = event.content?.text().orEmpty()
                    // ChatCompletions emits deltas followed by an aggregate for each model call.
                    if (chunk.isNotEmpty()) {
                        val duplicate = !event.partial && answer.substring(roundStart) == chunk
                        if (!duplicate) {
                            if (!event.partial) answer.setLength(roundStart)
                            answer.append(chunk)
                            withContext(Dispatchers.Main.immediate) { onText(answer.toString()) }
                        }
                    }
                    if (!event.partial) roundStart = answer.length
                }
                check(answer.isNotBlank()) { context.getString(R.string.agent_no_text) }
                answer.toString()
            } finally {
                active = null
            }
        }
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            active?.cancel()
            runner.close()
        }
    }

    private suspend fun checkOpen() {
        currentCoroutineContext().ensureActive()
        if (closed.get()) throw CancellationException(context.getString(R.string.agent_closed))
    }
}
