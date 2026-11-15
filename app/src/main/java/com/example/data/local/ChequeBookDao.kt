package com.example.data.local

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface ChequeBookDao {
    @Query("SELECT * FROM cheque_books ORDER BY id DESC")
    fun getAllChequeBooks(): Flow<List<ChequeBook>>

    @Query("SELECT * FROM cheque_books WHERE isActive = 1 ORDER BY id DESC")
    fun getActiveChequeBooks(): Flow<List<ChequeBook>>

    @Query("SELECT * FROM cheque_books WHERE id = :id")
    fun getChequeBookById(id: Long): Flow<ChequeBook?>

    @Query("SELECT * FROM cheque_books WHERE id = :id")
    suspend fun getChequeBookByIdDirect(id: Long): ChequeBook?

    @Query("SELECT COUNT(*) FROM cheques WHERE chequeBookId = :chequeBookId")
    suspend fun countLinkedCheques(chequeBookId: Long): Int

    @Query("SELECT * FROM cheque_books WHERE bankAccountId = :bankAccountId AND isActive = 1")
    fun getChequeBooksForAccount(bankAccountId: Long): Flow<List<ChequeBook>>

    @Query("SELECT * FROM cheque_books ORDER BY id ASC")
    suspend fun getAllChequeBooksDirect(): List<ChequeBook>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChequeBook(book: ChequeBook): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChequeBooks(books: List<ChequeBook>)

    @Update
    suspend fun updateChequeBook(book: ChequeBook)

    @Delete
    suspend fun deleteChequeBook(book: ChequeBook)

    @Query("UPDATE cheque_books SET usedLeaves = usedLeaves + 1 WHERE id = :id")
    suspend fun incrementUsedLeaves(id: Long)

    @Query("UPDATE cheque_books SET usedLeaves = max(0, usedLeaves - 1) WHERE id = :id")
    suspend fun decrementUsedLeaves(id: Long)
}
