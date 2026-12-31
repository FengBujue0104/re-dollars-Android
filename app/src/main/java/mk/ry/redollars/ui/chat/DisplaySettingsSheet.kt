package mk.ry.redollars.ui.chat

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import mk.ry.redollars.data.BubuScale
import mk.ry.redollars.data.DisplayPrefs
import mk.ry.redollars.listen.ListenYoutubeAuth
import mk.ry.redollars.ui.common.StableModalBottomSheet
import mk.ry.redollars.ui.listen.YoutubeLoginButtons

/** Interface display settings (opened from the top-bar overflow menu). Each toggle maps
 *  to one [DisplayPrefs] field and takes effect on the message list immediately. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DisplaySettingsSheet(
    prefs: DisplayPrefs,
    onChange: ((DisplayPrefs) -> DisplayPrefs) -> Unit,
    onDismiss: () -> Unit,
) {
    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "界面设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val supportsMonet = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.padding(8.dp),
            ) {
                Column(Modifier.padding(vertical = 4.dp)) {
                    SwitchRow(
                        title = "莫奈取色",
                        icon = Icons.Outlined.Palette,
                        caption = if (supportsMonet) "跟随系统配色，关闭后恢复粉色"
                            else "需要 Android 12 或更高版本",
                        enabled = supportsMonet,
                        checked = supportsMonet && prefs.monet,
                        onChecked = { v -> onChange { it.copy(monet = v) } },
                    )
                    SwitchRow(
                        title = "液态玻璃",
                        icon = Icons.Outlined.WaterDrop,
                        caption = when {
                            Build.VERSION.SDK_INT >= 33 -> "悬浮输入栏，背景模糊与折射"
                            Build.VERSION.SDK_INT >= 31 -> "悬浮输入栏，背景模糊与高光"
                            else -> "悬浮输入栏与流动高光（轻量模式）"
                        },
                        checked = prefs.liquidGlass,
                        onChecked = { v -> onChange { it.copy(liquidGlass = v) } },
                    )
                }
            }
            SwitchRow(
                title = "显示自己的头像",
                caption = "在自己的消息外侧显示头像",
                checked = prefs.showOwnAvatar,
                onChecked = { v -> onChange { it.copy(showOwnAvatar = v) } },
            )
            SwitchRow(
                title = "显示自己的用户名",
                caption = "在自己的消息上方显示昵称",
                checked = prefs.showOwnName,
                onChecked = { v -> onChange { it.copy(showOwnName = v) } },
            )
            SwitchRow(
                title = "自己的消息靠右显示",
                caption = "关闭后自己的消息移到左侧；滑动回复的方向会随消息所在侧自动调整",
                checked = prefs.alignOwnRight,
                onChecked = { v -> onChange { it.copy(alignOwnRight = v) } },
            )
            SwitchRow(
                title = "显示他人头像",
                caption = "关闭后不加载他人头像，节省流量并让气泡更紧凑",
                checked = prefs.showOtherAvatars,
                onChecked = { v -> onChange { it.copy(showOtherAvatars = v) } },
            )
            SwitchRow(
                title = "自动加载图片与视频预览",
                caption = "关闭后消息中的图片和视频帧只在点击时加载，大幅节省流量",
                checked = prefs.autoLoadMediaPreviews,
                onChecked = { v -> onChange { it.copy(autoLoadMediaPreviews = v) } },
            )
            SwitchRow(
                title = "链接预览",
                caption = "显示链接标题、摘要和来源。封面跟随上方的自动加载设置",
                checked = prefs.showLinkPreviews,
                onChecked = { v -> onChange { it.copy(showLinkPreviews = v) } },
            )
            SwitchRow(
                title = "显示贴贴",
                caption = "长按菜单顶部的快捷表情行；菜单里的回复、复制不受影响",
                checked = prefs.showQuickReactions,
                onChecked = { v -> onChange { it.copy(showQuickReactions = v) } },
            )
            BubuScaleRow(
                selected = prefs.bubuScale,
                onSelect = { v -> onChange { it.copy(bubuScale = v) } },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ListenSettingsSheet(
    prefs: DisplayPrefs,
    onChange: ((DisplayPrefs) -> DisplayPrefs) -> Unit,
    onDismiss: () -> Unit,
) {
    StableModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "一起听设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            SwitchRow(
                title = "YouTube 播放（只放声音）",
                caption = "打开后，一起听里的 YouTube 曲目用官方播放器放声音并对时，App 内不显示视频画面。关闭时 YouTube 曲目不出声，仍可打开 YouTube 链接。默认关闭。",
                checked = prefs.youtubeVideoPlayback,
                onChecked = { v -> onChange { it.copy(youtubeVideoPlayback = v) } },
            )
            YoutubeLoginRow()
            SwitchRow(
                title = "B 站直连优先",
                caption = "打开后，一起听里的 B 站曲目由手机直接向 B 站取音频流（无需登录），任何失败都会立刻回退到服务器缓存，本曲不再重试直连。关闭时只用服务器缓存（更稳）。默认关闭。",
                checked = prefs.bilibiliDirect,
                onChecked = { v -> onChange { it.copy(bilibiliDirect = v) } },
            )
            SwitchRow(
                title = "显示一起听顶栏",
                caption = "关闭后隐藏聊天标题栏下方的迷你条，不会停止收听。仍可从主菜单进入一起听。",
                checked = prefs.showListenMiniBar,
                onChecked = { v -> onChange { it.copy(showListenMiniBar = v) } },
            )
        }
    }
}

/** Experimental: sign in to YouTube so the player can get past YouTube's bot check (error 150). */
@Composable
private fun YoutubeLoginRow() {
    val loggedIn by ListenYoutubeAuth.loggedIn.collectAsState()
    LaunchedEffect(Unit) { ListenYoutubeAuth.refresh() }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text("YouTube 登录（实验）", style = MaterialTheme.typography.bodyLarge)
        Text(
            text = (if (loggedIn) "状态：已有 YouTube 登录 Cookie。" else "状态：未登录。") +
                "播放器报错 150（机器人验证）时可以试试登录。使用 Google 官方登录页，App 不读取、保存或上传账号密码和 Cookie；" +
                "若 Google 拦截内嵌浏览器登录，该功能无法使用。本APP不承担账号相关潜在风险。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        YoutubeLoginButtons(loggedIn)
    }
}

/** "让布布变大吧": musume/blake dynamic-emoji size in chat — 小 is the classic
 *  inline size, 中/大 double/quadruple the side length. */
@Composable
private fun BubuScaleRow(selected: BubuScale, onSelect: (BubuScale) -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text("让布布变大吧", style = MaterialTheme.typography.bodyLarge)
        Text(
            text = "Musume / Blake 动态表情在聊天中的显示大小",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp),
        )
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            listOf(
                "小" to BubuScale.SMALL,
                "中" to BubuScale.MEDIUM,
                "大" to BubuScale.LARGE,
            ).forEachIndexed { index, (label, value) ->
                SegmentedButton(
                    selected = selected == value,
                    onClick = { onSelect(value) },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = 3),
                ) {
                    Text(label)
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    caption: String?,
    checked: Boolean,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    onChecked: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChecked)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (icon != null) {
            Icon(
                icon, contentDescription = null,
                tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (!caption.isNullOrBlank()) {
                Text(
                    text = caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, enabled = enabled, onCheckedChange = null)
    }
}
