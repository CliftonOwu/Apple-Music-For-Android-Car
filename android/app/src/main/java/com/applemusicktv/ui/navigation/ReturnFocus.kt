package com.applemusicktv.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.lifecycle.Lifecycle
import androidx.navigation.*
import androidx.navigation.compose.composable
import com.applemusicktv.ui.components.LocalMotionInteractive
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

internal data class ReturnStep(val list: Int, val key: String, val index: Int)
internal data class ReturnAddress(val target: Int, val path: List<ReturnStep>) {
    fun encode(): String = JSONObject().put("target", target).put("path", JSONArray().apply {
        path.forEach { put(JSONObject().put("list",it.list).put("key",it.key).put("index",it.index)) }
    }).toString()
    companion object {
        fun decode(value: String?): ReturnAddress? = runCatching {
            val o=JSONObject(value ?: return null); val a=o.getJSONArray("path")
            ReturnAddress(o.getInt("target"), (0 until a.length()).map { i -> a.getJSONObject(i).let {
                ReturnStep(it.getInt("list"),it.getString("key"),it.getInt("index"))
            } })
        }.getOrNull()
    }
}
internal data class ReturnTarget(val address: ReturnAddress, val requester: FocusRequester, val enabled: Boolean, val isFocused: () -> Boolean)
internal class ReturnList(
    val keys: List<String>,
    val visible: () -> Set<Int>,
    val scroll: suspend (Int) -> Unit,
    /** Synchronous jump, for the back handler which cannot suspend. */
    val jump: (Int) -> Unit,
    val atTop: () -> Boolean,
    /**
     * True for the page's own scroll axis (a column or a grid). Horizontal shelves keep the
     * position the user left them at: "go to the top" means the page, not every carousel on
     * it.
     */
    val vertical: Boolean = true,
)
internal class ReturnPageState(val entry: NavBackStackEntry) {
    // Capture while CREATED: the entry getter rejects access after a pop destroys its lifecycle.
    val handle = entry.savedStateHandle
    var last: ReturnAddress?
        get() = ReturnAddress.decode(handle.get<String>("return.address"))
        set(value) { handle["return.address"] = value?.encode() }
    val targets = linkedMapOf<Int,ReturnTarget>()
    val lists = mutableMapOf<Int,ReturnList>()

    /**
     * A back press on a root tab means "take me to the top of this page" rather than
     * "open Home". Returns false when every list was already at the top, so the caller
     * can fall through to its previous behaviour.
     */
    fun scrollToTop(): Boolean {
        var moved = false
        lists.values.forEach { list ->
            if (list.vertical && !list.atTop()) { runCatching { list.jump(0) }; moved = true }
        }
        return moved
    }
}
internal class NavigationReturnState(val nav: NavHostController) {
    val pages = mutableStateMapOf<String,ReturnPageState>()
    var pending by mutableStateOf<String?>(null)
    var pendingDetailFocus by mutableStateOf<String?>(null)
    val contentFocusHandoff get() = pending != null || pendingDetailFocus != null
    fun finishDetailFocus(id: String?) { if (pendingDetailFocus == id) pendingDetailFocus = null }
    var generation by mutableIntStateOf(0)
    var tabReturnPending by mutableStateOf(false)
    var returnToTab by mutableStateOf<TopNavTab?>(null)
    var active: String? = null
    /** Bumped by every "put this Tab back on its first page" request. */
    var topRequest by mutableIntStateOf(0)
        private set
    /** The page that owes the jump; only its own destination may serve the request. */
    var topRequestEntry by mutableStateOf<String?>(null)
        private set
    // Any explicit key/touch input cancels a delayed first-entry focus request.
    var inputSerial: Long = 0L
        private set
    val restoring get() = pending != null
    fun request(id: String) { pending=id; generation++ }
    fun cancel() { inputSerial++; tabReturnPending=false; pendingDetailFocus=null; if(pending != null || returnToTab != null) { pending=null; returnToTab=null; generation++ } }

    /**
     * One press of a header Tab.
     *
     * On a Tab's own first page the press means "back to the top". A page deeper in - a detail
     * of that same Tab - only means "back to the first page", so the position the user left is
     * kept; a quick second press then asks for the top as well, which is what unwinds a page
     * that was just restored. A different Tab keeps its old meaning: select it and land where
     * it was left.
     *
     * The jump itself is served by the destination once it is resumed, because a page that is
     * only now being popped back to has not registered its lists yet.
     */
    fun pressTab(tab: TopNavTab, toTop: Boolean) {
        val root=rootRoute(tab) ?: return selectTab(tab)
        val current=nav.currentBackStackEntry ?: return
        if (current.destination.route == root) { requestTop(current); return }
        if (owner(current) == tab && runCatching { nav.getBackStackEntry(root) }.isSuccess) {
            // An in-flight restore would scroll the page again right after the jump.
            cancel()
            nav.popBackStack(root, inclusive = false)
        } else selectTab(tab)
        if (toTop) nav.currentBackStackEntry?.let(::requestTop)
    }

    /**
     * Only a first page can serve the jump: asking a detail would leave a stale request behind
     * and move some unrelated page later.
     */
    private fun requestTop(entry: NavBackStackEntry) {
        if (rootRoute(owner(entry)) != entry.destination.route) return
        topRequestEntry=entry.id
        topRequest++
    }

    /** Only the page holding the request may clear it, so a stale one cannot eat a newer one. */
    fun consumeTopRequest(entryId: String) {
        if (topRequestEntry == entryId) topRequestEntry=null
    }
    fun back() {
        pendingDetailFocus=null
        val previous=nav.previousBackStackEntry
        if (previous != null) {
            tabReturnPending = previous.savedStateHandle.get<String>("return.tabFocus") != null
            request(previous.id)
            if (!nav.popBackStack()) cancel()
        } else {
            val page=nav.currentBackStackEntry?.id?.let { pages[it] }
            if (page != null && page.scrollToTop()) return
            nav.navigate(Screen.Home.route) { launchSingleTop=true }
            returnToTab=TopNavTab.ListenNow
        }
    }
    fun owner(entry: NavBackStackEntry?): TopNavTab {
        if (entry == null) return TopNavTab.ListenNow
        val own=when(entry.destination.route) {
            Screen.Home.route -> TopNavTab.ListenNow
            Screen.Browse.route -> TopNavTab.Browse
            Screen.Library.route -> TopNavTab.Library
            Screen.Search.route -> TopNavTab.Search
            Screen.NowPlaying.route -> TopNavTab.NowPlaying
            Screen.DevMenu.route -> TopNavTab.Dev
            else -> null
        }
        return own ?: entry.savedStateHandle.get<String>("return.owner")?.let {
            runCatching { TopNavTab.valueOf(it) }.getOrNull()
        } ?: nav.previousBackStackEntry?.takeIf { it.id != entry.id }?.let { owner(it) }
            ?: TopNavTab.ListenNow
    }
}
/** The first page of a Tab; the player is a single page with nothing to unwind. */
internal fun rootRoute(tab: TopNavTab): String? = when(tab) {
    TopNavTab.ListenNow -> Screen.Home.route
    TopNavTab.Browse    -> Screen.Browse.route
    TopNavTab.Library   -> Screen.Library.route
    TopNavTab.Search    -> Screen.Search.route
    TopNavTab.Dev       -> Screen.DevMenu.route
    TopNavTab.NowPlaying -> null
}

internal val LocalNavigationReturn = staticCompositionLocalOf<NavigationReturnState?> { null }
internal val LocalReturnPage = staticCompositionLocalOf<ReturnPageState?> { null }
internal val LocalReturnPath = compositionLocalOf { emptyList<ReturnStep>() }

/** Stable Compose item keys supply identity; the path also reveals items outside the viewport. */
@Composable
internal fun rememberReturnTarget(enabled: Boolean = true): Pair<Modifier, () -> Unit> {
    val page=LocalReturnPage.current
    val coordinator=LocalNavigationReturn.current
    val path=LocalReturnPath.current
    val id=currentCompositeKeyHash
    val requester=remember { FocusRequester() }
    val focus=remember { booleanArrayOf(false) }
    val interactive=enabled && LocalMotionInteractive.current
    val address=ReturnAddress(id,path)
    val mark: () -> Unit = { if (interactive && page != null && coordinator?.restoring != true) { page.last=address; page.handle.remove<String>("return.tabFocus") } }
    DisposableEffect(page,id) { onDispose { page?.targets?.remove(id) } }
    SideEffect { page?.targets?.set(id,ReturnTarget(address,requester,interactive) { focus[0] }) }
    if (page == null) return Modifier to {}
    return Modifier.focusRequester(requester).onFocusChanged { focus[0]=it.isFocused; if(it.isFocused) mark() } to mark
}

/** Dialog/Popup focus must never replace the control that opened it. */
@Composable
internal fun ReturnFocusLayer(restoreOnDismiss: Boolean = true, content: @Composable () -> Unit) {
    val page=LocalReturnPage.current
    val coordinator=LocalNavigationReturn.current
    val origin=remember { page?.last }
    val shouldRestore by rememberUpdatedState(restoreOnDismiss)
    DisposableEffect(page) {
        onDispose {
            if (shouldRestore && page != null && origin != null) {
                page.last=origin
                if (coordinator?.nav?.currentBackStackEntry?.id == page.entry.id) coordinator.request(page.entry.id)
            }
        }
    }
    CompositionLocalProvider(LocalReturnPage provides null, content=content)
}

internal fun NavGraphBuilder.returningComposable(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    content: @Composable (NavBackStackEntry) -> Unit,
) {
    composable(route,arguments=arguments) { entry ->
        val coordinator=LocalNavigationReturn.current
        if (coordinator == null) { content(entry); return@composable }
        val page=remember(entry) { ReturnPageState(entry) }
        val mode=LocalInputModeManager.current
        val lifecycle by entry.lifecycle.currentStateFlow.collectAsState()
        DisposableEffect(entry) {
            coordinator.pages[entry.id]=page
            if (entry.savedStateHandle.get<String>("return.owner") == null) {
                entry.savedStateHandle["return.owner"]=coordinator.owner(coordinator.nav.previousBackStackEntry).name
            }
            onDispose { if(coordinator.pages[entry.id] === page) coordinator.pages.remove(entry.id) }
        }
        LaunchedEffect(lifecycle) {
            if(lifecycle==Lifecycle.State.RESUMED) coordinator.active=entry.id
        }
        // Register restoration before disposing the outgoing focused control.
        BackHandler { coordinator.back() }
        LaunchedEffect(coordinator.pending,coordinator.generation,lifecycle) {
            if(coordinator.pending != entry.id || lifecycle != Lifecycle.State.RESUMED) return@LaunchedEffect
            val tabOrigin=entry.savedStateHandle.remove<String>("return.tabFocus")
            if(tabOrigin != null) {
                coordinator.pending=null
                if(mode.inputMode != InputMode.Touch) {
                    coordinator.returnToTab=runCatching { TopNavTab.valueOf(tabOrigin) }.getOrNull()
                    if (coordinator.returnToTab == null) coordinator.tabReturnPending = false
                } else coordinator.tabReturnPending = false
                return@LaunchedEffect
            }
            val address=page.last
            // Touch users restore the viewport/identity without forcing keyboard mode or remote focus.
            val touchReturn=mode.inputMode == InputMode.Touch
            if(touchReturn && address == null) { coordinator.pending=null; return@LaunchedEffect }
            val token=coordinator.generation
            var fallback: ReturnTarget?=null
            repeat(300) { frame ->
                withFrameNanos { }
                if(coordinator.generation != token || coordinator.pending != entry.id) return@LaunchedEffect
                // Restore the viewport BEFORE looking for a focus target. A touch return has no
                // focus to wait for, and a page whose data reloaded loses the target while the
                // scroll position is still recoverable from the saved path.
                var pathReady=true
                address?.path?.forEach { step ->
                    if(pathReady) {
                        val list=page.lists[step.list]
                        if(list == null || list.keys.isEmpty()) pathReady=false
                        else {
                            val index=list.keys.indexOf(step.key).takeIf { it>=0 } ?: step.index.coerceIn(list.keys.indices)
                            if(index !in list.visible()) { list.scroll(index); pathReady=false }
                        }
                    }
                }
                val target=address?.let { page.targets[it.target] }?.takeIf { it.enabled }
                if(target != null && (touchReturn || runCatching { target.requester.requestFocus(); target.isFocused() }.getOrDefault(false))) {
                    if (!touchReturn) android.util.Log.i("AppleMusicFocus", "return content acquired focus")
                    page.last=target.address; coordinator.pending=null; return@LaunchedEffect
                }
                fallback=page.targets.values.filter { it.enabled }.minByOrNull { candidate ->
                    val desired=address?.path.orEmpty(); val actual=candidate.address.path
                    desired.zip(actual).sumOf { (a,b) -> if(a.list != b.list) 100_000 else kotlin.math.abs(a.index-b.index) } +
                        kotlin.math.abs(desired.size-actual.size)*100_000
                }
                // Permit asynchronous data/transition mounting. Missing identities use a nearby item.
                if(frame>=60 && pathReady && fallback != null) {
                    if(touchReturn || runCatching { fallback!!.requester.requestFocus(); fallback!!.isFocused() }.getOrDefault(false)) {
                        page.last=fallback!!.address; coordinator.pending=null; return@LaunchedEffect
                    }
                }
            }
            if(coordinator.pending==entry.id) {
                // A whole shelf may have disappeared, including its nested list. Prefer
                // any nearby usable content over Tab even when the old path no longer mounts.
                val nearest=fallback
                val restored=nearest != null && (touchReturn || runCatching { nearest.requester.requestFocus(); nearest.isFocused() }.getOrDefault(false))
                if(restored) page.last=nearest!!.address
                coordinator.pending=null
                if(!restored && !touchReturn) coordinator.returnToTab=coordinator.owner(entry)
            }
        }
        // Double-pressing a Tab asks its first page to go back to the top. A page that was just
        // popped back to is still mounting, so wait for its lists - but never force frames for a
        // page that is already at the top, or after every double press the display would keep
        // redrawing for a fifth of a second.
        LaunchedEffect(coordinator.topRequest, lifecycle) {
            if(lifecycle != Lifecycle.State.RESUMED || coordinator.topRequestEntry != entry.id) return@LaunchedEffect
            for(attempt in 0 until 12) {
                if(attempt > 0) withFrameNanos { }
                if(coordinator.topRequestEntry != entry.id) return@LaunchedEffect
                if(page.scrollToTop()) break
                if(page.lists.isNotEmpty()) break
            }
            coordinator.consumeTopRequest(entry.id)
        }
        CompositionLocalProvider(LocalReturnPage provides page, LocalReturnPath provides emptyList(),
            LocalMotionInteractive provides (LocalMotionInteractive.current && !(coordinator.tabReturnPending && coordinator.nav.currentBackStackEntry?.id == entry.id))) { content(entry) }
    }
}