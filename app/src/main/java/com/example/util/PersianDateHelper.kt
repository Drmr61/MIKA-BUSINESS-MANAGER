package com.example.util

import java.util.Calendar
import java.util.Date

object PersianDateHelper {

    private val PERSIAN_MONTH_NAMES = arrayOf(
        "فروردین", "اردیبهشت", "خرداد",
        "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر",
        "دی", "بهمن", "اسفند"
    )

    private val PERSIAN_WEEK_DAYS = arrayOf(
        "یکشنبه", "دوشنبه", "سه‌شنبه", "چهارشنبه", "پنج‌شنبه", "جمعه", "شنبه"
    )

    data class PersianDate(
        val year: Int,
        val month: Int, // 1 to 12
        val day: Int,   // 1 to 31
        val monthName: String
    ) {
        fun format(separator: String = "/"): String {
            val m = if (month < 10) "0$month" else "$month"
            val d = if (day < 10) "0$day" else "$day"
            return "$year$separator$m$separator$d"
        }

        fun toFullPersianString(): String {
            return "${toPersianDigits(day.toString())} $monthName ${toPersianDigits(year.toString())}"
        }
    }

    fun toPersianDigits(input: String): String {
        val persianDigits = charArrayOf('۰', '۱', '۲', '۳', '۴', '۵', '۶', '۷', '۸', '۹')
        val chars = input.toCharArray()
        for (i in chars.indices) {
            val c = chars[i]
            if (c in '0'..'9') {
                chars[i] = persianDigits[c - '0']
            }
        }
        return String(chars)
    }

    fun toEnglishDigits(input: String): String {
        val chars = input.toCharArray()
        for (i in chars.indices) {
            val c = chars[i]
            if (c in '۰'..'۹') {
                chars[i] = '0' + (c - '۰')
            } else if (c in '٠'..'٩') {
                chars[i] = '0' + (c - '٠')
            }
        }
        return String(chars)
    }

    /** Normalize Persian/Arabic/English digits to YYYY/MM/DD while typing. */
    fun formatDateInput(input: String): String {
        val digits = toEnglishDigits(input).filter { it in '0'..'9' }.take(8)
        return when {
            digits.length <= 4 -> digits
            digits.length <= 6 -> digits.substring(0, 4) + "/" + digits.substring(4)
            else -> digits.substring(0, 4) + "/" + digits.substring(4, 6) + "/" + digits.substring(6)
        }
    }

    /** Strict Solar Hijri date validation, including month lengths and leap years. */
    fun isValidPersianDate(input: String): Boolean {
        val normalized = formatDateInput(input)
        if (normalized.length != 10 || !Regex("^[0-9]{4}/[0-9]{2}/[0-9]{2}$").matches(normalized)) return false
        val parts = normalized.split("/")
        val year = parts[0].toIntOrNull() ?: return false
        val month = parts[1].toIntOrNull() ?: return false
        val day = parts[2].toIntOrNull() ?: return false
        if (year !in 1..3177 || month !in 1..12 || day < 1) return false
        val maxDay = when (month) {
            in 1..6 -> 31
            in 7..11 -> 30
            else -> if (isPersianLeapYear(year)) 30 else 29
        }
        return day <= maxDay
    }

    private fun isPersianLeapYear(year: Int): Boolean {
        val breaks = intArrayOf(-61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181, 1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394, 2456, 3178)
        if (year < breaks.first() || year >= breaks.last()) return false
        var jp = breaks[0]
        var jump = 0
        for (i in 1 until breaks.size) {
            val jm = breaks[i]
            jump = jm - jp
            if (year < jm) break
            jp = jm
        }
        var n = year - jp
        if (jump - n < 6) n = n - jump + ((jump + 4) / 33) * 33
        var leap = (n + 1) % 33
        if (leap < 0) leap += 33
        leap = (leap - 1) % 4
        if (leap < 0) leap += 4
        return leap == 0
    }

    fun getTodayPersianDate(): PersianDate {
        return gregorianToPersian(Calendar.getInstance())
    }

    fun getTodayPersianString(): String {
        return getTodayPersianDate().format()
    }

    fun getTodayPersianDisplay(): String {
        val p = getTodayPersianDate()
        return toPersianDigits(p.format())
    }

    fun formatTimestampToPersian(timestamp: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timestamp }
        val p = gregorianToPersian(cal)
        return p.format()
    }

    fun formatTimestampToPersianDateTime(timestamp: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = timestamp }
        val p = gregorianToPersian(cal)
        val hour = cal.get(Calendar.HOUR_OF_DAY)
        val minute = cal.get(Calendar.MINUTE)
        val timeStr = String.format("%02d:%02d", hour, minute)
        return "${p.format()} - $timeStr"
    }

    fun gregorianToPersian(calendar: Calendar): PersianDate {
        val gYear = calendar.get(Calendar.YEAR)
        val gMonth = calendar.get(Calendar.MONTH) + 1
        val gDay = calendar.get(Calendar.DAY_OF_MONTH)
        return gregorianToPersian(gYear, gMonth, gDay)
    }

    /**
     * Accurate mathematical conversion from Gregorian to Solar Hijri (Shamsi)
     */
    fun gregorianToPersian(gYear: Int, gMonth: Int, gDay: Int): PersianDate {
        val gDaysInMonth = intArrayOf(0, 31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        val pDaysInMonth = intArrayOf(0, 31, 31, 31, 31, 31, 31, 30, 30, 30, 30, 30, 29)

        var gy = gYear - 1600
        var gm = gMonth - 1
        var gd = gDay - 1

        var gDayNo = 365 * gy + (gy + 3) / 4 - (gy + 99) / 100 + (gy + 399) / 400
        for (i in 0 until gm) {
            gDayNo += gDaysInMonth[i + 1]
        }
        if (gm > 1 && ((gy % 4 == 0 && gy % 100 != 0) || (gy % 400 == 0))) {
            gDayNo++ // leap year
        }
        gDayNo += gd

        var pDayNo = gDayNo - 79
        val jNp = pDayNo / 12053
        pDayNo %= 12053

        var jy = 979 + 33 * jNp + 4 * (pDayNo / 1461)
        pDayNo %= 1461

        if (pDayNo >= 366) {
            jy += (pDayNo - 1) / 365
            pDayNo = (pDayNo - 1) % 365
        }

        var jm = 0
        for (i in 0 until 11) {
            if (pDayNo < pDaysInMonth[i + 1]) {
                jm = i + 1
                break
            }
            pDayNo -= pDaysInMonth[i + 1]
        }
        if (jm == 0) {
            jm = 12
        }
        val jd = pDayNo + 1

        val monthName = PERSIAN_MONTH_NAMES.getOrElse(jm - 1) { "" }
        return PersianDate(jy, jm, jd, monthName)
    }

    /**
     * Checks if a timestamp falls on today in Persian calendar
     */
    fun isToday(timestamp: Long): Boolean {
        return formatTimestampToPersian(timestamp) == getTodayPersianString()
    }

    /**
     * Checks if a timestamp falls within this current Persian month
     */
    fun isThisMonth(timestamp: Long): Boolean {
        val pDate = formatTimestampToPersian(timestamp)
        val today = getTodayPersianString()
        // Compare year and month prefix: YYYY/MM
        return pDate.take(7) == today.take(7)
    }

    /**
     * Checks if a timestamp falls within this current Persian year
     */
    fun isThisYear(timestamp: Long): Boolean {
        val pDate = formatTimestampToPersian(timestamp)
        val today = getTodayPersianString()
        return pDate.take(4) == today.take(4)
    }
}
