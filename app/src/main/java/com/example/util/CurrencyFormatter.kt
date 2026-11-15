package com.example.util

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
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
        val digits = PersianDateHelper.toEnglishDigits(raw).filter { it.isDigit() }
        if (digits.isBlank()) return ""
        return digits.reversed().chunked(3).joinToString(".").reversed()
            .let(PersianDateHelper::toPersianDigits)
    }

    /** Parses numbers entered with Persian/English digits and optional group separators. */
    fun parseLongInput(raw: String): Long? = PersianDateHelper.toEnglishDigits(raw)
        .filter { it.isDigit() || it == '-' }.toLongOrNull()

    /** Parses decimal numbers entered with Persian/Arabic/English digits and decimal separators. */
    fun parseDoubleInput(raw: String): Double? = PersianDateHelper.toEnglishDigits(raw)
        .trim()
        .replace('٫', '.')
        .replace(',', '.')
        .toDoubleOrNull()

    /**
     * Converts a number to Persian words (e.g. 1,250,000 -> یک میلیون و دویست و پنجاه هزار تومان)
     */
    fun numberToPersianWords(number: Long, unit: String = "تومان"): String {
        if (number == 0L) return "صفر $unit"
        var n = number
        val isNegative = n < 0
        if (isNegative) n = -n

        val yekan = arrayOf("", "یک", "دو", "سه", "چهار", "پنج", "شش", "هفت", "هشت", "نه")
        val dahha = arrayOf("", "ده", "بیست", "سی", "چهل", "پنجاه", "شصت", "هفتاد", "هشتاد", "نود")
        val dahha11 = arrayOf("ده", "یازده", "دوازده", "سیزده", "چهارده", "پانزده", "شانزده", "هفده", "هجده", "نوزده")
        val sadha = arrayOf("", "یکصد", "دویست", "سیصد", "چهارصد", "پانصد", "ششصد", "هفتصد", "هشتصد", "نهصد")
        val tabaghat = arrayOf("", "هزار", "میلیون", "میلیارد", "تریلیون")

        val parts = mutableListOf<String>()
        var level = 0

        while (n > 0) {
            val section = (n % 1000).toInt()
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
            n /= 1000
            level++
        }

        val result = (if (isNegative) "منفی " else "") + parts.joinToString(" و ") + " " + unit
        return result.trim()
    }
}
