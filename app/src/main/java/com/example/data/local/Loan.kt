package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "loans", indices = [Index(value = ["loanName"]), Index(value = ["bankName"])])
data class Loan(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val loanName: String,
    val bankName: String,
    val totalAmount: Long = 0L,
    val notes: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val createdDateShamsi: String = ""
)

@Entity(
    tableName = "loan_installments",
    foreignKeys = [ForeignKey(entity = Loan::class, parentColumns = ["id"], childColumns = ["loanId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["loanId"]), Index(value = ["dueDateShamsi"]), Index(value = ["isPaid"])]
)
data class LoanInstallment(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val loanId: Long,
    val dueDateShamsi: String,
    val amount: Long,
    val isPaid: Boolean = false,
    val paidAt: Long? = null,
    val notes: String = ""
)
