package com.example.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LoanDao {
    @Query("SELECT * FROM loans ORDER BY id DESC") fun getAllLoans(): Flow<List<Loan>>
    @Query("SELECT * FROM loans ORDER BY id ASC") suspend fun getAllLoansDirect(): List<Loan>
    @Query("SELECT * FROM loan_installments WHERE loanId = :loanId ORDER BY dueDateShamsi ASC, id ASC") fun getInstallments(loanId: Long): Flow<List<LoanInstallment>>
    @Query("SELECT * FROM loan_installments ORDER BY dueDateShamsi ASC, id ASC") fun getAllInstallments(): Flow<List<LoanInstallment>>
    @Query("SELECT * FROM loan_installments ORDER BY id ASC") suspend fun getAllInstallmentsDirect(): List<LoanInstallment>
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertLoan(loan: Loan): Long
    @Update suspend fun updateLoan(loan: Loan)
    @Delete suspend fun deleteLoan(loan: Loan)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertInstallment(item: LoanInstallment): Long
    @Update suspend fun updateInstallment(item: LoanInstallment)
    @Query("UPDATE loan_installments SET isPaid = :paid, paidAt = :paidAt WHERE id = :id") suspend fun setInstallmentPaid(id: Long, paid: Boolean, paidAt: Long?)
    @Query("DELETE FROM loan_installments WHERE id = :id") suspend fun deleteInstallment(id: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertLoans(items: List<Loan>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertInstallments(items: List<LoanInstallment>)
}
