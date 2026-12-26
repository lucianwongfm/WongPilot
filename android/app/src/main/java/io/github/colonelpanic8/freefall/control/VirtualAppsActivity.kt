package io.github.colonelpanic8.freefall.control

import android.app.Activity
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.Lifecycle
import io.github.colonelpanic8.freefall.FreefallApplication
import io.github.colonelpanic8.freefall.ui.FreefallTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun Activity.sessionDisplay(): Int? {
    if (Build.VERSION.SDK_INT < 33) return null
    return display?.takeIf { it.isValid }?.displayId?.takeIf { (application as FreefallApplication).controller.allowsVirtualPanel(it) }
}

private typealias AppEntry = GridEntry<ComponentName>

private const val BROWSE = "Scroll the app list and tap the icon. Do not retype."

/** Secondary Home can have no app drawer while the physical display is locked. */
class VirtualAppsActivity : ComponentActivity() {
    private var home by mutableIntStateOf(0)
    private var loaded = emptyList<AppEntry>()
    private var launching = false
    private var searchFocused = false
    private var query by mutableStateOf(TextFieldValue())
    private var notice by mutableStateOf<String?>(null)
    private val page =
        GridPage(
            display = { sessionDisplay() },
            ready = {
                !launching && !isFinishing && !isDestroyed &&
                    lifecycle.currentState == Lifecycle.State.RESUMED &&
                    window.decorView.isShown && loaded.isNotEmpty()
            },
            open = { chooseGridApp(loaded, it, ::showCandidates, ::openApp) },
            search = ::searchApps,
            fallback = { updateQuery(TextFieldValue(), BROWSE) },
        )

    private fun updateQuery(
        value: TextFieldValue,
        message: String? = null,
    ) {
        query = value
        notice = message
    }

    private fun showCandidates(
        name: String,
        result: AppOpenResult,
    ) {
        val message =
            when (result) {
                AppOpenResult.AMBIGUOUS -> "Multiple matching apps. Ask which one to open."
                AppOpenResult.FILTERED -> "Check the matching icons before opening."
                AppOpenResult.FAILED -> "Could not open this app on this display."
                else -> "No exact match. $BROWSE"
            }
        updateQuery(TextFieldValue(name, TextRange(name.length)), message)
    }

    private fun searchApps(
        text: String,
        clear: Boolean,
    ): Boolean {
        if (!searchFocused || query.composition != null) return false
        val old = query
        val edited = editGridText(old.text, old.selection.min, old.selection.max, text, clear) ?: return false
        if (!edited.hasMatches(loaded)) return false
        updateQuery(TextFieldValue(edited.text, TextRange(edited.cursor)))
        return true
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (sessionDisplay() == null) {
            finish()
            return
        }
        val app = application as FreefallApplication
        setContent {
            FreefallTheme(mode = app.settings.current.themeMode) {
                val entries by produceState<List<AppEntry>?>(null) {
                    value = withContext(Dispatchers.IO) { loadApps() }
                }
                val apps = entries
                Surface(Modifier.fillMaxSize()) {
                    when {
                        apps == null -> {
                            Box(contentAlignment = Alignment.Center) { Text("Loading apps…") }
                        }

                        apps.isEmpty() -> {
                            Box(contentAlignment = Alignment.Center) { Text("No apps available") }
                        }

                        else -> {
                            val generation = home
                            key(generation) {
                                AppsGrid(
                                    apps = apps,
                                    query = query,
                                    notice = notice,
                                    changeQuery = { if (generation == home) updateQuery(it) },
                                    focus = { if (generation == home) searchFocused = it },
                                    open = {
                                        if (generation == home && !openApp(it)) notice = "Could not open this app on this display."
                                    },
                                )
                            }
                            val view = LocalView.current
                            LaunchedEffect(generation) {
                                view.doOnPreDraw {
                                    view.post {
                                        if (generation == home && !isFinishing && !isDestroyed) {
                                            loaded = apps
                                            sessionDisplay()?.let(app.controller::onVirtualAppsReady)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        loaded = emptyList()
        searchFocused = false
        launching = false
        updateQuery(TextFieldValue())
        home++
    }

    override fun onResume() {
        super.onResume()
        if (sessionDisplay() == null) {
            finish()
            return
        }
        launching = false
        VirtualAppGrid.attach(page)
    }

    override fun onPause() {
        VirtualAppGrid.detach(page)
        searchFocused = false
        super.onPause()
    }

    private fun loadApps(): List<AppEntry> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        if (Build.VERSION.SDK_INT < 33) return emptyList()
        return packageManager
            .queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
            .filter { it.activityInfo.exported && it.activityInfo.packageName != packageName }
            .map {
                AppEntry(
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name),
                    runCatching { it.loadLabel(packageManager).toString().trim() }
                        .getOrNull()
                        .orEmpty()
                        .ifBlank { it.activityInfo.packageName },
                    it.activityInfo.packageName,
                )
            }.distinctBy { it.component }
            .sortedBy { it.label.lowercase() }
    }

    private fun openApp(entry: AppEntry): Boolean {
        if (Build.VERSION.SDK_INT < 33 || !page.ready() || entry !in loaded) return false
        val id = sessionDisplay() ?: return false
        val launch = Intent.makeMainActivity(entry.component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        launching = true
        return try {
            startActivity(launch, ActivityOptions.makeBasic().setLaunchDisplayId(id).toBundle())
            true
        } catch (_: RuntimeException) {
            launching = false
            false
        }
    }
}

@Composable
private fun AppsGrid(
    apps: List<AppEntry>,
    query: TextFieldValue,
    notice: String?,
    changeQuery: (TextFieldValue) -> Unit,
    focus: (Boolean) -> Unit,
    open: (AppEntry) -> Unit,
) {
    val matches = remember(query.text, apps) { apps.filter { it.matches(query.text.trim()) } }
    BackHandler { changeQuery(TextFieldValue()) }
    Column(Modifier.safeDrawingPadding().padding(horizontal = 12.dp)) {
        Text("Apps", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(8.dp))
        OutlinedTextField(
            value = query,
            onValueChange = changeQuery,
            modifier = Modifier.fillMaxWidth().onFocusChanged { focus(it.isFocused) },
            placeholder = { Text("Search apps") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (query.text.isNotEmpty()) {
                    IconButton(onClick = { changeQuery(TextFieldValue()) }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                    }
                }
            },
            keyboardOptions = KeyboardOptions(showKeyboardOnFocus = false),
            shape = MaterialTheme.shapes.large,
            singleLine = true,
        )
        notice?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp)) }
        if (matches.isEmpty()) Text("No matching apps", modifier = Modifier.padding(16.dp))
        key(query.text) {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(80.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
            ) {
                items(matches, key = { it.component.flattenToString() }) { entry ->
                    Column(
                        modifier =
                            Modifier
                                .clickable { open(entry) }
                                .heightIn(min = 100.dp)
                                .padding(horizontal = 2.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        AppIcon(entry.component)
                        Text(
                            entry.label,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelMedium,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(component: ComponentName) {
    val pm = LocalContext.current.packageManager
    val size = with(LocalDensity.current) { 44.dp.roundToPx() }
    val icon by produceState<ImageBitmap?>(null, component, size) {
        value =
            withContext(Dispatchers.IO) {
                runCatching { pm.getActivityIcon(component).toBitmap(size, size).asImageBitmap() }.getOrNull()
            }
    }
    Box(Modifier.size(44.dp)) {
        icon?.let { Image(it, contentDescription = null, modifier = Modifier.fillMaxSize()) }
    }
}
