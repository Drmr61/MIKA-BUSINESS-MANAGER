package com.example.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class InvoiceWithItems(
    val invoice: Invoice,
    val items: List<InvoiceItem>,
    val payments: List<InvoicePayment> = emptyList()
)

@Dao
interface InvoiceDao {
    @Query("SELECT * FROM invoices ORDER BY timestamp DESC")
    fun getAllInvoices(): Flow<List<Invoice>>

    @Query("SELECT * FROM invoices ORDER BY id ASC")
    suspend fun getAllInvoicesDirect(): List<Invoice>

    @Query("SELECT * FROM invoices WHERE id = :id")
    fun getInvoiceById(id: Long): Flow<Invoice?>

    @Query("SELECT * FROM invoices WHERE id = :id")
    suspend fun getInvoiceByIdDirect(id: Long): Invoice?

    @Query("SELECT * FROM invoices WHERE invoiceNumber = :invoiceNumber LIMIT 1")
    suspend fun getInvoiceByNumberDirect(invoiceNumber: String): Invoice?

    @Query("SELECT * FROM invoices WHERE type = :type ORDER BY timestamp DESC")
    fun getInvoicesByType(type: String): Flow<List<Invoice>>

    @Query("SELECT * FROM invoices WHERE customerId = :customerId ORDER BY timestamp DESC")
    fun getInvoicesByCustomer(customerId: Long): Flow<List<Invoice>>

    @Query("SELECT * FROM invoices ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentInvoices(limit: Int = 10): Flow<List<Invoice>>

    @Query("SELECT * FROM invoices WHERE remainingBalance > 0 AND status = 'قطعی' ORDER BY timestamp DESC")
    fun getUnpaidInvoices(): Flow<List<Invoice>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoice(invoice: Invoice): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoices(invoices: List<Invoice>)

    @Update
    suspend fun updateInvoice(invoice: Invoice)

    @Delete
    suspend fun deleteInvoice(invoice: Invoice)

    // Items
    @Query("SELECT * FROM invoice_items WHERE isCurrent = 1 ORDER BY id ASC")
    fun getAllInvoiceItems(): Flow<List<InvoiceItem>>

    // Includes current and archived revisions for backup, audit and integrity checks.
    @Query("SELECT * FROM invoice_items ORDER BY id ASC")
    suspend fun getAllInvoiceItemsDirect(): List<InvoiceItem>

    @Query("SELECT * FROM invoice_items WHERE isCurrent = 1 ORDER BY id ASC")
    suspend fun getAllCurrentInvoiceItemsDirect(): List<InvoiceItem>

    @Query("SELECT * FROM invoice_items WHERE invoiceId = :invoiceId AND isCurrent = 1 ORDER BY id ASC")
    fun getItemsForInvoice(invoiceId: Long): Flow<List<InvoiceItem>>

    @Query("SELECT * FROM invoice_items WHERE invoiceId = :invoiceId AND isCurrent = 1 ORDER BY id ASC")
    suspend fun getItemsForInvoiceDirect(invoiceId: Long): List<InvoiceItem>

    @Query("UPDATE invoice_items SET isCurrent = 0 WHERE invoiceId = :invoiceId AND isCurrent = 1")
    suspend fun archiveCurrentItemsForInvoice(invoiceId: Long): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoiceItems(items: List<InvoiceItem>)

    @Update
    suspend fun updateInvoiceItems(items: List<InvoiceItem>): Int

    // Strict insertion for repository-controlled invoice edits. Existing identities
    // must never be silently replaced by a row from another invoice.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoiceItemsStrict(items: List<InvoiceItem>): List<Long>

    @Query("DELETE FROM invoice_items WHERE invoiceId = :invoiceId")
    suspend fun deleteItemsForInvoice(invoiceId: Long)

    // Multi Payments
    @Query("SELECT * FROM invoice_payments ORDER BY id ASC")
    fun getAllInvoicePayments(): Flow<List<InvoicePayment>>

    @Query("SELECT * FROM invoice_payments ORDER BY id ASC")
    suspend fun getAllInvoicePaymentsDirect(): List<InvoicePayment>

    @Query("SELECT * FROM invoice_payments WHERE invoiceId = :invoiceId")
    fun getPaymentsForInvoice(invoiceId: Long): Flow<List<InvoicePayment>>

    @Query("SELECT * FROM invoice_payments WHERE invoiceId = :invoiceId")
    suspend fun getPaymentsForInvoiceDirect(invoiceId: Long): List<InvoicePayment>

    @Query("SELECT * FROM invoice_payments WHERE id = :id")
    suspend fun getPaymentByIdDirect(id: Long): InvoicePayment?

    @Query("SELECT * FROM invoice_payments WHERE chequeId = :chequeId LIMIT 1")
    suspend fun getPaymentByChequeIdDirect(chequeId: Long): InvoicePayment?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoicePayment(payment: InvoicePayment): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoicePaymentStrict(payment: InvoicePayment): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoicePayments(payments: List<InvoicePayment>): List<Long>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInvoicePaymentsStrict(payments: List<InvoicePayment>): List<Long>

    @Update
    suspend fun updatePayment(payment: InvoicePayment)

    @Delete
    suspend fun deletePayment(payment: InvoicePayment)

    @Query("DELETE FROM invoice_payments WHERE invoiceId = :invoiceId")
    suspend fun deletePaymentsForInvoice(invoiceId: Long)

    @Query("UPDATE invoices SET paidAmount = :paidAmount, remainingBalance = :remainingBalance WHERE id = :id")
    suspend fun updateInvoiceFinancials(id: Long, paidAmount: Long, remainingBalance: Long)

    @Query("SELECT COUNT(*) FROM invoices WHERE type = :type")
    suspend fun getInvoiceCountByType(type: String): Int
}

@Dao
interface StockDao {
    @Query("SELECT * FROM stock_movements ORDER BY timestamp DESC")
    fun getAllMovements(): Flow<List<StockMovement>>

    @Query("SELECT * FROM stock_movements ORDER BY id ASC")
    suspend fun getAllMovementsDirect(): List<StockMovement>

    @Query("SELECT * FROM stock_movements WHERE productId = :productId ORDER BY timestamp DESC")
    fun getMovementsForProduct(productId: Long): Flow<List<StockMovement>>

    @Query("SELECT * FROM stock_movements WHERE productId = :productId ORDER BY id ASC")
    suspend fun getMovementsForProductDirect(productId: Long): List<StockMovement>

    // Stock history is append-only: a duplicate primary key must fail, never replace an old event.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMovement(movement: StockMovement): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMovements(movements: List<StockMovement>)
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM financial_transactions ORDER BY timestamp DESC")
    fun getAllTransactions(): Flow<List<FinancialTransaction>>

    @Query("SELECT * FROM financial_transactions ORDER BY id ASC")
    suspend fun getAllTransactionsDirect(): List<FinancialTransaction>

    @Query("SELECT * FROM financial_transactions ORDER BY timestamp DESC LIMIT :limit")
    fun getRecentTransactions(limit: Int = 10): Flow<List<FinancialTransaction>>

    @Query("SELECT * FROM financial_transactions WHERE customerId = :customerId ORDER BY timestamp DESC")
    fun getTransactionsForCustomer(customerId: Long): Flow<List<FinancialTransaction>>

    @Query("SELECT * FROM financial_transactions WHERE bankAccountId = :bankAccountId OR toBankAccountId = :bankAccountId ORDER BY timestamp DESC")
    fun getTransactionsForAccount(bankAccountId: Long): Flow<List<FinancialTransaction>>

    @Query("SELECT * FROM financial_transactions WHERE bankAccountId = :bankAccountId OR toBankAccountId = :bankAccountId ORDER BY timestamp DESC")
    suspend fun getTransactionsForAccountDirect(bankAccountId: Long): List<FinancialTransaction>

    @Query("SELECT * FROM financial_transactions WHERE referenceInvoiceNumber = :invoiceNumber ORDER BY timestamp DESC")
    fun getTransactionsForInvoice(invoiceNumber: String): Flow<List<FinancialTransaction>>

    @Query("SELECT * FROM financial_transactions WHERE referenceInvoiceNumber = :invoiceNumber ORDER BY timestamp DESC")
    suspend fun getTransactionsForInvoiceDirect(invoiceNumber: String): List<FinancialTransaction>

    // Return the currently effective ledger event for a payment. Older rows remain
    // immutable and linked to the same payment ID; a row with a recorded reversal is
    // historical and must not be mistaken for the current event.
    @Query("""
        SELECT original.* FROM financial_transactions AS original
        WHERE original.invoicePaymentId = :paymentId
          AND NOT EXISTS (
              SELECT 1 FROM financial_transactions AS reversal
              WHERE reversal.reversalOfTransactionId = original.id
          )
        ORDER BY original.id DESC
        LIMIT 1
    """)
    suspend fun getTransactionByInvoicePaymentIdDirect(paymentId: Long): FinancialTransaction?

    @Query("SELECT * FROM financial_transactions WHERE id = :transactionId LIMIT 1")
    suspend fun getTransactionByIdDirect(transactionId: Long): FinancialTransaction?

    @Query("SELECT * FROM financial_transactions WHERE reversalOfTransactionId = :originalTransactionId LIMIT 1")
    suspend fun getReversalForTransactionDirect(originalTransactionId: Long): FinancialTransaction?

    @Query("""
        SELECT original.* FROM financial_transactions AS original
        WHERE original.invoicePaymentId = :paymentId
          AND NOT EXISTS (
              SELECT 1 FROM financial_transactions AS reversal
              WHERE reversal.reversalOfTransactionId = original.id
          )
        ORDER BY original.id ASC
    """)
    suspend fun getTransactionsByInvoicePaymentIdDirect(paymentId: Long): List<FinancialTransaction>

    @Query("""
        SELECT * FROM financial_transactions
        WHERE referenceInvoiceNumber = :invoiceNumber
          AND type = :transactionType
          AND amount = :amount
          AND paymentMethod = :paymentMethod
          AND trackingNumber = :trackingNumber
          AND invoicePaymentId IS NULL
        ORDER BY id ASC
    """)
    suspend fun getLegacyInvoicePaymentTransactionsDirect(
        invoiceNumber: String,
        transactionType: String,
        amount: Long,
        paymentMethod: String,
        trackingNumber: String
    ): List<FinancialTransaction>

    // Financial event history is append-only at insertion time: duplicate IDs must fail.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransaction(transaction: FinancialTransaction): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertTransactions(transactions: List<FinancialTransaction>)

    @Delete
    suspend fun deleteTransaction(transaction: FinancialTransaction)
}

@Dao
interface AccountAndSettingsDao {
    @Query("SELECT * FROM bank_accounts ORDER BY id ASC")
    fun getAllAccounts(): Flow<List<BankAccount>>

    @Query("SELECT * FROM bank_accounts ORDER BY id ASC")
    suspend fun getAllAccountsDirect(): List<BankAccount>

    @Query("SELECT * FROM bank_accounts WHERE isActive = 1 ORDER BY id ASC")
    fun getActiveAccounts(): Flow<List<BankAccount>>

    @Query("SELECT * FROM bank_accounts WHERE isActive = 1 ORDER BY id ASC")
    suspend fun getActiveAccountsDirect(): List<BankAccount>

    @Query("SELECT * FROM bank_accounts WHERE id = :id")
    fun getAccountById(id: Long): Flow<BankAccount?>

    @Query("SELECT * FROM bank_accounts WHERE id = :id")
    suspend fun getAccountByIdDirect(id: Long): BankAccount?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAccount(account: BankAccount): Long

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAccounts(accounts: List<BankAccount>)

    @Update
    suspend fun updateAccount(account: BankAccount)

    @Delete
    suspend fun deleteAccount(account: BankAccount)

    @Query("UPDATE bank_accounts SET currentBalance = currentBalance + :delta WHERE id = :id")
    suspend fun adjustAccountBalance(id: Long, delta: Long)

    @Query("UPDATE bank_accounts SET isActive = :isActive WHERE id = :id")
    suspend fun setAccountActiveStatus(id: Long, isActive: Boolean)

    // Settings
    @Query("SELECT * FROM business_settings WHERE id = 1")
    fun getSettings(): Flow<BusinessSettings?>

    @Query("SELECT * FROM business_settings WHERE id = 1")
    suspend fun getSettingsDirect(): BusinessSettings?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateSettings(settings: BusinessSettings)
}
