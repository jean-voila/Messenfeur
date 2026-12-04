package fr.messenfeur.app.ui.common

import android.content.Context
import android.content.res.Resources
import fr.messenfeur.app.R
import fr.messenfeur.core.ffi.EventKindRecord
import fr.messenfeur.core.ffi.MessageContent
import fr.messenfeur.core.ffi.ServiceKind

/** How long disappearing messages last, in the largest whole unit. */
fun durationLabel(resources: Resources, seconds: Int): String = when {
    seconds % 604_800 == 0 -> resources.getQuantityString(R.plurals.duration_weeks, seconds / 604_800, seconds / 604_800)
    seconds % 86_400 == 0 -> resources.getQuantityString(R.plurals.duration_days, seconds / 86_400, seconds / 86_400)
    seconds % 3_600 == 0 -> resources.getQuantityString(R.plurals.duration_hours, seconds / 3_600, seconds / 3_600)
    seconds % 60 == 0 -> resources.getQuantityString(R.plurals.duration_minutes, seconds / 60, seconds / 60)
    else -> resources.getQuantityString(R.plurals.duration_seconds, seconds, seconds)
}

private class EventStrings(val actor: Int, val you: Int, val short: Int)

private fun strings(kind: EventKindRecord, value: String?): EventStrings = when (kind) {
    EventKindRecord.JOINED_SERVICE -> EventStrings(R.string.event_joined_service, R.string.event_joined_service_you, R.string.event_joined_service_short)
    EventKindRecord.GROUP_CREATED -> if (value.isNullOrBlank()) {
        EventStrings(R.string.event_group_created, R.string.event_group_created_you, R.string.event_group_created_short)
    } else {
        EventStrings(R.string.event_group_created_titled, R.string.event_group_created_titled_you, R.string.event_group_created_titled_short)
    }
    EventKindRecord.MEMBERS_ADDED -> EventStrings(R.string.event_members_added, R.string.event_members_added_you, R.string.event_members_added_short)
    EventKindRecord.MEMBER_JOINED -> EventStrings(R.string.event_member_joined, R.string.event_member_joined_you, R.string.event_member_joined_short)
    EventKindRecord.MEMBER_LEFT -> EventStrings(R.string.event_member_left, R.string.event_member_left_you, R.string.event_member_left_short)
    EventKindRecord.MEMBER_REMOVED -> EventStrings(R.string.event_member_removed, R.string.event_member_removed_you, R.string.event_member_removed_short)
    EventKindRecord.TITLE_CHANGED -> EventStrings(R.string.event_title_changed, R.string.event_title_changed_you, R.string.event_title_changed_short)
    EventKindRecord.PHOTO_CHANGED -> EventStrings(R.string.event_photo_changed, R.string.event_photo_changed_you, R.string.event_photo_changed_short)
    EventKindRecord.PHOTO_REMOVED -> EventStrings(R.string.event_photo_removed, R.string.event_photo_removed_you, R.string.event_photo_removed_short)
    EventKindRecord.DESCRIPTION_CHANGED -> EventStrings(R.string.event_description_changed, R.string.event_description_changed_you, R.string.event_description_changed_short)
    EventKindRecord.MESSAGE_PINNED -> EventStrings(R.string.event_message_pinned, R.string.event_message_pinned_you, R.string.event_message_pinned_short)
    EventKindRecord.SCREENSHOT_TAKEN -> EventStrings(R.string.event_screenshot_taken, R.string.event_screenshot_taken_you, R.string.event_screenshot_taken_short)
    EventKindRecord.TIMER_CHANGED -> if ((value?.toIntOrNull() ?: 0) > 0) {
        EventStrings(R.string.event_timer_on, R.string.event_timer_on_you, R.string.event_timer_on_short)
    } else {
        EventStrings(R.string.event_timer_off, R.string.event_timer_off_you, R.string.event_timer_off_short)
    }
    EventKindRecord.GROUP_CALL_STARTED -> EventStrings(R.string.event_group_call_started, R.string.event_group_call_started_you, R.string.event_group_call_started_short)
    EventKindRecord.GROUP_CALL_ENDED -> EventStrings(R.string.event_group_call_ended, R.string.event_group_call_ended_you, R.string.event_group_call_ended_short)
    EventKindRecord.ADMINS_ADDED -> EventStrings(R.string.event_admins_added, R.string.event_admins_added_you, R.string.event_admins_added_short)
    EventKindRecord.ADMINS_REMOVED -> EventStrings(R.string.event_admins_removed, R.string.event_admins_removed_you, R.string.event_admins_removed_short)
    EventKindRecord.GIFT -> EventStrings(R.string.event_gift, R.string.event_gift_you, R.string.event_gift_short)
    EventKindRecord.GROUP_UPGRADED -> EventStrings(R.string.event_group_upgraded, R.string.event_group_upgraded_you, R.string.event_group_upgraded_short)
    EventKindRecord.NUMBER_CHANGED -> EventStrings(R.string.event_number_changed, R.string.event_number_changed_you, R.string.event_number_changed_short)
    EventKindRecord.SAFETY_NUMBER_CHANGED -> EventStrings(R.string.event_safety_number_changed, R.string.event_safety_number_changed_you, R.string.event_safety_number_changed_short)
    EventKindRecord.OTHER -> EventStrings(R.string.event_other, R.string.event_other_you, R.string.event_other_short)
}

/** "Ada", "Ada and Ben", "Ada, Ben and Cleo". */
private fun names(context: Context, people: List<String>): String = when (people.size) {
    0 -> context.getString(R.string.event_someone)
    1 -> people[0]
    else -> context.getString(R.string.event_and, people.dropLast(1).joinToString(", "), people.last())
}

/**
 * An event in words. [actor] is who did it, `null` with [me] false when unknown (then the
 * short form is used); [service] names the service people join.
 */
fun eventText(
    context: Context,
    kind: EventKindRecord,
    actor: String?,
    me: Boolean,
    people: List<String>,
    value: String?,
    service: ServiceKind?,
): String {
    // A service's own wording of something Messenfeur has no words for.
    if (kind == EventKindRecord.OTHER && !value.isNullOrBlank()) return value
    val strings = strings(kind, value)
    val detail = when (kind) {
        EventKindRecord.JOINED_SERVICE -> service?.let { context.getString(it.labelRes) }.orEmpty()
        EventKindRecord.TIMER_CHANGED -> value?.toIntOrNull()?.takeIf { it > 0 }?.let { durationLabel(context.resources, it) }.orEmpty()
        EventKindRecord.MEMBERS_ADDED, EventKindRecord.MEMBER_REMOVED, EventKindRecord.ADMINS_ADDED, EventKindRecord.ADMINS_REMOVED -> names(context, people)
        else -> value.orEmpty()
    }
    return when {
        me -> context.getString(strings.you, "", detail)
        actor != null -> context.getString(strings.actor, actor, detail)
        else -> context.getString(strings.short, "", detail)
    }
}

fun MessageContent.Event.text(context: Context, me: Boolean, fallbackActor: String?, service: ServiceKind?): String =
    eventText(context, kind, actor ?: fallbackActor, me, people, value, service)

/** The inbox preview of an event: the core sends its code, then `:` and its value. */
fun eventPreview(context: Context, preview: String, actor: String?, me: Boolean, service: ServiceKind?): String {
    val code = preview.substringBefore(':')
    val value = preview.substringAfter(':', "").takeIf(String::isNotEmpty)
    val kind = EventKindRecord.entries.firstOrNull { it.name.equals(code, ignoreCase = true) } ?: EventKindRecord.OTHER
    return eventText(context, kind, actor, me, emptyList(), value, service).let {
        // Without the names, a short form reads better than "Someone".
        if (kind in setOf(EventKindRecord.MEMBERS_ADDED, EventKindRecord.MEMBER_REMOVED, EventKindRecord.ADMINS_ADDED, EventKindRecord.ADMINS_REMOVED)) {
            context.getString(strings(kind, value).let { s -> if (me) s.you else s.short }, "", "").trimEnd(' ', ':', '：').ifBlank { it }
        } else {
            it
        }
    }
}
