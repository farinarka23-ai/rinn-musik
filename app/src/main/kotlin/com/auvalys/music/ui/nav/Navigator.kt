package com.auvalys.music.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface Route {
    data object Home : Route

    data object Search : Route

    /** The Library tab; it shows the screen a feature registered as "library". */
    data object Library : Route

    /** The You tab ("Kamu"); it shows the screen a feature registered as "you". */
    data object You : Route

    data class Album(val browseId: String) : Route

    data class Artist(val browseId: String) : Route

    data class Playlist(val playlistId: String) : Route

    /** A "see all" page: shelves behind a browse link. */
    data class Shelves(val title: String?, val browseId: String, val params: String?) : Route

    /** The Settings hub, or one of its pages when [pageId] is set ([highlight] = a searched row's title resource). */
    data class Settings(val pageId: String? = null, val highlight: Int? = null) : Route

    /** A screen that a feature registered in [com.auvalys.music.core.feature.Feature.screens]. */
    data class Feature(val screenId: String, val args: Map<String, String> = emptyMap()) : Route
}

/** One screen on a back stack. It owns a coroutine scope and keeps its state holders while it is on the stack. */
class Entry(val route: Route) {
    val key: String = UUID.randomUUID().toString()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val holders = HashMap<String, Any>()

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> keep(key: String, create: (CoroutineScope) -> T): T = holders.getOrPut(key) { create(scope) } as T

    fun dispose() = scope.cancel()
}

/**
 * Four tabs (Home, Search, Library, You), each with its own back stack. Tabs cannot be hidden or reordered.
 * [startTab] is the "Default open tab" setting (0 Home, 1 Search, 2 Library) or a launcher shortcut.
 */
class Navigator(startTab: Int = TAB_HOME) {
    val tabs = listOf(Route.Home, Route.Search, Route.Library, Route.You)
    private val stacks = tabs.map { mutableStateListOf(Entry(it)) }

    var tab by mutableIntStateOf(startTab.coerceIn(0, tabs.lastIndex))
        private set

    /** Grows every time the user taps the tab that is already open (see [OnTabReselected]). */
    var reselectCount by mutableIntStateOf(0)
        private set

    /** Which tab the last re-tap was for. */
    var reselectedTab by mutableIntStateOf(-1)
        private set

    /** True while the last change was a push (for the slide direction of iOS-style transitions). */
    var lastWasPush by mutableStateOf(true)
        private set

    /** True while the last change switched tabs (tab switches cross-fade). */
    var lastWasTabSwitch by mutableStateOf(false)
        private set

    val stack: List<Entry> get() = stacks[tab]

    val current: Entry get() = stacks[tab].last()

    /** The current page is the root of its tab (the bottom bar shows only there). */
    val atTabRoot: Boolean get() = stacks[tab].size == 1

    fun open(route: Route) {
        if (route is Route.Feature && route.screenId in singleScreens && bringBack(route.screenId)) return
        lastWasPush = true
        lastWasTabSwitch = false
        val s = stacks[tab]
        // a screen with a parent page gets it underneath (one push), so its back arrow always lands there
        val parent = ParentScreens.missing(s.last().route, route, parentScreens)
        if (parent != null) s.addAll(listOf(Entry(parent), Entry(route))) else s.add(Entry(route))
    }

    /**
     * A screen that exists once ([singleScreens]) and is on a back stack already: back to it (the pages above it close;
     * another tab's stack switches to that tab) instead of a second copy. False when it is on no stack.
     */
    private fun bringBack(screenId: String): Boolean {
        val stackRoutes = stacks.map { s -> s.map { it.route } }
        val (t, i) = SingleScreens.find(stackRoutes, tab, screenId) ?: return false
        val s = stacks[t]
        if (t == tab && i == s.lastIndex) return true
        lastWasPush = false
        lastWasTabSwitch = t != tab
        while (s.size > i + 1) s.removeAt(s.lastIndex).dispose()
        tab = t
        return true
    }

    /** Returns false when there is nothing left to go back to. */
    fun back(): Boolean {
        val s = stacks[tab]
        if (s.size > 1) {
            lastWasPush = false
            lastWasTabSwitch = false
            s.removeAt(s.lastIndex).dispose()
            return true
        }
        if (tab != TAB_HOME) {
            lastWasPush = false
            lastWasTabSwitch = true
            tab = TAB_HOME
            return true
        }
        return false
    }

    /** Long-press on a back arrow: straight to the root of the tab (Home tab on normal pages). */
    fun backToRoot() {
        val s = stacks[tab]
        lastWasPush = false
        lastWasTabSwitch = tab != TAB_HOME
        while (s.size > 1) s.removeAt(s.lastIndex).dispose()
        if (tab != TAB_HOME) tab = TAB_HOME
    }

    /** Long-press on a settings page's back arrow: back to the main settings screen. */
    fun backToSettings() {
        val s = stacks[tab]
        val hub = s.indexOfLast { (it.route as? Route.Settings)?.pageId == null && it.route is Route.Settings }
        if (hub < 0) return backToRoot()
        lastWasPush = false
        lastWasTabSwitch = false
        while (s.size > hub + 1) s.removeAt(s.lastIndex).dispose()
    }

    fun select(i: Int) {
        if (i !in tabs.indices) return
        if (tab == i) {
            val s = stacks[i]
            lastWasPush = false
            lastWasTabSwitch = false
            while (s.size > 1) s.removeAt(s.lastIndex).dispose()
            reselectedTab = i
            reselectCount++
        } else {
            lastWasPush = true
            lastWasTabSwitch = true
            tab = i
        }
    }

    companion object {
        const val TAB_HOME = 0
        const val TAB_SEARCH = 1
        const val TAB_LIBRARY = 2
        const val TAB_YOU = 3

        /** Feature screens that exist once in the app (the Dengar Bersama room); features add theirs at start. */
        val singleScreens: MutableSet<String> = java.util.concurrent.CopyOnWriteArraySet()

        /**
         * Feature screens that always sit on a parent page (screen id -> the parent's screen id): the Dengar Bersama room
         * on the Dengar Bersama page, wherever it is opened from (the Kamu row, the pill, the Panel kontrol).
         */
        val parentScreens: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap()
    }
}

/** Which parent page a screen being opened still needs under it. Pure, tested. */
object ParentScreens {
    /**
     * The parent page to put under [route] when it opens above [top], or null: [route] has no parent in [parents], or
     * [top] is that parent already.
     */
    fun missing(top: Route, route: Route, parents: Map<String, String>): Route? {
        val id = (route as? Route.Feature)?.screenId ?: return null
        val parent = parents[id] ?: return null
        if ((top as? Route.Feature)?.screenId == parent) return null
        return Route.Feature(parent)
    }
}

/** Where a screen that exists once already is. Pure, tested. */
object SingleScreens {
    /**
     * The tab and the stack position of the topmost [screenId] page: the current tab [tab] first, then the others in
     * order; null when no stack has it.
     */
    fun find(stacks: List<List<Route>>, tab: Int, screenId: String): Pair<Int, Int>? {
        val order = listOf(tab) + stacks.indices.filter { it != tab }
        for (t in order) {
            val s = stacks.getOrNull(t) ?: continue
            val i = s.indexOfLast { (it as? Route.Feature)?.screenId == screenId }
            if (i >= 0) return t to i
        }
        return null
    }
}

/** The app's navigator, for components deep in a screen (back buttons, tab re-tap listeners). */
val LocalNavigator = staticCompositionLocalOf<Navigator?> { null }

/**
 * Runs [action] when the user taps tab [tab] while it is already open: Home and Library scroll to top, Search focuses
 * its field. Screens of the tabs call this.
 */
@Composable
fun OnTabReselected(tab: Int, action: suspend () -> Unit) {
    val nav = LocalNavigator.current ?: return
    val latest by rememberUpdatedState(action)
    LaunchedEffect(nav, tab) {
        snapshotFlow { nav.reselectCount }.drop(1).collect { if (nav.reselectedTab == tab) latest() }
    }
}

sealed interface Load<out T> {
    data object Loading : Load<Nothing>

    data class Ready<T>(val value: T) : Load<T>

    data class Failed(val message: String) : Load<Nothing>
}

/** Loads a value once and keeps it; [reload] tries again. */
class Loader<T>(private val scope: CoroutineScope, private val block: suspend () -> T) {
    var state: Load<T> by mutableStateOf(Load.Loading)
        private set

    init {
        reload()
    }

    fun reload() {
        state = Load.Loading
        scope.launch {
            state =
                try {
                    Load.Ready(block())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Load.Failed(e.message ?: e.javaClass.simpleName)
                }
        }
    }
}
