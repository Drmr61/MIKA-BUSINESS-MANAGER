package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.local.BusinessSettings
import com.example.data.local.InvoiceWithItems
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseExpense
import com.example.util.CurrencyFormatter
import com.example.util.InvoicePresentation
import com.example.util.PdfInvoiceGenerator
import com.example.util.PersianDateHelper

@Composable
fun InvoicePreviewDialog(
    data: InvoiceWithItems,
    settings: BusinessSettings,
    onDismiss: () -> Unit,
    onCancelInvoice: () -> Unit,
    onEditInvoice: () -> Unit = {}
) {
    val context = LocalContext.current
    val invoice = data.invoice
    val items = data.items
    val currency = settings.currency

    var showCancelConfirm by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            ) {
                // Top Bar with Close button
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                        Text(
                            text = "پیش‌نمایش فاکتور",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        if (invoice.status != "باطل شده") {
                            Button(
                                onClick = onEditInvoice,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier.height(38.dp).testTag("edit_invoice_button")
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("ویرایش", fontSize = 12.sp)
                            }
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close")
                    }
                }

                Divider(modifier = Modifier.padding(vertical = 8.dp))

                // Scrollable Invoice Content Preview
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Invoice Sheet Card
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                // Header
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Column {
                                        Text(
                                            text = settings.businessName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = InvoicePresentation.documentTitle(data),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            text = "شماره: ${PersianDateHelper.toPersianDigits(invoice.invoiceNumber)}",
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = "تاریخ: ${PersianDateHelper.toPersianDigits(invoice.dateShamsi)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                Divider()
                                Spacer(modifier = Modifier.height(10.dp))

                                // Customer info
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("${InvoicePresentation.partyLabel(invoice.type)}: ${invoice.customerName}", fontWeight = FontWeight.Bold)
                                    if (invoice.dueDateShamsi.isNotBlank()) {
                                        Text("سررسید: ${PersianDateHelper.toPersianDigits(invoice.dueDateShamsi)}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }

                    // Items list
                    item {
                        Text(
                            if (InvoicePresentation.isReceiptOnlySale(data)) {
                                "رسید دریافت وجه از مشتری"
                            } else {
                                "اقلام فاکتور:"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        InvoicePresentation.receiptOnlyDescription(data)?.let { description ->
                            Text(
                                description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    itemsIndexed(items) { idx, item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${PersianDateHelper.toPersianDigits((idx + 1).toString())}. ${item.productName}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp
                                    )
                                    Text(
                                        text = "${CurrencyFormatter.formatQuantity(item.quantity, item.unit)} × ${CurrencyFormatter.formatAmount(item.unitPrice, currency)}",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = CurrencyFormatter.formatAmount(item.totalPrice, currency),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }

                    // Totals
                    item {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("جمع کل اقلام:")
                                    Text(CurrencyFormatter.formatAmount(invoice.subtotal, currency))
                                }
                                if (invoice.discountAmount > 0) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("تخفیف:", color = RoseExpense)
                                        Text("- " + CurrencyFormatter.formatAmount(invoice.discountAmount, currency), color = RoseExpense)
                                    }
                                }
                                if (invoice.taxAmount > 0) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("مالیات:")
                                        Text("+ " + CurrencyFormatter.formatAmount(invoice.taxAmount, currency))
                                    }
                                }
                                Divider(modifier = Modifier.padding(vertical = 4.dp))
                                if (InvoicePresentation.isReceiptOnlySale(data)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("مبلغ دریافتی ثبت‌شده:", fontWeight = FontWeight.Bold)
                                        Text(
                                            CurrencyFormatter.formatAmount(invoice.paidAmount, currency),
                                            fontWeight = FontWeight.Bold,
                                            color = EmeraldSuccess
                                        )
                                    }
                                } else {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("مبلغ قابل پرداخت:", fontWeight = FontWeight.Bold)
                                        Text(CurrencyFormatter.formatAmount(invoice.finalTotal, currency), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("مبلغ پرداخت شده:")
                                        Text(CurrencyFormatter.formatAmount(invoice.paidAmount, currency), color = EmeraldSuccess)
                                    }
                                }
                                if (data.payments.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    data.payments.forEach { p ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            val methodLabel = when (p.method) {
                                                "نقدی" -> "• دریافت نقدی"
                                                "کارتخوان" -> "• کارتخوان (${p.bankAccountTitle})"
                                                "حواله_بانکی" -> "• حواله بانکی (${p.bankAccountTitle})"
                                                "چک" -> "• چک صیادی (${p.trackingNumber})"
                                                "چک_دریافتی" -> if (p.trackingNumber.isNotBlank()) "• خرج چک دریافتی مشتری (${p.trackingNumber})" else "• خرج چک دریافتی مشتری"
                                                else -> "• ${p.method}"
                                            }
                                            Text(methodLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            Text(CurrencyFormatter.formatAmount(p.amount, currency), style = MaterialTheme.typography.bodySmall, color = EmeraldSuccess)
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                if (invoice.remainingBalance != 0L) {
                                    val balanceColor = if (invoice.remainingBalance > 0L) RoseExpense else EmeraldSuccess
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(
                                            InvoicePresentation.outstandingLabel(invoice.type, invoice.remainingBalance) + ":",
                                            fontWeight = FontWeight.Bold,
                                            color = balanceColor
                                        )
                                        Text(
                                            CurrencyFormatter.formatAmount(kotlin.math.abs(invoice.remainingBalance), currency),
                                            fontWeight = FontWeight.Bold,
                                            color = balanceColor
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Notes
                    if (invoice.notes.isNotBlank()) {
                        item {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text("توضیحات فاکتور:", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                    Text(invoice.notes, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Bottom Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Share PDF
                    Button(
                        onClick = {
                            val pdfFile = PdfInvoiceGenerator.generateInvoicePdf(context, data, settings)
                            PdfInvoiceGenerator.sharePdf(context, pdfFile)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("ارسال PDF", fontSize = 12.sp)
                    }

                    // Print PDF
                    OutlinedButton(
                        onClick = {
                            val pdfFile = PdfInvoiceGenerator.generateInvoicePdf(context, data, settings)
                            PdfInvoiceGenerator.printPdf(context, pdfFile, "فاکتور #${invoice.invoiceNumber}")
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("چاپ", fontSize = 12.sp)
                    }

                    // SMS
                    OutlinedButton(
                        onClick = {
                            PdfInvoiceGenerator.sendInvoiceSms(context, data, settings, "")
                        },
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(Icons.Default.Sms, contentDescription = "SMS", modifier = Modifier.size(16.dp))
                    }
                }

                if (invoice.status != "باطل شده" && invoice.type !in listOf("فروش", "برگشت_فروش")) {
                    Spacer(modifier = Modifier.height(6.dp))
                    TextButton(onClick = { showCancelConfirm = true }, modifier = Modifier.align(Alignment.End)) {
                        Text("ابطال این فاکتور (بازگشت کالا و حساب)", color = RoseExpense, fontSize = 11.sp)
                    }
                }
            }
        }
    }

    if (showCancelConfirm) {
        AlertDialog(
            onDismissRequest = { showCancelConfirm = false },
            title = { Text("آیا از ابطال این فاکتور اطمینان دارید؟") },
            text = {
                Text("با ابطال فاکتور، کالاهای خارج شده به موجودی انبار بازمی‌گردد و مبالغ ثبت شده در حساب مشتری و امور مالی کسر خواهد شد.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCancelConfirm = false
                        onCancelInvoice()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RoseExpense)
                ) {
                    Text("بله، فاکتور باطل شود")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCancelConfirm = false }) {
                    Text("انصراف")
                }
            }
        )
    }
}
