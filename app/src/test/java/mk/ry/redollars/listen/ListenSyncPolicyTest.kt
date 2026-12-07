package mk.ry.redollars.listen

import mk.ry.redollars.listen.ListenPlaybackPolicy.SyncAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenSyncPolicyTest {

    private fun decide(
        player: Long,
        target: Long,
        speed: Float = 1.0f,
        buffering: Boolean = false,
    ) = ListenPlaybackPolicy.decideSync(player, target, speed, buffering)

    @Test
    fun holdInsideDeadZoneAtNormalSpeed() {
        val exact = decide(60_000, 60_000)
        assertEquals(SyncAction.HOLD, exact.action)
        assertEquals(1.0f, exact.playbackSpeed, 0.001f)

        val behind = decide(60_000, 60_000 + 800)
        assertEquals("800ms is the enter threshold and must not seek", SyncAction.HOLD, behind.action)

        val ahead = decide(60_000, 60_000 - 400)
        assertEquals(SyncAction.HOLD, ahead.action)
    }

    @Test
    fun nudgeWhenDriftIsBetweenDeadZoneAndSeekThreshold() {
        val behind = decide(60_000, 60_000 + 1_500)
        assertEquals(SyncAction.NUDGE, behind.action)
        assertEquals(ListenPlaybackPolicy.SYNC_NUDGE_FAST, behind.playbackSpeed, 0.001f)

        val ahead = decide(60_000, 60_000 - 2_000)
        assertEquals(SyncAction.NUDGE, ahead.action)
        assertEquals(ListenPlaybackPolicy.SYNC_NUDGE_SLOW, ahead.playbackSpeed, 0.001f)
    }

    @Test
    fun hysteresisKeepsNudgingUntilClose() {
        // 500ms is inside the enter dead zone, but we are already nudging:
        // stay on the fast rate until we reach HOLD_EXIT (250ms).
        val stillClosing = decide(60_000, 60_500, speed = ListenPlaybackPolicy.SYNC_NUDGE_FAST)
        assertEquals(SyncAction.NUDGE, stillClosing.action)
        assertEquals(ListenPlaybackPolicy.SYNC_NUDGE_FAST, stillClosing.playbackSpeed, 0.001f)

        val closeEnough = decide(60_000, 60_200, speed = ListenPlaybackPolicy.SYNC_NUDGE_FAST)
        assertEquals(SyncAction.HOLD, closeEnough.action)
        assertEquals(1.0f, closeEnough.playbackSpeed, 0.001f)
    }

    @Test
    fun hardSeekOnlyForLargeDrift() {
        val far = decide(10_000, 10_000 + 4_001)
        assertEquals(SyncAction.SEEK, far.action)
        assertEquals(1.0f, far.playbackSpeed, 0.001f)

        val atThreshold = decide(10_000, 10_000 + 4_000)
        assertEquals("4s inclusive is still a nudge, not a seek", SyncAction.NUDGE, atThreshold.action)
    }

    @Test
    fun bufferingDefersSeekUntilTheGapIsVeryLarge() {
        val modest = decide(10_000, 10_000 + 6_000, buffering = true)
        assertEquals("seeking while buffering would drop the buffer", SyncAction.NUDGE, modest.action)
        assertEquals(ListenPlaybackPolicy.SYNC_NUDGE_FAST, modest.playbackSpeed, 0.001f)

        // 1.7.3: never hard-seek while buffering, however large the gap; a stuck
        // stream is the no-progress watchdog's job (seek would restart the load).
        val huge = decide(10_000, 10_000 + 60_000, buffering = true)
        assertEquals(SyncAction.NUDGE, huge.action)
    }

    @Test
    fun samePlaySessionIgnoresQueueOnlyUpdates() {
        assertTrue(
            ListenPlaybackPolicy.isSamePlaySession(
                playingTrackId = 212L,
                playingStartedAtMs = 1_000L,
                incomingTrackId = 212L,
                incomingStartedAtMs = 1_000L,
            ),
        )
        assertFalse(
            "a new startedAt is a skip/replay and may seek",
            ListenPlaybackPolicy.isSamePlaySession(212L, 1_000L, 212L, 2_000L),
        )
        assertFalse(
            ListenPlaybackPolicy.isSamePlaySession(212L, 1_000L, 213L, 1_000L),
        )
        assertFalse(
            ListenPlaybackPolicy.isSamePlaySession(null, null, 212L, 1_000L),
        )
    }

    @Test
    fun sameTrackIsNotReloadedEvenIfCacheUrlChanges() {
        assertFalse(
            "poll/WS must not setMediaItem again for the current song",
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = true,
                playingTrackId = 212L,
                incomingTrackId = 212L,
            ),
        )
        assertTrue(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = true,
                playingTrackId = 212L,
                incomingTrackId = 213L,
            ),
        )
        assertTrue(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = false,
                playingTrackId = 212L,
                incomingTrackId = 212L,
            ),
        )
        assertTrue(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = false,
                playingTrackId = null,
                incomingTrackId = 212L,
            ),
        )
    }

    @Test
    fun repeatedPollsOnTheSameSessionNeverRequestASeekForSmallClockNoise() {
        // Typical path: 12s poll or listen_state for a queue add, clock off by 200-600ms.
        val offsets = longArrayOf(-600, -200, 0, 180, 500, 800)
        for (offset in offsets) {
            val decision = decide(90_000, 90_000 + offset)
            assertEquals(
                "offset=${offset}ms must not hard-seek",
                SyncAction.HOLD,
                decision.action,
            )
        }
    }

    @Test
    fun startPositionIsZeroInsideTheOpeningWindow() {
        assertTrue(ListenPlaybackPolicy.shouldStartFromBeginning(0L))
        assertTrue(ListenPlaybackPolicy.shouldStartFromBeginning(2_500L))
        assertFalse(ListenPlaybackPolicy.shouldStartFromBeginning(2_501L))
        assertEquals(0L, ListenPlaybackPolicy.startPositionMs(0L))
        assertEquals(0L, ListenPlaybackPolicy.startPositionMs(1_200L))
        assertEquals(0L, ListenPlaybackPolicy.startPositionMs(2_500L))
        assertEquals(8_000L, ListenPlaybackPolicy.startPositionMs(8_000L))
    }

    @Test
    fun doesNotSeekIntoOrOverTheIntro() {
        // Joining / cutting to a track a second in must not seek into the MP3 header.
        val nearStart = decide(player = 0, target = 1_500)
        assertEquals(SyncAction.NUDGE, nearStart.action)
        assertEquals(ListenPlaybackPolicy.SYNC_NUDGE_FAST, nearStart.playbackSpeed, 0.001f)

        // Prefer-seek (new session) still must not jump over the opening.
        val forced = decide(player = 0, target = 2_000, buffering = true)
        val forcedPolicy = ListenPlaybackPolicy.decideSync(
            playerPositionMs = 0,
            targetPositionMs = 2_000,
            currentSpeed = 1.0f,
            buffering = true,
            preferSeek = true,
        )
        assertEquals(SyncAction.NUDGE, forced.action)
        assertEquals("preferSeek must not skip the intro", SyncAction.NUDGE, forcedPolicy.action)

        // After starting at 0, a few seconds of buffering must not yank past the intro.
        val lateStart = ListenPlaybackPolicy.decideSync(
            playerPositionMs = 200,
            targetPositionMs = 6_000,
            currentSpeed = 1.0f,
            buffering = true,
            preferSeek = true,
        )
        assertEquals(SyncAction.NUDGE, lateStart.action)
        assertEquals(ListenPlaybackPolicy.SYNC_NUDGE_FAST, lateStart.playbackSpeed, 0.001f)
    }

    @Test
    fun midSongJoinMayStillHardSeek() {
        val mid = ListenPlaybackPolicy.decideSync(
            playerPositionMs = 0,
            targetPositionMs = 30_000,
            currentSpeed = 1.0f,
            buffering = false,
            preferSeek = true,
        )
        assertEquals(SyncAction.SEEK, mid.action)
    }

    @Test
    fun sameTrackNewUrlOnlyReloadsWhenNothingIsAudibleYet() {
        // listen-cache URL appears after a failed/buffering first URL: swap it.
        assertTrue(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = true, playingTrackId = 5L, incomingTrackId = 5L,
                urlChanged = true, playerStuck = true,
            ),
        )
        // Healthy stream: never interrupt mid-song for a URL change.
        assertFalse(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = true, playingTrackId = 5L, incomingTrackId = 5L,
                urlChanged = true, playerStuck = false,
            ),
        )
        // Same URL, stuck player: recovery handles it, not a reload from play().
        assertFalse(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = true, playingTrackId = 5L, incomingTrackId = 5L,
                urlChanged = false, playerStuck = true,
            ),
        )
    }

    @Test
    fun recoveryIsBoundedAndRateLimited() {
        assertTrue(ListenPlaybackPolicy.shouldRecoverPlayback(0, 10_000L))
        assertFalse("too soon after the last attempt", ListenPlaybackPolicy.shouldRecoverPlayback(1, 500L))
        assertTrue(ListenPlaybackPolicy.shouldRecoverPlayback(7, 2_000L))
        // 1.7.3: past the cap it never gives up, it only slows down.
        assertFalse(ListenPlaybackPolicy.shouldRecoverPlayback(ListenPlaybackPolicy.RECOVER_MAX_ATTEMPTS, 5_000L))
        assertTrue(ListenPlaybackPolicy.shouldRecoverPlayback(ListenPlaybackPolicy.RECOVER_MAX_ATTEMPTS, 60_000L))
    }

    // ---- v1.7.2: never replay the intro of a song that is already audible ----

    @Test
    fun rebufferingMidSongIsNotStuck() {
        // A rebuffer after sound was heard must never swap/reload the stream.
        assertFalse(ListenPlaybackPolicy.isPlayerStuck(idle = false, buffering = true, audibleThisLoad = true))
        // First load still buffering, nothing heard yet: swapping is harmless.
        assertTrue(ListenPlaybackPolicy.isPlayerStuck(idle = false, buffering = true, audibleThisLoad = false))
        // Failed/IDLE is always stuck.
        assertTrue(ListenPlaybackPolicy.isPlayerStuck(idle = true, buffering = false, audibleThisLoad = true))
        assertFalse(ListenPlaybackPolicy.isPlayerStuck(idle = false, buffering = false, audibleThisLoad = true))
    }

    @Test
    fun audibleRebufferWithChangedUrlDoesNotReload() {
        val stuck = ListenPlaybackPolicy.isPlayerStuck(false, true, true)
        assertFalse(
            ListenPlaybackPolicy.shouldReloadMedia(
                hasLoadedItem = true, playingTrackId = 9L, incomingTrackId = 9L,
                urlChanged = true, playerStuck = stuck,
            ),
        )
    }

    @Test
    fun querySignatureDifferencesAreTheSameStream() {
        val a = "https://rd.ry.mk/listen-cache/netease-1-abc.mp3"
        assertTrue(ListenPlaybackPolicy.isSameStream(a, "$a?sign=1&t=2"))
        assertTrue(ListenPlaybackPolicy.isSameStream("$a?x=1", "$a?x=2#frag"))
        assertFalse(
            ListenPlaybackPolicy.isSameStream(a, "https://music.163.com/song/media/outer/url?id=1.mp3"),
        )
        assertTrue(ListenPlaybackPolicy.isSameStream(null, null))
        assertFalse(ListenPlaybackPolicy.isSameStream(a, null))
    }

    @Test
    fun rewindToOpeningWhileDeepInSongIsIgnoredUnlessNewSession() {
        // Bad snapshot says position ~0 while we are 60s in: ignore.
        assertTrue(ListenPlaybackPolicy.isSuspiciousRewind(60_000, 0, newSession = false))
        assertTrue(ListenPlaybackPolicy.isSuspiciousRewind(30_000, 2_000, newSession = false))
        // A genuine replay / new session may restart.
        assertFalse(ListenPlaybackPolicy.isSuspiciousRewind(60_000, 0, newSession = true))
        // Still in/near the opening: normal sync.
        assertFalse(ListenPlaybackPolicy.isSuspiciousRewind(5_000, 1_000, newSession = false))
        // Mid-song target: normal seek.
        assertFalse(ListenPlaybackPolicy.isSuspiciousRewind(90_000, 40_000, newSession = false))
    }

    private fun playback(id: Long?, startedAt: Long, serverNow: Long) =
        mk.ry.redollars.net.ListenPlaybackDto(
            current = id?.let {
                mk.ry.redollars.net.ListenTrackDto(id = it, source = "netease", title = "t")
            },
            startedAtMs = startedAt,
            serverNow = serverNow,
        )

    @Test
    fun snapshotWithoutClockKeepsThePreviousClockForTheSameTrack() {
        val prev = playback(7L, startedAt = 1_000_000L, serverNow = 1_060_000L)
        val noClock = playback(7L, startedAt = 0L, serverNow = 0L)
        val (merged, at) = ListenPlaybackPolicy.mergeClock(prev, 5_000L, noClock, nowLocalMs = 9_000L)
        assertEquals(1_000_000L, merged.startedAtMs)
        assertEquals(1_060_000L, merged.serverNow)
        assertEquals("clock still refers to the old local instant", 5_000L, at)
        // Position stays ~60s instead of collapsing to 0.
        assertEquals(
            64_000L,
            mk.ry.redollars.net.ListenClock.positionMs(merged.startedAtMs, merged.serverNow, at, 9_000L),
        )
    }

    @Test
    fun snapshotWithClockOrNewTrackIsTakenAsIs() {
        val prev = playback(7L, 1_000_000L, 1_060_000L)
        val fresh = playback(7L, 1_000_000L, 1_070_000L)
        assertEquals(9_000L, ListenPlaybackPolicy.mergeClock(prev, 5_000L, fresh, 9_000L).second)
        val otherTrackNoClock = playback(8L, 0L, 0L)
        val r = ListenPlaybackPolicy.mergeClock(prev, 5_000L, otherTrackNoClock, 9_000L)
        assertEquals(0L, r.first.serverNow)
        assertEquals(9_000L, r.second)
    }
}
