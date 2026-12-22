package dev.kaiforward.app

import java.io.IOException
import kotlinx.coroutines.test.*
import kotlinx.coroutines.launch
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class UssdSessionTest {
    private class Socket(val req: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<JSONObject>()
        override fun request() = req
        override fun queueSize() = 0L
        override fun send(text: String) = sent.add(JSONObject(text))
        override fun send(bytes: ByteString) = error("Unexpected audio")
        override fun close(code: Int, reason: String?) = true
        override fun cancel() {}
        fun frame(text: String) = listener.onMessage(this, text)
        fun status(id: Int, phase: String, registered: Boolean = true, message: String = "Menu $id") = frame("""{"type":"state","phone_connected":true,
            "slots":[{"slot":1,"registered":false},{"slot":2,"registered":$registered}],
            "ussd":[null,{"slot":2,"id":$id,"state":"$phase","message":"$message"}]}""")
    }

    @Test fun followsMenuAndCancelsOnceOnSelectedSim() = runTest {
        lateinit var socket: Socket
        val session = UssdSession(this, "https://relay.example:8443") { r, l -> Socket(r, l).also { socket = it } }
        session.show()
        assertEquals("https://relay.example:8443/call", socket.req.url.toString())
        assertEquals("https://relay.example:8443", socket.req.header("Origin"))
        assertNull(socket.req.header("Authorization"))
        socket.status(0, "idle")
        runCurrent()
        assertTrue(session.state.value.ready)
        val idle = session.state.value
        assertFalse(session.start(idle, 1, "*123#"))
        assertTrue(session.start(idle, 2, "*123#"))
        session.submit(idle, "*123#")
        assertEquals(1, socket.sent.size)
        val start = socket.sent.single()
        assertEquals("command", start.getString("type"))
        assertEquals("ussd", start.getString("action"))
        assertEquals("*123#", start.getString("code"))
        assertEquals(2, start.getInt("slot"))
        socket.frame("""{"type":"result","ok":true}""")
        socket.status(0, "idle")
        runCurrent()
        assertTrue(session.state.value.busy)
        socket.status(2, "reply")
        runCurrent()
        assertEquals("Menu 2", session.state.value.message)
        session.submit(session.state.value, "1")
        assertEquals("1", socket.sent.last().getString("code"))
        socket.status(3, "waiting")
        socket.frame("""{"type":"result","ok":true}""")
        runCurrent()
        session.submit(session.state.value, null)
        assertEquals("ussd-cancel", socket.sent.last().getString("action"))
        socket.frame("""{"type":"result","ok":true}""")
        socket.status(4, "cancelled")
        runCurrent()
        assertEquals("cancelled", session.state.value.phase)
        session.hide()
    }

    @Test fun picksOtherSimAndNeverDialsIntoAnExistingMenu() = runTest {
        lateinit var socket: Socket
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { socket = it } }
        session.show()
        socket.frame("""{"type":"state","phone_connected":true,
            "slots":[{"slot":1,"registered":true},{"slot":2,"registered":true}],
            "ussd":[{"slot":1,"id":1,"state":"idle","message":""},
                    {"slot":2,"id":2,"state":"idle","message":""}]}""")
        runCurrent()
        assertTrue(socket.sent.isEmpty())
        assertTrue(session.start(session.state.value, 2, "*123#"))
        assertEquals(2, socket.sent.single().getInt("slot"))
        socket.frame("""{"type":"result","ok":true}""")
        socket.status(3, "reply")
        runCurrent()
        assertFalse(session.start(session.state.value, 2, "*777#"))
        assertEquals(1, socket.sent.size)
        session.hide()
    }

    @Test fun refusalReconnectsWithoutResendingAndCompletionIsShownOnce() = runTest {
        val sockets = mutableListOf<Socket>()
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { sockets.add(it) } }
        val notices = mutableListOf<String>()
        backgroundScope.launch { session.notices.collect { notices.add(it) } }
        session.show()
        session.select(2)
        val old = sockets.single()
        old.status(1, "done")
        runCurrent()
        session.submit(session.state.value, "*123#")
        old.frame("""{"type":"result","ok":false}""")
        runCurrent()
        assertTrue(session.state.value.reconnecting)
        assertFalse(session.state.value.ready)
        assertNull(session.state.value.error)
        advanceTimeBy(1100)
        val current = sockets.last()
        current.status(1, "done")
        runCurrent()
        assertTrue(session.state.value.ready)
        assertFalse(session.state.value.reconnecting)
        assertTrue(notices.isEmpty())
        assertEquals(1, sockets.sumOf { it.sent.size })
        session.submit(session.state.value, "*123#")
        current.status(2, "done", message = "Balance")
        runCurrent()
        current.frame("""{"type":"result","ok":true}""")
        current.status(2, "done", message = "Balance")
        runCurrent()
        assertEquals(listOf("Balance"), notices)
        session.submit(session.state.value, "*123#")
        current.frame("""{"type":"result","ok":true}""")
        repeat(2) { current.status(3, "failed") }
        runCurrent()
        assertEquals(listOf("Balance", "USSD failed or timed out."), notices)
        session.hide()
    }

    @Test fun lostResponseAndReconnectNeverResend() = runTest {
        val sockets = mutableListOf<Socket>()
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { sockets.add(it) } }
        session.show()
        session.select(2)
        val old = sockets.single()
        old.status(0, "idle")
        runCurrent()
        session.submit(session.state.value, "*123#")
        old.listener.onFailure(old, IOException(), null)
        runCurrent()
        assertNull(session.state.value.error)
        assertTrue(session.state.value.recovering)
        advanceTimeBy(1100)
        assertEquals(2, sockets.size)
        sockets.last().status(0, "idle")
        runCurrent()
        assertFalse(session.state.value.ready)
        sockets.last().status(2, "done")
        old.status(0, "idle")
        runCurrent()
        assertEquals("done", session.state.value.phase)
        assertEquals(1, sockets.sumOf { it.sent.size })
        advanceTimeBy(16_000)
        assertFalse(session.state.value.ready)
    }

    @Test fun emptyTerminationAfterRadioResetDoesNotReportSuccess() = runTest {
        lateinit var socket: Socket
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { socket = it } }
        val notices = mutableListOf<String>()
        backgroundScope.launch { session.notices.collect { notices.add(it) } }
        session.show()
        socket.status(103, "done", message = "")
        runCurrent()
        assertTrue(session.start(session.state.value, 2, "*247#"))
        socket.frame("""{"type":"result","ok":false,"result":-1,"uncertain":true}""")
        socket.status(104, "waiting", message = "")
        runCurrent()
        socket.status(105, "failed", false, "")
        advanceTimeBy(6000)
        socket.status(105, "failed", true, "")
        socket.status(107, "done", true, "")
        runCurrent()
        assertTrue(session.state.value.recovering)
        assertTrue(notices.isEmpty())
        advanceTimeBy(10000)
        socket.status(107, "done", true, "")
        advanceTimeBy(4100)
        assertEquals(listOf("USSD failed or timed out."), notices)
        assertTrue(session.state.value.ready)
        assertEquals(1, socket.sent.size)
        session.hide()
    }

    @Test fun transientSimFailureKeepsMenuAndAcceptsLateReply() = runTest {
        lateinit var socket: Socket
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { socket = it } }
        session.show()
        session.select(2)
        socket.status(1, "reply")
        runCurrent()
        session.submit(session.state.value, "1")
        socket.frame("""{"type":"result","ok":true}""")
        socket.status(2, "waiting", message = "")
        socket.status(3, "failed", false, "")
        runCurrent()
        assertNull(session.state.value.error)
        assertTrue(session.state.value.recovering)
        socket.status(3, "failed", true, "")
        advanceTimeBy(12_000)
        assertEquals("waiting", session.state.value.phase)
        socket.status(4, "reply", false)
        runCurrent()
        assertEquals("Menu 4", session.state.value.message)
        assertFalse(session.state.value.ready)
        socket.status(4, "reply")
        runCurrent()
        assertTrue(session.state.value.ready)
        assertEquals(1, socket.sent.size)
        session.hide()
    }

    @Test fun uncertainResultAndBriefOfflineRecoverWithoutReplay() = runTest {
        lateinit var socket: Socket
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { socket = it } }
        session.show()
        session.select(2)
        socket.status(1, "reply")
        runCurrent()
        session.submit(session.state.value, "1")
        socket.frame("""{"type":"state","phone_connected":false}""")
        socket.frame("""{"type":"result","ok":false,"uncertain":true}""")
        runCurrent()
        assertNull(session.state.value.error)
        assertEquals("Menu 1", session.state.value.message)
        assertFalse(session.state.value.ready)
        socket.status(2, "done")
        runCurrent()
        assertTrue(session.state.value.ready)
        assertEquals("Menu 2", session.state.value.message)
        assertEquals(1, socket.sent.size)
        session.hide()
    }

    @Test fun persistentOutageHasBoundedGraceAndHideStopsReconnects() = runTest {
        val sockets = mutableListOf<Socket>()
        val session = UssdSession(this, "https://relay.example") { r, l -> Socket(r, l).also { sockets.add(it) } }
        session.show()
        session.select(2)
        repeat(21) {
            sockets.first().status(0, "idle", false)
            advanceTimeBy(1000)
        }
        assertTrue(session.state.value.error!!.contains("not registered"))
        session.show()
        sockets.last().listener.onFailure(sockets.last(), IOException(), null)
        runCurrent()
        session.hide()
        advanceTimeBy(60_000)
        assertEquals(2, sockets.size)
    }

    @Test fun checksAddressAndCodeLimits() {
        assertEquals("https://relay.example", relayOrigin("https://relay.example/call"))
        for (invalid in listOf("http://relay.example", "https://user:pass@relay.example", "https://relay.example/?token=x"))
            assertNull(relayOrigin(invalid))
        assertTrue(validUssd("*123#+"))
        assertTrue(validUssd("1".repeat(40)))
        for (invalid in listOf("", "1".repeat(41), "1 2", "1\n", "abc", "١")) assertFalse(validUssd(invalid))
    }
}
