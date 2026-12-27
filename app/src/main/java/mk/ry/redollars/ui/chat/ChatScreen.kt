package mk.ry.redollars.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import mk.ry.redollars.ui.render.LocalSpoilerReset
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import mk.ry.redollars.ChatViewModel
import mk.ry.redollars.data.DisplayPrefs
import mk.ry.redollars.net.MessageDto
import mk.ry.redollars.net.WsUser
import mk.ry.redollars.listen.ListenYoutubePolicy
import mk.ry.redollars.ui.listen.ListenMiniBar
import mk.ry.redollars.ui.listen.ListenSheet
import mk.ry.redollars.ui.listen.ListenYoutubeAudioHost
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    vm: ChatViewModel,
    displayPrefs: DisplayPrefs,
    onSend: (String) -> Unit,
    onOpenLogin: () -> Unit,
) {
    val connected by vm.connected.collectAsState()
    val onlineCount by vm.onlineCount.collectAsState()
    val messages by vm.messages.collectAsState()
    val typingUsers by vm.typingUsers.collectAsState()
    val notifications by vm.notifications.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val onlineUsers by vm.onlineUsers.collectAsState()
    var showDebug by rememberSaveable { mutableStateOf(false) }
    var showNotifications by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var showGallery by rememberSaveable { mutableStateOf(false) }
    var showBlockManager by rememberSaveable { mutableStateOf(false) }
    var showListenSettings by rememberSaveable { mutableStateOf(false) }
    var showDisplaySettings by rememberSaveable { mutableStateOf(false) }
    var showListen by rememberSaveable { mutableStateOf(false) }
    val listenState by vm.listenState.collectAsState()
    LaunchedEffect(showListen) {
        vm.setListenSheetOpen(showListen)
    }

    val glass = rememberChatGlass(displayPrefs.liquidGlass, displayPrefs.showListenMiniBar && listenState.current != null)
    var headerHeight by remember { mutableIntStateOf(0) }
    Scaffold(
        topBar = {
            // The listen-together mini bar lives in the top bar so it stays put
            // when the IME, attach menu, or smiley panel changes the bottom bar
            // height. Putting it in bottomBar with ChatComposer made the bar
            // taller than the screen (mini bar + composer + 240.dp panel +
            // imePadding) and Scaffold's content padding then measured with
            // negative maxHeight.
            Column(Modifier.fillMaxWidth().onSizeChanged { headerHeight = it.height }) {
                ChatTopBar(
                    connected = connected,
                    onlineCount = onlineCount,
                    notificationCount = notifications.size,
                    debugOn = showDebug,
                    onToggleDebug = { showDebug = !showDebug },
                    onSearch = { showSearch = true },
                    onGallery = { showGallery = true },
                    onListen = { showListen = true },
                    onBlockManager = { showBlockManager = true },
                    onListenSettings = { showListenSettings = true },
                    onDisplaySettings = { showDisplaySettings = true },
                    onNotifications = { showNotifications = true },
                    backendAuthExpired = vm.backendAuthExpired,
                    onReconnect = vm::reconnect,
                    // Logged in: open the account sheet (status + logout). Logged out: the
                    // login WebView, as before.
                    onAccount = { if (vm.session != null) vm.showAccount = true else onOpenLogin() },
                )
                if (mk.ry.redollars.auth.LoginAuthPolicy.showResumeBanner(
                        loggedIn = vm.session != null,
                        authReady = vm.authReady,
                        stage = vm.authStage,
                        loginVisible = vm.showLogin,
                    )
                ) {
                    mk.ry.redollars.ui.AuthResumeBanner(onResume = vm::resumeAuth, deferred = vm.authDeferred)
                }
                if (displayPrefs.showListenMiniBar &&
                    (listenState.current != null || listenState.listeners.count > 0)
                ) {
                    ListenMiniBar(
                        glass = glass,
                        state = listenState,
                        onToggleListening = vm::toggleListening,
                        onOpen = { showListen = true },
                        onHide = { vm.updateDisplayPrefs { it.copy(showListenMiniBar = false) } },
                    )
                }
                // Audio-only YouTube: the official player lives in an invisible
                // 1 dp sliver in the top bar, so it keeps playing while the bar is
                // hidden and while the listen sheet opens and closes. No picture.
                val youtubeVideoId = listenState.current?.let { ListenYoutubePolicy.videoId(it) }
                val showYoutubeHost = ListenYoutubePolicy.shouldCreatePlayer(
                    settingEnabled = displayPrefs.youtubeVideoPlayback,
                    listening = listenState.listening,
                    isYoutube = listenState.youtubeCurrent,
                    videoId = youtubeVideoId,
                )
                if (showYoutubeHost) {
                    ListenYoutubeAudioHost(
                        controller = vm.youtubePlayer,
                        allowedToCreate = true,
                    )
                }
            }
        },
        bottomBar = {
            ChatComposer(
                glass = glass,
                headerHeight = { headerHeight },
                value = vm.composerValue,
                onValueChange = vm::onComposerChanged,
                enabled = vm.session != null,
                // Diagnostic statuses (post/edit pipeline, internal ids) only surface
                // when the debug panel is enabled.
                status = if (vm.sendStatusIsDebug && !showDebug) null else vm.sendStatus,
                replyTo = vm.replyTo,
                onCancelReply = vm::cancelReply,
                editing = vm.editing != null,
                onCancelEdit = vm::cancelEdit,
                mentionCandidates = vm.mentionCandidates,
                onPickMention = vm::pickMention,
                onInsertSmiley = vm::insertSmiley,
                favorites = favorites,
                onPickSticker = vm::insertSticker,
                onUploadFavorite = vm::uploadFavorite,
                onRemoveFavorite = vm::removeFavorite,
                onAttachImages = vm::attachImages,
                onAttachFile = vm::attachFile,
                recordingVoice = vm.recordingVoice,
                recordSeconds = vm.recordSeconds,
                voiceDraft = vm.voiceDraft,
                onStartVoice = vm::startVoiceRecording,
                onStopVoice = vm::stopVoiceRecording,
                onCancelVoice = vm::cancelVoiceRecording,
                onSend = onSend,
                onLogin = onOpenLogin,
            )
        },
    ) { inner ->
        Column(Modifier.padding(inner).fillMaxSize()) {
            AnimatedVisibility(visible = showDebug) {
                DebugPanel(vm.logs, connected, onlineCount, vm.session)
            }
            if (vm.failedSendCount > 0) {
                androidx.compose.material3.TextButton(onClick = vm::restoreFailedSend) {
                    Text("恢复未发送的消息（${vm.failedSendCount}）")
                }
            }
            if (vm.browsingHistory) {
                androidx.compose.material3.TextButton(onClick = vm::returnToLive) {
                    Text("正在查看历史消息 · 返回最新")
                }
            }
            MessageList(
                glass = glass,
                messages = messages,
                browsingHistory = vm.browsingHistory,
                ownUid = vm.session?.uid,
                canModify = vm.authReady,
                onlineUsers = onlineUsers,
                displayPrefs = displayPrefs,
                onShowProfile = { vm.profileUid = it },
                onMention = { vm.mentionUser(it.uid, it.nickname) },
                loadingOlder = vm.loadingOlder,
                onLoadOlder = vm::loadOlder,
                onSyncNewer = { if (vm.browsingHistory) vm.pendingJumpId?.let(vm::jumpToMessage) else vm.syncNewer() },
                onJumpToMessage = vm::jumpToMessage,
                onReact = vm::toggleReaction,
                onReply = vm::startReply,
                onEdit = vm::startEdit,
                onDelete = vm::deleteMessage,
                onJumpTo = { vm.pendingJumpId = it },
                jumpToId = vm.pendingJumpId,
                onJumpHandled = { vm.pendingJumpId = null },
                typingUsers = typingUsers,
                modifier = Modifier.weight(1f),
            )
        }
    }

    if (showSearch) {
        SearchSheet(
            search = vm::searchMessages,
            onDismiss = { showSearch = false },
            onOpen = { msg ->
                showSearch = false
                vm.pendingJumpId = msg.id
            },
        )
    }
    if (showGallery) {
        GallerySheet(fetch = vm::fetchGallery, onDismiss = { showGallery = false })
    }
    if (showBlockManager) {
        val localBlocked by vm.localBlockedUsers.collectAsState()
        val siteBlocked by vm.siteBlockedUsers.collectAsState()
        val siteUnblocked by vm.siteUnblockedUsers.collectAsState()
        BlockManagerSheet(
            localBlocked = localBlocked,
            siteBlocked = siteBlocked,
            siteUnblocked = siteUnblocked,
            onUnblockLocal = vm::unblockLocal,
            onSetSiteUnblocked = vm::setSiteUnblocked,
            loadProfile = vm::loadProfile,
            onDismiss = { showBlockManager = false },
        )
    }

    if (showListen) {
        ListenSheet(
            state = listenState,
            loggedIn = vm.session != null && vm.authReady,
            onToggleListening = vm::toggleListening,
            onSkip = vm::skipListenTrack,
            onQueueInput = vm::queueListenInputAwait,
            onQueueUpload = vm::queueListenUpload,
            onRemove = vm::removeListenTrack,
            onSchedule = vm::scheduleListenTrack,
            onLoadHistory = vm::loadListenHistory,
            onDismissError = vm::dismissListenMessage,
            onDismiss = { showListen = false },
            youtubeEnabled = displayPrefs.youtubeVideoPlayback,
        )
    }

    if (showListenSettings) {
        ListenSettingsSheet(
            prefs = displayPrefs,
            onChange = vm::updateDisplayPrefs,
            onDismiss = { showListenSettings = false },
        )
    }
    if (showDisplaySettings) {
        DisplaySettingsSheet(
            prefs = displayPrefs,
            onChange = vm::updateDisplayPrefs,
            onDismiss = { showDisplaySettings = false },
        )
    }

    if (vm.showAccount) {
        vm.session?.let { s ->
            AccountSheet(
                session = s,
                authReady = vm.authReady,
                loadProfile = vm::loadProfile,
                onLogout = vm::logout,
                onDismiss = { vm.showAccount = false },
            )
        }
    }

    vm.profileUid?.let { uid ->
        // The profile button toggles the RD (app-local) list only; Bangumi-side
        // blocks are managed in the 屏蔽管理 sheet.
        val localBlocked by vm.localBlockedUsers.collectAsState()
        UserProfileSheet(
            uid = uid,
            online = uid in onlineUsers,
            blocked = uid in localBlocked,
            canBlock = uid != vm.session?.uid,
            onToggleBlock = { vm.toggleBlock(uid) },
            loadProfile = vm::loadProfile,
            onDismiss = { vm.profileUid = null },
        )
    }

    if (showNotifications) {
        NotificationsSheet(
            notifications = notifications,
            onOpen = { item ->
                showNotifications = false
                vm.openNotification(item)
            },
            onMarkAllRead = vm::markAllNotificationsRead,
            onDismiss = { showNotifications = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatTopBar(
    connected: Boolean,
    onlineCount: Int,
    notificationCount: Int,
    debugOn: Boolean,
    onToggleDebug: () -> Unit,
    onSearch: () -> Unit,
    onGallery: () -> Unit,
    onListen: () -> Unit,
    onBlockManager: () -> Unit,
    onListenSettings: () -> Unit,
    onDisplaySettings: () -> Unit,
    onNotifications: () -> Unit,
    backendAuthExpired: Boolean,
    onReconnect: () -> Unit,
    onAccount: () -> Unit,
) {
    TopAppBar(
        title = {
            Column {
                Text(
                    text = "Dollars",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                StatusLine(connected, onlineCount, onReconnect)
                if (backendAuthExpired) {
                    Text(
                        text = "后端授权未验证",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        actions = {
            IconButton(onClick = onSearch) {
                Icon(Icons.Filled.Search, contentDescription = "Search")
            }
            IconButton(onClick = onNotifications) {
                BadgedBox(
                    badge = {
                        if (notificationCount > 0) {
                            Badge { Text(if (notificationCount > 99) "99+" else "$notificationCount") }
                        }
                    },
                ) {
                    Icon(Icons.Filled.Notifications, contentDescription = "Notifications")
                }
            }
            IconButton(onClick = onAccount) {
                Icon(Icons.Filled.AccountCircle, contentDescription = "Account")
            }
            Box {
                var showMenu by remember { mutableStateOf(false) }
                IconButton(onClick = { showMenu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More")
                }
                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("图片墙") },
                        onClick = {
                            showMenu = false
                            onGallery()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("一起听") },
                        onClick = {
                            showMenu = false
                            onListen()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("屏蔽管理") },
                        onClick = {
                            showMenu = false
                            onBlockManager()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("界面设置") },
                        onClick = {
                            showMenu = false
                            onDisplaySettings()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("一起听设置") },
                        onClick = {
                            showMenu = false
                            onListenSettings()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (debugOn) "隐藏调试信息" else "调试信息") },
                        onClick = {
                            showMenu = false
                            onToggleDebug()
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun StatusLine(connected: Boolean, onlineCount: Int, onReconnect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clickable(onClick = onReconnect),
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (connected) Color(0xFF34C759) else Color(0xFFFF9F0A)),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = if (connected) "$onlineCount online" else "点击重连",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun MessageList(
    glass: ChatGlass?,
    messages: List<MessageDto>,
    ownUid: Long?,
    canModify: Boolean,
    onlineUsers: Set<Long>,
    displayPrefs: DisplayPrefs,
    onShowProfile: (Long) -> Unit,
    onMention: (MessageDto) -> Unit,
    loadingOlder: Boolean,
    onLoadOlder: () -> Unit,
    browsingHistory: Boolean,
    onSyncNewer: () -> Unit,
    onJumpToMessage: (Long) -> Unit,
    onReact: (Long, String) -> Unit,
    onReply: (MessageDto) -> Unit,
    onEdit: (MessageDto) -> Unit,
    onDelete: (Long) -> Unit,
    onJumpTo: (Long) -> Unit,
    jumpToId: Long?,
    onJumpHandled: () -> Unit,
    typingUsers: List<WsUser>,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    // Index zero is the live edge. Resizing the viewport now preserves the bottom
    // without forcing a second layout/scroll on every IME animation frame.
    val atBottom by remember { derivedStateOf { !listState.canScrollBackward } }

    // Whether new messages should keep pinning the list to the bottom. We can't read
    // `atBottom` when a message arrives: by then the LazyColumn has already re-laid-out
    // with the new item below the fold, so `atBottom` reads false and the scroll never
    // fires. Instead we latch intent here — only a user-driven scroll away from the
    // bottom releases the pin; an append (which never sets isScrollInProgress) keeps it.
    var stickToBottom by remember { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow { atBottom to listState.isScrollInProgress }
            .collect { (bottom, scrolling) ->
                when {
                    bottom -> stickToBottom = true
                    scrolling -> stickToBottom = false
                }
            }
    }

    var newCount by remember { mutableStateOf(0) }
    var wasBrowsing by remember { mutableStateOf(false) }
    var prevLastId by remember { mutableStateOf(0L) }
    var initialized by remember { mutableStateOf(false) }

    // Track the newest id, not the list size: history prepends grow the list from the
    // top and must neither auto-scroll nor count toward the "new messages" badge.
    LaunchedEffect(messages) {
        val lastId = messages.lastOrNull()?.id ?: return@LaunchedEffect
        when {
            !initialized -> {
                initialized = true
            }
            lastId > prevLastId -> {
                if (jumpToId != null) Unit
                else if (stickToBottom || wasBrowsing && !browsingHistory) listState.animateScrollToItem(0)
                else newCount += messages.count { it.id > prevLastId }
            }
        }
        wasBrowsing = browsingHistory
        prevLastId = lastId
    }

    // Reaching the bottom (manually or via the pill) clears the unread badge.
    LaunchedEffect(atBottom) { if (atBottom) newCount = 0 }

    // Jump to a notification's message when it's in the loaded window. The spinner follows every message.
    LaunchedEffect(jumpToId, messages) {
        val target = jumpToId ?: return@LaunchedEffect
        val index = messages.indexOfFirst { it.id == target }
        val oldestLoaded = messages.firstOrNull()?.id ?: Long.MAX_VALUE
        val newestLoaded = messages.lastOrNull()?.id ?: Long.MIN_VALUE
        when {
            index >= 0 -> {
                listState.animateScrollToItem(chatListIndex(messages.size, index))
                onJumpHandled()
            }
            // Older than the loaded window: page back and re-run when messages change.
            messages.isNotEmpty() && target < oldestLoaded -> {
                val gap = oldestLoaded - target
                if (gap > 1000) onJumpToMessage(target) else onLoadOlder()
            }
            // Newer than the loaded window: catch up then retry (cold-start push)
            messages.isNotEmpty() && target > newestLoaded -> {
                onSyncNewer()
            }
            // Should be in range but missing (e.g. deleted): give up quietly.
            messages.isNotEmpty() -> onJumpHandled()
            // Empty list: keep pending, sync will fill
            else -> {}
        }
    }

    // Nearing the top pages in older history (VM guards re-entrancy/exhaustion).
    LaunchedEffect(listState) {
        snapshotFlow {
            val layout = listState.layoutInfo
            val oldest = layout.visibleItemsInfo.lastOrNull()?.index
            initialized && oldest != null && layout.totalItemsCount - 1 - oldest <= 3
        }
            .filter { it }
            .collect { onLoadOlder() }
    }

    var reset by remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxSize().pointerInput(Unit) {
        // Observe unclaimed taps only. Child click targets consume down, scrolling
        // consumes movement. Don't consume anything in this observer.
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = true)
            if (waitForUpOrCancellation() != null) reset++
        }
    }) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            modifier = Modifier.fillMaxSize().glassSource(glass, listState),
            contentPadding = PaddingValues(top = 6.dp + with(androidx.compose.ui.platform.LocalDensity.current) { (glass?.upperHeight ?: 0).toDp() }, bottom = 6.dp + (glass?.overlap ?: 0.dp)),
        ) {
            items(messages.size, key = { messages[chatListIndex(messages.size, it)].id }) { index ->
                val i = chatListIndex(messages.size, index)
                val m = messages[i]
                val prev = messages.getOrNull(i - 1)
                val next = messages.getOrNull(i + 1)
                Column {
                    if (prev == null || !sameDay(prev.timestamp, m.timestamp)) {
                        DayDivider(m.timestamp)
                    }
                    CompositionLocalProvider(LocalSpoilerReset provides reset) {
                        MessageRow(
                            m = m,
                            isOwn = ownUid != null && m.uid == ownUid,
                            firstInGroup = !groupable(prev, m),
                            lastInGroup = !groupable(m, next),
                            ownUid = ownUid,
                            canModify = canModify,
                            online = m.uid in onlineUsers,
                            prefs = displayPrefs,
                            onShowProfile = onShowProfile,
                            onMention = { onMention(m) },
                            onReact = { emoji -> onReact(m.id, emoji) },
                            onReply = { onReply(m) },
                            onEdit = { onEdit(m) },
                            onDelete = { onDelete(m.id) },
                            onJumpTo = onJumpTo,
                        )
                    }
                }
            }
            if (loadingOlder) {
                item(key = "history-spinner") {
                    Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }

        // Typing indicator floats over the list (FloatingUI.tsx parity): it must never
        // resize the LazyColumn viewport, or its appearance shoves the pinned bottom
        // message up and back down on every keystroke burst.
        AnimatedVisibility(
            visible = typingUsers.isNotEmpty(),
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 6.dp),
        ) {
            TypingIndicator(typingUsers)
        }

        // Telegram-style jump-to-latest button (web #dollars-scroll-bottom-btn): shown
        // whenever the user is away from the live edge, with the unread count badged.
        AnimatedVisibility(
            visible = !atBottom && initialized,
            enter = fadeIn(tween(150)) + scaleIn(initialScale = 0.8f, animationSpec = tween(150)),
            exit = fadeOut(tween(120)) + scaleOut(targetScale = 0.8f, animationSpec = tween(120)),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 12.dp),
        ) {
            ScrollToBottomButton(newCount) {
                scope.launch { listState.animateScrollToItem(0) }
                newCount = 0
            }
        }
    }
}

@Composable
private fun DayDivider(timestampSec: Long) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            shape = RoundedCornerShape(50),
        ) {
            Text(
                text = dayLabel(timestampSec),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun ScrollToBottomButton(unread: Int, onClick: () -> Unit) {
    BadgedBox(
        badge = {
            if (unread > 0) {
                Badge { Text(if (unread > 99) "99+" else "$unread") }
            }
        },
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.primary,
            shape = CircleShape,
            shadowElevation = 4.dp,
            modifier = Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Filled.KeyboardArrowDown,
                    contentDescription = "跳转到最新消息",
                    modifier = Modifier.size(26.dp),
                )
            }
        }
    }
}

/** Consecutive messages from the same author within 300s render as one bubble group. */
private fun groupable(a: MessageDto?, b: MessageDto?): Boolean {
    if (a == null || b == null) return false
    return a.uid == b.uid && (b.timestamp - a.timestamp) in 0..300
}

private fun sameDay(a: Long, b: Long): Boolean {
    val zone = ZoneId.systemDefault()
    return Instant.ofEpochSecond(a).atZone(zone).toLocalDate() ==
        Instant.ofEpochSecond(b).atZone(zone).toLocalDate()
}

private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val DAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd")

/** Mirrors format.ts formatDate(_, 'label'): 今天 / 昨天 / 周X / yyyy-MM-dd. */
private fun dayLabel(timestampSec: Long): String {
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochSecond(timestampSec).atZone(zone).toLocalDate()
    val diff = ChronoUnit.DAYS.between(date, LocalDate.now(zone))
    return when {
        diff == 0L -> "今天"
        diff == 1L -> "昨天"
        diff in 2..6 -> WEEKDAYS[date.dayOfWeek.value - 1]
        else -> date.format(DAY_FMT)
    }
}

/** Symmetric mapping between chronological data and the bottom-anchored list. */
internal fun chatListIndex(size: Int, index: Int): Int = size - 1 - index
