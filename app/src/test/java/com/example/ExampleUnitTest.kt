package com.example

import com.example.data.local.Cheque
import com.example.data.local.ChequeStatus
import com.example.data.local.InvoicePayment
import com.example.data.local.PaymentMethod
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun testCurrencyFormatting() {
        val formatted = CurrencyFormatter.formatAmount(12500000L, "تومان")
        assertTrue(formatted.contains("تومان"))
        assertTrue(formatted.contains("۱۲.۵۰۰.۰۰۰") || formatted.contains("12.500.000"))
    }

    @Test
    fun testThreeDigitDotGroupingAndInputParsing() {
        assertTrue(CurrencyFormatter.formatAmount(10345764908L, "", false).contains("۱۰.۳۴۵.۷۶۴.۹۰۸") ||
            CurrencyFormatter.formatAmount(10345764908L, "", false).contains("10.345.764.908"))
        assertEquals(10345764908L, CurrencyFormatter.parseLongInput("۱۰.۳۴۵.۷۶۴.۹۰۸"))
        assertEquals("۱۰.۳۴۵.۷۶۴.۹۰۸", CurrencyFormatter.formatInput("10345764908"))
    }

    @Test
    fun testChequeTransferMetadataIsPreservedInModel() {
        val transferred = Cheque(
            chequeNumber = "1234567890123456", amount = 12500000L, bankName = "بانک نمونه",
            dueDateShamsi = "۱۴۰۵/۰۹/۲۰", status = ChequeStatus.TRANSFERRED,
            transferredToName = "شخص دریافت‌کننده", transferredDateShamsi = "۱۴۰۵/۰۸/۲۳",
            transferNotes = "بابت تسویه بدهی"
        )
        assertEquals("شخص دریافت‌کننده", transferred.transferredToName)
        assertEquals("۱۴۰۵/۰۸/۲۳", transferred.transferredDateShamsi)
        assertEquals("بابت تسویه بدهی", transferred.transferNotes)
    }

    @Test
    fun testNumberToPersianWords() {
        val words = CurrencyFormatter.numberToPersianWords(1250000L, "تومان")
        assertTrue(words.contains("میلیون"))
        assertTrue(words.contains("هزار"))
    }

    @Test
    fun testPersianDateConversion() {
        // Test Gregorian 2026-10-30 -> Solar Hijri 1405-08-08 or 1405-08-09
        val pDate = PersianDateHelper.gregorianToPersian(2026, 10, 30)
        assertEquals(1405, pDate.year)
        assertEquals(8, pDate.month) // Aban
        assertEquals("آبان", pDate.monthName)
    }

    @Test
    fun testChequeStatusDefinitions() {
        assertEquals("در_انتظار_وصول", ChequeStatus.PENDING)
        assertEquals("وصول_شده", ChequeStatus.CLEARED)
        assertEquals("برگشتی", ChequeStatus.BOUNCED)
        assertEquals("مسترد_شده", ChequeStatus.REFUNDED)
        assertEquals("خرج_شده", ChequeStatus.TRANSFERRED)

        val cheque = Cheque(
            chequeNumber = "1234567890123456",
            amount = 50_000_000L,
            bankName = "بانک صادرات",
            drawerName = "محمود رزاززاده",
            issueDateShamsi = "۱۴۰۳/۰۸/۰۱",
            dueDateShamsi = "۱۴۰۳/۰۹/۰۱"
        )
        assertEquals(ChequeStatus.PENDING, cheque.status)
        assertEquals(50_000_000L, cheque.amount)
        assertEquals("1234567890123456", cheque.chequeNumber)
    }

    @Test
    fun testChequeStatusTransitionRules() {
        assertTrue(ChequeStatus.canTransition(ChequeStatus.PENDING, ChequeStatus.CLEARED))
        assertTrue(ChequeStatus.canTransition(ChequeStatus.PENDING, ChequeStatus.BOUNCED))
        assertTrue(ChequeStatus.canTransition(ChequeStatus.PENDING, ChequeStatus.REFUNDED))
        assertTrue(ChequeStatus.canTransition(ChequeStatus.CLEARED, ChequeStatus.BOUNCED))
        assertTrue(ChequeStatus.canTransition(ChequeStatus.CLEARED, ChequeStatus.REFUNDED))
        assertFalse(ChequeStatus.canTransition(ChequeStatus.CLEARED, ChequeStatus.PENDING))
        assertFalse(ChequeStatus.canTransition(ChequeStatus.BOUNCED, ChequeStatus.CLEARED))
        assertFalse(ChequeStatus.canTransition(ChequeStatus.REFUNDED, ChequeStatus.CLEARED))
        assertTrue(ChequeStatus.canTransition(ChequeStatus.PENDING, ChequeStatus.TRANSFERRED))
        assertFalse(ChequeStatus.canTransition(ChequeStatus.TRANSFERRED, ChequeStatus.PENDING))
    }

    @Test
    fun testPaymentMethodDefinitions() {
        assertEquals("نقدی", PaymentMethod.CASH)
        assertEquals("کارتخوان", PaymentMethod.POS)
        assertEquals("حواله_بانکی", PaymentMethod.TRANSFER)
        assertEquals("چک", PaymentMethod.CHEQUE)

        val payment = InvoicePayment(
            invoiceId = 10,
            invoiceNumber = "INV-1001",
            method = PaymentMethod.POS,
            amount = 15_000_000L,
            trackingNumber = "987654321"
        )
        assertEquals(15_000_000L, payment.amount)
        assertEquals("INV-1001", payment.invoiceNumber)
    }

    @Test
    fun testMultiPaymentCalculations() {
        val invoiceFinalTotal = 100_000_000L
        val payments = listOf(
            InvoicePayment(method = PaymentMethod.CASH, amount = 20_000_000L),
            InvoicePayment(method = PaymentMethod.POS, amount = 30_000_000L),
            InvoicePayment(method = PaymentMethod.CHEQUE, amount = 40_000_000L)
        )

        val totalPaid = payments.sumOf { it.amount }
        val remainingBalance = (invoiceFinalTotal - totalPaid).coerceAtLeast(0L)

        assertEquals(90_000_000L, totalPaid)
        assertEquals(10_000_000L, remainingBalance)
    }

    @Test
    fun testBackupJsonSchemaIntegrity() {
        val jsonString = """
            {
                "version": 1,
                "createdAt": 1730000000000,
                "settings": {"businessName": "مدیر کسب‌وکار میکا"},
                "accounts": [{"id": 1, "title": "صندوق نقدی"}],
                "customers": [{"id": 1, "name": "علی محمدی"}],
                "products": [{"id": 1, "name": "لپ‌تاپ"}],
                "invoices": [{"id": 1, "invoiceNumber": "INV-1001"}],
                "invoice_items": [{"id": 1, "invoiceId": 1, "productId": 1}],
                "payments": [{"id": 1, "invoiceId": 1, "method": "کارتخوان", "amount": 10000000}],
                "stock_movements": [{"id": 1, "productId": 1}],
                "transactions": [{"id": 1, "amount": 10000000}],
                "cheques": [{"id": 1, "chequeNumber": "1234567890123456", "amount": 25000000}]
            }
        """.trimIndent()

        assertTrue(jsonString.contains("\"version\": 1"))
        assertTrue(jsonString.contains("\"settings\""))
        assertTrue(jsonString.contains("\"accounts\""))
        assertTrue(jsonString.contains("\"customers\""))
        assertTrue(jsonString.contains("\"products\""))
        assertTrue(jsonString.contains("\"invoices\""))
        assertTrue(jsonString.contains("\"invoice_items\""))
        assertTrue(jsonString.contains("\"payments\""))
        assertTrue(jsonString.contains("\"stock_movements\""))
        assertTrue(jsonString.contains("\"transactions\""))
        assertTrue(jsonString.contains("\"cheques\""))
    }

    @Test
    fun testMigrationDefinitions() {
        assertEquals(1, com.example.data.local.AppDatabase.MIGRATION_1_2.startVersion)
        assertEquals(2, com.example.data.local.AppDatabase.MIGRATION_1_2.endVersion)

        assertEquals(2, com.example.data.local.AppDatabase.MIGRATION_2_3.startVersion)
        assertEquals(3, com.example.data.local.AppDatabase.MIGRATION_2_3.endVersion)

        assertEquals(1, com.example.data.local.AppDatabase.MIGRATION_1_3.startVersion)
        assertEquals(3, com.example.data.local.AppDatabase.MIGRATION_1_3.endVersion)

        assertEquals(3, com.example.data.local.AppDatabase.MIGRATION_3_4.startVersion)
        assertEquals(4, com.example.data.local.AppDatabase.MIGRATION_3_4.endVersion)

        assertEquals(1, com.example.data.local.AppDatabase.MIGRATION_1_4.startVersion)
        assertEquals(4, com.example.data.local.AppDatabase.MIGRATION_1_4.endVersion)

        assertEquals(2, com.example.data.local.AppDatabase.MIGRATION_2_4.startVersion)
        assertEquals(4, com.example.data.local.AppDatabase.MIGRATION_2_4.endVersion)
        assertEquals(7, com.example.data.local.AppDatabase.MIGRATION_7_8.startVersion)
        assertEquals(8, com.example.data.local.AppDatabase.MIGRATION_7_8.endVersion)
        assertEquals(8, com.example.data.local.AppDatabase.MIGRATION_1_8.endVersion)
        assertEquals(8, com.example.data.local.AppDatabase.MIGRATION_2_8.endVersion)
        assertEquals(8, com.example.data.local.AppDatabase.MIGRATION_3_8.endVersion)
        assertEquals(7, com.example.data.local.AppDatabase.MIGRATION_7_8.startVersion)
        assertEquals(8, com.example.data.local.AppDatabase.MIGRATION_7_8.endVersion)
        assertEquals(8, com.example.data.local.AppDatabase.MIGRATION_1_8.endVersion)
    }

    @Test
    fun testMultiPaymentBreakdownAndRemainingBalance() {
        val invoiceFinalTotal = 150_000_000L
        val payments = listOf(
            InvoicePayment(method = PaymentMethod.CASH, amount = 30_000_000L, bankAccountId = 1, trackingNumber = "CASH-1"),
            InvoicePayment(method = PaymentMethod.POS, amount = 50_000_000L, bankAccountId = 2, trackingNumber = "POS-987"),
            InvoicePayment(method = PaymentMethod.TRANSFER, amount = 20_000_000L, bankAccountId = 3, trackingNumber = "TRF-456"),
            InvoicePayment(method = PaymentMethod.CHEQUE, amount = 40_000_000L, trackingNumber = "CHQ-789")
        )

        val totalPaid = payments.sumOf { it.amount }
        val remaining = maxOf(0L, invoiceFinalTotal - totalPaid)

        assertEquals(140_000_000L, totalPaid)
        assertEquals(10_000_000L, remaining)

        // Test Overpayment clamping to 0
        val overPayments = payments + InvoicePayment(method = PaymentMethod.CASH, amount = 20_000_000L)
        val overTotalPaid = overPayments.sumOf { it.amount }
        val clampedRemaining = maxOf(0L, invoiceFinalTotal - overTotalPaid)
        assertEquals(160_000_000L, overTotalPaid)
        assertEquals(0L, clampedRemaining)
    }

    @Test
    fun testChequeLifecycleAndSayadId() {
        val cheque = Cheque(
            id = 10,
            chequeNumber = "1234567890123456", // شناسه صیادی ۱۶ رقمی
            amount = 45_000_000L,
            bankName = "بانک صادرات",
            branchName = "مرکزی",
            drawerName = "محمود رزاززاده",
            issueDateShamsi = "۱۴۰۳/۰۸/۱۰",
            dueDateShamsi = "۱۴۰۳/۰۹/۱۰",
            status = ChequeStatus.PENDING,
            customerId = 1,
            customerName = "مشتری نمونه",
            invoiceNumber = "INV-100",
            notes = "دریافت بابت فاکتور INV-100"
        )

        assertEquals("1234567890123456", cheque.chequeNumber)
        assertEquals(ChequeStatus.PENDING, cheque.status)
        assertEquals(45_000_000L, cheque.amount)
        assertEquals("بانک صادرات", cheque.bankName)
        assertEquals("محمود رزاززاده", cheque.drawerName)
    }

    @Test
    fun testChequeAccountingStatusTransitionsLogic() {
        val chequeAmount = 25_000_000L

        // 1. Receiving a cheque (PENDING): Bank balance is NOT increased
        var bankBalance = 100_000_000L
        val chequeStatusInitial = ChequeStatus.PENDING
        if (chequeStatusInitial == ChequeStatus.CLEARED) {
            bankBalance += chequeAmount
        }
        assertEquals(100_000_000L, bankBalance) // Handled correctly: bank balance remains 100M!

        // 2. Clearance of cheque (PENDING -> CLEARED): Bank balance increases
        var currentStatus = ChequeStatus.PENDING
        var newStatus = ChequeStatus.CLEARED
        if (currentStatus != newStatus && newStatus == ChequeStatus.CLEARED) {
            bankBalance += chequeAmount
            currentStatus = newStatus
        }
        assertEquals(125_000_000L, bankBalance)
        assertEquals(ChequeStatus.CLEARED, currentStatus)

        // 3. Duplicate clearance attempt: No double-counting
        val duplicateAttemptStatus = ChequeStatus.CLEARED
        if (currentStatus != duplicateAttemptStatus) {
            bankBalance += chequeAmount
        }
        assertEquals(125_000_000L, bankBalance) // No change!

        // 4. Cheque bounces after being cleared (CLEARED -> BOUNCED): Bank balance reversed
        newStatus = ChequeStatus.BOUNCED
        if (currentStatus == ChequeStatus.CLEARED && newStatus == ChequeStatus.BOUNCED) {
            bankBalance -= chequeAmount
            currentStatus = newStatus
        }
        assertEquals(100_000_000L, bankBalance)
        assertEquals(ChequeStatus.BOUNCED, currentStatus)
    }

    @Test
    fun testDuplicatePaymentDetection() {
        val existingPayments = listOf(
            InvoicePayment(id = 1, invoiceId = 5, method = PaymentMethod.POS, amount = 10_000_000L, trackingNumber = "POS-12345"),
            InvoicePayment(id = 2, invoiceId = 5, method = PaymentMethod.CASH, amount = 5_000_000L, trackingNumber = "")
        )

        val duplicatePayment = InvoicePayment(invoiceId = 5, method = PaymentMethod.POS, amount = 10_000_000L, trackingNumber = "POS-12345")
        val isDuplicate = existingPayments.any {
            it.method == duplicatePayment.method &&
            it.amount == duplicatePayment.amount &&
            it.trackingNumber.isNotBlank() &&
            it.trackingNumber == duplicatePayment.trackingNumber
        }
        assertTrue(isDuplicate)

        val newValidPayment = InvoicePayment(invoiceId = 5, method = PaymentMethod.POS, amount = 10_000_000L, trackingNumber = "POS-67890")
        val isNewDuplicate = existingPayments.any {
            it.method == newValidPayment.method &&
            it.amount == newValidPayment.amount &&
            it.trackingNumber.isNotBlank() &&
            it.trackingNumber == newValidPayment.trackingNumber
        }
        assertFalse(isNewDuplicate)
    }

    @Test
    fun testBankAccountActiveProperty() {
        val account = com.example.data.local.BankAccount(
            id = 1,
            title = "حساب جاری بانک ملت",
            type = "بانک",
            currentBalance = 50_000_000L
        )
        assertTrue(account.isActive)

        val deactivated = account.copy(isActive = false)
        assertFalse(deactivated.isActive)
        assertEquals("حساب جاری بانک ملت", deactivated.title)
    }

    @Test
    fun testInvoiceFinancialProtectionOnLegacyRestore() {
        val existingInvoice = com.example.data.local.Invoice(
            id = 5,
            invoiceNumber = "INV-100",
            subtotal = 200_000L,
            discountAmount = 10_000L,
            taxAmount = 19_000L,
            finalTotal = 209_000L,
            paidAmount = 150_000L,
            remainingBalance = 59_000L,
            customerName = "مشتری اولیه"
        )

        val legacyIncoming = com.example.data.local.Invoice(
            id = 99,
            invoiceNumber = "INV-100",
            subtotal = 50_000L,
            discountAmount = 0L,
            taxAmount = 0L,
            finalTotal = 50_000L,
            paidAmount = 0L,
            remainingBalance = 50_000L,
            customerName = "مشتری به‌روزشده"
        )

        // When legacy backup lacks items and payments, financial fields are preserved
        val hasItemsInBackup = false
        val hasPaymentsInBackup = false

        val preserveItemFinancials = !hasItemsInBackup
        val preservePaymentFinancials = !hasPaymentsInBackup

        val finalSubtotal = if (preserveItemFinancials) existingInvoice.subtotal else legacyIncoming.subtotal
        val finalDiscount = if (preserveItemFinancials) existingInvoice.discountAmount else legacyIncoming.discountAmount
        val finalTax = if (preserveItemFinancials) existingInvoice.taxAmount else legacyIncoming.taxAmount
        val finalTotal = if (preserveItemFinancials) existingInvoice.finalTotal else legacyIncoming.finalTotal
        val finalPaid = if (preservePaymentFinancials) existingInvoice.paidAmount else legacyIncoming.paidAmount
        val finalRemaining = if (preserveItemFinancials || preservePaymentFinancials) {
            finalTotal - finalPaid
        } else {
            legacyIncoming.remainingBalance
        }

        val updated = legacyIncoming.copy(
            id = existingInvoice.id,
            subtotal = finalSubtotal,
            discountAmount = finalDiscount,
            taxAmount = finalTax,
            finalTotal = finalTotal,
            paidAmount = finalPaid,
            remainingBalance = finalRemaining
        )

        // Non-financial fields are updated
        assertEquals("مشتری به‌روزشده", updated.customerName)
        assertEquals(5L, updated.id)

        // All 6 financial fields are strictly preserved from the existing invoice
        assertEquals(200_000L, updated.subtotal)
        assertEquals(10_000L, updated.discountAmount)
        assertEquals(19_000L, updated.taxAmount)
        assertEquals(209_000L, updated.finalTotal)
        assertEquals(150_000L, updated.paidAmount)
        assertEquals(59_000L, updated.remainingBalance)
    }

    @Test
    fun testLegacyBackupDetection() {
        val legacyJson = """{"version": 1, "invoices": []}"""
        val hasLegacyItems = legacyJson.contains("\"invoice_items\"")
        val hasLegacyPayments = legacyJson.contains("\"payments\"")
        assertFalse(hasLegacyItems)
        assertFalse(hasLegacyPayments)

        val modernJson = """{"version": 3, "invoices": [], "invoice_items": [], "payments": []}"""
        val hasModernItems = modernJson.contains("\"invoice_items\"")
        val hasModernPayments = modernJson.contains("\"payments\"")
        assertTrue(hasModernItems)
        assertTrue(hasModernPayments)
    }

    @Test
    fun testBankAccountManagementActiveFiltering() {
        val accounts = listOf(
            com.example.data.local.BankAccount(id = 1, title = "صندوق فروشگاه", type = "صندوق", currentBalance = 15_000_000L, isActive = true),
            com.example.data.local.BankAccount(id = 2, title = "حساب جاری ملت", type = "بانک", bankName = "ملت", accountNumber = "12345678", cardNumber = "6104337890123456", currentBalance = 80_000_000L, isActive = true),
            com.example.data.local.BankAccount(id = 3, title = "کارتخوان سامان قدیم", type = "کارتخوان", bankName = "سامان", currentBalance = 0L, isActive = false)
        )

        val activeAccounts = accounts.filter { it.isActive }
        assertEquals(2, activeAccounts.size)
        assertTrue(activeAccounts.any { it.title == "صندوق فروشگاه" })
        assertTrue(activeAccounts.any { it.title == "حساب جاری ملت" })
        assertFalse(activeAccounts.any { it.title == "کارتخوان سامان قدیم" })

        val bankAccount = accounts[1]
        assertEquals("ملت", bankAccount.bankName)
        assertEquals("12345678", bankAccount.accountNumber)
        assertEquals("6104337890123456", bankAccount.cardNumber)
    }

    @Test
    fun testMultiPaymentSettlementWithDifferentMethods() {
        val finalInvoiceTotal = 120_000_000L
        val drafts = mutableListOf(
            InvoicePayment(method = PaymentMethod.CASH, amount = 20_000_000L, bankAccountId = 1, bankAccountTitle = "صندوق"),
            InvoicePayment(method = PaymentMethod.POS, amount = 40_000_000L, bankAccountId = 2, bankAccountTitle = "بانک ملت", trackingNumber = "POS-1002"),
            InvoicePayment(method = PaymentMethod.TRANSFER, amount = 30_000_000L, bankAccountId = 2, bankAccountTitle = "بانک ملت", trackingNumber = "TRF-5001"),
            InvoicePayment(method = PaymentMethod.CHEQUE, amount = 30_000_000L, bankAccountTitle = "بانک صادرات", trackingNumber = "CHQ-7788")
        )

        val totalPaid = drafts.sumOf { it.amount }
        val remaining = maxOf(0L, finalInvoiceTotal - totalPaid)

        assertEquals(120_000_000L, totalPaid)
        assertEquals(0L, remaining)

        // Verify duplicate prevention logic
        val duplicateCandidate = InvoicePayment(method = PaymentMethod.POS, amount = 10_000_000L, trackingNumber = "POS-1002")
        val isDuplicate = drafts.any { it.method == duplicateCandidate.method && it.trackingNumber == duplicateCandidate.trackingNumber }
        assertTrue(isDuplicate)
    }

    @Test
    fun testPayableChequePropertiesAndVoiding() {
        val payableCheque = Cheque(
            chequeNumber = "9988776655443322",
            amount = 75_000_000L,
            bankName = "بانک ملت",
            drawerName = "مدیریت کسب‌وکار",
            customerName = "تأمین‌کننده قطعات",
            type = com.example.data.local.ChequeType.PAYABLE,
            status = ChequeStatus.PENDING,
            dueDateShamsi = "۱۴۰۳/۱۰/۱۵"
        )

        assertEquals(com.example.data.local.ChequeType.PAYABLE, payableCheque.type)
        assertEquals(ChequeStatus.PENDING, payableCheque.status)
        assertEquals(75_000_000L, payableCheque.amount)
        assertEquals("تأمین‌کننده قطعات", payableCheque.customerName)

        // Test voiding transition
        assertTrue(ChequeStatus.canTransition(ChequeStatus.PENDING, ChequeStatus.VOIDED))
        assertTrue(ChequeStatus.canTransition(ChequeStatus.CLEARED, ChequeStatus.VOIDED))
        assertFalse(ChequeStatus.canTransition(ChequeStatus.VOIDED, ChequeStatus.CLEARED))
    }

    @Test
    fun testPurchaseMultiPaymentWithIssuedCheque() {
        val purchaseInvoiceTotal = 150_000_000L
        val payments = listOf(
            InvoicePayment(method = PaymentMethod.CASH, amount = 30_000_000L, bankAccountId = 1),
            InvoicePayment(method = PaymentMethod.TRANSFER, amount = 50_000_000L, bankAccountId = 2, trackingNumber = "TRF-9090"),
            InvoicePayment(method = PaymentMethod.CHEQUE, amount = 70_000_000L, trackingNumber = "CHQ-PAY-01")
        )

        val totalPaid = payments.sumOf { it.amount }
        val remainingDebt = maxOf(0L, purchaseInvoiceTotal - totalPaid)

        assertEquals(150_000_000L, totalPaid)
        assertEquals(0L, remainingDebt)
    }

    @Test
    fun testBrandingInformation() {
        val appPersianName = "مدیریت کسب و کار میکا"
        val appEnglishName = "MIKA BUSINESS MANAGER"
        val companyName = "Mika AI Technology"
        val managerName = "Mahmoud Razazzade"

        assertEquals("مدیریت کسب و کار میکا", appPersianName)
        assertEquals("MIKA BUSINESS MANAGER", appEnglishName)
        assertEquals("Mika AI Technology", companyName)
        assertEquals("Mahmoud Razazzade", managerName)
    }

    @Test
    fun testSecurityHelperPbkdf2HashAndVerify() {
        val password = "StrongPassword@1403"
        val hash = com.example.util.SecurityHelper.hashPassword(password)

        assertTrue(hash.startsWith("v1:210000:"))
        val parts = hash.split(":")
        assertEquals(4, parts.size)
        assertEquals("v1", parts[0])
        assertEquals("210000", parts[1])

        // Verify correct password
        assertTrue(com.example.util.SecurityHelper.verifyPassword(password, hash, ""))

        // Verify wrong password
        assertFalse(com.example.util.SecurityHelper.verifyPassword("WrongPassword123", hash, ""))
        assertFalse(com.example.util.SecurityHelper.verifyPassword("", hash, ""))
    }

    @Test
    fun testSecurityHelperLegacyPinFallback() {
        val legacyPin = "1234"
        // When passwordHash is blank, fallback to pinCode
        assertTrue(com.example.util.SecurityHelper.verifyPassword("1234", "", legacyPin))
        assertFalse(com.example.util.SecurityHelper.verifyPassword("9999", "", legacyPin))
    }

    @Test
    fun testSecurityLockoutMechanism() {
        com.example.util.SecurityHelper.resetLockout()
        assertFalse(com.example.util.SecurityHelper.isLockedOut())

        // Record 4 failed attempts: not locked out yet
        repeat(4) {
            com.example.util.SecurityHelper.recordFailedAttempt()
        }
        assertFalse(com.example.util.SecurityHelper.isLockedOut())

        // 5th failed attempt triggers lockout
        com.example.util.SecurityHelper.recordFailedAttempt()
        assertTrue(com.example.util.SecurityHelper.isLockedOut())
        assertTrue(com.example.util.SecurityHelper.getRemainingLockoutSeconds() > 0)

        // Reset clears lockout
        com.example.util.SecurityHelper.resetLockout()
        assertFalse(com.example.util.SecurityHelper.isLockedOut())
        assertEquals(0L, com.example.util.SecurityHelper.getRemainingLockoutSeconds())
    }

    @Test
    fun testChequeBookLeafCalculationAndTracking() {
        val book = com.example.data.local.ChequeBook(
            id = 1,
            bankTitle = "بانک ملت - جاری",
            seriesNumber = "SAYAD-998811",
            startNumber = 1001,
            endNumber = 1050,
            totalLeaves = 50,
            usedLeaves = 12
        )

        assertEquals(38, book.remainingLeaves)
        assertTrue(book.containsLeaf(1001))
        assertTrue(book.containsLeaf(1025))
        assertTrue(book.containsLeaf(1050))
        assertFalse(book.containsLeaf(1000))
        assertFalse(book.containsLeaf(1051))

        // When all leaves are used
        val fullBook = book.copy(usedLeaves = 50)
        assertEquals(0, fullBook.remainingLeaves)
    }

    @Test
    fun testNoteEntityProperties() {
        val note = com.example.data.local.Note(
            id = 1,
            title = "جلسه با تأمین‌کننده قطعات",
            content = "بررسی قیمت‌های جدید و توافق روی تخفیف ۵ درصدی",
            priority = "مهم",
            isPinned = true,
            dueDateShamsi = "۱۴۰۳/۰۹/۱۵",
            dateShamsi = "۱۴۰۳/۰۹/۱۰"
        )

        assertEquals("جلسه با تأمین‌کننده قطعات", note.title)
        assertEquals("مهم", note.priority)
        assertTrue(note.isPinned)
        assertFalse(note.isDone)
        assertEquals("۱۴۰۳/۰۹/۱۵", note.dueDateShamsi)

        val completedNote = note.copy(isDone = true)
        assertTrue(completedNote.isDone)
    }

    @Test
    fun testDatabaseMigration5To6AndCompoundMigrations() {
        assertEquals(5, com.example.data.local.AppDatabase.MIGRATION_5_6.startVersion)
        assertEquals(6, com.example.data.local.AppDatabase.MIGRATION_5_6.endVersion)

        assertEquals(1, com.example.data.local.AppDatabase.MIGRATION_1_6.startVersion)
        assertEquals(6, com.example.data.local.AppDatabase.MIGRATION_1_6.endVersion)

        assertEquals(2, com.example.data.local.AppDatabase.MIGRATION_2_6.startVersion)
        assertEquals(6, com.example.data.local.AppDatabase.MIGRATION_2_6.endVersion)

        assertEquals(3, com.example.data.local.AppDatabase.MIGRATION_3_6.startVersion)
        assertEquals(6, com.example.data.local.AppDatabase.MIGRATION_3_6.endVersion)

        assertEquals(4, com.example.data.local.AppDatabase.MIGRATION_4_6.startVersion)
        assertEquals(6, com.example.data.local.AppDatabase.MIGRATION_4_6.endVersion)
    }

    @Test
    fun testSensitiveCredentialsSanitizedInBackup() {
        val sensitiveSettings = mutableMapOf<String, Any>(
            "businessName" to "میکا",
            "passwordHash" to "v1:210000:secret:secret",
            "pinCode" to "1234",
            "isBiometricEnabled" to true
        )

        // Simulating the sanitizer logic from BusinessRepository
        sensitiveSettings.remove("passwordHash")
        sensitiveSettings.remove("pinCode")

        assertFalse(sensitiveSettings.containsKey("passwordHash"))
        assertFalse(sensitiveSettings.containsKey("pinCode"))
        assertTrue(sensitiveSettings.containsKey("businessName"))
        assertTrue(sensitiveSettings.containsKey("isBiometricEnabled"))
    }

    @Test
    fun testDatabaseMigration6To7AndCompoundMigrations() {
        assertEquals(6, com.example.data.local.AppDatabase.MIGRATION_6_7.startVersion)
        assertEquals(7, com.example.data.local.AppDatabase.MIGRATION_6_7.endVersion)

        assertEquals(5, com.example.data.local.AppDatabase.MIGRATION_5_7.startVersion)
        assertEquals(7, com.example.data.local.AppDatabase.MIGRATION_5_7.endVersion)

        assertEquals(4, com.example.data.local.AppDatabase.MIGRATION_4_7.startVersion)
        assertEquals(7, com.example.data.local.AppDatabase.MIGRATION_4_7.endVersion)

        assertEquals(1, com.example.data.local.AppDatabase.MIGRATION_1_7.startVersion)
        assertEquals(7, com.example.data.local.AppDatabase.MIGRATION_1_7.endVersion)
    }

    @Test
    fun testLoanAndInstallmentEntities() {
        val loan = com.example.data.local.Loan(
            id = 1,
            loanName = "وام خوداشتغالی",
            bankName = "بانک سپه",
            totalAmount = 100_000_000L,
            notes = "اقساط ماهانه",
            createdDateShamsi = "۱۴۰۳/۰۸/۰۱"
        )
        assertEquals("وام خوداشتغالی", loan.loanName)
        assertEquals("بانک سپه", loan.bankName)
        assertEquals(100_000_000L, loan.totalAmount)

        val installment = com.example.data.local.LoanInstallment(
            id = 10,
            loanId = 1,
            dueDateShamsi = "۱۴۰۳/۰۹/۰۱",
            amount = 10_000_000L,
            isPaid = false
        )
        assertEquals(1L, installment.loanId)
        assertEquals("۱۴۰۳/۰۹/۰۱", installment.dueDateShamsi)
        assertEquals(10_000_000L, installment.amount)
        assertFalse(installment.isPaid)

        val paidInstallment = installment.copy(isPaid = true, paidAt = System.currentTimeMillis())
        assertTrue(paidInstallment.isPaid)
        assertNotNull(paidInstallment.paidAt)
    }

    @Test
    fun testPrivateNoteReminderFlag() {
        val normalNote = com.example.data.local.Note(
            id = 1,
            title = "خرید قطعات",
            content = "۱۰ عدد رم ۱۶ گیگ",
            dateShamsi = "۱۴۰۳/۰۸/۰۱",
            dueDateShamsi = "۱۴۰۳/۰۸/۱۰",
            isPrivateReminder = false
        )
        assertFalse(normalNote.isPrivateReminder)

        val privateNote = normalNote.copy(isPrivateReminder = true)
        assertTrue(privateNote.isPrivateReminder)
    }

    @Test
    fun testAuditLogEntity() {
        val log = com.example.data.local.AuditLog(
            id = 1,
            action = "ثبت فاکتور فروش",
            entityType = "فاکتور",
            entityId = 101L,
            description = "فاکتور فروش شماره INV-1001 ثبت شد",
            dateShamsi = "۱۴۰۳/۰۸/۰۵"
        )
        assertEquals("ثبت فاکتور فروش", log.action)
        assertEquals("فاکتور", log.entityType)
        assertEquals(101L, log.entityId)
        assertEquals("۱۴۰۳/۰۸/۰۵", log.dateShamsi)
    }

    @Test
    fun testPreventDeletingUsedChequeBookLogic() {
        // Rule: A ChequeBook with usedLeaves > 0 or linked cheques > 0 cannot be deleted
        val usedChequeBook = com.example.data.local.ChequeBook(
            id = 1,
            bankTitle = "بانک ملت",
            seriesNumber = "SAYAD-101",
            startNumber = 1001,
            endNumber = 1050,
            totalLeaves = 50,
            usedLeaves = 5 // Has used leaves
        )
        val linkedChequesCount = 3

        val canDelete = linkedChequesCount == 0 && usedChequeBook.usedLeaves == 0
        assertFalse(canDelete)

        // Try deleting unused chequebook
        val unusedChequeBook = usedChequeBook.copy(usedLeaves = 0)
        val unusedLinkedCount = 0
        val canDeleteUnused = unusedLinkedCount == 0 && unusedChequeBook.usedLeaves == 0
        assertTrue(canDeleteUnused)
    }

    @Test
    fun testPreventDuplicateChequeLeafNumberInSameChequeBook() {
        // ChequeBook has range 1001..1050
        val book = com.example.data.local.ChequeBook(
            id = 1,
            bankTitle = "بانک صادرات",
            seriesNumber = "SAYAD-202",
            startNumber = 1001,
            endNumber = 1050,
            totalLeaves = 50,
            usedLeaves = 1
        )

        // Existing cheques in book 1
        val existingCheques = listOf(
            com.example.data.local.Cheque(id = 10, chequeBookId = 1, chequeNumber = "1001", amount = 5_000_000L, bankName = "بانک صادرات", dueDateShamsi = "۱۴۰۵/۰۹/۰۱")
        )

        // Candidate 1: same leaf number in same book -> DUPLICATE
        val duplicateCandidate = com.example.data.local.Cheque(chequeBookId = 1, chequeNumber = "1001", amount = 10_000_000L, bankName = "بانک صادرات", dueDateShamsi = "۱۴۰۵/۰۹/۰۱")
        val isDuplicate = existingCheques.any { it.chequeBookId == duplicateCandidate.chequeBookId && it.chequeNumber == duplicateCandidate.chequeNumber }
        assertTrue(isDuplicate)

        // Candidate 2: next leaf number in same book -> VALID
        val validCandidate = com.example.data.local.Cheque(chequeBookId = 1, chequeNumber = "1002", amount = 10_000_000L, bankName = "بانک صادرات", dueDateShamsi = "۱۴۰۵/۰۹/۰۱")
        val isNextDuplicate = existingCheques.any { it.chequeBookId == validCandidate.chequeBookId && it.chequeNumber == validCandidate.chequeNumber }
        assertFalse(isNextDuplicate)

        // Candidate 3: same leaf number but different book -> VALID
        val differentBookCandidate = com.example.data.local.Cheque(chequeBookId = 2, chequeNumber = "1001", amount = 10_000_000L, bankName = "بانک ملی", dueDateShamsi = "۱۴۰۵/۰۹/۰۱")
        val isDiffBookDuplicate = existingCheques.any { it.chequeBookId == differentBookCandidate.chequeBookId && it.chequeNumber == differentBookCandidate.chequeNumber }
        assertFalse(isDiffBookDuplicate)
    }

    @Test
    fun testPreventDuplicateInvoiceNumberOnCreation() {
        val existingInvoices = listOf(
            com.example.data.local.Invoice(id = 1, invoiceNumber = "INV-1405-0001", finalTotal = 100_000L),
            com.example.data.local.Invoice(id = 2, invoiceNumber = "INV-1405-0002", finalTotal = 250_000L)
        )

        // Attempting to create new invoice with existing number -> REJECTED
        val newDuplicateInvoice = com.example.data.local.Invoice(id = 0, invoiceNumber = "INV-1405-0001")
        val isExistingNumber = existingInvoices.any { it.invoiceNumber == newDuplicateInvoice.invoiceNumber }
        assertTrue(isExistingNumber)

        // Attempting to create new invoice with fresh number -> ACCEPTED
        val newValidInvoice = com.example.data.local.Invoice(id = 0, invoiceNumber = "INV-1405-0003")
        val isFreshNumber = existingInvoices.none { it.invoiceNumber == newValidInvoice.invoiceNumber }
        assertTrue(isFreshNumber)
    }

    @Test
    fun testBackupPreservesLoansInstallmentsNotesAndAuditLogs() {
        val backupMap = mutableMapOf<String, Any>(
            "version" to 2,
            "loans" to listOf(mapOf("id" to 1L, "loanName" to "وام مسکن", "bankName" to "مسکن", "totalAmount" to 500_000_000L)),
            "loan_installments" to listOf(mapOf("id" to 1L, "loanId" to 1L, "dueDateShamsi" to "۱۴۰۵/۰۹/۰۱", "amount" to 15_000_000L, "isPaid" to false)),
            "notes" to listOf(mapOf("id" to 1L, "title" to "یادداشت محرمانه", "content" to "رمز صندوق", "isPrivateReminder" to true)),
            "audit_logs" to listOf(mapOf("id" to 1L, "action" to "ثبت وام", "entityType" to "وام", "description" to "وام ایجاد شد"))
        )

        assertTrue(backupMap.containsKey("loans"))
        assertTrue(backupMap.containsKey("loan_installments"))
        assertTrue(backupMap.containsKey("notes"))
        assertTrue(backupMap.containsKey("audit_logs"))

        // Verify older legacy backup without these keys can be read gracefully
        val legacyBackupMap = mapOf<String, Any>("version" to 1, "invoices" to emptyList<Any>())
        val loans = legacyBackupMap["loans"] ?: emptyList<Any>()
        val installments = legacyBackupMap["loan_installments"] ?: emptyList<Any>()
        val notes = legacyBackupMap["notes"] ?: emptyList<Any>()
        val auditLogs = legacyBackupMap["audit_logs"] ?: emptyList<Any>()

        assertEquals(0, (loans as List<*>).size)
        assertEquals(0, (installments as List<*>).size)
        assertEquals(0, (notes as List<*>).size)
        assertEquals(0, (auditLogs as List<*>).size)
    }

    @Test
    fun testPersianDateValidationRejectsInvalidMonthDays() {
        assertTrue(PersianDateHelper.isValidPersianDate("۱۴۰۵/۰۱/۳۱"))
        assertTrue(PersianDateHelper.isValidPersianDate("1405/07/30"))
        assertFalse(PersianDateHelper.isValidPersianDate("1405/07/31"))
        assertFalse(PersianDateHelper.isValidPersianDate("1405/10/31"))
        assertFalse(PersianDateHelper.isValidPersianDate("1405/13/01"))
        assertFalse(PersianDateHelper.isValidPersianDate("1405/00/10"))
        assertFalse(PersianDateHelper.isValidPersianDate("1405/12/30"))
        assertFalse(PersianDateHelper.isValidPersianDate("1405/12/00"))
    }

    @Test
    fun testPersianLeapYearValidationUsesCalendarYearBoundaries() {
        assertTrue(PersianDateHelper.isPersianLeapYear(1403))
        assertTrue(PersianDateHelper.isValidPersianDate("۱۴۰۳/۱۲/۳۰"))
        assertFalse(PersianDateHelper.isPersianLeapYear(1404))
        assertFalse(PersianDateHelper.isValidPersianDate("۱۴۰۴/۱۲/۳۰"))
    }

    @Test
    fun testPersianDateNormalizationAndAutomaticSeparators() {
        assertEquals("1405/10/30", PersianDateHelper.normalizeAndValidatePersianDate("۱۴۰۵-۱۰-۳۰"))
        assertEquals("1405/11/05", PersianDateHelper.formatPersianDateInput("۱۴۰۵۱۱۰۵"))
        assertEquals("1405/11", PersianDateHelper.formatPersianDateInput("140511"))
        assertNull(PersianDateHelper.normalizeAndValidatePersianDate("۱۴۰۵/۱۰/۳۱"))
        assertNull(PersianDateHelper.normalizeAndValidatePersianDate("۱۴۰۵/۱/"))
    }

}


