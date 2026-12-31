package com.watchtv.ui


import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.watchtv.AppState
import com.watchtv.AppViewModel
import com.watchtv.Screen
import com.watchtv.nextPageEntries
import com.watchtv.applySystemBars

@Composable
internal fun Modifier.pageInsets(immersive: Boolean): Modifier =
    if (immersive) this else windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))

private fun isPrimaryPage(screen: Screen, wide: Boolean) =
    screen in listOf(Screen.HOME, Screen.LIBRARY, Screen.LIVE, Screen.MINE) || (wide && screen in listOf(Screen.SEARCH, Screen.HISTORY))

private data class PageTarget(val key: String, val screen: Screen, val backId: Int)

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun WatchApp(state: AppState, model: AppViewModel, isTv: Boolean) {
    // Keep first paint independent of the playback, casting and navigation trees.
    val accountPanel by model.accountPanel.collectAsStateWithLifecycle()
    val restoring = state.screen == Screen.STARTUP && state.error == null && accountPanel == null
    val activity = androidx.activity.compose.LocalActivity.current
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = config.screenWidthDp > config.screenHeightDp
    if (restoring) DisposableEffect(wide) {
        activity?.applySystemBars(wide)
        onDispose { }
    }
    var hasShownPage by remember { mutableStateOf(false) }
    if (restoring) {
        // The platform splash owns cold startup. Only draw here for an in-app reconnect.
        if (hasShownPage) StartupScreen(null, model::retry, { model.navigate(Screen.SETUP) })
        return
    }
    SideEffect { hasShownPage = true }
    if (state.screen == Screen.MINE || state.screen == Screen.PROFILE) {
        LaunchedEffect(model, state.viewer?.avatar, state.viewer?.id, state.screen) { model.loadProfileAvatar() }
    }
    key(state.settingsRevision) { WatchSession(state, model, isTv) }
}

@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun WatchSession(state: AppState, model: AppViewModel, isTv: Boolean) {
    val first = remember { FocusRequester() }
    var startupHeroFocused by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val casting: com.watchtv.data.cast.CastViewModel = viewModel()
    val castState by casting.state.collectAsStateWithLifecycle()
    var castRemotePage by remember { mutableStateOf(false) }
    var castPicker by remember { mutableStateOf(false) }
    var castOpenedActive by remember { mutableStateOf(false) }
    var castTargetId by remember { mutableStateOf<String?>(null) }
    val activity = LocalActivity.current
    val holder = rememberSaveableStateHolder()
    val inputMode = LocalInputModeManager.current.inputMode
    val remote = isTv || inputMode == InputMode.Keyboard
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = WindowLayout.isWide(configuration.screenWidthDp, configuration.screenHeightDp)
    // Page transitions follow window orientation, independent of touch or D-pad input.
    val pageAnimations = !wide && state.interactionEffects
    val indication = androidx.compose.foundation.LocalIndication.current
    val ripple = androidx.compose.material3.LocalRippleConfiguration.current
    val remoteVisible = castRemotePage && castState.active
    val immersive = WindowLayout.immersive(wide, state.screen, remoteVisible)
    DisposableEffect(activity, immersive) {
        activity?.applySystemBars(immersive)
        onDispose { }
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(StudioColors.Television)
        .then(if (wide && !isTv && state.screen == Screen.SEARCH) Modifier.imePadding() else Modifier)) {
        val root = isPrimaryPage(state.screen, wide)
        LaunchedEffect(state.screen, remote) {
            withFrameNanos { }
            if (remote && !root && state.screen !in listOf(Screen.PLAYER, Screen.LIVE_PLAYER, Screen.STARTUP, Screen.SEARCH)) {
                if (pageAnimations) kotlinx.coroutines.delay(230)
                runCatching { first.requestFocus() }
            }
        }
        BackHandler(enabled = !root && state.screen !in listOf(Screen.STARTUP, Screen.HOME) && (state.screen != Screen.SETUP || model.hasSetupBackTarget())) { model.back() }
        BackHandler(enabled = root && !wide && state.screen != Screen.HOME) { model.navigate(Screen.HOME) }
        val updater: com.watchtv.data.AppUpdates = androidx.lifecycle.viewmodel.compose.viewModel()
        CompositionLocalProvider(LocalUpdates provides updater, LocalInteractionEffects provides state.interactionEffects,
            LocalPosterSite provides (model.boundOrigin ?: state.server),
            androidx.compose.foundation.LocalIndication provides (if (state.interactionEffects) indication else NoPressIndication),
            androidx.compose.material3.LocalRippleConfiguration provides ripple.takeIf { state.interactionEffects },
            LocalReduceEffects provides ((activity as? com.watchtv.MainActivity)?.reduceEffects?.value == true),
            LocalTvMode provides isTv, LocalWideMode provides wide, LocalRemoteControls provides remote,
                    LocalStudioScale provides if (wide) maxWidth.value / 1920f else .5f, LocalPageAnimations provides pageAnimations,
            LocalPlayerClockMode provides state.playerClockMode, LocalSetPlayerClockMode provides model::setPlayerClockMode,
            LocalPlayerPreferences provides state.playerPreferences, LocalUpdatePlayerPreferences provides model::updatePlayerPreferences,
            LocalAudioDecoderMode provides state.audioDecoderMode, LocalSetAudioDecoderMode provides model::setAudioDecoderMode,
            LocalLiveAutoSwitch provides state.liveAutoSwitch, LocalSetLiveAutoSwitch provides model::setLiveAutoSwitch,
            LocalLiveSwitchMessage provides state.liveSwitchMessage) {
            val route = if (root) "primary" else com.watchtv.pageKey(state.screen)
            val target = PageTarget(route, state.screen, state.backNavigationId)
            val accountPanel by model.accountPanel.collectAsStateWithLifecycle()
            val login = accountPanel ?: if ((!isTv || model.boundOrigin != null) && state.screen == Screen.SETUP && state.viewer == null)
                model.rememberedServer() else null
            // The account flow replaces AnimatedContent. Its transition must not
            // retain animations or outgoing pages from the disposed subtree.
            val navigation = key(login != null) {
                androidx.compose.animation.core.updateTransition(target, label = "secondaryNavigation")
            }
            // Fetch immediately, but keep player construction off the incoming slide.
            val enteringDetail = pageAnimations && state.screen == Screen.DETAIL &&
                navigation.currentState.key != target.key && navigation.currentState.screen != Screen.PLAYER
            val session = rememberPlaybackSession(
                state.detail.takeIf { !enteringDetail && state.detailPlaybackRequested && state.screen in listOf(Screen.DETAIL, Screen.PLAYER) },
                state.resumeMs, state.autoNext, { line, episode -> model.play(line, episode, true) }, model::saveProgress, state.playbackSnapshot,
                suspendForCast = castState.active)
            LaunchedEffect(session, session?.error, session?.ready, state.vodAutoSwitch) {
                if (session != null) {
                    if (session.error != null) model.onVodPlaybackFailure(session.info, session.snapshot())

                }
            }
            LaunchedEffect(session, session?.rendering) {
                if (session?.rendering == true) {
                    kotlinx.coroutines.delay(30_000)
                    if (session.rendering && session.error == null) model.onVodStable(session.info)
                }
            }
            LaunchedEffect(state.screen, state.detail, session?.danmakuEnabled, castState.active) {
                if (!castState.active && state.screen == Screen.PLAYER && session?.danmakuEnabled == true) model.loadDanmaku() else model.suspendDanmaku()
            }
            LaunchedEffect(state.error, session) {
                if (state.error != null && session != null && state.playbackSnapshot?.playWhenReady == true && session.error == null) session.resume()
            }
            var livePreviewCount by remember { mutableIntStateOf(0) }
            var lastLivePreview by remember { mutableStateOf(state.livePlayback) }
            SideEffect { if (state.livePlayback != null) lastLivePreview = state.livePlayback }
            val liveInput = state.livePlayback.takeIf { state.screen == Screen.LIVE_PLAYER || (state.screen == Screen.LIVE && !wide) }
                ?: lastLivePreview.takeIf { livePreviewCount > 0 }
            val liveSession = rememberPlaybackSession(liveInput,
                0, false, { _, _ -> }, { _, _, _ -> }, restartToken = state.liveAttemptId,
                onLiveFailure = model::onLivePlaybackFailure, suspendForCast = castState.active, onLiveReady = model::onLivePlaybackReady)
            LaunchedEffect(liveSession, liveSession?.rendering, state.liveAttemptId) {
                if (liveSession?.rendering == true) {
                    kotlinx.coroutines.delay(30_000)
                    if (liveSession.rendering && liveSession.error == null && liveSession.liveFailure == null)
                        model.onLiveStable(liveSession.info, state.liveAttemptId)
                }
            }
            val fullscreen = state.screen in listOf(Screen.PLAYER, Screen.LIVE_PLAYER)
            if (activity != null && fullscreen && !remoteVisible) {
                val orientation = if (state.screen == Screen.LIVE_PLAYER) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else session?.videoAspectRatio?.let { videoFullscreenOrientation(it) }
                DisposableEffect(activity) {
                    val previous = activity.requestedOrientation
                    onDispose { activity.requestedOrientation = previous }
                }
                LaunchedEffect(activity, orientation) { if (orientation != null) activity.requestedOrientation = orientation }
            }
            val currentSession = session ?: liveSession
            CastPlaybackBinding(state, model, casting, castState, currentSession)
            var castVolumeBeforeMute by remember(castState.device?.id) { mutableIntStateOf(castState.volume?.takeIf { it > 0 } ?: 50) }
            LaunchedEffect(castState.volume) { castState.volume?.takeIf { it > 0 }?.let { castVolumeBeforeMute = it } }
            val castControls = CastControls(enabled = !isTv, state = castState, open = { requested ->
                if (!isTv) {
                    castTargetId = (requested ?: currentSession)?.info?.movie?.id
                    castOpenedActive = castState.active; castPicker = true; casting.clearError()
                }
            }, toggle = casting::toggle, seek = casting::seek, stop = casting::stop, volume = casting::setVolume,
                mute = {
                    casting.state.value.volume?.let { current ->
                        if (current == 0) casting.setVolume(castVolumeBeforeMute)
                        else { castVolumeBeforeMute = current; casting.setVolume(0) }
                    }
                })
            LaunchedEffect(castState.active, castState.connecting) {
                if (castPicker && !castState.connecting && ((castState.active && !castOpenedActive) || (!castState.active && castOpenedActive))) castPicker = false
            }
            var castHint by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(castState.error) {
                castHint = castState.error?.takeIf { !castPicker && !castState.active }
            }
            val snapshots = remember { mutableMapOf<String, AppState>() }
            // The host insets and the retained home page must always use the same renderer.
            val recent = remember(state.server, state.settingsRevision) { RecentPosters() }
            CompositionLocalProvider(LocalRecentPosters provides recent, LocalCastControls provides castControls, LocalCompactHome provides useCompactTvRenderer()) {
            val renderPage: @Composable (PageTarget) -> Unit = render@{ page ->
                DisposableEffect(page.key) { onDispose { snapshots.remove(page.key) } }
                val active = page.key == route
                if (active) SideEffect { snapshots[page.key] = state }
                // A disposed page must never register the incoming page's saveable key.
                // Keep the incoming frame stable. A fast response must not measure the full
                // synopsis, episode grid and stream selector halfway through the slide.
                val firstFrame = remember(page.key) { state.takeIf { enteringDetail && page.screen == Screen.DETAIL } }
                val snapshot = when {
                    !active -> snapshots[page.key] ?: return@render
                    enteringDetail && firstFrame != null -> firstFrame
                    else -> state
                }
                Box(Modifier.fillMaxSize()
                    .then(when {
                        snapshot.screen in listOf(Screen.PLAYER, Screen.LIVE_PLAYER) -> Modifier.background(Color.Black)
                        wide && root && LocalCompactHome.current -> {
                            // Keep one backdrop attached when swapping full-screen AndroidViews.
                            // The home deck draws its own background under scrolled shelves.
                            val visible = rememberUpdatedState(snapshot.screen != Screen.HOME || !compactHome(snapshot, wide))
                            remember { Modifier.brandBackdrop(true, false) { visible.value } }
                        }
                        else -> Modifier.brandBackdrop(wide, false)
                    })
                    .then(if (!wide && isPrimaryPage(snapshot.screen, false))
                        Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    else Modifier.pageInsets(WindowLayout.immersive(wide, snapshot.screen, false) || snapshot.screen == Screen.STARTUP))
                    .then(if (!wide && snapshot.screen == Screen.SEARCH) Modifier.imePadding() else Modifier)
                    .testTag("page-${page.key}")) {
                    PageScaffold(snapshot, model, first, wide, holder, if (active) session else null,
                        liveSession, remote, active, { !startupHeroFocused }, { startupHeroFocused = true },
                        { visible -> livePreviewCount = (livePreviewCount + if (visible) 1 else -1).coerceAtLeast(0) }) { activity?.finish() }
                }
            }
            if (login != null) key(login) {
                // Keep the form's coroutine alive while authentication switches SETUP to STARTUP.
                LaunchedEffect(login) { if (model.accountPanel.value == null) model.showAccount(login) }
                AccountPage(state, model, login)
            }
            else androidx.compose.animation.AnimatedVisibility(!remoteVisible, enter = if (pageAnimations) fadeIn(tween(210)) else EnterTransition.None,
                exit = if (pageAnimations) fadeOut(tween(170)) else ExitTransition.None) {
                Box(Modifier.fillMaxSize()) {
                if (!pageAnimations) key(target.key) { renderPage(target) }
                else navigation.AnimatedContent( Modifier.fillMaxSize().clipToBounds(), contentKey = { it.key }, transitionSpec = {
                    val video = initialState.screen in listOf(Screen.PLAYER, Screen.LIVE_PLAYER) || targetState.screen in listOf(Screen.PLAYER, Screen.LIVE_PLAYER)
                    val startup = initialState.screen == Screen.STARTUP || targetState.screen == Screen.STARTUP
                    when {
                        !pageAnimations || video || startup -> (EnterTransition.None togetherWith ExitTransition.None).using(null)
                        targetState.backId > initialState.backId || targetState.key == "primary" ->
                            (EnterTransition.None togetherWith slideOutHorizontally(tween(280, easing = FastOutSlowInEasing)) { it }).apply { targetContentZIndex = -1f }.using(null)
                        targetState.screen == Screen.DETAIL -> (slideInHorizontally(tween(260, easing = androidx.compose.animation.core.LinearOutSlowInEasing)) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished)
                            .apply { targetContentZIndex = 1f }.using(null)
                        else -> (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { it } togetherWith ExitTransition.KeepUntilTransitionsFinished)
                            .apply { targetContentZIndex = 1f }.using(null)
                    }
                }) { page ->
                    renderPage(page)
                }
                if (!isTv && castState.active && currentSession == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                    CastFloatingButton(Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)).padding(end = 16.dp, bottom = if (wide) 16.dp else 72.dp)) { castControls.open(null) }
                }
                }
            }
            val announcement = state.announcement
            var dismissedNotice by remember(state.server, announcement) { mutableStateOf(false) }
            if (accountPanel == null && state.screen == Screen.HOME && announcement != null && !dismissedNotice && !castPicker && !castRemotePage) {
                // Keep the dialog mounted until its exit animation completes.
                SiteNoticeDialog(announcement, { dismissedNotice = true }) { model.acknowledgeAnnouncement(announcement) }
            }
            val canNotify = accountPanel == null && !castPicker && !castRemotePage &&
                state.screen in setOf(Screen.HOME, Screen.MINE, Screen.LIBRARY, Screen.LIVE) &&
                (state.screen != Screen.HOME || announcement == null || dismissedNotice)
            castHint?.let { message ->
                key(message) { FeedbackPill(message, "info", duration = 3000L) { castHint = null } }
            }
            UpdateDialog(updater, allowDialog = canNotify)
            val castLiveModel: LiveSourceViewModel = liveSourceModel()
            BindLiveChannels(model, state, castLiveModel)
            androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
                model.flushPlayback()
            }
            val castChannels = if (castPicker || castRemotePage) castLiveModel.state.collectAsStateWithLifecycle().value.channels else emptyList()
            val castScope = rememberCoroutineScope()
            val selectCastChannel: (com.watchtv.data.LiveChannel) -> Unit = { channel ->
                val next = channel.playInfo()
                when (state.screen) {
                    Screen.LIVE -> model.previewLive(next)
                    Screen.LIVE_PLAYER -> model.playLive(next)
                    else -> casting.replaceMedia(com.watchtv.data.cast.CastMedia(next, 0, 0, true, state.server))
                }
            }
            val selectCastEpisode: (Int) -> Unit = { index ->
                castState.media?.let { media ->
                    val info = media.info
                    if (currentSession != null && samePlayback(currentSession.info, info)) {
                        model.play(info.lineId, index, true, currentSession.selectionSnapshot(info.lineId, index))
                    } else castScope.launch {
                        try {
                            val next = model.resolveCastEpisode(info, index)
                            if (samePlayback(casting.state.value.media?.info, info)) casting.replaceMedia(media.copy(info = next, positionMs = 0, durationMs = 0, playWhenReady = true))
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (_: Exception) { casting.showError("该剧集暂时无法投屏") }
                    }
                }
            }
            val selectCastLine: (String) -> Unit = { line ->
                castState.media?.info?.let { info ->
                    if (info.isLive && state.livePlayback?.movie?.id == info.movie.id) model.selectLiveLine(line)
                    else if (!info.isLive && state.detail?.movie?.id == info.movie.id) {
                        val index = info.lines.firstOrNull { it.id == line }?.episodes?.lastIndex ?: -1
                        if (index >= 0) model.play(line, info.episode.coerceAtMost(index), true,
                            currentSession?.selectionSnapshot(line, info.episode.coerceAtMost(index)))
                    }
                }
            }
            val stepCastChannel: (Int) -> Unit = { direction ->
                val channels = castLiveModel.state.value.channels
                val current = channels.indexOfFirst { "live:" + it.id == castState.media?.info?.movie?.id }
                if (current >= 0 && channels.size > 1) {
                    selectCastChannel(channels[(current + direction + channels.size) % channels.size])
                }
            }
            LaunchedEffect(castState.active) { if (!castState.active) castRemotePage = false }
            androidx.compose.animation.AnimatedVisibility(remoteVisible,
                enter = if (pageAnimations) slideInHorizontally(tween(SurfaceEnterMs)) { it / 6 } + fadeIn(tween(210)) else EnterTransition.None,
                exit = if (pageAnimations) slideOutHorizontally(tween(SurfaceExitMs)) { it / 6 } + fadeOut(tween(170)) else ExitTransition.None) {
                CastRemotePage(castControls, {
                    castRemotePage = false
                    castScope.launch {
                        if (pageAnimations) kotlinx.coroutines.delay(210)
                        if (casting.state.value.active && !casting.state.value.stopping) { castOpenedActive = true; castPicker = true }
                    }
                }, selectCastLine, stepCastChannel, castChannels, selectCastChannel, selectCastEpisode)
            }
            if (castPicker) CastDeviceDialog(castState, casting::scan, casting::cancelScan, select = { device ->
                val selected = currentSession?.takeIf { it.info.movie.id == castTargetId }
                if (selected == null) casting.showError("当前影片已变化，请回到播放器重新投屏")
                else {
                    val snapshot = selected.snapshot()
                    casting.startCast(device, com.watchtv.data.cast.CastMedia(selected.info, snapshot.positionMs, selected.duration, snapshot.playWhenReady, state.server))
                }
            }, cancelConnection = casting::cancelConnection, controls = castControls, dismiss = { castPicker = false },
                onExpand = { castPicker = false; castRemotePage = true }, onLine = selectCastLine, onStep = stepCastChannel,
                channels = castChannels, onChannel = selectCastChannel, onEpisode = selectCastEpisode)
            }
        }
    }
}

@Composable
internal fun LiveExitDialog(cancel: () -> Unit, home: () -> Unit, desktop: () -> Unit) {
    StudioExitDialog(onDismiss = cancel, onExit = desktop, onHome = home)
}

private class TvPageFocus {
    val group = FocusRequester()
    val card = FocusRequester()
    val entry = FocusRequester()
    var shelfEntered = false
}

// A retained tab stays composed when it loses focus. Keep the same remember
// and effect slots for both active and inactive visits, including shelf entry.
@Composable
private fun RetainedTvPage(
    page: String, snapshot: AppState, active: Boolean, pageActive: Boolean,
    preferred: FocusRequester?, firstRow: Map<String, android.graphics.drawable.Drawable>,
    renderContent: @Composable (AppState, Boolean) -> Unit
) {
    val focus = remember { TvPageFocus() }
    val lastCard = when (page) {
        "HOME", "LIBRARY", "HISTORY" -> focus.card
        else -> null
    }
    val entryFocus = when (page) {
        "HOME" -> preferred
        "SEARCH", "HISTORY" -> focus.entry
        else -> null
    }
    val rail = LocalMenuFocus.current
    val fromShelf = page == "LIBRARY" && active && pageActive && !snapshot.restoringNavigation &&
        snapshot.libraryShelfEntry == snapshot.pageEntries["LIBRARY"]
    val ready = fromShelf && snapshot.page.movies.isNotEmpty()
    val loading = fromShelf && snapshot.busy
    LaunchedEffect(fromShelf, ready, loading) {
        if (!fromShelf || focus.shelfEntered) return@LaunchedEffect
        withFrameNanos { }
        if (ready && runCatching { focus.card.requestFocus() }.getOrDefault(false)) {
            focus.shelfEntered = true
        } else {
            if (!runCatching { focus.group.requestFocus() }.getOrDefault(false)) rail?.invoke()
            focus.shelfEntered = !loading
        }
    }
    CompositionLocalProvider(LocalPageActive provides active, LocalPreferredContentFocus provides entryFocus,
        LocalFirstRow provides firstRow, LocalTvCardReturnFocus provides lastCard) {
        Box(Modifier.fillMaxSize().then(if (active) Modifier else Modifier.clearAndSetSemantics {})
            .focusRequester(focus.group).focusProperties {
                this.onExit = { if (active) focus.group.saveFocusedChild() }
                onEnter = {
                    if (!active ||
                        (lastCard != null && runCatching { lastCard.requestFocus() }.getOrDefault(false)) ||
                        focus.group.restoreFocusedChild() ||
                        (entryFocus != null && runCatching { entryFocus.requestFocus() }.getOrDefault(false))) {
                        cancelFocusChange()
                    }
                }
            }.focusGroup()) {
            Box(Modifier.fillMaxSize().tvPagePadding(snapshot.screen, LocalStudioScale.current)) {
                renderContent(snapshot, active)
            }
        }
    }
}

@Composable
private fun PageScaffold(state: AppState, model: AppViewModel, first: FocusRequester, wide: Boolean,
    holder: androidx.compose.runtime.saveable.SaveableStateHolder, session: PlaybackSession?, liveSession: PlaybackSession?,
    remote: Boolean, pageActive: Boolean, requestStartupHero: () -> Boolean, onStartupHero: () -> Unit, onLivePreview: (Boolean) -> Unit, onExit: () -> Unit) {
    val pageAnimations = LocalPageAnimations.current
    val route = com.watchtv.pageKey(state.screen)
    val root = isPrimaryPage(state.screen, wide)
    val snapshots = remember { mutableMapOf<String, AppState>() }
    if (root && pageAnimations) SideEffect { snapshots[route] = state }
    // A fresh library visit resets its filters, but the TV home deck owns its
    // decoded posters across visits and resets its own scroll on entry.
    val retainHome = wide && remote && LocalCompactHome.current
    fun entryFor(page: AppState, key: String) =
        if (retainHome && key == "HOME") 0 else page.pageEntries[key] ?: 0
    val renderContent: @Composable (AppState, Boolean) -> Unit = { page, active ->
        val key = com.watchtv.pageKey(page.screen)
        val entry = entryFor(page, key)
        if (entry > 0 && active && pageActive) SideEffect { holder.removeState("${key}:${entry - 1}") }
        CompositionLocalProvider(LocalPageTopRequest provides (page.pageTopRequests[key] ?: 0)) {
            holder.SaveableStateProvider("${key}:${entry}") {
                val lastFocus = androidx.compose.runtime.saveable.rememberSaveable(key = "page-focus") { mutableStateOf<String?>(null) }
                val restoring = remember { mutableStateOf(page.restoringNavigation) }
                LaunchedEffect(page.backNavigationId) { restoring.value = page.restoringNavigation }
                CompositionLocalProvider(LocalPageFocusMemory provides PageFocusMemory(lastFocus, restoring), LocalPageActive provides (active && pageActive)) {
                    val topInset = if (root && !wide && page.screen != Screen.HOME)
                        Modifier.windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)) else Modifier
                    Box(Modifier.fillMaxSize().then(topInset)) {
                        AppContent(page, model, first, wide, if (active) session else null, liveSession.takeIf { page.livePlayback != null }, active && pageActive, onLivePreview)
                    }
                }
            }
        }
    }
    val content: @Composable () -> Unit = {
        if (root && pageAnimations) AnimatedContent(route, Modifier.fillMaxSize(), transitionSpec = {
            val tabs = listOf("HOME", "LIBRARY", "LIVE", "MINE")
            val direction = if (tabs.indexOf(targetState) > tabs.indexOf(initialState)) 1 else -1
            val ease = androidx.compose.animation.core.LinearOutSlowInEasing
            val enter = slideInHorizontally(tween(SurfaceEnterMs, easing = ease)) { direction * it / 12 } +
                fadeIn(tween(220, easing = ease))
            val exit = slideOutHorizontally(tween(SurfaceEnterMs, easing = ease)) { -direction * it / 18 } +
                fadeOut(tween(200, easing = FastOutSlowInEasing))
            (enter togetherWith exit).using(null)
        }, label = "primaryContent") { page ->
            DisposableEffect(page) { onDispose { snapshots.remove(page) } }
            // Keep the outgoing list in the same composition slot until its exit completes.
            val active = page == route
            val snapshot = if (active) state else snapshots[page]
            if (snapshot != null) renderContent(snapshot, active)
        }
        else if (root && wide && remote) {
            val retained = remember(state.server, state.settingsRevision) { linkedMapOf<String, AppState>() }
            val measured = remember(state.server, state.settingsRevision) { mutableSetOf<String>() }
            var preparedLibrary by remember(state.server, state.settingsRevision) { mutableStateOf<AppState?>(null) }
            val prewarmLibrary = !LocalCompactHome.current
            val firstRow = remember(state.server, state.settingsRevision) {
                mutableMapOf<String, android.graphics.drawable.Drawable>()
            }
            val posterContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
            LaunchedEffect(route, state.server, state.page.movies, state.busy, prewarmLibrary) {
                if (!prewarmLibrary && route == "HOME" && !state.busy && state.page.movies.isNotEmpty()) {
                    kotlinx.coroutines.delay(500)
                    val repo = com.watchtv.data.PosterRepository
                    val movies = state.page.movies.take(10)
                    firstRow.clear()
                    for ((index, movie) in movies.withIndex()) {
                        val url = usablePosterUrl(movie.picture).ifBlank { usablePosterUrl(movie.backdrop) }
                        if (url.isBlank()) continue
                        val result = repo.get(posterContext).execute(
                            repo.request(posterContext, url, com.watchtv.data.PosterSize.CARD))
                        if (index < 5 && result is coil.request.SuccessResult) firstRow[url] = result.drawable
                    }
                }
            }
            LaunchedEffect(prewarmLibrary, route, state.category, state.page.movies, state.busy) {
                if (prewarmLibrary && route == "HOME" && "LIBRARY" !in retained && !state.busy && state.category.isNotBlank() && state.page.movies.isNotEmpty()) {
                    withFrameNanos { }
                    kotlinx.coroutines.suspendCancellableCoroutine<Unit> { continuation ->
                        val queue = android.os.Looper.myQueue()
                        val idle = android.os.MessageQueue.IdleHandler {
                            if (continuation.isActive) continuation.resume(Unit) { _, _, _ -> }
                            false
                        }
                        queue.addIdleHandler(idle)
                        continuation.invokeOnCancellation { queue.removeIdleHandler(idle) }
                    }
                    preparedLibrary = state.copy(screen = Screen.LIBRARY, pageEntries = state.nextPageEntries(Screen.LIBRARY))
                }
            }
            if (state.screen != Screen.MINE) retained[route] = state
            preparedLibrary?.let { if ("LIBRARY" !in retained) retained["LIBRARY"] = it }
            val pages = retained.keys.toList().let { if (route in it) it else it + route }
            val activeIndex = pages.indexOf(route)
            val preferred = LocalPreferredContentFocus.current
            Layout(content = {
                pages.forEach { page ->
                    val active = page == route
                    val snapshot = if (active) state else retained.getValue(page)
                    key(page, entryFor(snapshot, page)) {
                        RetainedTvPage(page, snapshot, active, pageActive, preferred, firstRow, renderContent)
                    }
                }
            }) { measurables, constraints ->
                val current = measurables[activeIndex].measure(constraints)
                measured.add(route)
                measurables.forEachIndexed { index, measurable ->
                    if (index != activeIndex && pages[index] !in measured) {
                        measurable.measure(constraints)
                        measured.add(pages[index])
                    }
                }
                layout(current.width, current.height) { current.placeRelative(0, 0) }
            }
        } else key(route) { renderContent(state, true) }
    }
    when {
        root && wide -> TvShell(state, model::navigate, onExit, remoteControls = remote,
            restoresPageFocus = remote, requestStartupHero = requestStartupHero, onStartupHero = onStartupHero, content = content)
        root -> MobileShell(state.screen, model::navigate, { model.navigate(Screen.SEARCH) }, content)
        else -> Column(Modifier.fillMaxSize()) {
            if (wide && state.screen !in listOf(Screen.PLAYER, Screen.LIVE_PLAYER, Screen.STARTUP, Screen.DETAIL, Screen.SEARCH, Screen.SETUP, Screen.LIVE_SOURCES)) {
                TvTopBar(state, model::back,
                    secondaryTitle(state.screen), first)
            } else if (!wide && state.screen !in listOf(Screen.PLAYER, Screen.LIVE_PLAYER, Screen.STARTUP, Screen.DETAIL, Screen.SEARCH, Screen.HISTORY, Screen.SETUP, Screen.LIVE_SOURCES)) {
                SecondaryPageHeader(secondaryTitle(state.screen), model::back, first)
            }
            val focusContent = LocalTvMode.current && state.screen in listOf(Screen.PROFILE, Screen.PASSWORD, Screen.DEVICES, Screen.SETTINGS, Screen.SYNC, Screen.HISTORY)
            Box(Modifier.weight(1f).then(if (focusContent) Modifier.focusRequester(first).focusGroup() else Modifier)) { content() }
        }
    }
}

@Composable
internal fun BindLiveChannels(model: AppViewModel, state: AppState, live: LiveSourceViewModel) {
    val site by model.siteChannels.collectAsStateWithLifecycle()
    val starting = state.screen == Screen.LIVE_PLAYER && state.livePlayback == null
    LaunchedEffect(site, starting, live) {
        if (starting) model.finishLiveStartup(site, live.startupChannels(site))
        else live.bindSite(site)
    }
}

@Composable
private fun AppContent(state: AppState, model: AppViewModel, first: FocusRequester, wide: Boolean, session: PlaybackSession?, liveSession: PlaybackSession?, active: Boolean, onLivePreview: (Boolean) -> Unit) {
    if (state.screen == Screen.STARTUP) {
        StartupScreen(state.error, model::retry, { model.navigate(Screen.SETUP) })
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (state.error != null && state.screen !in listOf(Screen.PLAYER, Screen.SETUP, Screen.LIVE_SOURCES) && (state.screen != Screen.DETAIL || state.detail?.url.isNullOrBlank())) {
            StatusPanel("暂时无法完成操作", state.error, "重试", model::retry)
        }
        Box(Modifier.weight(1f).fillMaxWidth().then(if (state.screen == Screen.SETTINGS) Modifier.padding(horizontal = 16.dp) else Modifier)) {
            when (state.screen) {
                Screen.STARTUP -> Unit
                Screen.SETUP -> LoginLanding(state, model, first, active)
                Screen.SYNC -> ScanTv(state, active, model, model::back)
                Screen.HOME -> HomeScreen(state, model, wide)
                Screen.SEARCH -> StudioSearchContent(state, model::search, model::openMovie, model::playMovie, model::back, model::clearSearches, model::nextPage, model::previewSearch)
                Screen.LIBRARY -> StudioLibraryContent(state, { model.category(it) }, { key, value ->
                    val remaining = state.filters.filterKeys { !it.equals(key, true) }
                    model.category(state.category, if (value.isBlank()) remaining else remaining + (key to value))
                }, model::openMovie, model::nextPage, model::retryLibrary)
                Screen.MINE -> {
                    val tv = LocalTvMode.current
                    StudioProfileContent(state, model::openMovie, { model.navigate(Screen.SETTINGS) },
                        model::openScanner, { movie ->
                            val current = model.state.value
                            if (current.server == state.server && current.viewer?.id == state.viewer?.id) model.removeFavoriteMovie(movie)
                        }, model::navigate, model::refreshAccount, model.boundOrigin, { model.signOut() }) {
                        if (tv && model.boundOrigin == null) model.navigate(Screen.SETUP) else model.showAccount()
                    }
                }
                Screen.PROFILE, Screen.PASSWORD, Screen.DEVICES -> AccountPage(state, model)
                Screen.HISTORY -> StudioHistoryContent(state, model::openMovie, model::clearHistory, { id ->
                    val current = model.state.value
                    if (current.server == state.server && current.viewer?.id == state.viewer?.id) model.removeHistory(id)
                },
                    onBack = model::back, backFocus = first, onRetryDeletion = model::retryHistoryDeletion)
                Screen.LIVE -> LiveScreen(model::playLive, { model.navigate(Screen.LIVE_SOURCES) }, model::previewLive,
                    if (liveSession != null) ({
                        val visible by rememberUpdatedState(onLivePreview)
                        DisposableEffect(Unit) { visible(true); onDispose { visible(false) } }
                        PlayerScreen(liveSession.info, 0, false, model::selectLiveLine, { _, _ -> }, model::back,
                            session = liveSession, embedded = true, onFullscreen = { model.playLive(liveSession.info) })
                    }) else null,
                    selectedChannelId = state.livePlayback?.takeIf {
                        !wide || (liveSession?.playing == true && !liveSession.buffering && liveSession.error == null)
                    }?.movie?.id?.removePrefix("live:"))
                Screen.LIVE_SOURCES -> LaunchedEffect(Unit) { model.back() }
                Screen.LIVE_PLAYER -> {
                    val direct = LocalTvMode.current && state.startInLive
                    val activity = LocalActivity.current
                    var choosingExit by remember { mutableStateOf(false) }
                    val leave: () -> Unit = { if (direct) choosingExit = true else model.back() }
                    BackHandler(enabled = direct) { leave() }
                    if (choosingExit) LiveExitDialog({ choosingExit = false }, { model.navigate(Screen.HOME) },
                        { activity?.finishAndRemoveTask() })
                    if (state.livePlayback == null || liveSession == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        PlaybackLoading(liveSession?.traffic, Modifier)
                        CircularBackButton(leave, Modifier.align(Alignment.TopStart).padding(18.dp))
                    }
                } else {
                    val info = state.livePlayback
                    val liveModel: LiveSourceViewModel = liveSourceModel()
                    val liveState by liveModel.state.collectAsStateWithLifecycle()
                    LiveGuideScope(liveState, liveModel) {
                        PlayerScreen(info, 0, false, model::selectLiveLine, { _, _ -> }, leave, session = liveSession, liveChannels = liveState.channels, directLive = direct,
                            onChannel = { model.playLive(it.playInfo()) })
                    }
                }
                }
                Screen.SETTINGS -> SettingsScreen(state, model)
                Screen.DETAIL -> if (state.busy && state.detail == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ActivitySpinner(color = Mint) }
                } else StudioDetailContent(state, model::back, model::startDetailPlayback, model::toggleFavorite,
                    { line, episode, start -> model.play(line, episode, start, session?.selectionSnapshot(line, episode)) }, { model.enterFullscreen(startPlayback = wide) },
                    if (session != null) ({ PlayerScreen(session.info, state.resumeMs, state.autoNext,
                        { line, episode -> model.play(line, episode, true, session.selectionSnapshot(line, episode)) }, { position, duration -> model.saveProgress(session.info, position, duration) },
                        model::back, session = session, embedded = true, embeddedBack = if (wide) null else model::back, onFullscreen = { model.enterFullscreen(startPlayback = wide) },
                        switching = state.busy, switchError = state.error, onSwitchRetry = model::retry, lineProbes = state.lineProbes, probingLines = state.probingLines, lineProbeEpisodes = state.lineProbeEpisodes) }) else null)
                Screen.PLAYER -> {
                    val info = state.detail
                    if (info == null) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                            if (state.busy) {
                                PlaybackLoading(session?.traffic, Modifier.align(Alignment.CenterHorizontally))
                                Text("正在切换播放", Modifier.align(Alignment.CenterHorizontally).padding(12.dp), color = Muted)
                            } else PlaybackError(state.screen == Screen.LIVE_PLAYER, state.error.orEmpty(), model::retry,
                                Modifier.align(Alignment.CenterHorizontally))
                            CircularBackButton(model::back, Modifier.align(Alignment.CenterHorizontally))
                        }
                    } else if (session != null) key(info.movie.id, info.lineId, info.episode, info.url) {
                        PlayerScreen(info, state.resumeMs, state.autoNext,
                            onSelect = { line, episode -> model.play(line, episode, startPlayback = line != info.lineId, snapshot = session?.selectionSnapshot(line, episode)) },
                            onProgress = { position, duration -> model.saveProgress(info, position, duration) }, onBack = model::back, session = session,
                            comments = state.danmaku.takeIf { state.danmakuMedia == info }.orEmpty(), danmakuStatus = state.danmakuStatus,
                            switching = state.busy, switchError = state.error, onSwitchRetry = model::retry,                             lineProbes = state.lineProbes, probingLines = state.probingLines, lineProbeEpisodes = state.lineProbeEpisodes)
                    }
                }
            }
        }
    }
}

private fun secondaryTitle(screen: Screen) = when (screen) {
    Screen.PROFILE -> "编辑资料"
    Screen.PASSWORD -> "修改密码"
    Screen.DEVICES -> "登录设备"
    Screen.HISTORY -> "观看历史"
    Screen.SYNC -> "扫码登录电视"
    else -> "应用设置"
}
