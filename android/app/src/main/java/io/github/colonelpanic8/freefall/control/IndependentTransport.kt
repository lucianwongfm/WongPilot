package io.github.colonelpanic8.freefall.control

import androidx.annotation.RequiresApi
import io.github.colonelpanic8.freefall.skydive.ScreenFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Bind once per session. A reconnection may serve a new request, never a command from the previous screen. */
internal class SessionBinding<T : Any>(
    val service: T,
    private val live: () -> T?,
    private val epoch: () -> Long,
) {
    private val initial = epoch()

    fun valid(): Boolean = live() === service && epoch() == initial
}

@RequiresApi(33)
internal class IndependentTransport(
    private val current: () -> Boolean,
) : ScreenTransport,
    RetryAwareTransport {
    @Volatile private var binding: SessionBinding<IndependentControlService>? = null
    override val lastCommandRetried = false
    override var usedAuxiliaryInput = false
        private set

    suspend fun open() {
        val live = IndependentControlService.live
        val service = withTimeoutOrNull(2_500L) { live.filterNotNull().first() } ?: throw CaptureRejected(false)
        val bound = SessionBinding(service, { live.value }, { service.epoch })
        if (!current() || !bound.valid() || !service.usable()) throw CaptureRejected(false)
        binding = bound
    }

    suspend fun close() {
        binding = null
    }

    private fun active(bound: SessionBinding<IndependentControlService>): Boolean =
        binding === bound && bound.valid() && current() && bound.service.usable()

    suspend fun frame(): ScreenFrame {
        val bound = binding ?: throw CaptureRejected(false)
        return bound.service.capture { active(bound) }
    }

    override suspend fun screenshot(): ByteArray = error("Independent capture uses ScreenRoute.capture")

    override suspend fun command(
        command: PortalCommand,
        canRetry: () -> Boolean,
    ): Boolean =
        withContext(Dispatchers.Main.immediate) {
            usedAuxiliaryInput = false
            val bound = binding ?: throw PortalCommandFailure("Control unavailable", dispatched = false)

            fun valid() = active(bound) && canRetry()
            if (!valid()) throw PortalCommandFailure("Interrupted before dispatch", dispatched = false)
            when (command.method) {
                "keyboard/input", "keyboard/key" -> {
                    independentInput(command, ::valid, bound.service::focusedWindow).also {
                        usedAuxiliaryInput = it && command.method == "keyboard/input"
                    }
                }

                else -> {
                    bound.service.perform(command, ::valid)
                }
            }
        }
}
