package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "cheque_books",
    indices = [
        Index(value = ["bankAccountId"]),
        Index(value = ["seriesNumber"])
    ]
)
data class ChequeBook(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val bankAccountId: Long? = null,
    val bankTitle: String, // e.g. بانک ملت - حساب جاری
    val seriesNumber: String, // شناسه سری یا کد صیادی دسته‌چک
    val startNumber: Long, // شماره اولین برگ (مثلاً ۱۰۰۱)
    val endNumber: Long, // شماره آخرین برگ (مثلاً ۱۰۵۰)
    val totalLeaves: Int, // تعداد کل برگ‌ها (مثلاً ۵۰)
    val usedLeaves: Int = 0, // تعداد برگ‌های صادرشده
    val issueDateShamsi: String = "", // تاریخ تحویل از بانک
    val notes: String = "",
    val isActive: Boolean = true,
    @ColumnInfo(defaultValue = "''") val voidedLeafNumbers: String = ""
) {
    val remainingLeaves: Int
        get() = maxOf(0, totalLeaves - usedLeaves)

    fun containsLeaf(leafNumber: Long): Boolean {
        return leafNumber in startNumber..endNumber
    }

    /**
     * Returns the lowest leaf number that is neither issued nor voided.
     * usedLeaves is a count, not a position: it cannot safely identify the
     * next leaf when users issue or void leaves out of numerical order.
     */
    fun nextAvailableLeaf(
        issuedLeafNumbers: Set<Long>,
        voidedLeafNumbers: Set<Long>
    ): Long? {
        if (startNumber <= 0L || endNumber < startNumber) return null
        val occupied = (issuedLeafNumbers.asSequence() + voidedLeafNumbers.asSequence())
            .filter { it in startNumber..endNumber }
            .distinct()
            .sorted()
        var candidate = startNumber
        for (number in occupied) {
            if (number < candidate) continue
            if (number > candidate) return candidate
            if (candidate == endNumber) return null
            candidate++
        }
        return candidate.takeIf { it <= endNumber }
    }
}
