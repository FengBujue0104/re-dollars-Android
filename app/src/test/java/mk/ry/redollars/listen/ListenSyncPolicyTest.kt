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

        val huge = decide(10_000, 10_000 + 10_001, buffering = true)
        assertEquals(SyncAction.SEEK, huge.action)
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
        assertFalse("gives up after the cap", ListenPlaybackPolicy.shouldRecoverPlayback(ListenPlaybackPolicy.RECOVER_MAX_ATTEMPTS, 60_000L))
    }
}
