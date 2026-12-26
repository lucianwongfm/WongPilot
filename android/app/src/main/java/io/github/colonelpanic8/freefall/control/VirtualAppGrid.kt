package io.github.colonelpanic8.freefall.control

import androidx.annotation.MainThread
import java.lang.ref.WeakReference

internal enum class AppOpenResult {
    OPENED,
    FILTERED,
    AMBIGUOUS,
    NOT_FOUND,
    UNAVAILABLE,
    FAILED,
}

/** Local to the foreground Apps page, never populated from service-supplied package or component IDs. */
internal data class GridEntry<T>(
    val component: T,
    val label: String,
    val packageName: String,
)

private val calculatorPackages =
    setOf("com.sec.android.app.popupcalculator", "com.google.android.calculator", "com.android.calculator2")
private val samsungNames = setOf("samsung calculator", "三星计算器", "三星計算機", "三星計算器")
private val calculatorNames = setOf("计算器", "計算器", "計算機", "calculator")

internal fun validGridText(text: String): Boolean =
    text.length <= 96 &&
        text.none {
            it.isISOControl() || it == '\u2028' || it == '\u2029' ||
                it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069'
        }

internal fun <T> GridEntry<T>.exactName(name: String): Boolean {
    // A launcher may not have supplied a label. Its fallback package ID is never a shortcut.
    if (label.equals(packageName, ignoreCase = true)) return false
    if (label.equals(name, ignoreCase = true)) return true
    if (packageName == "com.sec.android.app.popupcalculator" && name.lowercase() in samsungNames) return true
    return packageName in calculatorPackages && name.lowercase() in calculatorNames
}

internal fun <T> GridEntry<T>.matches(name: String): Boolean = label.contains(name, ignoreCase = true) || exactName(name)

internal data class GridEdit(
    val text: String,
    val cursor: Int,
)

internal fun <T> GridEdit.hasMatches(entries: List<GridEntry<T>>): Boolean {
    val name = text.trim()
    return entries.any { it.matches(name) }
}

internal fun editGridText(
    original: String,
    from: Int,
    to: Int,
    text: String,
    clear: Boolean,
): GridEdit? {
    if (!validGridText(text)) return null
    if (clear) return GridEdit(text, text.length)
    if (from !in 0..original.length || to !in from..original.length) return null
    if (original.length - (to - from) + text.length > 96) return null
    val edited = original.replaceRange(from, to, text)
    if (!validGridText(edited)) return null
    return GridEdit(edited, from + text.length)
}

internal fun <T> chooseGridApp(
    entries: List<GridEntry<T>>,
    raw: String,
    show: (String, AppOpenResult) -> Unit,
    launch: (GridEntry<T>) -> Boolean,
): AppOpenResult {
    val name = raw.trim()
    if (name.isEmpty() || !validGridText(raw)) return AppOpenResult.UNAVAILABLE
    val exact = entries.filter { it.exactName(name) }
    val only = exact.singleOrNull()
    if (only != null && launch(only)) return AppOpenResult.OPENED
    val result =
        when {
            only != null -> AppOpenResult.FAILED
            exact.isNotEmpty() -> AppOpenResult.AMBIGUOUS
            entries.any { it.label.contains(name, ignoreCase = true) } -> AppOpenResult.FILTERED
            else -> AppOpenResult.NOT_FOUND
        }
    show(if (result == AppOpenResult.NOT_FOUND) "" else name, result)
    return result
}

/** No writing to Android input services. All callbacks operate on this one page's Compose state. */
internal class GridPage(
    val display: () -> Int?,
    val ready: () -> Boolean,
    val open: (String) -> AppOpenResult,
    val search: (String, Boolean) -> Boolean,
    val fallback: () -> Unit,
)

internal object VirtualAppGrid : VirtualAppsPage {
    private var active: WeakReference<GridPage>? = null

    @MainThread
    fun attach(page: GridPage) {
        active = WeakReference(page)
    }

    @MainThread
    fun detach(page: GridPage) {
        if (active?.get() === page) active = null
    }

    private fun page(displayId: Int): GridPage? = active?.get()?.takeIf { displayId > 0 && it.display() == displayId }

    @MainThread
    override fun present(displayId: Int): Boolean = page(displayId) != null

    @MainThread
    override fun ready(displayId: Int): Boolean = page(displayId)?.ready?.invoke() == true

    @MainThread
    override fun open(
        displayId: Int,
        label: String,
    ): AppOpenResult {
        val grid = page(displayId) ?: return AppOpenResult.UNAVAILABLE
        if (!grid.ready()) return AppOpenResult.UNAVAILABLE
        return grid.open(label)
    }

    @MainThread
    override fun search(
        displayId: Int,
        text: String,
        clear: Boolean,
    ): Boolean {
        val grid = page(displayId) ?: return false
        return grid.ready() && validGridText(text) && grid.search(text, clear)
    }

    @MainThread
    override fun fallback(displayId: Int): Boolean {
        val grid = page(displayId) ?: return false
        if (!grid.ready()) return false
        grid.fallback()
        return true
    }
}
