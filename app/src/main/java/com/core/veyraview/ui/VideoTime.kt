package com.core.veyraview.ui

internal fun formatVideoTime(positionMs: Long): String {
    val seconds = positionMs / 1000
    val minutes = seconds / 60
    val secondPart = (seconds % 60).toString().padStart(2, '0')
    if (minutes < 60) return "$minutes:$secondPart"
    val minutePart = (minutes % 60).toString().padStart(2, '0')
    return "${minutes / 60}:$minutePart:$secondPart"
}
