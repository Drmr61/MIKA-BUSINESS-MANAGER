package com.example.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
import com.example.data.repository.MovingAverageCosting
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

internal fun validateChequeTransferRestoreRecord(record: ChequeTransferRecord) {
    require(record.id > 0L && record.chequeId > 0L) {
        "شناسه گردش یا چک در فایل پشتیبان معتبر نیست؛ بازیابی متوقف شد."
    }
    require(record.sourceInvoiceId == null || record.sourceInvoiceId > 0L) {
        "شناسه فاکتور مبدأ گردش چک معتبر نیست."
    }
    require(record.sourceInvoicePaymentId == null ||
        (record.sourceInvoicePaymentId > 0L && record.sourceInvoiceId != null)) {
        "شناسه پرداخت مبدأ گردش چک معتبر نیست یا فاکتور مبدأ ندارد."
    }
    require(record.destinationInvoiceId == null || record.destinationInvoiceId > 0L) {
        "شناسه فاکتور مقصد گردش چک معتبر نیست."
    }
    require(record.destinationInvoicePaymentId == null ||
        (record.destinationInvoicePaymentId > 0L && record.destinationInvoiceId != null)) {
        "شناسه پرداخت مقصد گردش چک معتبر نیست یا فاکتور مقصد ندارد."
    }
    require(record.destinationFinancialTransactionId == null || record.destinationFinancialTransactionId > 0L) {
        "شناسه تراکنش مقصد گردش چک معتبر نیست."
    }
    require(record.reversalFinancialTransactionId == null || record.reversalFinancialTransactionId > 0L) {
        "شناسه تراکنش معکوس گردش چک معتبر نیست."
    }
    require(record.destinationType in setOf(
        ChequeTransferDestination.MANUAL,
        ChequeTransferDestination.EXPENSE,
        ChequeTransferDestination.PURCHASE_INVOICE
    )) { "نوع مقصد گردش چک در فایل پشتیبان ناشناخته است." }
    require(record.status in setOf(
        ChequeTransferStatus.ACTIVE,
        ChequeTransferStatus.RETURNED_TO_BUSINESS,
        ChequeTransferStatus.BANK_BOUNCED
    )) { "وضعیت گردش چک در فایل پشتیبان ناشناخته است." }
    require(record.amount > 0L) { "مبلغ گردش چک باید بزرگ‌تر از صفر باشد." }
    require(record.recipientName.isNotBlank()) { "نام گیرنده در گردش چک خالی است." }
    PersianDateHelper.normalizeAndValidateDate(record.transferredDateShamsi)
    if (record.returnedDateShamsi.isNotBlank()) {
        PersianDateHelper.normalizeAndValidateDate(record.returnedDateShamsi)
    }
    when (record.destinationType) {
        ChequeTransferDestination.MANUAL -> require(
            record.destinationInvoiceId == null &&
                record.destinationInvoicePaymentId == null &&
                record.destinationFinancialTransactionId == null
        ) { "واگذاری مستقل چک نباید به فاکتور یا تراکنش مقصد متصل باشد." }
        ChequeTransferDestination.EXPENSE -> require(
            record.destinationInvoiceId == null &&
                record.destinationInvoicePaymentId == null &&
                record.destinationFinancialTransactionId != null
        ) { "گردش چک بابت هزینه باید فقط به تراکنش هزینه معتبر متصل باشد." }
        ChequeTransferDestination.PURCHASE_INVOICE -> require(
            record.destinationInvoiceId != null &&
                record.destinationFinancialTransactionId != null
        ) { "گردش چک بابت فاکتور خرید باید به فاکتور و تراکنش مقصد متصل باشد." }
    }
}

internal fun validateChequeTransferRestoreRelations(
    record: ChequeTransferRecord,
    chequesById: Map<Long, Cheque>,
    invoicesById: Map<Long, Invoice>,
    paymentsById: Map<Long, InvoicePayment>,
    transactionsById: Map<Long, FinancialTransaction>
) {
    val cheque = chequesById[record.chequeId]
        ?: throw IllegalArgumentException("چک مرتبط با گردش در اطلاعات بازیابی‌شده پیدا نشد.")
    require(cheque.type == ChequeType.RECEIVABLE && cheque.amount == record.amount) {
        "نوع یا مبلغ چک با گردش ثبت‌شده تطابق ندارد."
    }
    record.sourceInvoiceId?.let { sourceInvoiceId ->
        require(invoicesById.containsKey(sourceInvoiceId) && cheque.invoiceId == sourceInvoiceId) {
            "فاکتور مبدأ گردش با فاکتور ثبت‌شده روی چک تطابق ندارد."
        }
    }
    record.sourceInvoicePaymentId?.let { paymentId ->
        val payment = paymentsById[paymentId]
            ?: throw IllegalArgumentException("پرداخت مبدأ گردش چک پیدا نشد.")
        require(
            payment.invoiceId == record.sourceInvoiceId &&
                payment.chequeId == cheque.id &&
                payment.amount == record.amount &&
                payment.method in setOf(PaymentMethod.CHEQUE, PaymentMethod.RECEIVED_CHEQUE) &&
                (payment.trackingNumber.isBlank() || payment.trackingNumber == cheque.chequeNumber)
        ) { "پرداخت مبدأ به فاکتور یا چک دیگری تعلق دارد یا مبلغ و روش آن ناسازگار است." }
    }
    when (record.destinationType) {
        ChequeTransferDestination.MANUAL -> Unit
        ChequeTransferDestination.EXPENSE -> {
            val destinationTransactionId = requireNotNull(record.destinationFinancialTransactionId)
            val transaction = transactionsById[destinationTransactionId]
                ?: throw IllegalArgumentException("تراکنش هزینه مقصد گردش چک پیدا نشد.")
            require(
                transaction.type == "هزینه" &&
                    transaction.amount == record.amount &&
                    transaction.paymentMethod == PaymentMethod.RECEIVED_CHEQUE &&
                    transaction.trackingNumber == cheque.chequeNumber &&
                    transaction.invoicePaymentId == null &&
                    transaction.referenceInvoiceNumber.isBlank()
            ) { "تراکنش مقصد با هزینه ثبت‌شده و چک واگذارشده تطابق ندارد." }
        }
        ChequeTransferDestination.PURCHASE_INVOICE -> {
            val invoiceId = requireNotNull(record.destinationInvoiceId)
            val invoice = invoicesById[invoiceId]
                ?: throw IllegalArgumentException("فاکتور خرید مقصد گردش چک پیدا نشد.")
            require(invoice.type == "خرید") { "مقصد گردش چک باید فاکتور خرید باشد." }
            val destinationTransactionId = requireNotNull(record.destinationFinancialTransactionId)
            val transaction = transactionsById[destinationTransactionId]
                ?: throw IllegalArgumentException("تراکنش تسویه فاکتور مقصد پیدا نشد.")
            val transactionPaymentId = transaction.invoicePaymentId
            if (record.destinationInvoicePaymentId != null && transactionPaymentId != null) {
                require(record.destinationInvoicePaymentId == transactionPaymentId) {
                    "پرداخت مقصد گردش چک با پرداخت متصل به تراکنش تسویه یکسان نیست."
                }
            }
            val linkedPaymentId = record.destinationInvoicePaymentId ?: transactionPaymentId
            linkedPaymentId?.let { paymentId ->
                val payment = paymentsById[paymentId]
                    ?: throw IllegalArgumentException("پرداخت فاکتور خرید مقصد گردش چک پیدا نشد.")
                require(
                    payment.invoiceId == invoice.id &&
                        payment.chequeId == cheque.id &&
                        payment.amount == record.amount &&
                        payment.method == PaymentMethod.RECEIVED_CHEQUE &&
                        (payment.trackingNumber.isBlank() || payment.trackingNumber == cheque.chequeNumber)
                ) { "پرداخت مقصد به فاکتور یا چک دیگری تعلق دارد یا مبلغ و روش آن ناسازگار است." }
            }
            require(
                transaction.type == "پرداخت_به_تأمین_کننده" &&
                    transaction.amount == record.amount &&
                    transaction.paymentMethod == PaymentMethod.RECEIVED_CHEQUE &&
                    transaction.trackingNumber == cheque.chequeNumber &&
                    transaction.referenceInvoiceNumber == invoice.invoiceNumber &&
                    (linkedPaymentId == null || transactionPaymentId == linkedPaymentId)
            ) { "تراکنش تسویه مقصد با فاکتور خرید یا چک واگذارشده تطابق ندارد." }
        }
    }
}

internal data class ChequeTransferRestorePlan(
    val recordsToInsert: List<ChequeTransferRecord>,
    val sourceToLocalId: Map<Long, Long>
)

internal fun planChequeTransferRestore(
    incoming: List<ChequeTransferRecord>,
    existing: List<ChequeTransferRecord>
): ChequeTransferRestorePlan {
    incoming.forEach(::validateChequeTransferRestoreRecord)
    require(incoming.all { it.id > 0L }) { "شناسه گردش چک در فایل پشتیبان معتبر نیست؛ بازیابی متوقف شد." }
    require(incoming.map { it.id }.distinct().size == incoming.size) {
        "فایل پشتیبان دارای شناسه تکراری برای گردش چک است؛ بازیابی متوقف شد."
    }

    fun sameActiveTransferEvent(left: ChequeTransferRecord, right: ChequeTransferRecord): Boolean =
        left.chequeId == right.chequeId &&
            left.destinationType == right.destinationType &&
            left.sourceInvoiceId == right.sourceInvoiceId &&
            left.sourceInvoicePaymentId == right.sourceInvoicePaymentId &&
            left.destinationInvoiceId == right.destinationInvoiceId &&
            left.destinationInvoicePaymentId == right.destinationInvoicePaymentId &&
            left.destinationFinancialTransactionId == right.destinationFinancialTransactionId &&
            left.recipientName.trim() == right.recipientName.trim() &&
            left.amount == right.amount &&
            left.transferredDateShamsi == right.transferredDateShamsi

    val existingById = existing.associateBy { it.id }
    incoming.forEach { row ->
        val sameId = existingById[row.id]
        require(sameId == null || sameId == row) {
            "شناسه گردش چک با سابقه متفاوتی در دستگاه مقصد برخورد دارد؛ بازیابی متوقف شد."
        }
    }

    val existingActiveByCheque = existing.filter { it.status == ChequeTransferStatus.ACTIVE }
        .groupBy { it.chequeId }
    val incomingActiveByCheque = linkedMapOf<Long, ChequeTransferRecord>()
    val insert = mutableListOf<ChequeTransferRecord>()
    val idMap = linkedMapOf<Long, Long>()

    incoming.forEach { row ->
        val exactIdMatch = existingById[row.id]
        if (row.status != ChequeTransferStatus.ACTIVE) {
            if (exactIdMatch != null) {
                idMap[row.id] = exactIdMatch.id
            } else {
                insert += row
                idMap[row.id] = row.id
            }
            return@forEach
        }

        val existingActive = existingActiveByCheque[row.chequeId].orEmpty()
        if (existingActive.isNotEmpty()) {
            require(existingActive.size == 1 && sameActiveTransferEvent(existingActive.single(), row)) {
                "برای این چک یک واگذاری فعال متفاوت یا مبهم در دستگاه مقصد ثبت شده است؛ بازیابی متوقف شد."
            }
            idMap[row.id] = existingActive.single().id
            return@forEach
        }

        val priorIncoming = incomingActiveByCheque[row.chequeId]
        if (priorIncoming == null) {
            incomingActiveByCheque[row.chequeId] = row
            insert += row
            idMap[row.id] = row.id
        } else {
            require(sameActiveTransferEvent(priorIncoming, row)) {
                "فایل پشتیبان برای یک چک چند واگذاری فعال متفاوت دارد؛ بازیابی متوقف شد."
            }
            idMap[row.id] = priorIncoming.id
        }
    }

    return ChequeTransferRestorePlan(insert, idMap)
}

object BackupHelper {

    suspend fun createBackupJson(repository: BusinessRepository): String {
        val root = JSONObject()
        root.put("version", 6)
        root.put("schemaVersion", 6)
        root.put("createdAt", System.currentTimeMillis())
        root.put("createdShamsi", PersianDateHelper.getTodayPersianString())

        val data = repository.getAllDataForBackup()

        // 1. Settings
        val settings = data["settings"] as? BusinessSettings ?: BusinessSettings()
        val settingsObj = JSONObject().apply {
            put("id", settings.id)
            put("businessName", settings.businessName)
            put("ownerName", settings.ownerName)
            put("phoneNumber", settings.phoneNumber)
            put("mobileNumber", settings.mobileNumber)
            put("address", settings.address)
            put("nationalId", settings.nationalId)
            put("taxPercent", settings.taxPercent)
            put("currency", settings.currency)
            put("preventNegativeStock", settings.preventNegativeStock)
            put("invoiceFooterNote", settings.invoiceFooterNote)
        }
        root.put("settings", settingsObj)

        // 2. Bank Accounts
        @Suppress("UNCHECKED_CAST")
        val accounts = data["accounts"] as? List<BankAccount> ?: emptyList()
        val accountsArray = JSONArray()
        for (acc in accounts) {
            val obj = JSONObject()
            obj.put("id", acc.id)
            obj.put("title", acc.title)
            obj.put("type", acc.type)
            obj.put("accountNumber", acc.accountNumber)
            obj.put("cardNumber", acc.cardNumber)
            obj.put("bankName", acc.bankName)
            obj.put("currentBalance", acc.currentBalance)
            obj.put("isActive", acc.isActive)
            accountsArray.put(obj)
        }
        root.put("accounts", accountsArray)

        // 3. Customers
        @Suppress("UNCHECKED_CAST")
        val customers = data["customers"] as? List<Customer> ?: emptyList()
        val customersArray = JSONArray()
        for (c in customers) {
            val obj = JSONObject()
            obj.put("id", c.id)
            obj.put("code", c.code)
            obj.put("name", c.name)
            obj.put("phone", c.phone)
            obj.put("altPhone", c.altPhone)
            obj.put("address", c.address)
            obj.put("type", c.type)
            obj.put("creditLimit", c.creditLimit)
            obj.put("currentBalance", c.currentBalance)
            obj.put("notes", c.notes)
            obj.put("createdAt", c.createdAt)
            customersArray.put(obj)
        }
        root.put("customers", customersArray)

        // 4. Products
        @Suppress("UNCHECKED_CAST")
        val products = data["products"] as? List<Product> ?: emptyList()
        val productsArray = JSONArray()
        for (p in products) {
            val obj = JSONObject()
            obj.put("id", p.id)
            obj.put("code", p.code)
            obj.put("barcode", p.barcode)
            obj.put("name", p.name)
            obj.put("category", p.category)
            obj.put("unit", p.unit)
            obj.put("purchasePrice", p.purchasePrice)
            obj.put("salePrice", p.salePrice)
            obj.put("currentStock", p.currentStock)
            obj.put("minStockAlert", p.minStockAlert)
            obj.put("isService", p.isService)
            obj.put("description", p.description)
            productsArray.put(obj)
        }
        root.put("products", productsArray)

        // 5. Invoices
        @Suppress("UNCHECKED_CAST")
        val invoices = data["invoices"] as? List<Invoice> ?: emptyList()
        val invoicesArray = JSONArray()
        for (inv in invoices) {
            val obj = JSONObject()
            obj.put("id", inv.id)
            obj.put("invoiceNumber", inv.invoiceNumber)
            obj.put("type", inv.type)
            obj.put("customerId", inv.customerId)
            obj.put("customerName", inv.customerName)
            obj.put("dateShamsi", inv.dateShamsi)
            obj.put("timestamp", inv.timestamp)
            obj.put("dueDateShamsi", inv.dueDateShamsi)
            obj.put("subtotal", inv.subtotal)
            obj.put("discountAmount", inv.discountAmount)
            obj.put("taxAmount", inv.taxAmount)
            obj.put("taxPercent", inv.taxPercent)
            if (inv.purchaseTaxRecoverable != null) obj.put("purchaseTaxRecoverable", inv.purchaseTaxRecoverable)
            obj.put("finalTotal", inv.finalTotal)
            obj.put("paidAmount", inv.paidAmount)
            obj.put("remainingBalance", inv.remainingBalance)
            obj.put("paymentMethod", inv.paymentMethod)
            if (inv.bankAccountId != null) {
                obj.put("bankAccountId", inv.bankAccountId)
            }
            obj.put("status", inv.status)
            obj.put("notes", inv.notes)
            if (inv.sourceInvoiceId != null) obj.put("sourceInvoiceId", inv.sourceInvoiceId)
            invoicesArray.put(obj)
        }
        root.put("invoices", invoicesArray)

        // 6. Invoice Items
        @Suppress("UNCHECKED_CAST")
        val invoiceItems = data["invoice_items"] as? List<InvoiceItem> ?: emptyList()
        val itemsArray = JSONArray()
        for (item in invoiceItems) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("invoiceId", item.invoiceId)
            obj.put("productId", item.productId)
            obj.put("productName", item.productName)
            obj.put("unit", item.unit)
            obj.put("quantity", item.quantity)
            obj.put("unitPrice", item.unitPrice)
            if (item.purchaseUnitCost != null) obj.put("purchaseUnitCost", item.purchaseUnitCost)
            if (item.sourceInvoiceItemId != null) obj.put("sourceInvoiceItemId", item.sourceInvoiceItemId)
            if (item.recognizedCost != null) obj.put("recognizedCost", item.recognizedCost)
            obj.put("recognizedCostKnown", item.recognizedCostKnown)
            obj.put("discount", item.discount)
            obj.put("totalPrice", item.totalPrice)
            itemsArray.put(obj)
        }
        root.put("invoice_items", itemsArray)

        // 7. Invoice Payments
        @Suppress("UNCHECKED_CAST")
        val payments = data["payments"] as? List<InvoicePayment> ?: emptyList()
        val paymentsArray = JSONArray()
        for (pay in payments) {
            val obj = JSONObject()
            obj.put("id", pay.id)
            obj.put("invoiceId", pay.invoiceId)
            obj.put("invoiceNumber", pay.invoiceNumber)
            obj.put("method", pay.method)
            obj.put("amount", pay.amount)
            if (pay.bankAccountId != null) obj.put("bankAccountId", pay.bankAccountId)
            obj.put("bankAccountTitle", pay.bankAccountTitle)
            if (pay.chequeId != null) obj.put("chequeId", pay.chequeId)
            obj.put("trackingNumber", pay.trackingNumber)
            obj.put("notes", pay.notes)
            paymentsArray.put(obj)
        }
        root.put("payments", paymentsArray)

        // 8. Stock Movements
        @Suppress("UNCHECKED_CAST")
        val stockMovements = data["stock_movements"] as? List<StockMovement> ?: emptyList()
        val movementsArray = JSONArray()
        for (sm in stockMovements) {
            val obj = JSONObject()
            obj.put("id", sm.id)
            obj.put("productId", sm.productId)
            obj.put("productName", sm.productName)
            obj.put("type", sm.type)
            obj.put("quantity", sm.quantity)
            obj.put("previousStock", sm.previousStock)
            obj.put("newStock", sm.newStock)
            obj.put("unitPrice", sm.unitPrice)
            obj.put("referenceInvoiceNumber", sm.referenceInvoiceNumber)
            obj.put("reason", sm.reason)
            obj.put("timestamp", sm.timestamp)
            obj.put("dateShamsi", sm.dateShamsi)
            movementsArray.put(obj)
        }
        root.put("stock_movements", movementsArray)

        // 9. Financial Transactions
        @Suppress("UNCHECKED_CAST")
        val transactions = data["transactions"] as? List<FinancialTransaction> ?: emptyList()
        val transactionsArray = JSONArray()
        for (tx in transactions) {
            val obj = JSONObject()
            obj.put("id", tx.id)
            obj.put("type", tx.type)
            obj.put("amount", tx.amount)
            if (tx.customerId != null) obj.put("customerId", tx.customerId)
            obj.put("customerName", tx.customerName)
            if (tx.bankAccountId != null) obj.put("bankAccountId", tx.bankAccountId)
            obj.put("bankAccountName", tx.bankAccountName)
            obj.put("category", tx.category)
            obj.put("paymentMethod", tx.paymentMethod)
            obj.put("referenceInvoiceNumber", tx.referenceInvoiceNumber)
            obj.put("trackingNumber", tx.trackingNumber)
            obj.put("description", tx.description)
            obj.put("timestamp", tx.timestamp)
            obj.put("dateShamsi", tx.dateShamsi)
            if (tx.invoicePaymentId != null) obj.put("invoicePaymentId", tx.invoicePaymentId)
            if (tx.toBankAccountId != null) obj.put("toBankAccountId", tx.toBankAccountId)
            if (tx.returnedChequeCaseEventId != null) obj.put("returnedChequeCaseEventId", tx.returnedChequeCaseEventId)
            transactionsArray.put(obj)
        }
        root.put("transactions", transactionsArray)

        // 10. Cheques
        @Suppress("UNCHECKED_CAST")
        val cheques = data["cheques"] as? List<Cheque> ?: emptyList()
        val chequesArray = JSONArray()
        for (ch in cheques) {
            val obj = JSONObject()
            obj.put("id", ch.id)
            obj.put("chequeNumber", ch.chequeNumber)
            obj.put("amount", ch.amount)
            obj.put("bankName", ch.bankName)
            obj.put("branchName", ch.branchName)
            obj.put("drawerName", ch.drawerName)
            obj.put("issueDateShamsi", ch.issueDateShamsi)
            obj.put("dueDateShamsi", ch.dueDateShamsi)
            obj.put("status", ch.status)
            obj.put("type", ch.type)
            if (ch.chequeBookId != null) obj.put("chequeBookId", ch.chequeBookId)
            if (ch.customerId != null) obj.put("customerId", ch.customerId)
            obj.put("customerName", ch.customerName)
            obj.put("invoiceNumber", ch.invoiceNumber)
            if (ch.invoiceId != null) obj.put("invoiceId", ch.invoiceId)
            if (ch.depositedBankAccountId != null) obj.put("depositedBankAccountId", ch.depositedBankAccountId)
            obj.put("clearedDateShamsi", ch.clearedDateShamsi)
            obj.put("notes", ch.notes)
            obj.put("timestamp", ch.timestamp)
            obj.put("dateShamsi", ch.dateShamsi)
            obj.put("transferredToName", ch.transferredToName)
            obj.put("transferredDateShamsi", ch.transferredDateShamsi)
            obj.put("transferNotes", ch.transferNotes)
            chequesArray.put(obj)
        }
        root.put("cheques", chequesArray)

        // 10a. Endorsement/transfer ledger. Older backups simply omit this array.
        @Suppress("UNCHECKED_CAST")
        val chequeTransfers = data["cheque_transfers"] as? List<ChequeTransferRecord> ?: emptyList()
        val chequeTransfersArray = JSONArray()
        chequeTransfers.forEach { transfer ->
            chequeTransfersArray.put(JSONObject().apply {
                put("id", transfer.id); put("chequeId", transfer.chequeId)
                transfer.sourceInvoiceId?.let { put("sourceInvoiceId", it) }
                transfer.sourceInvoicePaymentId?.let { put("sourceInvoicePaymentId", it) }
                put("destinationType", transfer.destinationType)
                transfer.destinationInvoiceId?.let { put("destinationInvoiceId", it) }
                transfer.destinationInvoicePaymentId?.let { put("destinationInvoicePaymentId", it) }
                transfer.destinationFinancialTransactionId?.let { put("destinationFinancialTransactionId", it) }
                put("recipientName", transfer.recipientName); put("amount", transfer.amount)
                put("transferredDateShamsi", transfer.transferredDateShamsi); put("notes", transfer.notes)
                put("status", transfer.status); put("returnedDateShamsi", transfer.returnedDateShamsi)
                transfer.reversalFinancialTransactionId?.let { put("reversalFinancialTransactionId", it) }
                put("createdAt", transfer.createdAt)
            })
        }
        root.put("cheque_transfers", chequeTransfersArray)

        // 10b. Returned-cheque case snapshots and append-only event facts.
        // Version 6 is emitted only with both required ledger arrays and mapped event links.
        @Suppress("UNCHECKED_CAST")
        val returnedChequeCases = data["returned_cheque_cases"] as? List<ReturnedChequeCase> ?: emptyList()
        val returnedChequeCasesArray = JSONArray()
        returnedChequeCases.forEach { chequeCase ->
            returnedChequeCasesArray.put(JSONObject().apply {
                put("id", chequeCase.id)
                put("originalChequeId", chequeCase.originalChequeId)
                put("customerId", chequeCase.customerId)
                put("originalChequeNumberSnapshot", chequeCase.originalChequeNumberSnapshot)
                put("drawerNameSnapshot", chequeCase.drawerNameSnapshot)
                put("faceAmount", chequeCase.faceAmount)
                put("currency", chequeCase.currency)
                put("openedAt", chequeCase.openedAt)
                put("openedDateShamsi", chequeCase.openedDateShamsi)
                put("state", chequeCase.state)
                put("updatedAt", chequeCase.updatedAt)
            })
        }
        root.put("returned_cheque_cases", returnedChequeCasesArray)

        @Suppress("UNCHECKED_CAST")
        val returnedChequeEvents = data["returned_cheque_case_events"] as? List<ReturnedChequeCaseEvent> ?: emptyList()
        val returnedChequeEventsArray = JSONArray()
        returnedChequeEvents.forEach { event ->
            returnedChequeEventsArray.put(JSONObject().apply {
                put("id", event.id)
                put("caseId", event.caseId)
                put("eventType", event.eventType)
                event.amount?.let { put("amount", it) }
                put("effectiveAt", event.effectiveAt)
                put("effectiveDateShamsi", event.effectiveDateShamsi)
                put("createdAt", event.createdAt)
                put("idempotencyKey", event.idempotencyKey)
                event.originalChequeId?.let { put("originalChequeId", it) }
                event.replacementChequeId?.let { put("replacementChequeId", it) }
                event.sourceTransferRecordId?.let { put("sourceTransferRecordId", it) }
                event.reversesEventId?.let { put("reversesEventId", it) }
                put("actor", event.actor)
                put("source", event.source)
                put("note", event.note)
            })
        }
        root.put("returned_cheque_case_events", returnedChequeEventsArray)

        // 11. Cheque Books
        @Suppress("UNCHECKED_CAST")
        val chequeBooks = data["cheque_books"] as? List<ChequeBook> ?: emptyList()
        val chequeBooksArray = JSONArray()
        for (cb in chequeBooks) {
            val obj = JSONObject()
            obj.put("id", cb.id)
            if (cb.bankAccountId != null) obj.put("bankAccountId", cb.bankAccountId)
            obj.put("bankTitle", cb.bankTitle)
            obj.put("seriesNumber", cb.seriesNumber)
            obj.put("startNumber", cb.startNumber)
            obj.put("endNumber", cb.endNumber)
            obj.put("totalLeaves", cb.totalLeaves)
            obj.put("usedLeaves", cb.usedLeaves)
            obj.put("issueDateShamsi", cb.issueDateShamsi)
            obj.put("notes", cb.notes)
            obj.put("isActive", cb.isActive)
            obj.put("voidedLeafNumbers", cb.voidedLeafNumbers)
            chequeBooksArray.put(obj)
        }
        root.put("cheque_books", chequeBooksArray)

        // 12. Notes (دفتر یادداشت)
        @Suppress("UNCHECKED_CAST")
        val notes = data["notes"] as? List<Note> ?: emptyList()
        val notesArray = JSONArray()
        for (n in notes) {
            val obj = JSONObject()
            obj.put("id", n.id)
            obj.put("title", n.title)
            obj.put("content", n.content)
            obj.put("dateShamsi", n.dateShamsi)
            obj.put("dueDateShamsi", n.dueDateShamsi)
            obj.put("timestamp", n.timestamp)
            obj.put("isDone", n.isDone)
            obj.put("priority", n.priority)
            obj.put("isPinned", n.isPinned)
            obj.put("isPrivateReminder", n.isPrivateReminder)
            notesArray.put(obj)
        }
        root.put("notes", notesArray)

        // 13. Loans and manually scheduled installments
        @Suppress("UNCHECKED_CAST")
        val loans = data["loans"] as? List<Loan> ?: emptyList()
        val loansArray = JSONArray()
        loans.forEach { loan ->
            loansArray.put(JSONObject().apply {
                put("id", loan.id); put("loanName", loan.loanName); put("bankName", loan.bankName)
                put("totalAmount", loan.totalAmount); put("notes", loan.notes)
                put("createdAt", loan.createdAt); put("createdDateShamsi", loan.createdDateShamsi)
            })
        }
        root.put("loans", loansArray)
        @Suppress("UNCHECKED_CAST")
        val installments = data["loan_installments"] as? List<LoanInstallment> ?: emptyList()
        val installmentsArray = JSONArray()
        installments.forEach { item ->
            installmentsArray.put(JSONObject().apply {
                put("id", item.id); put("loanId", item.loanId); put("dueDateShamsi", item.dueDateShamsi)
                put("amount", item.amount); put("isPaid", item.isPaid); put("paidAt", item.paidAt)
                put("notes", item.notes)
            })
        }
        root.put("loan_installments", installmentsArray)

        @Suppress("UNCHECKED_CAST")
        val logs = data["audit_logs"] as? List<AuditLog> ?: emptyList()
        val logsArray = JSONArray()
        logs.forEach { log ->
            logsArray.put(JSONObject().apply {
                put("id", log.id); put("action", log.action); put("entityType", log.entityType)
                if (log.entityId == null) put("entityId", JSONObject.NULL) else put("entityId", log.entityId)
                put("description", log.description); put("timestamp", log.timestamp); put("dateShamsi", log.dateShamsi)
            })
        }
        root.put("audit_logs", logsArray)


        // 14. Auditable inventory-cost ledger. The balance is exported as a
        // checkpoint, but restore verifies it by replaying the complete events.
        @Suppress("UNCHECKED_CAST")
        val costBalances = data["inventory_cost_balances"] as? List<InventoryCostBalance> ?: emptyList()
        val costBalancesArray = JSONArray()
        costBalances.forEach { balance ->
            costBalancesArray.put(JSONObject().apply {
                put("productId", balance.productId)
                put("quantity", balance.quantity)
                put("inventoryValue", balance.inventoryValue)
                put("averageUnitCost", balance.averageUnitCost)
                put("lastKnownUnitCost", balance.lastKnownUnitCost)
                put("hasKnownUnitCost", balance.hasKnownUnitCost)
                put("updatedAt", balance.updatedAt)
                put("knownQuantity", balance.knownQuantity)
                put("unknownQuantity", balance.unknownQuantity)
                put("shortageQuantity", balance.shortageQuantity)
                put("knownInventoryValue", balance.knownInventoryValue)
                put("shortageProvisionalValue", balance.shortageProvisionalValue)
            })
        }
        root.put("inventory_cost_balances", costBalancesArray)

        @Suppress("UNCHECKED_CAST")
        val costMovements = data["inventory_cost_movements"] as? List<InventoryCostMovement> ?: emptyList()
        val costMovementsArray = JSONArray()
        costMovements.forEach { movement ->
            costMovementsArray.put(JSONObject().apply {
                put("productId", movement.productId)
                put("sourceKey", movement.sourceKey)
                put("sourceType", movement.sourceType)
                put("sourceId", movement.sourceId)
                put("sourceLineId", movement.sourceLineId)
                put("occurredAt", movement.occurredAt)
                put("sequence", movement.sequence)
                put("quantityDelta", movement.quantityDelta)
                put("unitCost", movement.unitCost)
                movement.totalCost?.let { put("totalCost", it) }
                put("recognizedCost", movement.recognizedCost)
                put("costVariance", movement.costVariance)
                put("unitCostKnown", movement.unitCostKnown)
                put("recognizedCostKnown", movement.recognizedCostKnown)
                put("costVarianceKnown", movement.costVarianceKnown)
                put("resultingQuantity", movement.resultingQuantity)
                put("resultingInventoryValue", movement.resultingInventoryValue)
                put("averageUnitCost", movement.averageUnitCost)
                put("lastKnownUnitCost", movement.lastKnownUnitCost)
                put("resultingKnownQuantity", movement.resultingKnownQuantity)
                put("resultingUnknownQuantity", movement.resultingUnknownQuantity)
                put("resultingShortageQuantity", movement.resultingShortageQuantity)
                put("resultingKnownInventoryValue", movement.resultingKnownInventoryValue)
                put("resultingShortageProvisionalValue", movement.resultingShortageProvisionalValue)
                put("resultingHasKnownUnitCost", movement.resultingHasKnownUnitCost)
            })
        }
        root.put("inventory_cost_movements", costMovementsArray)

        return root.toString(2)
    }

    fun exportBackupFile(context: Context, jsonContent: String): File {
        val backupDir = File(context.cacheDir, "backups")
        if (!backupDir.exists()) backupDir.mkdirs()
        val fileName = "BusinessManagerBackup_${System.currentTimeMillis()}.json"
        val file = File(backupDir, fileName)
        FileOutputStream(file).use { out ->
            out.write(jsonContent.toByteArray(Charsets.UTF_8))
        }
        return file
    }

    fun shareBackupFile(context: Context, backupFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            backupFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "پشتیبان اطلاعات نرم‌افزار مدیر کسب‌وکار من")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "ذخیره یا ارسال فایل پشتیبان"))
    }

    /**
     * Customer IDs are device-local. Map only uniquely identifiable parties and
     * rewrite every live customer reference as one atomic restore operation.
     */
    private fun remapBankAccountIdsForRestore(root: JSONObject, currentData: Map<String, Any>) {
        val incomingAccounts = root.optJSONArray("accounts") ?: return
        @Suppress("UNCHECKED_CAST")
        val existingAccounts = currentData["accounts"] as? List<BankAccount> ?: emptyList()
        if (existingAccounts.isEmpty()) return

        fun norm(value: String): String = PersianDateHelper.toEnglishDigits(value.trim())
            .replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)

        val idMap = linkedMapOf<Long, Long>()
        val mappedTargets = mutableMapOf<Long, Long>()
        for (index in 0 until incomingAccounts.length()) {
            val incoming = incomingAccounts.optJSONObject(index) ?: continue
            val incomingId = incoming.optLong("id", 0L)
            if (incomingId <= 0L) continue
            val accountNumber = norm(incoming.optString("accountNumber"))
            val cardNumber = norm(incoming.optString("cardNumber"))
            val title = norm(incoming.optString("title"))
            val type = norm(incoming.optString("type"))
            val bankName = norm(incoming.optString("bankName"))

            // Prefer stable bank identifiers. Only use the descriptive fallback when
            // both account and card numbers are absent on the incoming record.
            val candidates = when {
                accountNumber.isNotEmpty() ->
                    existingAccounts.filter { norm(it.accountNumber) == accountNumber }
                cardNumber.isNotEmpty() ->
                    existingAccounts.filter { norm(it.cardNumber) == cardNumber }
                title.isNotEmpty() && type.isNotEmpty() ->
                    existingAccounts.filter {
                        norm(it.title) == title && norm(it.type) == type &&
                            norm(it.bankName) == bankName
                    }
                else -> emptyList()
            }
            require(candidates.size <= 1) {
                "بازیابی متوقف شد: هویت حساب بانکی در دستگاه مقصد یکتا نیست؛ برای جلوگیری از اتصال اشتباه گردش مالی، بازیابی انجام نشد."
            }
            val match = candidates.singleOrNull() ?: continue
            require(type.isEmpty() || norm(match.type) == type) {
                "بازیابی متوقف شد: نوع حساب بانکی با حساب هم‌هویت در دستگاه مقصد متفاوت است."
            }
            require(bankName.isEmpty() || norm(match.bankName).isEmpty() || norm(match.bankName) == bankName) {
                "بازیابی متوقف شد: نام بانک حساب هم‌هویت با اطلاعات دستگاه مقصد تعارض دارد."
            }
            require(accountNumber.isEmpty() || norm(match.accountNumber).isEmpty() || norm(match.accountNumber) == accountNumber) {
                "بازیابی متوقف شد: شماره حساب با رکورد هم‌هویت در دستگاه مقصد تعارض دارد."
            }
            require(cardNumber.isEmpty() || norm(match.cardNumber).isEmpty() || norm(match.cardNumber) == cardNumber) {
                "بازیابی متوقف شد: شماره کارت با رکورد هم‌هویت در دستگاه مقصد تعارض دارد."
            }
            val previousOwner = mappedTargets.put(match.id, incomingId)
            require(previousOwner == null || previousOwner == incomingId) {
                "بازیابی متوقف شد: چند حساب فایل پشتیبان به یک حساب بانکی مقصد نگاشت می‌شوند."
            }
            if (incomingId != match.id) {
                idMap[incomingId] = match.id
                // Keep the destination account and its ledger-controlled balance authoritative.
                incoming.put("id", match.id)
                incoming.put("title", match.title)
                incoming.put("type", match.type)
                incoming.put("accountNumber", match.accountNumber)
                incoming.put("cardNumber", match.cardNumber)
                incoming.put("bankName", match.bankName)
            }
        }
        if (idMap.isEmpty()) return

        val references = listOf(
            "invoices" to listOf("bankAccountId"),
            "payments" to listOf("bankAccountId"),
            "transactions" to listOf("bankAccountId", "toBankAccountId"),
            "cheques" to listOf("depositedBankAccountId"),
            "cheque_books" to listOf("bankAccountId")
        )
        references.forEach { (arrayKey, fields) ->
            val array = root.optJSONArray(arrayKey) ?: return@forEach
            for (index in 0 until array.length()) {
                val record = array.optJSONObject(index) ?: continue
                fields.forEach fieldLoop@ { field ->
                    if (!record.has(field) || record.isNull(field)) return@fieldLoop
                    val targetId = idMap[record.optLong(field, 0L)] ?: return@fieldLoop
                    record.put(field, targetId)
                }
            }
        }
    }

    private fun remapChequeBookAndChequeIdsForRestore(root: JSONObject, currentData: Map<String, Any>) {
        fun norm(value: String): String = PersianDateHelper.toEnglishDigits(value.trim())
            .replace(Regex("\\s+"), " ").uppercase(java.util.Locale.ROOT)

        @Suppress("UNCHECKED_CAST")
        val existingBooks = currentData["cheque_books"] as? List<ChequeBook> ?: emptyList()
        val bookIdMap = linkedMapOf<Long, Long>()
        val mappedBookTargets = mutableMapOf<Long, Long>()
        root.optJSONArray("cheque_books")?.let { incomingBooks ->
            for (index in 0 until incomingBooks.length()) {
                val incoming = incomingBooks.optJSONObject(index) ?: continue
                val incomingId = incoming.optLong("id", 0L)
                if (incomingId <= 0L) continue
                val series = norm(incoming.optString("seriesNumber"))
                if (series.isEmpty()) continue
                val accountId = if (incoming.has("bankAccountId") && !incoming.isNull("bankAccountId")) {
                    incoming.optLong("bankAccountId", 0L).takeIf { it > 0L }
                } else null
                val candidates = existingBooks.filter {
                    norm(it.seriesNumber) == series && it.bankAccountId == accountId
                }
                require(candidates.size <= 1) {
                    "بازیابی متوقف شد: هویت دسته‌چک در دستگاه مقصد یکتا نیست."
                }
                val match = candidates.singleOrNull() ?: continue
                val bankTitleMatches =
                    norm(match.bankTitle) == norm(incoming.optString("bankTitle", match.bankTitle))
                val startNumberMatches =
                    match.startNumber == incoming.optLong("startNumber", match.startNumber)
                val endNumberMatches =
                    match.endNumber == incoming.optLong("endNumber", match.endNumber)
                val totalLeavesMatch =
                    match.totalLeaves == incoming.optInt("totalLeaves", match.totalLeaves)
                require(bankTitleMatches && startNumberMatches && endNumberMatches && totalLeavesMatch) {
                    "بازیابی متوقف شد: مشخصات پایه دسته‌چک هم‌سری با اطلاعات دستگاه مقصد تعارض دارد " +
                        "(bankTitle=$bankTitleMatches, startNumber=$startNumberMatches, " +
                        "endNumber=$endNumberMatches, totalLeaves=$totalLeavesMatch)."
                }
                val previousOwner = mappedBookTargets.put(match.id, incomingId)
                require(previousOwner == null || previousOwner == incomingId) {
                    "بازیابی متوقف شد: چند دسته‌چک فایل پشتیبان به یک دسته‌چک مقصد نگاشت می‌شوند."
                }
                if (incomingId != match.id) {
                    bookIdMap[incomingId] = match.id
                    incoming.put("id", match.id)
                }
            }
        }

        // Cheques refer to cheque books, and invoice payments refer to cheques.
        // Remap the parent book IDs before matching cheque identities.
        if (bookIdMap.isNotEmpty()) {
            root.optJSONArray("cheques")?.let { array ->
                for (index in 0 until array.length()) {
                    val cheque = array.optJSONObject(index) ?: continue
                    if (!cheque.has("chequeBookId") || cheque.isNull("chequeBookId")) continue
                    val mapped = bookIdMap[cheque.optLong("chequeBookId", 0L)] ?: continue
                    cheque.put("chequeBookId", mapped)
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        val existingCheques = currentData["cheques"] as? List<Cheque> ?: emptyList()
        val chequeIdMap = linkedMapOf<Long, Long>()
        val mappedChequeTargets = mutableMapOf<Long, Long>()
        root.optJSONArray("cheques")?.let { incomingCheques ->
            for (index in 0 until incomingCheques.length()) {
                val incoming = incomingCheques.optJSONObject(index) ?: continue
                val incomingId = incoming.optLong("id", 0L)
                if (incomingId <= 0L) continue
                val number = norm(incoming.optString("chequeNumber"))
                val bankName = norm(incoming.optString("bankName"))
                if (number.isEmpty()) continue
                val candidates = existingCheques.filter {
                    norm(it.chequeNumber) == number && norm(it.bankName) == bankName
                }
                require(candidates.size <= 1) {
                    "بازیابی متوقف شد: شماره و بانک چک در دستگاه مقصد به بیش از یک سابقه اشاره می‌کند."
                }
                val match = candidates.singleOrNull() ?: continue

                fun incomingNullableId(key: String, current: Long?): Long? {
                    if (!incoming.has(key)) return current
                    if (incoming.isNull(key)) return null
                    return incoming.optLong(key, 0L).takeIf { it > 0L }
                }
                val incomingCustomerId = incomingNullableId("customerId", match.customerId)
                val incomingAccountId = incomingNullableId("depositedBankAccountId", match.depositedBankAccountId)
                val incomingBookId = incomingNullableId("chequeBookId", match.chequeBookId)
                val incomingInvoiceNumber = incoming.optString("invoiceNumber", match.invoiceNumber)
                val incomingInvoiceId = incomingNullableId("invoiceId", match.invoiceId)
                require(
                    match.amount == incoming.optLong("amount", match.amount) &&
                        match.type == incoming.optString("type", match.type) &&
                        match.issueDateShamsi == incoming.optString("issueDateShamsi", match.issueDateShamsi) &&
                        match.dueDateShamsi == incoming.optString("dueDateShamsi", match.dueDateShamsi) &&
                        match.customerId == incomingCustomerId &&
                        match.depositedBankAccountId == incomingAccountId &&
                        match.chequeBookId == incomingBookId &&
                        match.invoiceNumber == incomingInvoiceNumber &&
                        (match.invoiceId == incomingInvoiceId ||
                            (match.invoiceNumber.isNotBlank() && match.invoiceNumber == incomingInvoiceNumber))
                ) {
                    "بازیابی متوقف شد: شماره چک با سابقه‌ای دارای مالک، حساب یا مشخصات متفاوت در دستگاه مقصد تعارض دارد."
                }
                val previousOwner = mappedChequeTargets.put(match.id, incomingId)
                require(previousOwner == null || previousOwner == incomingId) {
                    "بازیابی متوقف شد: چند چک فایل پشتیبان به یک چک مقصد نگاشت می‌شوند."
                }
                if (incomingId != match.id) {
                    chequeIdMap[incomingId] = match.id
                    // Preserve the destination's status and lifecycle history by making
                    // append-only restore recognize this as the already-existing cheque.
                    incoming.put("id", match.id)
                }
            }
        }

        if (chequeIdMap.isNotEmpty()) {
            // Every persisted reference to a cheque must follow the same identity map.
            // Transfer history is append-only too; leaving its source cheque ID untouched
            // would make a valid cross-device backup fail validation (or risk a stale link).
            root.optJSONArray("payments")?.let { payments ->
                for (index in 0 until payments.length()) {
                    val payment = payments.optJSONObject(index) ?: continue
                    if (!payment.has("chequeId") || payment.isNull("chequeId")) continue
                    val mapped = chequeIdMap[payment.optLong("chequeId", 0L)] ?: continue
                    payment.put("chequeId", mapped)
                }
            }
            root.optJSONArray("cheque_transfers")?.let { transfers ->
                for (index in 0 until transfers.length()) {
                    val transfer = transfers.optJSONObject(index) ?: continue
                    if (!transfer.has("chequeId") || transfer.isNull("chequeId")) continue
                    val mapped = chequeIdMap[transfer.optLong("chequeId", 0L)] ?: continue
                    transfer.put("chequeId", mapped)
                }
            }
            // Returned-cheque lifecycle rows must follow the exact same cheque map.
            // These are structured foreign keys, never inferred from cheque numbers
            // or descriptions during restore.
            root.optJSONArray("returned_cheque_cases")?.let { cases ->
                for (index in 0 until cases.length()) {
                    val case = cases.optJSONObject(index) ?: continue
                    val sourceId = case.optLong("originalChequeId", 0L)
                    chequeIdMap[sourceId]?.let { case.put("originalChequeId", it) }
                }
            }
            root.optJSONArray("returned_cheque_case_events")?.let { events ->
                for (index in 0 until events.length()) {
                    val event = events.optJSONObject(index) ?: continue
                    listOf("originalChequeId", "replacementChequeId").forEach { field ->
                        if (!event.has(field) || event.isNull(field)) return@forEach
                        val sourceId = event.optLong(field, 0L)
                        chequeIdMap[sourceId]?.let { event.put(field, it) }
                    }
                }
            }
        }
    }

    private fun remapCustomerIdsForRestore(root: JSONObject, currentData: Map<String, Any>) {
        val incomingCustomers = root.optJSONArray("customers") ?: return
        @Suppress("UNCHECKED_CAST")
        val existingCustomers = currentData["customers"] as? List<Customer> ?: emptyList()
        if (existingCustomers.isEmpty()) return
        fun norm(value: String): String = PersianDateHelper.toEnglishDigits(value.trim())
            .replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)
        fun normCode(value: String): String =
            PersianDateHelper.toEnglishDigits(value.trim()).uppercase(java.util.Locale.ROOT)
        val idMap = linkedMapOf<Long, Long>()
        val mappedTargets = mutableMapOf<Long, Long>()
        for (index in 0 until incomingCustomers.length()) {
            val incoming = incomingCustomers.optJSONObject(index) ?: continue
            val incomingId = incoming.optLong("id", 0L)
            if (incomingId <= 0L) continue
            val code = normCode(incoming.optString("code"))
            val phone = norm(incoming.optString("phone"))
            val name = norm(incoming.optString("name"))
            val incomingType = if (incoming.has("type")) incoming.optString("type") else null
            val createdAt = incoming.optLong("createdAt", 0L)
            // Contact details and account codes are editable. Prefer the preserved
            // creation timestamp; legacy backups without it retain conservative matching.
            val timestampCandidates = if (createdAt > 0L) {
                existingCustomers.filter { it.createdAt == createdAt }
            } else emptyList()
            val candidates = when {
                timestampCandidates.isNotEmpty() -> timestampCandidates
                code.isNotEmpty() -> existingCustomers.filter { normCode(it.code) == code }
                phone.isNotEmpty() && name.isNotEmpty() -> existingCustomers.filter {
                    norm(it.phone) == phone && norm(it.name) == name &&
                        (incomingType == null || it.type == incomingType)
                }
                else -> emptyList()
            }
            require(candidates.size <= 1) {
                "بازیابی متوقف شد: هویت طرف‌حساب در دستگاه مقصد یکتا نیست؛ بازیابی انجام نشد."
            }
            val match = candidates.singleOrNull() ?: continue
            require(incomingType == null || match.type == incomingType) {
                "بازیابی متوقف شد: نوع طرف‌حساب با رکورد هم‌هویت در دستگاه مقصد متفاوت است."
            }
            require(timestampCandidates.isNotEmpty() ||
                phone.isEmpty() || norm(match.phone).isEmpty() || norm(match.phone) == phone) {
                "بازیابی متوقف شد: شماره تماس طرف‌حساب با رکورد هم‌هویت در دستگاه مقصد تعارض دارد."
            }
            if (timestampCandidates.isNotEmpty() && code.isNotEmpty()) {
                require(existingCustomers.none { it.id != match.id && normCode(it.code) == code }) {
                    "بازیابی متوقف شد: کد حساب طرف‌حساب به شخص دیگری در دستگاه مقصد تعلق دارد."
                }
            }
            val previousOwner = mappedTargets.put(match.id, incomingId)
            require(previousOwner == null || previousOwner == incomingId) {
                "بازیابی متوقف شد: چند طرف‌حساب فایل پشتیبان به یک طرف‌حساب مقصد نگاشت می‌شوند."
            }
            if (incomingId != match.id) idMap[incomingId] = match.id
            // Keep the destination's current editable identity fields authoritative
            // for same-device and cross-device backups; never import its balance.
            incoming.put("id", match.id)
            incoming.put("name", match.name)
            incoming.put("phone", match.phone)
            incoming.put("code", match.code)
            incoming.put("type", match.type)
            incoming.put("createdAt", match.createdAt)
        }
        if (idMap.isEmpty()) return
        // Returned-cheque case headers carry the customer FK; remap it with the
        // same customer identity map used by invoices and cheque records.
        listOf("invoices", "transactions", "cheques", "returned_cheque_cases").forEach { key ->
            val array = root.optJSONArray(key) ?: return@forEach
            for (index in 0 until array.length()) {
                val record = array.optJSONObject(index) ?: continue
                if (!record.has("customerId") || record.isNull("customerId")) continue
                val targetId = idMap[record.optLong("customerId", 0L)] ?: continue
                record.put("customerId", targetId)
            }
        }
        // Audit entries identify parties through a typed generic entityId rather
        // than customerId. Keep those historical links aligned with the remapped party.
        root.optJSONArray("audit_logs")?.let { array ->
            for (index in 0 until array.length()) {
                val record = array.optJSONObject(index) ?: continue
                if (record.optString("entityType") != "طرف حساب" ||
                    !record.has("entityId") || record.isNull("entityId")) continue
                val targetId = idMap[record.optLong("entityId", 0L)] ?: continue
                record.put("entityId", targetId)
            }
        }
    }

    /**
     * A backup is merged into the current database. Room's REPLACE strategy can
     * delete an existing row when a primary-key collision occurs. Refuse obvious
     * cross-record ID collisions before any restore writes are made.
     */
    private fun remapLoanIdsForRestore(root: JSONObject, currentData: Map<String, Any>) {
        val incomingLoans = root.optJSONArray("loans") ?: return
        @Suppress("UNCHECKED_CAST")
        val existingLoans = currentData["loans"] as? List<Loan> ?: emptyList()
        if (existingLoans.isEmpty()) return

        fun norm(value: String): String = PersianDateHelper.toEnglishDigits(value.trim())
            .replace(Regex("\\s+"), " ").lowercase(java.util.Locale.ROOT)

        val mappedIds = linkedMapOf<Long, Long>()
        val mappedTargets = mutableMapOf<Long, Long>()
        for (index in 0 until incomingLoans.length()) {
            val incoming = incomingLoans.optJSONObject(index) ?: continue
            val incomingId = incoming.optLong("id", 0L)
            val createdAt = incoming.optLong("createdAt", 0L)
            if (incomingId <= 0L || createdAt <= 0L) continue

            // Loan name, bank, principal and notes are editable fields, so they cannot
            // participate in cross-device identity matching. createdAt is preserved by
            // edits and is the strongest immutable key available in this legacy schema.
            // If more than one local loan shares that timestamp/date, fail closed below
            // rather than attaching installments to an arbitrary loan.
            val createdDate = norm(incoming.optString("createdDateShamsi"))
            val candidates = existingLoans.filter {
                it.createdAt == createdAt &&
                    (createdDate.isEmpty() || norm(it.createdDateShamsi) == createdDate)
            }
            require(candidates.size <= 1) {
                "بازیابی متوقف شد: هویت وام در دستگاه مقصد یکتا نیست؛ برای جلوگیری از اتصال اقساط به وام اشتباه، بازیابی انجام نشد."
            }
            val match = candidates.singleOrNull() ?: continue
            val previousOwner = mappedTargets.put(match.id, incomingId)
            require(previousOwner == null || previousOwner == incomingId) {
                "بازیابی متوقف شد: چند وام فایل پشتیبان به یک وام مقصد نگاشت می‌شوند."
            }
            if (incomingId != match.id) {
                mappedIds[incomingId] = match.id
                // The destination copy is authoritative for editable loan metadata.
                // Align the remapped backup row before identity-collision validation,
                // otherwise a legitimate older backup is rejected as a conflicting
                // record after its ID has been mapped to the existing local loan.
                incoming.put("id", match.id)
                incoming.put("loanName", match.loanName)
                incoming.put("bankName", match.bankName)
                incoming.put("totalAmount", match.totalAmount)
                incoming.put("notes", match.notes)
                incoming.put("createdAt", match.createdAt)
                incoming.put("createdDateShamsi", match.createdDateShamsi)
            }
        }

        if (mappedIds.isEmpty()) return
        root.optJSONArray("loan_installments")?.let { installments ->
            for (index in 0 until installments.length()) {
                val installment = installments.optJSONObject(index) ?: continue
                val mapped = mappedIds[installment.optLong("loanId", 0L)] ?: continue
                installment.put("loanId", mapped)
            }
        }
    }

    /**
     * Validate the versioned JSON envelope before opening a database transaction.
     * Legacy v1-v5 backups remain valid without returned-cheque ledger arrays.
     * Version 6 is fail-closed because silently dropping these append-only facts
     * would corrupt the returned-cheque audit trail.
     */
    private fun validateBackupStructureForVersion(root: JSONObject) {
        fun readVersion(key: String): Int? {
            if (!root.has(key)) return null
            val raw = root.get(key)
            require(raw is Number) { "شماره نسخهٔ فایل پشتیبان معتبر نیست." }
            val value = raw.toString().toIntOrNull()
                ?: throw IllegalArgumentException("شماره نسخهٔ فایل پشتیبان باید عدد صحیح باشد.")
            require(value >= 1) { "شماره نسخهٔ فایل پشتیبان معتبر نیست." }
            return value
        }

        val version = readVersion("version")
        val schemaVersion = readVersion("schemaVersion")
        require(version == null || schemaVersion == null || version == schemaVersion) {
            "نسخه و نسخهٔ ساختار فایل پشتیبان با هم سازگار نیستند."
        }
        val effectiveVersion = version ?: schemaVersion ?: 1
        require(effectiveVersion <= 6) { "نسخهٔ فایل پشتیبان از این برنامه جدیدتر است." }

        fun requiredArray(key: String): JSONArray {
            require(root.has(key) && !root.isNull(key)) {
                "بخش ضروری «$key» در نسخهٔ ۶ وجود ندارد."
            }
            return root.optJSONArray(key)
                ?: throw IllegalArgumentException("ساختار بخش «$key» معتبر نیست.")
        }

        fun objectRows(array: JSONArray, key: String): List<JSONObject> =
            (0 until array.length()).map { index ->
                array.optJSONObject(index)
                    ?: throw IllegalArgumentException("رکورد شمارهٔ ${index + 1} در بخش «$key» معتبر نیست.")
            }

        fun requiredLong(obj: JSONObject, key: String, positive: Boolean = false): Long {
            require(obj.has(key) && !obj.isNull(key)) { "فیلد ضروری «$key» وجود ندارد." }
            val raw = obj.get(key)
            require(raw is Number) { "نوع فیلد «$key» معتبر نیست." }
            val value = raw.toString().toLongOrNull()
                ?: throw IllegalArgumentException("فیلد «$key» باید عدد صحیح باشد.")
            require(!positive || value > 0L) { "مقدار فیلد «$key» باید مثبت باشد." }
            return value
        }

        fun requiredText(obj: JSONObject, key: String, nonBlank: Boolean = false): String {
            require(obj.has(key) && !obj.isNull(key)) { "فیلد ضروری «$key» وجود ندارد." }
            val raw = obj.get(key)
            require(raw is String) { "نوع فیلد «$key» معتبر نیست." }
            require(!nonBlank || raw.isNotBlank()) { "فیلد «$key» نمی‌تواند خالی باشد." }
            return raw
        }

        fun optionalPositiveLong(obj: JSONObject, key: String) {
            if (obj.has(key) && !obj.isNull(key)) requiredLong(obj, key, positive = true)
        }

        if (effectiveVersion < 6) {
            listOf("returned_cheque_cases", "returned_cheque_case_events").forEach { key ->
                if (root.has(key) && !root.isNull(key)) {
                    val array = root.optJSONArray(key)
                        ?: throw IllegalArgumentException("ساختار بخش «$key» در فایل پشتیبان معتبر نیست.")
                    objectRows(array, key)
                }
            }
            return
        }

        val cases = objectRows(requiredArray("returned_cheque_cases"), "returned_cheque_cases")
        val events = objectRows(requiredArray("returned_cheque_case_events"), "returned_cheque_case_events")
        val transactions = objectRows(requiredArray("transactions"), "transactions")

        val caseIds = HashSet<Long>()
        val caseChequeIds = HashMap<Long, Long>()
        val originalChequeIds = HashSet<Long>()
        for (caseRow in cases) {
            val id = requiredLong(caseRow, "id", positive = true)
            require(caseIds.add(id)) { "شناسهٔ پروندهٔ چک برگشتی تکراری است." }
            val originalChequeId = requiredLong(caseRow, "originalChequeId", positive = true)
            require(originalChequeIds.add(originalChequeId)) { "برای یک چک بیش از یک پروندهٔ برگشتی ثبت شده است." }
            requiredLong(caseRow, "customerId", positive = true)
            requiredText(caseRow, "originalChequeNumberSnapshot")
            requiredText(caseRow, "drawerNameSnapshot")
            requiredLong(caseRow, "faceAmount", positive = true)
            requiredText(caseRow, "currency", nonBlank = true)
            requiredLong(caseRow, "openedAt")
            requiredText(caseRow, "openedDateShamsi", nonBlank = true)
            val state = requiredText(caseRow, "state", nonBlank = true)
            require(state in setOf(
                ReturnedChequeCaseState.OPEN_UNRESOLVED,
                ReturnedChequeCaseState.PARTIALLY_SETTLED,
                ReturnedChequeCaseState.AWAITING_EXCESS_DISPOSITION,
                ReturnedChequeCaseState.FINANCIALLY_SETTLED_INSTRUMENT_PENDING,
                ReturnedChequeCaseState.CLOSED
            )) { "وضعیت پروندهٔ چک برگشتی ناشناخته است." }
            requiredLong(caseRow, "updatedAt")
            caseChequeIds[id] = originalChequeId
        }

        val eventIds = HashSet<Long>()
        val idempotencyKeys = HashSet<String>()
        val replacementChequeIds = HashSet<Long>()
        val reversedEventIds = HashSet<Long>()
        val eventCaseIds = HashMap<Long, Long>()
        val allowedEventTypes = setOf(
            ReturnedChequeCaseEventType.RETURNED_BY_ENDORSER_TO_BUSINESS,
            ReturnedChequeCaseEventType.CUSTOMER_RECEIPT,
            ReturnedChequeCaseEventType.SUPPLIER_SETTLEMENT,
            ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_RECEIVED,
            ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_CLEARED,
            ReturnedChequeCaseEventType.REPLACEMENT_CHEQUE_BANK_RETURNED,
            ReturnedChequeCaseEventType.ORIGINAL_CHEQUE_CLEARED,
            ReturnedChequeCaseEventType.ORIGINAL_CHEQUE_BANK_RETURNED,
            ReturnedChequeCaseEventType.EXCESS_CREDITED_TO_CUSTOMER,
            ReturnedChequeCaseEventType.EXCESS_REFUNDED_TO_CUSTOMER,
            ReturnedChequeCaseEventType.ORIGINAL_CHEQUE_RETURNED_TO_CUSTOMER
        )
        for (eventRow in events) {
            val id = requiredLong(eventRow, "id", positive = true)
            require(eventIds.add(id)) { "شناسهٔ رویداد چک برگشتی تکراری است." }
            val caseId = requiredLong(eventRow, "caseId", positive = true)
            eventCaseIds[id] = caseId
            val eventType = requiredText(eventRow, "eventType", nonBlank = true)
            require(eventType in allowedEventTypes) { "نوع رویداد چک برگشتی ناشناخته است." }
            if (eventRow.has("amount") && !eventRow.isNull("amount")) {
                requiredLong(eventRow, "amount", positive = true)
            }
            requiredLong(eventRow, "effectiveAt")
            requiredText(eventRow, "effectiveDateShamsi", nonBlank = true)
            requiredLong(eventRow, "createdAt")
            val idempotencyKey = requiredText(eventRow, "idempotencyKey", nonBlank = true)
            require(idempotencyKeys.add(idempotencyKey)) { "کلید یکتای یک رویداد چک برگشتی تکراری است." }
            optionalPositiveLong(eventRow, "originalChequeId")
            optionalPositiveLong(eventRow, "replacementChequeId")
            optionalPositiveLong(eventRow, "sourceTransferRecordId")
            optionalPositiveLong(eventRow, "reversesEventId")
            listOf("actor", "source", "note").forEach { field ->
                if (eventRow.has(field) && !eventRow.isNull(field)) requiredText(eventRow, field)
            }
            if (eventRow.has("replacementChequeId") && !eventRow.isNull("replacementChequeId")) {
                val replacementId = requiredLong(eventRow, "replacementChequeId", positive = true)
                require(replacementChequeIds.add(replacementId)) { "چک جایگزین به بیش از یک رویداد متصل شده است." }
            }
            if (eventRow.has("reversesEventId") && !eventRow.isNull("reversesEventId")) {
                val reversedId = requiredLong(eventRow, "reversesEventId", positive = true)
                require(reversedEventIds.add(reversedId)) { "یک رویداد بیش از یک بار معکوس شده است." }
            }
        }

        events.forEach { eventRow ->
            val caseId = requiredLong(eventRow, "caseId", positive = true)
            require(caseId in caseIds) { "رویداد چک برگشتی به پروندهٔ موجود در فایل پشتیبان متصل نیست." }
            if (eventRow.has("originalChequeId") && !eventRow.isNull("originalChequeId")) {
                require(requiredLong(eventRow, "originalChequeId", positive = true) == caseChequeIds[caseId]) {
                    "رویداد به چک اصلی پروندهٔ دیگری اشاره می‌کند."
                }
            }
            if (eventRow.has("reversesEventId") && !eventRow.isNull("reversesEventId")) {
                val reversedId = requiredLong(eventRow, "reversesEventId", positive = true)
                require(reversedId in eventIds && reversedId != requiredLong(eventRow, "id", positive = true)) {
                    "ارجاع رویداد معکوس‌شده معتبر نیست."
                }
                require(eventCaseIds[reversedId] == caseId) { "رویداد معکوس‌شده متعلق به پروندهٔ دیگری است." }
            }
        }

        val linkedEventIds = HashSet<Long>()
        transactions.forEach { transaction ->
            if (transaction.has("returnedChequeCaseEventId") && !transaction.isNull("returnedChequeCaseEventId")) {
                val eventId = requiredLong(transaction, "returnedChequeCaseEventId", positive = true)
                require(eventId in eventIds) { "تراکنش مالی به رویداد چک برگشتی موجود در فایل پشتیبان متصل نیست." }
                require(linkedEventIds.add(eventId)) {
                    "بیش از یک تراکنش مالی به یک رویداد چک برگشتی متصل شده است."
                }
            }
        }
    }

    private fun rejectIdentityConflicts(root: JSONObject, currentData: Map<String, Any>) {
        // REPLACE inserts can silently discard an earlier item when a malformed backup
        // repeats a primary key inside the same JSON array. Validate the incoming file
        // itself before checking collisions against the current database.
        val identityArrays = listOf(
            "accounts", "customers", "products", "invoices", "invoice_items", "payments",
            "stock_movements", "transactions", "cheques", "cheque_books", "notes",
            "loans", "loan_installments", "audit_logs",
            "returned_cheque_cases", "returned_cheque_case_events"
        )
        identityArrays.forEach { key ->
            val array = root.optJSONArray(key) ?: return@forEach
            val seenIds = HashSet<Long>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optLong("id", 0L)
                // Room auto-generates only zero IDs. Negative primary keys are not
                // generated IDs and must never be accepted as ordinary backup records.
                require(id >= 0L) {
                    "بازیابی متوقف شد: شناسهٔ منفی در بخش «$key» معتبر نیست. هیچ اطلاعاتی تغییر نکرد."
                }
                if (id > 0L) {
                    require(seenIds.add(id)) {
                        "بازیابی متوقف شد: در فایل پشتیبان شناسهٔ تکراری در بخش «$key» وجود دارد. هیچ اطلاعاتی تغییر نکرد."
                    }
                }
            }
        }

        // A product with ID zero is inserted with a newly generated local ID. Since
        // this restore path intentionally does not remap product references, reject
        // any backup where child rows point at that unstable ID rather than silently
        // leaving invoice, stock, or costing history attached to productId=0.
        val unstableProductIds = root.optJSONArray("products")?.let { array ->
            buildSet {
                for (index in 0 until array.length()) {
                    val product = array.optJSONObject(index) ?: continue
                    val productId = product.optLong("id", 0L)
                    if (productId <= 0L) add(productId)
                }
            }
        } ?: emptySet()
        if (unstableProductIds.isNotEmpty()) {
            listOf(
                "invoice_items", "stock_movements",
                "inventory_cost_balances", "inventory_cost_movements"
            ).forEach { key ->
                root.optJSONArray(key)?.let { array ->
                    for (index in 0 until array.length()) {
                        val row = array.optJSONObject(index) ?: continue
                        require(row.optLong("productId", 0L) !in unstableProductIds) {
                            "بازیابی متوقف شد: رکورد وابسته به کالایی با شناسهٔ نامعتبر اشاره می‌کند. برای جلوگیری از قطع ارتباط سوابق کالا، هیچ اطلاعاتی تغییر نکرد."
                        }
                    }
                }
            }
        }

        root.optJSONArray("invoices")?.let { array ->
            val seenNumbers = HashSet<String>()
            for (index in 0 until array.length()) {
                val invoice = array.optJSONObject(index) ?: continue
                val number = invoice.optString("invoiceNumber").trim()
                if (number.isNotEmpty()) {
                    require(seenNumbers.add(number)) {
                        "بازیابی متوقف شد: شمارهٔ یک فاکتور در خود فایل پشتیبان تکرار شده است. هیچ اطلاعاتی تغییر نکرد."
                    }
                }
            }
        }
        fun <T> check(
            key: String,
            existing: List<T>,
            existingId: (T) -> Long,
            incomingId: (JSONObject) -> Long,
            conflicts: (T, JSONObject) -> Boolean
        ) {
            if (!root.has(key)) return
            val array = root.optJSONArray(key) ?: return
            val byId = existing.associateBy(existingId)
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index) ?: continue
                val id = incomingId(incoming)
                if (id <= 0L) continue
                val current = byId[id] ?: continue
                require(!conflicts(current, incoming)) {
                    "بازیابی متوقف شد: شناسهٔ یکی از رکوردهای «$key» با اطلاعات متفاوتی در دستگاه وجود دارد. اطلاعات فعلی حفظ شد."
                }
            }
        }

        // Validate child-to-parent links before opening the restore transaction.
        // This turns malformed/incomplete backups into a clear refusal instead of a
        // late SQLite foreign-key failure after several tables have been processed.
        fun validateParentReferences(
            childKey: String,
            parentKey: String,
            foreignKey: String,
            existingParentIds: Set<Long>
        ) {
            if (!root.has(childKey)) return
            val children = root.optJSONArray(childKey)
                ?: throw IllegalArgumentException("بازیابی متوقف شد: ساختار بخش «$childKey» معتبر نیست.")
            val availableParentIds = existingParentIds.toMutableSet()
            val incomingParents = root.optJSONArray(parentKey)
            if (incomingParents != null) {
                for (index in 0 until incomingParents.length()) {
                    val parent = incomingParents.optJSONObject(index) ?: continue
                    val parentId = parent.optLong("id", 0L)
                    if (parentId > 0L) availableParentIds.add(parentId)
                }
            }
            for (index in 0 until children.length()) {
                val child = children.optJSONObject(index)
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: یک رکورد در بخش «$childKey» معتبر نیست.")
                val parentId = child.optLong(foreignKey, 0L)
                require(parentId > 0L && parentId in availableParentIds) {
                    "بازیابی متوقف شد: رکوردی در بخش «$childKey» به رکورد والد معتبری در «$parentKey» متصل نیست. هیچ اطلاعاتی تغییر نکرد."
                }
            }
        }

        @Suppress("UNCHECKED_CAST")
        validateParentReferences(
            childKey = "invoice_items",
            parentKey = "invoices",
            foreignKey = "invoiceId",
            existingParentIds = (currentData["invoices"] as? List<Invoice> ?: emptyList())
                .mapTo(HashSet()) { it.id }
        )
        @Suppress("UNCHECKED_CAST")
        validateParentReferences(
            childKey = "payments",
            parentKey = "invoices",
            foreignKey = "invoiceId",
            existingParentIds = (currentData["invoices"] as? List<Invoice> ?: emptyList())
                .mapTo(HashSet()) { it.id }
        )
        @Suppress("UNCHECKED_CAST")
        validateParentReferences(
            childKey = "loan_installments",
            parentKey = "loans",
            foreignKey = "loanId",
            existingParentIds = (currentData["loans"] as? List<Loan> ?: emptyList())
                .mapTo(HashSet()) { it.id }
        )

        // Cheque, cheque-book, payment and financial-transaction links are nullable
        // logical references, not Room foreign keys. Older releases allowed deleting
        // customers/accounts while retaining historical cheque/transaction snapshots.
        // Keep these IDs and their stored display names intact during restore rather
        // than rejecting otherwise valid legacy backups with dangling historical links.

        // invoicePaymentId is a historical trace and can intentionally point to an
        // earlier payment row after a finalized invoice edit preserves a cleared cheque.
        // Do not treat that legacy/audit reference as a live parent foreign key.

        @Suppress("UNCHECKED_CAST")
        check("accounts", currentData["accounts"] as? List<BankAccount> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.title != incoming.optString("title", old.title) ||
                old.type != incoming.optString("type", old.type) ||
                old.accountNumber != incoming.optString("accountNumber", old.accountNumber) ||
                old.cardNumber != incoming.optString("cardNumber", old.cardNumber) ||
                old.bankName != incoming.optString("bankName", old.bankName)
        }
        @Suppress("UNCHECKED_CAST")
        check("customers", currentData["customers"] as? List<Customer> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.name != incoming.optString("name", old.name) ||
                old.phone != incoming.optString("phone", old.phone) ||
                old.code != incoming.optString("code", old.code) ||
                // A party cannot silently change from customer to supplier (or vice versa).
                // Older backups without this field retain the current legacy identity.
                old.type != incoming.optString("type", old.type)
        }
        @Suppress("UNCHECKED_CAST")
        check("products", currentData["products"] as? List<Product> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.name != incoming.optString("name") ||
                old.code != incoming.optString("code") ||
                old.barcode != incoming.optString("barcode") ||
                // Unit and service-vs-stock classification are inventory invariants.
                // Legacy backups without these fields retain the destination values.
                old.unit != incoming.optString("unit", old.unit) ||
                old.isService != incoming.optBoolean("isService", old.isService)
        }

        // A product with a different primary key but an already-used business identifier
        // is not safe to import as a second product. Product-ID remapping is deliberately
        // not attempted here because invoice lines, stock movements and costing events
        // all carry product IDs and must be remapped as one atomic operation.
        @Suppress("UNCHECKED_CAST")
        val existingProducts = currentData["products"] as? List<Product> ?: emptyList()
        fun normalizedProductIdentity(value: String): String = value.trim().uppercase()
        val existingProductCodes = existingProducts
            .mapNotNull { product ->
                normalizedProductIdentity(product.code).takeIf { it.isNotEmpty() }?.let { it to product.id }
            }
            .groupBy({ it.first }, { it.second })
        val existingProductBarcodes = existingProducts
            .mapNotNull { product ->
                normalizedProductIdentity(product.barcode).takeIf { it.isNotEmpty() }?.let { it to product.id }
            }
            .groupBy({ it.first }, { it.second })
        root.optJSONArray("products")?.let { array ->
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index) ?: continue
                val incomingId = incoming.optLong("id", 0L)
                // A missing/non-positive ID cannot prove that a matching code or barcode
                // belongs to the same product. Refuse the ambiguous import rather than
                // creating a duplicate with a newly generated database ID.
                val code = normalizedProductIdentity(incoming.optString("code"))
                val barcode = normalizedProductIdentity(incoming.optString("barcode"))
                val conflictingCodeIds = existingProductCodes[code].orEmpty().filter { it != incomingId }
                val conflictingBarcodeIds = existingProductBarcodes[barcode].orEmpty().filter { it != incomingId }
                require(conflictingCodeIds.isEmpty() && conflictingBarcodeIds.isEmpty()) {
                    "بازیابی متوقف شد: کد یا بارکد یکی از کالاها در دستگاه مقصد با شناسهٔ دیگری ثبت شده است. برای جلوگیری از ایجاد کالای تکراری، بازیابی انجام نشد."
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        check("cheques", currentData["cheques"] as? List<Cheque> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            fun incomingNullableId(key: String, current: Long?): Long? {
                if (!incoming.has(key)) return current
                if (incoming.isNull(key)) return null
                return incoming.optLong(key, 0L).takeIf { it > 0L }
            }
            val incomingCustomerId = incomingNullableId("customerId", old.customerId)
            val incomingDepositedAccountId =
                incomingNullableId("depositedBankAccountId", old.depositedBankAccountId)
            val incomingChequeBookId = incomingNullableId("chequeBookId", old.chequeBookId)
            val incomingInvoiceNumber = incoming.optString("invoiceNumber", old.invoiceNumber)
            val incomingInvoiceId = incomingNullableId("invoiceId", old.invoiceId)
            old.chequeNumber != incoming.optString("chequeNumber", old.chequeNumber) ||
                old.amount != incoming.optLong("amount", old.amount) ||
                old.type != incoming.optString("type", old.type) ||
                old.issueDateShamsi != incoming.optString("issueDateShamsi", old.issueDateShamsi) ||
                old.dueDateShamsi != incoming.optString("dueDateShamsi", old.dueDateShamsi) ||
                old.customerId != incomingCustomerId ||
                old.depositedBankAccountId != incomingDepositedAccountId ||
                old.chequeBookId != incomingChequeBookId ||
                old.invoiceNumber != incomingInvoiceNumber ||
                (old.invoiceId != incomingInvoiceId &&
                    !(old.invoiceNumber.isNotBlank() && old.invoiceNumber == incomingInvoiceNumber))
        }
        @Suppress("UNCHECKED_CAST")
        check("cheque_books", currentData["cheque_books"] as? List<ChequeBook> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val incomingBankAccountId = if (!incoming.has("bankAccountId")) {
                old.bankAccountId
            } else if (incoming.isNull("bankAccountId")) {
                null
            } else {
                incoming.optLong("bankAccountId", 0L).takeIf { it > 0L }
            }
            old.seriesNumber != incoming.optString("seriesNumber") ||
                old.bankTitle != incoming.optString("bankTitle") ||
                old.bankAccountId != incomingBankAccountId ||
                old.startNumber != incoming.optLong("startNumber", old.startNumber) ||
                old.endNumber != incoming.optLong("endNumber", old.endNumber) ||
                old.totalLeaves != incoming.optInt("totalLeaves", old.totalLeaves)
        }

        // A series identifies one cheque book within a bank account. Validate the
        // merged backup before writes because restore inserts books directly and
        // must not bypass the same uniqueness rule as normal book creation.
        fun normalizedChequeBookSeries(value: String): String =
            PersianDateHelper.toEnglishDigits(value.trim()).uppercase(java.util.Locale.ROOT)
        val existingChequeBooks = currentData["cheque_books"] as? List<ChequeBook> ?: emptyList()
        val incomingChequeBookSeries = HashSet<Pair<Long?, String>>()
        root.optJSONArray("cheque_books")?.let { array ->
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index) ?: continue
                val incomingId = incoming.optLong("id", 0L)
                val incomingBankAccountId = if (
                    incoming.has("bankAccountId") && !incoming.isNull("bankAccountId")
                ) incoming.optLong("bankAccountId", 0L).takeIf { it > 0L } else null
                val series = normalizedChequeBookSeries(incoming.optString("seriesNumber"))
                require(series.isNotEmpty()) {
                    "بازیابی متوقف شد: شناسه سری یکی از دسته‌چک‌ها خالی است. هیچ اطلاعاتی تغییر نکرد."
                }
                require(incomingChequeBookSeries.add(incomingBankAccountId to series)) {
                    "بازیابی متوقف شد: یک شناسه سری دسته‌چک برای یک حساب بانکی در فایل پشتیبان تکرار شده است. هیچ اطلاعاتی تغییر نکرد."
                }
                val conflictsWithExisting = existingChequeBooks.any { existing ->
                    existing.id != incomingId &&
                        existing.bankAccountId == incomingBankAccountId &&
                        normalizedChequeBookSeries(existing.seriesNumber) == series
                }
                require(!conflictsWithExisting) {
                    "بازیابی متوقف شد: شناسه سری دسته‌چک در دستگاه مقصد برای همین حساب بانکی به دسته‌چک دیگری تعلق دارد. هیچ اطلاعاتی تغییر نکرد."
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        check("loans", currentData["loans"] as? List<Loan> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.loanName != incoming.optString("loanName") ||
                old.bankName != incoming.optString("bankName") ||
                old.totalAmount != incoming.optLong("totalAmount", 0L)
        }

        @Suppress("UNCHECKED_CAST")
        val existingInvoices = currentData["invoices"] as? List<Invoice> ?: emptyList()
        val existingInvoicesById = existingInvoices.associateBy { it.id }
        val existingInvoiceIdsByNumber = existingInvoices.associate { it.invoiceNumber to it.id }
        root.optJSONArray("invoices")?.let { array ->
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index) ?: continue
                val incomingId = incoming.optLong("id", 0L)
                val incomingNumber = incoming.optString("invoiceNumber")
                val sameId = existingInvoicesById[incomingId]
                require(sameId == null || sameId.invoiceNumber == incomingNumber) {
                    "بازیابی متوقف شد: شناسهٔ فاکتور با شماره فاکتور دیگری در دستگاه تداخل دارد. اطلاعات فعلی حفظ شد."
                }
                // A matching invoice number may have a different local ID on another device,
                // but it must still identify the same invoice kind. Otherwise a purchase
                // could be incorrectly treated as an existing sales invoice (or vice versa).
                val sameNumberId = existingInvoiceIdsByNumber[incomingNumber]
                val sameNumberInvoice = sameNumberId?.let(existingInvoicesById::get)
                val incomingType = incoming.optString("type")
                require(sameNumberInvoice == null || incomingType.isBlank() ||
                    sameNumberInvoice.type == incomingType) {
                    "بازیابی متوقف شد: شمارهٔ فاکتور در دستگاه برای نوع دیگری از فاکتور استفاده شده است. اطلاعات فعلی حفظ شد."
                }
                // upsertInvoicesDirect maps a valid cross-device source ID to the existing
                // local invoice. An incoming ID already owned by another invoice is rejected above.
            }
        }
        val existingInvoiceNumbers = existingInvoices.associate { it.id to it.invoiceNumber }
        val incomingInvoiceNumbers = mutableMapOf<Long, String>()
        root.optJSONArray("invoices")?.let { array ->
            for (index in 0 until array.length()) {
                val invoice = array.optJSONObject(index) ?: continue
                incomingInvoiceNumbers[invoice.optLong("id", 0L)] = invoice.optString("invoiceNumber")
            }
        }
        @Suppress("UNCHECKED_CAST")
        check("invoice_items", currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val oldNumber = existingInvoiceNumbers[old.invoiceId]
            val newNumber = incomingInvoiceNumbers[incoming.optLong("invoiceId", 0L)]
            val incomingPurchaseCost = if (!incoming.has("purchaseUnitCost")) {
                old.purchaseUnitCost
            } else if (incoming.isNull("purchaseUnitCost")) {
                null
            } else {
                incoming.optLong("purchaseUnitCost", 0L)
            }
            val incomingRecognizedCost = if (!incoming.has("recognizedCost")) {
                old.recognizedCost
            } else if (incoming.isNull("recognizedCost")) {
                null
            } else {
                incoming.optLong("recognizedCost", 0L)
            }
            val incomingRecognizedCostKnown =
                incoming.optBoolean("recognizedCostKnown", old.recognizedCostKnown)
            (oldNumber != null && newNumber != null && oldNumber != newNumber) ||
                old.productId != incoming.optLong("productId", old.productId) ||
                old.productName != incoming.optString("productName", old.productName) ||
                old.unit != incoming.optString("unit", old.unit) ||
                old.quantity != incoming.optDouble("quantity", old.quantity) ||
                old.unitPrice != incoming.optLong("unitPrice", old.unitPrice) ||
                old.purchaseUnitCost != incomingPurchaseCost ||
                old.recognizedCost != incomingRecognizedCost ||
                old.recognizedCostKnown != incomingRecognizedCostKnown ||
                old.discount != incoming.optLong("discount", old.discount) ||
                old.totalPrice != incoming.optLong("totalPrice", old.totalPrice)
        }
        @Suppress("UNCHECKED_CAST")
        check("payments", currentData["payments"] as? List<InvoicePayment> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val oldNumber = existingInvoiceNumbers[old.invoiceId]
            val newNumber = incomingInvoiceNumbers[incoming.optLong("invoiceId", 0L)]
            val incomingChequeId = if (!incoming.has("chequeId")) {
                old.chequeId
            } else if (incoming.isNull("chequeId")) {
                null
            } else {
                incoming.optLong("chequeId", 0L).takeIf { it > 0L }
            }
            val incomingBankAccountId = if (!incoming.has("bankAccountId")) {
                old.bankAccountId
            } else if (incoming.isNull("bankAccountId")) {
                null
            } else {
                incoming.optLong("bankAccountId", 0L).takeIf { it > 0L }
            }
            (oldNumber != null && newNumber != null && oldNumber != newNumber) ||
                (incoming.has("amount") && old.amount != incoming.optLong("amount", old.amount)) ||
                (incoming.has("method") && old.method != incoming.optString("method", old.method)) ||
                (incoming.has("trackingNumber") && old.trackingNumber != incoming.optString("trackingNumber", old.trackingNumber)) ||
                (incoming.has("chequeId") && old.chequeId != incomingChequeId) ||
                (incoming.has("bankAccountId") && old.bankAccountId != incomingBankAccountId) ||
                (incoming.optString("invoiceNumber").isNotBlank() &&
                    old.invoiceNumber.isNotBlank() &&
                    old.invoiceNumber != incoming.optString("invoiceNumber"))
        }
        @Suppress("UNCHECKED_CAST")
        check("transactions", currentData["transactions"] as? List<FinancialTransaction> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val incomingPaymentId = if (!incoming.has("invoicePaymentId")) {
                old.invoicePaymentId
            } else if (incoming.isNull("invoicePaymentId")) {
                null
            } else {
                incoming.optLong("invoicePaymentId", 0L).takeIf { it > 0L }
            }
            val incomingCustomerId = if (!incoming.has("customerId")) {
                old.customerId
            } else if (incoming.isNull("customerId")) {
                null
            } else {
                incoming.optLong("customerId", 0L).takeIf { it > 0L }
            }
            val incomingBankAccountId = if (!incoming.has("bankAccountId")) {
                old.bankAccountId
            } else if (incoming.isNull("bankAccountId")) {
                null
            } else {
                incoming.optLong("bankAccountId", 0L).takeIf { it > 0L }
            }
            val incomingToAccountId = if (!incoming.has("toBankAccountId")) {
                old.toBankAccountId
            } else if (incoming.isNull("toBankAccountId")) {
                null
            } else {
                incoming.optLong("toBankAccountId", 0L).takeIf { it > 0L }
            }
            old.type != incoming.optString("type", old.type) ||
                old.amount != incoming.optLong("amount", old.amount) ||
                old.customerId != incomingCustomerId ||
                old.customerName != incoming.optString("customerName", old.customerName) ||
                old.bankAccountId != incomingBankAccountId ||
                old.bankAccountName != incoming.optString("bankAccountName", old.bankAccountName) ||
                old.referenceInvoiceNumber != incoming.optString("referenceInvoiceNumber", old.referenceInvoiceNumber) ||
                old.paymentMethod != incoming.optString("paymentMethod", old.paymentMethod) ||
                old.trackingNumber != incoming.optString("trackingNumber", old.trackingNumber) ||
                old.invoicePaymentId != incomingPaymentId ||
                old.toBankAccountId != incomingToAccountId ||
                old.category != incoming.optString("category", old.category) ||
                old.description != incoming.optString("description", old.description) ||
                (incoming.has("timestamp") && old.timestamp != incoming.optLong("timestamp", old.timestamp)) ||
                (incoming.has("dateShamsi") && old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi))
        }
        @Suppress("UNCHECKED_CAST")
        check("stock_movements", currentData["stock_movements"] as? List<StockMovement> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            // Stock-movement IDs are also referenced by manual-stock costing events.
            // Treat a reused ID with different movement details as a hard conflict;
            // otherwise append-only restore could skip the movement but still import
            // its costing event, leaving the audit trail detached.
            old.productId != incoming.optLong("productId", old.productId) ||
                (incoming.has("productName") && old.productName != incoming.optString("productName", old.productName)) ||
                (incoming.has("type") && old.type != incoming.optString("type", old.type)) ||
                (incoming.has("quantity") && old.quantity != incoming.optDouble("quantity", old.quantity)) ||
                (incoming.has("previousStock") && old.previousStock != incoming.optDouble("previousStock", old.previousStock)) ||
                (incoming.has("newStock") && old.newStock != incoming.optDouble("newStock", old.newStock)) ||
                (incoming.has("unitPrice") && old.unitPrice != incoming.optLong("unitPrice", old.unitPrice)) ||
                (incoming.has("referenceInvoiceNumber") && old.referenceInvoiceNumber != incoming.optString("referenceInvoiceNumber", old.referenceInvoiceNumber)) ||
                (incoming.has("reason") && old.reason != incoming.optString("reason", old.reason)) ||
                (incoming.has("timestamp") && old.timestamp != incoming.optLong("timestamp", old.timestamp)) ||
                (incoming.has("dateShamsi") && old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi))
        }
        // Note timestamps are assigned at creation and preserved by the edit flow.
        // A reused primary key with a different timestamp is therefore an ID collision;
        // without this check append-only restore would silently skip the incoming note.
        @Suppress("UNCHECKED_CAST")
        check("notes", currentData["notes"] as? List<Note> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            incoming.has("timestamp") && old.timestamp != incoming.optLong("timestamp", old.timestamp)
        }
        @Suppress("UNCHECKED_CAST")
        check("loan_installments", currentData["loan_installments"] as? List<LoanInstallment> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.loanId != incoming.optLong("loanId", 0L) ||
                old.dueDateShamsi != incoming.optString("dueDateShamsi") ||
                old.amount != incoming.optLong("amount", 0L)
        }
        @Suppress("UNCHECKED_CAST")
        check("audit_logs", currentData["audit_logs"] as? List<AuditLog> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val incomingEntityId = if (!incoming.has("entityId")) {
                old.entityId
            } else if (incoming.isNull("entityId")) {
                null
            } else {
                incoming.optLong("entityId")
            }
            old.action != incoming.optString("action", old.action) ||
                old.entityType != incoming.optString("entityType", old.entityType) ||
                old.entityId != incomingEntityId ||
                old.description != incoming.optString("description", old.description) ||
                old.timestamp != incoming.optLong("timestamp", old.timestamp) ||
                old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi)
        }
    }

    suspend fun restoreBackupFromJson(jsonString: String, repository: BusinessRepository): Boolean {
        return try {
            val root = JSONObject(jsonString)
            validateBackupStructureForVersion(root)

            // Keep the preflight snapshot, identity-conflict checks, and every restore
            // write in one transaction so concurrent changes cannot invalidate the
            // assumptions used to decide which records are safe to append.
            repository.runInTransaction {
                val currentData = repository.getAllDataForBackup()
                remapCustomerIdsForRestore(root, currentData)
                remapBankAccountIdsForRestore(root, currentData)
                remapChequeBookAndChequeIdsForRestore(root, currentData)
                remapLoanIdsForRestore(root, currentData)
                rejectIdentityConflicts(root, currentData)

                // Restore is append-only for existing records: an older backup must never
                // replace current balances, stock, cheque status, invoice settlements or history.
                fun <T> onlyNewRecords(items: List<T>, existing: List<T>, idOf: (T) -> Long): List<T> {
                    val existingIds = existing.mapTo(HashSet(), idOf)
                    return items.filter { idOf(it) <= 0L || idOf(it) !in existingIds }
                }

                // Step 1: Settings (Preserve device security settings from current device)
                if (root.has("settings")) {
                    val sObj = root.getJSONObject("settings")
                    val current = repository.getSettingsDirect()
                    val restored = current.copy(
                        businessName = sObj.optString("businessName", current.businessName),
                        ownerName = sObj.optString("ownerName", current.ownerName),
                        phoneNumber = sObj.optString("phoneNumber", current.phoneNumber),
                        mobileNumber = sObj.optString("mobileNumber", current.mobileNumber),
                        address = sObj.optString("address", current.address),
                        nationalId = sObj.optString("nationalId", current.nationalId),
                        taxPercent = sObj.optDouble("taxPercent", current.taxPercent),
                        currency = sObj.optString("currency", current.currency),
                        preventNegativeStock = sObj.optBoolean("preventNegativeStock", current.preventNegativeStock),
                        invoiceFooterNote = sObj.optString("invoiceFooterNote", current.invoiceFooterNote)
                        // Local device security (pinCode, passwordHash, isBiometricEnabled, etc.) is preserved!
                    )
                    repository.updateSettings(restored)
                }

                // Step 2: Bank Accounts & Cash Drawers (Must precede transactions & invoices)
                if (root.has("accounts")) {
                    val accArray = root.getJSONArray("accounts")
                    val accountsList = mutableListOf<BankAccount>()
                    for (i in 0 until accArray.length()) {
                        val obj = accArray.getJSONObject(i)
                        val accId = obj.optLong("id", 0L)
                        accountsList.add(
                            BankAccount(
                                id = accId,
                                title = obj.optString("title"),
                                type = obj.optString("type", "بانک"),
                                accountNumber = obj.optString("accountNumber"),
                                cardNumber = obj.optString("cardNumber"),
                                bankName = obj.optString("bankName"),
                                currentBalance = obj.optLong("currentBalance", 0L),
                                isActive = obj.optBoolean("isActive", true)
                            )
                        )
                    }
                    if (accountsList.isNotEmpty()) {
                        repository.insertAccountsDirect(onlyNewRecords(accountsList, currentData["accounts"] as? List<BankAccount> ?: emptyList()) { it.id })
                    }
                }

                // Step 3: Customers (Must precede invoices, transactions & cheques)
                if (root.has("customers")) {
                    val cArray = root.getJSONArray("customers")
                    val customersList = mutableListOf<Customer>()
                    for (i in 0 until cArray.length()) {
                        val obj = cArray.getJSONObject(i)
                        val custId = obj.optLong("id", 0L)
                        customersList.add(
                            Customer(
                                id = custId,
                                code = obj.optString("code"),
                                name = obj.optString("name"),
                                phone = obj.optString("phone"),
                                altPhone = obj.optString("altPhone"),
                                address = obj.optString("address"),
                                type = obj.optString("type", "مشتری"),
                                creditLimit = obj.optLong("creditLimit", 0L),
                                currentBalance = obj.optLong("currentBalance", 0L),
                                notes = obj.optString("notes"),
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                            )
                        )
                    }
                    if (customersList.isNotEmpty()) {
                        repository.insertCustomersDirect(onlyNewRecords(customersList, currentData["customers"] as? List<Customer> ?: emptyList()) { it.id })
                    }
                }

                // Step 4: Products (Must precede invoice_items & stock_movements)
                if (root.has("products")) {
                    val pArray = root.getJSONArray("products")
                    val productsList = mutableListOf<Product>()
                    for (i in 0 until pArray.length()) {
                        val obj = pArray.getJSONObject(i)
                        val prodId = obj.optLong("id", 0L)
                        productsList.add(
                            Product(
                                id = prodId,
                                code = obj.optString("code"),
                                barcode = obj.optString("barcode"),
                                name = obj.optString("name"),
                                category = obj.optString("category", "عمومی"),
                                unit = obj.optString("unit", "عدد"),
                                purchasePrice = obj.optLong("purchasePrice", 0L),
                                salePrice = obj.optLong("salePrice", 0L),
                                currentStock = obj.optDouble("currentStock", 0.0),
                                minStockAlert = obj.optDouble("minStockAlert", 5.0),
                                isService = obj.optBoolean("isService", false),
                                description = obj.optString("description")
                            )
                        )
                    }
                    if (productsList.isNotEmpty()) {
                        repository.insertProductsDirect(onlyNewRecords(productsList, currentData["products"] as? List<Product> ?: emptyList()) { it.id })
                    }
                }

                val hasInvoiceItems = root.has("invoice_items")
                val hasPayments = root.has("payments")
                var invoiceIdMap: Map<Long, Long> = emptyMap()

                // Step 5: Invoices (CRITICAL: Must be inserted before invoice_items and invoice_payments)
                if (root.has("invoices")) {
                    val invArray = root.getJSONArray("invoices")
                    val invoicesList = mutableListOf<Invoice>()
                    for (i in 0 until invArray.length()) {
                        val obj = invArray.getJSONObject(i)
                        val invId = obj.optLong("id", 0L)
                        invoicesList.add(
                            Invoice(
                                id = invId,
                                invoiceNumber = obj.optString("invoiceNumber"),
                                type = obj.optString("type", "فروش"),
                                customerId = obj.optLong("customerId", 0L),
                                customerName = obj.optString("customerName"),
                                dateShamsi = obj.optString("dateShamsi"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                dueDateShamsi = obj.optString("dueDateShamsi"),
                                subtotal = obj.optLong("subtotal", 0L),
                                discountAmount = obj.optLong("discountAmount", 0L),
                                taxAmount = obj.optLong("taxAmount", 0L),
                                taxPercent = obj.optDouble("taxPercent", 0.0),
                                purchaseTaxRecoverable = if (obj.has("purchaseTaxRecoverable") && !obj.isNull("purchaseTaxRecoverable")) obj.optBoolean("purchaseTaxRecoverable") else null,
                                finalTotal = obj.optLong("finalTotal", 0L),
                                paidAmount = obj.optLong("paidAmount", 0L),
                                remainingBalance = obj.optLong("remainingBalance", 0L),
                                paymentMethod = obj.optString("paymentMethod", "نقدی"),
                                bankAccountId = if (obj.has("bankAccountId") && !obj.isNull("bankAccountId") && obj.getLong("bankAccountId") > 0) obj.getLong("bankAccountId") else null,
                                status = obj.optString("status", "قطعی"),
                                notes = obj.optString("notes"),
                                sourceInvoiceId = if (obj.has("sourceInvoiceId") && !obj.isNull("sourceInvoiceId")) {
                                    obj.optLong("sourceInvoiceId", 0L).takeIf { it > 0L }?.let { invoiceIdMap[it] ?: it }
                                } else null
                            )
                        )
                    }
                    if (invoicesList.isNotEmpty()) {
                        // Use upsertInvoicesDirect with financial protection for legacy backups lacking items or payments
                        invoiceIdMap = repository.upsertInvoicesDirect(
                            invoices = invoicesList,
                            hasItemsInBackup = hasInvoiceItems,
                            hasPaymentsInBackup = hasPayments
                        )
                    }
                }

                // Step 6: Invoice Items (Foreign Key -> invoices.id)
                // Existing invoices are append-only during restore: never import their old line items or payments.
                // This also covers legacy backups whose child rows have id=0.
                @Suppress("UNCHECKED_CAST")
                val existingInvoiceIds = (currentData["invoices"] as? List<Invoice> ?: emptyList())
                    .mapTo(HashSet()) { it.id }
                val sourceInvoiceItemIdMap = mutableMapOf<Long, Long>()
                if (hasInvoiceItems) {
                    val incomingItems = root.getJSONArray("invoice_items")
                    val referencedSourceItemIds = buildSet<Long> {
                        for (index in 0 until incomingItems.length()) {
                            val incomingItem = incomingItems.optJSONObject(index) ?: continue
                            val sourceItemId = incomingItem.optLong("sourceInvoiceItemId", 0L)
                            if (sourceItemId > 0L) add(sourceItemId)
                        }
                    }
                    val localItems = currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()
                    for (index in 0 until incomingItems.length()) {
                        val sourceItem = incomingItems.optJSONObject(index) ?: continue
                        val sourceItemId = sourceItem.optLong("id", 0L)
                        if (sourceItemId <= 0L) continue
                        val rawInvoiceId = sourceItem.optLong("invoiceId", 0L)
                        val mappedInvoiceId = invoiceIdMap[rawInvoiceId] ?: rawInvoiceId
                        if (mappedInvoiceId !in existingInvoiceIds) continue
                        val candidates = localItems.filter { local ->
                            local.invoiceId == mappedInvoiceId &&
                                local.productId == sourceItem.optLong("productId", local.productId) &&
                                local.productName == sourceItem.optString("productName", local.productName) &&
                                local.unit == sourceItem.optString("unit", local.unit) &&
                                local.quantity == sourceItem.optDouble("quantity", local.quantity) &&
                                local.unitPrice == sourceItem.optLong("unitPrice", local.unitPrice) &&
                                (!sourceItem.has("purchaseUnitCost") ||
                                    local.purchaseUnitCost == if (sourceItem.isNull("purchaseUnitCost")) null
                                    else sourceItem.optLong("purchaseUnitCost", 0L)) &&
                                (!sourceItem.has("recognizedCost") ||
                                    local.recognizedCost == if (sourceItem.isNull("recognizedCost")) null
                                    else sourceItem.optLong("recognizedCost", 0L)) &&
                                (!sourceItem.has("recognizedCostKnown") ||
                                    local.recognizedCostKnown == sourceItem.optBoolean("recognizedCostKnown")) &&
                                local.discount == sourceItem.optLong("discount", local.discount) &&
                                local.totalPrice == sourceItem.optLong("totalPrice", local.totalPrice)
                        }
                        if (candidates.size == 1) {
                            sourceInvoiceItemIdMap[sourceItemId] = candidates.single().id
                        } else if (sourceItemId in referencedSourceItemIds) {
                            throw IllegalArgumentException(
                                "بازیابی متوقف شد: ردیف فاکتور اصلی برای اتصال برگشت به‌صورت یکتا پیدا نشد."
                            )
                        }
                    }
                }
                // If invoice_items key is absent in JSON, current database items are safely preserved.
                if (hasInvoiceItems) {
                    val itemArray = root.getJSONArray("invoice_items")
                    val itemsList = mutableListOf<InvoiceItem>()
                    for (i in 0 until itemArray.length()) {
                        val obj = itemArray.getJSONObject(i)
                        val itemId = obj.optLong("id", 0L)
                        val rawInvoiceId = obj.optLong("invoiceId", 0L)
                        val mappedInvoiceId = invoiceIdMap[rawInvoiceId] ?: rawInvoiceId
                        itemsList.add(
                            InvoiceItem(
                                id = itemId,
                                invoiceId = mappedInvoiceId,
                                productId = obj.optLong("productId", 0L),
                                productName = obj.optString("productName"),
                                unit = obj.optString("unit", "عدد"),
                                quantity = obj.optDouble("quantity", 1.0),
                                unitPrice = obj.optLong("unitPrice", 0L),
                                purchaseUnitCost = if (obj.has("purchaseUnitCost") && !obj.isNull("purchaseUnitCost")) {
                                    obj.optLong("purchaseUnitCost", 0L)
                                } else null,
                                sourceInvoiceItemId = if (obj.has("sourceInvoiceItemId") && !obj.isNull("sourceInvoiceItemId")) {
                                    obj.optLong("sourceInvoiceItemId", 0L).takeIf { it > 0L }
                                        ?.let { sourceInvoiceItemIdMap[it] ?: it }
                                } else null,
                                recognizedCost = if (obj.has("recognizedCost") && !obj.isNull("recognizedCost")) {
                                    obj.optLong("recognizedCost", 0L)
                                } else null,
                                recognizedCostKnown = obj.optBoolean("recognizedCostKnown", false),
                                discount = obj.optLong("discount", 0L),
                                totalPrice = obj.optLong("totalPrice", 0L)
                            )
                        )
                    }
                    if (itemsList.isNotEmpty()) {
                        val itemsForNewInvoices = itemsList.filter { it.invoiceId !in existingInvoiceIds }
                        val localItemIds = (currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList())
                            .mapTo(HashSet()) { it.id }
                        require(itemsForNewInvoices.none { it.id > 0L && it.id in localItemIds }) {
                            "بازیابی متوقف شد: شناسه یکی از ردیف‌های فاکتور با ردیف دیگری در دستگاه مقصد تداخل دارد."
                        }
                        repository.insertInvoiceItemsDirect(
                            onlyNewRecords(itemsForNewInvoices, currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()) { it.id }
                        )
                    }
                }

                // Step 7: Invoice Payments (Foreign Key -> invoices.id)
                // Resolve only payment IDs actually referenced by financial or cheque ledgers.
                // Existing invoices are append-only: match their payment by a conservative composite identity.
                // New invoice payments receive fresh local IDs so a cross-device PK collision cannot replace a local row.
                val transactionReferencedPaymentIds = buildSet<Long> {
                    root.optJSONArray("transactions")?.let { array ->
                        for (index in 0 until array.length()) {
                            val row = array.optJSONObject(index) ?: continue
                            row.optLong("invoicePaymentId", 0L).takeIf { it > 0L }?.let(::add)
                        }
                    }
                }
                val transferReferencedPaymentIds = buildSet<Long> {
                    root.optJSONArray("cheque_transfers")?.let { array ->
                        for (index in 0 until array.length()) {
                            val row = array.optJSONObject(index) ?: continue
                            row.optLong("sourceInvoicePaymentId", 0L).takeIf { it > 0L }?.let(::add)
                            row.optLong("destinationInvoicePaymentId", 0L).takeIf { it > 0L }?.let(::add)
                        }
                    }
                }
                val referencedPaymentIds = transactionReferencedPaymentIds + transferReferencedPaymentIds
                val paymentIdMap = linkedMapOf<Long, Long>()
                val paymentIdsForExistingInvoices = linkedSetOf<Long>()
                if (hasPayments) {
                    val payArray = root.getJSONArray("payments")
                    val incomingPayments = mutableListOf<Pair<Long, InvoicePayment>>()
                    val referencedIncomingIds = HashSet<Long>()
                    for (i in 0 until payArray.length()) {
                        val obj = payArray.getJSONObject(i)
                        val sourcePaymentId = obj.optLong("id", 0L)
                        val rawInvoiceId = obj.optLong("invoiceId", 0L)
                        val mappedInvoiceId = invoiceIdMap[rawInvoiceId] ?: rawInvoiceId
                        val payment = InvoicePayment(
                            id = sourcePaymentId,
                            invoiceId = mappedInvoiceId,
                            invoiceNumber = obj.optString("invoiceNumber"),
                            method = obj.optString("method", PaymentMethod.CASH),
                            amount = obj.optLong("amount", 0L),
                            bankAccountId = if (obj.has("bankAccountId") && !obj.isNull("bankAccountId") && obj.getLong("bankAccountId") > 0) obj.getLong("bankAccountId") else null,
                            bankAccountTitle = obj.optString("bankAccountTitle"),
                            chequeId = if (obj.has("chequeId") && !obj.isNull("chequeId") && obj.getLong("chequeId") > 0) obj.getLong("chequeId") else null,
                            trackingNumber = obj.optString("trackingNumber"),
                            notes = obj.optString("notes")
                        )
                        if (sourcePaymentId > 0L && sourcePaymentId in referencedPaymentIds) {
                            require(referencedIncomingIds.add(sourcePaymentId)) {
                                "شناسه پرداخت ارجاع‌شده در فایل پشتیبان تکراری است؛ بازیابی متوقف شد."
                            }
                        }
                        incomingPayments.add(sourcePaymentId to payment)
                    }
                    require(referencedPaymentIds.all { refId -> incomingPayments.any { it.first == refId } }) {
                        "یکی از تراکنش‌ها یا گردش چک به پرداختی اشاره می‌کند که در فایل پشتیبان وجود ندارد؛ بازیابی برای جلوگیری از اتصال اشتباه متوقف شد."
                    }

                    @Suppress("UNCHECKED_CAST")
                    val localPayments = currentData["payments"] as? List<InvoicePayment> ?: emptyList()
                    val paymentsToInsert = mutableListOf<InvoicePayment>()
                    val incomingIdsToInsert = mutableListOf<Long>()
                    val matchedLocalPaymentIds = HashSet<Long>()
                    for ((sourcePaymentId, incoming) in incomingPayments) {
                        if (incoming.invoiceId in existingInvoiceIds) {
                            if (sourcePaymentId > 0L && sourcePaymentId in referencedPaymentIds) {
                                val paymentObject = (0 until payArray.length())
                                    .asSequence()
                                    .map { payArray.getJSONObject(it) }
                                    .first { it.optLong("id", 0L) == sourcePaymentId }
                                val candidates = localPayments.filter { local ->
                                    local.id !in matchedLocalPaymentIds &&
                                        local.invoiceId == incoming.invoiceId &&
                                        local.amount == incoming.amount &&
                                        local.method == incoming.method &&
                                        (!paymentObject.has("invoiceNumber") || local.invoiceNumber == incoming.invoiceNumber) &&
                                        (!paymentObject.has("bankAccountId") || local.bankAccountId == incoming.bankAccountId) &&
                                        (!paymentObject.has("bankAccountTitle") || local.bankAccountTitle == incoming.bankAccountTitle) &&
                                        (!paymentObject.has("chequeId") || local.chequeId == incoming.chequeId) &&
                                        (!paymentObject.has("trackingNumber") || local.trackingNumber == incoming.trackingNumber) &&
                                        (!paymentObject.has("notes") || local.notes == incoming.notes)
                                }
                                require(candidates.size == 1) {
                                    "پرداخت ارجاع‌شده برای فاکتور موجود به‌صورت یکتا تطبیق داده نشد؛ بازیابی متوقف شد."
                                }
                                matchedLocalPaymentIds.add(candidates.single().id)
                                paymentIdMap[sourcePaymentId] = candidates.single().id
                                paymentIdsForExistingInvoices.add(candidates.single().id)
                            }
                        } else {
                            // Always let Room allocate a destination-local key. Never REPLACE a
                            // potentially unrelated row merely because another device used the same ID.
                            paymentsToInsert.add(incoming.copy(id = 0L))
                            incomingIdsToInsert.add(sourcePaymentId)
                        }
                    }
                    if (paymentsToInsert.isNotEmpty()) {
                        val insertedIds = repository.insertInvoicePayments(paymentsToInsert)
                        require(insertedIds.size == incomingIdsToInsert.size) {
                            "شناسه پرداخت‌های بازیابی‌شده کامل دریافت نشد؛ بازیابی متوقف شد."
                        }
                        incomingIdsToInsert.forEachIndexed { index, sourceId ->
                            if (sourceId > 0L) paymentIdMap[sourceId] = insertedIds[index]
                        }
                    }
                } else {
                    // Legacy backups may contain transaction history whose original payment row
                    // was deleted or was never exported. Preserve that dangling historical ID only
                    // when it cannot collide with any unrelated payment already on this device.
                    // Cheque-transfer ledger links are stricter and may never remain unresolved.
                    @Suppress("UNCHECKED_CAST")
                    val localPayments = currentData["payments"] as? List<InvoicePayment> ?: emptyList()
                    transactionReferencedPaymentIds
                        .filter { it !in transferReferencedPaymentIds }
                        .forEach { sourceId ->
                            require(localPayments.none { it.id == sourceId }) {
                                "شناسه پرداخت قدیمی تراکنش با پرداخت دیگری در دستگاه مقصد برخورد دارد؛ بازیابی متوقف شد."
                            }
                            paymentIdMap[sourceId] = sourceId
                        }
                }
                require(transferReferencedPaymentIds.all { it in paymentIdMap }) {
                    "گردش چک به پرداختی ارجاع می‌دهد که قابل تطبیق نیست؛ بازیابی متوقف شد."
                }
                require(transactionReferencedPaymentIds.all { it in paymentIdMap }) {
                    "نگاشت شناسه پرداخت تراکنش ناموفق بود؛ بازیابی متوقف شد."
                }

                // Step 8: Stock Movements
                if (root.has("stock_movements")) {
                    val movArray = root.getJSONArray("stock_movements")
                    val movementsList = mutableListOf<StockMovement>()
                    for (i in 0 until movArray.length()) {
                        val obj = movArray.getJSONObject(i)
                        val movId = obj.optLong("id", 0L)
                        movementsList.add(
                            StockMovement(
                                id = movId,
                                productId = obj.optLong("productId", 0L),
                                productName = obj.optString("productName"),
                                type = obj.optString("type", "خروج_فروش"),
                                quantity = obj.optDouble("quantity", 0.0),
                                previousStock = obj.optDouble("previousStock", 0.0),
                                newStock = obj.optDouble("newStock", 0.0),
                                unitPrice = obj.optLong("unitPrice", 0L),
                                referenceInvoiceNumber = obj.optString("referenceInvoiceNumber"),
                                reason = obj.optString("reason"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                dateShamsi = obj.optString("dateShamsi")
                            )
                        )
                    }
                    if (movementsList.isNotEmpty()) {
                        repository.insertStockMovementsDirect(onlyNewRecords(movementsList, currentData["stock_movements"] as? List<StockMovement> ?: emptyList()) { it.id })
                    }
                }

                // Step 9: Financial Transactions
                // Transfer-ledger transaction references are remapped independently of their
                // source-device primary keys. A numeric ID collision is never proof of identity.
                val transferReferencedTransactionIds = buildSet<Long> {
                    root.optJSONArray("cheque_transfers")?.let { array ->
                        for (index in 0 until array.length()) {
                            val row = array.optJSONObject(index) ?: continue
                            listOf("destinationFinancialTransactionId", "reversalFinancialTransactionId")
                                .forEach { key ->
                                    if (row.has(key) && !row.isNull(key)) {
                                        val sourceId = row.optLong(key, 0L)
                                        require(sourceId > 0L) {
                                            "شناسه تراکنش مرتبط با گردش چک معتبر نیست؛ بازیابی متوقف شد."
                                        }
                                        add(sourceId)
                                    }
                                }
                        }
                    }
                }
                val transactionIdMap = linkedMapOf<Long, Long>()
                val matchedLocalTransactionIds = linkedSetOf<Long>()
                @Suppress("UNCHECKED_CAST")
                val currentTransactions =
                    currentData["transactions"] as? List<FinancialTransaction> ?: emptyList()
                val currentInvoiceNumbers = (currentData["invoices"] as? List<Invoice> ?: emptyList())
                    .mapTo(HashSet()) { it.invoiceNumber }
                val transactionsToInsert = mutableListOf<Pair<Long, FinancialTransaction>>()
                val deferredEventTransactions = mutableListOf<Triple<Long, Long, FinancialTransaction>>()

                fun matchesIncomingTransaction(
                    existing: FinancialTransaction,
                    incoming: JSONObject,
                    mappedPaymentId: Long?,
                    mappedEventId: Long? = null
                ): Boolean {
                    if (incoming.has("type") && existing.type != incoming.optString("type")) return false
                    if (incoming.has("amount") && existing.amount != incoming.optLong("amount")) return false
                    if (incoming.has("customerId")) {
                        val value = if (incoming.isNull("customerId")) null
                            else incoming.optLong("customerId").takeIf { it > 0L }
                        if (existing.customerId != value) return false
                    }
                    if (incoming.has("customerName") && existing.customerName != incoming.optString("customerName")) return false
                    if (incoming.has("bankAccountId")) {
                        val value = if (incoming.isNull("bankAccountId")) null
                            else incoming.optLong("bankAccountId").takeIf { it > 0L }
                        if (existing.bankAccountId != value) return false
                    }
                    if (incoming.has("bankAccountName") && existing.bankAccountName != incoming.optString("bankAccountName")) return false
                    if (incoming.has("category") && existing.category != incoming.optString("category")) return false
                    if (incoming.has("paymentMethod") && existing.paymentMethod != incoming.optString("paymentMethod")) return false
                    if (incoming.has("referenceInvoiceNumber") &&
                        existing.referenceInvoiceNumber != incoming.optString("referenceInvoiceNumber")) return false
                    if (incoming.has("trackingNumber") && existing.trackingNumber != incoming.optString("trackingNumber")) return false
                    if (incoming.has("description") && existing.description != incoming.optString("description")) return false
                    if (incoming.has("timestamp") && existing.timestamp != incoming.optLong("timestamp")) return false
                    if (incoming.has("dateShamsi") && existing.dateShamsi != incoming.optString("dateShamsi")) return false
                    if (incoming.has("invoicePaymentId") && existing.invoicePaymentId != mappedPaymentId) return false
                    if (incoming.has("returnedChequeCaseEventId") &&
                        existing.returnedChequeCaseEventId != mappedEventId) return false
                    if (incoming.has("toBankAccountId")) {
                        val value = if (incoming.isNull("toBankAccountId")) null
                            else incoming.optLong("toBankAccountId").takeIf { it > 0L }
                        if (existing.toBankAccountId != value) return false
                    }
                    return true
                }

                if (root.has("transactions")) {
                    val txArray = root.getJSONArray("transactions")
                    for (i in 0 until txArray.length()) {
                        val obj = txArray.getJSONObject(i)
                        val sourceId = obj.optLong("id", 0L)
                        val mappedPaymentId = if (obj.has("invoicePaymentId") &&
                            !obj.isNull("invoicePaymentId") && obj.optLong("invoicePaymentId") > 0L) {
                            val sourcePaymentId = obj.optLong("invoicePaymentId")
                            paymentIdMap[sourcePaymentId]
                                ?: throw IllegalArgumentException("شناسه پرداخت تراکنش در فایل پشتیبان قابل نگاشت نیست؛ بازیابی متوقف شد.")
                        } else null
                        val transaction = FinancialTransaction(
                            id = 0L,
                            type = obj.optString("type"),
                            amount = obj.optLong("amount", 0L),
                            customerId = if (obj.has("customerId") && !obj.isNull("customerId") && obj.optLong("customerId") > 0L) obj.optLong("customerId") else null,
                            customerName = obj.optString("customerName"),
                            bankAccountId = if (obj.has("bankAccountId") && !obj.isNull("bankAccountId") && obj.optLong("bankAccountId") > 0L) obj.optLong("bankAccountId") else null,
                            bankAccountName = obj.optString("bankAccountName"),
                            category = obj.optString("category"),
                            paymentMethod = obj.optString("paymentMethod"),
                            referenceInvoiceNumber = obj.optString("referenceInvoiceNumber"),
                            trackingNumber = obj.optString("trackingNumber"),
                            description = obj.optString("description"),
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            dateShamsi = obj.optString("dateShamsi"),
                            invoicePaymentId = mappedPaymentId,
                            toBankAccountId = if (obj.has("toBankAccountId") && !obj.isNull("toBankAccountId") && obj.optLong("toBankAccountId") > 0L) obj.optLong("toBankAccountId") else null,
                            returnedChequeCaseEventId = null
                        )
                        val sourceEventId = obj.optLong("returnedChequeCaseEventId", 0L)
                            .takeIf { obj.has("returnedChequeCaseEventId") && !obj.isNull("returnedChequeCaseEventId") }
                        if (sourceEventId != null) {
                            require(sourceEventId > 0L) {
                                "شناسه رویداد متصل به تراکنش مالی معتبر نیست؛ بازیابی متوقف شد."
                            }
                            require(sourceId !in transferReferencedTransactionIds) {
                                "تراکنش متصل به رویداد چک برگشتی هم‌زمان در گردش واگذاری چک ارجاع شده است؛ ترتیب بازیابی قابل اطمینان نیست."
                            }
                            deferredEventTransactions += Triple(sourceId, sourceEventId, transaction)
                            continue
                        }
                        val needsTransferMapping = sourceId in transferReferencedTransactionIds
                        if (needsTransferMapping) {
                            require(sourceId > 0L) {
                                "تراکنش مورد ارجاع گردش چک شناسه معتبر ندارد؛ بازیابی متوقف شد."
                            }
                            val candidates = currentTransactions.filter {
                                matchesIncomingTransaction(it, obj, mappedPaymentId)
                            }
                            require(candidates.size <= 1) {
                                "برای تراکنش مرتبط با گردش چک چند سابقه مشابه در دستگاه مقصد وجود دارد؛ بازیابی برای جلوگیری از اتصال اشتباه متوقف شد."
                            }
                            if (candidates.size == 1) {
                                val localId = candidates.single().id
                                require(matchedLocalTransactionIds.add(localId)) {
                                    "دو تراکنش ورودی به یک سابقه مالی محلی اشاره می‌کنند؛ بازیابی برای جلوگیری از ادغام سوابق متوقف شد."
                                }
                                transactionIdMap[sourceId] = localId
                                continue
                            }
                        } else {
                            val sameId = currentTransactions.firstOrNull { it.id == sourceId && sourceId > 0L }
                            if (sameId != null) {
                                require(matchesIncomingTransaction(sameId, obj, mappedPaymentId)) {
                                    "شناسه تراکنش با سابقه متفاوتی در دستگاه مقصد تداخل دارد؛ بازیابی متوقف شد."
                                }
                                continue
                            }
                        }

                        val invoiceAlreadyExists = transaction.referenceInvoiceNumber in currentInvoiceNumbers
                        val linkedPaymentBelongsToExistingInvoice =
                            mappedPaymentId != null && mappedPaymentId in paymentIdsForExistingInvoices
                        val shouldSkipExistingInvoiceLedger = transaction.invoicePaymentId != null &&
                            (invoiceAlreadyExists || linkedPaymentBelongsToExistingInvoice)
                        if (shouldSkipExistingInvoiceLedger) {
                            require(!needsTransferMapping) {
                                "تراکنش ارجاع‌شده به گردش چک متعلق به فاکتور موجود است اما سابقه متناظر آن پیدا نشد؛ بازیابی متوقف شد."
                            }
                            continue
                        }
                        transactionsToInsert.add(sourceId to transaction)
                    }
                }

                if (transactionsToInsert.isNotEmpty()) {
                    val generatedIds = repository.insertTransactionsDirect(
                        transactionsToInsert.map { it.second }
                    )
                    require(generatedIds.size == transactionsToInsert.size) {
                        "شناسه‌های محلی تراکنش‌ها به‌درستی تولید نشدند؛ بازیابی متوقف شد."
                    }
                    transactionsToInsert.forEachIndexed { index, (sourceId, _) ->
                        if (sourceId > 0L && sourceId in transferReferencedTransactionIds) {
                            transactionIdMap[sourceId] = generatedIds[index]
                        }
                    }
                }
                require(transferReferencedTransactionIds.all { it in transactionIdMap }) {
                    "یکی از تراکنش‌های ارجاع‌شده در گردش چک در فایل پشتیبان وجود ندارد یا قابل تطبیق نیست؛ بازیابی متوقف شد."
                }

                // Validate every cheque book touched by newly restored cheque records.
                // This remains inside the restore transaction so any mismatch rolls back
                // the entire append instead of leaving a partially restored cheque ledger.
                val chequeBookIdsToValidate = linkedSetOf<Long>()

                // Step 10: Cheques
                if (root.has("cheques")) {
                    val chArray = root.getJSONArray("cheques")
                    val chequesList = mutableListOf<Cheque>()
                    for (i in 0 until chArray.length()) {
                        val obj = chArray.getJSONObject(i)
                        val chId = obj.optLong("id", 0L)
                        chequesList.add(
                            Cheque(
                                id = chId,
                                chequeNumber = obj.optString("chequeNumber"),
                                amount = obj.optLong("amount", 0L),
                                bankName = obj.optString("bankName"),
                                branchName = obj.optString("branchName"),
                                drawerName = obj.optString("drawerName"),
                                issueDateShamsi = obj.optString("issueDateShamsi"),
                                dueDateShamsi = obj.optString("dueDateShamsi"),
                                status = obj.optString("status", ChequeStatus.PENDING),
                                type = obj.optString("type", ChequeType.RECEIVABLE),
                                customerName = obj.optString("customerName"),
                                customerId = if (obj.has("customerId") && !obj.isNull("customerId") && obj.getLong("customerId") > 0) obj.getLong("customerId") else null,
                                invoiceNumber = obj.optString("invoiceNumber"),
                                invoiceId = if (obj.has("invoiceId") && !obj.isNull("invoiceId") && obj.getLong("invoiceId") > 0) {
                                    val rawId = obj.getLong("invoiceId")
                                    invoiceIdMap[rawId] ?: rawId
                                } else null,
                                depositedBankAccountId = if (obj.has("depositedBankAccountId") && !obj.isNull("depositedBankAccountId") && obj.getLong("depositedBankAccountId") > 0) obj.getLong("depositedBankAccountId") else null,
                                clearedDateShamsi = obj.optString("clearedDateShamsi"),
                                notes = obj.optString("notes"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                dateShamsi = obj.optString("dateShamsi"),
                                chequeBookId = if (obj.has("chequeBookId") && !obj.isNull("chequeBookId") && obj.getLong("chequeBookId") > 0) obj.getLong("chequeBookId") else null,
                                transferredToName = obj.optString("transferredToName"),
                                transferredDateShamsi = obj.optString("transferredDateShamsi"),
                                transferNotes = obj.optString("transferNotes")
                            )
                        )
                    }
                    if (chequesList.isNotEmpty()) {
                        val newCheques = onlyNewRecords(
                            chequesList,
                            currentData["cheques"] as? List<Cheque> ?: emptyList()
                        ) { it.id }
                        // Legacy backups may intentionally retain a chequeBookId whose
                        // cheque book was deleted in an older app version. Preserve that
                        // historical reference; only validate complete books restored below.
                        repository.insertChequesDirect(newCheques)
                    }
                }

                // Step 11: Cheque Books
                if (root.has("cheque_books")) {
                    val cbArray = root.getJSONArray("cheque_books")
                    val booksList = mutableListOf<ChequeBook>()
                    for (i in 0 until cbArray.length()) {
                        val obj = cbArray.getJSONObject(i)
                        booksList.add(
                            ChequeBook(
                                id = obj.optLong("id", 0L),
                                bankAccountId = if (obj.has("bankAccountId") && !obj.isNull("bankAccountId") && obj.getLong("bankAccountId") > 0) obj.getLong("bankAccountId") else null,
                                bankTitle = obj.optString("bankTitle"),
                                seriesNumber = obj.optString("seriesNumber"),
                                startNumber = obj.optLong("startNumber", 1L),
                                endNumber = obj.optLong("endNumber", 50L),
                                totalLeaves = obj.optInt("totalLeaves", 50),
                                usedLeaves = obj.optInt("usedLeaves", 0),
                                issueDateShamsi = obj.optString("issueDateShamsi"),
                                notes = obj.optString("notes"),
                                isActive = obj.optBoolean("isActive", true),
                                voidedLeafNumbers = obj.optString("voidedLeafNumbers", "")
                            )
                        )
                    }
                    if (booksList.isNotEmpty()) {
                        val newBooks = onlyNewRecords(
                            booksList,
                            currentData["cheque_books"] as? List<ChequeBook> ?: emptyList()
                        ) { it.id }
                        require(newBooks.all { it.id > 0L }) {
                            "شناسه دسته‌چک در فایل پشتیبان معتبر نیست؛ بازیابی متوقف شد."
                        }
                        repository.insertChequeBooksDirect(newBooks)
                        chequeBookIdsToValidate.addAll(newBooks.map { it.id })
                    }
                }

                if (chequeBookIdsToValidate.isNotEmpty()) {
                    repository.validateChequeBookLedgersForRestore(chequeBookIdsToValidate)
                }

                var transferRecordIdMap: Map<Long, Long> = emptyMap()

                // Step 11a: Cheque transfer ledger. Restore only when every link resolves.
                if (root.has("cheque_transfers")) {
                    val transferArray = root.getJSONArray("cheque_transfers")
                    val transfers = mutableListOf<ChequeTransferRecord>()
                    // Validate transfer links against rows that actually exist after the
                    // append-only restore steps above. IDs merely present in the backup are
                    // not sufficient: payments and their invoice-linked transactions are
                    // intentionally skipped when the invoice already exists on this device.
                    // Accepting the backup's stale IDs here would create dangling ledger links.
                    @Suppress("UNCHECKED_CAST")
                    val restoredSnapshot = repository.getAllDataForBackup()
                    val knownChequeIds = (restoredSnapshot["cheques"] as? List<Cheque> ?: emptyList())
                        .map { it.id }.toSet()
                    val knownInvoiceIds = (restoredSnapshot["invoices"] as? List<Invoice> ?: emptyList())
                        .map { it.id }.toSet()
                    val knownPaymentIds = (restoredSnapshot["payments"] as? List<InvoicePayment> ?: emptyList())
                        .map { it.id }.toSet()
                    val restoredChequesById = (restoredSnapshot["cheques"] as? List<Cheque> ?: emptyList())
                        .associateBy { it.id }
                    val restoredInvoicesById = (restoredSnapshot["invoices"] as? List<Invoice> ?: emptyList())
                        .associateBy { it.id }
                    val restoredPaymentsById = (restoredSnapshot["payments"] as? List<InvoicePayment> ?: emptyList())
                        .associateBy { it.id }
                    val restoredTransactionsById = (restoredSnapshot["transactions"] as? List<FinancialTransaction> ?: emptyList())
                        .associateBy { it.id }
                    val knownTransactionIds = restoredTransactionsById.keys
                    for (i in 0 until transferArray.length()) {
                        val obj = transferArray.getJSONObject(i)
                        val chequeId = obj.optLong("chequeId", 0L)
                        val sourceInvoiceId = obj.optLong("sourceInvoiceId", 0L)
                            .takeIf { obj.has("sourceInvoiceId") && !obj.isNull("sourceInvoiceId") }
                            ?.let { sourceId ->
                                invoiceIdMap[sourceId] ?: throw IllegalArgumentException(
                                    "شناسه فاکتور مبدأ گردش چک در فایل پشتیبان قابل نگاشت نیست."
                                )
                            }
                        val sourcePaymentId = obj.optLong("sourceInvoicePaymentId", 0L)
                            .takeIf { obj.has("sourceInvoicePaymentId") && !obj.isNull("sourceInvoicePaymentId") && obj.optLong("sourceInvoicePaymentId") > 0L }
                            ?.let { paymentIdMap[it] ?: throw IllegalArgumentException("شناسه پرداخت مبدأ گردش چک قابل نگاشت نیست.") }
                        val destinationInvoiceId = obj.optLong("destinationInvoiceId", 0L)
                            .takeIf { obj.has("destinationInvoiceId") && !obj.isNull("destinationInvoiceId") }
                            ?.let { destinationId ->
                                invoiceIdMap[destinationId] ?: throw IllegalArgumentException(
                                    "شناسه فاکتور مقصد گردش چک در فایل پشتیبان قابل نگاشت نیست."
                                )
                            }
                        val destinationPaymentId = obj.optLong("destinationInvoicePaymentId", 0L)
                            .takeIf { obj.has("destinationInvoicePaymentId") && !obj.isNull("destinationInvoicePaymentId") && obj.optLong("destinationInvoicePaymentId") > 0L }
                            ?.let { paymentIdMap[it] ?: throw IllegalArgumentException("شناسه پرداخت مقصد گردش چک قابل نگاشت نیست.") }
                        val destinationTransactionId = obj.optLong("destinationFinancialTransactionId", 0L)
                            .takeIf { obj.has("destinationFinancialTransactionId") && !obj.isNull("destinationFinancialTransactionId") }
                            ?.let { transactionIdMap[it] ?: throw IllegalArgumentException("شناسه تراکنش مقصد گردش چک قابل نگاشت نیست.") }
                        val reversalTransactionId = obj.optLong("reversalFinancialTransactionId", 0L)
                            .takeIf { obj.has("reversalFinancialTransactionId") && !obj.isNull("reversalFinancialTransactionId") }
                            ?.let { transactionIdMap[it] ?: throw IllegalArgumentException("شناسه تراکنش معکوس گردش چک قابل نگاشت نیست.") }
                        require(chequeId in knownChequeIds &&
                            (sourceInvoiceId == null || sourceInvoiceId in knownInvoiceIds) &&
                            (sourcePaymentId == null || sourcePaymentId in knownPaymentIds) &&
                            (destinationInvoiceId == null || destinationInvoiceId in knownInvoiceIds) &&
                            (destinationPaymentId == null || destinationPaymentId in knownPaymentIds) &&
                            (destinationTransactionId == null || destinationTransactionId in knownTransactionIds) &&
                            (reversalTransactionId == null || reversalTransactionId in knownTransactionIds)) {
                            "شناسه‌های مرتبط با گردش چک در فایل پشتیبان قابل تطبیق نیستند؛ بازیابی برای جلوگیری از اتصال اشتباه متوقف شد."
                        }
                        transfers.add(ChequeTransferRecord(
                            id = obj.optLong("id", 0L), chequeId = chequeId,
                            sourceInvoiceId = sourceInvoiceId, sourceInvoicePaymentId = sourcePaymentId,
                            destinationType = obj.optString("destinationType"),
                            destinationInvoiceId = destinationInvoiceId,
                            destinationInvoicePaymentId = destinationPaymentId,
                            destinationFinancialTransactionId = destinationTransactionId,
                            recipientName = obj.optString("recipientName"), amount = obj.optLong("amount", 0L),
                            transferredDateShamsi = obj.optString("transferredDateShamsi"),
                            notes = obj.optString("notes"), status = obj.optString("status", ChequeTransferStatus.ACTIVE),
                            returnedDateShamsi = obj.optString("returnedDateShamsi"),
                            reversalFinancialTransactionId = reversalTransactionId,
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                        ))
                    }
                    transfers.forEach { transfer ->
                        validateChequeTransferRestoreRelations(
                            transfer,
                            restoredChequesById,
                            restoredInvoicesById,
                            restoredPaymentsById,
                            restoredTransactionsById
                        )
                    }

                    val existingTransfers = currentData["cheque_transfers"] as? List<ChequeTransferRecord> ?: emptyList()
                    val existingTransfersById = existingTransfers.associateBy { it.id }
                    // A reused ledger primary key is idempotent only when it represents the
                    // exact same stored record. Never silently discard a different event.
                    transfers.forEach { incoming ->
                        val sameIdRecord = existingTransfersById[incoming.id]
                        require(sameIdRecord == null || sameIdRecord == incoming) {
                            "شناسه گردش چک با سابقه متفاوتی در دستگاه مقصد برخورد دارد؛ بازیابی متوقف شد."
                        }
                    }

                    // Build an explicit source-device -> destination-device ID map.
                    // Active transfers can be replayed against a row with a different local ID;
                    // historical rows remain append-only and are never broadly deduplicated.
                    val transferRestorePlan = planChequeTransferRestore(transfers, existingTransfers)
                    transferRecordIdMap = transferRestorePlan.sourceToLocalId
                    if (transferRestorePlan.recordsToInsert.isNotEmpty()) {
                        repository.insertChequeTransfersDirect(transferRestorePlan.recordsToInsert)
                    }

                    // Verify every map target against persisted rows before any later ledger
                    // (notably returned-cheque events) is allowed to reference it.
                    @Suppress("UNCHECKED_CAST")
                    val persistedTransfers = (repository.getAllDataForBackup()["cheque_transfers"]
                        as? List<ChequeTransferRecord> ?: emptyList()).associateBy { it.id }
                    transfers.forEach { source ->
                        val destinationId = transferRecordIdMap[source.id]
                            ?: throw IllegalArgumentException("شناسه گردش چک در فایل پشتیبان قابل نگاشت نیست.")
                        val destination = persistedTransfers[destinationId]
                            ?: throw IllegalArgumentException("رکورد مقصد گردش چک پس از بازیابی پیدا نشد.")
                        val valid = if (source.status == ChequeTransferStatus.ACTIVE) {
                            destination.chequeId == source.chequeId &&
                                destination.destinationType == source.destinationType &&
                                destination.sourceInvoiceId == source.sourceInvoiceId &&
                                destination.sourceInvoicePaymentId == source.sourceInvoicePaymentId &&
                                destination.destinationInvoiceId == source.destinationInvoiceId &&
                                destination.destinationInvoicePaymentId == source.destinationInvoicePaymentId &&
                                destination.destinationFinancialTransactionId == source.destinationFinancialTransactionId &&
                                destination.recipientName.trim() == source.recipientName.trim() &&
                                destination.amount == source.amount &&
                                destination.transferredDateShamsi == source.transferredDateShamsi &&
                                destination.status == ChequeTransferStatus.ACTIVE
                        } else {
                            destination == source
                        }
                        require(valid) { "نگاشت شناسه گردش چک پس از بازیابی با محتوای رکورد تطبیق ندارد." }
                    }
                }


                // Step 11b: Returned-cheque cases and append-only event ledger.
                // This must follow cheque and transfer restoration so every FK can be
                // mapped to a persisted destination row before an event is inserted.
                val incomingCases = root.optJSONArray("returned_cheque_cases")?.let { array ->
                    (0 until array.length()).map { index ->
                        val row = array.getJSONObject(index)
                        ReturnedChequeCase(
                            id = row.getLong("id"),
                            originalChequeId = row.getLong("originalChequeId"),
                            customerId = row.getLong("customerId"),
                            originalChequeNumberSnapshot = row.getString("originalChequeNumberSnapshot"),
                            drawerNameSnapshot = row.getString("drawerNameSnapshot"),
                            faceAmount = row.getLong("faceAmount"),
                            currency = row.getString("currency"),
                            openedAt = row.getLong("openedAt"),
                            openedDateShamsi = row.getString("openedDateShamsi"),
                            state = row.getString("state"),
                            updatedAt = row.getLong("updatedAt")
                        )
                    }
                } ?: emptyList()
                val incomingEvents = root.optJSONArray("returned_cheque_case_events")?.let { array ->
                    (0 until array.length()).map { index ->
                        val row = array.getJSONObject(index)
                        ReturnedChequeCaseEvent(
                            id = row.getLong("id"),
                            caseId = row.getLong("caseId"),
                            eventType = row.getString("eventType"),
                            amount = if (row.has("amount") && !row.isNull("amount")) row.getLong("amount") else null,
                            effectiveAt = row.getLong("effectiveAt"),
                            effectiveDateShamsi = row.getString("effectiveDateShamsi"),
                            createdAt = row.getLong("createdAt"),
                            idempotencyKey = row.getString("idempotencyKey"),
                            originalChequeId = row.optLong("originalChequeId").takeIf { row.has("originalChequeId") && !row.isNull("originalChequeId") },
                            replacementChequeId = row.optLong("replacementChequeId").takeIf { row.has("replacementChequeId") && !row.isNull("replacementChequeId") },
                            sourceTransferRecordId = row.optLong("sourceTransferRecordId").takeIf { row.has("sourceTransferRecordId") && !row.isNull("sourceTransferRecordId") },
                            reversesEventId = row.optLong("reversesEventId").takeIf { row.has("reversesEventId") && !row.isNull("reversesEventId") },
                            actor = row.optString("actor"),
                            source = row.optString("source"),
                            note = row.optString("note")
                        )
                    }
                } ?: emptyList()

                @Suppress("UNCHECKED_CAST")
                val existingCases = currentData["returned_cheque_cases"] as? List<ReturnedChequeCase> ?: emptyList()
                @Suppress("UNCHECKED_CAST")
                val existingEvents = currentData["returned_cheque_case_events"] as? List<ReturnedChequeCaseEvent> ?: emptyList()
                val casePlan = planReturnedChequeRestore(
                    incomingCases, existingCases, incomingEvents, existingEvents, transferRecordIdMap
                )
                val caseSourceToLocalId = casePlan.caseSourceToLocalId.toMutableMap()
                if (casePlan.casesToInsert.isNotEmpty()) {
                    val generatedCaseIds = repository.insertReturnedChequeCasesDirect(casePlan.casesToInsert)
                    require(generatedCaseIds.size == casePlan.caseSourceIdsToInsert.size) {
                        "شناسه‌های محلی پرونده‌های چک برگشتی به‌درستی تولید نشدند."
                    }
                    casePlan.caseSourceIdsToInsert.forEachIndexed { index, sourceId ->
                        caseSourceToLocalId[sourceId] = generatedCaseIds[index]
                    }
                }
                val persistedCaseRows = (repository.getAllDataForBackup()["returned_cheque_cases"]
                    as? List<ReturnedChequeCase> ?: emptyList()).associateBy { it.id }
                val existingCasesById = existingCases.associateBy { it.id }
                incomingCases.forEach { source ->
                    val localId = caseSourceToLocalId[source.id]
                        ?: throw IllegalArgumentException("پرونده چک برگشتی در دستگاه مقصد قابل نگاشت نیست.")
                    val persisted = persistedCaseRows[localId]
                        ?: throw IllegalArgumentException("پرونده چک برگشتی پس از بازیابی در پایگاه داده پیدا نشد.")
                    val expectedExisting = existingCasesById[localId]
                    require(matchesReturnedChequeCaseRestoreReadback(source, persisted, expectedExisting)) {
                        "اطلاعات پرونده چک برگشتی پس از بازیابی با وضعیت مورد انتظار تطبیق ندارد."
                    }
                }

                val orderedEvents = orderReturnedChequeEventsForRestore(incomingEvents)
                val eventSourceToLocalId = linkedMapOf<Long, Long>()
                val persistedEventsByKey = (repository.getAllDataForBackup()["returned_cheque_case_events"]
                    as? List<ReturnedChequeCaseEvent> ?: emptyList())
                    .associateBy { it.idempotencyKey }.toMutableMap()
                orderedEvents.forEach { source ->
                    val mappedCaseId = caseSourceToLocalId[source.caseId]
                        ?: throw IllegalArgumentException("شناسه پرونده رویداد چک برگشتی قابل نگاشت نیست.")
                    val mappedTransferId = source.sourceTransferRecordId?.let { transferRecordIdMap[it]
                        ?: throw IllegalArgumentException("شناسه گردش چک رویداد قابل نگاشت نیست.") }
                    val mappedReversalId = source.reversesEventId?.let { eventSourceToLocalId[it]
                        ?: throw IllegalArgumentException("رویداد مرجع قبل از رویداد معکوس بازیابی نشده است.") }
                    val candidate = source.copy(
                        id = 0L,
                        caseId = mappedCaseId,
                        sourceTransferRecordId = mappedTransferId,
                        reversesEventId = mappedReversalId
                    )
                    val existing = persistedEventsByKey[source.idempotencyKey]
                    if (existing != null) {
                        require(existing.copy(id = 0L) == candidate) {
                            "کلید تکرارپذیری رویداد قبلاً با محتوای متفاوت ثبت شده است؛ بازیابی متوقف شد."
                        }
                        eventSourceToLocalId[source.id] = existing.id
                    } else {
                        val generatedId = repository.appendReturnedChequeCaseEventDirect(candidate)
                        require(generatedId > 0L) { "شناسه محلی رویداد چک برگشتی تولید نشد." }
                        eventSourceToLocalId[source.id] = generatedId
                        persistedEventsByKey[source.idempotencyKey] = candidate.copy(id = generatedId)
                    }
                }

                val persistedEventRows = (repository.getAllDataForBackup()["returned_cheque_case_events"]
                    as? List<ReturnedChequeCaseEvent> ?: emptyList()).associateBy { it.id }
                incomingEvents.forEach { source ->
                    val localId = eventSourceToLocalId[source.id]
                        ?: throw IllegalArgumentException("شناسه رویداد چک برگشتی پس از بازیابی قابل نگاشت نیست.")
                    val mapped = source.copy(
                        id = localId,
                        caseId = caseSourceToLocalId[source.caseId]
                            ?: throw IllegalArgumentException("پرونده رویداد پس از بازیابی پیدا نشد."),
                        sourceTransferRecordId = source.sourceTransferRecordId?.let { transferRecordIdMap[it] },
                        reversesEventId = source.reversesEventId?.let { eventSourceToLocalId[it] }
                    )
                    require(persistedEventRows[localId] == mapped) {
                        "محتوای رویداد چک برگشتی یا پیوندهای آن پس از بازیابی با فایل پشتیبان تطبیق ندارد."
                    }
                }

                // Event-linked transactions are deliberately inserted only now: their
                // FK must reference the generated/matched local event ID, never a source ID.
                // Read the transaction ledger once after event restoration. The loop below
                // only appends rows, so keep these indexes in sync instead of repeatedly
                // materializing the entire backup snapshot for every linked transaction.
                val persistedTransactionsById = (repository.getAllDataForBackup()["transactions"]
                    as? List<FinancialTransaction> ?: emptyList()).associateBy { it.id }.toMutableMap()
                val persistedTransactionsByEventId = persistedTransactionsById.values
                    .filter { it.returnedChequeCaseEventId != null }
                    .groupBy { it.returnedChequeCaseEventId!! }
                    .mapValues { (eventId, rows) ->
                        require(rows.size == 1) {
                            "بیش از یک تراکنش مالی به یک رویداد چک برگشتی در دستگاه مقصد متصل است: $eventId"
                        }
                        rows.single()
                    }.toMutableMap()

                deferredEventTransactions.forEach { (sourceTransactionId, sourceEventId, transaction) ->
                    val mappedEventId = eventSourceToLocalId[sourceEventId]
                        ?: throw IllegalArgumentException("رویداد مرجع تراکنش مالی در دستگاه مقصد پیدا نشد.")
                    val candidate = transaction.copy(returnedChequeCaseEventId = mappedEventId)
                    val existingLinked = persistedTransactionsByEventId[mappedEventId]
                    if (existingLinked != null) {
                        require(existingLinked.copy(id = 0L) == candidate) {
                            "رویداد چک برگشتی در دستگاه مقصد به تراکنش مالی متفاوتی متصل است."
                        }
                        if (sourceTransactionId > 0L) transactionIdMap[sourceTransactionId] = existingLinked.id
                    } else {
                        val sameId = if (sourceTransactionId > 0L) {
                            persistedTransactionsById[sourceTransactionId]
                        } else null
                        require(sameId == null) {
                            "شناسه تراکنش متصل به رویداد چک برگشتی با سابقه مالی دیگری برخورد دارد."
                        }
                        val generatedId = repository.insertTransactionsDirect(listOf(candidate)).singleOrNull()
                            ?: throw IllegalArgumentException("تراکنش مالی متصل به رویداد درج نشد.")
                        require(generatedId > 0L) { "شناسه محلی تراکنش مالی متصل به رویداد معتبر نیست." }
                        val persisted = candidate.copy(id = generatedId)
                        persistedTransactionsById[generatedId] = persisted
                        persistedTransactionsByEventId[mappedEventId] = persisted
                        if (sourceTransactionId > 0L) transactionIdMap[sourceTransactionId] = generatedId
                    }
                }

                // Step 12: Notes (دفتر یادداشت)
                if (root.has("notes")) {
                    val nArray = root.getJSONArray("notes")
                    val notesList = mutableListOf<Note>()
                    for (i in 0 until nArray.length()) {
                        val obj = nArray.getJSONObject(i)
                        notesList.add(
                            Note(
                                id = obj.optLong("id", 0L),
                                title = obj.optString("title"),
                                content = obj.optString("content"),
                                dateShamsi = obj.optString("dateShamsi"),
                                dueDateShamsi = obj.optString("dueDateShamsi"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                isDone = obj.optBoolean("isDone", false),
                                priority = obj.optString("priority", "عادی"),
                                isPinned = obj.optBoolean("isPinned", false),
                                isPrivateReminder = obj.optBoolean("isPrivateReminder", false)
                            )
                        )
                    }
                    if (notesList.isNotEmpty()) {
                        repository.insertNotesDirect(onlyNewRecords(notesList, currentData["notes"] as? List<Note> ?: emptyList()) { it.id })
                    }
                }

                // Step 13: Loans and installments (older backup files remain supported)
                if (root.has("loans")) {
                    val array = root.getJSONArray("loans")
                    val list = mutableListOf<Loan>()
                    for (i in 0 until array.length()) {
                        val o = array.getJSONObject(i)
                        list.add(Loan(id=o.optLong("id"), loanName=o.optString("loanName"), bankName=o.optString("bankName"), totalAmount=o.optLong("totalAmount"), notes=o.optString("notes"), createdAt=o.optLong("createdAt", System.currentTimeMillis()), createdDateShamsi=o.optString("createdDateShamsi")))
                    }
                    if (list.isNotEmpty()) repository.insertLoansDirect(onlyNewRecords(list, currentData["loans"] as? List<Loan> ?: emptyList()) { it.id })
                }
                if (root.has("loan_installments")) {
                    val array = root.getJSONArray("loan_installments")
                    val list = mutableListOf<LoanInstallment>()
                    for (i in 0 until array.length()) {
                        val o = array.getJSONObject(i)
                        val paidAt = if (o.isNull("paidAt")) null else o.optLong("paidAt")
                        list.add(LoanInstallment(id=o.optLong("id"), loanId=o.optLong("loanId"), dueDateShamsi=o.optString("dueDateShamsi"), amount=o.optLong("amount"), isPaid=o.optBoolean("isPaid", false), paidAt=paidAt, notes=o.optString("notes")))
                    }
                    if (list.isNotEmpty()) repository.insertLoanInstallmentsDirect(onlyNewRecords(list, currentData["loan_installments"] as? List<LoanInstallment> ?: emptyList()) { it.id })
                }
                if (root.has("audit_logs")) {
                    val array = root.getJSONArray("audit_logs")
                    val list = mutableListOf<AuditLog>()
                    for (i in 0 until array.length()) {
                        val o = array.getJSONObject(i)
                        val entityId = if (o.isNull("entityId")) null else o.optLong("entityId")
                        list.add(AuditLog(id=o.optLong("id"), action=o.optString("action"), entityType=o.optString("entityType"), entityId=entityId, description=o.optString("description"), timestamp=o.optLong("timestamp", System.currentTimeMillis()), dateShamsi=o.optString("dateShamsi")))
                    }
                    if (list.isNotEmpty()) repository.insertAuditLogsDirect(onlyNewRecords(list, currentData["audit_logs"] as? List<AuditLog> ?: emptyList()) { it.id })
                }

                // Step 14: Restore the costing ledger only after products are present.
                // Replaying the events validates every persisted calculation; an existing
                // local ledger is never overwritten or partially merged.
                if (root.has("inventory_cost_balances") || root.has("inventory_cost_movements")) {
                    val balanceArray = root.optJSONArray("inventory_cost_balances")
                        ?: throw IllegalArgumentException("بخش مانده‌های بهای موجودی در فایل پشتیبان معتبر نیست.")
                    val movementArray = root.optJSONArray("inventory_cost_movements")
                        ?: throw IllegalArgumentException("بخش رویدادهای بهای موجودی در فایل پشتیبان معتبر نیست.")
                    val balances = buildList {
                        for (index in 0 until balanceArray.length()) {
                            val obj = balanceArray.getJSONObject(index)
                            add(InventoryCostBalance(
                                productId = obj.getLong("productId"),
                                quantity = obj.getDouble("quantity"),
                                inventoryValue = obj.getLong("inventoryValue"),
                                averageUnitCost = obj.getLong("averageUnitCost"),
                                lastKnownUnitCost = obj.getLong("lastKnownUnitCost"),
                                hasKnownUnitCost = obj.getBoolean("hasKnownUnitCost"),
                                updatedAt = obj.getLong("updatedAt"),
                                knownQuantity = obj.getDouble("knownQuantity"),
                                unknownQuantity = obj.getDouble("unknownQuantity"),
                                shortageQuantity = obj.getDouble("shortageQuantity"),
                                knownInventoryValue = obj.getLong("knownInventoryValue"),
                                shortageProvisionalValue = obj.getLong("shortageProvisionalValue")
                            ))
                        }
                    }
                    val movements = buildList {
                        for (index in 0 until movementArray.length()) {
                            val obj = movementArray.getJSONObject(index)
                            val rawSourceKey = obj.getString("sourceKey")
                            val rawSourceId = obj.getLong("sourceId")
                            val rawSourceLineId = obj.getLong("sourceLineId")
                            val invoiceSource = Regex("^invoice:(\\d+):line:(\\d+)$").matchEntire(rawSourceKey)
                            val manualStockSource = Regex("^manual-stock:(\\d+)$").matchEntire(rawSourceKey)
                            if (rawSourceKey.startsWith("manual-stock:")) {
                                require(manualStockSource != null) {
                                    "شناسه منبع اصلاح دستی موجودی در دفتر بهای موجودی معتبر نیست."
                                }
                                val stockMovementId = manualStockSource.groupValues[1].toLong()
                                require(stockMovementId == rawSourceId && rawSourceLineId == 0L) {
                                    "ارتباط شناسه گردش انبار و رویداد اصلاح دستی موجودی ناسازگار است."
                                }
                                val stockArray = root.optJSONArray("stock_movements")
                                    ?: throw IllegalArgumentException("گردش انبار مرتبط با اصلاح دستی در فایل پشتیبان وجود ندارد.")
                                val matchingStockMovement = (0 until stockArray.length())
                                    .asSequence()
                                    .mapNotNull { stockArray.optJSONObject(it) }
                                    .firstOrNull { movement ->
                                        movement.optLong("id", 0L) == stockMovementId &&
                                            movement.optLong("productId", 0L) == obj.getLong("productId")
                                    }
                                require(matchingStockMovement != null) {
                                    "سند گردش انبار متناظر با رویداد اصلاح دستی موجودی پیدا نشد."
                                }
                                val stockQuantity = matchingStockMovement.optDouble("quantity", Double.NaN)
                                val previousStock = matchingStockMovement.optDouble("previousStock", Double.NaN)
                                val newStock = matchingStockMovement.optDouble("newStock", Double.NaN)
                                val eventQuantity = obj.getDouble("quantityDelta")
                                val movementType = matchingStockMovement.optString("type")
                                val expectedSourceType = if (stockQuantity > 0.0) {
                                    MovingAverageCosting.EventKind.RECEIPT.name
                                } else {
                                    MovingAverageCosting.EventKind.ISSUE.name
                                }
                                val movementTypeMatches = when {
                                    movementType == "اصلاح_موجودی" -> true
                                    stockQuantity > 0.0 -> movementType == "ورود_دستی"
                                    stockQuantity < 0.0 -> movementType in setOf("خروج_دستی", "ضایعات")
                                    else -> false
                                }
                                val stockTolerance = 1e-8 * maxOf(
                                    1.0,
                                    kotlin.math.abs(previousStock),
                                    kotlin.math.abs(newStock),
                                    kotlin.math.abs(stockQuantity)
                                )
                                require(
                                    stockQuantity.isFinite() && stockQuantity != 0.0 &&
                                        previousStock.isFinite() && newStock.isFinite() &&
                                        kotlin.math.abs((newStock - previousStock) - stockQuantity) <= stockTolerance &&
                                        movementTypeMatches &&
                                        stockQuantity == eventQuantity &&
                                        obj.getString("sourceType") == expectedSourceType
                                ) {
                                    "مقدار، نوع یا مانده قبل و بعد سند اصلاح دستی با رویداد بهای موجودی سازگار نیست."
                                }
                            }
                            val mappedSourceId: Long
                            val mappedSourceLineId: Long
                            val mappedSourceKey: String
                            if (rawSourceKey.startsWith("invoice:")) {
                                require(invoiceSource != null) {
                                    "شناسه منبع یکی از رویدادهای فاکتور در دفتر بهای موجودی معتبر نیست."
                                }
                                val keyInvoiceId = invoiceSource.groupValues[1].toLong()
                                val keyLineId = invoiceSource.groupValues[2].toLong()
                                require(keyInvoiceId == rawSourceId && keyLineId == rawSourceLineId) {
                                    "ارتباط شناسه فاکتور و ردیف در رویداد بهای موجودی ناسازگار است."
                                }
                                mappedSourceId = invoiceIdMap[rawSourceId] ?: rawSourceId
                                mappedSourceLineId = sourceInvoiceItemIdMap[rawSourceLineId] ?: rawSourceLineId
                                if (mappedSourceId in existingInvoiceIds && rawSourceLineId > 0L) {
                                    require(sourceInvoiceItemIdMap.containsKey(rawSourceLineId)) {
                                        "ردیف فاکتور مقصد برای اتصال رویداد بهای موجودی به‌صورت یکتا پیدا نشد."
                                    }
                                }
                                mappedSourceKey = "invoice:$mappedSourceId:line:$mappedSourceLineId"
                            } else {
                                // Manual stock events use StockMovement IDs; opening events use zero.
                                // Their source IDs must never be interpreted as invoice IDs.
                                mappedSourceId = rawSourceId
                                mappedSourceLineId = rawSourceLineId
                                mappedSourceKey = rawSourceKey
                            }
                            add(InventoryCostMovement(
                                id = 0L,
                                productId = obj.getLong("productId"),
                                sourceKey = mappedSourceKey,
                                sourceType = obj.getString("sourceType"),
                                sourceId = mappedSourceId,
                                sourceLineId = mappedSourceLineId,
                                occurredAt = obj.getLong("occurredAt"),
                                sequence = obj.getLong("sequence"),
                                quantityDelta = obj.getDouble("quantityDelta"),
                                unitCost = obj.getLong("unitCost"),
                                totalCost = if (obj.has("totalCost") && !obj.isNull("totalCost")) obj.getLong("totalCost") else null,
                                recognizedCost = obj.getLong("recognizedCost"),
                                costVariance = obj.getLong("costVariance"),
                                unitCostKnown = obj.getBoolean("unitCostKnown"),
                                recognizedCostKnown = obj.getBoolean("recognizedCostKnown"),
                                costVarianceKnown = obj.getBoolean("costVarianceKnown"),
                                resultingQuantity = obj.getDouble("resultingQuantity"),
                                resultingInventoryValue = obj.getLong("resultingInventoryValue"),
                                averageUnitCost = obj.getLong("averageUnitCost"),
                                lastKnownUnitCost = obj.getLong("lastKnownUnitCost"),
                                resultingKnownQuantity = obj.getDouble("resultingKnownQuantity"),
                                resultingUnknownQuantity = obj.getDouble("resultingUnknownQuantity"),
                                resultingShortageQuantity = obj.getDouble("resultingShortageQuantity"),
                                resultingKnownInventoryValue = obj.getLong("resultingKnownInventoryValue"),
                                resultingShortageProvisionalValue = obj.getLong("resultingShortageProvisionalValue"),
                                resultingHasKnownUnitCost = obj.getBoolean("resultingHasKnownUnitCost")
                            ))
                        }
                    }
                    repository.restoreInventoryCostLedger(balances, movements)
                }

            }

            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }
}