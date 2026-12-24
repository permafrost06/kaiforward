package dev.kaiforward.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ViewerState(
    val connected: Boolean = false,
    val conversations: List<Conversation> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    val contactsAllowed: Boolean = false,
    val busy: Boolean = false,
    val cursor: String? = null,
    val error: String? = null,
    val refreshedAt: Long? = null,
    val readStatus: MessageReadStatus = MessageReadStatus(),
)

class MessagesViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = MessageRepository(application)
    private val readStore = MessageReadStore(application)
    private var viewerActive = false
    private val relayPrefs = application.getSharedPreferences("sms-phone", android.content.Context.MODE_PRIVATE)
    private val sending = SmsSending(viewModelScope, onSent = { refresh(); thread.refresh() },
        onTrack = { id, slot -> check(relayPrefs.edit().putString("request", id).putInt("slot", slot).commit()) },
        onForget = { relayPrefs.edit().remove("request").remove("slot").apply() },
        restoredRequest = relayPrefs.getString("request", null)?.let { it to relayPrefs.getInt("slot", 1) })
    val sendingState = sending.state
    val ussd = UssdSession(viewModelScope, "https://pandora.tailcf48c.ts.net:9443")
    private val connection get() = Connection(BuildConfig.RECEIVER_URL, AppCredential.token(getApplication()))
    private var contactsJob: Job? = null
    private val mutable = MutableStateFlow(ViewerState(connected = connection.token.isNotEmpty(), contactsAllowed = repository.hasContactsPermission(), readStatus = readStore.load()))
    private val readListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        mutable.update { it.copy(readStatus = readStore.load()) }
    }
    val state = mutable.asStateFlow()
    private val search = MessageSearch(viewModelScope,
        fetch = { query, cursor -> repository.search(connection, query, cursor) },
        names = repository::names, errorText = ::errorText)
    val searchState = search.state
    private val thread = MessageThread(viewModelScope,
        fetch = { key, cursor -> repository.thread(connection, key, cursor) },
        errorText = ::errorText, onOpened = { key, syncedAt ->
            updateReadStatus { if (viewerActive) it.opened(key, syncedAt) else it.initialize(syncedAt) }
        })
    val threadState = thread.state
    fun openThread(key: String?, selectedMessage: String?) = thread.open(key, selectedMessage)
    fun moreThreadMessages() = thread.moreOrRetry()
    fun refreshThread() = thread.refresh()

    fun search(query: String) = search.query(query)
    fun moreSearchResults() = search.moreOrRetry()
    init {
        readStore.observe(readListener)
        // Retire editable connection values from earlier versions, preserving SMS tracking.
        application.getSharedPreferences("connection", android.content.Context.MODE_PRIVATE).edit().clear().apply()
        relayPrefs.edit().remove("endpoint").apply()
        refresh()
        reconnectSending()
    }
    fun saveToken(token: String) {
        AppCredential.save(getApplication(), token)
        mutable.update { ViewerState(connected = true, contactsAllowed = repository.hasContactsPermission(), readStatus = readStore.load()) }
        refresh()
        reconnectSending()
    }
    fun reconnectSending() { if (connection.token.isNotEmpty()) sending.connect(BuildConfig.SMS_URL, connection.token) }
    fun setSendingActive(active: Boolean) {
        sending.setActive(active)
        viewerActive = active
        val current = thread.state.value
        if (active && current.conversation != null && current.syncedAt != null) {
            updateReadStatus { it.opened(current.conversation, current.syncedAt) }
        }
    }
    private fun updateReadStatus(change: (MessageReadStatus) -> MessageReadStatus) {
        val updated = readStore.update(change)
        mutable.update { it.copy(readStatus = updated) }
    }

    fun blockNumbers(keys: Set<String>) {
        val conversations = mutable.value.conversations
        updateReadStatus { it.blockNumbers(keys, conversations) }
    }

    fun setBlocked(key: String, block: Boolean) {
        if (block) blockNumbers(setOf(key))
        else updateReadStatus { it.copy(blocked = it.blocked - key) }
    }

    fun sendSms(number: String, text: String, slot: Int) = sending.send(number, text, slot)
    override fun onCleared() { ussd.hide(); readStore.stopObserving(readListener); sending.close(); super.onCleared() }

    fun refresh() = load(false)
    fun loadOlder() {
        val current = mutable.value
        if (current.cursor != null || current.error != null) load(current.cursor != null)
    }
    private fun load(older: Boolean) {
        val current = connection
        if (current.token.isEmpty()) return
        if (mutable.value.busy) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true, error = null) }
            try {
                val page = repository.conversations(current, if (older) mutable.value.cursor else null)
                val syncedAt = checkNotNull(page.syncedAt) { "Deploy the updated receiver to enable local read status." }
                updateReadStatus { it.synced(syncedAt) }
                mutable.update {
                    // Refresh restarts both the conversation list and its pagination chain.
                    it.copy(connected = true, conversations = if (older) mergeConversations(it.conversations, page.conversations) else page.conversations, cursor = page.cursor,
                        refreshedAt = System.currentTimeMillis())
                }
                resolveContacts()
            } catch (error: Exception) { failure(error) }
            finally { mutable.update { it.copy(busy = false) } }
        }
    }
    fun resolveContacts() {
        contactsJob?.cancel()
        val allowed = repository.hasContactsPermission()
        mutable.update { it.copy(contactsAllowed = allowed, names = if (allowed) it.names else emptyMap()) }
        contactsJob = viewModelScope.launch {
            try {
                val names = repository.names(mutable.value.conversations.map(Conversation::number))
                mutable.update { it.copy(names = names) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                mutable.update { it.copy(names = emptyMap()) }
            }
        }
    }
    fun clearError() { mutable.update { it.copy(error = null) } }
    private fun failure(error: Exception) {
        if (error is CancellationException) throw error
        mutable.update { it.copy(connected = false, error = errorText(error)) }
    }

    private fun errorText(error: Exception): String = when (error) {
            is java.net.UnknownHostException -> "Cannot reach the receiver. Check the address and your internet connection."
            is java.net.SocketTimeoutException -> "The receiver took too long to respond. Try again."
            is javax.net.ssl.SSLException -> "A secure connection could not be established. Check the receiver’s HTTPS certificate."
            is java.io.IOException -> "Connection interrupted. Check your internet connection and try again."
            is IllegalStateException -> error.message ?: "Unable to load messages."
            else -> "Unable to read the receiver response. Check that the updated receiver is deployed."
    }
}
