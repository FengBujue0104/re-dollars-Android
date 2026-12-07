package mk.ry.redollars.listen

import mk.ry.redollars.listen.ListenPlaybackPolicy.SyncAction
import mk.ry.redollars.net.ListenTrackDto
import mk.ry.redollars.net.SOURCE_BILIBILI
import mk.ry.redollars.net.SOURCE_NETEASE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.7.3: retry / watchdog / between-track / B站 direct chunked Range. */
class ListenResilienceTest {

    // ---- retry counter ----

    @Test
    fun retryFastThenSlowNeverGivesUp() {
        for (attempt in 0 until ListenPlaybackPolicy.RECOVER_MAX_ATTEMPTS) {
            assertTrue(ListenPlaybackPolicy.shouldRecoverPlayback(attempt, ListenPlaybackPolicy.RECOVER_MIN_INTERVAL_MS))
        }
        for (attempt in listOf(8, 20, 500)) {
            assertFalse(ListenPlaybackPolicy.shouldRecoverPlayback(attempt, ListenPlaybackPolicy.RECOVER_MIN_INTERVAL_MS))
            assertTrue(ListenPlaybackPolicy.shouldRecoverPlayback(attempt, ListenPlaybackPolicy.RECOVER_SLOW_INTERVAL_MS))
        }
    }

    @Test
    fun retryCounterResetsOnlyAfterStablePlayback() {
        assertFalse("not playing", ListenPlaybackPolicy.shouldResetRecoverAttempts(null, 100_000L))
        assertFalse("READY + a moment of sound is not success", ListenPlaybackPolicy.shouldResetRecoverAttempts(100_000L, 101_000L))
        assertFalse(ListenPlaybackPolicy.shouldResetRecoverAttempts(100_000L, 109_999L))
        assertTrue(ListenPlaybackPolicy.shouldResetRecoverAttempts(100_000L, 110_000L))
    }

    @Test
    fun simulatedFlakyStreamKeepsRetrying() {
        // A stream that reaches READY, plays 1 s and stalls again (the "响一秒又没声" case):
        // 1.7.2 reset the counter on every READY; now attempts keep growing and never stop.
        var attempts = 0
        var lastAttempt = -100_000L
        var now = 0L
        var recoveries = 0
        while (now < 10 * 60_000L) {
            if (ListenPlaybackPolicy.shouldResetRecoverAttempts(playingSinceMs = now - 1_000L, nowMs = now)) attempts = 0
            if (ListenPlaybackPolicy.shouldRecoverPlayback(attempts, now - lastAttempt)) {
                attempts++
                lastAttempt = now
                recoveries++
            }
            now += 1_000L
        }
        assertTrue("counter keeps growing across READY blips", attempts > ListenPlaybackPolicy.RECOVER_MAX_ATTEMPTS)
        assertTrue(recoveries > ListenPlaybackPolicy.RECOVER_MAX_ATTEMPTS)
        assertTrue(recoveries < 60)
    }

    // ---- watchdog ----

    private fun expects(
        playWhenReady: Boolean = true,
        userPaused: Boolean = false,
        focusLost: Boolean = false,
        suppressed: Boolean = false,
        pendingAlign: Boolean = false,
        ended: Boolean = false,
        idle: Boolean = false,
    ) = ListenPlaybackPolicy.expectsProgress(true, playWhenReady, userPaused, focusLost, suppressed, pendingAlign, ended, idle)

    @Test
    fun watchdogFiresOnlyWhenSoundIsExpected() {
        assertTrue(expects())
        assertFalse("user pause is not a stall", expects(userPaused = true))
        assertFalse("focus loss is not a stall", expects(focusLost = true))
        assertFalse("transient focus loss / ducking", expects(suppressed = true))
        assertFalse("held re-prepare", expects(pendingAlign = true))
        assertFalse(expects(ended = true))
        assertFalse(expects(idle = true))
        assertFalse(expects(playWhenReady = false))
        assertFalse(ListenPlaybackPolicy.expectsProgress(false, true, false, false, false, false, false, false))
    }

    @Test
    fun watchdogNeedsEightSecondsWithoutProgress() {
        assertFalse(ListenPlaybackPolicy.isStalled(true, lastProgressAtMs = 0L, nowMs = 7_999L))
        assertTrue(ListenPlaybackPolicy.isStalled(true, lastProgressAtMs = 0L, nowMs = 8_000L))
        assertFalse(ListenPlaybackPolicy.isStalled(false, lastProgressAtMs = 0L, nowMs = 60_000L))
        assertFalse(ListenPlaybackPolicy.madeProgress(50_000L, 50_200L))
        assertTrue(ListenPlaybackPolicy.madeProgress(50_000L, 53_000L))
    }

    @Test
    fun syncTickNeverOverridesUserPauseOrFocusLoss() {
        assertTrue(ListenPlaybackPolicy.mayAutoResume(userPaused = false, focusLost = false))
        assertFalse(ListenPlaybackPolicy.mayAutoResume(userPaused = true, focusLost = false))
        assertFalse(ListenPlaybackPolicy.mayAutoResume(userPaused = false, focusLost = true))
    }

    // ---- buffering / seek cooldown ----

    @Test
    fun noHardSeekWhileBufferingAndCooldownBetweenSeeks() {
        val buffering = ListenPlaybackPolicy.decideSync(30_000L, 90_000L, buffering = true)
        assertEquals(SyncAction.NUDGE, buffering.action)
        val cooling = ListenPlaybackPolicy.decideSync(30_000L, 40_000L, sinceLastSeekMs = 3_000L)
        assertEquals("just seeked: nudge, do not seek again", SyncAction.NUDGE, cooling.action)
        val cooled = ListenPlaybackPolicy.decideSync(30_000L, 40_000L, sinceLastSeekMs = 10_000L)
        assertEquals(SyncAction.SEEK, cooled.action)
        val newSession = ListenPlaybackPolicy.decideSync(30_000L, 40_000L, preferSeek = true, sinceLastSeekMs = 1_000L)
        assertEquals("skip/replay may still seek", SyncAction.SEEK, newSession.action)
    }

    // ---- between tracks ----

    private fun track(id: Long = 7L, duration: Long? = 180_000L, source: String = SOURCE_NETEASE, sourceId: String? = null, stream: String? = "https://rd.ry.mk/listen-cache/x.mp3") =
        ListenTrackDto(id = id, source = source, sourceId = sourceId, playUrl = "", streamUrl = stream, title = "t", durationMs = duration)

    @Test
    fun pastDurationWaitsForServerInsteadOfStopping() {
        val t = track()
        // Server advances ~0.8 s after durationMs.
        assertTrue(ListenPlaybackPolicy.isWaitingForServerAdvance(t, 180_000L, loadedTrackId = 7L))
        assertTrue(ListenPlaybackPolicy.isWaitingForServerAdvance(t, 180_800L, loadedTrackId = 7L))
        assertFalse("still inside the track", ListenPlaybackPolicy.isWaitingForServerAdvance(t, 179_000L, 7L))
        assertFalse("not our loaded track", ListenPlaybackPolicy.isWaitingForServerAdvance(t, 180_800L, 8L))
        assertFalse("nothing loaded", ListenPlaybackPolicy.isWaitingForServerAdvance(t, 180_800L, null))
        assertFalse("server really stuck: give up waiting", ListenPlaybackPolicy.isWaitingForServerAdvance(t, 180_000L + ListenPlaybackPolicy.TRACK_OVERRUN_WAIT_MS, 7L))
        assertFalse(ListenPlaybackPolicy.isWaitingForServerAdvance(track(duration = null), 999_999L, 7L))
    }

    @Test
    fun nearEndRefreshWaitsPastServerOverrun() {
        // remaining 0.5 s → refresh after the server's ~0.8 s overrun, not at +0.4 s.
        val wait = ListenPlaybackPolicy.endRefreshWaitMs(500L)!!
        assertTrue(wait - 500L > 800L)
    }

    @Test
    fun bilibiliWithoutServerCopyPlayableOnlyInDirectMode() {
        val bili = track(source = SOURCE_BILIBILI, sourceId = "BV1GJ411x7h7_p1", stream = null)
        assertFalse(ListenPlaybackPolicy.canPlayLocally(bili, 1_000L))
        assertTrue(ListenPlaybackPolicy.canPlayLocally(bili, 1_000L, bilibiliDirect = true))
        val bogus = track(source = SOURCE_BILIBILI, sourceId = "not-a-bvid", stream = null)
        assertFalse(ListenPlaybackPolicy.canPlayLocally(bogus, 1_000L, bilibiliDirect = true))
    }

    // ---- B站 direct parsing ----

    @Test
    fun parsesSourceIdAndPages() {
        assertEquals(BilibiliDirectPolicy.SourceRef("BV1GJ411x7h7", 1), BilibiliDirectPolicy.parseSourceId("BV1GJ411x7h7"))
        assertEquals(BilibiliDirectPolicy.SourceRef("BV1GJ411x7h7", 3), BilibiliDirectPolicy.parseSourceId("BV1GJ411x7h7_p3"))
        assertNull(BilibiliDirectPolicy.parseSourceId("av123"))
        assertNull(BilibiliDirectPolicy.parseSourceId(null))
        assertNull(BilibiliDirectPolicy.parseSourceId("BV1GJ411x7h7_p3&x=1"))
    }

    @Test
    fun picksCidForPage() {
        val body = """{"code":0,"data":[{"cid":111,"page":1},{"cid":222,"page":2}]}"""
        assertEquals(222L, BilibiliDirectPolicy.pickCid(body, 2))
        assertEquals("missing page falls back to p1", 111L, BilibiliDirectPolicy.pickCid(body, 9))
        assertNull(BilibiliDirectPolicy.pickCid("""{"code":-404,"data":null}""", 1))
        assertNull(BilibiliDirectPolicy.pickCid("<html>", 1))
    }

    @Test
    fun picksAacAudioHttpsOnly() {
        val body = """{"code":0,"data":{"dash":{"audio":[
            {"id":30280,"bandwidth":199000,"baseUrl":"https://upos-sz-mirrorcosov.bilivideo.com/a/30280.m4s?deadline=1765000000","backupUrl":[]},
            {"id":30232,"bandwidth":110000,"baseUrl":"https://upos-hz-mirrorakam.akamaized.net/a/30232.m4s?deadline=1765000000",
             "backupUrl":["http://plain.example/30232.m4s","https://upos-sz-mirrorcosov.bilivideo.com/a/30232.m4s?deadline=1765000000"]},
            {"id":30216,"bandwidth":52000,"baseUrl":"https://x.bilivideo.com/30216.m4s"}]}}}"""
        val urls = BilibiliDirectPolicy.pickAudioUrls(body)
        assertEquals(2, urls.size)
        assertTrue(urls[0].contains("30232"))
        assertTrue("never cleartext", urls.all { it.startsWith("https://") })
        assertEquals(1_765_000_000_000L, BilibiliDirectPolicy.deadlineMs(urls[0]))
        assertTrue(BilibiliDirectPolicy.pickAudioUrls("""{"code":-10403}""").isEmpty())
    }

    @Test
    fun expiryAndCdnRouting() {
        assertTrue(BilibiliDirectPolicy.isFresh(expiresAtEpochMs = 10_000_000L, nowEpochMs = 1_000_000L))
        assertFalse("inside the 5-minute margin", BilibiliDirectPolicy.isFresh(10_000_000L, 10_000_000L - 60_000L))
        assertTrue(BilibiliDirectPolicy.isCdnUrl("https://upos-sz-mirrorcosov.bilivideo.com/x.m4s"))
        assertTrue(BilibiliDirectPolicy.isCdnUrl("https://upos-hz-mirrorakam.akamaized.net/x.m4s"))
        assertTrue(BilibiliDirectPolicy.isCdnUrl("https://xy1x2x3x4xy.mcdn.bilivideo.cn:8082/x.m4s"))
        assertFalse(BilibiliDirectPolicy.isCdnUrl("https://rd.ry.mk/listen-cache/bilibili-x.m4a"))
        assertFalse(BilibiliDirectPolicy.isCdnUrl("http://upos-sz-mirrorcosov.bilivideo.com/x.m4s"))
        assertFalse(BilibiliDirectPolicy.isCdnUrl("https://evil-akamaized.net/x"))
    }

    // ---- chunked Range ----

    @Test
    fun chunkLengthIsAlwaysBounded() {
        assertEquals(1_000L, BilibiliDirectPolicy.nextChunkLength(0L, null, null, chunk = 1_000L))
        assertEquals(500L, BilibiliDirectPolicy.nextChunkLength(2_500L, null, 3_000L, chunk = 1_000L))
        assertEquals(200L, BilibiliDirectPolicy.nextChunkLength(100L, 300L, 3_000L, chunk = 1_000L))
        assertEquals(0L, BilibiliDirectPolicy.nextChunkLength(3_000L, null, 3_000L, chunk = 1_000L))
        assertEquals(3_612_345L, BilibiliDirectPolicy.totalFromContentRange("bytes 0-1048575/3612345"))
        assertNull(BilibiliDirectPolicy.totalFromContentRange("bytes 0-1048575/*"))
        assertNull(BilibiliDirectPolicy.totalFromContentRange(null))
    }

    /** Behaves like the B站 CDN: bounded ranges only, 206 + Content-Range. */
    private class FakeCdn(val file: ByteArray, val maxRead: Int = 333) : BoundedRangeReader.ChunkIo {
        val requests = mutableListOf<LongRange>()
        private var pos = 0L
        private var end = 0L

        override fun open(position: Long, length: Long): String {
            require(length > 0) { "open-ended range is a 403 on the CDN" }
            val last = minOf(position + length, file.size.toLong()) - 1
            requests += position..last
            pos = position
            end = last + 1
            return "bytes $position-$last/${file.size}"
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos >= end) return -1
            val n = minOf(length.toLong(), end - pos, maxRead.toLong()).toInt()
            System.arraycopy(file, pos.toInt(), buffer, offset, n)
            pos += n
            return n
        }

        override fun close() {}
    }

    private fun readAll(reader: BoundedRangeReader): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = reader.read(buf, 0, buf.size)
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    @Test
    fun readsWholeFileInBoundedChunks() {
        val file = ByteArray(10_500) { (it * 31 % 251).toByte() }
        val cdn = FakeCdn(file)
        val reader = BoundedRangeReader(cdn, chunkBytes = 4_096L)
        assertEquals("length learned from Content-Range", 10_500L, reader.open(0L, null))
        assertArrayEquals(file, readAll(reader))
        assertEquals(listOf(0L..4_095L, 4_096L..8_191L, 8_192L..10_499L), cdn.requests)
        assertTrue(cdn.requests.all { it.last - it.first + 1 <= 4_096L })
    }

    @Test
    fun seekAndBoundedSpecRespected() {
        val file = ByteArray(10_000) { (it % 97).toByte() }
        val cdn = FakeCdn(file)
        val reader = BoundedRangeReader(cdn, chunkBytes = 4_000L)
        assertEquals(3_000L, reader.open(5_000L, 3_000L))
        assertArrayEquals(file.copyOfRange(5_000, 8_000), readAll(reader))
        assertEquals(listOf(5_000L..7_999L), cdn.requests)

        cdn.requests.clear()
        assertEquals(1_000L, reader.open(9_000L, null))
        assertArrayEquals(file.copyOfRange(9_000, 10_000), readAll(reader))
        assertEquals(listOf(9_000L..9_999L), cdn.requests)
    }
}
