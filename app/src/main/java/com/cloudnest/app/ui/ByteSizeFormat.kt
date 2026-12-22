package com.cloudnest.app.ui

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

private val byteUnits = listOf("B", "KB", "MB", "GB", "TB", "PB", "EB")

internal fun formatByteSize(bytes: Long, locale: Locale): String {
    var size = bytes.toDouble()
    var unit = 0
    while (abs(size) >= 1024 && unit < byteUnits.lastIndex) {
        size /= 1024
        unit++
    }
    val number = NumberFormat.getNumberInstance(locale).apply {
        isGroupingUsed = false
        maximumFractionDigits = 1
    }
    return "${number.format(size)} ${byteUnits[unit]}"
}
