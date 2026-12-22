package dev.kaiforward.app

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class UssdState(
    val slot: Int = 1,
    val id: Int? = null,
    val phase: String = "idle",
    val message: String = "",
    val busy: Boolean = false,
    val error: String? = null,
    val recovering: Boolean = false,
    val reconnecting: Boolean = false,
) {
    val open get() = phase == "waiting" || phase == "reply"
    val ready get() = id != null && !busy && !recovering && error == null
}

fun validUssd(code: String) = code.length in 1..40 && code.all { it in "0123456789*#+" }

fun relayOrigin(input: String): String? {
    val url = input.trim().toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null || url.encodedPath !in listOf("/", "/call")) return null
    return url.newBuilder().encodedPath("/").build().toString().removeSuffix("/")
}

// The relay's browser socket is independent of the authenticated SMS client.
private val relayClient by lazy {
    OkHttpClient.Builder().retryOnConnectionFailure(false).followRedirects(false)
        .pingInterval(10, TimeUnit.SECONDS).build()
}

class UssdSession(
    private val scope: CoroutineScope,
    initialOrigin: String,
    private val connect: (Request, WebSocketListener) -> WebSocket = { r, l -> relayClient.newWebSocket(r, l) },
) {
    private val origin = requireNotNull(relayOrigin(initialOrigin))
    private val mutable = MutableStateFlow(UssdState())
    val state = mutable.asStateFlow()
    private val noticeEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val notices = noticeEvents.asSharedFlow()
    private var socket: WebSocket? = null
    private var timeout: Job? = null
    private var report: JSONObject? = null
    private var pending: UssdState? = null
    private var acknowledged = false
    private var recovery: Job? = null
    private var retry: Job? = null
    private var retryDelay = 1000L
    private var problem = ""
    private var deferredFailure: UssdState? = null

    private fun disconnect() {
        timeout?.cancel()
        val previous = socket
        socket = null
        previous?.cancel()
        report = null
        deferredFailure = null
    }

    private fun recovered() {
        recovery?.cancel()
        recovery = null
        retryDelay = 1000L
        deferredFailure = null
    }

    fun hide() {
        retry?.cancel()
        recovered()
        disconnect()
        pending = null
        acknowledged = false
        mutable.value = UssdState(mutable.value.slot)
    }

    private fun fail(reason: String) {
        val unknown = pending != null
        val last = mutable.value
        hide()
        mutable.value = last.copy(busy = false, recovering = false, reconnecting = false, error = if (unknown)
            "Request outcome unknown. Reconnect and check before sending again." else reason)
    }

    fun show() {
        hide()
        openSocket()
    }

    // Reconnect only the state stream. A command may already have reached the SIM.
    private fun recover(reason: String, reconnect: Boolean = false) {
        problem = reason
        mutable.value = mutable.value.copy(busy = pending != null, recovering = true, error = null,
            reconnecting = reconnect || mutable.value.reconnecting)
        if (recovery == null) recovery = scope.launch {
            delay(20_000)
            val failure = deferredFailure
            if (failure != null && socket != null) {
                pending = null
                mutable.value = failure
                noticeEvents.tryEmit("USSD failed or timed out.")
                recovered()
                watch()
            } else fail(problem)
        }
        if (reconnect) {
            disconnect()
            acknowledged = true // The previous socket can no longer deliver its result.
            retry?.cancel()
            retry = scope.launch {
                delay(retryDelay)
                retryDelay = (retryDelay * 2).coerceAtMost(5000L)
                openSocket()
            }
        }
    }

    private fun openSocket() {
        val request = Request.Builder().url("$origin/call").header("Origin", origin).build()
        socket = connect(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                scope.launch {
                    if (socket !== webSocket) return@launch
                    try { receive(JSONObject(text)) }
                    catch (_: org.json.JSONException) { fail("Unexpected call relay response.") }
                }
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                scope.launch {
                    if (socket !== webSocket) return@launch
                    if (response?.code == 403) fail("The relay refused this host. Check the relay’s allowed hosts.")
                    else recover("Cannot reach the call relay. Check Tailscale and the relay address.", true)
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                scope.launch { if (socket === webSocket) recover("Call relay disconnected.", true) }
            }
        })
        watch()
    }

    private fun watch() {
        timeout?.cancel()
        timeout = scope.launch {
            delay(15_000)
            recover("No response from the call relay.", true)
        }
    }

    fun select(slot: Int) {
        if (slot !in 1..2 || pending != null || slot == mutable.value.slot) return
        if (socket != null && report != null) recovered()
        if (socket == null) {
            mutable.value = UssdState(slot, recovering = recovery != null)
            if (recovery == null) show()
            return
        }
        mutable.value = UssdState(slot)
        report?.let { render(it) }
    }

    private fun registered(data: JSONObject, slot: Int): Boolean {
        val slots = data.optJSONArray("slots") ?: return false
        return (0 until slots.length()).any { index ->
            val sim = slots.optJSONObject(index)
            sim?.optInt("slot") == slot && sim.optBoolean("registered")
        }
    }

    fun start(current: UssdState, slot: Int, code: String): Boolean {
        if (slot !in 1..2 || !validUssd(code) || current != mutable.value || !current.ready || current.open)
            return false
        val data = report ?: return false
        if (!registered(data, slot) || data.optJSONArray("ussd")?.optJSONObject(slot - 1)?.optInt("slot") != slot)
            return false
        select(slot)
        val selected = mutable.value
        // Never interpret a new dial string as a reply to an existing menu.
        if (selected.slot != slot || !selected.ready || selected.open) return false
        submit(selected, code)
        return true
    }

    private fun receive(data: JSONObject) {
        when (data.getString("type")) {
            "state" -> {
                report = data
                val current = mutable.value
                val other = 3 - current.slot
                if (current.id == null && !registered(data, current.slot) && registered(data, other)) {
                    mutable.value = UssdState(other)
                }
                render(data)
            }
            "result" -> {
                if (pending == null) return
                if (!data.optBoolean("ok")) {
                    if (data.optBoolean("uncertain")) {
                        acknowledged = true
                        recover("Request outcome unknown.")
                        report?.let { render(it) }
                    } else {
                        pending = null
                        recover("Cannot reach the call relay. Check Tailscale and the relay address.", reconnect = true)
                    }
                    return
                }
                acknowledged = true
                report?.let { render(it) }
            }
            else -> fail("Unexpected call relay response.")
        }
    }

    private fun render(data: JSONObject) {
        val slot = mutable.value.slot
        if (pending == null || recovery != null) watch()
        if (!data.optBoolean("phone_connected")) {
            deferredFailure = null
            recover("The relay phone is offline.")
            return
        }
        val entry = data.optJSONArray("ussd")?.optJSONObject(slot - 1)
        if (entry == null || entry.optInt("slot") != slot) {
            deferredFailure = null
            recover("USSD unavailable on this relay or phone.")
            return
        }
        val next = UssdState(slot, entry.getInt("id"), entry.getString("state"), entry.getString("message"))
        val previous = mutable.value
        val changed = pending != null && next.id != pending?.id
        if (changed && acknowledged) {
            pending = null
            watch()
        }
        val registered = registered(data, slot)
        // A modem reset can report a failed exchange before a late network reply.
        // Keep the original deadline even if the same snapshot arrives every second.
        if (next.phase == "failed" && next.message.isBlank() && entry.optInt("type", -1) == -1 &&
            (previous.open || previous.recovering || changed)) {
            deferredFailure = if (registered) next else null
            recover(if (registered) "USSD failed or timed out." else "SIM $slot is not registered.")
            return
        }
        // Some modems publish an empty termination after losing registration.
        // Keep the recovery window open for the actual carrier response.
        if (previous.recovering && previous.open && next.phase == "done" && next.message.isBlank()) {
            deferredFailure = if (registered) next.copy(phase = "failed") else null
            recover(if (registered) "USSD failed or timed out." else "SIM $slot is not registered.")
            return
        }
        deferredFailure = null
        if (!registered) {
            if (next.message.isNotBlank() || next.phase == "waiting")
                mutable.value = next.copy(busy = pending != null, recovering = true)
            recover("SIM $slot is not registered.")
            return
        }
        if (pending != null && !changed) return
        recovered()
        mutable.value = next.copy(busy = pending != null)
        // Ignore completed snapshots on initial connection and periodic refreshes.
        if (pending == null && (previous.open || previous.busy || changed)) {
            when (next.phase) {
                "done" -> noticeEvents.tryEmit(next.message.ifBlank { "Session complete" })
                "failed" -> noticeEvents.tryEmit("USSD failed or timed out.")
            }
        }
    }

    fun submit(current: UssdState, code: String?) {
        if (current != mutable.value || !current.ready || pending != null) return
        if (code == null && !current.open) return
        if (code != null && (!validUssd(code) || current.phase == "waiting")) return
        val command = JSONObject().put("type", "command").put("slot", current.slot)
            .put("action", if (code == null) "ussd-cancel" else "ussd")
        if (code != null) command.put("code", code)
        pending = current
        acknowledged = false
        mutable.value = current.copy(busy = true)
        if (socket?.send(command.toString()) != true) recover("Call relay disconnected.", true) else watch()
    }
}
