package com.example

import com.example.util.PersianDateHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class PersianDateHelperTest {

    @Test
    fun formatsPersianAndArabicDigitsWithAutomaticSeparators() {
        assertEquals("۱۴۰۵/۱۰/۳۱", PersianDateHelper.formatDateInput("۱۴۰۵۱۰۳۱"))
        assertEquals("۱۴۰۵/۱۰/۳۱", PersianDateHelper.formatDateInput("١٤٠٥١٠٣١"))
        assertEquals("۱۴۰۵/۱۰", PersianDateHelper.formatDateInput("140510"))
    }

    @Test
    fun automaticDateSeparatorsPreserveCaretPositionAcrossYearAndMonthBoundaries() {
        val afterFirstMonthDigit = PersianDateHelper.formatDateInputWithCursor("۱۴۰۵1", 5)
        assertEquals("۱۴۰۵/۱", afterFirstMonthDigit.first)
        assertEquals(6, afterFirstMonthDigit.second)

        val middleOfDate = PersianDateHelper.formatDateInputWithCursor("۱۴۰۵۱۰۳۱", 5)
        assertEquals("۱۴۰۵/۱۰/۳۱", middleOfDate.first)
        assertEquals(6, middleOfDate.second)

        val endOfDate = PersianDateHelper.formatDateInputWithCursor("14051031", 8)
        assertEquals("۱۴۰۵/۱۰/۳۱", endOfDate.first)
        assertEquals(endOfDate.first.length, endOfDate.second)
    }

    @Test
    fun normalizesValidDateToCanonicalAsciiFormat() {
        assertEquals("1405/10/30", PersianDateHelper.normalizeAndValidateDate("۱۴۰۵/۱۰/۳۰"))
        assertEquals("1405/01/01", PersianDateHelper.normalizeAndValidateDate("1405-1-1"))
        assertEquals("1405/10/30", PersianDateHelper.normalizeAndValidateDate("14051030"))
    }

    @Test
    fun acceptsAndRejectsEsfandThirtyAccordingToJalaliLeapYear() {
        assertTrue(PersianDateHelper.isValidPersianDate(1403, 12, 30))
        assertFalse(PersianDateHelper.isValidPersianDate(1404, 12, 30))
        assertTrue(PersianDateHelper.isValidPersianDate(1408, 12, 30))
        assertFalse(PersianDateHelper.isValidPersianDate(1407, 12, 30))
    }

    @Test
    fun rejectsImpossibleDatesAndMalformedValues() {
        assertFalse(PersianDateHelper.isValidPersianDate(1405, 7, 31))
        assertFalse(PersianDateHelper.isValidPersianDate(1405, 13, 1))
        assertFalse(PersianDateHelper.isValidPersianDate(1405, 0, 1))
        assertThrows(IllegalArgumentException::class.java) {
            PersianDateHelper.normalizeAndValidateDate("1404/12/30")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PersianDateHelper.normalizeAndValidateDate("1405/13/01")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PersianDateHelper.normalizeAndValidateDate("1405/10")
        }
        assertThrows(IllegalArgumentException::class.java) {
            PersianDateHelper.normalizeAndValidateDate("1299/01/01")
        }
    }
}
