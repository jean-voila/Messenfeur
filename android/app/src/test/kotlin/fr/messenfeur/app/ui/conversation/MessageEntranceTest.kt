package fr.messenfeur.app.ui.conversation

import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.DeliveryState
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.MessageRecord
import org.junit.Assert.assertEquals
import org.junit.Test

class MessageEntranceTest {
    private val oldest = message("oldest", 100)
    private val recent = message("recent", 200)
    private val arriving = message("arriving", 300)
    private val newest = message("newest", 400)

    @Test
    fun initialHistoryAndOlderPagesDoNotAnimate() {
        assertEquals(emptySet<String>(), arrivingMessageIds(null, listOf(recent, oldest)))
        assertEquals(emptySet<String>(), arrivingMessageIds(listOf(recent), listOf(recent, oldest)))
    }

    @Test
    fun newMessagesIncludingTheFirstMessageAnimate() {
        assertEquals(setOf("arriving"), arrivingMessageIds(emptyList(), listOf(arriving)))
        assertEquals(
            setOf("newest", "arriving"),
            arrivingMessageIds(listOf(recent, oldest), listOf(newest, arriving, recent, oldest)),
        )
    }

    @Test
    fun removingTheLatestOrUpdatingDeliveryDoesNotReplayAnExistingBubble() {
        assertEquals(emptySet<String>(), arrivingMessageIds(listOf(recent, oldest), listOf(oldest)))
        assertEquals(
            emptySet<String>(),
            arrivingMessageIds(listOf(recent), listOf(recent.copy(state = DeliveryState.Read))),
        )
    }

    @Test
    fun liveMessagesAnimateEvenIfTheyReplaceThePreviousPage() {
        assertEquals(setOf("newest", "arriving"), arrivingMessageIds(listOf(recent), listOf(newest, arriving)))
    }

    private fun message(id: String, time: Long) = MessageRecord(
        id = id,
        conversation = ConversationRef("account", "conversation"),
        remoteId = id,
        senderRemoteId = null,
        sentAtMs = time,
        content = MessageContent.Text(id),
        state = DeliveryState.Sent,
        replyTo = null,
        reactions = emptyList(),
        expiresAtMs = null,
    )
}
