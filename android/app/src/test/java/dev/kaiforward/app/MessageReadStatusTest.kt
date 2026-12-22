package dev.kaiforward.app

import org.junit.Assert.*
import org.junit.Test

class MessageReadStatusTest {
    private fun incoming(arrival: Long, timestamp: Long = arrival, peer: String = "Bank") =
        Sms("$peer:$arrival", timestamp, peer, "", "received", "SMS", null, receivedAt = arrival)

    @Test fun firstSyncReadsAllExistingHistoryIncludingLaterPagesAndEmptyInbox() {
        val status = MessageReadStatus().initialize(100)
        assertFalse(status.isUnread(incoming(100)))
        assertFalse(status.isUnread(incoming(1)))
        assertTrue(status.isUnread(incoming(101)))
        assertEquals(status, status.initialize(200))
        assertTrue(MessageReadStatus().initialize(0).isUnread(incoming(1)))
    }

    @Test fun openingPersistsPerConversationAndNewArrivalsRemainUnread() {
        val status = MessageReadStatus().initialize(100).opened("bank", 200)
        val restored = MessageReadStatus(status.firstSyncAt, status.openedThrough.toMap())
        assertFalse(restored.isUnread(incoming(150)))
        assertTrue(restored.isUnread(incoming(201)))
        assertTrue(restored.isUnread(incoming(150, peer = "Other")))
        assertEquals(restored, restored.opened("bank", 125))
    }

    @Test fun notificationCutoffReadsOnlyThroughTheAlertAndNeverMovesBackwards() {
        val status = MessageReadStatus().initialize(100).opened("bank", 150)
        assertFalse(status.isUnread(incoming(150)))
        assertTrue(status.isUnread(incoming(151)))
        assertTrue(status.isUnread(incoming(150, peer = "Other")))
        assertEquals(status, status.opened("bank", 120))
        // An action before the first inbox sync can initialize local read status.
        val beforeSync = MessageReadStatus().opened("bank", 150)
        assertFalse(beforeSync.isUnread(incoming(150)))
        assertTrue(beforeSync.initialize(200).isUnread(incoming(151)))
    }

    @Test fun arrivalTimeHandlesOldBacklogAndFutureSmsDatesAndSentMessagesAreRead() {
        val status = MessageReadStatus().initialize(100)
        assertTrue(status.isUnread(incoming(101, timestamp = 1)))
        assertFalse(status.isUnread(incoming(1, timestamp = 999999)))
        assertFalse(status.isUnread(incoming(101).copy(direction = "sent", recipient = "Bank")))
    }

    @Test fun conversationRemainsUnreadWhenLatestPreviewIsSentOrBacklogIsOlder() {
        val status = MessageReadStatus().initialize(100)
        val sent = incoming(120).copy(direction = "sent", recipient = "Bank")
        val conversation = Conversation("bank", "Bank", listOf(sent), lastIncomingAt = 110)
        assertTrue(status.isUnread(conversation))
        assertFalse(status.opened("bank", 120).isUnread(conversation))
        assertFalse(status.isUnread(conversation.copy(lastIncomingAt = null)))
    }

    @Test fun blockedMessagesStayReadAfterUnblockingWithoutAffectingOtherNumbers() {
        val message = incoming(120, peer = "+45 1234")
        val thread = Conversation("+451234", message.peer, listOf(message), message.receivedAt)
        val blocked = MessageReadStatus(100, blocked = setOf(thread.key))
        assertFalse(blocked.isUnread(message))
        assertFalse(blocked.isUnread(thread))
        val restored = blocked.synced(130).copy(blocked = emptySet())
        assertFalse(restored.isUnread(thread))
        assertTrue(restored.isUnread(incoming(120)))
        assertTrue(restored.isUnread(incoming(131, peer = message.peer)))
    }

    @Test fun bulkBlockOnlyMarksSelectedNumbersReadAndPreservesExistingState() {
        val threads = listOf("111", "222", "333").map { key ->
            Conversation(key, key, listOf(incoming(120, peer = key)), 120)
        }
        val status = MessageReadStatus(100, mapOf("222" to 140L), setOf("444"))
            .blockNumbers(setOf("111", "222", ""), threads)
        assertEquals(setOf("111", "222", "444"), status.blocked)
        assertEquals(mapOf("111" to 120L, "222" to 140L), status.openedThrough)
        assertTrue(status.isUnread(threads.last()))
        assertFalse(status.copy(blocked = emptySet()).isUnread(threads.first()))
    }
}
