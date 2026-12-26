package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.GridAction
import io.github.colonelpanic8.freefall.control.OPEN_VIRTUAL_APP
import io.github.colonelpanic8.freefall.control.PortalCommand
import io.github.colonelpanic8.freefall.control.PortalCommandFailure

internal fun gridChangedOnRefusal(reason: String) = GridAction.entries.any { it.changed && it.failure == reason }

// Only a known, pre-dispatch UI refusal can leave the voice session live. Never retry the edit,
// downgrade ambiguous delivery, or turn a protected or changed target into a browsing instruction.
internal fun rejectVirtualStep(
    command: PortalCommand,
    error: PortalCommandFailure,
): Boolean {
    if (error.dispatched) return false
    val detail = error.detail
    return when (command.method) {
        OPEN_VIRTUAL_APP -> {
            GridAction.entries.any { it.failure == detail }
        }

        "keyboard/input" -> {
            detail == GridAction.BROWSE.failure || detail == GridAction.UNAVAILABLE.failure ||
                detail == GridAction.INVALID.failure || detail == "no focused window on the requested display" ||
                detail == "no text field is focused" || detail == "no editable text field is focused" ||
                detail == "text focus did not stabilize"
        }

        else -> {
            false
        }
    }
}
