package mk.ry.redollars.ui.listen

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.layout.LocalPinnableContainer
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Headset
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import mk.ry.redollars.ui.common.StableModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import mk.ry.redollars.ui.chat.ChatGlass
import mk.ry.redollars.ui.chat.glassPanel
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mk.ry.redollars.listen.ListenBilibiliPolicy
import mk.ry.redollars.listen.ListenPlaybackPolicy
import mk.ry.redollars.listen.ListenUiState
import mk.ry.redollars.listen.ListenYoutubePolicy
import mk.ry.redollars.net.LISTEN_WHEN_END
import mk.ry.redollars.net.LISTEN_WHEN_NEXT
import mk.ry.redollars.net.LISTEN_WHEN_NOW
import mk.ry.redollars.net.ListenTrackDto
import mk.ry.redollars.net.ListenUserDto
import mk.ry.redollars.net.formatListenClock
import mk.ry.redollars.ui.render.avatarUrl

@Composable
internal fun ListenMiniBar(
    glass: ChatGlass?,
    state: ListenUiState,
    onToggleListening: () -> Unit,
    onOpen: () -> Unit,
    onHide: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val track = state.current ?: return
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.clockLocalAt, state.listening, track.id) {
        while (true) {
            now = System.currentTimeMillis()
            delay(500L)
        }
    }
    val position = state.positionMs(now)
    val progress = ListenPlaybackPolicy.progressFraction(position, track.durationMs)

    Surface(
        modifier = modifier.fillMaxWidth().glassPanel(glass, mini = true).clickable(onClick = onOpen),
        color = if (glass == null) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
        tonalElevation = if (glass == null) 2.dp else 0.dp,
    ) {
        Column {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverArt(track.cover, Modifier.size(44.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = track.title.ifBlank { "一起听" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val subtitle = listOfNotNull(
                        track.artist?.takeIf { it.isNotBlank() },
                        track.sourceLabel(),
                        "${state.listeners.count} 人在听",
                    ).joinToString(" · ")
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FilledTonalIconButton(onClick = onToggleListening) {
                    if (state.listening) {
                        Icon(Icons.Filled.Stop, contentDescription = "停止一起听")
                    } else {
                        Icon(Icons.Filled.PlayArrow, contentDescription = "开始一起听")
                    }
                }
                IconButton(onClick = onHide) {
                    Icon(Icons.Filled.VisibilityOff, contentDescription = "隐藏一起听顶栏")
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(2.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenSheet(
    state: ListenUiState,
    loggedIn: Boolean,
    onToggleListening: () -> Unit,
    onSkip: () -> Unit,
    onQueueInput: suspend (String, Long?) -> Boolean,
    onQueueUpload: suspend (Uri, String?) -> Boolean,
    onRemove: (Long) -> Unit,
    onSchedule: (Long, String) -> Unit,
    onLoadHistory: (reset: Boolean) -> Unit,
    onDismissError: () -> Unit,
    onDismiss: () -> Unit,
    youtubeEnabled: Boolean = false,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var input by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) } // 0 queue, 1 history, 2 listeners
    var measuringVideoId by remember { mutableStateOf<String?>(null) }
    var measuringInput by remember { mutableStateOf<String?>(null) }
    var openedHistory by remember { mutableStateOf(false) }
    LaunchedEffect(tab) {
        if (tab == 1 && !openedHistory) {
            openedHistory = true
            onLoadHistory(true)
        }
    }

    val pickAudio = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            val name = runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor ->
                        if (cursor.moveToFirst()) cursor.getString(0) else null
                    }
            }.getOrNull()
            scope.launch { onQueueUpload(uri, name) }
        }
    }

    // Keep a single expanded anchor and one scroll owner for controls and all tabs.
    StableModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.92f),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 24.dp),
            overscrollEffect = null,
        ) {
            item(key = "controls") {
                // Keep an active duration measurement alive if its row scrolls off screen.
                val container = LocalPinnableContainer.current
                DisposableEffect(container, measuringVideoId) {
                    val handle = if (measuringVideoId != null) container?.pin() else null
                    onDispose { handle?.release() }
                }
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(state.clockLocalAt, state.current?.id) {
                    while (true) {
                        now = System.currentTimeMillis()
                        delay(500L)
                    }
                }
                val track = state.current
                val position = state.positionMs(now)
                Column(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Headset, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "一起听",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${state.listeners.count} 人在听",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    if (track == null) {
                        Text(
                            text = "当前没有正在播放的曲目",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CoverArt(track.cover, Modifier.size(72.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (!track.artist.isNullOrBlank()) {
                                    Text(track.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    text = track.sourceLabel(),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                val added = track.addedByLabel()
                                if (added != null) {
                                    Text(added, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val prioritized = track.prioritizedByLabel()
                                if (prioritized != null) {
                                    Text(prioritized, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                val durationText = track.durationMs?.let { "${formatListenClock(position)} / ${formatListenClock(it)}" }
                                    ?: formatListenClock(position)
                                Text(durationText, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (track.durationMs != null && track.durationMs > 0L) {
                            LinearProgressIndicator(
                                progress = { ListenPlaybackPolicy.progressFraction(position, track.durationMs) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (track.isYoutube) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = when {
                                    !youtubeEnabled ->
                                        "未打开「YouTube 播放」时，YouTube 曲目不会在 App 内出声。可在一起听设置中打开该开关，或点下面的链接在 YouTube 打开。"
                                    !state.listening ->
                                        "点「开始同步收听」后，用官方播放器放声音并对时。也可直接打开 YouTube 链接。"
                                    else ->
                                        "YouTube 曲目用官方播放器放声音并对时，App 内不显示视频画面。"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(
                                onClick = {
                                    val url = track.playUrl.takeIf { it.startsWith("http") } ?: return@TextButton
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                },
                            ) {
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("在 YouTube 打开")
                            }
                        }
                        if (track.isBilibili) {
                            Spacer(Modifier.height(8.dp))
                            val watchUrl = ListenBilibiliPolicy.watchUrl(track)
                            if (watchUrl != null) {
                                TextButton(
                                    onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)))
                                    },
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("在 B 站打开")
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = onToggleListening) {
                                Icon(if (state.listening) Icons.Filled.Stop else Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.listening) "停止收听" else "开始同步收听")
                            }
                            if (loggedIn) {
                                FilledTonalButton(onClick = onSkip, enabled = !state.actionBusy) {
                                    Icon(Icons.Filled.SkipNext, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("切歌")
                                }
                            }
                        }
                    }

                    state.statusMessage?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                    state.actionError?.let {
                        Spacer(Modifier.height(8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.weight(1f))
                            IconButton(onClick = onDismissError) {
                                Icon(Icons.Filled.Close, contentDescription = "关闭")
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    if (loggedIn) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("网易云 / YouTube / B 站链接、b23.tv 或 BV 号") },
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                            Button(
                                onClick = {
                                    val value = input
                                    val videoId = ListenYoutubePolicy.videoIdFromQueueInput(value)
                                    if (videoId != null) {
                                        measuringInput = value
                                        measuringVideoId = videoId
                                    } else {
                                        scope.launch {
                                            if (onQueueInput(value, null)) input = ""
                                        }
                                    }
                                },
                                enabled = !state.actionBusy && input.isNotBlank() && measuringVideoId == null,
                            ) { Text("点歌") }
                            FilledTonalButton(
                                onClick = { pickAudio.launch(arrayOf("audio/*")) },
                                enabled = !state.actionBusy && measuringVideoId == null,
                            ) { Text("上传音频") }
                        }
                        measuringVideoId?.let { videoId ->
                            ListenYoutubeDurationMeter(
                                videoId = videoId,
                                watchUrl = ListenYoutubePolicy.watchUrl(videoId, measuringInput.orEmpty()),
                                onMeasured = { durationMs ->
                                    val value = measuringInput ?: return@ListenYoutubeDurationMeter
                                    measuringVideoId = null
                                    measuringInput = null
                                    scope.launch {
                                        if (onQueueInput(value, durationMs)) input = ""
                                    }
                                },
                                onFailed = { /* error and fallback link stay on the visible meter */ },
                                onCancel = {
                                    measuringVideoId = null
                                    measuringInput = null
                                },
                            )
                        }
                    } else {
                        Text(
                            text = "登录后可以点歌、切歌和调整队列。未登录也可以同步收听。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(16.dp))
                    Row {
                        TabChip("队列 ${state.playback?.queue?.size ?: 0}", tab == 0) { tab = 0 }
                        Spacer(Modifier.width(8.dp))
                        TabChip("历史", tab == 1) { tab = 1 }
                        Spacer(Modifier.width(8.dp))
                        TabChip("听众 ${state.listeners.count}", tab == 2) { tab = 2 }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            when (tab) {
                0 -> {
                    val queue = state.playback?.queue.orEmpty()
                    if (queue.isEmpty()) {
                        item { Text("队列是空的", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    } else {
                        items(queue, key = { "queue-${it.id}" }) { item ->
                            TrackRow(
                                track = item,
                                loggedIn = loggedIn,
                                busy = state.actionBusy,
                                onRemove = { onRemove(item.id) },
                                onPlayNow = { onSchedule(item.id, LISTEN_WHEN_NOW) },
                                onPlayNext = { onSchedule(item.id, LISTEN_WHEN_NEXT) },
                                showEnd = false,
                            )
                        }
                    }
                }
                1 -> {
                    val history = state.history
                    if (history.isEmpty() && !state.historyLoading) {
                        item { Text("暂无历史", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    } else {
                        items(history, key = { "history-${it.id}" }) { item ->
                            TrackRow(
                                track = item,
                                loggedIn = loggedIn,
                                busy = state.actionBusy,
                                onRemove = null,
                                onPlayNow = { onSchedule(item.id, LISTEN_WHEN_NOW) },
                                onPlayNext = { onSchedule(item.id, LISTEN_WHEN_NEXT) },
                                onPlayEnd = { onSchedule(item.id, LISTEN_WHEN_END) },
                                showEnd = true,
                            )
                        }
                        item {
                            if (!state.historyExhausted) {
                                TextButton(
                                    onClick = { onLoadHistory(false) },
                                    enabled = !state.historyLoading,
                                    modifier = Modifier.fillMaxWidth(),
                                ) { Text(if (state.historyLoading) "加载中…" else "加载更多") }
                            }
                        }
                    }
                }
                else -> {
                    val users = state.listeners.users
                    if (users.isEmpty()) {
                        item { Text("暂时看不到具名听众", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                    } else {
                        items(users, key = { "users-${it.id}" }) { user ->
                            ListenerRow(user)
                        }
                        val hidden = (state.listeners.count - users.size).coerceAtLeast(0)
                        if (hidden > 0) {
                            item {
                                Text(
                                    "另有 $hidden 位未展示的听众（可能未登录）",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = colors.second,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(colors.first)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
private fun TrackRow(
    track: ListenTrackDto,
    loggedIn: Boolean,
    busy: Boolean,
    onRemove: (() -> Unit)?,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onPlayEnd: (() -> Unit)? = null,
    showEnd: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverArt(track.cover, Modifier.size(40.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(track.title.ifBlank { "未命名曲目" }, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(
                    track.artist?.takeIf { it.isNotBlank() },
                    track.sourceLabel(),
                    track.durationMs?.let(::formatListenClock),
                    track.addedByLabel(),
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                val prioritized = track.prioritizedByLabel()
                if (prioritized != null) {
                    Text(
                        prioritized,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        val context = LocalContext.current
        val watchUrl = ListenBilibiliPolicy.watchUrl(track)
        if (watchUrl != null || loggedIn) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (watchUrl != null) {
                    TextButton(
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(watchUrl)))
                        },
                    ) { Text("在 B 站打开") }
                }
                if (loggedIn) {
                    TextButton(onClick = onPlayNow, enabled = !busy) { Text("立即播放") }
                    TextButton(onClick = onPlayNext, enabled = !busy) { Text("下一首") }
                    if (showEnd && onPlayEnd != null) {
                        TextButton(onClick = onPlayEnd, enabled = !busy) { Text("队尾") }
                    }
                    if (onRemove != null) {
                        TextButton(onClick = onRemove, enabled = !busy) { Text("移除") }
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun ListenerRow(user: ListenUserDto) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = avatarUrl(user.avatar),
            contentDescription = null,
            modifier = Modifier.size(32.dp).clip(CircleShape),
            contentScale = ContentScale.Crop,
        )
        Spacer(Modifier.width(10.dp))
        Text(user.displayName() ?: user.id.toString(), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CoverArt(url: String?, modifier: Modifier = Modifier) {
    AsyncImage(
        model = ListenPlaybackPolicy.httpUrlOrNull(url),
        contentDescription = null,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentScale = ContentScale.Crop,
    )
}

