package mk.ry.redollars.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenQueueInputRequestTest {

    @Test
    fun youtubeJsonIncludesDurationMs() {
        val json = AppJson.encodeToString(
            ListenQueueInputRequest.serializer(),
            ListenQueueInputRequest("https://youtu.be/yDVEuISEr1Q", 183_000L),
        )
        assertTrue(json.contains("durationMs"))
        assertTrue(json.contains("183000"))
        assertTrue(json.contains("https://youtu.be/yDVEuISEr1Q"))
        val obj = AppJson.parseToJsonElement(json) as JsonObject
        assertEquals(183000, obj.getValue("durationMs").jsonPrimitive.int)
    }

    @Test
    fun neteaseJsonOmitsDurationMs() {
        val json = AppJson.encodeToString(
            ListenQueueInputRequest.serializer(),
            ListenQueueInputRequest("186516", durationMs = null),
        )
        assertTrue(json.contains("186516"))
        assertFalse("NetEase must still be allowed to post only input", json.contains("durationMs"))
    }
}
