package io.github.colonelpanic8.freefall.control

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager

/** A service setting alone does not establish a live connection to an editor. */
internal fun isWongPilotInputEnabled(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    return isListedService(context, ComponentName(context, WongPilotInputService::class.java))
}

internal fun isIndependentControlEnabled(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < 33) return false
    return isListedService(context, ComponentName(context, IndependentControlService::class.java))
}

private fun isListedService(
    context: Context,
    service: ComponentName,
): Boolean {
    val ids = setOf(service.flattenToString(), service.flattenToShortString())
    try {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val services = manager?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        if (services?.any { it.id in ids } == true) return true
    } catch (_: RuntimeException) {
        // Some devices restrict the manager query. Check the current user's setting below.
    }
    // The service can be enabled but absent from the live list while Android binds it.
    return try {
        val setting = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        inputServiceListed(setting, ids)
    } catch (_: RuntimeException) {
        false
    }
}

internal fun inputServiceListed(
    setting: String?,
    ids: Set<String>,
): Boolean = setting?.splitToSequence(':')?.any { it in ids } == true
