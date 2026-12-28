package io.github.colonelpanic8.freefall.skydive

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import io.github.colonelpanic8.freefall.assistant.HeadsetRequest
import io.github.colonelpanic8.freefall.control.CaptureRejected
import io.github.colonelpanic8.freefall.control.PortalCommand
import io.github.colonelpanic8.freefall.control.PortalCommandFailure
import io.github.colonelpanic8.freefall.control.RetryAwareTransport
import io.github.colonelpanic8.freefall.control.ScreenPoint
import io.github.colonelpanic8.freefall.control.ScreenTransport
import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import io.github.colonelpanic8.freefall.control.ShizukuUnavailableException
import io.github.colonelpanic8.freefall.control.TEXT_WRITE_UNVERIFIED
import io.github.colonelpanic8.freefall.control.TapRetryCheck
import io.github.colonelpanic8.freefall.control.VirtualTapFrames
import io.github.colonelpanic8.freefall.data.FreefallSettings
import io.github.colonelpanic8.freefall.data.OverlayRestMode
import io.github.colonelpanic8.freefall.data.TtsMode
import io.github.colonelpanic8.freefall.skydive.overlay.FreefallHudOverlay
import io.github.colonelpanic8.freefall.skydive.overlay.HudActions
import io.github.colonelpanic8.freefall.skydive.overlay.HudTone
import io.github.colonelpanic8.freefall.skydive.overlay.SkydiveInkOverlay
import io.github.colonelpanic8.freefall.skydive.overlay.overlayPermissionGranted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.webrtc.JavaI420Buffer
import org.webrtc.PeerConnectionFactory
import org.webrtc.VideoFrame
import org.webrtc.YuvHelper
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.math.hypot

data class VirtualPreviewFrame(
    val bitmap: Bitmap,
    val screenWidth: Int,
    val screenHeight: Int,
)

internal class ScreenRoute(
    val name: String,
    val transport: ScreenTransport,
    val problem: suspend () -> String? = { null },
    val report: (String?) -> Unit = {},
    val capture: suspend () -> ScreenFrame = {
        val png = transport.screenshot()
        ScreenFrame.scaled(checkNotNull(BitmapFactory.decodeByteArray(png, 0, png.size)))
    },
    val supportsPinch: Boolean = false,
    /** Shows something other than the phone's own screen, so it keeps running while Freefall is open. */
    val detached: Boolean = false,
    val television: Boolean = false,
    val answer: (String) -> Unit = {},
    val prepare: suspend () -> Unit = {},
    val release: suspend () -> Unit = {},
)

internal class AndroidSkydiveSession(
    context: Context,
    private val factory: ScreenWebRtcFactory,
    private val signaler: SkydiveSignaling,
    private val budget: StartupBudget,
    private val routes: List<ScreenRoute>,
    private val settings: FreefallSettings,
    private val backgroundSince: StateFlow<Long?> = MutableStateFlow(0L),
    private val forceTts: Boolean = false,
    private val headset: HeadsetRequest? = null,
    private val microphone: () -> String? = { "This session has no microphone." },
    private val unavailable: () -> String?,
    private val onOpenApp: (openSettings: Boolean) -> Unit = {},
    private val onEndRequested: () -> Unit = {},
    private val onMuteChanged: (Boolean) -> Unit = {},
    private val onMicrophoneIssue: (String?) -> Unit = {},
    private val onSpeakingChanged: (Boolean) -> Unit = {},
    private val onPreviewFrame: (VirtualPreviewFrame?) -> Unit = {},
) : SkydiveSession,
    TapFrameSource {
    private val keyguard = checkNotNull(context.getSystemService(KeyguardManager::class.java))
    private val power = checkNotNull(context.getSystemService(PowerManager::class.java))
    private val app = context.applicationContext
    private val density = app.resources.displayMetrics.density

    private var inkOverlay: SkydiveInkOverlay? = null
    private var hudOverlay: FreefallHudOverlay? = null
    private var keepBannerOnClose = false

    @Volatile private var detail: ScreenDetail? = null
    private lateinit var route: ScreenRoute
    private lateinit var display: SkydiveDisplay

    @Volatile private lateinit var peer: SkydivePeer

    @Volatile private var connecting = true
    private var announceListening = false
    private var serviceLabel: String? = null
    private var lastActionLabel: String? = null
    private var activeTone = HudTone.LISTENING
    private val screenLevel = MicrophoneLevel()
    private val level = { screenLevel.level }
    private var listeningFactory: PeerConnectionFactory? = null
    private val audio = checkNotNull(app.getSystemService(AudioManager::class.java))
    private val inputs = Mutex()
    private val tts = FreefallTts(app, ::onTtsSpeakingChanged)

    @Volatile private var stopped = false

    @Volatile private var userMuted = false

    @Volatile private var ttsSpeaking = false

    @Volatile override var streamProblem: String? = null
        private set
    override val backend get() = route.name
    override val supportsPinch get() = ::route.isInitialized && route.supportsPinch
    override val television get() = routes.any { it.television }
    private val isDetached get() = ::route.isInitialized && route.detached
    private val detachedSince = System.currentTimeMillis()
    private val displayToken get() = if (isDetached) detachedSince else backgroundSince.value

    @Volatile private var silent: String? = null
    override val microphoneProblem
        get() =
            when {
                userMuted -> "Microphone muted"
                else -> silent ?: microphone() ?: "The microphone could not start.".takeIf { screenLevel.failed }
            }
    override val events get() = peer.events

    @Volatile private var cursor: ScreenPoint? = null

    @Volatile private var frameFor: Long? = null
    override val visibleSinceMillis: Long?
        get() = if (isDetached) detachedSince.takeIf { it == frameFor } else backgroundSince.value?.takeIf { it == frameFor }
    override val overlayProblem: String?
        get() =
            when {
                television -> "drawings cannot be shown on the TV"
                isDetached -> "Freefall is running on a virtual display"
                backgroundSince.value == null -> "Freefall is open"
                !overlayPermissionGranted(app) -> "allow Freefall to display over other apps to see drawings"
                else -> null
            }

    @Volatile private var inputGeneration = 0L

    @Volatile override var tapFrame: TapFrame? = null
        private set

    @Volatile override var refusal: String? = null
        private set

    @Volatile override var usedAuxiliaryInput = false
        private set

    @Volatile override var retriedInput = false
        private set

    override val tapInFlight get() = tracksTaps && inputGeneration % 2L != 0L

    override val tracksTaps get() = tracksPhoneTaps(backend, isDetached, television)
    override val throttledCapture get() = !isDetached && !television && backend == "independent"
    override val tapGeneration get() = inputGeneration
    override val mainFrameTimes = MainFrameTimes(::frameClocks)
    override val framePublished get() = frameAfterInput
    private val mainScreen get() = !isDetached && tracksTaps
    private val frameRequests = Channel<Unit>(Channel.CONFLATED)
    private var startMainMic = false

    override fun requestMainFrame() {
        if (mainScreen && !throttledCapture && !stopped) frameRequests.trySend(Unit)
    }

    override suspend fun awaitScreenStart() {
        if (!mainScreen) return
        budget.run("等待手机主屏画面", 4_000L) {
            while (visibleSinceMillis == null || !frameAfterInput) {
                checkScreen()
                if (!peer.connected) throw SkydiveDisconnected()
                delay(15)
            }
        }
        if (startMainMic) budget.run("启动主屏麦克风", 3_000L) { awaitMicrophone() }
    }

    override fun requestTapRedraw(afterSequence: Long) {
        if (isDetached && tracksTaps && !tapBlocked) {
            (route.transport as? VirtualTapFrames)?.requestComposition(afterSequence)
        }
    }

    override val tapBlocked: Boolean
        get() =
            stopped || connecting || !peer.connected || peer.queuedSafetyChecks.get() > 0 ||
                unavailable() != null || (!isDetached && (!power.isInteractive || keyguard.isKeyguardLocked))

    override fun safetyCheckHandled() {
        if (peer.queuedSafetyChecks.get() > 0) peer.queuedSafetyChecks.decrementAndGet()
    }

    @Volatile private var sentGeneration = -1L
    override val frameAfterInput get() = sentGeneration == inputGeneration && inputGeneration % 2L == 0L

    private val hudActions =
        object : HudActions {
            override fun onToggleMute() = toggleMute()

            override fun onClearInk() {
                if (Build.VERSION.SDK_INT >= 26) inkOverlay?.clearMarks()
            }

            override fun onOpenApp() = onOpenApp(false)

            override fun onOpenSettings() = onOpenApp(true)

            override fun onEndSession() = onEndRequested()

            override fun onSetEffort(effort: String) = settings.setEffort(effort)

            override fun onSetTapFeedback(enabled: Boolean) = settings.setTapFeedback(enabled)

            override fun onSetShowInk(enabled: Boolean) {
                settings.setShowInk(enabled)
                if (Build.VERSION.SDK_INT >= 26) inkOverlay?.setMarksVisible(enabled)
            }

            override fun onSetRestMode(mode: OverlayRestMode) = settings.setRestMode(mode)

            override fun onBoundsChanged() {
                if (Build.VERSION.SDK_INT >= 26) inkOverlay?.refreshLayout()
            }
        }

    fun toggleMute() {
        if (stopped || silent != null) return
        userMuted = !userMuted
        syncMicrophone()
        onMuteChanged(microphoneProblem != null)
        if (!isDetached && Build.VERSION.SDK_INT >= 26 && backgroundSince.value != null) {
            updateHud(listening = microphoneProblem == null)
        }
    }

    override fun interrupt() {
        connecting = true
        tts.stop()
        syncMicrophone()
    }

    fun deactivate() {
        if (stopped) return
        stopped = true
        tts.close()
        syncMicrophone()
    }

    private fun syncMicrophone() {
        if (!::peer.isInitialized || !peer.connected) return
        val authorized =
            !connecting && !stopped && microphoneProblem == null &&
                (isDetached || (backgroundSince.value != null && (!mainScreen || visibleSinceMillis != null)))
        peer.listen(authorized && !ttsSpeaking)
    }

    private fun onTtsSpeakingChanged(speaking: Boolean) {
        ttsSpeaking = speaking
        onSpeakingChanged(speaking)
        syncMicrophone()
    }

    private fun speakIfEnabled(
        text: String,
        allowCloud: Boolean = false,
    ) {
        if (!connecting && !stopped && shouldSpeakReply()) tts.speak(text, allowCloud)
    }

    private fun shouldSpeakReply(): Boolean =
        forceTts ||
            when (settings.current.ttsMode) {
                TtsMode.OFF -> false
                TtsMode.ALWAYS -> true
                TtsMode.LOCKED -> keyguard.isKeyguardLocked || !power.isInteractive
            }

    private fun hideOverlays(keepBanner: Boolean = false) {
        if (Build.VERSION.SDK_INT >= 26) {
            inkOverlay?.close()
            if (!keepBanner) hudOverlay?.close()
        }
        inkOverlay = null
        if (!keepBanner) hudOverlay = null
        detail = null
        serviceLabel = null
    }

    private fun checkScreen(allowLocked: Boolean = isDetached) {
        if (stopped) throw SkydiveFailure("Freefall has stopped.")
        unavailable()?.let { throw SkydiveFailure(it) }
        if (!allowLocked && (keyguard.isKeyguardLocked || !power.isInteractive)) {
            throw SkydiveFailure("Unlock the phone before using Freefall.")
        }
    }

    override suspend fun connect(goal: String): SkydiveDisplay =
        withContext(Dispatchers.Default) {
            val anyDetached = routes.any { it.detached }
            checkScreen(allowLocked = anyDetached)
            budget.run("Starting screen control", 10_000L) { prepareScreen(anyDetached) }
            checkScreen()
            silent = microphone()
            if (goal.isBlank() || forceTts) silent?.let { throw SkydiveFailure(it) }
            if (silent == null) {
                listeningFactory = factory.createListeningFactory(screenLevel, headset?.preferredInput(audio))
            }
            negotiate(goal)
        }

    override suspend fun reconnect(): SkydiveDisplay {
        hideOverlays()
        onMicrophoneIssue(null)
        frameFor = null
        sentGeneration = -1L
        tapFrame = null
        mainFrameTimes.clear()
        cursor = null
        streamProblem = null
        microphoneIssue = null
        lastActionLabel = null
        activeTone = HudTone.LISTENING
        return withContext(Dispatchers.Default) {
            budget.run("Closing the previous connection", 4_000L) {
                peer.close()
            }
            checkScreen()
            screenLevel.reset()
            negotiate("")
        }
    }

    private suspend fun negotiate(goal: String): SkydiveDisplay {
        val rtcFactory = listeningFactory ?: factory.screenFactory
        try {
            StartupNetwork(app).use { network ->
                retryUnsentOffer {
                    val ready = budget.run("Waiting for the network", 6_000L) { network.awaitReady() }
                    checkScreen()
                    val candidate = SkydivePeer(rtcFactory)
                    mainFrameTimes.beginPeer()
                    peer = candidate
                    try {
                        val signaling =
                            SkydiveSignaler { offer, text, size, pinch ->
                                signaler.answerWhenReady(offer, text, size, pinch) {
                                    checkScreen()
                                    network.checkCurrent(ready)
                                }
                            }
                        candidate.connect(signaling, goal, display, route.supportsPinch, budget)
                    } catch (error: OfferNotSent) {
                        candidate.close()
                        throw error
                    }
                }
            }
        } catch (_: IOException) {
            throw SkydiveFailure("Could not reach Skydive. Check your network or VPN and try again.")
        }
        checkScreen()
        if (!peer.connected) throw SkydiveDisconnected()
        connecting = false
        startMainMic = mainScreen && silent == null && (goal.isBlank() || forceTts)
        if (!mainScreen && silent == null && (goal.isBlank() || forceTts)) {
            budget.run("Starting the microphone", 3_000L) { awaitMicrophone() }
        }
        announceListening = goal.isBlank()
        return display
    }

    private suspend fun prepareScreen(detached: Boolean) {
        val problems = mutableListOf<String>()
        if (!detached) backgroundSince.filterNotNull().first()
        for (candidate in routes) {
            val problem = candidate.problem()
            if (problem != null) {
                problems += "${candidate.name}: $problem"
                continue
            }
            if (!candidate.detached) {
                checkScreen(allowLocked = false)
                backgroundSince.filterNotNull().first()
            }
            try {
                candidate.prepare()
                candidate.capture().use { display = it.display }
                currentCoroutineContext().ensureActive()
                candidate.report(null)
                route = candidate
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: CaptureRejected) {
                if (error.secure) throw SkydiveFailure("当前应用保护屏幕内容，无法截取画面。")
                problems += "${candidate.name} refused screen capture."
            } catch (error: Exception) {
                val detail = error.message?.takeIf { it.isNotBlank() } ?: "Screen capture failed."
                candidate.report(detail)
                problems += "${candidate.name}: $detail"
            } finally {
                if (!::route.isInitialized) withContext(NonCancellable) { runCatching { candidate.release() } }
            }
        }
        if (!detached && routes.singleOrNull()?.name == "independent") {
            throw SkydiveFailure("独立模式无法读取主屏。请解锁手机，检查「WongPilot 独立控制」已连接，再从普通页面启动。")
        }
        throw SkydiveFailure("Freefall could not read the screen. ${problems.joinToString(" ")}")
    }

    private suspend fun awaitMicrophone() {
        val before = screenLevel.sampleCount
        withContext(Dispatchers.Main.immediate) { syncMicrophone() }
        while (!userMuted && screenLevel.sampleCount == before) {
            microphoneProblem?.let { throw SkydiveFailure(it) }
            delay(20)
        }
        if (!userMuted) {
            recordingProblem()?.let { throw SkydiveFailure(it) }
            budget.mark("First microphone buffer received")
        }
    }

    private fun recordingProblem(): String? {
        if (audio.isMicrophoneMute) return "Android has disabled microphone access."
        if (Build.VERSION.SDK_INT >= 29) {
            val captures =
                audio.activeRecordingConfigurations.filter {
                    it.clientAudioSource == LISTENING_AUDIO_SOURCE
                }
            if (captures.isNotEmpty() && captures.all { it.isClientSilenced }) return "Android is silencing Freefall's microphone."
        }
        return null
    }

    override suspend fun stream(): Unit =
        withContext(Dispatchers.Default) {
            val video = ScreenVideo(display, !isDetached && overlayPermissionGranted(app))
            val pauses =
                if (isDetached) {
                    null
                } else {
                    launch(Dispatchers.Main.immediate) {
                        backgroundSince.collect { background ->
                            if (background == null) {
                                peer.listen(false)
                                frameFor = null
                                tapFrame = null
                                mainFrameTimes.clear()
                                hideOverlays()
                            }
                        }
                    }
                }
            val warmup = MainScreenWarmup()
            var missedFrame = false
            var lastPreviewAt = 0L
            var previewActive = false
            try {
                while (isActive) {
                    val background =
                        if (isDetached) {
                            detachedSince
                        } else {
                            backgroundSince.value ?: backgroundSince.filterNotNull().first()
                        }
                    val generation = inputGeneration
                    if (tracksTaps && generation % 2L != 0L) {
                        // Give any recovery snapshots exclusive access until this input finishes.
                        delay(20)
                        continue
                    }
                    val capturedAt = System.nanoTime()
                    val started = SystemClock.elapsedRealtime()
                    checkScreen()
                    val frame =
                        try {
                            route.capture()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: CaptureRejected) {
                            if (throttledCapture) {
                                tapFrame = null
                                mainFrameTimes.clear()
                                frameFor = null
                                if (displayToken != background || stopped) continue
                                if (error.secure) throw SkydiveFailure("当前应用保护屏幕内容，已停止共享。")
                                if (missedFrame) throw SkydiveFailure("独立控制未能读取主屏。请检查服务已连接，解锁后重新唤醒。")
                            }
                            if (error.secure) throw SkydiveFailure("This app protects its screen from capture.")
                            if (missedFrame) throw SkydiveFailure("Portal refused two consecutive screen captures.")
                            missedFrame = true
                            frameFor = null
                            mainFrameTimes.clear()
                            delay(400)
                            continue
                        } catch (error: ShizukuUnavailableException) {
                            val detail = error.message?.takeIf { it.isNotBlank() } ?: ShizukuControlHost.SERVER_STOPPED
                            route.report(detail)
                            throw SkydiveFailure(detail)
                        } catch (error: Exception) {
                            val detail = error.message?.takeIf { it.isNotBlank() } ?: "Screen capture failed."
                            route.report(detail)
                            throw SkydiveFailure("${route.name} stopped providing screen frames." + if (television) " $detail" else "")
                        }
                    missedFrame = false
                    frame.use {
                        currentCoroutineContext().ensureActive()
                        checkScreen()
                        if (it.display != display) throw SkydiveFailure("The display size changed. Start a new Freefall session.")
                        val currentToken = displayToken
                        if (currentToken == background && inputGeneration == generation && generation % 2L == 0L) {
                            val stamp = it.stamp
                            if (stamp != null && !stamp.fresh) {
                                if (System.nanoTime() - stamp.lastInputNanos > 4_000_000_000L) {
                                    throw SkydiveFailure("The virtual display did not update after input. Restart the session.")
                                }
                                return@use
                            }
                            val startup = mainScreen && frameFor != background
                            val initial = if (startup) it.sampleTapFrame(background, generation, capturedAt) else null
                            if (initial != null && !warmup.ready(initial, System.nanoTime())) return@use
                            if (inputGeneration != generation || displayToken != background || stopped) return@use
                            detail = video.send(it.bitmap, cursor, peer)
                            val submitted = submittedTime(video.lastSubmittedUptime, started, capturedAt)
                            if (tracksTaps) {
                                if (isDetached && stamp?.usable != true) return@use
                                val sampled = initial ?: it.sampleTapFrame(background, generation, capturedAt)
                                if (inputGeneration != generation || displayToken != background) return@use
                                if (mainScreen) {
                                    if (submitted == null) mainFrameTimes.clear() else mainFrameTimes.add(background, generation, submitted)
                                }
                                tapFrame = sampled
                            }
                            sentGeneration = generation
                            if (isDetached) {
                                if (backgroundSince.value == null) {
                                    if (started - lastPreviewAt >= PREVIEW_INTERVAL_MS) {
                                        lastPreviewAt = started
                                        previewActive = true
                                        onPreviewFrame(VirtualPreviewFrame(video.snapshot(), display.screenWidth, display.screenHeight))
                                    }
                                } else if (previewActive) {
                                    previewActive = false
                                    onPreviewFrame(null)
                                }
                            }
                            updateStream(background, started)
                        }
                    }
                    val period =
                        when {
                            television -> 333L
                            throttledCapture -> 355L
                            backend == "portal" -> 400L
                            else -> 100L
                        }
                    val remaining = period - (SystemClock.elapsedRealtime() - started)
                    if (mainScreen && !throttledCapture && remaining > 0L) {
                        withTimeoutOrNull(remaining) { frameRequests.receive() }
                    } else {
                        delay(remaining)
                    }
                }
            } finally {
                tapFrame = null
                mainFrameTimes.clear()
                pauses?.cancel()
                if (previewActive) onPreviewFrame(null)
                video.close()
            }
        }

    override fun send(event: String) = peer.send(event)

    private fun submittedTime(
        frameUptime: Long,
        started: Long,
        capturedAt: Long,
    ): FrameTime? {
        val clocks = frameClocks()
        if (System.nanoTime() / 1_000_000L - clocks.uptime > 3L) return null
        return videoTimeBase.submitted(clocks, frameUptime, started, capturedAt / 1_000_000L)
    }

    private var sampleAt = 0L
    private var warnAfter = 0L
    private var microphoneIssue: String? = null

    private suspend fun updateStream(
        background: Long,
        now: Long,
    ) {
        val resuming = frameFor != background
        val previousIssue = microphoneIssue
        if (resuming || now >= sampleAt) {
            sampleAt = now + 2_000
            peer.sampleMedia()
            microphoneIssue = microphoneProblem ?: if (!ttsSpeaking) recordingProblem() else null
        }
        val problem = microphoneIssue
        val changed = resuming || previousIssue != problem
        if (changed) warnAfter = now + 5_000
        val stats = peer.mediaStats?.takeIf { now >= warnAfter }
        val warning = stats?.problem(problem == null, screenLevel.hasSignal)
        if (!changed && streamProblem == warning) return
        withContext(Dispatchers.Main.immediate) {
            val currentToken = displayToken
            if (currentToken != background || stopped || connecting) return@withContext
            frameFor = background
            streamProblem = warning
            syncMicrophone()
            onMuteChanged(microphoneProblem != null)
            onMicrophoneIssue(if (userMuted) null else problem ?: warning)
            val shown = if (isDetached) false else updateHud(listening = problem == null)
            if (announceListening && (!shown || problem != null) && !isDetached) {
                val cue = problem ?: "正在聆听，可在应用或通知中查看回复。"
                Toast.makeText(app, cue, Toast.LENGTH_LONG).show()
            }
            announceListening = false
        }
    }

    private fun ensureInkOverlay(): SkydiveInkOverlay? {
        if (Build.VERSION.SDK_INT < 26 || overlayProblem != null) return null
        val existing = inkOverlay
        if (existing != null) return existing
        return SkydiveInkOverlay(
            context = app,
            display = display,
            detail = { detail },
            occupiedBounds = { hudOverlay?.currentBounds() },
            onOpened = { hudOverlay?.bringToFront() },
        ).also {
            it.setMarksVisible(settings.current.showInk)
            inkOverlay = it
        }
    }

    private fun ensureHudOverlay(): FreefallHudOverlay? {
        if (Build.VERSION.SDK_INT < 26 || overlayProblem != null || !settings.current.floatingPill) return null
        return hudOverlay ?: newHudOverlay().also { hudOverlay = it }
    }

    @RequiresApi(26)
    private fun newHudOverlay() =
        FreefallHudOverlay(
            context = app,
            actions = hudActions,
            settings = { settings.current },
            loadPosition = settings::loadHudPosition,
            savePosition = settings::saveHudPosition,
        )

    private fun updateHud(
        listening: Boolean = microphoneProblem == null,
        tone: HudTone = if (streamProblem != null || !listening) HudTone.MUTED_OR_WARN else activeTone,
        statusOverride: String? = null,
    ): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val hud = ensureHudOverlay() ?: return false
        val status =
            statusOverride
                ?: streamProblem
                ?: serviceLabel
                ?: if (listening) "正在聆听" else "麦克风关"
        return hud.show(
            status = status,
            tone = tone,
            micActive = listening,
            level = level.takeIf { listening },
            hasWarning = streamProblem != null,
            lastAction = lastActionLabel,
            detail = detail,
        )
    }

    override suspend fun showLabel(text: String?) {
        withContext(Dispatchers.Main.immediate) {
            if (overlayProblem != null) return@withContext
            checkScreen()
            serviceLabel = text
            updateHud()
        }
    }

    override suspend fun showReply(text: String?) {
        val clean = text?.trim()?.takeIf { it.isNotEmpty() } ?: return
        withContext(Dispatchers.Main.immediate) {
            speakIfEnabled(clean, allowCloud = power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked)
            if (Build.VERSION.SDK_INT >= 26 && overlayProblem == null) {
                ensureHudOverlay()?.showReplyPeek(clean)
            }
        }
    }

    override suspend fun showAnswer(text: String) = route.answer(text)

    override suspend fun showStopReason(reason: String) {
        withContext(Dispatchers.Main.immediate) {
            speakIfEnabled(reason.replace("Freefall", "本应用"))
            if (backgroundSince.value == null) return@withContext
            if (Build.VERSION.SDK_INT >= 26 && overlayPermissionGranted(app)) {
                inkOverlay?.close()
                inkOverlay = null
                val hud = hudOverlay ?: newHudOverlay().also { hudOverlay = it }
                keepBannerOnClose = hud.showStopBanner("会话已停止", reason.replace("Freefall", "本应用"), isError = true)
            } else {
                Toast.makeText(app, reason, Toast.LENGTH_LONG).show()
            }
        }
    }

    override suspend fun confirmTextRestart(message: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            if (Build.VERSION.SDK_INT < 26 || !::route.isInitialized || !mainScreen || listeningFactory == null) {
                return@withContext false
            }
            val visible = visibleSinceMillis ?: return@withContext false
            val deadline = SystemClock.elapsedRealtime() + 25_000L

            fun valid() =
                connecting && !stopped && !tapInFlight && visibleSinceMillis == visible &&
                    power.isInteractive && !keyguard.isKeyguardLocked && !keyguard.isDeviceLocked &&
                    unavailable() == null && overlayProblem == null && microphoneProblem == null &&
                    !audio.isMicrophoneMute && SystemClock.elapsedRealtime() < deadline

            if (!valid() || recordingProblem() != null) return@withContext false
            hideOverlays()
            // This local question must never survive cancellation or turn into a persistent stop banner.
            val prompt = newHudOverlay()
            var decision: Boolean? = null
            try {
                val shown = prompt.showTextRestart(message) { if (decision == null) decision = it }
                if (!shown) return@withContext false
                while (decision == null && valid()) {
                    delay((deadline - SystemClock.elapsedRealtime()).coerceIn(1L, 100L))
                }
                decision == true && valid() && recordingProblem() == null
            } finally {
                prompt.close()
            }
        }

    override suspend fun showInput(visual: InputVisual) {
        withContext(Dispatchers.Main.immediate) {
            if (Build.VERSION.SDK_INT < 26 || overlayProblem != null) return@withContext
            hudOverlay?.stepAsideFor(visual)
            if (visual is InputVisual.Swipe) {
                val distPx = hypot((visual.end.x - visual.start.x).toDouble(), (visual.end.y - visual.start.y).toDouble())
                if (distPx > 24.0 * density) {
                    inkOverlay?.fadeAndClearMarks()
                }
            } else if (visual is InputVisual.Pinch) {
                inkOverlay?.fadeAndClearMarks()
            }
            if (settings.current.tapFeedback) {
                ensureInkOverlay()?.showInput(visual)
            }
            activeTone = HudTone.ACTING
            lastActionLabel =
                when (visual) {
                    is InputVisual.Tap -> {
                        val verb = if (visual.longPress) "长按" else "点击"
                        "$verb (${visual.at.x}, ${visual.at.y})"
                    }

                    is InputVisual.Swipe -> {
                        "Swipe (${visual.start.x}, ${visual.start.y}) -> (${visual.end.x}, ${visual.end.y})"
                    }

                    is InputVisual.Pinch -> {
                        val verb = if (visual.zoomIn) "Zoom in" else "Zoom out"
                        val cx = (visual.startA.x + visual.startB.x) / 2
                        val cy = (visual.startA.y + visual.startB.y) / 2
                        "$verb ($cx, $cy)"
                    }
                }
            updateHud(
                tone = HudTone.ACTING,
                statusOverride =
                    when (visual) {
                        is InputVisual.Tap -> if (visual.longPress) "正在长按" else "正在点击"
                        is InputVisual.Swipe -> "正在滑动"
                        is InputVisual.Pinch -> if (visual.zoomIn) "正在放大" else "正在缩小"
                    },
            )
        }
    }

    override suspend fun draw(ink: SkydiveInk): String? =
        withContext(Dispatchers.Main.immediate) {
            if (ink == SkydiveInk.Clear) {
                if (Build.VERSION.SDK_INT >= 26) inkOverlay?.apply(ink)
                return@withContext null
            }
            overlayProblem?.let { return@withContext it }
            if (Build.VERSION.SDK_INT < 26) return@withContext "Freefall drawings require Android 8 or later"
            checkScreen()
            val layer = ensureInkOverlay() ?: return@withContext "Android refused the drawing overlay"
            if (layer.apply(ink)) null else "Android refused the drawing overlay"
        }

    override fun moveCursor(
        x: Int,
        y: Int,
    ) {
        cursor = ScreenPoint(x, y)
    }

    private fun ScreenFrame.sampleTapFrame(
        visibleSince: Long,
        generation: Long,
        capturedAt: Long,
    ): TapFrame {
        // Sample the unannotated source, not the encoded video with the software cursor.
        val w = display.width / 4
        val h = display.height / 4
        val small = bitmap.scale(w, h, true)
        val pixels = IntArray(w * h)
        try {
            small.getPixels(pixels, 0, w, 0, 0, w, h)
        } finally {
            if (small !== bitmap) small.recycle()
        }
        return TapFrame(visibleSince, generation, capturedAt, display, pixels, stamp)
    }

    private suspend fun recheckInput(
        command: PortalCommand,
        before: TapFrame?,
        active: () -> Boolean,
    ): Boolean {
        refusal = "Tap retry unavailable"
        if (command.method != "tap" || before == null || !tracksTaps ||
            before.visibleSince != visibleSinceMillis || before.generation + 1 != inputGeneration
        ) {
            return false
        }
        val point =
            ScreenPoint(
                command.params["x"]?.jsonPrimitive?.intOrNull ?: return false,
                command.params["y"]?.jsonPrimitive?.intOrNull ?: return false,
            )

        fun stillCurrent() =
            active() && !tapBlocked && before.visibleSince == visibleSinceMillis && inputGeneration == before.generation + 1

        var previous = before.stamp
        if (isDetached && previous?.usable != true) return false
        refusal =
            recheckDeclinedTap(before, point, System::nanoTime, ::stillCurrent) {
                previous?.let { requestTapRedraw(it.sequence) }
                val started = System.nanoTime()
                route.capture().use { frame ->
                    if (frame.display != display || !stillCurrent()) return@use null
                    previous = frame.stamp
                    frame.sampleTapFrame(before.visibleSince, before.generation, started)
                }
            }
        return refusal == null && stillCurrent()
    }

    override suspend fun perform(
        command: PortalCommand,
        current: () -> Boolean,
    ): Boolean {
        retriedInput = false
        usedAuxiliaryInput = false
        refusal = null
        checkScreen()
        if (!peer.connected) throw SkydiveDisconnected()
        if (command.method == "keyboard/input" || command.method == "keyboard/key") {
            withContext(Dispatchers.Main.immediate) {
                if (Build.VERSION.SDK_INT >= 26 && overlayProblem == null) {
                    activeTone = HudTone.ACTING
                    lastActionLabel = if (command.method == "keyboard/input") "正在输入" else "按键"
                    updateHud(tone = HudTone.ACTING, statusOverride = "正在输入")
                }
            }
        }
        try {
            return inputs.withLock {
                checkScreen()
                if (!current() || connecting) return@withLock false
                if (!peer.connected) throw SkydiveDisconnected()
                val retry = route.transport as? TapRetryCheck
                val reference =
                    tapFrame?.takeIf {
                        command.method == "tap" && it.currentAt(System.nanoTime()) && it.generation == inputGeneration
                    }
                inputGeneration++
                try {
                    val canStillDispatch = {
                        !stopped &&
                            unavailable() == null &&
                            (isDetached || (!keyguard.isKeyguardLocked && power.isInteractive)) &&
                            current() &&
                            !connecting &&
                            peer.connected
                    }
                    if (retry != null && tracksTaps) {
                        retry.recheckTap = { recheckInput(command, reference, canStillDispatch) }
                    }
                    route.transport.command(command, canRetry = canStillDispatch).also {
                        if (!it && mainScreen && refusal == null) refusal = retry?.beforeDispatchFailure
                    }
                } catch (error: ShizukuUnavailableException) {
                    val detail = error.message?.takeIf { it.isNotBlank() } ?: ShizukuControlHost.SERVER_STOPPED
                    route.report(detail)
                    throw SkydiveFailure(detail, inputUncertain = error.inputUncertain)
                } catch (error: PortalCommandFailure) {
                    // A TV refuses harmless things, such as typing with no text field focused.
                    if (television && !error.dispatched) throw SkydiveRejected(error.detail)
                    if (isDetached && !television && backend == "shizuku-virtual" && rejectVirtualStep(command, error)) {
                        // One failed receipt invalidates its batch without hanging up the microphone.
                        throw SkydiveRejected(error.detail)
                    }
                    if (mainScreen && canPauseText(command, error)) throw MainTextRefusal(error.detail)
                    if (mainScreen && error.detail == TEXT_WRITE_UNVERIFIED && command.method == "keyboard/input") {
                        throw SkydiveFailure(
                            "无法确认文字是否完整写入。请先核对草稿，避免重复输入。后续操作已停止。",
                            inputUncertain = true,
                            actionReason = TEXT_WRITE_UNVERIFIED,
                        )
                    }
                    val message = formatScreenControlFailure(route.name, error)
                    if (error.recoverable) route.report(message)
                    throw SkydiveFailure(message, inputUncertain = error.dispatched, actionReason = safePhoneReason(error.detail))
                } catch (error: IOException) {
                    val raw = error.message?.trim()?.takeIf { it.isNotEmpty() }
                    val detail =
                        if (raw != null) {
                            "${route.name} lost contact during input ($raw). Check the screen before retrying."
                        } else {
                            "${route.name} stopped responding during input. Check the screen before retrying."
                        }
                    route.report(detail)
                    throw SkydiveFailure(detail, inputUncertain = true)
                } finally {
                    retry?.recheckTap = null
                    retriedInput = (route.transport as? RetryAwareTransport)?.lastCommandRetried == true
                    usedAuxiliaryInput = (route.transport as? RetryAwareTransport)?.usedAuxiliaryInput == true
                    inputGeneration++
                }
            }
        } finally {
            withContext(Dispatchers.Main.immediate) {
                activeTone = HudTone.LISTENING
                if (Build.VERSION.SDK_INT >= 26 && overlayProblem == null) {
                    updateHud(tone = if (microphoneProblem == null && streamProblem == null) HudTone.LISTENING else HudTone.MUTED_OR_WARN)
                }
            }
        }
    }

    override suspend fun close() {
        onPreviewFrame(null)
        withContext(Dispatchers.Main.immediate) {
            deactivate()
            hideOverlays(keepBanner = keepBannerOnClose)
        }
        if (::route.isInitialized) {
            try {
                route.release()
            } catch (error: Exception) {
                Log.w("FreefallSession", "Could not release screen control", error)
            }
        }
        withContext(Dispatchers.IO) {
            try {
                if (::peer.isInitialized) peer.close()
            } finally {
                listeningFactory?.dispose()
            }
        }
    }

    private companion object {
        const val PREVIEW_INTERVAL_MS = 140L
    }
}

internal fun formatScreenControlFailure(
    routeName: String,
    error: PortalCommandFailure,
): String {
    val detail = error.detail.trim().ifBlank { "unknown error" }
    val isShizuku = routeName == "shizuku" || routeName == "shizuku-virtual"
    return when {
        routeName == "independent" && error.dispatched -> {
            "无法确认无障碍操作结果。请先检查当前画面，避免重复操作。"
        }

        routeName == "independent" -> {
            "无障碍操作未派发。请检查主屏、独立控制和辅助输入服务，再重新下达指令。"
        }

        isShizuku && error.dispatched -> {
            "Screen control could not finish the gesture ($detail). Check the screen, and restart Shizuku if taps keep failing."
        }

        !isShizuku && error.dispatched -> {
            "Screen control reported an error ($detail). Check the screen before retrying."
        }

        !error.recoverable -> {
            "Screen control refused the command: $detail."
        }

        isShizuku && error.repaired -> {
            "Screen control failed ($detail) even after restarting Freefall's Shizuku helper. Open Shizuku and restart it, then try again."
        }

        isShizuku -> {
            "Screen control failed ($detail). Try restarting Freefall's Shizuku helper or restarting Shizuku."
        }

        else -> {
            "Screen control refused the command ($detail). Check $routeName and try again."
        }
    }
}

// One video clock per process, but never share submission histories between streams.
private val videoTimeBase = VideoTimeBase()

private fun frameClocks(): FrameClocks {
    val uptime = System.nanoTime() / 1_000_000L
    return FrameClocks(System.currentTimeMillis(), SystemClock.elapsedRealtime(), uptime)
}

private class ScreenVideo(
    private val display: SkydiveDisplay,
    private val placeText: Boolean,
) {
    var lastSubmittedUptime = 0L
        private set
    private val image = createBitmap(display.width, display.height)
    private val canvas = Canvas(image)
    private val rgba = ByteBuffer.allocateDirect(image.byteCount)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun send(
        bitmap: Bitmap,
        pointer: ScreenPoint?,
        peer: SkydivePeer,
    ): ScreenDetail? {
        canvas.drawBitmap(bitmap, null, android.graphics.Rect(0, 0, image.width, image.height), null)
        pointer?.let {
            paint.color = Color.BLACK
            paint.strokeWidth = 4f
            canvas.drawCircle(it.x.toFloat(), it.y.toFloat(), 7f, paint)
            paint.color = Color.WHITE
            paint.strokeWidth = 2f
            canvas.drawCircle(it.x.toFloat(), it.y.toFloat(), 7f, paint)
        }
        rgba.clear()
        image.copyPixelsToBuffer(rgba)
        rgba.rewind()
        val buffer = JavaI420Buffer.allocate(image.width, image.height)
        try {
            YuvHelper.ABGRToI420(
                rgba,
                image.rowBytes,
                buffer.dataY,
                buffer.strideY,
                buffer.dataU,
                buffer.strideU,
                buffer.dataV,
                buffer.strideV,
                image.width,
                image.height,
            )
            val frame = VideoFrame(buffer, 0, System.nanoTime())
            peer.frame(frame)
            lastSubmittedUptime = frame.timestampNs / 1_000_000L
            return if (placeText) ScreenDetail(display, buffer.dataY, buffer.strideY) else null
        } finally {
            buffer.release()
        }
    }

    fun snapshot(): Bitmap = checkNotNull(image.copy(Bitmap.Config.ARGB_8888, false))

    fun close() = image.recycle()
}
