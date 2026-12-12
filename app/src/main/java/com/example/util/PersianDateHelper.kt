package com.example.util

import java.util.Calendar
import java.util.Date

object PersianDateHelper {

    /**
     * Validates Solar Hijri dates with the Jalali calendar's 33-year break
     * calculation. This avoids relying on a non-existent Android ICU PersianCalendar.
     */
    fun isValidPersianDate(year: Int, month: Int, day: Int): Boolean {
        if (year !in 1..3000 || month !in 1..12 || day < 1) return false
        val maxDay = when (month) {
            in 1..6 -> 31
            in 7..11 -> 30
            12 -> if (isJalaliLeapYear(year)) 30 else 29
            else -> return false
        }
        return day <= maxDay
    }

    /** Adds date separators automatically while the user enters up to 8 digits. */
    fun formatDateInput(raw: String): String {
        val digits = toEnglishDigits(raw).filter(Char::isDigit).take(8)
        val formatted = buildString {
            append(digits.take(4))
            if (digits.length > 4) {
                append('/')
                append(digits.substring(4, minOf(6, digits.length)))
            }
            if (digits.length > 6) {
                append('/')
                append(digits.substring(6))
            }
        }
        return toPersianDigits(formatted)
    }

    /**
     * Formats an editable date while keeping the caret attached to the same digit.
     * This lets Compose fields insert separators without moving the caret or
     * interrupting an active input-method composition.
     */
    fun formatDateInputWithCursor(raw: String, cursorPosition: Int): Pair<String, Int> {
        val safeCursor = cursorPosition.coerceIn(0, raw.length)
        val digitsBeforeCursor = toEnglishDigits(raw.take(safeCursor)).count(Char::isDigit)
        val formatted = formatDateInput(raw)
        if (digitsBeforeCursor == 0) return formatted to 0

        var seenDigits = 0
        for (index in formatted.indices) {
            if (formatted[index].isDigit()) seenDigits++
            if (seenDigits == digitsBeforeCursor) return formatted to index + 1
        }
        return formatted to formatted.length
    }

    /** Returns a canonical YYYY/MM/DD date or rejects an invalid Solar Hijri date. */
    fun normalizeAndValidateDate(value: String): String {
        val digits = toEnglishDigits(value.trim()).replace('-', '/').replace('.', '/')
        val parts = when {
            digits.contains('/') -> digits.split('/')
            digits.length == 8 && digits.all(Char::isDigit) ->
                listOf(digits.substring(0, 4), digits.substring(4, 6), digits.substring(6, 8))
            else -> emptyList()
        }
        require(parts.size == 3 && parts.all { it.isNotBlank() }) {
            "تاریخ را به شکل سال/ماه/روز کامل وارد کنید."
        }
        val year = parts[0].toIntOrNull() ?: throw IllegalArgumentException("سال تاریخ معتبر نیست.")
        val month = parts[1].toIntOrNull() ?: throw IllegalArgumentException("ماه تاریخ معتبر نیست.")
        val day = parts[2].toIntOrNull() ?: throw IllegalArgumentException("روز تاریخ معتبر نیست.")
        require(year in 1300..1500 && isValidPersianDate(year, month, day)) {
            "تاریخ شمسی معتبر نیست؛ لطفاً تاریخ صحیح وارد کنید."
        }
        return String.format(java.util.Locale.US, "%04d/%02d/%02d", year, month, day)
    }

    private val JALALI_YEAR_BREAKS = intArrayOf(
        -61, 9, 38, 199, 426, 686, 756, 818, 1111, 1181,
        1210, 1635, 2060, 2097, 2192, 2262, 2324, 2394,
        2456, 3178
    )

    private fun isJalaliLeapYear(year: Int): Boolean {
        var leapJ = -14
        var jp = JALALI_YEAR_BREAKS[0]
        var jump = 0

        for (index in 1 until JALALI_YEAR_BREAKS.size) {
            val jm = JALALI_YEAR_BREAKS[index]
            jump = jm - jp
            if (year < jm) break
            leapJ += (jump / 33) * 8 + (jump % 33) / 4
            jp = jm
        }

        val n = year - jp
        leapJ += (n / 33) * 8 + ((n % 33) + 3) / 4
        if (jump % 33 == 4 && jump - n == 4) leapJ++

        val gregorianYear = year + 621
        val leapG = gregorianYear / 4 -
            ((gregorianYear / 100 + 1) * 3) / 4 - 150
        val marchDay = 20 + leapJ - leapG

        var adjustedN = n
        if (jump - adjustedN < 6) {
            adjustedN = adjustedN - jump + ((jump + 4) / 33) * 33
        }

        var leap = (((adjustedN + 1) % 33) - 1) % 4
        if (leap == -1) leap = 4
        return leap == 0
    }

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
