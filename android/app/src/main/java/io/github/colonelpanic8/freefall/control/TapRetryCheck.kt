package io.github.colonelpanic8.freefall.control

/** Set only for the lifetime of one serialized phone input. */
internal interface TapRetryCheck {
    var recheckTap: (suspend () -> Boolean)?

    // A local preflight refusal has no helper receipt. Only expose fixed reason codes.
    val beforeDispatchFailure: String? get() = null
}

/** Only request another composition if the named image is still the latest on this lease. */
internal interface VirtualTapFrames {
    fun requestComposition(afterSequence: Long)
}
