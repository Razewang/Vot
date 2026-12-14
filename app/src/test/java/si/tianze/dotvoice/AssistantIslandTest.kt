package si.tianze.dotvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantIslandTest : LocalizedTest() {
    @Test
    fun officialWakeUsesOrbEvenWhenNotificationCarriesIslandState() {
        for (phase in listOf(CallPhase.CONNECTING, CallPhase.LISTENING)) {
            for (muted in listOf(false, true)) {
                val call = CallUiState(phase, muted = muted, island = IslandStatus.CUSTOM)
                assertEquals(OfficialOverlay.ORB, call.officialOverlay(false))
                assertEquals(OfficialOverlay.ISLAND, call.officialOverlay(true))
            }
        }
    }

    @Test
    fun endedOfficialCallDismissesBothPresentations() {
        for (phase in listOf(CallPhase.IDLE, CallPhase.ERROR, CallPhase.STOPPING)) {
            for (island in listOf(true, false)) {
                assertEquals(OfficialOverlay.NONE, CallUiState(phase).officialOverlay(island))
            }
        }
    }

    @Test
    fun onlyNewReadyAssistantCallsMayRequestPromotion() {
        assertEquals(IslandStatus.REQUESTED, islandOnWake(true, IslandStyle.SYSTEM, true, false) { IslandAccess.AVAILABLE })
        assertEquals(IslandStatus.CUSTOM, islandOnWake(true, IslandStyle.CUSTOM, true, false) { error("no promotion") })
        for (style in IslandStyle.entries) {
            assertEquals(IslandStatus.OFF, islandOnWake(false, style, true, false) { error("opted out") })
            assertEquals(IslandStatus.OFF, islandOnWake(true, style, false, false) { error("needs setup") })
            assertEquals(IslandStatus.OFF, islandOnWake(true, style, true, true) { error("already in a call") })
        }
        for (blocked in IslandAccess.entries - IslandAccess.AVAILABLE) {
            assertEquals(IslandStatus.OFF, islandOnWake(true, IslandStyle.SYSTEM, true, false) { blocked })
        }
    }

    @Test
    fun oneConnectingNoticeCoversTheWholeHandshake() {
        val starting = CallUiState(CallPhase.AUTHORIZING, island = IslandStatus.REQUESTED)
        val notice = starting.notice()
        assertEquals(IslandChip.CONNECTING, notice.chip)
        assertNull(notice.muteAction)
        for (phase in CallPhase.entries.filter { it.isConnecting }) {
            assertEquals(notice, starting.copy(phase = phase, island = IslandStatus.PROMOTED).notice())
        }
    }

    @Test
    fun chipAndMuteActionTrackBothSidesOfTheConversation() {
        val listening = CallUiState(CallPhase.LISTENING, island = IslandStatus.PROMOTED)
        val speaking = listening.copy(phase = CallPhase.SPEAKING)
        assertEquals(CallNotice("可以说话了", IslandChip.LISTENING, true), listening.notice())
        assertEquals(CallNotice("麦克风已静音", IslandChip.MUTED, false), listening.copy(muted = true).notice())
        assertEquals(CallNotice("Dot 正在回复", IslandChip.SPEAKING, true), speaking.notice())
        assertEquals(CallNotice("Dot 正在回复 · 麦克风已静音", IslandChip.SPEAKING, false), speaking.copy(muted = true).notice())
        assertEquals(CallNotice("正在挂断", IslandChip.STOPPING, null), speaking.copy(phase = CallPhase.STOPPING).notice())
    }

    @Test
    fun normalCallsFallbackAndTerminalStatesDoNotRequestPromotion() {
        for (phase in CallPhase.entries) {
            val normal = CallUiState(phase, message = "private", inputName = "headset")
            assertEquals(CallNotice(normal.statusTitle, null, null), normal.notice())
            if (!normal.active) assertNull(normal.copy(island = IslandStatus.PROMOTED).notice().chip)
        }
    }

    @Test
    fun launchCardFollowsPromotionAndDoesNotHideFailures() {
        val connecting = CallUiState(CallPhase.JOINING, island = IslandStatus.REQUESTED)
        val ready = connecting.copy(phase = CallPhase.LISTENING)
        assertEquals(IslandLaunch.VERIFYING, connecting.islandLaunch)
        assertEquals(IslandLaunch.VERIFYING, ready.islandLaunch)
        assertEquals(IslandLaunch.CONNECTING, connecting.copy(island = IslandStatus.PROMOTED).islandLaunch)
        assertEquals(IslandLaunch.SHOW_ORB, ready.copy(island = IslandStatus.OFF).islandLaunch)
        assertEquals(IslandLaunch.SHOW_ORB, CallUiState(CallPhase.ERROR).islandLaunch)
        assertEquals(IslandLaunch.DISMISS, CallUiState().islandLaunch)
        assertEquals(IslandLaunch.DISMISS, connecting.copy(phase = CallPhase.STOPPING).islandLaunch)
    }

    @Test
    fun connectionTimingIsBoundedAndReadyTimerSurvivesAReply() {
        val ready = CallUiState(CallPhase.LISTENING, island = IslandStatus.PROMOTED)
        assertEquals(IslandLaunch.READY, ready.islandLaunch)
        assertEquals(ready.islandLaunch, ready.copy(phase = CallPhase.SPEAKING, muted = true).islandLaunch)
        assertEquals(2_000L, ready.islandLaunch.remainingMs(200))
        assertEquals(1_250L, ready.islandLaunch.remainingMs(1_650))
        assertEquals(500L, ready.islandLaunch.remainingMs(4_000))
        assertEquals(0L, ready.islandLaunch.remainingMs(5_000))
        assertEquals(4_000L, IslandLaunch.CONNECTING.remainingMs(500))
    }

    @Test
    fun listeningAndReplyKeepDotBrandingAndMuteRemainsExplicit() {
        assertEquals(R.drawable.ic_island_dot, IslandChip.LISTENING.icon)
        assertEquals(R.drawable.ic_island_dot_reply, IslandChip.SPEAKING.icon)
        assertEquals(R.drawable.ic_island_muted, IslandChip.MUTED.icon)
    }

    @Test
    fun onlyLiveIslandCallsCanReopenWithoutDialing() {
        for (phase in CallPhase.entries) {
            val state = CallUiState(phase = phase)
            assertFalse(state.canReopenIsland)
            val ongoing = phase.isConnecting || phase.inConversation
            assertEquals(ongoing, state.copy(island = IslandStatus.REQUESTED).canReopenIsland)
            assertEquals(ongoing, state.copy(island = IslandStatus.PROMOTED, muted = true).canReopenIsland)
            assertEquals(ongoing, state.copy(island = IslandStatus.CUSTOM).canReopenIsland)
        }
    }

    @Test
    fun manualReopenKeepsOneTimerAcrossConnectionAndReplies() {
        assertEquals(5_000L, IslandLaunch.CONNECTING.remainingMs(0, reopened = true))
        assertEquals(3_000L, IslandLaunch.READY.remainingMs(2_000, reopened = true))
        assertEquals(0L, IslandLaunch.READY.remainingMs(6_000, reopened = true))
    }

    @Test
    fun systemPreviewIndicatesHowToReopenAndPreservesMuteWhileReplying() {
        val replying = CallUiState(phase = CallPhase.SPEAKING, island = IslandStatus.PROMOTED)
        assertEquals("点按展开语音球", replying.notice().islandHint)
        assertEquals("麦克风已静音 · 点按展开语音球", replying.copy(muted = true).notice().islandHint)
    }

    @Test
    fun customIslandDoesNotWaitForPromotionAndRetainsOrdinaryControls() {
        val state = CallUiState(CallPhase.JOINING, island = IslandStatus.CUSTOM)
        assertEquals(IslandLaunch.CONNECTING, state.islandLaunch)
        val listening = state.copy(phase = CallPhase.LISTENING)
        assertEquals(IslandLaunch.READY, listening.islandLaunch)
        assertTrue(listening.notice().custom)
        assertEquals(true, listening.notice().muteAction)
        assertEquals(false, listening.copy(muted = true).notice().muteAction)
        assertFalse(listening.copy(island = IslandStatus.PROMOTED).notice().custom)
    }

    @Test
    fun autoShrinksOnlyAfterListeningSettles() {
        for (chip in IslandChip.entries) {
            assertTrue(IslandSize.AUTO.showLabel(chip, settled = false))
            assertEquals(chip != IslandChip.LISTENING, IslandSize.AUTO.showLabel(chip, settled = true))
            assertTrue(IslandSize.LARGE.showLabel(chip, settled = true))
            assertFalse(IslandSize.SMALL.showLabel(chip, settled = false))
        }
    }

    @Test
    fun redmiChipLeavesCameraClearInBothSizes() {
        for (large in listOf(true, false)) {
            val box = placeIsland(1280, 3.25f, 152, 152, 605, 675, large, false)
            assertEquals(box, placeIsland(1280, 3.25f, 0, 152, 605, 675, large, false))
            val icon = box.left + box.iconCenter
            assertTrue(icon + 39 < 605 || icon - 39 > 675)
            assertTrue(box.top >= 0 && box.top + box.height <= 152)
            assertEquals(large, box.textCenter != null)
            if (large) assertTrue(box.left + checkNotNull(box.textCenter) - 69 > 675)
        }
    }

    @Test
    fun offsetNotchAndManualAvoidanceMoveBelowTheBar() {
        val side = placeIsland(1080, 3f, 100, 110, 40, 150, true, false)
        assertTrue(side.top > 110)
        val manual = placeIsland(1280, 3.25f, 152, 152, 605, 675, false, true)
        assertTrue(manual.top > 152)
        val flat = placeIsland(1280, 3.25f, 138, 0, 0, 0, false, false)
        assertEquals(640, flat.left + flat.iconCenter)
        assertTrue(flat.top + flat.height <= 138)
    }

    @Test
    fun compactChipFitsBesideRedmiHotspotWhileWideChipMovesDown() {
        val small = placeIsland(1280, 3.25f, 0, 152, 605, 675, false, false, hotspot = true)
        assertTrue(small.left > 320 && small.left + small.width < 468)
        assertTrue(small.top + small.height <= 152)
        val wide = placeIsland(1280, 3.25f, 0, 152, 605, 675, true, false, hotspot = true)
        assertTrue(wide.top > 152)
        val narrow = placeIsland(1080, 3.25f, 0, 152, 505, 575, false, false, hotspot = true)
        assertTrue(narrow.top > 152)
    }
}
