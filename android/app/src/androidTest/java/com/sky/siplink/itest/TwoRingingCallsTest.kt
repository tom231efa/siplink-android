package com.sky.siplink.itest

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.graphics.Rect
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import com.sky.siplink.core.model.CallInfo
import com.sky.siplink.core.model.CallPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Two calls that ring at once, the second beside the first (call waiting), and a call that rings
 * beside one that is up: each key answers or declines the call it is shown with, on the call
 * screen and in the notification, and the notification stays for as long as a call rings.
 */
class TwoRingingCallsTest : ScreenTestBase("tworing") {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    /** The agent's call rings, and the customer's comes in beside it: the snapshot with both. */
    private fun bothRing(): CallInfo {
        phoneCalls(AGENT, "$APP")
        awaitCall("the first call to ring") { it.phase == CallPhase.INCOMING && it.remoteAddress.startsWith("$AGENT@") }
        phoneCalls(CUSTOMER, "$APP")
        val both = awaitCall("the second call to ring beside the first") {
            it.phase == CallPhase.INCOMING && it.remoteAddress.startsWith("$AGENT@") && it.waitingCall?.address.orEmpty().startsWith("$CUSTOMER@")
        }
        assertNotEquals("The two calls are told apart", both.id, both.waitingCall!!.id)
        return both
    }

    /** The app is behind something else on a phone that is awake: a call is then announced by its notification. */
    private fun leaveTheApp() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("input keyevent KEYCODE_HOME")
    }

    /** The notification of an incoming call, while it is up. */
    private fun announcement(): Notification? = context.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.notification.channelId == INCOMING_CHANNEL }?.notification

    /** Whether the notification of an incoming call is up and names the call of [phone]. */
    private fun announces(phone: Int): Boolean =
        announcement()?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.contains("$phone@") == true

    /** Presses a key of the notification, the way the system does for the user: [extra] is the Notification.EXTRA_ of its intent. */
    private fun press(extra: String) {
        @Suppress("DEPRECATION")
        val key = announcement()!!.extras.getParcelable<PendingIntent>(extra)!!
        val options = ActivityOptions.makeBasic()
        // The system lets a key of a notification open a screen; a test has to say so for itself.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            options.pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        key.send(context, 0, null, null, null, null, options.toBundle())
    }

    private fun end() {
        onCore { engine.calls.hangUp() }
        awaitNoCall()
    }

    @Test
    fun theSlideAnswersTheFirstCallAndTheBannerDeclinesTheSecond() {
        showApp()
        register()
        val both = bothRing()
        callScreen()
        settle()

        val track = Rect().also { see(TRACK).getBoundsInScreen(it) }
        swipe(track.exactCenterX(), track.exactCenterY(), track.exactCenterX() + track.width() / 2f - END_MARGIN_PX, track.exactCenterY())
        val up = awaitCall("a call to be answered") { it.phase == CallPhase.CONNECTED }
        assertTrue("The slide of the first call answered another one: $up", up.remoteAddress.startsWith("$AGENT@"))
        assertEquals("The second call rings on beside it", both.waitingCall, up.waitingCall)
        assertNull(up.heldCall)

        val mark = phones.mark()
        tap(DECLINE_NEW)
        awaitPhoneCallReleased(CUSTOMER, mark)
        val left = awaitCall("the second call to be gone") { it.waitingCall == null }
        assertEquals("Declining the second call ended the first", CallPhase.CONNECTED, left.phase)
        assertEquals(both.id, left.id)
        end()
    }

    @Test
    fun theBannerAnswersTheSecondCallWhileTheFirstRingsOn() {
        showApp()
        register()
        val both = bothRing()
        callScreen()
        settle()

        tap(ANSWER_NEW)
        val up = awaitCall("a call to be answered") { it.phase == CallPhase.CONNECTED }
        assertEquals("The key of the banner answered another call than the one it names", both.waitingCall!!.id, up.id)
        // The first call was not answered: it rings on, in the banner now.
        val beside = awaitCall("the first call to ring beside it") { it.waitingCall != null }
        assertEquals(both.id, beside.waitingCall!!.id)
        assertNull(beside.heldCall)

        val mark = phones.mark()
        tap(DECLINE_NEW)
        awaitPhoneCallReleased(AGENT, mark)
        val left = awaitCall("the first call to be gone") { it.waitingCall == null }
        assertEquals(CallPhase.CONNECTED, left.phase)
        assertEquals(up.id, left.id)
        end()
    }

    @Test
    fun aKeyOfACallThatIsGoneTakesNoOtherCall() {
        register()
        val both = bothRing()
        val second = both.waitingCall!!
        val mark = phones.mark()
        onCore { engine.calls.decline(second.id) }
        awaitPhoneCallReleased(CUSTOMER, mark)
        awaitCall("the first call to ring alone") { it.phase == CallPhase.INCOMING && it.waitingCall == null }

        // What was shown for the second call may still be pressed: it is for that call, which is gone.
        onCore { engine.calls.answer(id = second.id) }
        onCore { engine.calls.decline(second.id) }
        never("a key of the call that is gone took the one that rings", QUIET_WINDOW_MS) {
            call()?.phase != CallPhase.INCOMING || !phoneHasCall(AGENT)
        }
        // A key that names no call is for the one that rings.
        onCore { engine.calls.answer() }
        assertEquals(both.id, awaitConnected("$AGENT").id)
        end()
    }

    @Test
    fun theNotificationStaysWhileACallRingsBesideTheOneThatIsUp() {
        assumeTrue("The keys of a call notification are read from it since Android 12", Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        leaveTheApp()
        register()
        dial("$AGENT")
        val first = awaitConnected("$AGENT")
        phoneCalls(CUSTOMER, "$APP")
        awaitCall("the second call to wait") { it.waitingCall != null }
        await("the second call to be announced") { announces(CUSTOMER) }

        // The sound of the first call runs again (held and taken back): the core reports the call as up once more.
        onCore { engine.calls.toggleHold() }
        awaitCall("the first call on hold") { it.phase == CallPhase.HELD }
        onCore { engine.calls.toggleHold() }
        awaitCall("the first call back") { it.phase == CallPhase.CONNECTED }
        never("the notification of the call that still rings went", QUIET_WINDOW_MS) { !announces(CUSTOMER) }

        // Its Decline key is for the call it names.
        val mark = phones.mark()
        press(Notification.EXTRA_DECLINE_INTENT)
        awaitPhoneCallReleased(CUSTOMER, mark)
        await("the notification to go with the call") { announcement() == null }
        val left = awaitCall("the second call to be gone") { it.waitingCall == null }
        assertEquals(CallPhase.CONNECTED, left.phase)
        assertEquals(first.id, left.id)
        end()
    }

    @Test
    fun theNotificationNamesTheCallLeftRingingAndItsKeyAnswersIt() {
        assumeTrue("The keys of a call notification are read from it since Android 12", Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        leaveTheApp()
        register()
        val both = bothRing()
        await("the call that came in last to be announced") { announces(CUSTOMER) }

        // The second caller gives up: the first call rings on, and is the one announced from now on.
        val leg = phones.list("CoreShowChannels").map { it["Channel"].orEmpty() }.first { it.startsWith("PJSIP/as-$CUSTOMER-") }
        phones.command("channel request hangup $leg")
        awaitCall("the first call to ring alone") { it.phase == CallPhase.INCOMING && it.waitingCall == null }
        await("the call left ringing to be announced") { announces(AGENT) }
        never("the notification went although a call rings", QUIET_WINDOW_MS) { !announces(AGENT) }

        // Its Answer key goes through the call screen, and answers the call it names.
        press(Notification.EXTRA_ANSWER_INTENT)
        assertEquals(both.id, awaitConnected("$AGENT").id)
        await("the notification to go once no call rings") { announcement() == null }
        end()
    }

    private companion object {
        const val TRACK = "来电：向右滑动接听，向左滑动挂断"
        const val DECLINE_NEW = "拒绝新来电"
        const val ANSWER_NEW = "保留当前通话并接听"

        /** The channel of the notifications of incoming calls (CallNotifier). */
        const val INCOMING_CHANNEL = "incoming_call"

        /** The finger stops this far before the end of the track. */
        const val END_MARGIN_PX = 20f
    }
}
