package com.sky.siplink.core.logic

import com.sky.siplink.core.model.FeatureCodes
import com.sky.siplink.core.model.Phrase
import com.sky.siplink.core.model.SupervisionMode
import com.sky.siplink.zh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRulesTest {
    private val codes = FeatureCodes()

    @Test
    fun `a call is answered by itself only with no other call and no room`() {
        assertTrue(CallRules.mayAnswerByItself(otherCallUp = false, roomOpen = false))
        assertFalse("Next to a call, held or not", CallRules.mayAnswerByItself(otherCallUp = true, roomOpen = false))
        assertFalse("Into the room", CallRules.mayAnswerByItself(otherCallUp = false, roomOpen = true))
    }

    @Test
    fun `an answer is for the call it names and for no other`() {
        // Two calls ring at once: the first is the current one, the second waits beside it.
        assertEquals("The key of the first call", 7L, CallRules.ringingMeant(7, listOf(7, 8)))
        assertEquals("The key of the call that waits", 8L, CallRules.ringingMeant(8, listOf(7, 8)))
        assertNull("The call it was shown for is gone, another one rings", CallRules.ringingMeant(7, listOf(8)))
        assertNull(CallRules.ringingMeant(7, emptyList()))
    }

    @Test
    fun `an answer that names no call is for the current one, else for the one that waits`() {
        assertEquals("Both ring", 7L, CallRules.ringingMeant(null, listOf(7, 8)))
        assertEquals("The current call is up and the other one waits", 8L, CallRules.ringingMeant(null, listOf(8)))
        assertNull(CallRules.ringingMeant(null, emptyList()))
    }

    @Test
    fun `a supervised call or a transfer under way keeps the calls out of the room`() {
        assertNull(zh(CallRules.roomRefusal(supervised = false, transferring = false)?.let { Phrase.of(it) }))
        assertEquals("监听通话不能加入会议室", zh(CallRules.roomRefusal(supervised = true, transferring = false)?.let { Phrase.of(it) }))
        assertEquals("监听通话不能加入会议室", zh(CallRules.roomRefusal(supervised = true, transferring = true)?.let { Phrase.of(it) }))
        assertEquals("转接进行中", zh(CallRules.roomRefusal(supervised = false, transferring = true)?.let { Phrase.of(it) }))
    }

    @Test
    fun `supervision and force hang up codes are not called into the room`() {
        for (code in listOf(codes.listen, codes.whisper, codes.barge, codes.forceHangUp)) {
            assertEquals(code, "监听通话不能加入会议室", zh(CallRules.memberRefusal("${code}1005", codes)?.let { Phrase.of(it) }))
        }
        assertNull(zh(CallRules.memberRefusal("1005", codes)?.let { Phrase.of(it) }))
        assertNull("Intercom into the room is fine", zh(CallRules.memberRefusal("${codes.intercom}1005", codes)?.let { Phrase.of(it) }))
        assertNull(zh(CallRules.memberRefusal("sip:1005@pbx.example", codes)?.let { Phrase.of(it) }))
        assertEquals("监听通话不能加入会议室", zh(CallRules.memberRefusal("sip:${codes.barge}1005@pbx.example", codes)?.let { Phrase.of(it) }))
        // Escaped as a URI may carry it, the PBX still gets the code.
        assertEquals("监听通话不能加入会议室", zh(CallRules.memberRefusal("sip:%2A911005@pbx.example", codes)?.let { Phrase.of(it) }))
        assertEquals("监听通话不能加入会议室", zh(CallRules.memberRefusal("sip:%2a%39%311005@pbx.example", codes)?.let { Phrase.of(it) }))
    }

    @Test
    fun `the keys of a supervision mode go to the supervised call alone while its sound runs`() {
        assertTrue(CallRules.supervisionKeysGo(supervised = true, streaming = true, roomOpen = false))
        assertFalse("Not a supervised call", CallRules.supervisionKeysGo(supervised = false, streaming = true, roomOpen = false))
        assertFalse("On hold", CallRules.supervisionKeysGo(supervised = true, streaming = false, roomOpen = false))
        assertFalse("In the room", CallRules.supervisionKeysGo(supervised = true, streaming = true, roomOpen = true))
    }

    @Test
    fun `the mode shown changes with a key only where the key goes out as a mode key`() {
        val listen = SupervisionMode.LISTEN
        assertEquals(SupervisionMode.BARGE, CallRules.modeAfterKey(listen, '6', streaming = true, roomOpen = false))
        assertEquals("Not a mode key", listen, CallRules.modeAfterKey(listen, '1', streaming = true, roomOpen = false))
        assertEquals("On hold or still being set up", listen, CallRules.modeAfterKey(listen, '6', streaming = false, roomOpen = false))
        assertEquals("Next to the room", listen, CallRules.modeAfterKey(listen, '6', streaming = true, roomOpen = true))
        assertNull("Not a supervised call", CallRules.modeAfterKey(null, '6', streaming = true, roomOpen = false))
    }

    @Test
    fun `mode keys typed on the keypad of a supervised call switch the mode shown`() {
        assertEquals(SupervisionMode.LISTEN, CallRules.supervisionModeOf('4'))
        assertEquals(SupervisionMode.WHISPER, CallRules.supervisionModeOf('5'))
        assertEquals(SupervisionMode.BARGE, CallRules.supervisionModeOf('6'))
        assertNull(CallRules.supervisionModeOf('1'))
        assertNull(CallRules.supervisionModeOf('#'))
    }

    @Test
    fun `ending the room for everyone is asked for again once more than one member is in it`() {
        assertFalse(CallRules.confirmRoomEnd(0))
        assertFalse(CallRules.confirmRoomEnd(1))
        assertTrue(CallRules.confirmRoomEnd(2))
        assertTrue(CallRules.confirmRoomEnd(RoomRules.LIMIT))
    }

    @Test
    fun `the end of a room shows at once unless a call waits next to it`() {
        assertTrue(CallRules.showsRoomEndAtOnce(callWaiting = false))
        assertFalse("The waiting call takes the screen once the room is closed", CallRules.showsRoomEndAtOnce(callWaiting = true))
    }

    @Test
    fun `an end counts from when it was shown`() {
        assertEquals("Shown now: the whole time", 1400L, CallRules.endLingerMs(shownAt = null, now = 5_000, lingerMs = 1400))
        assertEquals("Shown 400 ms ago: the rest", 1000L, CallRules.endLingerMs(shownAt = 4_600, now = 5_000, lingerMs = 1400))
        assertEquals("Over while the calls went down: none", 0L, CallRules.endLingerMs(shownAt = 1_000, now = 5_000, lingerMs = 1400))
        assertEquals(0L, CallRules.endLingerMs(shownAt = 3_600, now = 5_000, lingerMs = 1400))
    }

    @Test
    fun `an end shown ahead of a room that does not close is given up after its time`() {
        assertFalse("Not shown ahead", CallRules.roomEndGivenUp(shownAt = null, now = 20_000, roomOpen = true, giveUpMs = 10_000))
        assertFalse("Still within its time", CallRules.roomEndGivenUp(shownAt = 1_000, now = 10_999, roomOpen = true, giveUpMs = 10_000))
        assertTrue("Time is up, the room still open", CallRules.roomEndGivenUp(shownAt = 1_000, now = 11_000, roomOpen = true, giveUpMs = 10_000))
        assertFalse("The room closed", CallRules.roomEndGivenUp(shownAt = 1_000, now = 11_000, roomOpen = false, giveUpMs = 10_000))
    }
}
