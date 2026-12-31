package mk.ry.redollars.ui.render

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import mk.ry.redollars.net.LinkPreview
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal data class PreviewCard(
    val url: String,
    val source: String,
    val title: String,
    val description: String,
    val cover: String?,
)

private const val MAX_CARDS = 3

private fun webUrl(url: String): HttpUrl? {
    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) return null
    if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val authority = url.substringAfter("://").takeWhile { it !in "/?#" }
    if (authority.isEmpty() || '@' in authority) return null
    return url.toHttpUrlOrNull()
}

// No document fetch, login cookies or referrer. Resolve root-relative and protocol-relative
// cover references against the shared page, never the app's authenticated API base.
private fun coverUrl(page: HttpUrl, raw: String): String? {
    if (raw.isEmpty() || raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val url = when {
        raw.startsWith("//") -> webUrl("https:$raw")
        raw.startsWith('/') -> page.resolve(raw)
        else -> webUrl(raw)
    } ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.toString()
}

/** Iterate in body order. Keys that occur solely in quotes, code, media, user mentions
 * or still-concealed spoilers never get here. Ignore the metadata's own URL. */
internal fun previewCards(targets: Set<String>, previews: Map<String, LinkPreview>): List<PreviewCard> =
    buildList {
        for (url in targets) {
            val info = previews[url] ?: continue
            val page = webUrl(url) ?: continue
            val cover = coverUrl(page, info.image)
            if (info.title.isBlank() && info.description.isBlank() && cover == null) continue
            val host = if (':' in page.host) "[${page.host}]" else page.host
            val source = if (page.port == HttpUrl.defaultPort(page.scheme)) host else "$host:${page.port}"
            add(PreviewCard(url, source, info.title.ifBlank { url }, info.description, cover))
            if (size == MAX_CARDS) break
        }
    }

@Composable
internal fun LinkCard(card: PreviewCard) {
    val colors = MaterialTheme.colorScheme
    val handler = LocalUriHandler.current
    val longPress = LocalBubbleLongPress.current
    val loadCover = LocalAutoLoadMedia.current && card.cover != null
    Row(
        modifier = Modifier
            .padding(top = 6.dp)
            .widthIn(max = 300.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface.copy(alpha = .8f))
            .combinedClickable(
                onClickLabel = "打开链接",
                onClick = { runCatching { handler.openUri(card.url) } },
                onLongClick = longPress,
            )
            .padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(if (loadCover) 62.dp else 36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.primary.copy(alpha = .10f)),
            contentAlignment = Alignment.Center,
        ) {
            var loaded by remember(card.cover, loadCover) { mutableStateOf(false) }
            if (!loaded) Icon(Icons.Default.Link, contentDescription = null, tint = colors.primary)
            if (loadCover) {
                AsyncImage(
                    model = card.cover,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop,
                    onSuccess = { loaded = true },
                    onError = { loaded = false },
                )
            }
        }
        Column(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(card.title, style = MaterialTheme.typography.titleSmall, color = colors.onSurface,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (card.description.isNotBlank()) {
                Text(card.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Text(card.source, style = MaterialTheme.typography.labelSmall, color = colors.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
