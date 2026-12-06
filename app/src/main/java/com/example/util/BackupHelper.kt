package com.example.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.local.*
import com.example.data.repository.BusinessRepository
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

object BackupHelper {

    /** Reads nullable positive database IDs from backup JSON. */
    private fun jsonId(obj: JSONObject, field: String): Long? =
        if (!obj.has(field) || obj.isNull(field)) null
        else obj.optLong(field, 0L).takeIf { it > 0L }

    suspend fun createBackupJson(repository: BusinessRepository): String {
        val root = JSONObject()
        root.put("version", 6)
        root.put("schemaVersion", 5)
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
            item.purchaseLineNetValueExact?.let { obj.put("purchaseLineNetValueExact", it) }
            item.purchaseUnitCostExact?.let { obj.put("purchaseUnitCostExact", it) }
            obj.put("costSnapshotStatus", item.costSnapshotStatus)
            obj.put("isCurrent", item.isCurrent)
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
            sm.previousPurchaseUnitCost?.let { obj.put("previousPurchaseUnitCost", it) }
            sm.newPurchaseUnitCost?.let { obj.put("newPurchaseUnitCost", it) }
            obj.put("referenceInvoiceNumber", sm.referenceInvoiceNumber)
            obj.put("reason", sm.reason)
            obj.put("timestamp", sm.timestamp)
            obj.put("dateShamsi", sm.dateShamsi)
            movementsArray.put(obj)
        }
        root.put("stock_movements", movementsArray)

        // 8A. Negative-stock shortage layers (exact quantities are decimal strings).
        @Suppress("UNCHECKED_CAST")
        val shortageLayers = data["negative_stock_shortage_layers"] as? List<NegativeStockShortageLayerEntity> ?: emptyList()
        val shortageLayersArray = JSONArray()
        for (layer in shortageLayers) {
            shortageLayersArray.put(JSONObject().apply {
                put("id", layer.id)
                put("productId", layer.productId)
                put("sourceInvoiceId", layer.sourceInvoiceId)
                put("sourceInvoiceItemId", layer.sourceInvoiceItemId)
                put("createdAt", layer.createdAt)
                put("originalQuantity", layer.originalQuantity)
                put("returnedQuantity", layer.returnedQuantity)
                put("openQuantity", layer.openQuantity)
                put("provisionalUnitCost", layer.provisionalUnitCost)
            })
        }
        root.put("negative_stock_shortage_layers", shortageLayersArray)

        // 8B. Append-only cost allocations and reversal entries.
        @Suppress("UNCHECKED_CAST")
        val costAllocations = data["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity> ?: emptyList()
        val costAllocationsArray = JSONArray()
        for (entry in costAllocations) {
            costAllocationsArray.put(JSONObject().apply {
                put("id", entry.id)
                put("idempotencyKey", entry.idempotencyKey)
                put("entryType", entry.entryType)
                put("shortageLayerId", entry.shortageLayerId)
                put("productId", entry.productId)
                put("sourceInvoiceId", entry.sourceInvoiceId)
                put("sourceInvoiceItemId", entry.sourceInvoiceItemId)
                put("purchaseInvoiceId", entry.purchaseInvoiceId)
                put("purchaseInvoiceItemId", entry.purchaseInvoiceItemId)
                put("allocatedQuantity", entry.allocatedQuantity)
                put("provisionalUnitCost", entry.provisionalUnitCost)
                put("actualUnitCost", entry.actualUnitCost)
                put("adjustmentAmount", entry.adjustmentAmount)
                put("createdAt", entry.createdAt)
                entry.reversesAllocationId?.let { put("reversesAllocationId", it) }
                entry.sourceReturnInvoiceId?.let { put("sourceReturnInvoiceId", it) }
                entry.sourceReturnInvoiceItemId?.let { put("sourceReturnInvoiceItemId", it) }
            })
        }
        root.put("negative_stock_cost_allocations", costAllocationsArray)

        // 8C. Exact inventory valuation journal (Room 18+).
        @Suppress("UNCHECKED_CAST")
        val valuationEntries = data["inventory_valuation_entries"] as? List<InventoryValuationEntry> ?: emptyList()
        val valuationArray = JSONArray()
        for (entry in valuationEntries) {
            valuationArray.put(JSONObject().apply {
                put("id", entry.id)
                put("idempotencyKey", entry.idempotencyKey)
                put("productId", entry.productId)
                entry.stockMovementId?.let { put("stockMovementId", it) }
                entry.sourceInvoiceId?.let { put("sourceInvoiceId", it) }
                entry.sourceInvoiceItemId?.let { put("sourceInvoiceItemId", it) }
                entry.sourceAllocationId?.let { put("sourceAllocationId", it) }
                put("entryType", entry.entryType)
                put("quantityDelta", entry.quantityDelta)
                put("valueDelta", entry.valueDelta)
                put("costOfGoodsSoldDelta", entry.costOfGoodsSoldDelta)
                put("otherExpenseDelta", entry.otherExpenseDelta)
                put("resultingQuantity", entry.resultingQuantity)
                put("resultingValue", entry.resultingValue)
                put("createdAt", entry.createdAt)
                put("documentDateShamsi", entry.documentDateShamsi)
                entry.reversesEntryId?.let { put("reversesEntryId", it) }
                put("valuationStatus", entry.valuationStatus)
                put("calculationPolicyVersion", entry.calculationPolicyVersion)
            })
        }
        root.put("inventory_valuation_entries", valuationArray)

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
            if (tx.reversalOfTransactionId != null) obj.put("reversalOfTransactionId", tx.reversalOfTransactionId)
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
            obj.put("customerId", n.customerId)
            obj.put("invoiceId", n.invoiceId)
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
     * A backup is merged into the current database. Room's REPLACE strategy can
     * delete an existing row when a primary-key collision occurs. Refuse obvious
     * cross-record ID collisions before any restore writes are made.
     */
    private fun rejectIdentityConflicts(root: JSONObject, currentData: Map<String, Any>) {
        // REPLACE inserts can silently discard an earlier item when a malformed backup
        // repeats a primary key inside the same JSON array. Validate the incoming file
        // itself before checking collisions against the current database.
        val identityArrays = listOf(
            "accounts", "customers", "products", "invoices", "invoice_items", "payments",
            "stock_movements", "negative_stock_shortage_layers", "negative_stock_cost_allocations",
            "inventory_valuation_entries", "transactions", "cheques", "cheque_books", "notes", "loans", "loan_installments", "audit_logs"
        )
        identityArrays.forEach { key ->
            val array = root.optJSONArray(key) ?: return@forEach
            val seenIds = HashSet<Long>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optLong("id", 0L)
                // Zero/negative IDs are auto-generated and are not primary-key collisions.
                if (id > 0L) {
                    require(seenIds.add(id)) {
                        "بازیابی متوقف شد: در فایل پشتیبان شناسهٔ تکراری در بخش «$key» وجود دارد. هیچ اطلاعاتی تغییر نکرد."
                    }
                }
            }
        }

        // Reversal rows must point to a stable, unreversed original transaction.
        // This is validated before restore writes; the database unique index provides
        // a second line of defense against duplicate reversals.
        val existingTransactionsForReversal =
            currentData["transactions"] as? List<FinancialTransaction> ?: emptyList()
        val existingTransactionsById = existingTransactionsForReversal.associateBy { it.id }
        val incomingTransactionsArray = root.optJSONArray("transactions")
        if (root.has("transactions") && incomingTransactionsArray != null) {
            val incomingTransactionsById = buildMap<Long, JSONObject> {
                for (index in 0 until incomingTransactionsArray.length()) {
                    val item = incomingTransactionsArray.optJSONObject(index) ?: continue
                    val itemId = item.optLong("id", 0L)
                    if (itemId > 0L) put(itemId, item)
                }
            }
            val seenReversalTargets = HashSet<Long>()
            for (index in 0 until incomingTransactionsArray.length()) {
                val reversal = incomingTransactionsArray.optJSONObject(index) ?: continue
                if (!reversal.has("reversalOfTransactionId") || reversal.isNull("reversalOfTransactionId")) continue
                val reversalId = reversal.optLong("id", 0L)
                val originalId = reversal.optLong("reversalOfTransactionId", 0L)
                require(reversalId > 0L && originalId > 0L && reversalId != originalId) {
                    "بازیابی متوقف شد: شناسه پیوند برگشت مالی معتبر نیست."
                }
                require(seenReversalTargets.add(originalId)) {
                    "بازیابی متوقف شد: بیش از یک برگشت برای یک تراکنش اصلی در فایل وجود دارد."
                }
                val existingOriginal = existingTransactionsById[originalId]
                val incomingOriginal = incomingTransactionsById[originalId]
                require(existingOriginal != null || incomingOriginal != null) {
                    "بازیابی متوقف شد: تراکنش اصلی برگشت مالی در فایل یا دستگاه وجود ندارد."
                }
                require(existingOriginal?.reversalOfTransactionId == null) {
                    "بازیابی متوقف شد: یک برگشت دیگر به‌عنوان تراکنش اصلی استفاده شده است."
                }
                require(
                    incomingOriginal == null ||
                        !incomingOriginal.has("reversalOfTransactionId") ||
                        incomingOriginal.isNull("reversalOfTransactionId")
                ) {
                    "بازیابی متوقف شد: زنجیره یا برگشت تو در تو در تاریخچه مالی مجاز نیست."
                }
                val originalAmount = existingOriginal?.amount ?: incomingOriginal!!.optLong("amount", Long.MIN_VALUE)
                val originalType = existingOriginal?.type ?: incomingOriginal!!.optString("type")
                val originalInvoiceNumber = existingOriginal?.referenceInvoiceNumber
                    ?: incomingOriginal!!.optString("referenceInvoiceNumber")
                val originalPaymentMethod = existingOriginal?.paymentMethod
                    ?: incomingOriginal!!.optString("paymentMethod")
                val originalTrackingNumber = existingOriginal?.trackingNumber
                    ?: incomingOriginal!!.optString("trackingNumber")
                val originalCustomerId = if (existingOriginal != null) {
                    existingOriginal.customerId
                } else {
                    jsonId(incomingOriginal!!, "customerId")
                }
                val originalBankAccountId = if (existingOriginal != null) {
                    existingOriginal.bankAccountId
                } else {
                    jsonId(incomingOriginal!!, "bankAccountId")
                }
                val originalDestinationAccountId = if (existingOriginal != null) {
                    existingOriginal.toBankAccountId
                } else {
                    jsonId(incomingOriginal!!, "toBankAccountId")
                }

                val expectedReversalTypes = when (originalType) {
                    "دریافت_از_مشتری" -> setOf("برگشت_دریافت_از_مشتری")
                    "دریافت_از_تأمین_کننده" -> setOf("برگشت_دریافت_از_تأمین_کننده")
                    "پرداخت_به_تأمین_کننده" -> setOf("برگشت_پرداخت_به_تأمین_کننده")
                    "پرداخت_به_مشتری" -> setOf("برگشت_پرداخت_به_مشتری")
                    "دریافت_چک_از_مشتری" -> setOf(
                        "ابطال_دریافت_چک_از_مشتری",
                        "برگشت_چک_وصول_نشده",
                        "استرداد_چک_وصول_نشده",
                        "ابطال_چک_وصول_نشده",
                        "برگشت_دریافت_چک_از_مشتری"
                    )
                    "وصول_چک_دریافتی" -> setOf("برگشت_وصول_چک")
                    "تسویه_فاکتور" -> {
                        val originalInvoiceType = (currentData["invoices"] as? List<Invoice>)
                            ?.firstOrNull { it.invoiceNumber == originalInvoiceNumber }?.type
                            ?: root.optJSONArray("invoices")?.let { invoices ->
                                (0 until invoices.length())
                                    .mapNotNull { invoices.optJSONObject(it) }
                                    .firstOrNull {
                                        it.optString("invoiceNumber") == originalInvoiceNumber
                                    }?.optString("type")
                            }
                        when (originalInvoiceType) {
                            "فروش" -> setOf("برگشت_دریافت_از_مشتری")
                            "برگشت_خرید" -> setOf("برگشت_دریافت_از_تأمین_کننده")
                            "خرید" -> setOf("برگشت_پرداخت_به_تأمین_کننده")
                            "برگشت_فروش" -> setOf("برگشت_پرداخت_به_مشتری")
                            else -> emptySet()
                        }
                    }
                    else -> emptySet()
                }

                require(originalAmount == reversal.optLong("amount", Long.MAX_VALUE)) {
                    "بازیابی متوقف شد: مبلغ برگشت با تراکنش اصلی مطابقت ندارد."
                }
                require(reversal.optString("type") in expectedReversalTypes) {
                    "بازیابی متوقف شد: نوع اثر برگشت با نوع تراکنش اصلی مطابقت ندارد."
                }
                require(
                    reversal.optString("referenceInvoiceNumber") == originalInvoiceNumber &&
                        reversal.optString("paymentMethod") == originalPaymentMethod &&
                        reversal.optString("trackingNumber") == originalTrackingNumber &&
                        jsonId(reversal, "customerId") == originalCustomerId &&
                        jsonId(reversal, "bankAccountId") == originalBankAccountId &&
                        jsonId(reversal, "toBankAccountId") == originalDestinationAccountId &&
                        (!reversal.has("invoicePaymentId") || reversal.isNull("invoicePaymentId"))
                ) {
                    "بازیابی متوقف شد: پیوند طرف‌حساب، حساب یا پرداخت برگشت با رویداد اصلی مطابقت ندارد."
                }
                val alreadyReversed = existingTransactionsForReversal.firstOrNull {
                    it.reversalOfTransactionId == originalId
                }
                require(alreadyReversed == null || alreadyReversed.id == reversalId) {
                    "بازیابی متوقف شد: تراکنش اصلی در دستگاه قبلاً برگشت متفاوتی دارد."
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

        // Validate child-to-parent links before any restore writes. These checks
        // run inside the same transaction that reads the device snapshot and applies inserts.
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

        fun validateOptionalParentReferences(
            childKey: String,
            parentKey: String,
            foreignKey: String,
            existingParentIds: Set<Long>
        ) {
            if (!root.has(childKey)) return
            val children = root.optJSONArray(childKey)
                ?: throw IllegalArgumentException("بازیابی متوقف شد: ساختار بخش «$childKey» معتبر نیست.")
            val availableParentIds = existingParentIds.toMutableSet()
            root.optJSONArray(parentKey)?.let { incomingParents ->
                for (index in 0 until incomingParents.length()) {
                    val parent = incomingParents.optJSONObject(index) ?: continue
                    val parentId = parent.optLong("id", 0L)
                    if (parentId > 0L) availableParentIds.add(parentId)
                }
            }
            for (index in 0 until children.length()) {
                val child = children.optJSONObject(index)
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: یک رکورد در بخش «$childKey» معتبر نیست.")
                if (!child.has(foreignKey) || child.isNull(foreignKey)) continue
                val parentId = child.optLong(foreignKey, 0L)
                require(parentId > 0L && parentId in availableParentIds) {
                    "بازیابی متوقف شد: پیوند اختیاری یادداشت در بخش «$childKey» به رکورد معتبر «$parentKey» اشاره نمی‌کند. هیچ اطلاعاتی تغییر نکرد."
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
        val existingInvoiceIds = (currentData["invoices"] as? List<Invoice> ?: emptyList()).mapTo(HashSet()) { it.id }
        @Suppress("UNCHECKED_CAST")
        val existingInvoiceItemIds = (currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()).mapTo(HashSet()) { it.id }
        @Suppress("UNCHECKED_CAST")
        val existingShortageLayerIds = (currentData["negative_stock_shortage_layers"] as? List<NegativeStockShortageLayerEntity> ?: emptyList()).mapTo(HashSet()) { it.id }

        validateParentReferences(
            childKey = "negative_stock_shortage_layers",
            parentKey = "invoices",
            foreignKey = "sourceInvoiceId",
            existingParentIds = existingInvoiceIds
        )
        validateParentReferences(
            childKey = "negative_stock_shortage_layers",
            parentKey = "invoice_items",
            foreignKey = "sourceInvoiceItemId",
            existingParentIds = existingInvoiceItemIds
        )
        validateParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "negative_stock_shortage_layers",
            foreignKey = "shortageLayerId",
            existingParentIds = existingShortageLayerIds
        )
        validateParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "invoices",
            foreignKey = "sourceInvoiceId",
            existingParentIds = existingInvoiceIds
        )
        validateParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "invoice_items",
            foreignKey = "sourceInvoiceItemId",
            existingParentIds = existingInvoiceItemIds
        )
        validateParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "invoices",
            foreignKey = "purchaseInvoiceId",
            existingParentIds = existingInvoiceIds
        )
        validateParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "invoice_items",
            foreignKey = "purchaseInvoiceItemId",
            existingParentIds = existingInvoiceItemIds
        )
        validateOptionalParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "invoices",
            foreignKey = "sourceReturnInvoiceId",
            existingParentIds = existingInvoiceIds
        )
        validateOptionalParentReferences(
            childKey = "negative_stock_cost_allocations",
            parentKey = "invoice_items",
            foreignKey = "sourceReturnInvoiceItemId",
            existingParentIds = existingInvoiceItemIds
        )

        @Suppress("UNCHECKED_CAST")
        validateParentReferences(
            childKey = "inventory_valuation_entries",
            parentKey = "products",
            foreignKey = "productId",
            existingParentIds = (currentData["products"] as? List<Product> ?: emptyList()).mapTo(HashSet()) { it.id }
        )
        @Suppress("UNCHECKED_CAST")
        validateOptionalParentReferences(
            childKey = "inventory_valuation_entries",
            parentKey = "stock_movements",
            foreignKey = "stockMovementId",
            existingParentIds = (currentData["stock_movements"] as? List<StockMovement> ?: emptyList()).mapTo(HashSet()) { it.id }
        )
        validateOptionalParentReferences(
            childKey = "inventory_valuation_entries",
            parentKey = "invoices",
            foreignKey = "sourceInvoiceId",
            existingParentIds = existingInvoiceIds
        )
        validateOptionalParentReferences(
            childKey = "inventory_valuation_entries",
            parentKey = "invoice_items",
            foreignKey = "sourceInvoiceItemId",
            existingParentIds = existingInvoiceItemIds
        )
        validateOptionalParentReferences(
            childKey = "inventory_valuation_entries",
            parentKey = "negative_stock_cost_allocations",
            foreignKey = "sourceAllocationId",
            existingParentIds = (currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity> ?: emptyList()).mapTo(HashSet()) { it.id }
        )
        validateOptionalParentReferences(
            childKey = "inventory_valuation_entries",
            parentKey = "inventory_valuation_entries",
            foreignKey = "reversesEntryId",
            existingParentIds = (currentData["inventory_valuation_entries"] as? List<InventoryValuationEntry> ?: emptyList()).mapTo(HashSet()) { it.id }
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
        @Suppress("UNCHECKED_CAST")
        validateOptionalParentReferences(
            childKey = "notes",
            parentKey = "customers",
            foreignKey = "customerId",
            existingParentIds = (currentData["customers"] as? List<Customer> ?: emptyList())
                .mapTo(HashSet()) { it.id }
        )
        @Suppress("UNCHECKED_CAST")
        validateOptionalParentReferences(
            childKey = "notes",
            parentKey = "invoices",
            foreignKey = "invoiceId",
            existingParentIds = (currentData["invoices"] as? List<Invoice> ?: emptyList())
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
                old.bankName != incoming.optString("bankName", old.bankName) ||
                old.accountNumber != incoming.optString("accountNumber", old.accountNumber) ||
                old.cardNumber != incoming.optString("cardNumber", old.cardNumber)
        }
        @Suppress("UNCHECKED_CAST")
        check("customers", currentData["customers"] as? List<Customer> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.name != incoming.optString("name", old.name) ||
                old.phone != incoming.optString("phone", old.phone) ||
                old.code != incoming.optString("code", old.code) ||
                old.type != incoming.optString("type", old.type)
        }
        @Suppress("UNCHECKED_CAST")
        check("products", currentData["products"] as? List<Product> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.name != incoming.optString("name", old.name) ||
                old.code != incoming.optString("code", old.code) ||
                old.barcode != incoming.optString("barcode", old.barcode) ||
                old.unit != incoming.optString("unit", old.unit) ||
                old.isService != incoming.optBoolean("isService", old.isService)
        }
        @Suppress("UNCHECKED_CAST")
        check("cheques", currentData["cheques"] as? List<Cheque> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            fun optionalLong(field: String, current: Long?): Long? =
                if (!incoming.has(field)) current
                else if (incoming.isNull(field)) null
                else incoming.optLong(field, 0L).takeIf { it > 0L }

            old.chequeNumber != incoming.optString("chequeNumber", old.chequeNumber) ||
                old.amount != incoming.optLong("amount", old.amount) ||
                old.type != incoming.optString("type", old.type) ||
                old.bankName != incoming.optString("bankName", old.bankName) ||
                old.branchName != incoming.optString("branchName", old.branchName) ||
                old.drawerName != incoming.optString("drawerName", old.drawerName) ||
                old.issueDateShamsi != incoming.optString("issueDateShamsi", old.issueDateShamsi) ||
                old.status != incoming.optString("status", old.status) ||
                old.dueDateShamsi != incoming.optString("dueDateShamsi", old.dueDateShamsi) ||
                old.customerId != optionalLong("customerId", old.customerId) ||
                old.customerName != incoming.optString("customerName", old.customerName) ||
                old.invoiceNumber != incoming.optString("invoiceNumber", old.invoiceNumber) ||
                old.invoiceId != optionalLong("invoiceId", old.invoiceId) ||
                old.depositedBankAccountId != optionalLong("depositedBankAccountId", old.depositedBankAccountId) ||
                old.chequeBookId != optionalLong("chequeBookId", old.chequeBookId) ||
                old.clearedDateShamsi != incoming.optString("clearedDateShamsi", old.clearedDateShamsi) ||
                old.notes != incoming.optString("notes", old.notes) ||
                old.timestamp != incoming.optLong("timestamp", old.timestamp) ||
                old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi) ||
                old.transferredToName != incoming.optString("transferredToName", old.transferredToName) ||
                old.transferredDateShamsi != incoming.optString("transferredDateShamsi", old.transferredDateShamsi) ||
                old.transferNotes != incoming.optString("transferNotes", old.transferNotes)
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
                old.totalLeaves != incoming.optInt("totalLeaves", old.totalLeaves) ||
                old.voidedLeafNumbers != incoming.optString("voidedLeafNumbers", old.voidedLeafNumbers)
        }
        @Suppress("UNCHECKED_CAST")
        check("loans", currentData["loans"] as? List<Loan> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.loanName != incoming.optString("loanName") ||
                old.bankName != incoming.optString("bankName") ||
                old.totalAmount != incoming.optLong("totalAmount", 0L)
        }
        check("notes", currentData["notes"] as? List<Note> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.title != incoming.optString("title") ||
                old.content != incoming.optString("content") ||
                old.dateShamsi != incoming.optString("dateShamsi") ||
                old.dueDateShamsi != incoming.optString("dueDateShamsi") ||
                old.customerId != incoming.optLong("customerId", 0L).takeIf { it > 0L } ||
                old.invoiceId != incoming.optLong("invoiceId", 0L).takeIf { it > 0L }
        }

        @Suppress("UNCHECKED_CAST")
        val existingInvoices = currentData["invoices"] as? List<Invoice> ?: emptyList()
        val existingInvoicesById = existingInvoices.associateBy { it.id }
        val existingInvoicesByNumber = existingInvoices.associateBy { it.invoiceNumber }
        root.optJSONArray("invoices")?.let { array ->
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index) ?: continue
                val incomingId = incoming.optLong("id", 0L)
                val incomingNumber = incoming.optString("invoiceNumber")
                val sameId = existingInvoicesById[incomingId]
                require(sameId == null || sameId.invoiceNumber == incomingNumber) {
                    "بازیابی متوقف شد: شناسهٔ فاکتور با شماره فاکتور دیگری در دستگاه تداخل دارد. اطلاعات فعلی حفظ شد."
                }

                // A different device may have assigned a different primary key to the
                // same invoice. Match by the unique invoice number only when the supplied
                // financial header agrees with the local document; never overwrite it.
                val sameNumberInvoice = existingInvoicesByNumber[incomingNumber]
                if (sameNumberInvoice != null && sameNumberInvoice.id != incomingId) {
                    val compatibleHeader =
                        incoming.optString("type", sameNumberInvoice.type) == sameNumberInvoice.type &&
                            incoming.optString("status", sameNumberInvoice.status) == sameNumberInvoice.status &&
                            incoming.optLong("subtotal", sameNumberInvoice.subtotal) == sameNumberInvoice.subtotal &&
                            incoming.optLong("discountAmount", sameNumberInvoice.discountAmount) == sameNumberInvoice.discountAmount &&
                            incoming.optLong("taxAmount", sameNumberInvoice.taxAmount) == sameNumberInvoice.taxAmount &&
                            incoming.optLong("finalTotal", sameNumberInvoice.finalTotal) == sameNumberInvoice.finalTotal &&
                            incoming.optLong("paidAmount", sameNumberInvoice.paidAmount) == sameNumberInvoice.paidAmount &&
                            incoming.optLong("remainingBalance", sameNumberInvoice.remainingBalance) == sameNumberInvoice.remainingBalance &&
                            (!incoming.has("dateShamsi") || incoming.optString("dateShamsi") == sameNumberInvoice.dateShamsi) &&
                            (!incoming.has("customerName") || incoming.optString("customerName") == sameNumberInvoice.customerName)
                    require(compatibleHeader) {
                        "بازیابی متوقف شد: شماره فاکتور در دستگاه با شناسهٔ دیگری و اطلاعات مالی متفاوت ثبت شده است. اطلاعات فعلی حفظ شد."
                    }
                }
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
            val incomingLineNetExact = if (!incoming.has("purchaseLineNetValueExact")) {
                old.purchaseLineNetValueExact
            } else if (incoming.isNull("purchaseLineNetValueExact")) null
            else incoming.optString("purchaseLineNetValueExact")
            val incomingUnitCostExact = if (!incoming.has("purchaseUnitCostExact")) {
                old.purchaseUnitCostExact
            } else if (incoming.isNull("purchaseUnitCostExact")) null
            else incoming.optString("purchaseUnitCostExact")
            (oldNumber != null && newNumber != null && oldNumber != newNumber) ||
                old.productId != incoming.optLong("productId", old.productId) ||
                old.productName != incoming.optString("productName", old.productName) ||
                old.unit != incoming.optString("unit", old.unit) ||
                old.quantity != incoming.optDouble("quantity", old.quantity) ||
                old.unitPrice != incoming.optLong("unitPrice", old.unitPrice) ||
                old.purchaseUnitCost != incomingPurchaseCost ||
                old.purchaseLineNetValueExact != incomingLineNetExact ||
                old.purchaseUnitCostExact != incomingUnitCostExact ||
                old.costSnapshotStatus != incoming.optString("costSnapshotStatus", old.costSnapshotStatus) ||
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
            val incomingReversalOfTransactionId = if (!incoming.has("reversalOfTransactionId")) {
                old.reversalOfTransactionId
            } else if (incoming.isNull("reversalOfTransactionId")) {
                null
            } else {
                incoming.optLong("reversalOfTransactionId", 0L).takeIf { it > 0L }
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
                old.reversalOfTransactionId != incomingReversalOfTransactionId ||
                old.category != incoming.optString("category", old.category) ||
                old.description != incoming.optString("description", old.description) ||
                old.timestamp != incoming.optLong("timestamp", old.timestamp) ||
                old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi)
        }
        @Suppress("UNCHECKED_CAST")
        check("stock_movements", currentData["stock_movements"] as? List<StockMovement> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val incomingPreviousCost = if (incoming.has("previousPurchaseUnitCost")) {
                if (incoming.isNull("previousPurchaseUnitCost")) null
                else incoming.optLong("previousPurchaseUnitCost")
            } else old.previousPurchaseUnitCost
            val incomingNewCost = if (incoming.has("newPurchaseUnitCost")) {
                if (incoming.isNull("newPurchaseUnitCost")) null
                else incoming.optLong("newPurchaseUnitCost")
            } else old.newPurchaseUnitCost

            old.productId != incoming.optLong("productId", old.productId) ||
                old.productName != incoming.optString("productName", old.productName) ||
                old.type != incoming.optString("type", old.type) ||
                old.quantity != incoming.optDouble("quantity", old.quantity) ||
                old.previousStock != incoming.optDouble("previousStock", old.previousStock) ||
                old.newStock != incoming.optDouble("newStock", old.newStock) ||
                old.unitPrice != incoming.optLong("unitPrice", old.unitPrice) ||
                old.previousPurchaseUnitCost != incomingPreviousCost ||
                old.newPurchaseUnitCost != incomingNewCost ||
                old.referenceInvoiceNumber != incoming.optString("referenceInvoiceNumber", old.referenceInvoiceNumber) ||
                old.reason != incoming.optString("reason", old.reason) ||
                old.timestamp != incoming.optLong("timestamp", old.timestamp) ||
                old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi)
        }
        @Suppress("UNCHECKED_CAST")
        check("loan_installments", currentData["loan_installments"] as? List<LoanInstallment> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val incomingPaidAt = if (!incoming.has("paidAt")) old.paidAt
                else if (incoming.isNull("paidAt")) null else incoming.optLong("paidAt")
            old.loanId != incoming.optLong("loanId", old.loanId) ||
                old.dueDateShamsi != incoming.optString("dueDateShamsi", old.dueDateShamsi) ||
                old.amount != incoming.optLong("amount", old.amount) ||
                old.isPaid != incoming.optBoolean("isPaid", old.isPaid) ||
                old.paidAt != incomingPaidAt ||
                old.notes != incoming.optString("notes", old.notes)
        }
        @Suppress("UNCHECKED_CAST")
        check("audit_logs", currentData["audit_logs"] as? List<AuditLog> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            val incomingEntityId = if (!incoming.has("entityId")) old.entityId
                else if (incoming.isNull("entityId")) null else incoming.optLong("entityId")
            old.action != incoming.optString("action", old.action) ||
                old.entityType != incoming.optString("entityType", old.entityType) ||
                old.entityId != incomingEntityId ||
                old.description != incoming.optString("description", old.description) ||
                old.timestamp != incoming.optLong("timestamp", old.timestamp) ||
                old.dateShamsi != incoming.optString("dateShamsi", old.dateShamsi)
        }

        // Validate accounting semantics, not just row IDs: every layer must belong to
        // a finalized sale line, every receipt allocation to a finalized purchase line,
        // and each layer's open quantity must reconcile to its append-only ledger.
        run {
            val invoiceFacts = mutableMapOf<Long, Pair<String, String>>()
            val invoiceTimestamps = mutableMapOf<Long, Long>()
            (currentData["invoices"] as? List<Invoice> ?: emptyList()).forEach {
                invoiceFacts[it.id] = it.type to it.status
                invoiceTimestamps[it.id] = it.timestamp
            }
            root.optJSONArray("invoices")?.let { array ->
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optLong("id", 0L)
                    if (id > 0L) {
                        invoiceFacts[id] = obj.optString("type") to obj.optString("status", "قطعی")
                        invoiceTimestamps[id] = obj.optLong("timestamp", 0L)
                    }
                }
            }

            data class ItemFact(val invoiceId: Long, val productId: Long, val sourceInvoiceItemId: Long?)
            val itemFacts = mutableMapOf<Long, ItemFact>()
            (currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()).forEach {
                itemFacts[it.id] = ItemFact(it.invoiceId, it.productId, it.sourceInvoiceItemId)
            }
            root.optJSONArray("invoice_items")?.let { array ->
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optLong("id", 0L)
                    if (id > 0L) itemFacts[id] = ItemFact(
                        obj.optLong("invoiceId", 0L),
                        obj.optLong("productId", 0L),
                        if (obj.has("sourceInvoiceItemId") && !obj.isNull("sourceInvoiceItemId")) obj.optLong("sourceInvoiceItemId") else null
                    )
                }
            }

            fun decimal(value: String, field: String): java.math.BigDecimal {
                val parsed = value.toBigDecimalOrNull()
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: مقدار اعشاری «$field» معتبر نیست.")
                require(parsed.signum() >= 0) { "بازیابی متوقف شد: مقدار «$field» نمی‌تواند منفی باشد." }
                return parsed
            }

            data class LayerFact(
                val id: Long, val productId: Long, val invoiceId: Long, val itemId: Long,
                val createdAt: Long, val original: java.math.BigDecimal,
                val returned: java.math.BigDecimal, val open: java.math.BigDecimal,
                val provisionalCost: Long
            )
            val layerFacts = mutableMapOf<Long, LayerFact>()
            val layerIdBySourceItem = mutableMapOf<Long, Long>()
            (currentData["negative_stock_shortage_layers"] as? List<NegativeStockShortageLayerEntity> ?: emptyList()).forEach {
                layerFacts[it.id] = LayerFact(
                    it.id, it.productId, it.sourceInvoiceId, it.sourceInvoiceItemId, it.createdAt,
                    decimal(it.originalQuantity, "originalQuantity"), decimal(it.returnedQuantity, "returnedQuantity"),
                    decimal(it.openQuantity, "openQuantity"), it.provisionalUnitCost
                )
                layerIdBySourceItem[it.sourceInvoiceItemId] = it.id
            }
            root.optJSONArray("negative_stock_shortage_layers")?.let { array ->
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optLong("id", 0L)
                    val productId = obj.optLong("productId", 0L)
                    val invoiceId = obj.optLong("sourceInvoiceId", 0L)
                    val itemId = obj.optLong("sourceInvoiceItemId", 0L)
                    val createdAt = obj.optLong("createdAt", 0L)
                    val original = decimal(obj.optString("originalQuantity"), "originalQuantity")
                    val returned = decimal(obj.optString("returnedQuantity", "0"), "returnedQuantity")
                    val open = decimal(obj.optString("openQuantity"), "openQuantity")
                    require(id > 0L && productId > 0L && original.signum() > 0 &&
                        returned <= original && open <= original.subtract(returned) &&
                        obj.optLong("provisionalUnitCost", -1L) >= 0L) {
                        "بازیابی متوقف شد: اطلاعات لایه کسری ناقص یا ناسازگار است."
                    }
                    val priorLayerId = layerIdBySourceItem[itemId]
                    require(priorLayerId == null || priorLayerId == id) {
                        "بازیابی متوقف شد: برای یک ردیف فروش بیش از یک لایه کسری ثبت شده است."
                    }
                    layerIdBySourceItem[itemId] = id
                    require(invoiceFacts[invoiceId] == ("فروش" to "قطعی") &&
                        invoiceTimestamps[invoiceId] == createdAt) {
                        "بازیابی متوقف شد: لایه کسری به فاکتور فروش قطعی یا زمان ثبت نادرست متصل است."
                    }
                    val item = itemFacts[itemId]
                    require(item != null && item.invoiceId == invoiceId && item.productId == productId) {
                        "بازیابی متوقف شد: ردیف مبدأ لایه کسری با فاکتور یا کالا تطبیق ندارد."
                    }
                    layerFacts[id] = LayerFact(
                        id, productId, invoiceId, itemId, createdAt, original, returned, open,
                        obj.optLong("provisionalUnitCost", -1L)
                    )
                }
            }

            data class EntryFact(
                val id: Long, val key: String, val type: String, val layerId: Long,
                val productId: Long, val sourceInvoiceId: Long, val sourceItemId: Long,
                val purchaseInvoiceId: Long, val purchaseItemId: Long,
                val quantity: java.math.BigDecimal, val provisionalCost: Long, val actualCost: Long,
                val adjustment: Long, val reversesId: Long?, val returnInvoiceId: Long?,
                val returnItemId: Long?, val createdAt: Long
            )
            val entriesByKey = linkedMapOf<String, EntryFact>()
            (currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity> ?: emptyList()).forEach {
                entriesByKey[it.idempotencyKey] = EntryFact(
                    it.id, it.idempotencyKey, it.entryType, it.shortageLayerId,
                    it.productId, it.sourceInvoiceId, it.sourceInvoiceItemId, it.purchaseInvoiceId, it.purchaseInvoiceItemId,
                    decimal(it.allocatedQuantity, "allocatedQuantity"), it.provisionalUnitCost,
                    it.actualUnitCost, it.adjustmentAmount, it.reversesAllocationId,
                    it.sourceReturnInvoiceId, it.sourceReturnInvoiceItemId, it.createdAt
                )
            }
            root.optJSONArray("negative_stock_cost_allocations")?.let { array ->
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val fact = EntryFact(
                        obj.optLong("id", 0L), obj.optString("idempotencyKey"), obj.optString("entryType"),
                        obj.optLong("shortageLayerId", 0L), obj.optLong("productId", 0L),
                        obj.optLong("sourceInvoiceId", 0L), obj.optLong("sourceInvoiceItemId", 0L),
                        obj.optLong("purchaseInvoiceId", 0L),
                        obj.optLong("purchaseInvoiceItemId", 0L),
                        decimal(obj.optString("allocatedQuantity"), "allocatedQuantity"),
                        obj.optLong("provisionalUnitCost", -1L), obj.optLong("actualUnitCost", -1L),
                        obj.optLong("adjustmentAmount", 0L),
                        if (obj.has("reversesAllocationId") && !obj.isNull("reversesAllocationId")) obj.optLong("reversesAllocationId") else null,
                        if (obj.has("sourceReturnInvoiceId") && !obj.isNull("sourceReturnInvoiceId")) obj.optLong("sourceReturnInvoiceId") else null,
                        if (obj.has("sourceReturnInvoiceItemId") && !obj.isNull("sourceReturnInvoiceItemId")) obj.optLong("sourceReturnInvoiceItemId") else null,
                        obj.optLong("createdAt", 0L)
                    )
                    require(fact.id > 0L && fact.key.isNotBlank() && fact.quantity.signum() > 0 &&
                        fact.provisionalCost >= 0L && fact.actualCost >= 0L) {
                        "بازیابی متوقف شد: رکورد تخصیص بهای تمام‌شده ناقص است."
                    }
                    val layer = layerFacts[fact.layerId]
                    require(layer != null && layer.invoiceId == fact.sourceInvoiceId &&
                        layer.itemId == fact.sourceItemId && layer.productId == fact.productId &&
                        layer.provisionalCost == fact.provisionalCost) {
                        "بازیابی متوقف شد: تخصیص به لایه کسری یا ردیف فروش نادرست متصل است."
                    }
                    require(invoiceFacts[fact.purchaseInvoiceId] == ("خرید" to "قطعی") &&
                        (fact.type != "ALLOCATION" ||
                            invoiceTimestamps[fact.purchaseInvoiceId] == fact.createdAt)) {
                        "بازیابی متوقف شد: تخصیص به فاکتور خرید قطعی یا زمان ثبت نادرست متصل است."
                    }
                    val eventOrder = compareValues(layer.createdAt, fact.createdAt)
                        .takeIf { it != 0 }
                        ?: compareValues(layer.invoiceId, fact.purchaseInvoiceId).takeIf { it != 0 }
                        ?: compareValues(layer.itemId, fact.purchaseItemId)
                    require(eventOrder < 0) {
                        "بازیابی متوقف شد: خرید تخصیص‌دهنده پیش از لایه کسری ثبت شده است."
                    }
                    val purchaseItem = itemFacts[fact.purchaseItemId]
                    require(purchaseItem != null && purchaseItem.invoiceId == fact.purchaseInvoiceId && purchaseItem.productId == layer.productId) {
                        "بازیابی متوقف شد: ردیف خرید تخصیص با کالا یا فاکتور خرید تطبیق ندارد."
                    }
                    when (fact.type) {
                        "ALLOCATION" -> require(fact.reversesId == null && fact.returnInvoiceId == null && fact.returnItemId == null) {
                            "بازیابی متوقف شد: رکورد تخصیص اولیه دارای اطلاعات برگشت غیرمجاز است."
                        }
                        "REVERSAL" -> {
                            require(fact.reversesId != null && fact.returnInvoiceId != null && fact.returnItemId != null) {
                                "بازیابی متوقف شد: رکورد معکوس‌سازی تخصیص فاقد پیوند برگشت فروش است."
                            }
                            require(invoiceFacts[fact.returnInvoiceId] == ("برگشت_فروش" to "قطعی") &&
                                invoiceTimestamps[fact.returnInvoiceId] == fact.createdAt) {
                                "بازیابی متوقف شد: معکوس‌سازی به فاکتور برگشت فروش قطعی یا زمان ثبت نادرست متصل است."
                            }
                            val returnEventOrder = compareValues(layer.createdAt, fact.createdAt)
                                .takeIf { it != 0 }
                                ?: compareValues(layer.invoiceId, fact.returnInvoiceId).takeIf { it != 0 }
                                ?: compareValues(layer.itemId, fact.returnItemId!!)
                            require(returnEventOrder < 0) {
                                "بازیابی متوقف شد: برگشت فروش پیش از فاکتور مبدأ ثبت شده است."
                            }
                            val returnItem = itemFacts[fact.returnItemId]
                            require(returnItem != null && returnItem.invoiceId == fact.returnInvoiceId &&
                                returnItem.productId == layer.productId && returnItem.sourceInvoiceItemId == fact.sourceItemId) {
                                "بازیابی متوقف شد: ردیف برگشت فروش با کالا یا فاکتور برگشت تطبیق ندارد."
                            }
                        }
                        else -> throw IllegalArgumentException("بازیابی متوقف شد: نوع رکورد تخصیص ناشناخته است.")
                    }
                    val previous = entriesByKey[fact.key]
                    if (previous != null) {
                        require(previous == fact) {
                            "بازیابی متوقف شد: کلید تخصیص با داده‌های متفاوت تکرار شده است."
                        }
                    } else entriesByKey[fact.key] = fact
                }
            }

            val entries = entriesByKey.values.toList()
            val allocationById = entries.filter { it.type == "ALLOCATION" }.associateBy { it.id }
            val reversedByAllocation = entries.filter { it.type == "REVERSAL" }
                .groupBy { it.reversesId }
            val allocationPairs = HashSet<String>()
            allocationById.values.forEach { allocation ->
                val pairKey = allocation.purchaseItemId.toString() + ":" + allocation.layerId
                require(allocationPairs.add(pairKey)) {
                    "بازیابی متوقف شد: یک ردیف خرید بیش از یک بار به همان لایه کسری تخصیص یافته است."
                }
            }

            // Preserve compatibility with legacy backups whose amounts were rounded
            // independently per allocation, while accepting the newer cumulative-per-layer
            // ledger where each entry is the residual needed to keep the layer total exact.
            var legacyRoundingValid = true
            allocationById.values.forEach { allocation ->
                val unitDifference = java.math.BigDecimal.valueOf(allocation.actualCost)
                    .subtract(java.math.BigDecimal.valueOf(allocation.provisionalCost))
                val expectedAllocationAdjustment = unitDifference.multiply(allocation.quantity)
                    .setScale(0, java.math.RoundingMode.HALF_UP)
                    .longValueExact()
                if (allocation.adjustment != expectedAllocationAdjustment) {
                    legacyRoundingValid = false
                }
            }

            reversedByAllocation.forEach { (allocationId, reversals) ->
                val original = allocationById[allocationId]
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: رکورد معکوس‌سازی به تخصیص اولیه موجود متصل نیست.")
                require(reversals.all { reversal ->
                    val eventOrder = compareValues(original.createdAt, reversal.createdAt)
                        .takeIf { it != 0 }
                        ?: compareValues(original.purchaseInvoiceId, reversal.returnInvoiceId ?: 0L).takeIf { it != 0 }
                        ?: compareValues(original.purchaseItemId, reversal.returnItemId ?: 0L)
                    eventOrder < 0
                }) {
                    "بازیابی متوقف شد: برگشت فروش پیش از خرید پوشش‌دهنده کسری ثبت شده است."
                }
                val reversed = reversals.fold(java.math.BigDecimal.ZERO) { total, entry -> total.add(entry.quantity) }
                require(reversed <= original.quantity) {
                    "بازیابی متوقف شد: مقدار معکوس‌سازی از مقدار تخصیص اولیه بیشتر است."
                }
                require(reversals.all {
                    it.layerId == original.layerId &&
                        it.sourceInvoiceId == original.sourceInvoiceId &&
                        it.sourceItemId == original.sourceItemId &&
                        it.purchaseInvoiceId == original.purchaseInvoiceId &&
                        it.purchaseItemId == original.purchaseItemId &&
                        it.provisionalCost == original.provisionalCost &&
                        it.actualCost == original.actualCost
                }) {
                    "بازیابی متوقف شد: رکورد معکوس‌سازی با تخصیص اولیه خود همخوانی ندارد."
                }
                val unitDifference = java.math.BigDecimal.valueOf(original.actualCost)
                    .subtract(java.math.BigDecimal.valueOf(original.provisionalCost))
                val expectedLegacyReversal = unitDifference.multiply(reversed)
                    .setScale(0, java.math.RoundingMode.HALF_UP)
                    .negate()
                val actualReversalAdjustment = reversals.fold(java.math.BigDecimal.ZERO) { total, entry ->
                    total.add(java.math.BigDecimal.valueOf(entry.adjustment))
                }
                if (actualReversalAdjustment.compareTo(expectedLegacyReversal) != 0) {
                    legacyRoundingValid = false
                }
            }

            val cumulativeRoundingValid = entries.groupBy { it.layerId }.all { (_, layerEntries) ->
                var exactNetAdjustment = java.math.BigDecimal.ZERO
                var postedNetAdjustment = java.math.BigDecimal.ZERO
                layerEntries.forEach { entry ->
                    val difference = java.math.BigDecimal.valueOf(entry.actualCost)
                        .subtract(java.math.BigDecimal.valueOf(entry.provisionalCost))
                    val exactDelta = difference.multiply(entry.quantity)
                    if (entry.type == "ALLOCATION") {
                        exactNetAdjustment = exactNetAdjustment.add(exactDelta)
                    } else {
                        exactNetAdjustment = exactNetAdjustment.subtract(exactDelta)
                    }
                    postedNetAdjustment = postedNetAdjustment.add(
                        java.math.BigDecimal.valueOf(entry.adjustment)
                    )
                }
                val roundedNetAdjustment = exactNetAdjustment.setScale(0, java.math.RoundingMode.HALF_UP)
                postedNetAdjustment.compareTo(roundedNetAdjustment) == 0
            }
            require(legacyRoundingValid || cumulativeRoundingValid) {
                "بازیابی متوقف شد: تعدیلات گردکردن دفتر FIFO با مقدار دقیق خالص لایه کسری همخوانی ندارد."
            }

            layerFacts.values.forEach { layer ->
                val netAllocated = entries.asSequence().filter { it.layerId == layer.id }
                    .fold(java.math.BigDecimal.ZERO) { total, entry ->
                        if (entry.type == "ALLOCATION") total.add(entry.quantity) else total.subtract(entry.quantity)
                    }
                require(netAllocated.signum() >= 0 && netAllocated <= layer.original) {
                    "بازیابی متوقف شد: مجموع تخصیص‌های لایه کسری از مقدار مجاز خارج شده است."
                }
                require(layer.original.subtract(layer.returned).subtract(netAllocated).compareTo(layer.open) == 0) {
                    "بازیابی متوقف شد: مانده باز لایه کسری با دفتر تخصیص‌ها همخوانی ندارد."
                }
            }
        }
        @Suppress("UNCHECKED_CAST")
        check("negative_stock_shortage_layers",
            currentData["negative_stock_shortage_layers"] as? List<NegativeStockShortageLayerEntity> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.productId != incoming.optLong("productId", 0L) ||
                old.sourceInvoiceId != incoming.optLong("sourceInvoiceId", 0L) ||
                old.sourceInvoiceItemId != incoming.optLong("sourceInvoiceItemId", 0L) ||
                old.originalQuantity != incoming.optString("originalQuantity") ||
                old.returnedQuantity != incoming.optString("returnedQuantity", "0") ||
                old.openQuantity != incoming.optString("openQuantity") ||
                old.provisionalUnitCost != incoming.optLong("provisionalUnitCost", 0L)
        }
        @Suppress("UNCHECKED_CAST")
        check("negative_stock_cost_allocations",
            currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.idempotencyKey != incoming.optString("idempotencyKey") ||
                old.entryType != incoming.optString("entryType") ||
                old.shortageLayerId != incoming.optLong("shortageLayerId", 0L) ||
                old.productId != incoming.optLong("productId", 0L) ||
                old.sourceInvoiceId != incoming.optLong("sourceInvoiceId", 0L) ||
                old.sourceInvoiceItemId != incoming.optLong("sourceInvoiceItemId", 0L) ||
                old.purchaseInvoiceId != incoming.optLong("purchaseInvoiceId", 0L) ||
                old.purchaseInvoiceItemId != incoming.optLong("purchaseInvoiceItemId", 0L) ||
                old.allocatedQuantity != incoming.optString("allocatedQuantity") ||
                old.provisionalUnitCost != incoming.optLong("provisionalUnitCost", 0L) ||
                old.actualUnitCost != incoming.optLong("actualUnitCost", 0L) ||
                old.adjustmentAmount != incoming.optLong("adjustmentAmount", 0L) ||
                old.createdAt != incoming.optLong("createdAt", old.createdAt) ||
                old.reversesAllocationId != jsonId(incoming, "reversesAllocationId") ||
                old.sourceReturnInvoiceId != jsonId(incoming, "sourceReturnInvoiceId") ||
                old.sourceReturnInvoiceItemId != jsonId(incoming, "sourceReturnInvoiceItemId")
        }
        @Suppress("UNCHECKED_CAST")
        check("inventory_valuation_entries",
            currentData["inventory_valuation_entries"] as? List<InventoryValuationEntry> ?: emptyList(),
            { it.id }, { it.optLong("id", 0L) }) { old, incoming ->
            old.idempotencyKey != incoming.optString("idempotencyKey") ||
                old.productId != incoming.optLong("productId", 0L) ||
                old.entryType != incoming.optString("entryType") ||
                old.quantityDelta != incoming.optString("quantityDelta") ||
                old.valueDelta != incoming.optString("valueDelta") ||
                old.costOfGoodsSoldDelta != incoming.optString("costOfGoodsSoldDelta") ||
                old.otherExpenseDelta != incoming.optString("otherExpenseDelta") ||
                old.resultingQuantity != incoming.optString("resultingQuantity") ||
                old.resultingValue != incoming.optString("resultingValue") ||
                old.valuationStatus != incoming.optString("valuationStatus") ||
                old.createdAt != incoming.optLong("createdAt", old.createdAt) ||
                old.documentDateShamsi != incoming.optString("documentDateShamsi", old.documentDateShamsi) ||
                old.calculationPolicyVersion != incoming.optInt("calculationPolicyVersion", old.calculationPolicyVersion) ||
                old.sourceInvoiceId != jsonId(incoming, "sourceInvoiceId") ||
                old.sourceInvoiceItemId != jsonId(incoming, "sourceInvoiceItemId") ||
                old.stockMovementId != jsonId(incoming, "stockMovementId") ||
                old.sourceAllocationId != jsonId(incoming, "sourceAllocationId") ||
                old.reversesEntryId != jsonId(incoming, "reversesEntryId")
        }

        // The business idempotency key is unique independently of the Room row ID.
        root.optJSONArray("negative_stock_cost_allocations")?.let { array ->
            val seenKeys = HashSet<String>()
            val existingKeys = (currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity>
                ?: emptyList()).associateBy { it.idempotencyKey }
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index)
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: رکورد تخصیص بهای تمام‌شده معتبر نیست.")
                val key = incoming.optString("idempotencyKey").trim()
                require(key.isNotEmpty() && seenKeys.add(key)) {
                    "بازیابی متوقف شد: کلید یکتای تخصیص در فایل پشتیبان خالی یا تکراری است."
                }
                val existing = existingKeys[key] ?: continue
                require(
                    existing.entryType == incoming.optString("entryType") &&
                        existing.shortageLayerId == incoming.optLong("shortageLayerId", 0L) &&
                        existing.productId == incoming.optLong("productId", 0L) &&
                        existing.sourceInvoiceId == incoming.optLong("sourceInvoiceId", 0L) &&
                        existing.sourceInvoiceItemId == incoming.optLong("sourceInvoiceItemId", 0L) &&
                        existing.purchaseInvoiceId == incoming.optLong("purchaseInvoiceId", 0L) &&
                        existing.purchaseInvoiceItemId == incoming.optLong("purchaseInvoiceItemId", 0L) &&
                        existing.allocatedQuantity == incoming.optString("allocatedQuantity") &&
                        existing.provisionalUnitCost == incoming.optLong("provisionalUnitCost", 0L) &&
                        existing.actualUnitCost == incoming.optLong("actualUnitCost", 0L) &&
                        existing.adjustmentAmount == incoming.optLong("adjustmentAmount", 0L) &&
                        existing.createdAt == incoming.optLong("createdAt", existing.createdAt) &&
                        existing.reversesAllocationId == jsonId(incoming, "reversesAllocationId") &&
                        existing.sourceReturnInvoiceId == jsonId(incoming, "sourceReturnInvoiceId") &&
                        existing.sourceReturnInvoiceItemId == jsonId(incoming, "sourceReturnInvoiceItemId")
                ) {
                    "بازیابی متوقف شد: کلید تخصیص قبلاً با اطلاعات متفاوتی ثبت شده است."
                }
            }
        }

        // Validate valuation journal links semantically before restore. Foreign keys
        // alone cannot ensure that a reversal belongs to the same product/source event,
        // nor that it reverses an earlier original entry rather than another reversal.
        root.optJSONArray("inventory_valuation_entries")?.let { array ->
            data class ValuationRef(
                val id: Long,
                val productId: Long,
                val createdAt: Long,
                val reversesEntryId: Long?,
                val entryType: String,
                val sourceInvoiceId: Long?,
                val sourceInvoiceItemId: Long?
            )
            val valuationRefsById = mutableMapOf<Long, ValuationRef>()
            (currentData["inventory_valuation_entries"] as? List<InventoryValuationEntry>
                ?: emptyList()).forEach { entry ->
                valuationRefsById[entry.id] = ValuationRef(
                    entry.id,
                    entry.productId,
                    entry.createdAt,
                    entry.reversesEntryId,
                    entry.entryType,
                    entry.sourceInvoiceId,
                    entry.sourceInvoiceItemId
                )
            }
            val incomingRowsById = (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { it.optLong("id", 0L) to it }
            }.filter { it.first > 0L }.toMap()
            val allocationProductById = mutableMapOf<Long, Long>()
            (currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity>
                ?: emptyList()).forEach { allocation ->
                allocationProductById[allocation.id] = allocation.productId
            }
            root.optJSONArray("negative_stock_cost_allocations")?.let { allocations ->
                for (index in 0 until allocations.length()) {
                    val allocation = allocations.optJSONObject(index) ?: continue
                    val allocationId = allocation.optLong("id", 0L)
                    if (allocationId > 0L) {
                        allocationProductById.putIfAbsent(
                            allocationId, allocation.optLong("productId", 0L)
                        )
                    }
                }
            }

            val invoiceItemFacts = mutableMapOf<Long, Pair<Long, Long>>()
            (currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()).forEach { item ->
                invoiceItemFacts[item.id] = item.invoiceId to item.productId
            }
            root.optJSONArray("invoice_items")?.let { items ->
                for (index in 0 until items.length()) {
                    val item = items.optJSONObject(index) ?: continue
                    val itemId = item.optLong("id", 0L)
                    if (itemId > 0L) {
                        invoiceItemFacts.putIfAbsent(
                            itemId, item.optLong("invoiceId", 0L) to item.optLong("productId", 0L)
                        )
                    }
                }
            }

            val movementProductById = mutableMapOf<Long, Long>()
            (currentData["stock_movements"] as? List<StockMovement> ?: emptyList()).forEach { movement ->
                movementProductById[movement.id] = movement.productId
            }
            root.optJSONArray("stock_movements")?.let { movements ->
                for (index in 0 until movements.length()) {
                    val movement = movements.optJSONObject(index) ?: continue
                    val movementId = movement.optLong("id", 0L)
                    if (movementId > 0L) {
                        movementProductById.putIfAbsent(
                            movementId, movement.optLong("productId", 0L)
                        )
                    }
                }
            }

            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index)
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: رکورد دفتر ارزش‌گذاری معتبر نیست.")
                val id = row.optLong("id", 0L)
                val productId = row.optLong("productId", 0L)
                require(id > 0L && productId > 0L) {
                    "بازیابی متوقف شد: شناسه رکورد یا کالای دفتر ارزش‌گذاری معتبر نیست."
                }

                val movementId = jsonId(row, "stockMovementId")
                if (movementId != null) {
                    require(movementProductById[movementId] == productId) {
                        "بازیابی متوقف شد: گردش انبار دفتر ارزش‌گذاری به کالای دیگری تعلق دارد."
                    }
                }
                val sourceItemId = jsonId(row, "sourceInvoiceItemId")
                if (sourceItemId != null) {
                    val sourceItem = invoiceItemFacts[sourceItemId]
                    require(sourceItem != null && sourceItem.second == productId) {
                        "بازیابی متوقف شد: ردیف مبدأ دفتر ارزش‌گذاری با کالای ثبت‌شده همخوانی ندارد."
                    }
                    val sourceInvoiceId = jsonId(row, "sourceInvoiceId")
                    require(sourceInvoiceId == null || sourceInvoiceId == sourceItem.first) {
                        "بازیابی متوقف شد: فاکتور و ردیف مبدأ دفتر ارزش‌گذاری به یک سند تعلق ندارند."
                    }
                }
                val allocationId = jsonId(row, "sourceAllocationId")
                if (allocationId != null) {
                    require(allocationProductById[allocationId] == productId) {
                        "بازیابی متوقف شد: تخصیص FIFO دفتر ارزش‌گذاری به کالای دیگری تعلق دارد."
                    }
                }

                val reversalId = jsonId(row, "reversesEntryId")
                if (reversalId != null) {
                    require(reversalId != id) {
                        "بازیابی متوقف شد: پیوند برگشت دفتر ارزش‌گذاری خودارجاع است."
                    }
                    val incomingOriginal = incomingRowsById[reversalId]
                    val original = valuationRefsById[reversalId] ?: incomingOriginal?.let { originalRow ->
                        ValuationRef(
                            originalRow.optLong("id", 0L),
                            originalRow.optLong("productId", 0L),
                            originalRow.optLong("createdAt", 0L),
                            jsonId(originalRow, "reversesEntryId"),
                            originalRow.optString("entryType"),
                            jsonId(originalRow, "sourceInvoiceId"),
                            jsonId(originalRow, "sourceInvoiceItemId")
                        )
                    }
                    require(original != null) {
                        "بازیابی متوقف شد: رویداد اصلی دفتر ارزش‌گذاری برای برگشت پیدا نشد."
                    }
                    val isInvoiceEffectReversal = row.optString("entryType") == "INVOICE_EFFECT_REVERSAL"
                    if (isInvoiceEffectReversal) {
                        require(
                            original.entryType != "INVOICE_EFFECT_REVERSAL" &&
                                original.sourceInvoiceId != null &&
                                original.sourceInvoiceItemId != null &&
                                original.sourceInvoiceId == jsonId(row, "sourceInvoiceId") &&
                                original.sourceInvoiceItemId == jsonId(row, "sourceInvoiceItemId")
                        ) {
                            "بازیابی متوقف شد: رویداد اصلاحی باید دقیقاً به همان رویداد برگشت‌خورده و ردیف مبدأ آن متصل باشد."
                        }
                    } else {
                        require(original.reversesEntryId == null) {
                            "بازیابی متوقف شد: برگشت عادی دفتر ارزش‌گذاری نمی‌تواند به یک رویداد برگشت دیگر متصل شود."
                        }
                    }
                    require(original.productId == productId) {
                        "بازیابی متوقف شد: برگشت دفتر ارزش‌گذاری به کالای متفاوتی متصل شده است."
                    }
                    require(
                        original.createdAt < row.optLong("createdAt", 0L) ||
                            (original.createdAt == row.optLong("createdAt", 0L) && original.id < id)
                    ) {
                        "بازیابی متوقف شد: رویداد برگشت دفتر ارزش‌گذاری پیش از رویداد اصلی ثبت شده است."
                    }
                }
                valuationRefsById.putIfAbsent(
                    id,
                    ValuationRef(
                        id,
                        productId,
                        row.optLong("createdAt", 0L),
                        reversalId,
                        row.optString("entryType"),
                        jsonId(row, "sourceInvoiceId"),
                        jsonId(row, "sourceInvoiceItemId")
                    )
                )
            }
        }

        root.optJSONArray("inventory_valuation_entries")?.let { array ->
            val seenKeys = HashSet<String>()
            val existingByKey = (currentData["inventory_valuation_entries"] as? List<InventoryValuationEntry>
                ?: emptyList()).associateBy { it.idempotencyKey }
            for (index in 0 until array.length()) {
                val incoming = array.optJSONObject(index)
                    ?: throw IllegalArgumentException("بازیابی متوقف شد: رکورد دفتر ارزش‌گذاری معتبر نیست.")
                val key = incoming.optString("idempotencyKey").trim()
                require(key.isNotEmpty() && seenKeys.add(key)) {
                    "بازیابی متوقف شد: کلید یکتای دفتر ارزش‌گذاری خالی یا تکراری است."
                }
                val existing = existingByKey[key] ?: continue
                require(
                    existing.productId == incoming.optLong("productId", 0L) &&
                        existing.entryType == incoming.optString("entryType") &&
                        existing.quantityDelta == incoming.optString("quantityDelta") &&
                        existing.valueDelta == incoming.optString("valueDelta") &&
                        existing.costOfGoodsSoldDelta == incoming.optString("costOfGoodsSoldDelta") &&
                        existing.otherExpenseDelta == incoming.optString("otherExpenseDelta") &&
                        existing.resultingQuantity == incoming.optString("resultingQuantity") &&
                        existing.resultingValue == incoming.optString("resultingValue") &&
                        existing.valuationStatus == incoming.optString("valuationStatus") &&
                        existing.createdAt == incoming.optLong("createdAt", existing.createdAt) &&
                        existing.documentDateShamsi == incoming.optString("documentDateShamsi", existing.documentDateShamsi) &&
                        existing.calculationPolicyVersion == incoming.optInt("calculationPolicyVersion", existing.calculationPolicyVersion) &&
                        existing.stockMovementId == jsonId(incoming, "stockMovementId") &&
                        existing.sourceInvoiceId == jsonId(incoming, "sourceInvoiceId") &&
                        existing.sourceInvoiceItemId == jsonId(incoming, "sourceInvoiceItemId") &&
                        existing.sourceAllocationId == jsonId(incoming, "sourceAllocationId") &&
                        existing.reversesEntryId == jsonId(incoming, "reversesEntryId")
                ) {
                    "بازیابی متوقف شد: کلید دفتر ارزش‌گذاری قبلاً با محتوای متفاوتی ثبت شده است."
                }
            }
        }
    }

    suspend fun restoreBackupFromJson(jsonString: String, repository: BusinessRepository): Boolean =
        restoreBackupFromJsonInternal(jsonString, repository, null)

    /**
     * Test-only diagnostic entry point. Production callers keep the Boolean contract,
     * while regression tests can inspect why a valid-looking backup was rejected.
     */
    internal suspend fun restoreBackupFromJsonWithDiagnostics(
        jsonString: String,
        repository: BusinessRepository,
        onFailure: (Exception) -> Unit
    ): Boolean = restoreBackupFromJsonInternal(jsonString, repository, onFailure)

    private suspend fun restoreBackupFromJsonInternal(
        jsonString: String,
        repository: BusinessRepository,
        onFailure: ((Exception) -> Unit)?
    ): Boolean {
        return try {
            val root = JSONObject(jsonString)

            // Backward compatibility: old v1-v6 backups are supported. Partial legacy
            // payloads without a version remain accepted for existing import workflows.
            // Reject malformed or future versions before opening the write transaction.
            if (root.has("version")) {
                val backupVersionValue = root.opt("version")
                require(backupVersionValue is Number) {
                    "بازیابی متوقف شد: نسخه فایل پشتیبان معتبر نیست."
                }
                val backupVersion = (backupVersionValue as Number).toDouble()
                require(
                    backupVersion.isFinite() &&
                        backupVersion % 1.0 == 0.0 &&
                        backupVersion in 1.0..6.0
                ) {
                    "بازیابی متوقف شد: نسخه فایل پشتیبان پشتیبانی نمی‌شود."
                }
            }
            if (root.has("schemaVersion")) {
                val schemaVersionValue = root.opt("schemaVersion")
                require(schemaVersionValue is Number) {
                    "بازیابی متوقف شد: نسخه ساختار فایل پشتیبان معتبر نیست."
                }
                val schemaVersion = (schemaVersionValue as Number).toDouble()
                require(
                    schemaVersion.isFinite() &&
                        schemaVersion % 1.0 == 0.0 &&
                        schemaVersion in 1.0..5.0
                ) {
                    "بازیابی متوقف شد: نسخه ساختار فایل پشتیبان پشتیبانی نمی‌شود."
                }
            }

            // Restore is append-only for existing records: an older backup must never
            // replace current balances, stock, cheque status, invoice settlements or history.
            repository.runInTransaction {
                // Read the latest device state and validate identities/relationships
                // inside this write transaction, so concurrent writes cannot invalidate
                // the preflight checks before restore inserts are applied.
                val currentData = repository.getAllDataForBackupSnapshot()
                rejectIdentityConflicts(root, currentData)

                // A merge restore may append new child events while intentionally keeping
                // existing parent snapshots untouched. Without stable source-event IDs and
                // atomic replay, that can make stored balances/stock disagree with ledgers.
                // Fail closed before any writes when a genuinely new event points to a
                // customer, account, or product that already exists on this device.
                val existingAccounts = currentData["accounts"] as? List<BankAccount> ?: emptyList()
                val existingCustomers = currentData["customers"] as? List<Customer> ?: emptyList()
                val existingProducts = currentData["products"] as? List<Product> ?: emptyList()
                val existingInvoices = currentData["invoices"] as? List<Invoice> ?: emptyList()
                val existingTransactions = currentData["transactions"] as? List<FinancialTransaction> ?: emptyList()
                val existingMovements = currentData["stock_movements"] as? List<StockMovement> ?: emptyList()
                val existingCheques = currentData["cheques"] as? List<Cheque> ?: emptyList()
                val existingAccountIds = existingAccounts.mapTo(HashSet()) { it.id }
                val existingCustomerIds = existingCustomers.mapTo(HashSet()) { it.id }
                val existingProductsById = existingProducts.associateBy { it.id }
                val existingProductIds = existingProductsById.keys
                val existingInvoiceIdsForMerge = existingInvoices.mapTo(HashSet()) { it.id }
                val existingInvoiceNumbersForMerge = existingInvoices.mapTo(HashSet()) { it.invoiceNumber }
                val existingInvoicesByNumberForMerge = existingInvoices.associateBy { it.invoiceNumber }
                val incomingInvoiceNumbersById = mutableMapOf<Long, String>()
                root.optJSONArray("invoices")?.let { incomingInvoices ->
                    for (index in 0 until incomingInvoices.length()) {
                        val incoming = incomingInvoices.optJSONObject(index) ?: continue
                        val id = incoming.optLong("id", 0L)
                        val number = incoming.optString("invoiceNumber")
                        if (id > 0L && number.isNotBlank()) incomingInvoiceNumbersById[id] = number
                    }
                }
                fun invoiceMapsToExistingDifferentId(invoiceId: Long): Boolean {
                    val number = incomingInvoiceNumbersById[invoiceId] ?: return false
                    val existing = existingInvoicesByNumberForMerge[number] ?: return false
                    return existing.id != invoiceId
                }
                fun itemMapsToExistingInvoiceDifferentId(itemId: Long, invoiceId: Long): Boolean {
                    if (itemId <= 0L) return false
                    val number = incomingInvoiceNumbersById[invoiceId] ?: return false
                    val existing = existingInvoicesByNumberForMerge[number] ?: return false
                    return existing.id != invoiceId
                }
                val existingTransactionIds = existingTransactions.mapTo(HashSet()) { it.id }
                val existingMovementIds = existingMovements.mapTo(HashSet()) { it.id }
                val existingInvoiceItemIdsForMerge =
                    (currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()).mapTo(HashSet()) { it.id }
                fun itemIdIsMissingForExistingInvoice(itemId: Long, invoiceId: Long): Boolean =
                    itemId > 0L && invoiceId in existingInvoiceIdsForMerge &&
                        itemId !in existingInvoiceItemIdsForMerge
                val existingShortageLayers =
                    currentData["negative_stock_shortage_layers"] as? List<NegativeStockShortageLayerEntity> ?: emptyList()
                val existingShortageLayerIds = existingShortageLayers.mapTo(HashSet()) { it.id }
                val existingCostAllocations =
                    currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity> ?: emptyList()
                val existingCostAllocationIds = existingCostAllocations.mapTo(HashSet()) { it.id }
                val existingCostAllocationKeys = existingCostAllocations.mapTo(HashSet()) { it.idempotencyKey }
                val existingChequeIds = existingCheques.mapTo(HashSet()) { it.id }
                val existingChequeBooks = currentData["cheque_books"] as? List<ChequeBook> ?: emptyList()
                val existingChequeBookIds = existingChequeBooks.mapTo(HashSet()) { it.id }
                val newInvoiceIdsForMerge = mutableSetOf<Long>()
                val newInvoiceFinalizedById = mutableMapOf<Long, Boolean>()

                root.optJSONArray("invoices")?.let { incomingInvoices ->
                    for (index in 0 until incomingInvoices.length()) {
                        val incoming = incomingInvoices.optJSONObject(index) ?: continue
                        val incomingId = incoming.optLong("id", 0L)
                        val invoiceNumber = incoming.optString("invoiceNumber")
                        val alreadyExists = (incomingId > 0L && incomingId in existingInvoiceIdsForMerge) ||
                            (invoiceNumber.isNotBlank() && invoiceNumber in existingInvoiceNumbersForMerge)
                        if (!alreadyExists && incomingId > 0L) {
                            newInvoiceIdsForMerge.add(incomingId)
                            val isFinalized = incoming.optString("status", "قطعی") == "قطعی"
                            newInvoiceFinalizedById[incomingId] = isFinalized
                            val finalTotal = incoming.optLong("finalTotal", 0L)
                            val paidAmount = incoming.optLong("paidAmount", 0L)
                            val customerId = incoming.optLong("customerId", 0L)
                            val bankAccountId = incoming.optLong("bankAccountId", 0L)
                            if (isFinalized && (finalTotal > 0L || paidAmount > 0L) &&
                                customerId > 0L && customerId in existingCustomerIds
                            ) {
                                throw IllegalStateException(
                                    "بازیابی ادغامی متوقف شد: فاکتور جدید به طرف‌حساب موجود متصل است و مانده او بدون بازپخش رویدادها قابل به‌روزرسانی امن نیست."
                                )
                            }
                            if (isFinalized && paidAmount > 0L &&
                                bankAccountId > 0L && bankAccountId in existingAccountIds
                            ) {
                                throw IllegalStateException(
                                    "بازیابی ادغامی متوقف شد: تسویه فاکتور جدید به حساب موجود متصل است و مانده حساب بدون بازپخش رویدادها تغییر نمی‌کند."
                                )
                            }
                        }
                    }
                }

                // Cost-ledger rows are not ordinary append-only notes: they change historical
                // COGS attribution and depend on the exact inventory snapshot. A merge may
                // restore them only when their complete source history is new to this device.
                root.optJSONArray("negative_stock_shortage_layers")?.let { incomingLayers ->
                    for (index in 0 until incomingLayers.length()) {
                        val layer = incomingLayers.optJSONObject(index) ?: continue
                        val layerId = layer.optLong("id", 0L)
                        if (layerId in existingShortageLayerIds) continue
                        val productId = layer.optLong("productId", 0L)
                        val invoiceId = layer.optLong("sourceInvoiceId", 0L)
                        val itemId = layer.optLong("sourceInvoiceItemId", 0L)
                        if (productId in existingProductIds ||
                            invoiceId in existingInvoiceIdsForMerge ||
                            itemId in existingInvoiceItemIdsForMerge ||
                            invoiceMapsToExistingDifferentId(invoiceId) ||
                            itemMapsToExistingInvoiceDifferentId(itemId, invoiceId) ||
                            itemIdIsMissingForExistingInvoice(itemId, invoiceId)
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: لایه کسری جدید به کالا یا فاکتور موجود متصل است؛ تطبیق دفتر انبار و بازپخش اتمی لازم است."
                            )
                        }
                    }
                }
                root.optJSONArray("negative_stock_cost_allocations")?.let { incomingEntries ->
                    for (index in 0 until incomingEntries.length()) {
                        val entry = incomingEntries.optJSONObject(index) ?: continue
                        val entryId = entry.optLong("id", 0L)
                        val key = entry.optString("idempotencyKey")
                        if (entryId in existingCostAllocationIds || key in existingCostAllocationKeys) continue
                        val productId = entry.optLong("productId", 0L)
                        val sourceInvoiceId = entry.optLong("sourceInvoiceId", 0L)
                        val sourceItemId = entry.optLong("sourceInvoiceItemId", 0L)
                        val purchaseInvoiceId = entry.optLong("purchaseInvoiceId", 0L)
                        val purchaseItemId = entry.optLong("purchaseInvoiceItemId", 0L)
                        val returnInvoiceId = entry.optLong("sourceReturnInvoiceId", 0L)
                        val returnItemId = entry.optLong("sourceReturnInvoiceItemId", 0L)
                        val layerId = entry.optLong("shortageLayerId", 0L)
                        if (productId in existingProductIds ||
                            sourceInvoiceId in existingInvoiceIdsForMerge ||
                            purchaseInvoiceId in existingInvoiceIdsForMerge ||
                            sourceItemId in existingInvoiceItemIdsForMerge ||
                            purchaseItemId in existingInvoiceItemIdsForMerge ||
                            (returnInvoiceId > 0L && returnInvoiceId in existingInvoiceIdsForMerge) ||
                            (returnItemId > 0L && returnItemId in existingInvoiceItemIdsForMerge) ||
                            invoiceMapsToExistingDifferentId(sourceInvoiceId) ||
                            invoiceMapsToExistingDifferentId(purchaseInvoiceId) ||
                            (returnInvoiceId > 0L && invoiceMapsToExistingDifferentId(returnInvoiceId)) ||
                            itemMapsToExistingInvoiceDifferentId(sourceItemId, sourceInvoiceId) ||
                            itemMapsToExistingInvoiceDifferentId(purchaseItemId, purchaseInvoiceId) ||
                            (returnItemId > 0L && itemMapsToExistingInvoiceDifferentId(returnItemId, returnInvoiceId)) ||
                            itemIdIsMissingForExistingInvoice(sourceItemId, sourceInvoiceId) ||
                            itemIdIsMissingForExistingInvoice(purchaseItemId, purchaseInvoiceId) ||
                            itemIdIsMissingForExistingInvoice(returnItemId, returnInvoiceId) ||
                            layerId in existingShortageLayerIds
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: تخصیص بهای کسری جدید به سابقه انبار موجود متصل است؛ برای جلوگیری از تغییر سود بدون بازپخش کامل، عملیات متوقف شد."
                            )
                        }
                    }
                }

                // A new valuation event may not be attached to a document or source
                // row that this device already owns under a different primary key.
                // Invoice-number matching is used for normal document merge, but the
                // immutable inventory journal requires exact source identities/replay.
                val existingValuationEntries =
                    currentData["inventory_valuation_entries"] as? List<InventoryValuationEntry> ?: emptyList()
                val existingValuationIds = existingValuationEntries.mapTo(HashSet()) { it.id }
                val existingValuationKeys = existingValuationEntries.mapTo(HashSet()) { it.idempotencyKey }
                root.optJSONArray("inventory_valuation_entries")?.let { incomingEntries ->
                    for (index in 0 until incomingEntries.length()) {
                        val entry = incomingEntries.optJSONObject(index) ?: continue
                        val id = entry.optLong("id", 0L)
                        val key = entry.optString("idempotencyKey")
                        if (id in existingValuationIds || key in existingValuationKeys) continue
                        val productId = entry.optLong("productId", 0L)
                        val sourceInvoiceId = entry.optLong("sourceInvoiceId", 0L)
                        val sourceItemId = entry.optLong("sourceInvoiceItemId", 0L)
                        val movementId = entry.optLong("stockMovementId", 0L)
                        val allocationId = entry.optLong("sourceAllocationId", 0L)
                        val reversalId = entry.optLong("reversesEntryId", 0L)
                        if (productId in existingProductIds ||
                            sourceInvoiceId in existingInvoiceIdsForMerge ||
                            sourceItemId in existingInvoiceItemIdsForMerge ||
                            movementId in existingMovementIds ||
                            allocationId in existingCostAllocationIds ||
                            reversalId in existingValuationIds ||
                            invoiceMapsToExistingDifferentId(sourceInvoiceId) ||
                            itemMapsToExistingInvoiceDifferentId(sourceItemId, sourceInvoiceId) ||
                            itemIdIsMissingForExistingInvoice(sourceItemId, sourceInvoiceId)
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: رویداد ارزش‌گذاری جدید به سابقه موجود یا شناسه متفاوت همان سند متصل است؛ بازپخش کامل دفتر لازم است."
                            )
                        }
                    }
                }

                root.optJSONArray("invoice_items")?.let { incomingItems ->
                    for (index in 0 until incomingItems.length()) {
                        val item = incomingItems.optJSONObject(index) ?: continue
                        val invoiceId = item.optLong("invoiceId", 0L)
                        val productId = item.optLong("productId", 0L)
                        val existingProduct = existingProductsById[productId]
                        if (invoiceId in newInvoiceIdsForMerge &&
                            newInvoiceFinalizedById[invoiceId] == true &&
                            existingProduct != null && !existingProduct.isService
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: فاکتور جدید برای کالای موجود گردش انبار ایجاد می‌کند؛ موجودی و میانگین بهای کالا قابل بازپخش امن نیست."
                            )
                        }
                    }
                }

                root.optJSONArray("payments")?.let { incomingPayments ->
                    for (index in 0 until incomingPayments.length()) {
                        val payment = incomingPayments.optJSONObject(index) ?: continue
                        val invoiceId = payment.optLong("invoiceId", 0L)
                        if (invoiceId !in newInvoiceIdsForMerge) continue
                        val bankAccountId = payment.optLong("bankAccountId", 0L)
                        val chequeId = payment.optLong("chequeId", 0L)
                        val method = payment.optString("method", PaymentMethod.CASH)
                        if (bankAccountId > 0L && bankAccountId in existingAccountIds) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: پرداخت فاکتور جدید به حساب موجود متصل است و مانده بانک/صندوق قابل بازپخش امن نیست."
                            )
                        }
                        if (method == PaymentMethod.RECEIVED_CHEQUE &&
                            chequeId > 0L && chequeId in existingChequeIds
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: فاکتور جدید از چک موجود استفاده می‌کند و وضعیت/تاریخچه چک قابل ادغام امن نیست."
                            )
                        }
                    }
                }

                root.optJSONArray("cheques")?.let { incomingCheques ->
                    for (index in 0 until incomingCheques.length()) {
                        val cheque = incomingCheques.optJSONObject(index) ?: continue
                        val chequeId = cheque.optLong("id", 0L)
                        val isNewCheque = chequeId <= 0L || chequeId !in existingChequeIds
                        if (!isNewCheque) continue

                        val incomingNumber = com.example.util.PersianDateHelper
                            .toEnglishDigits(cheque.optString("chequeNumber")).trim()
                        val incomingType = cheque.optString("type", ChequeType.RECEIVABLE)
                        val incomingBank = cheque.optString("bankName").trim()
                        val sameExistingCheque = existingCheques.any { existing ->
                            existing.type == incomingType &&
                                com.example.util.PersianDateHelper.toEnglishDigits(existing.chequeNumber).trim() == incomingNumber &&
                                existing.bankName.trim().equals(incomingBank, ignoreCase = true)
                        }
                        if (sameExistingCheque) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: شماره و بانک این چک از قبل در دستگاه ثبت شده است؛ از ایجاد چک تکراری جلوگیری شد."
                            )
                        }

                        val customerId = cheque.optLong("customerId", 0L)
                        val bankAccountId = cheque.optLong("depositedBankAccountId", 0L)
                        val chequeBookId = cheque.optLong("chequeBookId", 0L)
                        if ((customerId > 0L && customerId in existingCustomerIds) ||
                            (bankAccountId > 0L && bankAccountId in existingAccountIds) ||
                            (chequeBookId > 0L && chequeBookId in existingChequeBookIds)
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: چک جدید به طرف‌حساب، حساب یا دسته‌چک موجود متصل است؛ شمارنده‌ها و سوابق چرخه چک بدون شناسه رویداد پایدار قابل ادغام امن نیستند."
                            )
                        }
                    }
                }

                root.optJSONArray("stock_movements")?.let { incomingMovements ->
                    for (index in 0 until incomingMovements.length()) {
                        val movement = incomingMovements.optJSONObject(index) ?: continue
                        val movementId = movement.optLong("id", 0L)
                        val productId = movement.optLong("productId", 0L)
                        val isNewMovement = movementId <= 0L || movementId !in existingMovementIds
                        if (isNewMovement && productId in existingProductIds) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: گردش انبار جدید به کالای موجود متصل است و مانده/میانگین کالا بدون بازپخش کامل تاریخچه قابل اصلاح امن نیست."
                            )
                        }
                    }
                }

                root.optJSONArray("transactions")?.let { incomingTransactions ->
                    for (index in 0 until incomingTransactions.length()) {
                        val transaction = incomingTransactions.optJSONObject(index) ?: continue
                        val transactionId = transaction.optLong("id", 0L)
                        val isNewTransaction = transactionId <= 0L || transactionId !in existingTransactionIds
                        if (!isNewTransaction) continue
                        val customerId = transaction.optLong("customerId", 0L)
                        val bankAccountId = transaction.optLong("bankAccountId", 0L)
                        val destinationAccountId = transaction.optLong("toBankAccountId", 0L)
                        if ((customerId > 0L && customerId in existingCustomerIds) ||
                            (bankAccountId > 0L && bankAccountId in existingAccountIds) ||
                            (destinationAccountId > 0L && destinationAccountId in existingAccountIds)
                        ) {
                            throw IllegalStateException(
                                "بازیابی ادغامی متوقف شد: گردش مالی جدید به طرف‌حساب یا حساب موجود متصل است؛ برای جلوگیری از ناهماهنگی مانده ذخیره‌شده با دفتر، ابتدا بازپخش اتمی لازم است."
                            )
                        }
                    }
                }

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
                    repository.restoreBusinessProfileSettings(restored)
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
                        root.optJSONArray("inventory_valuation_entries")?.let { valuationRows ->
                            for (index in 0 until valuationRows.length()) {
                                val row = valuationRows.optJSONObject(index) ?: continue
                                val sourceItemId = row.optLong("sourceInvoiceItemId", 0L)
                                if (sourceItemId > 0L) add(sourceItemId)
                            }
                        }
                    }
                    val localItems = currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()
                    for (index in 0 until incomingItems.length()) {
                        val sourceItem = incomingItems.optJSONObject(index) ?: continue
                        val sourceItemId = sourceItem.optLong("id", 0L)
                        if (sourceItemId <= 0L || sourceItemId !in referencedSourceItemIds) continue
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
                                (!sourceItem.has("purchaseLineNetValueExact") ||
                                    local.purchaseLineNetValueExact == if (sourceItem.isNull("purchaseLineNetValueExact")) null
                                    else sourceItem.optString("purchaseLineNetValueExact")) &&
                                (!sourceItem.has("purchaseUnitCostExact") ||
                                    local.purchaseUnitCostExact == if (sourceItem.isNull("purchaseUnitCostExact")) null
                                    else sourceItem.optString("purchaseUnitCostExact")) &&
                                local.costSnapshotStatus == sourceItem.optString("costSnapshotStatus", local.costSnapshotStatus) &&
                                local.isCurrent == sourceItem.optBoolean("isCurrent", true) &&
                                local.discount == sourceItem.optLong("discount", local.discount) &&
                                local.totalPrice == sourceItem.optLong("totalPrice", local.totalPrice)
                        }
                        require(candidates.size == 1) {
                            "بازیابی متوقف شد: ردیف فاکتور فروش اصلی برای اتصال برگشت به‌صورت یکتا پیدا نشد."
                        }
                        sourceInvoiceItemIdMap[sourceItemId] = candidates.single().id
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
                                purchaseLineNetValueExact = if (obj.has("purchaseLineNetValueExact") && !obj.isNull("purchaseLineNetValueExact")) obj.optString("purchaseLineNetValueExact") else null,
                                purchaseUnitCostExact = if (obj.has("purchaseUnitCostExact") && !obj.isNull("purchaseUnitCostExact")) obj.optString("purchaseUnitCostExact") else null,
                                costSnapshotStatus = obj.optString("costSnapshotStatus", "LEGACY_ESTIMATED"),
                                isCurrent = obj.optBoolean("isCurrent", true),
                                discount = obj.optLong("discount", 0L),
                                totalPrice = obj.optLong("totalPrice", 0L)
                            )
                        )
                    }
                    if (itemsList.isNotEmpty()) {
                        repository.insertInvoiceItemsDirect(
                            onlyNewRecords(
                                itemsList.filter { it.invoiceId !in existingInvoiceIds },
                                currentData["invoice_items"] as? List<InvoiceItem> ?: emptyList()
                            ) { it.id }
                        )
                    }
                }

                // Step 7: Invoice Payments (Foreign Key -> invoices.id)
                // If payments key is absent in JSON, current database payments are safely preserved.
                if (hasPayments) {
                    val payArray = root.getJSONArray("payments")
                    val paymentsList = mutableListOf<InvoicePayment>()
                    for (i in 0 until payArray.length()) {
                        val obj = payArray.getJSONObject(i)
                        val payId = obj.optLong("id", 0L)
                        val rawInvoiceId = obj.optLong("invoiceId", 0L)
                        val mappedInvoiceId = invoiceIdMap[rawInvoiceId] ?: rawInvoiceId
                        paymentsList.add(
                            InvoicePayment(
                                id = payId,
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
                        )
                    }
                    if (paymentsList.isNotEmpty()) {
                        repository.insertInvoicePayments(
                            onlyNewRecords(
                                paymentsList.filter { it.invoiceId !in existingInvoiceIds },
                                currentData["payments"] as? List<InvoicePayment> ?: emptyList()
                            ) { it.id }
                        )
                    }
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
                                previousPurchaseUnitCost = if (
                                    obj.has("previousPurchaseUnitCost") && !obj.isNull("previousPurchaseUnitCost")
                                ) obj.optLong("previousPurchaseUnitCost") else null,
                                newPurchaseUnitCost = if (
                                    obj.has("newPurchaseUnitCost") && !obj.isNull("newPurchaseUnitCost")
                                ) obj.optLong("newPurchaseUnitCost") else null,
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

                // Step 8A: Negative-stock shortage layers.
                if (root.has("negative_stock_shortage_layers")) {
                    val array = root.getJSONArray("negative_stock_shortage_layers")
                    val records = mutableListOf<NegativeStockShortageLayerEntity>()
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val id = obj.optLong("id", 0L)
                        require(id > 0L) { "بازیابی متوقف شد: شناسه لایه کسری معتبر نیست." }
                        records.add(
                            NegativeStockShortageLayerEntity(
                                id = id,
                                productId = obj.optLong("productId", 0L),
                                sourceInvoiceId = obj.optLong("sourceInvoiceId", 0L),
                                sourceInvoiceItemId = obj.optLong("sourceInvoiceItemId", 0L),
                                createdAt = obj.optLong("createdAt", 0L),
                                originalQuantity = obj.optString("originalQuantity"),
                                returnedQuantity = obj.optString("returnedQuantity", "0"),
                                openQuantity = obj.optString("openQuantity"),
                                provisionalUnitCost = obj.optLong("provisionalUnitCost", 0L)
                            )
                        )
                    }
                    val existingLayers = currentData["negative_stock_shortage_layers"] as? List<NegativeStockShortageLayerEntity>
                        ?: emptyList()
                    val existingLayerIds = existingLayers.mapTo(HashSet()) { it.id }
                    val existingSourceItemIds = existingLayers.mapTo(HashSet()) { it.sourceInvoiceItemId }
                    val newLayers = records.filter { it.id !in existingLayerIds }.onEach { layer ->
                        require(layer.sourceInvoiceItemId !in existingSourceItemIds) {
                            "بازیابی متوقف شد: برای ردیف فروش یک لایه کسری متفاوت از قبل ثبت شده است."
                        }
                    }
                    repository.insertNegativeStockShortageLayersDirect(newLayers)
                }

                // Step 8B: Append-only allocation/reversal entries. Layers are inserted first
                // because the allocation table has a RESTRICT foreign key to its source layer.
                if (root.has("negative_stock_cost_allocations")) {
                    val array = root.getJSONArray("negative_stock_cost_allocations")
                    val records = mutableListOf<NegativeStockCostAllocationEntity>()
                    for (i in 0 until array.length()) {
                        val obj = array.getJSONObject(i)
                        val id = obj.optLong("id", 0L)
                        require(id > 0L) { "بازیابی متوقف شد: شناسه تخصیص بهای تمام‌شده معتبر نیست." }
                        records.add(
                            NegativeStockCostAllocationEntity(
                                id = id,
                                idempotencyKey = obj.optString("idempotencyKey"),
                                entryType = obj.optString("entryType"),
                                shortageLayerId = obj.optLong("shortageLayerId", 0L),
                                productId = obj.optLong("productId", 0L),
                                sourceInvoiceId = obj.optLong("sourceInvoiceId", 0L),
                                sourceInvoiceItemId = obj.optLong("sourceInvoiceItemId", 0L),
                                purchaseInvoiceId = obj.optLong("purchaseInvoiceId", 0L),
                                purchaseInvoiceItemId = obj.optLong("purchaseInvoiceItemId", 0L),
                                allocatedQuantity = obj.optString("allocatedQuantity"),
                                provisionalUnitCost = obj.optLong("provisionalUnitCost", 0L),
                                actualUnitCost = obj.optLong("actualUnitCost", 0L),
                                adjustmentAmount = obj.optLong("adjustmentAmount", 0L),
                                createdAt = obj.optLong("createdAt", 0L),
                                reversesAllocationId = if (obj.has("reversesAllocationId") && !obj.isNull("reversesAllocationId")) obj.optLong("reversesAllocationId") else null,
                                sourceReturnInvoiceId = if (obj.has("sourceReturnInvoiceId") && !obj.isNull("sourceReturnInvoiceId")) obj.optLong("sourceReturnInvoiceId") else null,
                                sourceReturnInvoiceItemId = if (obj.has("sourceReturnInvoiceItemId") && !obj.isNull("sourceReturnInvoiceItemId")) obj.optLong("sourceReturnInvoiceItemId") else null
                            )
                        )
                    }
                    val existingEntries = currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity>
                        ?: emptyList()
                    val existingKeys = existingEntries.mapTo(HashSet()) { it.idempotencyKey }
                    val existingIds = existingEntries.mapTo(HashSet()) { it.id }
                    val newEntries = records.filter { it.id !in existingIds && it.idempotencyKey !in existingKeys }

                    repository.insertNegativeStockCostAllocationsDirect(newEntries)
                }

                // Step 8C: Restore append-only valuation entries after all referenced
                // products, invoices, invoice items, movements and FIFO allocations.
                if (root.has("inventory_valuation_entries")) {
                    val array = root.getJSONArray("inventory_valuation_entries")
                    val existingEntries = currentData["inventory_valuation_entries"] as? List<InventoryValuationEntry>
                        ?: emptyList()
                    val existingById = existingEntries.associateBy { it.id }
                    val existingByKey = existingEntries.associateBy { it.idempotencyKey }
                    val incomingRows = (0 until array.length())
                        .map { array.getJSONObject(it) }
                        .sortedWith(compareBy<JSONObject> { it.optLong("createdAt", 0L) }.thenBy { it.optLong("id", 0L) })
                    val valuationIdMap = incomingRows.associate { obj ->
                        val id = obj.optLong("id", 0L)
                        val key = obj.optString("idempotencyKey")
                        id to (existingByKey[key]?.id ?: id)
                    }
                    val incomingAllocations = root.optJSONArray("negative_stock_cost_allocations")
                    val existingAllocations = currentData["negative_stock_cost_allocations"] as? List<NegativeStockCostAllocationEntity>
                        ?: emptyList()
                    val allocationByKey = existingAllocations.associateBy { it.idempotencyKey }.toMutableMap()
                    val allocationIdMap = mutableMapOf<Long, Long>()
                    if (incomingAllocations != null) {
                        for (index in 0 until incomingAllocations.length()) {
                            val allocation = incomingAllocations.optJSONObject(index) ?: continue
                            val incomingId = allocation.optLong("id", 0L)
                            val key = allocation.optString("idempotencyKey")
                            allocationIdMap[incomingId] = allocationByKey[key]?.id ?: incomingId
                        }
                    }
                    fun nullableId(obj: JSONObject, field: String): Long? =
                        if (!obj.has(field) || obj.isNull(field)) null
                        else obj.optLong(field, 0L).takeIf { it > 0L }

                    val newEntries = mutableListOf<InventoryValuationEntry>()
                    for (obj in incomingRows) {
                        val id = obj.optLong("id", 0L)
                        val key = obj.optString("idempotencyKey").trim()
                        require(id > 0L && key.isNotEmpty()) {
                            "بازیابی متوقف شد: شناسه یا کلید دفتر ارزش‌گذاری معتبر نیست."
                        }
                        val existingBySameKey = existingByKey[key]
                        if (existingBySameKey != null) continue
                        require(id !in existingById) {
                            "بازیابی متوقف شد: شناسه دفتر ارزش‌گذاری با سابقه متفاوتی در دستگاه برخورد دارد."
                        }
                        fun decimalField(field: String): java.math.BigDecimal {
                            val raw = obj.optString(field, "")
                            val parsed = raw.toBigDecimalOrNull()
                                ?: throw IllegalArgumentException("بازیابی متوقف شد: مقدار اعشاری «$field» در دفتر ارزش‌گذاری معتبر نیست.")
                            require(raw == parsed.stripTrailingZeros().toPlainString() ||
                                (parsed.compareTo(java.math.BigDecimal.ZERO) == 0 && raw == "0")) {
                                "بازیابی متوقف شد: مقدار «$field» در دفتر ارزش‌گذاری قالب استاندارد ندارد."
                            }
                            return parsed
                        }
                        decimalField("quantityDelta")
                        decimalField("valueDelta")
                        decimalField("costOfGoodsSoldDelta")
                        decimalField("otherExpenseDelta")
                        decimalField("resultingQuantity")
                        require(decimalField("resultingValue").signum() >= 0) {
                            "بازیابی متوقف شد: ارزش نهایی موجودی نمی‌تواند منفی باشد."
                        }
                        require(obj.optString("valuationStatus") in setOf("VERIFIED", "ESTIMATED", "NEEDS_REVIEW")) {
                            "بازیابی متوقف شد: وضعیت ارزش‌گذاری شناخته‌شده نیست."
                        }
                        require(obj.optInt("calculationPolicyVersion", 0) > 0) {
                            "بازیابی متوقف شد: نسخه سیاست محاسبه ارزش‌گذاری معتبر نیست."
                        }
                        val productId = obj.optLong("productId", 0L)
                        require(productId !in existingProductsById) {
                            "بازیابی ادغامی متوقف شد: رویداد ارزش‌گذاری جدید به کالای موجود متصل است؛ برای جلوگیری از اختلاف موجودی و سود، ابتدا باید بازپخش کامل دفتر انجام شود."
                        }
                        val rawSourceItemId = obj.optLong("sourceInvoiceItemId", 0L)
                        val rawSourceInvoiceId = obj.optLong("sourceInvoiceId", 0L)
                        val rawAllocationId = obj.optLong("sourceAllocationId", 0L)
                        val rawReversalId = obj.optLong("reversesEntryId", 0L)
                        newEntries.add(
                            InventoryValuationEntry(
                                id = id,
                                idempotencyKey = key,
                                productId = productId,
                                stockMovementId = nullableId(obj, "stockMovementId"),
                                sourceInvoiceId = rawSourceInvoiceId.takeIf { it > 0L }
                                    ?.let { invoiceIdMap[it] ?: it },
                                sourceInvoiceItemId = rawSourceItemId.takeIf { it > 0L }
                                    ?.let { sourceInvoiceItemIdMap[it] ?: it },
                                sourceAllocationId = rawAllocationId.takeIf { it > 0L }
                                    ?.let { allocationIdMap[it] ?: it },
                                entryType = obj.optString("entryType"),
                                quantityDelta = obj.optString("quantityDelta"),
                                valueDelta = obj.optString("valueDelta"),
                                costOfGoodsSoldDelta = obj.optString("costOfGoodsSoldDelta"),
                                otherExpenseDelta = obj.optString("otherExpenseDelta"),
                                resultingQuantity = obj.optString("resultingQuantity"),
                                resultingValue = obj.optString("resultingValue"),
                                createdAt = obj.optLong("createdAt", 0L),
                                documentDateShamsi = obj.optString("documentDateShamsi"),
                                reversesEntryId = rawReversalId.takeIf { it > 0L }
                                    ?.let { valuationIdMap[it] ?: it },
                                valuationStatus = obj.optString("valuationStatus"),
                                calculationPolicyVersion = obj.optInt("calculationPolicyVersion", 1)
                            )
                        )
                    }
                    repository.insertInventoryValuationEntriesDirect(newEntries)
                }

                // Step 9: Financial Transactions
                if (root.has("transactions")) {
                    val txArray = root.getJSONArray("transactions")
                    val transactionsList = mutableListOf<FinancialTransaction>()
                    for (i in 0 until txArray.length()) {
                        val obj = txArray.getJSONObject(i)
                        val txId = obj.optLong("id", 0L)
                        transactionsList.add(
                            FinancialTransaction(
                                id = txId,
                                type = obj.optString("type"),
                                amount = obj.optLong("amount", 0L),
                                customerId = if (obj.has("customerId") && !obj.isNull("customerId") && obj.getLong("customerId") > 0) obj.getLong("customerId") else null,
                                customerName = obj.optString("customerName"),
                                bankAccountId = if (obj.has("bankAccountId") && !obj.isNull("bankAccountId") && obj.getLong("bankAccountId") > 0) obj.getLong("bankAccountId") else null,
                                bankAccountName = obj.optString("bankAccountName"),
                                category = obj.optString("category"),
                                paymentMethod = obj.optString("paymentMethod"),
                                referenceInvoiceNumber = obj.optString("referenceInvoiceNumber"),
                                trackingNumber = obj.optString("trackingNumber"),
                                description = obj.optString("description"),
                                timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                                dateShamsi = obj.optString("dateShamsi"),
                                invoicePaymentId = if (obj.has("invoicePaymentId") && !obj.isNull("invoicePaymentId") && obj.optLong("invoicePaymentId") > 0L) obj.optLong("invoicePaymentId") else null,
                                toBankAccountId = if (obj.has("toBankAccountId") && !obj.isNull("toBankAccountId") && obj.optLong("toBankAccountId") > 0L) obj.optLong("toBankAccountId") else null,
                                reversalOfTransactionId = if (obj.has("reversalOfTransactionId") && !obj.isNull("reversalOfTransactionId") && obj.optLong("reversalOfTransactionId") > 0L) obj.optLong("reversalOfTransactionId") else null
                            )
                        )
                    }
                    if (transactionsList.isNotEmpty()) {
                        // When an incoming invoice is matched to an invoice already on this device
                        // (usually by invoice number), its payment rows are intentionally not imported.
                        // Do not import their linked ledger transactions either, or cross-device
                        // restores can duplicate the same invoice settlement in financial reports.
                        // Cheque lifecycle events without invoicePaymentId remain restorable even
                        // when they reference that invoice; they represent separate real-world events.
                        // Only IDs carried by incoming payments that map to an already-existing
                        // invoice are safe identity matches. Including every local payment ID here
                        // can drop a valid transaction from a different invoice when two devices
                        // independently generated the same numeric payment ID.
                        val paymentIdsForExistingInvoices = buildSet<Long> {
                            root.optJSONArray("payments")?.let { incomingPayments ->
                                for (index in 0 until incomingPayments.length()) {
                                    val payment = incomingPayments.optJSONObject(index) ?: continue
                                    val paymentId = payment.optLong("id", 0L)
                                    val rawInvoiceId = payment.optLong("invoiceId", 0L)
                                    val mappedInvoiceId = invoiceIdMap[rawInvoiceId] ?: rawInvoiceId
                                    if (paymentId > 0L && mappedInvoiceId in existingInvoiceIds) {
                                        add(paymentId)
                                    }
                                }
                            }
                        }
                        val existingInvoiceNumbers = (currentData["invoices"] as? List<Invoice> ?: emptyList())
                            .mapTo(HashSet()) { it.invoiceNumber }
                        val existingTransactionIdsForRestore =
                            existingTransactions.mapTo(HashSet()) { it.id }
                        val suppressedIncomingTransactionIds = transactionsList.asSequence()
                            .filter { transaction ->
                                transaction.id > 0L &&
                                    transaction.id !in existingTransactionIdsForRestore &&
                                    transaction.invoicePaymentId != null &&
                                    (transaction.invoicePaymentId in paymentIdsForExistingInvoices ||
                                        transaction.referenceInvoiceNumber in existingInvoiceNumbers)
                            }
                            .map { it.id }
                            .toSet()
                        val transactionsToRestore = transactionsList.filterNot { transaction ->
                            val paymentEventAlreadyRepresentedByExistingInvoice =
                                transaction.id in suppressedIncomingTransactionIds
                            val reversalPointsToSuppressedOriginal =
                                transaction.reversalOfTransactionId?.let {
                                    it in suppressedIncomingTransactionIds
                                } == true
                            paymentEventAlreadyRepresentedByExistingInvoice || reversalPointsToSuppressedOriginal
                        }
                        repository.insertTransactionsDirect(
                            onlyNewRecords(
                                transactionsToRestore,
                                currentData["transactions"] as? List<FinancialTransaction> ?: emptyList()
                            ) { it.id }
                        )
                    }
                }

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
                        repository.insertChequesDirect(onlyNewRecords(chequesList, currentData["cheques"] as? List<Cheque> ?: emptyList()) { it.id })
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
                        repository.insertChequeBooksDirect(onlyNewRecords(booksList, currentData["cheque_books"] as? List<ChequeBook> ?: emptyList()) { it.id })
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
                                isPrivateReminder = obj.optBoolean("isPrivateReminder", false),
                                customerId = if (obj.has("customerId") && !obj.isNull("customerId")) {
                                    obj.optLong("customerId", 0L).takeIf { it > 0L }
                                } else null,
                                invoiceId = if (obj.has("invoiceId") && !obj.isNull("invoiceId")) {
                                    obj.optLong("invoiceId", 0L).takeIf { it > 0L }
                                        ?.let { invoiceIdMap[it] ?: it }
                                } else null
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
            }

            true
        } catch (e: Exception) {
            e.printStackTrace()
            onFailure?.invoke(e)
            false
        }
    }
}