package fr.messenfeur.app.demo

import fr.messenfeur.core.Messenfeur
import fr.messenfeur.core.ffi.AccountStatus
import fr.messenfeur.core.ffi.AttachmentRecord
import fr.messenfeur.core.ffi.ContentKind
import fr.messenfeur.core.ffi.ConversationKind
import fr.messenfeur.core.ffi.ConversationRef
import fr.messenfeur.core.ffi.DeliveryState
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.ParticipantRecord
import fr.messenfeur.core.ffi.PlatformConversation
import fr.messenfeur.core.ffi.PlatformMessage
import fr.messenfeur.core.ffi.ReactionRecord
import fr.messenfeur.core.ffi.PollOptionRecord
import fr.messenfeur.core.ffi.CallOutcomeRecord
import fr.messenfeur.core.ffi.ServiceKind
import kotlinx.coroutines.flow.first

/**
 * Fictional accounts and conversations for the demo build (`./gradlew :app:installDemo`),
 * used for the screenshots of the README, the website and the design files. Every name,
 * number and message is invented, and the pictures are drawn (design/build-demo-pictures.js).
 * The demo build never connects to a service.
 */
object DemoContent {

    private const val SIGNAL = "signal:00000000-0000-4000-8000-00000000d3e0"
    private const val INSTAGRAM = "instagram:1000000000000001"
    private const val SMS = "sms:default"

    private fun person(id: String, name: String, handle: String? = null) = ParticipantRecord(id, name, handle, null)

    private val maya = person("aaaaaaaa-0000-4000-8000-000000000001", "Maya Chen", "+1 555 0142")
    private val noah = person("aaaaaaaa-0000-4000-8000-000000000002", "Noah Laurent", "+33 6 00 00 01 23")
    private val ines = person("aaaaaaaa-0000-4000-8000-000000000003", "Inès Moreau", "+33 6 00 00 04 56")
    private val jonas = person("1000000000000011", "Jonas Weber", "@jonas.wbr")
    private val lea = person("1000000000000012", "Léa Fontaine", "@lea.fontaine")
    private val sam = person("1000000000000013", "Sam Okafor", "@samokafor")
    private val dad = person("+15550100", "Dad", "+1 555 0100")
    private val bakery = person("+15550199", "Rivoli Bakery", "+1 555 0199")

    private fun picture(name: String, width: Int, height: Int) = AttachmentRecord(
        kind = ContentKind.PHOTO,
        mimeType = "image/jpeg",
        fileName = null,
        sizeBytes = null,
        width = width.toUInt(),
        height = height.toUInt(),
        durationMs = null,
        localUri = "file:///android_asset/demo/$name.jpg",
        remoteRef = null,
        previewRef = null,
    )

    private val voice = AttachmentRecord(
        kind = ContentKind.VOICE,
        mimeType = "audio/aac",
        fileName = null,
        sizeBytes = null,
        width = null,
        height = null,
        durationMs = 14_000u,
        localUri = null,
        remoteRef = null,
        previewRef = null,
        waveform = speech(),
    )

    /** Levels shaped like a short spoken sentence: syllables in phrases, with pauses. */
    private fun speech(): ByteArray {
        val random = java.util.Random(14)
        return ByteArray(48) { bar ->
            val phrase = kotlin.math.sin(bar / 47.0 * Math.PI * 3.2).let { it * it }
            val pause = if (bar in 15..16 || bar in 31..32) 0.15 else 1.0
            val syllable = 0.55 + 0.45 * random.nextDouble()
            (40 + 215 * phrase * pause * syllable).toInt().coerceIn(18, 255).toByte()
        }
    }

    private class Line(
        val id: String,
        val from: ParticipantRecord?,
        val minutesAgo: Long,
        val content: MessageContent,
        val state: DeliveryState = if (from == null) DeliveryState.Read else DeliveryState.Received,
        val replyTo: String? = null,
        val reactions: List<ReactionRecord> = emptyList(),
    )

    private fun text(value: String) = MessageContent.Text(value)

    suspend fun seed(messenfeur: Messenfeur) {
        if (messenfeur.accounts.first().isNotEmpty()) return
        messenfeur.upsertPlatformAccount(ServiceKind.SIGNAL, SIGNAL.substringAfter(':'), "Alex Rivera", "+1 555 0110", AccountStatus.Active)
        messenfeur.upsertPlatformAccount(ServiceKind.INSTAGRAM, INSTAGRAM.substringAfter(':'), "Alex Rivera", "@alex.rivera", AccountStatus.Active)
        messenfeur.upsertPlatformAccount(ServiceKind.SMS, "default", "SMS", null, AccountStatus.Active)
        val now = System.currentTimeMillis()

        suspend fun conversation(account: String, id: String, kind: ConversationKind, title: String?, people: List<ParticipantRecord>, unread: Int, lines: List<Line>) {
            val last = now - (lines.minOf { it.minutesAgo } * 60_000)
            messenfeur.importConversations(account, listOf(PlatformConversation(id, kind, title, people, unread.toUInt(), last)))
            messenfeur.importMessages(
                ConversationRef(account, id),
                lines.map { line ->
                    PlatformMessage(
                        remoteId = "demo:$id:${line.id}",
                        senderRemoteId = line.from?.remoteId,
                        sentAtMs = now - line.minutesAgo * 60_000,
                        content = line.content,
                        state = line.state,
                        replyTo = line.replyTo?.let { "demo:$id:$it" },
                        reactions = line.reactions,
                    )
                },
            )
        }

        conversation(
            SIGNAL, maya.remoteId, ConversationKind.DIRECT, null, listOf(maya), 0,
            listOf(
                Line("1", maya, 64, text("Are we still on for the coast this weekend?")),
                Line("2", null, 62, text("Yes! I booked the little place near the harbour")),
                Line("3", maya, 61, text("Perfect. I’ll bring the film camera 📷"), reactions = listOf(ReactionRecord(null, "❤️"))),
                Line("4", maya, 18, MessageContent.Media(listOf(picture("sunset", 1200, 1500)), "Last night from the cliffs")),
                Line("5", null, 15, text("That light is unreal"), replyTo = "4"),
                Line("6", maya, 9, MessageContent.Media(listOf(voice), null)),
                Line("7", null, 4, text("Leaving at 9 on Saturday, I’ll pick you up"), reactions = listOf(ReactionRecord(maya.remoteId, "👍"))),
            ),
        )
        conversation(
            INSTAGRAM, "340282366841710300949128100000000001", ConversationKind.GROUP, "Lisbon weekend 🇵🇹", listOf(jonas, lea, sam), 3,
            listOf(
                Line("1", jonas, 140, text("Flights are booked ✈️")),
                Line("2", lea, 30, text("Found a rooftop for Saturday night")),
                Line("3", sam, 12, MessageContent.Media(listOf(picture("mountains", 1500, 1100)), "Or we hike Sintra on Sunday?")),
                Line("4", jonas, 2, text("Both. Obviously.")),
            ),
        )
        conversation(
            SIGNAL, "group:5d1b0f6c2a9e4d7b8c3f1a0e9d8c7b6a5f4e3d2c1b0a99887766554433221100", ConversationKind.GROUP, "Studio Nord", listOf(noah, ines), 1,
            listOf(
                Line("1", ines, 300, MessageContent.Media(listOf(picture("poster", 1200, 1500)), "New poster for the opening")),
                Line("2", null, 290, text("Love the blue square")),
                Line(
                    "3", noah, 40,
                    MessageContent.Poll(
                        question = "Opening drinks?",
                        options = listOf(
                            PollOptionRecord("Natural wine", listOf(noah.remoteId, null)),
                            PollOptionRecord("Craft beer", listOf(ines.remoteId)),
                            PollOptionRecord("Lemonade", emptyList()),
                        ),
                        multiple = true,
                        ended = false,
                    ),
                ),
                Line("4", noah, 26, text("Printing 40 copies tomorrow morning")),
            ),
        )
        conversation(
            SMS, "7", ConversationKind.DIRECT, null, listOf(dad), 0,
            listOf(
                Line("1", dad, 200, text("Call me when you land")),
                Line("2", null, 190, text("Landed, all good! Talk tonight"), state = DeliveryState.Delivered),
            ),
        )
        conversation(
            INSTAGRAM, "340282366841710300949128100000000002", ConversationKind.DIRECT, null, listOf(lea), 0,
            listOf(
                Line("1", lea, 420, text("You have to see this gallery")),
                Line("2", null, 400, text("Going on Thursday 🙌")),
            ),
        )
        conversation(
            SIGNAL, noah.remoteId, ConversationKind.DIRECT, null, listOf(noah), 0,
            listOf(
                Line("1", noah, 1500, text("Running 5 minutes late, order me a coffee?")),
                Line("2", null, 1490, text("Flat white on the way ☕")),
                Line("3", noah, 600, MessageContent.Call(video = true, outcome = CallOutcomeRecord.MISSED)),
                Line("4", noah, 598, text("Call me back when you can")),
            ),
        )
        conversation(
            SMS, "9", ConversationKind.DIRECT, null, listOf(bakery), 0,
            listOf(Line("1", bakery, 2900, text("Your order is ready for pickup."))),
        )
        messenfeur.setFlags(ConversationRef(SIGNAL, maya.remoteId), pinned = true, muted = false, archived = false)
    }
}
