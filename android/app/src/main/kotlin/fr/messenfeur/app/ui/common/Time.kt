package fr.messenfeur.app.ui.common

import android.content.Context
import android.text.format.DateFormat
import fr.messenfeur.app.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/** Short time for lists: the hour today, the weekday this week, the date otherwise. */
fun shortTimestamp(context: Context, epochMs: Long, now: Long = System.currentTimeMillis()): String {
    if (epochMs <= 0) return ""
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(epochMs).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val locale = Locale.getDefault()
    return when {
        date.toLocalDate() == today -> DateFormat.getTimeFormat(context).format(epochMs)
        date.toLocalDate().isAfter(today.minusDays(7)) -> date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
        date.year == today.year -> DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "d MMM"), locale).format(date)
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale).format(date)
    }
}

fun timeOfDay(context: Context, epochMs: Long): String = DateFormat.getTimeFormat(context).format(epochMs)

fun localDate(epochMs: Long): LocalDate = Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDate()

/** Day separators in a conversation. */
fun dayLabel(context: Context, day: LocalDate, today: LocalDate = LocalDate.now()): String {
    val locale = Locale.getDefault()
    return when (day) {
        today -> context.getString(R.string.conversation_today)
        today.minusDays(1) -> context.getString(R.string.conversation_yesterday)
        else -> DateTimeFormatter.ofPattern(
            DateFormat.getBestDateTimePattern(locale, if (day.year == today.year) "EEEE d MMMM" else "EEEE d MMMM yyyy"),
            locale,
        ).format(day).replaceFirstChar { it.titlecase(locale) }
    }
}
