package io.github.colonelpanic8.freefall.data

internal data class PhonePlan(
    val independentControl: Boolean,
    val virtualDisplay: Boolean,
    val handsFree: Boolean,
)

// Keep the enhanced preferences intact, even if an upgrade left all three virtual options enabled.
internal fun SettingsSnapshot.phonePlan(
    assistant: Boolean,
    virtualSupported: Boolean,
): PhonePlan {
    if (independentControl) return PhonePlan(independentControl = true, virtualDisplay = false, handsFree = false)
    val handsFree = assistant && assistantHandsFree
    return PhonePlan(
        independentControl = false,
        virtualDisplay = virtualSupported && (virtualDisplay || handsFree),
        handsFree = handsFree,
    )
}
