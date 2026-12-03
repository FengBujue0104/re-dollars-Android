package mk.ry.redollars.listen

import mk.ry.redollars.net.SOURCE_NETEASE
import mk.ry.redollars.net.SOURCE_YOUTUBE
import mk.ry.redollars.net.ListenTrackDto
import mk.ry.redollars.net.parseListenStateResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenPlaybackPolicyTest {

    private fun netease(durationMs: Long? = 180_000L) = ListenTrackDto(
        id = 1,
        source = SOURCE_NETEASE,
        playUrl = "https://example.com/a.mp3",
        streamUrl = "https://rd.ry.mk/listen-cache/a.mp3",
        title = "test",
        durationMs = durationMs,
    )

    private fun youtube(durationMs: Long? = 180_000L) = ListenTrackDto(
        id = 2,
        source = SOURCE_YOUTUBE,
        playUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        title = "yt",
        durationMs = durationMs,
    )

    // --- progress: never NaN / Inf, always in [0, 1] ---

    @Test
    fun progressIsZeroWhenDurationMissingOrNonPositive() {
        assertEquals(0f, ListenPlaybackPolicy.progressFraction(1_000L, null))
        assertEquals(0f, ListenPlaybackPolicy.progressFraction(1_000L, 0L))
        assertEquals(0f, ListenPlaybackPolicy.progressFraction(1_000L, -5L))
    }

    @Test
    fun progressIsZeroWhenPositionNotPositive() {
        assertEquals(0f, ListenPlaybackPolicy.progressFraction(0L, 10_000L))
        assertEquals(0f, ListenPlaybackPolicy.progressFraction(-20L, 10_000L))
    }

    @Test
    fun progressIsMidTrackForNormalClock() {
        val value = ListenPlaybackPolicy.progressFraction(45_000L, 180_000L)
        assertEquals(0.25f, value, 0.0001f)
        assertTrue(value.isFinite())
    }

    @Test
    fun progressIsCappedAtOneWhenPastEnd() {
        val value = ListenPlaybackPolicy.progressFraction(200_000L, 180_000L)
        assertEquals(1f, value, 0f)
        assertTrue(value.isFinite())
    }

    @Test
    fun progressStaysFiniteForHugeLongsThatOverflowFloat() {
        // Float cannot represent these exactly; Double division + coerce must
        // still produce a finite 0..1 value (the idle mini-bar path).
        val overflow = ListenPlaybackPolicy.progressFraction(Long.MAX_VALUE, Long.MAX_VALUE)
        assertTrue(overflow.isFinite())
        assertTrue(overflow in 0f..1f)

        val hugePos = ListenPlaybackPolicy.progressFraction(Long.MAX_VALUE, 58_435L)
        assertEquals(1f, hugePos, 0f)
        assertTrue(hugePos.isFinite())

        val hugeDur = ListenPlaybackPolicy.progressFraction(1_000L, Long.MAX_VALUE)
        assertTrue(hugeDur.isFinite())
        assertTrue(hugeDur in 0f..1f)
        assertFalse(hugeDur.isNaN())
    }

    // --- canPlay / foreground service ---

    @Test
    fun canPlayLocallyRequiresPlayableUrlAndNotEnded() {
        assertTrue(ListenPlaybackPolicy.canPlayLocally(netease(), 1_000L))
        assertFalse("YouTube has no local stream", ListenPlaybackPolicy.canPlayLocally(youtube(), 1_000L))
        assertFalse(ListenPlaybackPolicy.canPlayLocally(null, 1_000L))
        assertFalse(
            "already ended must not start a player",
            ListenPlaybackPolicy.canPlayLocally(netease(60_000L), 60_000L),
        )
        assertFalse(ListenPlaybackPolicy.canPlayLocally(netease(60_000L), 80_000L))
        assertFalse(
            ListenPlaybackPolicy.canPlayLocally(
                ListenTrackDto(id = 3, source = SOURCE_NETEASE, playUrl = "", title = "empty"),
                0L,
            ),
        )
    }

    @Test
    fun startForegroundServiceOnlyWhenListeningAndPlayable() {
        assertTrue(ListenPlaybackPolicy.shouldStartForegroundService(listening = true, canPlay = true))
        assertFalse(
            "YouTube / ended / no url: startForegroundService without startForeground is killed in 5-20s",
            ListenPlaybackPolicy.shouldStartForegroundService(listening = true, canPlay = false),
        )
        assertFalse(ListenPlaybackPolicy.shouldStartForegroundService(listening = false, canPlay = true))
        assertFalse(ListenPlaybackPolicy.shouldStartForegroundService(listening = false, canPlay = false))
    }

    // --- near-end refresh must not storm ---

    @Test
    fun endRefreshNotScheduledUntilNearEnd() {
        assertNull(ListenPlaybackPolicy.endRefreshWaitMs(null))
        assertNull(ListenPlaybackPolicy.endRefreshWaitMs(10_000L))
        assertEquals(
            2_500L + ListenPlaybackPolicy.NEAR_END_GRACE_MS,
            ListenPlaybackPolicy.endRefreshWaitMs(2_500L),
        )
        assertEquals(
            100L + ListenPlaybackPolicy.NEAR_END_GRACE_MS,
            ListenPlaybackPolicy.endRefreshWaitMs(100L),
        )
    }

    @Test
    fun endedTrackUsesBackoffNotFourHundredMs() {
        val wait = ListenPlaybackPolicy.endRefreshWaitMs(0L)
        assertNotNull(wait)
        assertEquals(ListenPlaybackPolicy.ENDED_REFRESH_BACKOFF_MS, wait)
        assertTrue(wait!! >= ListenPlaybackPolicy.ENDED_REFRESH_BACKOFF_MS)
    }

    @Test
    fun sameEndedKeyIsNotRescheduledWhilePendingOrInsideBackoff() {
        val key = ListenPlaybackPolicy.EndRefreshKey(trackId = 212, startedAtMs = 1_000L)
        val first = ListenPlaybackPolicy.shouldScheduleEndRefresh(
            key = key,
            remainingMs = 0L,
            pendingKey = null,
            pendingJobActive = false,
            lastFinishedKey = null,
            lastFinishedAtMs = 0L,
            nowMs = 10_000L,
        )
        assertTrue(first)

        assertFalse(
            "do not stack jobs for the same ended track",
            ListenPlaybackPolicy.shouldScheduleEndRefresh(
                key = key,
                remainingMs = 0L,
                pendingKey = key,
                pendingJobActive = true,
                lastFinishedKey = null,
                lastFinishedAtMs = 0L,
                nowMs = 10_100L,
            ),
        )

        assertFalse(
            "do not fire again inside the backoff window",
            ListenPlaybackPolicy.shouldScheduleEndRefresh(
                key = key,
                remainingMs = 0L,
                pendingKey = null,
                pendingJobActive = false,
                lastFinishedKey = key,
                lastFinishedAtMs = 10_000L,
                nowMs = 12_000L,
            ),
        )

        assertTrue(
            "a new track (or new startedAt) may schedule immediately",
            ListenPlaybackPolicy.shouldScheduleEndRefresh(
                key = ListenPlaybackPolicy.EndRefreshKey(trackId = 213, startedAtMs = 2_000L),
                remainingMs = 1_000L,
                pendingKey = null,
                pendingJobActive = false,
                lastFinishedKey = key,
                lastFinishedAtMs = 10_000L,
                nowMs = 12_000L,
            ),
        )
    }

    @Test
    fun tenEndedApplyPlaybackCallsScheduleOnlyOneJob() {
        val key = ListenPlaybackPolicy.EndRefreshKey(12L, 99L)
        var scheduled = 0
        var pendingKey: ListenPlaybackPolicy.EndRefreshKey? = null
        var pending = false
        var finishedKey: ListenPlaybackPolicy.EndRefreshKey? = null
        var finishedAt = 0L
        var now = 0L
        repeat(10) {
            val ok = ListenPlaybackPolicy.shouldScheduleEndRefresh(
                key, 0L, pendingKey, pending, finishedKey, finishedAt, now,
            )
            if (ok) {
                scheduled += 1
                pendingKey = key
                pending = true
            }
            now += 50L // the old 400ms-grace path would have launched many jobs
        }
        assertEquals(1, scheduled)
    }

    // --- URL sanitizer ---

    @Test
    fun httpUrlOrNullAcceptsOnlyHttpAndProtocolRelative() {
        assertEquals("https://a.example/c.jpg", ListenPlaybackPolicy.httpUrlOrNull("https://a.example/c.jpg"))
        assertEquals("https://i.ytimg.com/x.jpg", ListenPlaybackPolicy.httpUrlOrNull("//i.ytimg.com/x.jpg"))
        assertEquals("http://insecure.example/a.png", ListenPlaybackPolicy.httpUrlOrNull("http://insecure.example/a.png"))
        assertNull(ListenPlaybackPolicy.httpUrlOrNull(null))
        assertNull(ListenPlaybackPolicy.httpUrlOrNull(""))
        assertNull(ListenPlaybackPolicy.httpUrlOrNull("  "))
        assertNull(ListenPlaybackPolicy.httpUrlOrNull("javascript:alert(1)"))
        assertNull(ListenPlaybackPolicy.httpUrlOrNull("content://media/1"))
        assertNull(ListenPlaybackPolicy.httpUrlOrNull("not-a-url"))
    }

    // --- live snapshot: ticking the clock until past the end must stay safe ---

    @Test
    fun liveSnapshotProgressStaysFiniteThroughAndPastTheEnd() {
        val json = javaClass.classLoader!!
            .getResourceAsStream("listen-state-live.json")!!
            .bufferedReader()
            .readText()
        val response = parseListenStateResponse(json)
        assertNotNull(response)
        val state = response!!.state
        assertNotNull(state)
        val current = state!!.current
        assertNotNull(current)
        val duration = current!!.durationMs
        assertNotNull(duration)
        assertTrue(duration!! > 0L)

        val snapshotLocal = 1_000_000L
        // Walk from the snapshot, through the end, and 30s past it — the
        // situation when the user leaves the mini bar alone on a short track.
        var t = snapshotLocal
        val end = snapshotLocal + duration + 30_000L
        var sawEnd = false
        var endSchedules = 0
        var pending = false
        var pendingKey: ListenPlaybackPolicy.EndRefreshKey? = null
        var finishedKey: ListenPlaybackPolicy.EndRefreshKey? = null
        var finishedAt = 0L
        val key = ListenPlaybackPolicy.EndRefreshKey(current.id, state.startedAtMs)
        while (t <= end) {
            val (position, remaining) = ListenPlaybackPolicy.positionAndRemaining(
                startedAtMs = state.startedAtMs,
                serverNow = state.serverNow,
                snapshotLocalMs = snapshotLocal,
                atLocalMs = t,
                durationMs = duration,
            )
            val progress = ListenPlaybackPolicy.progressFraction(position, duration)
            assertTrue("progress $progress at t=$t pos=$position", progress.isFinite())
            assertTrue(progress in 0f..1f)
            assertFalse(progress.isNaN())
            if (remaining != null && remaining == 0L) sawEnd = true
            val canPlay = ListenPlaybackPolicy.canPlayLocally(current, position)
            if (position >= duration) assertFalse(canPlay)
            if (ListenPlaybackPolicy.shouldScheduleEndRefresh(
                    key, remaining, pendingKey, pending, finishedKey, finishedAt, t,
                )
            ) {
                endSchedules += 1
                pendingKey = key
                pending = true
            }
            t += 500L // same cadence as the mini-bar clock
        }
        assertTrue("clock should reach the end of a ${duration}ms track", sawEnd)
        assertEquals(
            "ended / near-end ticks must not stack a refresh job every 500ms",
            1,
            endSchedules,
        )
    }
}
