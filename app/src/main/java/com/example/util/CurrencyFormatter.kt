package com.example.util

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.math.BigInteger
import java.util.Locale

object CurrencyFormatter {

    fun formatAmount(amount: Long, currency: String = "تومان", includeCurrency: Boolean = true): String {
        val symbols = DecimalFormatSymbols(Locale.US).apply {
            groupingSeparator = '.'
        }
        val formatter = DecimalFormat("#,###", symbols)
        val formattedNumber = formatter.format(amount)
        val persianNumber = PersianDateHelper.toPersianDigits(formattedNumber)
        return if (includeCurrency) "$persianNumber $currency" else persianNumber
    }

    fun formatQuantity(qty: Double, unit: String = ""): String {
        val symbols = DecimalFormatSymbols(Locale.US).apply { groupingSeparator = '.'; decimalSeparator = '٫' }
        val formatter = DecimalFormat("#,##0.##", symbols)
        val formatted = formatter.format(qty)
        val persian = PersianDateHelper.toPersianDigits(formatted)
        return if (unit.isNotBlank()) "$persian $unit" else persian
    }

    /** Formats editable numeric text with dot group separators without changing the stored value. */
    fun formatInput(raw: String): String {
        val normalized = PersianDateHelper.toEnglishDigits(raw).trim()
        val sign = if (normalized.startsWith('-')) "-" else ""
        val digits = normalized.filter { it.isDigit() }
        if (digits.isBlank()) return sign
        return sign + digits.reversed().chunked(3).joinToString(".").reversed()
            .let(PersianDateHelper::toPersianDigits)
    }

    /** Formats an editable amount and returns a cursor position that tracks the same digit. */
    fun formatInputWithCursor(raw: String, cursorPosition: Int): Pair<String, Int> {
        val safeCursor = cursorPosition.coerceIn(0, raw.length)
        val digitsBeforeCursor = raw.take(safeCursor).count(Char::isDigit)
        val formatted = formatInput(raw)
        if (digitsBeforeCursor == 0) return formatted to if (formatted.startsWith("-")) 1 else 0

        var seenDigits = 0
        var mappedCursor = formatted.length
        for (index in formatted.indices) {
            if (formatted[index].isDigit()) seenDigits++
            if (seenDigits == digitsBeforeCursor) {
                mappedCursor = index + 1
                break
            }
        }
        return formatted to mappedCursor
    }

    /** Parses numbers entered with Persian/English digits and optional group separators. */
    fun parseLongInput(raw: String): Long? = PersianDateHelper.toEnglishDigits(raw)
        .filter { it.isDigit() || it == '-' }.toLongOrNull()

    /** Formats editable quantities with 3-digit grouping while preserving up to 2 decimals. */
    fun formatQuantityInput(raw: String): String {
        val normalized = PersianDateHelper.toEnglishDigits(raw).trim()
        if (normalized.isBlank()) return ""

        val explicitDecimal = normalized.contains('٫') || normalized.contains(',')
        val dotParts = normalized.split('.')
        val dotIsGrouping = !explicitDecimal && normalized.contains('.') &&
            (dotParts.last().length >= 3)

        val decimalSeparatorIndex = when {
            normalized.contains('٫') -> normalized.lastIndexOf('٫')
            normalized.contains(',') -> normalized.lastIndexOf(',')
            !dotIsGrouping && normalized.contains('.') -> normalized.lastIndexOf('.')
            else -> -1
        }
        val integerRaw = if (decimalSeparatorIndex >= 0) normalized.substring(0, decimalSeparatorIndex) else normalized
        val fractionRaw = if (decimalSeparatorIndex >= 0) normalized.substring(decimalSeparatorIndex + 1) else ""
        val sign = if (integerRaw.trim().startsWith('-')) "-" else ""
        val integerDigits = integerRaw.filter(Char::isDigit)
        val fractionDigits = fractionRaw.filter(Char::isDigit).take(2)
        val groupedInteger = integerDigits.reversed().chunked(3).joinToString(".").reversed()
        val signedInteger = sign + groupedInteger
        val formatted = if (decimalSeparatorIndex >= 0) "$signedInteger٫$fractionDigits" else signedInteger
        return PersianDateHelper.toPersianDigits(formatted)
    }

    /** Parses decimal numbers with optional thousands grouping and Persian decimal separator. */
    fun parseDoubleInput(raw: String): Double? {
        val normalized = PersianDateHelper.toEnglishDigits(raw).trim()
        if (normalized.isBlank()) return null
        val hasExplicitDecimal = normalized.contains('٫') || normalized.contains(',')
        val dotParts = normalized.split('.')
        val dotIsGrouping = !hasExplicitDecimal && normalized.contains('.') &&
            (dotParts.last().length >= 3)
        val decimalIndex = when {
            normalized.contains('٫') -> normalized.lastIndexOf('٫')
            normalized.contains(',') -> normalized.lastIndexOf(',')
            !dotIsGrouping && normalized.contains('.') -> normalized.lastIndexOf('.')
            else -> -1
        }
        val parsed = if (decimalIndex >= 0) {
            normalized.substring(0, decimalIndex).filter { it.isDigit() || it == '-' } +
                "." + normalized.substring(decimalIndex + 1).filter(Char::isDigit)
        } else {
            normalized.filter { it.isDigit() || it == '-' }
        }
        return parsed.toDoubleOrNull()
    }

    /**
     * Converts a number to Persian words (e.g. 1,250,000 -> یک میلیون و دویست و پنجاه هزار تومان)
     */
    fun numberToPersianWords(number: Long, unit: String = "تومان"): String {
        if (number == 0L) return "صفر $unit"
        val isNegative = number < 0
        var n = BigInteger.valueOf(number).abs()

        val yekan = arrayOf("", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه")
        val dahha = arrayOf("", "ده", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود")
        val dahha11 = arrayOf("ده", "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده")
        val sadha = arrayOf("", "یکصد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد")
        val tabaghat = arrayOf(
            "", "هزار", "میلیون", "میلیارد", "تریلیون", "کوادریلیون", "کوینتیلیون"
        )

        val parts = mutableListOf<String>()
        var level = 0

        while (n.signum() > 0) {
            val section = n.remainder(BigInteger.valueOf(1000L)).toInt()
            if (section > 0) {
                val secParts = mutableListOf<String>()
                val s = section / 100
                val d = (section % 100) / 10
                val y = section % 10

                if (s > 0) secParts.add(sadha[s])
                if (d == 1) {
                    secParts.add(dahha11[y])
                } else {
                    if (d > 0) secParts.add(dahha[d])
                    if (y > 0) secParts.add(yekan[y])
                }

                var text = secParts.joinToString(" و ")
                if (level > 0 && tabaghat[level].isNotBlank()) {
                    text += " ${tabaghat[level]}"
                }
                parts.add(0, text)
            }
            n = n.divide(BigInteger.valueOf(1000L))
            level++
        }

        val result = (if (isNegative) "منفی " else "") + parts.joinToString(" و ") + " " + unit
        return result.trim()
    }
}
