package mk.ry.redollars

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import mk.ry.redollars.data.BubuScale
import mk.ry.redollars.data.db.toDto
import mk.ry.redollars.data.db.toEntity
import mk.ry.redollars.net.AppJson
import mk.ry.redollars.net.LinkPreview
import mk.ry.redollars.net.MessageDto
import mk.ry.redollars.ui.render.linkedContent
import mk.ry.redollars.ui.render.parseBlocks
import mk.ry.redollars.ui.render.previewCards
import org.junit.Assert.*
import org.junit.Test

class LinkPreviewTest {
    private val first = "https://bgm.tv/subject/123"
    private val second = "https://example.org:8443/wiki/Book_(novel)"
    private val preview = LinkPreview("一封来信", "故事梗概", "https://cdn.example.org/cover.jpg")

    private fun content(
        raw: String,
        previews: Map<String, LinkPreview> = mapOf(first to preview, second to preview),
        opened: Set<Int> = emptySet(),
    ) = spoilerDisplay(raw, opened).let {
        linkedContent(parseBlocks(it.text, it.images), previews, Color.Blue, {}, BubuScale.SMALL)
    }

    private fun message(metadata: String): String =
        """{"id":5,"uid":1,"timestamp":"10","message":"$first","link_previews":$metadata}"""

    @Test fun serverAndRoomRoundTripIgnoresAlternateDestination() {
        val json = message("""{"$first":{"url":"https://wrong.example/","title":" 标题 ","description":null,"image":"/img/a.png"}}""")
        val dto = AppJson.decodeFromString<MessageDto>(json)
        val cached = dto.toEntity()
        assertEquals(dto, cached.toDto())
        val c = content(dto.message, cached.toDto().linkPreviews)!!.cards.single()
        assertEquals(first, c.url)
        assertEquals("bgm.tv", c.source)
        assertEquals("标题", c.title)
        assertEquals("", c.description)
        assertEquals("https://bgm.tv/img/a.png", c.cover)
        assertNull(dto.copy(isDeleted = true).toEntity().previewsJson)
        assertTrue(cached.copy(isDeleted = true).toDto().linkPreviews.isEmpty())
        assertTrue(cached.copy(previewsJson = "bad").toDto().linkPreviews.isEmpty())
        assertTrue(cached.copy(previewsJson = null).toDto().linkPreviews.isEmpty())
    }

    @Test fun malformedEnrichmentDoesNotSwallowOtherMessagesOrFields() {
        val bad = listOf("null", "42", "[]", "\"\"", "{}", """{"$first":null}""",
            """{"$first":{"title":{},"image":false,"description":[]}}""")
        val good = """{"missing":5,"$first":{"title":false,"description":"摘要","image":null}}"""
        val rows = AppJson.decodeFromString<List<MessageDto>>((bad + good).joinToString(",", "[", "]", transform = ::message))
        assertEquals(bad.size + 1, rows.size)
        assertTrue(rows.dropLast(1).all { it.linkPreviews.isEmpty() })
        assertEquals(LinkPreview(description = "摘要"), rows.last().linkPreviews[first])
    }

    @Test fun onlyVisibleOriginalWebLinksBecomeCards() {
        val hidden = "[mask][url=$first]剧透[/url][/mask]"
        val raw = "$hidden [quote=12]$second[/quote][code]$second[/code][img]$first[/img]" +
            "[file=附件]$first[/file][video]$second[/video][audio]$first[/audio][emoji]$second[/emoji]"
        assertTrue(content(raw)!!.cards.isEmpty())
        assertEquals(first, content(raw, opened = setOf(0))!!.cards.single().url)
        assertTrue(content(raw)!!.cards.isEmpty())
        assertTrue(content("[user=1]小明[/user]", mapOf("https://bgm.tv/user/1" to preview))!!.cards.isEmpty())
        assertTrue(content("https://other.example/a")!!.cards.isEmpty())
        assertTrue(content("[url=$first][mask]标签[/mask][/url]")!!.cards.isEmpty())
        assertNull(content(first, emptyMap()))
    }

    @Test fun matchesBodyOrderDeduplicatesAndLeavesPunctuationOutsideLinks() {
        val raw = "看 ($second)。 [b][url=$first]作品[/url][/b][img]$second[/img]$second"
        val shown = content(raw)!!
        assertEquals(listOf(second, first), shown.cards.map { it.url })
        assertEquals("example.org:8443", shown.cards.first().source)
        val text = shown.text.values.first().annotated
        assertEquals("看 ($second)。 作品", text.text)
        assertEquals(listOf(second, first), text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url })
    }

    @Test fun urlShapedLabelDoesNotAddAnUnrelatedDestination() {
        val shown = content("[url=$first]$second[/url]")!!
        val text = shown.text.values.single().annotated
        assertEquals(first, (text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Url).url)
        assertEquals(first, shown.cards.single().url)
    }

    @Test fun skipsInvalidTargetsAndEmptyCardsAndCapsValidOnes() {
        for (url in listOf("intent://abc", "file:///sdcard", "https:////bad", "http://", "https://u:p@bad.example/",
            "https://abc\\@foo.com", "https://ex ample.com", "https://example.org/\npage")) {
            assertTrue(previewCards(setOf(url), mapOf(url to preview)).isEmpty())
        }
        assertTrue(previewCards(setOf(first), mapOf(first to LinkPreview())).isEmpty())
        val urls = (1..9).map { "https://example.org/$it" }
        val cards = content(urls.joinToString(" "), urls.associateWith { preview })!!.cards
        assertEquals(urls.take(3), cards.map { it.url })
    }

    @Test fun onlyHttpsWebImagesCanBeAutomaticCovers() {
        fun card(image: String) = previewCards(setOf(first), mapOf(first to preview.copy(image = image))).single()
        assertEquals("https://cdn.example.org/a", card("//cdn.example.org/a").cover)
        for (url in listOf("data:image/png,abc", "http://example.org", "file:///a", "content://example",
            "//u:p@example.org/a", "javascript:alert(1)", "  ", "https://bad.example\\@other.example")) {
            assertNull(card(url).cover)
        }
    }

    @Test fun optionalFieldsAndCacheFootprintAreBounded() {
        val json = (1..40).joinToString(",", "{", "}") {
            """"https://example.org/$it":{"title":"${"a".repeat(310)}","description":"${"a".repeat(620)}","image":"${"a".repeat(4097)}"}"""
        }
        val dto = AppJson.decodeFromString<MessageDto>(message(json))
        assertEquals(16, dto.linkPreviews.size)
        assertTrue(dto.linkPreviews.values.all { it.title.length == 256 && it.description.length == 512 && it.image.isEmpty() })
    }
}
