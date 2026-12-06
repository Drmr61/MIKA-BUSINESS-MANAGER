package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.*
import com.example.data.accounting.ProportionalAmountCalculator
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.NavyLight
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.calculateStockShortages
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Keeps Compose invoice line totals identical to repository validation.
 * Currency values are integer units; quantity may be fractional. Calculate
 * from the decimal representation of the input and truncate only once.
 */
internal fun calculateInvoiceLineTotal(
    quantity: Double,
    unitPrice: Long,
    discount: Long
): Long? {
    if (!quantity.isFinite() || quantity <= 0.0 || unitPrice < 0L || discount < 0L) return null
    return try {
        val gross = BigDecimal.valueOf(quantity).multiply(BigDecimal.valueOf(unitPrice))
        if (gross.signum() < 0 || gross.compareTo(BigDecimal.valueOf(Long.MAX_VALUE)) > 0) {
            return null
        }
        val grossTotal = gross.setScale(0, RoundingMode.DOWN).longValueExact()
        if (discount > grossTotal) null else Math.subtractExact(grossTotal, discount)
    } catch (_: ArithmeticException) {
        null
    }
}

/** Exact incremental line amount for a partial return, including prior returns. */
internal fun calculateReturnInvoiceLineAmounts(
    sourceLine: InvoiceItem,
    previousReturnedQuantity: BigDecimal,
    returnedQuantity: Double
): Pair<Long, Long>? {
    if (!returnedQuantity.isFinite() || returnedQuantity <= 0.0 || sourceLine.quantity <= 0.0) return null
    return try {
        val sourceQuantity = BigDecimal.valueOf(sourceLine.quantity)
        val currentQuantity = BigDecimal.valueOf(returnedQuantity)
        val cumulativeQuantity = previousReturnedQuantity.add(currentQuantity)
        if (previousReturnedQuantity.signum() < 0 || cumulativeQuantity > sourceQuantity) return null

        val discount = ProportionalAmountCalculator.proratedDelta(
            sourceLine.discount, previousReturnedQuantity, cumulativeQuantity, sourceQuantity
        )
        val total = ProportionalAmountCalculator.multiplyQuantityByUnitPriceDelta(
            previousReturnedQuantity, cumulativeQuantity, sourceLine.unitPrice
        ) - discount
        if (total < 0L) null else discount to total
    } catch (_: ArithmeticException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateInvoiceScreen(
    viewModel: BusinessViewModel,
    initialType: String = "فروش",
    editingInvoice: InvoiceWithItems? = null,
    onClose: () -> Unit
) {
    val coroutineScope = rememberCoroutineScope()
    val customers by viewModel.customers.collectAsStateWithLifecycle()
    val products by viewModel.products.collectAsStateWithLifecycle()
    val invoices by viewModel.invoices.collectAsStateWithLifecycle()
    val allInvoiceItems by viewModel.repository.allInvoiceItems.collectAsStateWithLifecycle(initialValue = emptyList())
    val allAccounts by viewModel.accounts.collectAsStateWithLifecycle()
    val activeAccounts by viewModel.activeAccounts.collectAsStateWithLifecycle()
    val accounts = remember(activeAccounts, allAccounts) {
        if (activeAccounts.isNotEmpty()) activeAccounts else allAccounts
    }
    val chequeBooks by viewModel.activeChequeBooks.collectAsStateWithLifecycle()
    val pendingReceivableCheques by viewModel.pendingCheques.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    val editKey = editingInvoice?.invoice?.id ?: 0L
    var selectedSourceInvoice by remember(editKey) {
        mutableStateOf(editingInvoice?.invoice?.sourceInvoiceId?.let { sourceId ->
            invoices.find { it.id == sourceId }
        })
    }
    var showSourceInvoicePicker by remember { mutableStateOf(false) }
    LaunchedEffect(invoices, editKey) {
        val sourceId = editingInvoice?.invoice?.sourceInvoiceId
        if (sourceId != null) selectedSourceInvoice = invoices.find { it.id == sourceId }
    }
    val initialTaxPct = remember(editKey, settings) {
        val inv = editingInvoice?.invoice
        if (inv != null && inv.taxAmount > 0L) {
            val base = (inv.subtotal - inv.discountAmount).coerceAtLeast(1L)
            val pct = (inv.taxAmount * 100.0) / base
            String.format(java.util.Locale.US, "%.1f", pct).removeSuffix(".0")
        } else {
            val defaultPct = settings?.taxPercent ?: 10.0
            if (defaultPct == defaultPct.toLong().toDouble()) defaultPct.toLong().toString() else defaultPct.toString()
        }
    }

    var invoiceType by remember(editKey) { mutableStateOf(editingInvoice?.invoice?.type ?: initialType) }
    val isPurchaseReturn = invoiceType == "برگشت_خرید"
    val isReturnInvoice = invoiceType in listOf("برگشت_فروش", "برگشت_خرید")
    val isIncomingSettlement = invoiceType in listOf("فروش", "برگشت_خرید")
    var invoiceNumber by remember(editKey) { mutableStateOf(editingInvoice?.invoice?.invoiceNumber ?: "") }
    var dateShamsi by remember(editKey) { mutableStateOf(editingInvoice?.invoice?.dateShamsi ?: PersianDateHelper.getTodayPersianString()) }
    var dueDateShamsi by remember(editKey) { mutableStateOf(editingInvoice?.invoice?.dueDateShamsi ?: "") }

    var selectedCustomer by remember(editKey) {
        mutableStateOf<Customer?>(
            editingInvoice?.invoice?.let { inv ->
                customers.find { it.id == inv.customerId } ?: Customer(
                    id = inv.customerId,
                    name = inv.customerName
                )
            }
        )
    }
    LaunchedEffect(customers, editKey) {
        val inv = editingInvoice?.invoice
        if (inv != null && inv.customerId > 0L) {
            val matched = customers.find { it.id == inv.customerId }
            if (matched != null) selectedCustomer = matched
        }
    }
    var showCustomerPicker by remember { mutableStateOf(false) }
    var customerSearchQuery by remember { mutableStateOf("") }

    // Items in the invoice
    val invoiceItems = remember(editKey) {
        mutableStateListOf<InvoiceItem>().apply {
            if (editingInvoice != null) {
                addAll(editingInvoice.items)
            }
        }
    }
    val priorReturnIds = remember(invoices, editKey, selectedSourceInvoice, invoiceType) {
        val returnType = if (isPurchaseReturn) "برگشت_خرید" else "برگشت_فروش"
        invoices.filter { it.type == returnType && it.sourceInvoiceId == selectedSourceInvoice?.id && it.id != editKey && it.status == "قطعی" }
            .map { it.id }.toSet()
    }
    val priorReturnRowsBySourceItem = remember(allInvoiceItems, priorReturnIds) {
        allInvoiceItems.filter { it.invoiceId in priorReturnIds && it.sourceInvoiceItemId != null }
            .groupBy { it.sourceInvoiceItemId!! }
    }
    val returnedQuantityBySourceItem = remember(priorReturnRowsBySourceItem) {
        priorReturnRowsBySourceItem.mapValues { (_, rows) ->
            rows.fold(BigDecimal.ZERO) { total, row -> total.add(BigDecimal.valueOf(row.quantity)) }
        }
    }
    val priorReturnInvoices = remember(invoices, allInvoiceItems, priorReturnIds) {
        invoices.filter { priorInvoice ->
            priorInvoice.id in priorReturnIds && allInvoiceItems.any { row ->
                row.invoiceId == priorInvoice.id && row.sourceInvoiceItemId != null
            }
        }
    }
    val priorReturnSubtotal = remember(priorReturnInvoices) {
        priorReturnInvoices.fold(0L) { total, prior -> Math.addExact(total, prior.subtotal) }
    }
    val priorReturnDiscount = remember(priorReturnInvoices) {
        priorReturnInvoices.fold(0L) { total, prior -> Math.addExact(total, prior.discountAmount) }
    }
    val priorReturnTax = remember(priorReturnInvoices) {
        priorReturnInvoices.fold(0L) { total, prior -> Math.addExact(total, prior.taxAmount) }
    }
    val sourceItems = remember(allInvoiceItems, selectedSourceInvoice) {
        allInvoiceItems.filter { it.invoiceId == selectedSourceInvoice?.id }
    }
    val availableSourceItems = remember(sourceItems, returnedQuantityBySourceItem, invoiceItems.toList()) {
        sourceItems.filter { sourceItem ->
            val remaining = BigDecimal.valueOf(sourceItem.quantity)
                .subtract(returnedQuantityBySourceItem[sourceItem.id] ?: BigDecimal.ZERO)
            remaining.signum() > 0 && invoiceItems.none { it.sourceInvoiceItemId == sourceItem.id }
        }
    }
    var showAddProductDialog by remember { mutableStateOf(false) }

    // Overall discount and tax
    var discountInput by remember(editKey) { mutableStateOf(CurrencyFormatter.formatInput((editingInvoice?.invoice?.discountAmount ?: 0L).toString())) }
    var isTaxEnabled by remember(editKey) { mutableStateOf((editingInvoice?.invoice?.taxAmount ?: 0L) > 0L) }
    var taxPercentInput by remember(editKey) { mutableStateOf(initialTaxPct) }

    // Multi-Payment List (Simultaneous Payments: Cash, POS, Transfer, Cheque)
    val paymentDrafts = remember(editKey) { mutableStateListOf<InvoicePaymentDraft>() }
    var showAddPaymentDialog by remember { mutableStateOf(false) }
    var selectedAccountId by remember(editKey) { mutableStateOf<Long?>(editingInvoice?.invoice?.bankAccountId) }
    var notes by remember(editKey) { mutableStateOf(editingInvoice?.invoice?.notes ?: "") }

    var errorMessage by remember { mutableStateOf<String?>(null) }
    var hasRecordedPaymentHistory by remember(editKey) {
        mutableStateOf(editingInvoice?.invoice?.paidAmount?.let { it > 0L } ?: false)
    }
    var paymentHistoryCheckComplete by remember(editKey) { mutableStateOf(editingInvoice == null) }
    var pendingStockWarning by remember(editKey) { mutableStateOf<String?>(null) }
    var pendingAccountWarning by remember(editKey) { mutableStateOf<String?>(null) }
    var accountShortageConfirmed by remember(editKey) { mutableStateOf(false) }

    // Load existing payments for editing invoice
    LaunchedEffect(editingInvoice) {
        if (editingInvoice != null) {
            try {
                hasRecordedPaymentHistory = viewModel.repository.hasRecordedInvoicePaymentsDirect(editingInvoice.invoice.id)
            } catch (_: Exception) {
                // If history cannot be checked, keep the last item until the invoice is verified.
                hasRecordedPaymentHistory = true
            } finally {
                paymentHistoryCheckComplete = true
            }
            val payments = viewModel.repository.getPaymentsForInvoiceDirect(editingInvoice.invoice.id)
            paymentDrafts.clear()
            paymentDrafts.addAll(payments.map { p ->
                InvoicePaymentDraft(
                    persistedPaymentId = p.id,
                    method = p.method,
                    amount = p.amount,
                    bankAccountId = p.bankAccountId,
                    bankAccountTitle = p.bankAccountTitle,
                    trackingNumber = p.trackingNumber,
                    chequeBankName = if (p.method == "چک") p.bankAccountTitle else "",
                    chequeDrawerName = extractChequeNoteValue(p.notes, "صادرکننده"),
                    chequeDueDate = extractChequeNoteValue(p.notes, "سررسید"),
                    chequeBookId = extractChequeNoteValue(p.notes, "دسته‌چک").toLongOrNull(),
                    existingChequeId = p.chequeId,
                    notes = if (p.method == "چک") extractChequeNoteValue(p.notes, "توضیحات") else p.notes
                )
            })
        }
    }

    // Auto-generate invoice number initially or when type changes (only in create mode)
    LaunchedEffect(invoiceType, editKey) {
        if (editingInvoice == null) {
            invoiceNumber = viewModel.repository.generateInvoiceNumber(invoiceType)
        }
    }

    // Set default bank account / cash box from active accounts
    LaunchedEffect(accounts) {
        if (selectedAccountId == null && accounts.isNotEmpty()) {
            selectedAccountId = accounts.first().id
        }
    }

    // Calculations
    val subtotal = remember(invoiceItems.toList()) {
        invoiceItems.sumOf { it.totalPrice }
    }
    val sourceNetBeforeTax = selectedSourceInvoice?.let {
        (it.subtotal - it.discountAmount).coerceAtLeast(0L)
    } ?: 0L
    val cumulativeReturnSubtotal = runCatching { Math.addExact(priorReturnSubtotal, subtotal) }.getOrNull()
    val expectedPriorReturnDiscount = if (
        selectedSourceInvoice != null && selectedSourceInvoice!!.subtotal > 0L &&
        priorReturnSubtotal <= selectedSourceInvoice!!.subtotal
    ) {
        ProportionalAmountCalculator.prorateAmount(
            selectedSourceInvoice!!.discountAmount,
            BigDecimal.valueOf(priorReturnSubtotal),
            BigDecimal.valueOf(selectedSourceInvoice!!.subtotal)
        )
    } else 0L
    val priorReturnNetBeforeTax = priorReturnSubtotal - priorReturnDiscount
    val expectedPriorReturnTax = if (
        selectedSourceInvoice != null && sourceNetBeforeTax > 0L &&
        priorReturnNetBeforeTax in 0L..sourceNetBeforeTax
    ) {
        ProportionalAmountCalculator.prorateAmount(
            selectedSourceInvoice!!.taxAmount,
            BigDecimal.valueOf(priorReturnNetBeforeTax),
            BigDecimal.valueOf(sourceNetBeforeTax)
        )
    } else 0L
    val returnHistoryAligned = !isReturnInvoice || selectedSourceInvoice == null ||
        (priorReturnSubtotal <= selectedSourceInvoice!!.subtotal &&
            priorReturnDiscount == expectedPriorReturnDiscount &&
            priorReturnTax == expectedPriorReturnTax)
    val discount = if (isReturnInvoice && selectedSourceInvoice != null) {
        if (returnHistoryAligned && cumulativeReturnSubtotal != null &&
            cumulativeReturnSubtotal <= selectedSourceInvoice!!.subtotal
        ) {
            val cumulativeDiscount = if (selectedSourceInvoice!!.subtotal > 0L) {
                ProportionalAmountCalculator.prorateAmount(
                    selectedSourceInvoice!!.discountAmount,
                    BigDecimal.valueOf(cumulativeReturnSubtotal),
                    BigDecimal.valueOf(selectedSourceInvoice!!.subtotal)
                )
            } else 0L
            cumulativeDiscount - priorReturnDiscount
        } else 0L
    } else {
        CurrencyFormatter.parseLongInput(discountInput) ?: 0L
    }
    val afterDiscount = (subtotal - discount).coerceAtLeast(0L)
    val taxRate = (CurrencyFormatter.parseDoubleInput(taxPercentInput) ?: 0.0) / 100.0
    val cumulativeReturnNetBeforeTax = runCatching {
        Math.addExact(priorReturnNetBeforeTax, afterDiscount)
    }.getOrNull()
    val taxAmount = if (isReturnInvoice && selectedSourceInvoice != null) {
        if (returnHistoryAligned && cumulativeReturnNetBeforeTax != null &&
            sourceNetBeforeTax > 0L && cumulativeReturnNetBeforeTax <= sourceNetBeforeTax
        ) {
            val cumulativeTax = ProportionalAmountCalculator.prorateAmount(
                selectedSourceInvoice!!.taxAmount,
                BigDecimal.valueOf(cumulativeReturnNetBeforeTax),
                BigDecimal.valueOf(sourceNetBeforeTax)
            )
            cumulativeTax - priorReturnTax
        } else 0L
    } else if (isTaxEnabled) {
        (afterDiscount * taxRate).toLong()
    } else 0L
    val finalTotal = afterDiscount + taxAmount

    // Total paid from all simultaneous payments
    val totalPaid = remember(paymentDrafts.toList()) {
        paymentDrafts.sumOf { it.amount }
    }
    val remainingBalance = (finalTotal - totalPaid).coerceAtLeast(0L)
    // A finalized sale may become a receipt-only document after all its items are removed.
    // In that state, the original receipt rows must remain immutable.
    val isReceiptOnlySalesEdit = editingInvoice?.invoice?.type == "فروش" &&
        invoiceItems.isEmpty() &&
        paymentHistoryCheckComplete &&
        hasRecordedPaymentHistory &&
        paymentDrafts.isNotEmpty()

    val persistInvoice: () -> Unit = {
        coroutineScope.launch {
            try {
                val receiptOnlyPayments = if (isReceiptOnlySalesEdit) {
                    val original = viewModel.repository.getPaymentsForInvoiceDirect(editingInvoice!!.invoice.id)
                    require(original.isNotEmpty()) {
                        "سوابق ردیف‌های دریافت این فاکتور پیدا نشد؛ برای جلوگیری از تغییر گردش مالی، ذخیره انجام نشد."
                    }
                    original
                } else emptyList()

                val effectiveTotalPaid = if (isReceiptOnlySalesEdit) {
                    receiptOnlyPayments.sumOf { it.amount }
                } else totalPaid

                val determinedMethod = when {
                    (if (isReceiptOnlySalesEdit) receiptOnlyPayments.size else paymentDrafts.size) == 0 -> "نسیه"
                    (if (isReceiptOnlySalesEdit) receiptOnlyPayments.size else paymentDrafts.size) == 1 ->
                        if (isReceiptOnlySalesEdit) receiptOnlyPayments.first().method else paymentDrafts.first().method
                    else -> "ترکیبی_همزمان"
                }

                val effectiveDueDate = when {
                    dueDateShamsi.isNotBlank() -> dueDateShamsi
                    paymentDrafts.any { it.method == "چک" && it.chequeDueDate.isNotBlank() } ->
                        paymentDrafts.first { it.method == "چک" && it.chequeDueDate.isNotBlank() }.chequeDueDate
                    else -> ""
                }

                val invoice = Invoice(
                    id = editingInvoice?.invoice?.id ?: 0L,
                    invoiceNumber = editingInvoice?.invoice?.invoiceNumber ?: invoiceNumber,
                    type = invoiceType,
                    timestamp = editingInvoice?.invoice?.timestamp ?: System.currentTimeMillis(),
                    customerId = selectedCustomer?.id ?: 0L,
                    customerName = selectedCustomer?.name ?: "مشتری متفرقه",
                    dateShamsi = dateShamsi,
                    dueDateShamsi = effectiveDueDate,
                    subtotal = subtotal,
                    discountAmount = discount,
                    taxAmount = taxAmount,
                    finalTotal = finalTotal,
                    paidAmount = effectiveTotalPaid,
                    remainingBalance = (finalTotal - effectiveTotalPaid).coerceAtLeast(0L),
                    paymentMethod = determinedMethod,
                    bankAccountId = paymentDrafts.firstOrNull { it.bankAccountId != null }?.bankAccountId ?: selectedAccountId,
                    status = "قطعی",
                    notes = notes,
                    sourceInvoiceId = if (isReturnInvoice) selectedSourceInvoice?.id else null
                )

                val paymentsToSave = paymentDrafts.map { draft ->
                    val isSaleInvoice = invoice.type == "فروش"
                    val chequeBookPart = if (!isSaleInvoice && draft.chequeBookId != null) " | دسته‌چک: ${draft.chequeBookId}" else ""
                    InvoicePayment(
                        id = draft.persistedPaymentId ?: 0L,
                        invoiceId = editingInvoice?.invoice?.id ?: 0L,
                        invoiceNumber = invoice.invoiceNumber,
                        method = draft.method,
                        amount = draft.amount,
                        bankAccountId = draft.bankAccountId,
                        bankAccountTitle = if (draft.method == "چک") draft.chequeBankName.ifBlank { "بانک صادرکننده" } else draft.bankAccountTitle,
                        trackingNumber = draft.trackingNumber,
                        chequeId = draft.existingChequeId,
                        notes = if (draft.method == "چک") {
                            "بانک: ${draft.chequeBankName} | صادرکننده: ${draft.chequeDrawerName} | سررسید: ${draft.chequeDueDate}$chequeBookPart | توضیحات: ${draft.notes}".trim()
                        } else {
                            draft.notes
                        }
                    )
                }

                val paymentsToPersist = if (isReceiptOnlySalesEdit) receiptOnlyPayments else paymentsToSave

                // Purchase invoices and sales returns pay money out of selected accounts.
                // Existing finalized payments are first added back because the repository
                // reverses them atomically before applying edited invoice payments.
                val isOutgoingInvoice = invoice.type in listOf("خرید", "برگشت_فروش")
                if (isOutgoingInvoice && !accountShortageConfirmed) {
                    val previousPayments = editingInvoice
                        ?.takeIf { it.invoice.status == "قطعی" }
                        ?.let { viewModel.repository.getPaymentsForInvoiceDirect(it.invoice.id) }
                        .orEmpty()
                    val outgoingMethods = setOf("نقدی", "کارتخوان", "حواله_بانکی")
                    val oldOutflows = previousPayments
                        .filter { it.method in outgoingMethods && it.bankAccountId != null }
                        .groupBy { it.bankAccountId!! }
                        .mapValues { (_, rows) -> rows.sumOf { it.amount } }
                    val newOutflows = paymentsToPersist
                        .filter { it.method in outgoingMethods && it.bankAccountId != null }
                        .groupBy { it.bankAccountId!! }
                        .mapValues { (_, rows) -> rows.sumOf { it.amount } }
                    val affectedAccountIds = oldOutflows.keys + newOutflows.keys
                    val shortages = affectedAccountIds.mapNotNull { accountId ->
                        val account = accounts.firstOrNull { it.id == accountId } ?: return@mapNotNull null
                        val projectedBalance = account.currentBalance +
                            (oldOutflows[accountId] ?: 0L) -
                            (newOutflows[accountId] ?: 0L)
                        if (projectedBalance < 0L) {
                            "حساب «${account.title}»: کسری ${CurrencyFormatter.formatAmount(-projectedBalance, currency)} (مانده پس از ثبت: ${CurrencyFormatter.formatAmount(projectedBalance, currency)})"
                        } else null
                    }
                    if (shortages.isNotEmpty()) {
                        pendingAccountWarning = shortages.joinToString("\n")
                        return@launch
                    }
                }

                viewModel.repository.saveInvoiceWithItems(invoice, invoiceItems, paymentsToPersist)
                accountShortageConfirmed = false
                onClose()
            } catch (e: Exception) {
                accountShortageConfirmed = false
                errorMessage = e.message ?: "خطا در ثبت فاکتور"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (editingInvoice != null) "ویرایش فاکتور (${PersianDateHelper.toPersianDigits(editingInvoice.invoice.invoiceNumber)})"
                        else when (invoiceType) {
                            "فروش" -> "ثبت فاکتور فروش"
                            "برگشت_فروش" -> "ثبت برگشت از فروش"
                            "برگشت_خرید" -> "ثبت برگشت از خرید"
                            else -> "ثبت فاکتور خرید"
                        }
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.ArrowForward, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(
                        onClick = {
                            if (invoiceItems.isEmpty() && !isReceiptOnlySalesEdit) {
                                errorMessage = "فاکتور باید حداقل یک کالا یا خدمت داشته باشد؛ فقط فاکتور فروش دارای دریافت ثبت‌شده می‌تواند به سند دریافت بدون قلم تبدیل شود."
                                return@TextButton
                            }
                            if (selectedCustomer == null) {
                                errorMessage = "لطفاً طرف حساب (مشتری یا تأمین‌کننده) را مشخص کنید."
                                return@TextButton
                            }
                            if (isReturnInvoice && selectedSourceInvoice == null) {
                                errorMessage = if (isPurchaseReturn) "ابتدا فاکتور خرید اصلی را انتخاب کنید." else "ابتدا فاکتور فروش اصلی را انتخاب کنید."
                                return@TextButton
                            }

                            // Recorded payments cannot be converted into customer credit by deleting all sale lines.
                            if (totalPaid > finalTotal && !isReceiptOnlySalesEdit) {
                                errorMessage = "مجموع پرداخت‌ها/دریافت‌ها نباید از مبلغ نهایی فاکتور بیشتر باشد."
                                return@TextButton
                            }

                            // Negative stock is allowed, but the user must confirm the warning before save.
                            if (invoiceType == "فروش") {
                                val previousItems = editingInvoice
                                    ?.takeIf { it.invoice.type == "فروش" && it.invoice.status == "قطعی" }
                                    ?.items.orEmpty()
                                val shortages = calculateStockShortages(invoiceItems, products, previousItems)
                                if (shortages.isNotEmpty()) {
                                    pendingStockWarning = shortages.joinToString("\n") { shortage ->
                                        "${shortage.productName}: درخواست ${CurrencyFormatter.formatQuantity(shortage.requestedQuantity, shortage.unit)}، موجودی قابل استفاده ${CurrencyFormatter.formatQuantity(shortage.availableQuantity, shortage.unit)}"
                                    }
                                    return@TextButton
                                }
                            }

                            persistInvoice()
                        },
                        modifier = Modifier.testTag("save_invoice_button")
                    ) {
                        Text("ثبت قطعی", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    }
                }
            )
        }
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 40.dp)
        ) {
            // Error banner if any
            if (errorMessage != null) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = RoseExpense.copy(alpha = 0.15f)),
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Error, contentDescription = null, tint = RoseExpense)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(errorMessage!!, color = RoseExpense, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            // 1. Invoice Type Selector & Numbers
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = invoiceType == "فروش",
                        enabled = editingInvoice == null,
                        onClick = { invoiceType = "فروش"; selectedSourceInvoice = null; invoiceItems.clear() },
                        label = { Text("فاکتور فروش") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = invoiceType == "خرید",
                        enabled = editingInvoice == null,
                        onClick = { invoiceType = "خرید"; selectedSourceInvoice = null; invoiceItems.clear() },
                        label = { Text("فاکتور خرید") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = invoiceType == "برگشت_فروش",
                        enabled = editingInvoice == null,
                        onClick = { invoiceType = "برگشت_فروش"; selectedSourceInvoice = null; invoiceItems.clear() },
                        label = { Text("برگشت فروش") },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = invoiceType == "برگشت_خرید", enabled = editingInvoice == null,
                        onClick = { invoiceType = "برگشت_خرید"; selectedSourceInvoice = null; invoiceItems.clear() },
                        label = { Text("برگشت خرید") }, modifier = Modifier.weight(1f)
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = invoiceNumber,
                        onValueChange = { if (editingInvoice == null) invoiceNumber = it },
                        readOnly = editingInvoice != null,
                        label = { Text("شماره فاکتور") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = dateShamsi,
                        onValueChange = { dateShamsi = PersianDateHelper.formatDateInput(it) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        label = { Text("تاریخ شمسی") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
            }

            // 2. Customer / Supplier Selection
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { customerSearchQuery = ""; showCustomerPicker = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            val partyTitle = if (invoiceType == "فروش" || invoiceType == "برگشت_فروش") "مشتری (خریدار)" else "تأمین‌کننده (فروشنده)"
                            Text(
                                text = partyTitle,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = selectedCustomer?.name ?: "برای انتخاب طرف حساب کلیک کنید...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = if (selectedCustomer != null) FontWeight.Bold else FontWeight.Normal,
                                color = if (selectedCustomer != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (selectedCustomer != null && selectedCustomer!!.phone.isNotBlank()) {
                                Text(
                                    text = "تلفن: ${selectedCustomer!!.phone}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Icon(Icons.Default.PersonSearch, contentDescription = "Select Party")
                    }
                }
            }

            if (isReturnInvoice) {
                item {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (selectedCustomer == null) {
                                errorMessage = if (isPurchaseReturn) "ابتدا تأمین‌کننده را انتخاب کنید." else "ابتدا مشتری را انتخاب کنید."
                            } else {
                                showSourceInvoicePicker = true
                            }
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text(if (isPurchaseReturn) "فاکتور خرید اصلی" else "فاکتور فروش اصلی", style = MaterialTheme.typography.labelMedium)
                            Text(
                                selectedSourceInvoice?.let { "شماره ${it.invoiceNumber} • ${it.dateShamsi}" }
                                    ?: "برای انتخاب فاکتور اصلی لمس کنید",
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                if (isPurchaseReturn) "مقدار برگشتی، قیمت خرید و مانده تأمین‌کننده بر اساس همین فاکتور کنترل می‌شود." else "مقدار برگشتی و بهای خرید بر اساس همین فاکتور کنترل می‌شود.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            // 3. Invoice Items Header & Add Button
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "اقلام فاکتور (${CurrencyFormatter.formatInput(invoiceItems.size.toString())} ردیف)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Button(
                        onClick = {
                            if (isReturnInvoice && selectedSourceInvoice == null) {
                                if (selectedCustomer == null) errorMessage = if (isPurchaseReturn) "ابتدا تأمین‌کننده را انتخاب کنید." else "ابتدا مشتری را انتخاب کنید."
                                else showSourceInvoicePicker = true
                            } else {
                                showAddProductDialog = true
                            }
                        },
                        enabled = !isReturnInvoice || selectedSourceInvoice != null,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.testTag("add_item_to_invoice_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("افزودن کالا/خدمت", fontSize = 12.sp)
                    }
                }
            }

            // List of added items
            if (invoiceItems.isEmpty()) {
                item {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 12.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isReceiptOnlySalesEdit) {
                                    "این سند فقط شامل دریافت‌های قبلی مشتری است؛ دریافت‌ها هنگام ذخیره بدون تغییر حفظ می‌شوند."
                                } else {
                                    "هیچ کالایی اضافه نشده است. دکمه «افزودن کالا/خدمت» را بزنید."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                itemsIndexed(invoiceItems) { index, item ->
                    val linkedProduct = products.find { it.id == item.productId }
                    val isShortage = invoiceType == "فروش" && linkedProduct != null && !linkedProduct.isService && item.quantity > linkedProduct.currentStock

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isShortage) RoseExpense.copy(alpha = 0.08f) else MaterialTheme.colorScheme.surface
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${PersianDateHelper.toPersianDigits((index + 1).toString())}. ${item.productName}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${CurrencyFormatter.formatQuantity(item.quantity, item.unit)} × ${CurrencyFormatter.formatAmount(item.unitPrice, currency)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isShortage) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = "⚠️ هشدار: کسری موجودی انبار (موجودی فعلی: ${linkedProduct?.let { CurrencyFormatter.formatQuantity(it.currentStock, it.unit) } ?: "—"})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RoseExpense,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (item.discount > 0) {
                                    Text(
                                        text = "تخفیف ردیف: ${CurrencyFormatter.formatAmount(item.discount, currency)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RoseExpense
                                    )
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = CurrencyFormatter.formatAmount(item.totalPrice, currency),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                IconButton(
                                    onClick = {
                                        // Removing the final line is allowed. A finalized sale with
                                        // existing receipts becomes a receipt-only document; the
                                        // repository preserves its original payment rows unchanged.
                                        invoiceItems.removeAt(index)
                                    }
                                ) {
                                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = RoseExpense)
                                }
                            }
                        }
                    }
                }
            }

            // 4. Discounts, Taxes & Financial Summary Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "محاسبات مالی و تخفیف",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        // Discount & Tax inputs
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = if (isReturnInvoice) CurrencyFormatter.formatInput(discount.toString()) else discountInput,
                                onValueChange = { if (!isReturnInvoice) discountInput = CurrencyFormatter.formatInput(it) },
                                label = { Text("تخفیف کل ($currency)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                readOnly = isReturnInvoice
                            )

                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = if (isReturnInvoice) (selectedSourceInvoice?.taxAmount ?: 0L) > 0L else isTaxEnabled,
                                        onCheckedChange = { if (!isReturnInvoice) isTaxEnabled = it },
                                        enabled = !isReturnInvoice
                                    )
                                    Text(
                                        if (isReturnInvoice) "مالیات طبق فاکتور اصلی" else "مالیات ارزش افزوده",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                if (isTaxEnabled && !isReturnInvoice) {
                                    OutlinedTextField(
                                        value = taxPercentInput,
                                        onValueChange = { taxPercentInput = it },
                                        label = { Text("درصد مالیات %") },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true
                                    )
                                } else if (isReturnInvoice && (selectedSourceInvoice?.taxAmount ?: 0L) > 0L) {
                                    Text(
                                        "مالیات به نسبت مبلغ برگشتی از فاکتور اصلی محاسبه می‌شود.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }

                        Divider(modifier = Modifier.padding(vertical = 12.dp))

                        if (isReturnInvoice && !returnHistoryAligned) {
                            Text(
                                "سوابق برگشت‌های قبلی با تخصیص تجمعی تخفیف و مالیات سازگار نیست؛ برای جلوگیری از اختلاف حساب، ابتدا باید سوابق تطبیق داده شوند.",
                                color = RoseExpense,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }

                        // Summary lines
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("جمع اقلام:", style = MaterialTheme.typography.bodyMedium)
                            Text(CurrencyFormatter.formatAmount(subtotal, currency), style = MaterialTheme.typography.bodyMedium)
                        }

                        if (discount > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("تخفیف کلی:", style = MaterialTheme.typography.bodyMedium, color = RoseExpense)
                                Text("- " + CurrencyFormatter.formatAmount(discount, currency), style = MaterialTheme.typography.bodyMedium, color = RoseExpense)
                            }
                        }

                        if (taxAmount > 0) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("مالیات:", style = MaterialTheme.typography.bodyMedium)
                                Text("+ " + CurrencyFormatter.formatAmount(taxAmount, currency), style = MaterialTheme.typography.bodyMedium)
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                "مبلغ نهایی قابل پرداخت:",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                CurrencyFormatter.formatAmount(finalTotal, currency),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                    }
                }
            }

            // 5. Multi-Payment Details Card (Simultaneous Payment Methods: Cash, POS, Transfer, Cheque)
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        val isSale = isIncomingSettlement
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = if (isSale) "روش‌های دریافت وجه و تسویه (همزمان)" else "روش‌های پرداخت وجه و تسویه فاکتور (همزمان)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (isSale) "ثبت همزمان نقد، پوز، حواله و چک صیادی دریافتی" else "ثبت همزمان نقد، پوز، حواله و چک صیادی صادره/پرداختی",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Button(
                                onClick = { showAddPaymentDialog = true },
                                enabled = !isReceiptOnlySalesEdit,
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (isSale) "افزودن دریافت +" else "افزودن پرداخت +", fontSize = 12.sp)
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        // Added Payments List
                        if (paymentDrafts.isEmpty()) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (isSale) "هیچ دریافتی ثبت نشده است. کل مبلغ فاکتور به صورت نسیه ثبت خواهد شد."
                                        else "هیچ پرداختی ثبت نشده است. کل فاکتور خرید به صورت بستانکاری تأمین‌کننده منظور خواهد شد.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                paymentDrafts.forEachIndexed { index, draft ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(8.dp),
                                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Row(
                                                modifier = Modifier.weight(1f),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                val (icon, color) = when (draft.method) {
                                                    "نقدی" -> Pair(Icons.Default.Money, EmeraldSuccess)
                                                    "کارتخوان" -> Pair(Icons.Default.CreditCard, MaterialTheme.colorScheme.primary)
                                                    "حواله_بانکی" -> Pair(Icons.Default.AccountBalance, NavyLight)
                                                    "چک" -> Pair(Icons.Default.ReceiptLong, Color(0xFFD97706))
                                                    else -> Pair(Icons.Default.Payments, EmeraldSuccess)
                                                }
                                                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(22.dp))
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column {
                                                    val methodTitle = when (draft.method) {
                                                        "نقدی" -> if (isSale) "دریافت نقدی" else "پرداخت نقدی"
                                                        "کارتخوان" -> "کارتخوان (${draft.bankAccountTitle})"
                                                        "حواله_بانکی" -> "حواله / انتقال بانکی (${draft.bankAccountTitle})"
                                                        "چک" -> if (isSale) "چک صیادی دریافتی (${draft.chequeBankName})" else "چک صیادی صادره/پرداختی (${draft.chequeBankName})"
                                                        PaymentMethod.RECEIVED_CHEQUE -> "چک دریافتی مشتری (${draft.trackingNumber})"
                                                        else -> draft.method
                                                    }
                                                    Text(methodTitle, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium)

                                                    val subInfo = when (draft.method) {
                                                        "چک" -> "سررسید: ${draft.chequeDueDate} | صیادی: ${draft.trackingNumber} | طرف حساب: ${draft.chequeDrawerName}"
                                                        "کارتخوان", "حواله_بانکی" -> if (draft.trackingNumber.isNotBlank()) "پیگیری: ${draft.trackingNumber}" else ""
                                                        else -> draft.notes
                                                    }
                                                    if (subInfo.isNotBlank()) {
                                                        Text(subInfo, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                            }

                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(
                                                    text = CurrencyFormatter.formatAmount(draft.amount, currency),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = EmeraldSuccess
                                                )
                                                IconButton(
                                                    onClick = { if (!isReceiptOnlySalesEdit) paymentDrafts.removeAt(index) },
                                                    enabled = !isReceiptOnlySalesEdit
                                                ) {
                                                    Icon(
                                                        Icons.Default.DeleteOutline,
                                                        contentDescription = if (isReceiptOnlySalesEdit) "دریافت قطعی حفظ می‌شود" else "حذف دریافت",
                                                        tint = if (isReceiptOnlySalesEdit) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f) else RoseExpense
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // Quick fill buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (remainingBalance > 0) {
                                        val defaultAcc = accounts.firstOrNull { it.type == "صندوق" } ?: accounts.firstOrNull()
                                        paymentDrafts.add(
                                            InvoicePaymentDraft(
                                                method = "نقدی",
                                                amount = remainingBalance,
                                                bankAccountId = defaultAcc?.id,
                                                bankAccountTitle = defaultAcc?.title ?: "صندوق نقدی"
                                            )
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                enabled = !isReceiptOnlySalesEdit,
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(if (isSale) "تسویه نقد" else "پرداخت نقد", fontSize = 11.sp)
                            }

                            OutlinedButton(
                                onClick = {
                                    if (remainingBalance > 0) {
                                        val posAcc = accounts.firstOrNull { it.type in listOf("کارتخوان", "بانک") } ?: accounts.firstOrNull()
                                        paymentDrafts.add(
                                            InvoicePaymentDraft(
                                                method = "کارتخوان",
                                                amount = remainingBalance,
                                                bankAccountId = posAcc?.id,
                                                bankAccountTitle = posAcc?.title ?: "کارتخوان",
                                                trackingNumber = "POS-${System.currentTimeMillis() % 100000}"
                                            )
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(if (isSale) "تسویه پوز" else "پرداخت پوز", fontSize = 11.sp)
                            }

                            OutlinedButton(
                                onClick = {
                                    if (remainingBalance > 0) {
                                        val bankAcc = accounts.firstOrNull { it.type == "بانک" } ?: accounts.firstOrNull()
                                        paymentDrafts.add(
                                            InvoicePaymentDraft(
                                                method = "حواله_بانکی",
                                                amount = remainingBalance,
                                                bankAccountId = bankAcc?.id,
                                                bankAccountTitle = bankAcc?.title ?: "بانک",
                                                trackingNumber = "TRF-${System.currentTimeMillis() % 100000}"
                                            )
                                        )
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                            ) {
                                Text(if (isSale) "تسویه حواله" else "پرداخت حواله", fontSize = 11.sp)
                            }

                            if (paymentDrafts.isNotEmpty() && !isReceiptOnlySalesEdit) {
                                OutlinedButton(
                                    onClick = { paymentDrafts.clear() },
                                    modifier = Modifier.weight(0.9f),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                                ) {
                                    Text("نسیه کامل", fontSize = 11.sp, color = RoseExpense)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Divider()
                        Spacer(modifier = Modifier.height(10.dp))

                        // Summary: Total paid and remaining balance
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(if (isSale) "مجموع دریافتی‌های همزمان:" else "مجموع پرداختی‌های همزمان:", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                CurrencyFormatter.formatAmount(totalPaid, currency),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldSuccess
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(when (invoiceType) { "فروش" -> "مانده طلب / نسیه:"; "برگشت_فروش" -> "مانده پرداخت به مشتری:"; "برگشت_خرید" -> "مانده طلب از تأمین‌کننده:"; else -> "مانده بدهی به تأمین‌کننده:" }, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                CurrencyFormatter.formatAmount(remainingBalance, currency),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (remainingBalance > 0) RoseExpense else EmeraldSuccess
                            )
                        }

                        if (totalPaid > finalTotal && !isReceiptOnlySalesEdit) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Card(
                                colors = CardDefaults.cardColors(containerColor = RoseExpense.copy(alpha = 0.12f)),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = "توجه: مجموع پرداخت‌ها/دریافت‌ها بیشتر از مبلغ فاکتور است (${CurrencyFormatter.formatAmount(totalPaid - finalTotal, currency)} مازاد).",
                                    color = RoseExpense,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 6. Notes
            item {
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("توضیحات و شرایط فاکتور") },
                    modifier = Modifier.fillMaxWidth(),
                    maxLines = 3
                )
            }
        }
    }

    // Customer Selection Dialog
    if (showCustomerPicker) {
        val filteredCustomers = remember(customers, customerSearchQuery, invoiceType) {
            // Normalize Persian/Arabic characters and zero-width non-joiners used by older records.
            fun normalizeFa(value: String): String = value
                .replace('ي', 'ی')
                .replace('ك', 'ک')
                .replace("\u200c", "")
                .replace(" ", "")
                .trim()

            val query = normalizeFa(customerSearchQuery)
            customers.filter { customer ->
                val type = normalizeFa(customer.type)
                val roleMatches = if (invoiceType == "فروش" || invoiceType == "برگشت_فروش") {
                    type in setOf("مشتری", "هردو", "مشتریوتأمینکننده")
                } else {
                    // Purchase invoices must also find counterparties created in older versions
                    // as customers rather than suppliers.
                    true
                }
                val searchMatches = query.isBlank() ||
                    normalizeFa(customer.name).contains(query) ||
                    normalizeFa(customer.phone).contains(query) ||
                    normalizeFa(customer.code).contains(query)
                roleMatches && searchMatches
            }.sortedWith(
                compareBy<Customer> {
                    if (invoiceType in listOf("خرید", "برگشت_خرید") &&
                        normalizeFa(it.type) in setOf("تأمینکننده", "تامینکننده", "تأمینکنده")) 0 else 1
                }.thenBy { it.name }
            )
        }

        AlertDialog(
            onDismissRequest = { showCustomerPicker = false },
            title = { Text(if (invoiceType == "فروش" || invoiceType == "برگشت_فروش") "انتخاب مشتری" else "انتخاب تأمین‌کننده یا طرف حساب") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = customerSearchQuery,
                        onValueChange = { customerSearchQuery = it },
                        placeholder = { Text("جستجوی نام یا تلفن...") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredCustomers.size) { idx ->
                            val c = filteredCustomers[idx]
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedCustomer = c
                                        if (selectedSourceInvoice?.customerId != c.id) {
                                            selectedSourceInvoice = null
                                            invoiceItems.clear()
                                        }
                                        showCustomerPicker = false
                                    },
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(c.name, fontWeight = FontWeight.Bold)
                                        if (c.phone.isNotBlank()) {
                                            Text(c.phone, style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (invoiceType == "خرید") {
                                            Text(
                                                "نوع ثبت‌شده: ${c.type}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (c.currentBalance != 0L) {
                                        Text(
                                            text = if (c.currentBalance > 0) "بدهکار" else "بستانکار",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (c.currentBalance > 0) RoseExpense else EmeraldSuccess
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showCustomerPicker = false
                    viewModel.openCustomerDialog(Customer(type = if (invoiceType == "فروش" || invoiceType == "برگشت_فروش") "مشتری" else "تأمین‌کننده"))
                }) {
                    Text("+ تعریف طرف حساب جدید")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomerPicker = false }) {
                    Text("بستن")
                }
            }
        )
    }

    if (showSourceInvoicePicker) {
        val sourceType = if (isPurchaseReturn) "خرید" else "فروش"
        val selectableSourceInvoices = invoices.filter {
            it.type == sourceType &&
                it.status == "قطعی" &&
                selectedCustomer != null &&
                it.customerId == selectedCustomer!!.id
        }
        AlertDialog(
            onDismissRequest = { showSourceInvoicePicker = false },
            title = { Text(if (isPurchaseReturn) "انتخاب فاکتور خرید اصلی" else "انتخاب فاکتور فروش اصلی") },
            text = {
                if (selectableSourceInvoices.isEmpty()) {
                    Text(if (isPurchaseReturn) "برای این تأمین‌کننده فاکتور خرید قطعی یافت نشد." else "برای این مشتری فاکتور فروش قطعی یافت نشد.")
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(selectableSourceInvoices) { _, source ->
                            Card(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    selectedSourceInvoice = source
                                    invoiceItems.clear()
                                    showSourceInvoicePicker = false
                                },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selectedSourceInvoice?.id == source.id)
                                        MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text("فاکتور ${source.invoiceNumber}", fontWeight = FontWeight.Bold)
                                    Text("${source.dateShamsi} • ${source.customerName}")
                                    Text("مبلغ: ${CurrencyFormatter.formatAmount(source.finalTotal, currency)}")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSourceInvoicePicker = false }) { Text("بستن") }
            }
        )
    }

    // Add Product Item Dialog
    if (showAddProductDialog) {
        var selectedProduct by remember { mutableStateOf<Product?>(null) }
        var selectedSourceLine by remember { mutableStateOf<InvoiceItem?>(null) }
        var productSearch by remember { mutableStateOf("") }
        var quantityInput by remember { mutableStateOf("1") }
        var unitPriceInput by remember { mutableStateOf(CurrencyFormatter.formatInput("0")) }
        var discountItemInput by remember { mutableStateOf(CurrencyFormatter.formatInput("0")) }

        val filteredProducts = remember(products, productSearch, invoiceType, availableSourceItems) {
            products.filter { product ->
                (productSearch.isBlank() || product.name.contains(productSearch, ignoreCase = true) || product.code.contains(productSearch)) &&
                    (!isReturnInvoice || availableSourceItems.any { it.productId == product.id })
            }
        }

        AlertDialog(
            onDismissRequest = { showAddProductDialog = false },
            title = { Text("افزودن کالا یا خدمت به فاکتور") },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (selectedProduct == null) {
                        OutlinedTextField(
                            value = productSearch,
                            onValueChange = { productSearch = it },
                            placeholder = { Text("جستجوی نام کالا یا کد...") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 240.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(filteredProducts.size) { idx ->
                                val p = filteredProducts[idx]
                                Card(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedProduct = p
                                            val sourceLine = if (isReturnInvoice) {
                                                availableSourceItems.filter { it.productId == p.id }.maxByOrNull { it.quantity - ((returnedQuantityBySourceItem[it.id] ?: BigDecimal.ZERO).toDouble()) }
                                            } else null
                                            selectedSourceLine = sourceLine
                                            if (sourceLine != null) {
                                                val remaining = sourceLine.quantity - ((returnedQuantityBySourceItem[sourceLine.id] ?: BigDecimal.ZERO).toDouble())
                                                val initialReturnQty = minOf(1.0, remaining).coerceAtLeast(0.0)
                                                quantityInput = CurrencyFormatter.formatQuantityInput(initialReturnQty.toString())
                                                val previousReturnedQuantity = returnedQuantityBySourceItem[sourceLine.id] ?: BigDecimal.ZERO
                                                val proratedDiscount = calculateReturnInvoiceLineAmounts(
                                                    sourceLine, previousReturnedQuantity, initialReturnQty
                                                )?.first ?: 0L
                                                discountItemInput = CurrencyFormatter.formatInput(proratedDiscount.toString())
                                            }
                                            unitPriceInput = CurrencyFormatter.formatInput(
                                                when {
                                                    isReturnInvoice -> sourceLine?.unitPrice ?: p.salePrice
                                                    invoiceType == "فروش" -> p.salePrice
                                                    else -> p.purchasePrice
                                                }.toString()
                                            )
                                        },
                                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column {
                                            Text(p.name, fontWeight = FontWeight.Bold)
                                            val sourcePrice = availableSourceItems.firstOrNull { it.productId == p.id }?.unitPrice
                                            val priceLabel = when (invoiceType) {
                                                "فروش" -> "فروش: ${CurrencyFormatter.formatAmount(p.salePrice, currency)}"
                                                "برگشت_فروش", "برگشت_خرید" -> "قیمت فاکتور اصلی: ${CurrencyFormatter.formatAmount(sourcePrice ?: p.salePrice, currency)}"
                                                else -> "خرید: ${CurrencyFormatter.formatAmount(p.purchasePrice, currency)}"
                                            }
                                            Text(priceLabel, style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (!p.isService) {
                                            Text(
                                                "موجودی: ${CurrencyFormatter.formatQuantity(p.currentStock, p.unit)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (p.isLowStock) RoseExpense else EmeraldSuccess
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        // Product configured, edit qty and price
                        Text(
                            text = "کالای انتخابی: ${selectedProduct!!.name}",
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = quantityInput,
                                onValueChange = {
                                    quantityInput = CurrencyFormatter.formatQuantityInput(it)
                                    if (isReturnInvoice && selectedSourceLine != null) {
                                        val enteredQty = CurrencyFormatter.parseDoubleInput(quantityInput) ?: 0.0
                                        val previousReturnedQuantity = returnedQuantityBySourceItem[selectedSourceLine!!.id] ?: BigDecimal.ZERO
                                        val proportionalDiscount = calculateReturnInvoiceLineAmounts(
                                            selectedSourceLine!!, previousReturnedQuantity, enteredQty
                                        )?.first ?: 0L
                                        discountItemInput = CurrencyFormatter.formatInput(proportionalDiscount.toString())
                                    }
                                },
                                label = { Text("تعداد (${selectedProduct!!.unit})") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = unitPriceInput,
                                onValueChange = { unitPriceInput = CurrencyFormatter.formatInput(it) },
                                label = { Text("قیمت واحد") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1.2f),
                                singleLine = true,
                                readOnly = isReturnInvoice
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = discountItemInput,
                            onValueChange = { discountItemInput = CurrencyFormatter.formatInput(it) },
                            label = { Text("تخفیف این ردیف ($currency)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            readOnly = isReturnInvoice
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                        val qty = CurrencyFormatter.parseDoubleInput(quantityInput) ?: 0.0
                        val isQuantityValid = qty.isFinite() && qty > 0.0
                        val sourceRemaining = selectedSourceLine?.let {
                            it.quantity - ((returnedQuantityBySourceItem[it.id] ?: BigDecimal.ZERO).toDouble())
                        } ?: 0.0
                        val withinReturnableQuantity = !isReturnInvoice ||
                            (selectedSourceLine != null && qty <= sourceRemaining + 1e-9)
                        val prc = CurrencyFormatter.parseLongInput(unitPriceInput) ?: -1L
                        val disc = CurrencyFormatter.parseLongInput(discountItemInput) ?: -1L
                        val returnLineAmounts = if (isReturnInvoice && selectedSourceLine != null) {
                            calculateReturnInvoiceLineAmounts(
                                selectedSourceLine!!,
                                returnedQuantityBySourceItem[selectedSourceLine!!.id] ?: BigDecimal.ZERO,
                                qty
                            )
                        } else null
                        val rowTotal = if (isReturnInvoice) returnLineAmounts?.second
                            else calculateInvoiceLineTotal(qty, prc, disc)

                        val isStockInsufficient = invoiceType == "فروش" && !selectedProduct!!.isService && qty > selectedProduct!!.currentStock

                        if (isReturnInvoice && selectedSourceLine != null) {
                            Text(
                                text = "حداکثر مقدار قابل برگشت: ${CurrencyFormatter.formatQuantity(sourceRemaining, selectedProduct!!.unit)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        if (!withinReturnableQuantity) {
                            Text(
                                text = "مقدار برگشتی از مقدار باقی‌مانده در فاکتور اصلی بیشتر است.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RoseExpense,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (!isQuantityValid) {
                            Text(
                                text = "تعداد باید عددی معتبر و بزرگتر از صفر باشد.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RoseExpense,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                        }

                        if (isStockInsufficient) {
                            Card(
                                colors = CardDefaults.cardColors(containerColor = RoseExpense.copy(alpha = 0.12f)),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Warning, contentDescription = null, tint = RoseExpense, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "⚠️ هشدار کسری موجودی: موجودی فعلی ${CurrencyFormatter.formatQuantity(selectedProduct!!.currentStock, selectedProduct!!.unit)} است؛ مقدار درخواستی ${CurrencyFormatter.formatQuantity(qty, selectedProduct!!.unit)} می‌باشد. فاکتور قابل ثبت است.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = RoseExpense,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }

                        Text(
                            text = "جمع این ردیف: ${CurrencyFormatter.formatAmount(rowTotal ?: 0L, currency)}",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium
                        )

                        TextButton(onClick = { selectedProduct = null }) {
                            Text("انتخاب کالای دیگر")
                        }
                    }
                }
            },
            confirmButton = {
                if (selectedProduct != null) {
                    val qty = CurrencyFormatter.parseDoubleInput(quantityInput) ?: 0.0
                    val isStockInsufficient = invoiceType == "فروش" && !selectedProduct!!.isService && qty > selectedProduct!!.currentStock
                    // Insufficient stock is a warning only; only invalid quantities block adding the item.
                    val sourceRemaining = selectedSourceLine?.let {
                        it.quantity - ((returnedQuantityBySourceItem[it.id] ?: BigDecimal.ZERO).toDouble())
                    } ?: 0.0
                    val prc = CurrencyFormatter.parseLongInput(unitPriceInput) ?: -1L
                    val disc = CurrencyFormatter.parseLongInput(discountItemInput) ?: -1L
                    val returnLineAmounts = if (isReturnInvoice && selectedSourceLine != null) {
                        calculateReturnInvoiceLineAmounts(
                            selectedSourceLine!!,
                            returnedQuantityBySourceItem[selectedSourceLine!!.id] ?: BigDecimal.ZERO,
                            qty
                        )
                    } else null
                    val calculatedRowTotal = if (isReturnInvoice) returnLineAmounts?.second
                        else calculateInvoiceLineTotal(qty, prc, disc)
                    val isQuantityValid = qty.isFinite() && qty > 0.0
                    val canAdd = isQuantityValid &&
                        calculatedRowTotal != null &&
                        (!isReturnInvoice ||
                            (selectedSourceLine != null && qty <= sourceRemaining + 1e-9))

                    Button(
                        onClick = {
                            if (!canAdd) return@Button
                            val prod = selectedProduct!!
                            val prc = CurrencyFormatter.parseLongInput(unitPriceInput) ?: return@Button
                            val disc = CurrencyFormatter.parseLongInput(discountItemInput) ?: return@Button
                            val rowTotal = if (isReturnInvoice) {
                                calculateReturnInvoiceLineAmounts(
                                    selectedSourceLine ?: return@Button,
                                    returnedQuantityBySourceItem[selectedSourceLine!!.id] ?: BigDecimal.ZERO,
                                    qty
                                )?.let { amounts ->
                                    if (disc != amounts.first) return@Button
                                    amounts.second
                                } ?: return@Button
                            } else calculateInvoiceLineTotal(qty, prc, disc) ?: return@Button

                            invoiceItems.add(
                                InvoiceItem(
                                    productId = prod.id,
                                    productName = prod.name,
                                    unit = prod.unit,
                                    quantity = qty,
                                    unitPrice = prc,
                                    purchaseUnitCost = if (isReturnInvoice) {
                                        selectedSourceLine?.purchaseUnitCost ?: if (isPurchaseReturn) selectedSourceLine?.unitPrice else prod.purchasePrice
                                    } else prod.purchasePrice,
                                    sourceInvoiceItemId = selectedSourceLine?.id,
                                    discount = disc,
                                    totalPrice = rowTotal
                                )
                            )
                            showAddProductDialog = false
                        },
                        enabled = canAdd
                    ) {
                        Text(
                            when {
                                canAdd -> "افزودن به فاکتور"
                                !isQuantityValid -> "تعداد معتبر وارد کنید"
                                calculatedRowTotal == null -> "قیمت یا تخفیف ردیف نامعتبر است"
                                else -> "مقدار برگشت از حد مجاز بیشتر است"
                            }
                        )
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddProductDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }

    // Multi-Payment Dialog (Cash, POS, Transfer, Cheque)
    if (showAddPaymentDialog) {
        val isSale = isIncomingSettlement
        var paymentMethodChoice by remember { mutableStateOf("نقدی") }
        var paymentAmountInput by remember { mutableStateOf(CurrencyFormatter.formatInput(remainingBalance.toString())) }
        var selectedBankAccountId by remember { mutableStateOf(accounts.firstOrNull()?.id) }
        var trackingInput by remember { mutableStateOf("") }
        var notesInput by remember { mutableStateOf("") }

        // Cheque specific fields
        var chequeNumberInput by remember { mutableStateOf("") }
        var chequeBankNameInput by remember { mutableStateOf("") }
        var chequeDrawerNameInput by remember {
            mutableStateOf(if (isSale) (selectedCustomer?.name ?: "") else (settings?.ownerName ?: "مدیریت"))
        }
        var chequeDueDateInput by remember { mutableStateOf(dueDateShamsi.ifBlank { PersianDateHelper.getTodayPersianString() }) }
        var selectedChequeBookId by remember { mutableStateOf<Long?>(null) }
        var selectedReceivedChequeId by remember { mutableStateOf<Long?>(null) }
        val selectableBooks = remember(chequeBooks) {
            chequeBooks.filter { it.isActive && it.usedLeaves < it.totalLeaves }
        }

        AlertDialog(
            onDismissRequest = { showAddPaymentDialog = false },
            title = { Text(if (isSale) "افزودن روش دریافت وجه (همزمان)" else "افزودن روش پرداخت وجه فاکتور (همزمان)") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                ) {
                    Text(if (isSale) "روش دریافت:" else "روش پرداخت:", style = MaterialTheme.typography.labelMedium)
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        (if (invoiceType == "خرید") listOf("نقدی", "کارتخوان", "حواله_بانکی", "چک", PaymentMethod.RECEIVED_CHEQUE) else listOf("نقدی", "کارتخوان", "حواله_بانکی", "چک")).forEach { m ->
                            val label = when (m) {
                                "نقدی" -> "نقد"
                                "کارتخوان" -> "پوز"
                                "حواله_بانکی" -> "حواله"
                                "چک" -> if (isSale) "چک دریافتی جدید" else "چک صادره"
                                PaymentMethod.RECEIVED_CHEQUE -> "خرج چک دریافتی مشتری"
                                else -> m
                            }
                            FilterChip(
                                selected = paymentMethodChoice == m,
                                onClick = {
                                    paymentMethodChoice = m
                                    if (m == "کارتخوان" && trackingInput.isBlank()) {
                                        trackingInput = "POS-${System.currentTimeMillis() % 100000}"
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = paymentAmountInput,
                        onValueChange = { paymentAmountInput = CurrencyFormatter.formatInput(it) },
                        label = { Text(if (isSale) "مبلغ دریافتی ($currency)" else "مبلغ پرداختی ($currency)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = paymentMethodChoice != PaymentMethod.RECEIVED_CHEQUE
                    )

                    when (paymentMethodChoice) {
                        "نقدی" -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(if (isSale) "صندوق / حساب واریز نقدی:" else "صندوق / حساب پرداخت نقدی:", style = MaterialTheme.typography.labelSmall)
                            accounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedBankAccountId = acc.id }
                                        .padding(vertical = 3.dp)
                                ) {
                                    RadioButton(
                                        selected = selectedBankAccountId == acc.id,
                                        onClick = { selectedBankAccountId = acc.id }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val bankDetail = if (acc.bankName.isNotBlank()) " (${acc.bankName})" else ""
                                    Text("${acc.title}$bankDetail • موجودی: ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                        "کارتخوان" -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(if (isSale) "دستگاه کارتخوان متصل به حساب:" else "کارتخوان / کارت پرداخت:", style = MaterialTheme.typography.labelSmall)
                            accounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedBankAccountId = acc.id }
                                        .padding(vertical = 3.dp)
                                ) {
                                    RadioButton(
                                        selected = selectedBankAccountId == acc.id,
                                        onClick = { selectedBankAccountId = acc.id }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val bankDetail = if (acc.bankName.isNotBlank()) " (${acc.bankName})" else ""
                                    Text("${acc.title}$bankDetail • موجودی: ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = trackingInput,
                                onValueChange = { trackingInput = it },
                                label = { Text("شماره ارجاع / پیگیری پوز") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        "حواله_بانکی" -> {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(if (isSale) "حساب بانکی مقصد (دریافت):" else "حساب بانکی مبدأ (پرداخت):", style = MaterialTheme.typography.labelSmall)
                            accounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedBankAccountId = acc.id }
                                        .padding(vertical = 3.dp)
                                ) {
                                    RadioButton(
                                        selected = selectedBankAccountId == acc.id,
                                        onClick = { selectedBankAccountId = acc.id }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val bankDetail = if (acc.bankName.isNotBlank()) " (${acc.bankName})" else ""
                                    Text("${acc.title}$bankDetail • موجودی: ${CurrencyFormatter.formatAmount(acc.currentBalance, currency)}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = trackingInput,
                                onValueChange = { trackingInput = it },
                                label = { Text("شماره پیگیری فیش / انتقال") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        PaymentMethod.RECEIVED_CHEQUE -> {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("یک چک دریافتیِ در انتظار وصول انتخاب کنید. مبلغ چک به‌طور کامل برای تسویه استفاده می‌شود.", style = MaterialTheme.typography.bodySmall)
                            val usableCheques = pendingReceivableCheques.filter { cheque ->
                                cheque.type == ChequeType.RECEIVABLE &&
                                    cheque.status == ChequeStatus.PENDING &&
                                    cheque.amount <= remainingBalance &&
                                    cheque.invoiceId != editingInvoice?.invoice?.id
                            }
                            if (usableCheques.isEmpty()) {
                                Text("چک دریافتیِ قابل استفاده با مبلغ کمتر یا مساوی مانده فاکتور وجود ندارد.", color = RoseExpense, style = MaterialTheme.typography.bodySmall)
                            } else {
                                usableCheques.forEach { cheque ->
                                    Card(
                                        modifier = Modifier.fillMaxWidth().clickable {
                                            selectedReceivedChequeId = cheque.id
                                            paymentAmountInput = CurrencyFormatter.formatInput(cheque.amount.toString())
                                        },
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (selectedReceivedChequeId == cheque.id)
                                                MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceVariant
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            RadioButton(
                                                selected = selectedReceivedChequeId == cheque.id,
                                                onClick = {
                                                    selectedReceivedChequeId = cheque.id
                                                    paymentAmountInput = CurrencyFormatter.formatInput(cheque.amount.toString())
                                                }
                                            )
                                            Column(Modifier.weight(1f)) {
                                                Text("شماره: ${PersianDateHelper.toPersianDigits(cheque.chequeNumber)}", fontWeight = FontWeight.Bold)
                                                Text("${cheque.bankName} • ${cheque.drawerName}", style = MaterialTheme.typography.bodySmall)
                                                Text("مبلغ: ${CurrencyFormatter.formatAmount(cheque.amount, currency)} • سررسید: ${PersianDateHelper.toPersianDigits(cheque.dueDateShamsi)}", style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        "چک" -> {
                            Spacer(modifier = Modifier.height(8.dp))
                            if (!isSale && selectableBooks.isNotEmpty()) {
                                Text("صدور از دسته‌چک (اختیاری):", style = MaterialTheme.typography.labelSmall)
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    FilterChip(
                                        selected = selectedChequeBookId == null,
                                        onClick = { selectedChequeBookId = null },
                                        label = { Text("ثبت آزاد", fontSize = 11.sp) }
                                    )
                                    selectableBooks.forEach { book ->
                                        FilterChip(
                                            selected = selectedChequeBookId == book.id,
                                            onClick = {
                                                selectedChequeBookId = book.id
                                                if (chequeBankNameInput.isBlank()) chequeBankNameInput = book.bankTitle
                                                if (chequeNumberInput.isBlank()) {
                                                    chequeNumberInput = (book.startNumber + book.usedLeaves)
                                                        .coerceAtMost(book.endNumber)
                                                        .toString()
                                                }
                                                if (book.bankAccountId != null) {
                                                    selectedBankAccountId = book.bankAccountId
                                                }
                                            },
                                            label = {
                                                Text(
                                                    "${book.bankTitle} (${CurrencyFormatter.formatInput(book.remainingLeaves.toString())} برگ)",
                                                    fontSize = 11.sp
                                                )
                                            }
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                            OutlinedTextField(
                                value = chequeNumberInput,
                                onValueChange = { chequeNumberInput = it },
                                label = { Text(if (isSale) "شماره چک صیادی مشتری *" else "شماره چک صیادی دسته‌چک ما *") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = chequeBankNameInput,
                                onValueChange = { chequeBankNameInput = it },
                                label = { Text(if (isSale) "نام بانک صادرکننده مشتری (صادرات، ملت...) *" else "نام بانک دسته‌چک ما (ملت، ملی...) *") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = chequeDrawerNameInput,
                                onValueChange = { chequeDrawerNameInput = it },
                                label = { Text(if (isSale) "نام صاحب یا صادرکننده چک" else "نام امضاکننده / صاحب حساب") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            OutlinedTextField(
                                value = chequeDueDateInput,
                                onValueChange = { chequeDueDateInput = PersianDateHelper.formatDateInput(it) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                label = { Text("تاریخ سررسید شمسی (مثلاً ۱۴۰۳/۱۰/۲۰) *") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                if (isSale) "پس از وصول، وجه به کدام حساب واریز شود؟" else "چک از کدام حساب بانکی ما صادر می‌شود؟",
                                style = MaterialTheme.typography.labelSmall
                            )
                            accounts.forEach { acc ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { selectedBankAccountId = acc.id }
                                        .padding(vertical = 3.dp)
                                ) {
                                    RadioButton(
                                        selected = selectedBankAccountId == acc.id,
                                        onClick = { selectedBankAccountId = acc.id }
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    val bankDetail = if (acc.bankName.isNotBlank()) " (${acc.bankName})" else ""
                                    Text("${acc.title}$bankDetail", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = notesInput,
                        onValueChange = { notesInput = it },
                        label = { Text("توضیحات (اختیاری)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val amount = CurrencyFormatter.parseLongInput(paymentAmountInput) ?: 0L
                        if (amount <= 0) return@Button

                        val selectedReceivedCheque = if (paymentMethodChoice == PaymentMethod.RECEIVED_CHEQUE)
                            pendingReceivableCheques.find { it.id == selectedReceivedChequeId } else null
                        if (paymentMethodChoice == PaymentMethod.RECEIVED_CHEQUE && selectedReceivedCheque == null) {
                            errorMessage = "ابتدا یک چک دریافتی قابل استفاده انتخاب کنید."
                            return@Button
                        }
                        val trackingVal = when (paymentMethodChoice) {
                            "چک" -> chequeNumberInput.trim()
                            PaymentMethod.RECEIVED_CHEQUE -> selectedReceivedCheque?.chequeNumber.orEmpty()
                            else -> trackingInput.trim()
                        }
                        // Prevent duplicate tracking / cheque number within the invoice payments
                        if (trackingVal.isNotBlank() && paymentDrafts.any { it.method == paymentMethodChoice && it.trackingNumber == trackingVal }) {
                            errorMessage = "یک پرداخت دیگر با همین شماره پیگیری یا چک در این فاکتور ثبت شده است."
                            return@Button
                        }

                        val targetAcc = accounts.find { it.id == selectedBankAccountId } ?: accounts.firstOrNull()

                        paymentDrafts.add(
                            InvoicePaymentDraft(
                                method = paymentMethodChoice,
                                amount = selectedReceivedCheque?.amount ?: amount,
                                bankAccountId = if (paymentMethodChoice == PaymentMethod.RECEIVED_CHEQUE) null else targetAcc?.id,
                                bankAccountTitle = when (paymentMethodChoice) {
                                    "چک" -> chequeBankNameInput.ifBlank { targetAcc?.bankName ?: "بانک" }
                                    PaymentMethod.RECEIVED_CHEQUE -> selectedReceivedCheque?.bankName.orEmpty()
                                    else -> targetAcc?.title ?: ""
                                },
                                trackingNumber = trackingVal,
                                existingChequeId = selectedReceivedCheque?.id,
                                chequeBankName = chequeBankNameInput.trim().ifBlank { targetAcc?.bankName ?: "بانک" },
                                chequeDrawerName = chequeDrawerNameInput.trim().ifBlank {
                                    if (isSale) (selectedCustomer?.name ?: "مشتری") else (settings?.ownerName ?: "مدیریت")
                                },
                                chequeDueDate = chequeDueDateInput.trim().ifBlank { PersianDateHelper.getTodayPersianString() },
                                chequeBookId = if (paymentMethodChoice == "چک" && !isSale) selectedChequeBookId else null,
                                notes = notesInput.trim()
                            )
                        )
                        showAddPaymentDialog = false
                    }
                ) {
                    Text("ثبت در فاکتور")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddPaymentDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }

    if (pendingAccountWarning != null) {
        AlertDialog(
            onDismissRequest = { pendingAccountWarning = null },
            title = { Text("هشدار کسری موجودی حساب") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("پرداخت این فاکتور باعث منفی شدن موجودی یک یا چند حساب می‌شود:")
                    Text(pendingAccountWarning.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    Text("با تأیید شما، پرداخت ثبت و مانده حساب منفی خواهد شد.")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingAccountWarning = null
                    accountShortageConfirmed = true
                    persistInvoice()
                }) { Text("تأیید و ثبت پرداخت") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAccountWarning = null }) { Text("بازگشت و اصلاح") }
            }
        )
    }

    if (pendingStockWarning != null) {
        AlertDialog(
            onDismissRequest = { pendingStockWarning = null },
            title = { Text("هشدار کسری موجودی") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("موجودی بعضی کالاها برای این فاکتور کافی نیست:")
                    Text(pendingStockWarning.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    Text("طبق قاعده ثبت‌شده، فروش با موجودی منفی مجاز است. آیا با آگاهی از کسری موجودی، فاکتور ثبت شود؟")
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingStockWarning = null
                    persistInvoice()
                }) { Text("تأیید و ثبت فاکتور") }
            },
            dismissButton = {
                TextButton(onClick = { pendingStockWarning = null }) { Text("بازگشت و اصلاح") }
            }
        )
    }
}

private fun extractChequeNoteValue(notes: String, label: String): String {
    val escapedLabel = Regex.escape(label)
    return Regex("$escapedLabel\\s*:\\s*([^|]+)")
        .find(notes)
        ?.groupValues
        ?.getOrNull(1)
        ?.trim()
        .orEmpty()
}

data class InvoicePaymentDraft(
    val id: Long = System.currentTimeMillis() + (0..1000).random(),
    val persistedPaymentId: Long? = null,
    var method: String,
    var amount: Long,
    var bankAccountId: Long? = null,
    var bankAccountTitle: String = "",
    var trackingNumber: String = "",
    var chequeBankName: String = "",
    var chequeDrawerName: String = "",
    var chequeDueDate: String = "",
    var chequeBookId: Long? = null,
    var existingChequeId: Long? = null,
    var notes: String = ""
)
