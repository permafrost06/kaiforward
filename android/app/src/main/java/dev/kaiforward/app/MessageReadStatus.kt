package dev.kaiforward.app

/** Server arrival times avoid phone clock skew and newly uploaded SMS backlog. */
data class MessageReadStatus(
    val firstSyncAt: Long? = null,
    val openedThrough: Map<String, Long> = emptyMap(),
    val blocked: Set<String> = emptySet(),
) {
    fun blockNumbers(keys: Set<String>, conversations: List<Conversation>): MessageReadStatus {
        val numbers = keys.filterTo(mutableSetOf()) { it.isNotBlank() }
        val cutoffs = openedThrough.toMutableMap()
        for (conversation in conversations) {
            if (conversation.key !in numbers) continue
            val arrival = conversation.lastIncomingAt ?: continue
            cutoffs[conversation.key] = maxOf(cutoffs[conversation.key] ?: Long.MIN_VALUE, arrival)
        }
        return copy(blocked = blocked + numbers, openedThrough = cutoffs)
    }

    // The server cutoff also covers blocked conversations outside the loaded page.
    fun synced(syncedAt: Long): MessageReadStatus =
        blocked.fold(initialize(syncedAt)) { status, key -> status.opened(key, syncedAt) }

    fun initialize(syncedAt: Long) = if (firstSyncAt == null) copy(firstSyncAt = syncedAt) else this

    fun opened(conversation: String, syncedAt: Long): MessageReadStatus {
        val initialized = initialize(syncedAt)
        val cutoff = maxOf(initialized.firstSyncAt!!, initialized.openedThrough[conversation] ?: Long.MIN_VALUE)
        return if (syncedAt <= cutoff) initialized
        else initialized.copy(openedThrough = initialized.openedThrough + (conversation to syncedAt))
    }

    private fun unread(conversation: String, receivedAt: Long?): Boolean {
        val baseline = firstSyncAt ?: return false
        return conversation !in blocked && receivedAt != null && receivedAt > maxOf(baseline, openedThrough[conversation] ?: Long.MIN_VALUE)
    }

    fun isUnread(conversation: Conversation) = unread(conversation.key, conversation.lastIncomingAt)
    fun isUnread(message: Sms) = message.direction == "received" && unread(conversationKey(message.peer), message.receivedAt)
}
