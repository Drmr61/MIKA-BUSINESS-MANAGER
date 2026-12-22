package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ChequeTransferDao {
    @Query("SELECT * FROM cheque_transfer_records ORDER BY id ASC")
    suspend fun getAllTransfersDirect(): List<ChequeTransferRecord>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransfers(records: List<ChequeTransferRecord>)

    @Query("SELECT * FROM cheque_transfer_records WHERE chequeId = :chequeId ORDER BY id ASC")
    suspend fun getTransfersForChequeDirect(chequeId: Long): List<ChequeTransferRecord>

    @Query("SELECT * FROM cheque_transfer_records WHERE id = :id")
    suspend fun getTransferByIdDirect(id: Long): ChequeTransferRecord?

    @Query("SELECT * FROM cheque_transfer_records WHERE chequeId = :chequeId AND status = 'فعال' ORDER BY id DESC LIMIT 1")
    suspend fun getActiveTransferForChequeDirect(chequeId: Long): ChequeTransferRecord?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransfer(record: ChequeTransferRecord): Long

    @Update
    suspend fun updateTransfer(record: ChequeTransferRecord)
}

@Dao
interface ChequeDao {
    @Query("SELECT * FROM cheques ORDER BY dueDateShamsi ASC")
    fun getAllCheques(): Flow<List<Cheque>>

    @Query("SELECT * FROM cheques WHERE status = :status ORDER BY dueDateShamsi ASC")
    fun getChequesByStatus(status: String): Flow<List<Cheque>>

    @Query("SELECT * FROM cheques WHERE id = :id")
    fun getChequeById(id: Long): Flow<Cheque?>

    @Query("SELECT * FROM cheques WHERE id = :id")
    suspend fun getChequeByIdDirect(id: Long): Cheque?

    @Query("SELECT COUNT(*) FROM cheques WHERE chequeBookId = :chequeBookId AND chequeNumber = :chequeNumber AND id != :excludeChequeId")
    suspend fun countChequeBookLeafDuplicates(chequeBookId: Long, chequeNumber: String, excludeChequeId: Long): Int

    @Query("SELECT * FROM cheques WHERE customerId = :customerId ORDER BY dueDateShamsi ASC")
    fun getChequesForCustomer(customerId: Long): Flow<List<Cheque>>

    @Query("SELECT * FROM cheques WHERE invoiceNumber = :invoiceNumber")
    suspend fun getChequesForInvoiceDirect(invoiceNumber: String): List<Cheque>

    @Query("SELECT * FROM cheques WHERE status = 'در_انتظار_وصول' ORDER BY dueDateShamsi ASC")
    fun getPendingCheques(): Flow<List<Cheque>>

    @Query("SELECT COUNT(*) FROM cheques WHERE status = 'در_انتظار_وصول'")
    fun getPendingChequeCount(): Flow<Int>

    @Query("SELECT * FROM cheques ORDER BY id ASC")
    suspend fun getAllChequesDirect(): List<Cheque>

    @Query("SELECT SUM(amount) FROM cheques WHERE status = 'در_انتظار_وصول'")
    fun getTotalPendingAmount(): Flow<Long?>

    @Query("SELECT * FROM cheques WHERE type = :type ORDER BY dueDateShamsi ASC")
    fun getChequesByType(type: String): Flow<List<Cheque>>

    @Query("SELECT * FROM cheques WHERE type = :type AND status = :status ORDER BY dueDateShamsi ASC")
    fun getChequesByTypeAndStatus(type: String, status: String): Flow<List<Cheque>>

    @Query("SELECT * FROM cheques WHERE type = :type AND status = 'در_انتظار_وصول' ORDER BY dueDateShamsi ASC")
    fun getPendingChequesByType(type: String): Flow<List<Cheque>>

    @Query("SELECT COUNT(*) FROM cheques WHERE type = :type AND status = 'در_انتظار_وصول'")
    fun getPendingChequeCountByType(type: String): Flow<Int>

    @Query("SELECT SUM(amount) FROM cheques WHERE type = :type AND status = 'در_انتظار_وصول'")
    fun getTotalPendingAmountByType(type: String): Flow<Long?>

    @Query("SELECT * FROM cheques WHERE type = :type ORDER BY id ASC")
    suspend fun getAllChequesByTypeDirect(type: String): List<Cheque>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCheque(cheque: Cheque): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCheques(cheques: List<Cheque>)

    @Update
    suspend fun updateCheque(cheque: Cheque)

    @Delete
    suspend fun deleteCheque(cheque: Cheque)

    @Query("DELETE FROM cheques WHERE invoiceNumber = :invoiceNumber")
    suspend fun deleteChequesForInvoice(invoiceNumber: String)

    @Query("UPDATE cheques SET status = :status, depositedBankAccountId = :bankAccountId, clearedDateShamsi = :clearDate WHERE id = :id")
    suspend fun updateChequeStatus(id: Long, status: String, bankAccountId: Long?, clearDate: String)
}
