package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.auth.obj
import io.github.colonelpanic8.freefall.auth.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.util.UUID

enum class SessionPhase {
    CONNECTING,
    LISTENING,
    ACTING,
    THINKING,
}

enum class SessionOutcome {
    COMPLETED,
    CANCELLED,
    FAILED,
    UNKNOWN,
}

data class PhoneActionStep(
    val number: Int,
    val kind: String,
    val detail: String,
    val status: String,
    val durationMs: Long = 0L,
    val backend: String = "",
    val waitMs: Long = 0L,
    val reason: String? = null,
    val retried: Boolean = false,
    val frameResult: MainFrameResult? = null,
    val staleByMs: Long? = null,
    val blockedBy: Int? = null,
    val matchedSleepMs: Long? = null,
    val clockIssue: String? = null,
    val auxiliaryInput: Boolean = false,
)

data class SessionProgress(
    val phase: SessionPhase,
    val statusLine: String,
    val latestReply: String? = null,
    val steps: List<PhoneActionStep> = emptyList(),
    val effects: Int = 0,
)

data class SessionResult(
    val outcome: SessionOutcome,
    val summary: String,
    val effects: Int,
    val steps: List<PhoneActionStep>,
    val latestReply: String? = null,
)

/**
 * Runs one live Skydive session: stays open for spoken and typed follow-ups until the user,
 * the model (`hangup`), or the service ends it. Screen capture runs concurrently with command delivery.
 */
class SkydiveAgent(
    private val session: SkydiveSession,
    private val nanoTime: () -> Long = System::nanoTime,
    private val currentTimeMillis: () -> Long = System::currentTimeMillis,
) {
    private val control = Any()

    private data class Correction(
        val revision: Long,
        val text: String,
    )

    private val corrections = Channel<Correction>(Channel.UNLIMITED)
    private var exchange: Job? = null

    @Volatile private var interrupted = false
    private var interruptedRevision = 0L
    private var execution: Job? = null

    @Volatile var isStopped = false
        private set

    @Volatile var revision = 0L
        private set

    private val steps = mutableListOf<PhoneActionStep>()
    var effects = 0
        private set

    private val device get() = if (session.television) "TV" else "phone"
    private val inputSummary get() = if (effects == 1) "1 $device input" else "$effects $device inputs"
    private val idle get() = session.microphoneProblem?.let { "Watching the screen. $it" } ?: "Listening and watching"
    private var uncertain = false
    private var uncertainReason: String? = null
    private val acknowledged = mutableMapOf<String, JsonObject>()
    private val pending = mutableSetOf<String>()
    private var sentRevision = 0L
    private var checking = false
    private var unsupported = 0
    private var serviceLabels = 0
    private var answers = 0
    private var drawings = 0
    private var skippedDrawings = 0
    private var latestReply: String? = null
    private var startNanos = 0L
    private var lastInputNtpMillis = 0L
    private var lastVisibleSince: Long? = null
    private val tapSource get() = session as? TapFrameSource
    private var lastTap: TapSequence? = null
    private val mainSource get() = tapSource?.takeIf { !session.television && isMainPhoneRoute(session.backend) && it.tracksTaps }
    private var observation: Pair<Int, ObservedTap>? = null
    private var editorTap: ObservedTap? = null
    private var textPause: String? = null
    private val rejectionSteps = mutableMapOf<String, Int>()
    private val virtualApps get() = !session.television && session.backend == "shizuku-virtual" && session.supportsPinch
    private var expectAppFrame = false

    @Volatile private var connected = false
    private lateinit var commands: SkydiveCommands
    private lateinit var report: (SessionProgress) -> Unit

    fun sendFollowUp(text: String) {
        require(text.isNotBlank())
        synchronized(control) {
            if (isStopped) return
            revision++
            corrections.trySend(Correction(revision, text))
        }
    }

    /** The protocol has no voice turn ID. Only a fresh peer can safely accept more commands. */
    fun interruptCurrentWork() {
        val old =
            synchronized(control) {
                val job = exchange ?: return
                if (isStopped || interrupted) return
                interrupted = true
                interruptedRevision = revision
                while (corrections.tryReceive().isSuccess) {
                    // Drop messages belonging to the interrupted conversation.
                }
                job
            }
        session.interrupt()
        old.cancel()
    }

    fun cancel() {
        synchronized(control) {
            isStopped = true
            execution?.cancel()
        }
    }

    suspend fun run(
        goal: String,
        onProgress: (SessionProgress) -> Unit,
    ): SessionResult =
        supervisorScope {
            val work =
                async(start = CoroutineStart.LAZY) {
                    report = onProgress
                    startNanos = nanoTime()
                    progress(SessionPhase.CONNECTING, "Connecting to the $device screen…")
                    runExchanges(goal)
                }
            synchronized(control) {
                check(execution == null)
                execution = work
                if (isStopped) work.cancel()
            }
            try {
                work.await()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                when {
                    !isStopped -> failure("The Skydive connection timed out.")
                    connected -> result(SessionOutcome.COMPLETED, "Session ended after $inputSummary.")
                    else -> result(SessionOutcome.CANCELLED, "Stopped Freefall.")
                }
            } catch (_: SkydiveDisconnected) {
                disconnected()
            } catch (_: ClosedReceiveChannelException) {
                disconnected()
            } catch (error: SkydiveFailure) {
                val failed = failure(checkNotNull(error.message))
                if (connected) {
                    withContext(NonCancellable) {
                        withTimeoutOrNull(SHUTDOWN_TIMEOUT_MILLIS) { session.showStopReason(failed.summary) }
                    }
                }
                failed
            } catch (_: Exception) {
                failure("The Skydive screen connection failed. Check the network and screen control setup.")
            } finally {
                lastTap = null
                corrections.close()
                withContext(NonCancellable) {
                    withTimeoutOrNull(SHUTDOWN_TIMEOUT_MILLIS) { work.cancelAndJoin() }
                    withTimeoutOrNull(SHUTDOWN_TIMEOUT_MILLIS) { session.close() }
                }
            }
        }

    private suspend fun runExchanges(goal: String): SessionResult {
        var display = session.connect(goal)
        while (true) {
            commands = SkydiveCommands(display, session.supportsPinch, session.television, virtualApps)
            expectAppFrame = false
            connected = true
            try {
                return receiveCommands()
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (!interrupted) throw cancelled
            } finally {
                synchronized(control) { exchange = null }
                commands.releaseModifiers()
                commands.discardDrag()
            }
            val pause = textPause
            textPause = null
            if (pause != null) {
                // The old stream has already stopped. A local choice cannot authorize sending
                // anything. On resumption a new peer must hear a new instruction.
                latestReply = pause
                progress(SessionPhase.THINKING, pause)
                val approved = session.confirmTextRestart(pause)
                currentCoroutineContext().ensureActive()
                if (!approved || isStopped || interruptedRevision != revision) {
                    return result(SessionOutcome.FAILED, pause)
                }
            }
            pending.clear()
            acknowledged.clear()
            rejectionSteps.clear()
            observation = null
            editorTap = null
            checking = false
            sentRevision = interruptedRevision
            latestReply = null
            answers = 0
            unsupported = 0
            lastTap = null
            lastVisibleSince = null
            lastInputNtpMillis = 0
            progress(
                SessionPhase.CONNECTING,
                if (pause == null) "Interrupted. Reconnecting before the next request…" else "正在重新连接，请稍后重新说出指令…",
            )
            display = session.reconnect()
        }
    }

    private suspend fun receiveCommands(): SessionResult =
        coroutineScope {
            val job = checkNotNull(coroutineContext[Job])
            synchronized(control) {
                interrupted = false
                exchange = job
            }
            val video =
                launch {
                    session.stream()
                    throw SkydiveFailure("Freefall stopped receiving screen frames.")
                }
            try {
                session.awaitScreenStart()
                progress(SessionPhase.LISTENING, idle)
                var terminal: SessionResult? = null
                while (terminal == null) {
                    currentCoroutineContext().ensureActive()
                    terminal =
                        select {
                            corrections.onReceive { correction ->
                                steer(correction)
                                null
                            }
                            session.events.onReceive { receive(Json.parseToJsonElement(it).jsonObject) }
                        }
                }
                terminal
            } finally {
                video.cancel()
            }
        }

    private fun result(
        outcome: SessionOutcome,
        summary: String,
    ) = if (uncertain) {
        SessionResult(
            SessionOutcome.UNKNOWN,
            uncertainReason ?: "Freefall lost the result of a $device input. Check the screen before retrying.",
            effects,
            steps.toList(),
            latestReply,
        )
    } else if (outcome == SessionOutcome.COMPLETED && effects == 0 && answers == 0 && serviceLabels == 0 && drawings == 0) {
        val detail =
            session.streamProblem?.let { "$it." } ?: if (skippedDrawings > 0) "No drawings could be shown." else "No reply received."
        SessionResult(outcome, "$summary $detail", effects, steps.toList(), latestReply)
    } else {
        SessionResult(outcome, summary, effects, steps.toList(), latestReply)
    }

    private fun failure(reason: String) =
        result(
            SessionOutcome.FAILED,
            if (effects > 0) "$reason Earlier inputs ($effects) may have changed the $device." else reason,
        )

    private fun disconnected(event: JsonObject? = null): SessionResult {
        val reason = event?.code("reason")
        return when {
            event == null -> failure("Skydive disconnected.")
            reason?.endsWith("_error") == true -> failure("Skydive closed the session ($reason).")
            else -> result(SessionOutcome.COMPLETED, "Skydive closed the session${reason?.let { " ($it)" }.orEmpty()} after $inputSummary.")
        }
    }

    private fun JsonObject.code(vararg keys: String): String? {
        val source = obj("error") ?: this
        return keys.firstNotNullOfOrNull { key -> source.str(key)?.takeIf { it != "error" && CODE.matches(it) } }
    }

    private fun progress(
        phase: SessionPhase,
        message: String,
    ) = report(SessionProgress(phase, message, latestReply, steps.toList(), effects))

    private fun send(
        type: String,
        fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): String {
        val eventId = "evt_" + UUID.randomUUID().toString().replace("-", "")
        val event =
            buildJsonObject {
                put("event_id", eventId)
                put("type", type)
                fields()
            }.toString()
        if (event.toByteArray().size > 65536) throw SkydiveFailure("The Skydive message exceeded its 64 KiB protocol limit.")
        if (!session.send(event)) throw SkydiveDisconnected()
        return eventId
    }

    private fun steer(correction: Correction) {
        if (interrupted || isStopped) return
        commands.discardDrag()
        commands.releaseModifiers()
        lastTap = null
        pending +=
            send("input.text.append") {
                put("text", correction.text)
                put("source", "typed")
                put("submission_id", UUID.randomUUID().toString())
            }
        sentRevision = correction.revision
        progress(SessionPhase.THINKING, "Sending your message…")
    }

    private suspend fun receive(event: JsonObject): SessionResult? {
        currentCoroutineContext().ensureActive()
        if (interrupted || isStopped) return null
        when (event.str("type")) {
            "input.accepted" -> {
                if (pending.remove(event.str("client_event_id")) && pending.isEmpty()) {
                    progress(SessionPhase.THINKING, "Message received")
                }
            }

            "computer.safety.started" -> {
                lastTap = null
                checking = true
                progress(SessionPhase.THINKING, "Checking the action…")
            }

            "computer.safety.finished" -> {
                if (event.str("outcome") == "blocked") {
                    val reason = "Freefall stopped. OpenAI blocked an action."
                    session.showStopReason(reason)
                    return failure(reason)
                }
                checking = false
                tapSource?.safetyCheckHandled()
            }

            "computer.commands" -> {
                return batch(event["updates"] as? JsonArray ?: return failure("Skydive sent an invalid command batch."))
            }

            "annotations.clear" -> {
                session.draw(commands.clearInk().ink)
            }

            "computer.label.updated" -> {
                val text = event.displayText() ?: event.obj("label")?.displayText()
                if (text != null) serviceLabels++
                if (session.overlayProblem == null) session.showLabel(text)
                if (answers == 0 && text != null) {
                    latestReply = text
                    session.showReply(text)
                }
                spoken(text)
            }

            "error" -> {
                val code = event.code("code", "type", "reason")
                return failure("Skydive reported a session error${code?.let { " ($it)" }.orEmpty()}.")
            }

            "session.closed" -> {
                return disconnected(event)
            }
        }
        return null
    }

    private suspend fun batch(updates: JsonArray): SessionResult? {
        observation = null
        val results = mutableListOf<JsonObject>()
        var terminal: SessionResult? = null
        val precedingBatch = lastInputNtpMillis
        val previousEffects = effects
        val fresh = session.frameAfterInput
        var broken = false
        var blockedBy: Int? = null
        var refresh: Pair<Int, Long>? = null
        val main = mainSource
        // Keep the same boundary as precedingBatch for a single authorized tap sequence.
        val batchGeneration = main?.tapGeneration
        val batchVisible = session.visibleSinceMillis
        // Never use a queued key or text action on a newly opened app. A new batch and a
        // frame captured after the transition are both required. Ordinary tap chains stay intact.
        if (fresh) expectAppFrame = false
        var waitForPanel = false
        for (update in updates) {
            currentCoroutineContext().ensureActive()
            val item = update.jsonObject
            if (item.str("op") != "ready") continue
            val id = item.str("command_id")?.takeIf(String::isNotBlank) ?: return failure("Skydive sent a command without an ID.")
            val previous = acknowledged[id]
            if (previous != null) {
                results += previous
                if (previous.str("status") != "succeeded") {
                    if (!broken) blockedBy = rejectionSteps[id]
                    broken = true
                }
                continue
            }
            val stepCount = steps.size
            val command = item.obj("command") ?: return failure("Skydive sent a command without a body.")
            val capture = (item["input_video_capture_ntp_ms"] as? JsonPrimitive)?.longOrNull ?: 0
            val visibleSince = session.visibleSinceMillis
            if (lastVisibleSince != visibleSince) {
                commands.discardDrag()
                lastTap = null
                editorTap = null
                lastVisibleSince = visibleSince
            }
            val minimumCapture = maxOf(precedingBatch, (visibleSince ?: 0L) + NTP_EPOCH_MILLIS)
            val early = capture > 0L && capture < minimumCapture
            val timing =
                if (capture > 0L && !broken && visibleSince != null && visibleSince == batchVisible && batchGeneration != null) {
                    main.mainFrameTimes?.match(capture, minimumCapture, visibleSince, batchGeneration)
                } else {
                    null
                }
            val matched = timing?.time
            val stale = visibleSince == null || (early && matched == null)
            var output: String? = null
            var succeeded = false
            val type = command.str("type").orEmpty()
            val needsFrame = type in POINTER_COMMANDS || commands.isLocalGesture(command) || (expectAppFrame && type in LOGGED_INPUTS)
            val ready = !needsFrame || (fresh && previousEffects == effects)
            // Only requested taps may revalidate against local frames.
            // Preserve the original stale timestamp, visibility, safety, and interruption gates.
            // A command can already be queued when the first post-tap frame is sent.
            // Without a newer remote capture, recheck that target even across batch boundaries.
            val previousTap = lastTap
            val continuation =
                if (type == "computer.click" && previousTap != null &&
                    (!ready || (capture <= 0 && previousTap.recent()))
                ) {
                    previousTap
                } else {
                    null
                }
            val drawing = type.isSkydiveDrawing()
            val current =
                if (drawing) {
                    visibleSince != null || command.displayText() != null || session.overlayProblem == null
                } else {
                    !broken && (ready || continuation != null) && !stale
                }
            if (textPause == null && current && !checking && pending.isEmpty() && sentRevision == revision && !interrupted) {
                try {
                    val action = commands.parse(command)
                    succeeded = true
                    when (action) {
                        is ScreenCommand.Draw -> {
                            deliver(action.ink)
                        }

                        is ScreenCommand.Input -> {
                            if (virtualApps && (action.kind == "open_app" || action.command.method == "keyboard/input")) {
                                waitForPanel = true
                            }
                            if (action.kind == "open_app") expectAppFrame = true
                            succeeded = performInput(action, type, visibleSince, continuation, ready)
                        }

                        is ScreenCommand.Wait -> {
                            progress(SessionPhase.ACTING, "Waiting…")
                            val correction = withTimeoutOrNull(action.millis) { corrections.receive() }
                            if (correction != null) {
                                steer(correction)
                                succeeded = false
                            } else {
                                progress(SessionPhase.LISTENING, idle)
                            }
                        }

                        ScreenCommand.Move -> {
                            session.moveCursor(commands.x, commands.y)
                        }

                        ScreenCommand.Inspect -> {
                            output = "Android (${commands.x}, ${commands.y})"
                        }

                        ScreenCommand.Finished -> {
                            commands.releaseModifiers()
                            commands.discardDrag()
                        }

                        ScreenCommand.Hangup -> {
                            terminal = result(SessionOutcome.COMPLETED, "Skydive ended the session after $inputSummary.")
                        }
                    }
                } catch (error: MainTextRefusal) {
                    succeeded = false
                    commands.discardDrag()
                    val notice = checkNotNull(error.message)
                    if (main != null && !main.tapBlocked && !uncertain && revision == sentRevision &&
                        steps.size > stepCount && steps.last().status == "not_dispatched"
                    ) {
                        textPause = notice
                    } else {
                        terminal = result(SessionOutcome.FAILED, notice)
                    }
                } catch (error: SkydiveFailure) {
                    succeeded = false
                    val failed = failure(checkNotNull(error.message))
                    if (connected) session.showStopReason(failed.summary)
                    terminal = failed
                } catch (error: IllegalArgumentException) {
                    succeeded = false
                    commands.discardDrag()
                    val kind = type.removePrefix("computer.").takeIf(CODE::matches) ?: "unrecognized"
                    val skipped = "Skipped $kind" + (error as? SkydiveRejected)?.let { ": ${it.reason}" }.orEmpty()
                    if (drawing) skippedDrawings++
                    if (steps.size == stepCount) {
                        steps += PhoneActionStep(steps.size + 1, kind, skipped, "unsupported", backend = session.backend)
                    }
                    if (++unsupported >= UNSUPPORTED_LIMIT) {
                        terminal = failure("Skydive sent $UNSUPPORTED_LIMIT inputs in a row that this $device cannot perform.")
                    } else if (!drawing || command.displayText() == null) {
                        progress(SessionPhase.LISTENING, skipped)
                    }
                }
                if (succeeded) unsupported = 0
            } else {
                commands.discardDrag()
                if (drawing) skippedDrawings++
                // The first failed command can be a move or wait, absent from the old phone log.
                if (!session.television && (type in LOGGED_INPUTS || (main != null && !broken && !drawing))) {
                    val reason =
                        when {
                            broken -> "Previous command failed"
                            visibleSince == null -> "Sharing paused"
                            stale -> "Stale capture"
                            checking -> "Safety check pending"
                            !ready -> "No new frame after input"
                            else -> "Interrupted or safety check"
                        }
                    skippedInput(
                        type,
                        reason,
                        clockIssue = timing?.issue?.takeIf { reason == "Stale capture" },
                        staleByMs = if (main != null && reason == "Stale capture") minimumCapture - capture else null,
                        blockedBy = blockedBy,
                    )
                }
            }
            if (!succeeded) {
                if (main != null) {
                    if (!broken && steps.size == stepCount) {
                        skippedInput(type, if (drawing) "Drawing failed" else "Interrupted before dispatch")
                    }
                    if (!broken && steps.size > stepCount) {
                        val first = steps.last()
                        blockedBy = first.number
                        if (visibleSince != null && first.reason in REFRESHABLE && first.status == "not_dispatched") {
                            refresh = steps.lastIndex to visibleSince
                        }
                    }
                    blockedBy?.let { rejectionSteps[id] = it }
                }
                lastTap = null
                broken = true
            }
            if (matched != null) {
                for (index in stepCount until steps.size) {
                    steps[index] = steps[index].copy(matchedSleepMs = matched.sleep)
                }
            }
            val receipt =
                buildJsonObject {
                    put("command_id", id)
                    put("status", if (succeeded) "succeeded" else "failed")
                    put("timestamp", (nanoTime() - startNanos) / 1000)
                    if (succeeded) {
                        output?.let { put("output", it) }
                    } else {
                        put("code", "execution_failed")
                    }
                }
            acknowledged[id] = receipt
            results += receipt
            if (terminal != null) break
        }
        currentCoroutineContext().ensureActive()
        // Send the first updated video frame before acknowledging the last tap when possible.
        // A timeout never marks a frame fresh, and a correction always cancels the wait.
        val waitForTap = effects != previousEffects && lastTap != null && main == null
        if (terminal == null && (waitForTap || waitForPanel) && !session.frameAfterInput) {
            withTimeoutOrNull(if (waitForTap) 450L else 650L) {
                while (!session.frameAfterInput && !isStopped && !interrupted && revision == sentRevision &&
                    session.visibleSinceMillis != null
                ) {
                    delay(15)
                }
            }
        }
        // Never replay a rejected batch. Submit a newer frame before returning failure so
        // the next independent decision can use it. No user message or synthetic task is sent.
        val recovery = refresh
        val last = observation
        observation = null
        if (terminal == null && textPause == null && main != null) {
            when {
                recovery != null -> {
                    monitorMain(main, recovery.first, recovery.second)
                }

                last != null -> {
                    monitorMain(main, last.first, last.second.before.visibleSince, last.second)
                }

                effects != previousEffects && !session.frameAfterInput -> {
                    // Swipe and text receipts should also give the sender a post-input picture.
                    val token = session.visibleSinceMillis
                    if (token != null) {
                        awaitMainFrame(main, token, nanoTime(), nanoTime) {
                            !isStopped && !interrupted && !checking && pending.isEmpty() && sentRevision == revision &&
                                session.visibleSinceMillis == token
                        }
                    }
                }
            }
        }
        if (results.isNotEmpty()) {
            send("computer.command.results") {
                put("results", JsonArray(results))
                put("held_modifiers", JsonArray(commands.heldModifiers.map(::JsonPrimitive)))
            }
        }
        if (textPause != null && terminal == null) {
            // Reject the rest of this batch first, then abandon even queued batches on this peer.
            // A new command ID does not imply a new voice request.
            interruptCurrentWork()
            currentCoroutineContext().ensureActive()
        }
        return terminal
    }

    private suspend fun monitorMain(
        source: TapFrameSource,
        index: Int,
        visible: Long,
        tap: ObservedTap? = null,
    ) {
        val started = nanoTime()
        val frame =
            awaitMainFrame(source, visible, tap?.completed ?: started, nanoTime, tap) {
                !isStopped && !interrupted && !checking && pending.isEmpty() && sentRevision == revision &&
                    session.visibleSinceMillis == visible
            }
        val step = steps[index]
        steps[index] =
            step.copy(
                frameResult = frame,
                waitMs = step.waitMs + (nanoTime() - started).coerceAtLeast(0L) / 1_000_000L,
            )
        if (!interrupted && !isStopped) progress(SessionPhase.LISTENING, idle)
    }

    private suspend fun deliver(ink: SkydiveInk) {
        val mark = ink as? SkydiveInk.Mark
        mark?.label?.let {
            answers++
            latestReply = it
            session.showReply(it)
            session.showAnswer(it)
            spoken(it)
        }
        if (mark != null) {
            session.overlayProblem?.let {
                if (mark.label != null) return
                throw SkydiveRejected(it)
            }
        }
        session.draw(ink)?.let { throw SkydiveRejected(it) }
        if (mark != null) drawings++
    }

    private fun skippedInput(
        type: String,
        reason: String,
        waitMs: Long = 0,
        staleByMs: Long? = null,
        clockIssue: String? = null,
        blockedBy: Int? = null,
    ): Boolean {
        val label = if (type == "computer.click") "Tap" else "Input"
        steps +=
            PhoneActionStep(
                number = steps.size + 1,
                kind = type.removePrefix("computer."),
                detail = "$label skipped: $reason",
                status = "not_dispatched",
                backend = session.backend,
                reason = safePhoneReason(reason),
                waitMs = waitMs,
                staleByMs = staleByMs,
                clockIssue = clockIssue,
                blockedBy = blockedBy,
            )
        progress(SessionPhase.LISTENING, reason)
        return false
    }

    private suspend fun performInput(
        action: ScreenCommand.Input,
        type: String,
        visibleSince: Long?,
        continuation: TapSequence?,
        ready: Boolean,
    ): Boolean {
        val source = tapSource?.takeIf { it.tracksTaps }
        val main = mainSource
        val tap = action.visual as? InputVisual.Tap
        val target = tap?.takeUnless { it.longPress }?.at
        // A long press may open a composer. Remember it for the following editor check,
        // without ever treating it as an ordinary tap in a sequence.
        val observeAt = if (main != null) tap?.at else target
        var guard = continuation.takeIf { target != null || !ready }
        lastTap = null

        fun active() =
            !isStopped && !interrupted && !checking && pending.isEmpty() && sentRevision == revision &&
                visibleSince != null && session.visibleSinceMillis == visibleSince && source?.tapBlocked != true

        val editor = editorTap.takeIf { action.command.method == "keyboard/input" }
        // Preserve the exact requested count. Each physical tap, including repeats in a single
        // command, needs a fresh target. Losing track of the screen cancels the rest.
        repeat(action.count) { index ->
            val check = guard
            if (index > 0 && source != null && check == null) return skippedInput(type, "No fresh screen")
            var waitMs = 0L
            if (check != null) {
                if (target == null) return skippedInput(type, "Not a single tap")
                val start = nanoTime()
                val reason =
                    check.waitForTarget(target, ::active) { first, second ->
                        // Reuse the same two verified samples as V3 instead of delaying the next tap.
                        observation?.let { (position, prior) ->
                            val result = prior.before.changeOutsideTap(first, second, prior.at)
                            steps[position] = steps[position].copy(frameResult = result)
                        }
                        observation = null
                    }
                waitMs = (nanoTime() - start).coerceAtLeast(0L) / 1_000_000L
                if (reason != null || !active() || !session.frameAfterInput) {
                    return skippedInput(type, reason ?: "Screen paused or changed", waitMs)
                }
            }
            val editorFrame =
                if (editor != null && main != null) {
                    val start = nanoTime()
                    val frame = awaitEditorFrame(main, editor, nanoTime, ::active)
                    waitMs = (nanoTime() - start).coerceAtLeast(0L) / 1_000_000L
                    if (frame == null || !active() || !session.frameAfterInput) {
                        if (!active()) return skippedInput(type, "Screen paused or changed", waitMs)
                        skippedInput(type, "Editor not ready", waitMs)
                        throw MainTextRefusal("Editor not ready")
                    }
                    frame
                } else {
                    null
                }
            val before = if (observeAt != null && session.frameAfterInput) source?.tapFrame else null
            if (source != null && observeAt != null &&
                (before == null || before.visibleSince != visibleSince || !before.currentAt(nanoTime()))
            ) {
                return skippedInput(type, "No fresh screen", waitMs)
            }

            fun editorCurrent(): Boolean {
                if (editorFrame == null) return true
                val now = nanoTime()
                return editorFrame.currentAt(now) && editorFrame.stillCurrent(checkNotNull(main), checkNotNull(editor).at, now)
            }

            session.moveCursor(commands.x, commands.y)
            val sent =
                perform(action, type, waitMs) {
                    (source == null || active()) && (check == null || (target != null && check.valid(target))) &&
                        editorCurrent() &&
                        (before == null || (observeAt != null && before.stillCurrent(checkNotNull(source), observeAt, nanoTime())))
                }
            if (!sent) {
                // A layout change can also veto the write inside the transport lock. Discard
                // queued submissions in that case just as for a failed preflight.
                if (editorFrame != null && active() && !uncertain && steps.last().status == "not_dispatched") {
                    steps[steps.lastIndex] = steps.last().copy(reason = "Editor not ready")
                    throw MainTextRefusal("Editor not ready")
                }
                return false
            }
            observation = null
            editorTap = null
            if (source != null && before != null) {
                val completed = nanoTime()
                if (target != null) guard = TapSequence(source, before, completed, nanoTime, check)
                if (main != null && observeAt != null) {
                    val observed = ObservedTap(before, observeAt, completed)
                    editorTap = observed
                    observation = steps.lastIndex to observed
                    source.requestMainFrame()
                }
            }
        }
        lastTap = guard
        return true
    }

    private suspend fun perform(
        action: ScreenCommand.Input,
        type: String,
        waitMs: Long,
        targetStillValid: () -> Boolean,
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val rev = sentRevision
        progress(SessionPhase.ACTING, action.detail)
        val before = nanoTime()
        var status = "outcome_unknown"
        var reason: String? = null
        var handedOff = false
        try {
            fun current() = !isStopped && !interrupted && rev == revision && session.visibleSinceMillis != null && targetStillValid()
            if (!current()) {
                status = "not_dispatched"
                return false
            }
            action.visual?.let { session.showInput(it) }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                if (!current()) {
                    status = "not_dispatched"
                    return@withContext
                }
                uncertain = true
                uncertainReason = null
                handedOff = true
                val sent = session.perform(action.command, ::current)
                uncertain = false
                if (!sent) {
                    reason = safePhoneReason(tapSource?.refusal) ?: "Interrupted before dispatch"
                    status = "not_dispatched"
                    return@withContext
                }
                lastInputNtpMillis = currentTimeMillis() + NTP_EPOCH_MILLIS
                effects++
                status = "ok"
            }
            return status == "ok"
        } catch (error: SkydiveFailure) {
            uncertain = error.inputUncertain
            uncertainReason = error.message?.takeIf { error.inputUncertain && it.isNotBlank() }
            status = if (error.inputUncertain) "outcome_unknown" else "not_dispatched"
            reason = safePhoneReason(error.actionReason) ?: safePhoneReason(error.message)
                ?: if (error.inputUncertain) "No confirmation" else "Control unavailable"
            throw error
        } catch (error: SkydiveRejected) {
            if (virtualApps && gridChangedOnRefusal(error.reason)) {
                // Launch was declined but a candidate list may have replaced the old grid.
                lastInputNtpMillis = currentTimeMillis() + NTP_EPOCH_MILLIS
                expectAppFrame = true
            }
            uncertain = false
            status = "not_dispatched"
            reason = safePhoneReason(error.reason) ?: "Control unavailable"
            throw error
        } finally {
            if (!handedOff && status != "ok" && reason == null) {
                status = "not_dispatched"
                reason = if (session.visibleSinceMillis == null) "Sharing paused" else "Interrupted before dispatch"
            }
            steps +=
                PhoneActionStep(
                    number = steps.size + 1,
                    kind = action.kind ?: type.removePrefix("computer."),
                    detail = action.detail,
                    status = status,
                    durationMs = (nanoTime() - before) / 1_000_000,
                    backend = session.backend,
                    waitMs = waitMs,
                    reason = reason,
                    retried = handedOff && tapSource?.retriedInput == true,
                    auxiliaryInput = handedOff && action.command.method == "keyboard/input" && tapSource?.usedAuxiliaryInput == true,
                )
            if (!interrupted && !isStopped) progress(SessionPhase.LISTENING, idle)
        }
    }

    private fun spoken(text: String?) {
        val line = text?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return
        progress(SessionPhase.LISTENING, if (line.length > SPOKEN_LIMIT) line.take(SPOKEN_LIMIT - 1) + "…" else line)
    }

    private companion object {
        const val UNSUPPORTED_LIMIT = 20
        const val SPOKEN_LIMIT = 160
        const val SHUTDOWN_TIMEOUT_MILLIS = 3_000L
        val REFRESHABLE =
            setOf(
                "Stale capture",
                "No new frame after input",
                "No fresh screen",
                "No new frame after tap",
                "Tap reference expired",
                "Screen or target changed",
                "Editor not ready",
                "Waiting for stable target",
                "Tap retry target changed",
            )
        val POINTER_COMMANDS = setOf("computer.click", "computer.scroll", "computer.drag", "computer.release")
        val LOGGED_INPUTS = POINTER_COMMANDS + setOf("computer.text", "computer.press", "computer.hotkey", "computer.hold")
        val CODE = Regex("[A-Za-z0-9_.:-]{1,64}")
    }
}
