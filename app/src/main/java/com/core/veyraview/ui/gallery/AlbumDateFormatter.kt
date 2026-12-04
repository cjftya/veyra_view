package com.core.veyraview.ui.gallery

import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit

internal class AlbumDateFormatter(locale: Locale) {
    private val zone = TimeZone.getTimeZone("Asia/Seoul")
    private val korean = locale.language == Locale.KOREAN.language
    private val dateFormat = if (korean) {
        SimpleDateFormat("yyyy년 M월 d일", locale)
    } else {
        DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
    }
    private val timeFormat = SimpleDateFormat(if (korean) "a h시 m분" else "h:mm a", locale)

    init {
        dateFormat.timeZone = zone
        timeFormat.timeZone = zone
    }

    fun date(takenAtMillis: Long, addedAtSeconds: Long): String? {
        val millis = takenAtMillis.takeIf { it > 0L } ?: TimeUnit.SECONDS.toMillis(addedAtSeconds)
        return if (millis > 0L) dateFormat.format(Date(millis)) else null
    }

    fun time(takenAtMillis: Long): String? =
        if (takenAtMillis > 0L) timeFormat.format(Date(takenAtMillis)) else null
}
