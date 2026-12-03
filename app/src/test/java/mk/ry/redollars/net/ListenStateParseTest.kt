package mk.ry.redollars.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenClockTest {
    @Test
    fun positionAdvancesWithLocalClock() {
        val started = 1_000_000L
        val serverNow = started + 15_000L
        val local = 50_000L
        assertEquals(15_000L, ListenClock.positionMs(started, serverNow, local, local))
        assertEquals(17_500L, ListenClock.positionMs(started, serverNow, local, local + 2_500L))
        assertEquals(0L, ListenClock.positionMs(started, serverNow, local, local - 20_000L))
    }

    @Test
    fun remainingAndZeroGuards() {
        assertEquals(5_000L, ListenClock.remainingMs(10_000L, 15_000L))
        assertEquals(0L, ListenClock.remainingMs(20_000L, 15_000L))
        assertNull(ListenClock.remainingMs(1_000L, null))
        assertEquals(0L, ListenClock.positionMs(0, 1, 1, 1))
    }

    @Test
    fun formatClock() {
        assertEquals("0:05", formatListenClock(5_000))
        assertEquals("1:01", formatListenClock(61_000))
        assertEquals("1:01:01", formatListenClock(3_661_000))
    }
}

class ListenStateParseTest {
    @Test
    fun parsesLiveStateShape() {
        val parsed = parseListenStateResponse(STATE_JSON)
        assertNotNull(parsed)
        assertTrue(parsed!!.status)
        val state = parsed.state!!
        assertEquals(196L, state.current!!.id)
        assertEquals("netease", state.current!!.source)
        assertEquals("MOON-VINE", state.current!!.title)
        assertEquals("playing", state.current!!.status)
        assertEquals(
            "https://rd.ry.mk/listen-cache/netease-1941325363-72a92af55d84.mp3",
            state.current!!.playableUrl(),
        )
        assertEquals(1796220692766L, state.startedAtMs)
        assertEquals(1796220805374L, state.serverNow)
        assertEquals(2, state.queue.size)
        assertEquals("queued", state.queue[0].status)
        assertEquals(22, parsed.listeners!!.count)
        assertEquals(2, parsed.listeners!!.users.size)
        assertEquals("白葱", parsed.listeners!!.users[1].nickname)
    }

    @Test
    fun youtubeAndUploadHaveExpectedPlayableUrls() {
        val parsed = parseListenStateResponse(STATE_JSON)!!.state!!
        val youtube = parsed.queue.first { it.source == "youtube" }
        assertTrue(youtube.isYoutube)
        assertNull(youtube.playableUrl())
        assertEquals("https://www.youtube.com/watch?v=yDVEuISEr1Q", youtube.playUrl)

        val upload = parsed.queue.first { it.source == "upload" }
        assertFalse(upload.isYoutube)
        assertEquals(
            "https://lsky.ry.mk/f/2026/12/02/example.flac",
            upload.playableUrl(),
        )
    }

    @Test
    fun parsesHistory() {
        val parsed = parseListenHistoryResponse(HISTORY_JSON)
        assertNotNull(parsed)
        assertEquals(2, parsed!!.data.size)
        assertEquals("played", parsed.data[0].status)
        assertEquals("skipped", parsed.data[1].status)
        assertEquals("youtube", parsed.data[0].source)
    }

    @Test
    fun parsesListenStateWebsocketFrame() {
        val obj = AppJson.parseToJsonElement(STATE_WS_JSON) as kotlinx.serialization.json.JsonObject
        val type = obj["type"]?.let { it as? kotlinx.serialization.json.JsonPrimitive }?.content
        assertEquals("listen_state", type)
        val playback = parseListenPlayback(obj["state"] as kotlinx.serialization.json.JsonObject)!!
        assertEquals(198L, playback.current!!.id)
        val event = parseListenStateEvent(obj["event"] as kotlinx.serialization.json.JsonObject)!!
        assertEquals("advanced", event.kind)
        assertEquals(197L, event.track!!.id)
    }
}

private const val STATE_JSON = """
{
  "status": true,
  "state": {
    "current": {
      "id": 196,
      "source": "netease",
      "sourceId": "1941325363",
      "playUrl": "https://music.163.com/song/media/outer/url?id=1941325363.mp3",
      "title": "MOON-VINE",
      "artist": "夏背 / Orangestar",
      "cover": "https://p1.music.126.net/eOHJe5BWBzE3NK0Vb5VysA==/109951167338771579.jpg",
      "durationMs": 239454,
      "addedBy": {"id": 1011239, "nickname": "Akanyase", "avatar": "https://lain.bgm.tv/pic/user/l/x.jpg"},
      "status": "playing",
      "createdAt": 1796212099428,
      "startedAt": 1796220692766,
      "streamUrl": "https://rd.ry.mk/listen-cache/netease-1941325363-72a92af55d84.mp3"
    },
    "startedAtMs": 1796220692766,
    "queue": [
      {
        "id": 217,
        "source": "youtube",
        "sourceId": "yDVEuISEr1Q",
        "playUrl": "https://www.youtube.com/watch?v=yDVEuISEr1Q",
        "title": "KOKIA",
        "artist": "KOKIA",
        "cover": "https://i.ytimg.com/vi/yDVEuISEr1Q/mqdefault.jpg",
        "durationMs": 253000,
        "status": "queued",
        "createdAt": 1796214353744
      },
      {
        "id": 201,
        "source": "upload",
        "playUrl": "https://lsky.ry.mk/f/2026/12/02/example.flac",
        "title": "孤独な巡礼",
        "durationMs": 122667,
        "status": "queued",
        "createdAt": 1796212541716
      }
    ],
    "serverNow": 1796220805374
  },
  "listeners": {
    "count": 22,
    "users": [
      {"id": 1267756, "nickname": "必须回到地球和日常现实中", "avatar": "https://lain.bgm.tv/pic/user/l/a.jpg"},
      {"id": 752263, "nickname": "白葱", "avatar": "//lain.bgm.tv/pic/user/l/b.jpg"}
    ]
  }
}
"""

private const val HISTORY_JSON = """
{
  "status": true,
  "data": [
    {
      "id": 252,
      "source": "youtube",
      "sourceId": "pUH9vCsvq08",
      "playUrl": "https://www.youtube.com/watch?v=pUH9vCsvq08",
      "title": "春嵐",
      "durationMs": 155000,
      "status": "played",
      "createdAt": 1796220427858,
      "startedAt": 1796220536967,
      "endedAt": 1796220692766
    },
    {
      "id": 194,
      "source": "netease",
      "sourceId": "2107080950",
      "playUrl": "https://music.163.com/song/media/outer/url?id=2107080950.mp3",
      "title": "大地恓惶",
      "durationMs": 263064,
      "status": "skipped",
      "createdAt": 1796211935338
    }
  ]
}
"""

private const val STATE_WS_JSON = """
{
  "type": "listen_state",
  "state": {
    "current": {
      "id": 198,
      "source": "netease",
      "sourceId": "3446250848",
      "playUrl": "https://music.163.com/song/media/outer/url?id=3446250848.mp3",
      "title": "朋友的酒",
      "durationMs": 236146,
      "status": "playing",
      "startedAt": 1796221086818,
      "streamUrl": "https://rd.ry.mk/listen-cache/netease-3446250848-e2b2c8b87762.mp3"
    },
    "startedAtMs": 1796221086818,
    "queue": [],
    "serverNow": 1796221086822
  },
  "event": {"kind": "advanced", "track": {"id": 197, "title": "劣等哀歌"}}
}
"""
