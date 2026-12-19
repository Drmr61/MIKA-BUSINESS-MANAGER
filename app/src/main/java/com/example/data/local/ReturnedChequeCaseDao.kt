package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ReturnedChequeCaseDao {
    @Query("SELECT * FROM returned_cheque_cases WHERE id = :caseId")
    suspend fun getCaseById(caseId: Long): ReturnedChequeCase?

    @Query("SELECT * FROM returned_cheque_cases WHERE originalChequeId = :chequeId")
    suspend fun getCaseByOriginalChequeId(chequeId: Long): ReturnedChequeCase?

    @Query("SELECT * FROM returned_cheque_cases WHERE customerId = :customerId ORDER BY updatedAt DESC, id DESC")
    fun observeCasesForCustomer(customerId: Long): Flow<List<ReturnedChequeCase>>

    @Query("SELECT * FROM returned_cheque_cases WHERE state != 'CLOSED' ORDER BY updatedAt DESC, id DESC")
    fun observeUnresolvedCases(): Flow<List<ReturnedChequeCase>>

    @Query("SELECT * FROM returned_cheque_case_events WHERE caseId = :caseId ORDER BY effectiveAt ASC, id ASC")
    suspend fun getEventsForCase(caseId: Long): List<ReturnedChequeCaseEvent>

    @Query("SELECT * FROM returned_cheque_case_events WHERE idempotencyKey = :key LIMIT 1")
    suspend fun getEventByIdempotencyKey(key: String): ReturnedChequeCaseEvent?

    @Query("SELECT * FROM returned_cheque_case_events WHERE replacementChequeId = :chequeId LIMIT 1")
    suspend fun getReplacementChequeReceiptEvent(chequeId: Long): ReturnedChequeCaseEvent?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCase(case: ReturnedChequeCase): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun appendEvent(event: ReturnedChequeCaseEvent): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertCases(cases: List<ReturnedChequeCase>): List<Long>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun appendEvents(events: List<ReturnedChequeCaseEvent>): List<Long>

    @Query("SELECT * FROM returned_cheque_cases ORDER BY id ASC")
    suspend fun getAllCasesDirect(): List<ReturnedChequeCase>

    @Query("SELECT * FROM returned_cheque_case_events ORDER BY id ASC")
    suspend fun getAllEventsDirect(): List<ReturnedChequeCaseEvent>

    @Query("UPDATE returned_cheque_cases SET state = :state, updatedAt = :updatedAt WHERE id = :caseId")
    suspend fun updateProjection(caseId: Long, state: String, updatedAt: Long): Int
}