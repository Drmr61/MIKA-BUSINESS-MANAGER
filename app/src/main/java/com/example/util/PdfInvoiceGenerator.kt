package com.example.util

import android.content.Context
import android.content.Intent
import android.graphics.*
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.print.PrintAttributes
import android.print.PrintManager
import androidx.core.content.FileProvider
import com.example.data.local.BusinessSettings
import com.example.data.local.InvoiceWithItems
import java.io.File
import java.io.FileOutputStream

object PdfInvoiceGenerator {

    fun generateInvoicePdf(
        context: Context,
        data: InvoiceWithItems,
        settings: BusinessSettings
    ): File {
        val invoice = data.invoice
        val items = data.items

        val pdfDoc = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create() // Standard A4 portrait
        val page = pdfDoc.startPage(pageInfo)
        val canvas = page.canvas

        val primaryColor = Color.rgb(30, 58, 138) // Deep Blue #1E3A8A
        val lightGray = Color.rgb(241, 245, 249) // #F1F5F9
        val borderGray = Color.rgb(203, 213, 225) // #CBD5E1
        val darkText = Color.rgb(15, 23, 42) // #0F172A
        val mutedText = Color.rgb(100, 116, 139) // #64748B

        val paint = Paint().apply {
            isAntiAlias = true
        }

        val textPaint = Paint().apply {
            isAntiAlias = true
            color = darkText
            textSize = 10f
            textAlign = Paint.Align.RIGHT
        }

        val margin = 28f
        val pageWidth = 595f
        val contentWidth = pageWidth - (margin * 2)

        // 1. Top Header Banner
        paint.color = primaryColor
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(margin, margin, pageWidth - margin, margin + 70f, 8f, 8f, paint)

        // Title inside Header Banner
        textPaint.color = Color.WHITE
        textPaint.textSize = 18f
        textPaint.isFakeBoldText = true
        textPaint.textAlign = Paint.Align.RIGHT
        val isReceiptOnlySale = InvoicePresentation.isReceiptOnlySale(data)
        val invoiceTypeTitle = InvoicePresentation.documentTitle(data)
        canvas.drawText(invoiceTypeTitle, pageWidth - margin - 20f, margin + 35f, textPaint)

        textPaint.textSize = 10f
        textPaint.isFakeBoldText = false
        canvas.drawText(settings.businessName, pageWidth - margin - 20f, margin + 55f, textPaint)

        // Invoice Number & Date on the Left of Header
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.textSize = 10f
        val numDisplay = PersianDateHelper.toPersianDigits(invoice.invoiceNumber)
        val dateDisplay = PersianDateHelper.toPersianDigits(invoice.dateShamsi)
        canvas.drawText("شماره فاکتور: $numDisplay", margin + 20f, margin + 30f, textPaint)
        canvas.drawText("تاریخ صدور: $dateDisplay", margin + 20f, margin + 48f, textPaint)
        val statusDisplay = if (invoice.status == "باطل شده") "وضعیت: باطل شده" else "وضعیت: رسمی / قطعی"
        canvas.drawText(statusDisplay, margin + 20f, margin + 63f, textPaint)

        // 2. Business & Customer Info Card
        var currentY = margin + 82f
        paint.color = lightGray
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(margin, currentY, pageWidth - margin, currentY + 68f, 6f, 6f, paint)
        paint.color = borderGray
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        canvas.drawRoundRect(margin, currentY, pageWidth - margin, currentY + 68f, 6f, 6f, paint)

        // Customer Info (Right Column)
        textPaint.color = darkText
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.textSize = 10f
        textPaint.isFakeBoldText = true
        val partyLabel = "${InvoicePresentation.partyLabel(invoice.type)}:"
        canvas.drawText("$partyLabel ${invoice.customerName}", pageWidth - margin - 15f, currentY + 22f, textPaint)

        textPaint.isFakeBoldText = false
        textPaint.color = mutedText
        val dueText = if (invoice.dueDateShamsi.isNotBlank()) "سررسید تسویه: ${PersianDateHelper.toPersianDigits(invoice.dueDateShamsi)}" else ""
        if (dueText.isNotBlank()) {
            canvas.drawText(dueText, pageWidth - margin - 15f, currentY + 42f, textPaint)
        }
        val methodText = "روش پرداخت: ${invoice.paymentMethod}"
        canvas.drawText(methodText, pageWidth - margin - 15f, currentY + 58f, textPaint)

        // Business Contact Info (Left Column)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = mutedText
        canvas.drawText("تلفن: ${PersianDateHelper.toPersianDigits(settings.phoneNumber)}", margin + 15f, currentY + 22f, textPaint)
        canvas.drawText("همراه: ${PersianDateHelper.toPersianDigits(settings.mobileNumber)}", margin + 15f, currentY + 40f, textPaint)
        canvas.drawText("نشانی: ${settings.address.take(45)}", margin + 15f, currentY + 58f, textPaint)

        // 3. Items Table Header
        currentY += 80f
        val tableTop = currentY
        val rowHeight = 24f

        paint.color = Color.rgb(226, 232, 240) // #E2E8F0
        paint.style = Paint.Style.FILL
        canvas.drawRect(margin, currentY, pageWidth - margin, currentY + rowHeight, paint)

        paint.color = borderGray
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        canvas.drawRect(margin, currentY, pageWidth - margin, currentY + rowHeight, paint)

        // Column X Positions (RTL from Right to Left)
        val colTotalX = margin + 10f             // Total Price (Left)
        val colDiscountX = margin + 85f          // Discount
        val colPriceX = margin + 150f            // Unit Price
        val colUnitX = margin + 225f             // Unit
        val colQtyX = margin + 270f              // Quantity
        val colDescX = pageWidth - margin - 45f  // Description
        val colIndexX = pageWidth - margin - 12f // Row # (Rightmost)

        textPaint.color = darkText
        textPaint.isFakeBoldText = true
        textPaint.textSize = 9.5f

        textPaint.textAlign = Paint.Align.RIGHT
        canvas.drawText("ردیف", colIndexX, currentY + 16f, textPaint)
        canvas.drawText("شرح کالا یا خدمات", colDescX, currentY + 16f, textPaint)
        canvas.drawText("تعداد", colQtyX, currentY + 16f, textPaint)
        canvas.drawText("واحد", colUnitX, currentY + 16f, textPaint)
        canvas.drawText("قیمت واحد (${settings.currency})", colPriceX + 35f, currentY + 16f, textPaint)
        canvas.drawText("تخفیف", colDiscountX + 25f, currentY + 16f, textPaint)

        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("مبلغ کل (${settings.currency})", colTotalX, currentY + 16f, textPaint)

        currentY += rowHeight

        // 4. Item Rows
        textPaint.isFakeBoldText = false
        textPaint.textSize = 9f
        paint.style = Paint.Style.STROKE
        paint.color = borderGray

        for ((idx, item) in items.withIndex()) {
            val isEven = idx % 2 == 1
            if (isEven) {
                val rowBgPaint = Paint().apply {
                    color = Color.rgb(248, 250, 252)
                    style = Paint.Style.FILL
                }
                canvas.drawRect(margin, currentY, pageWidth - margin, currentY + rowHeight, rowBgPaint)
            }

            canvas.drawRect(margin, currentY, pageWidth - margin, currentY + rowHeight, paint)

            textPaint.textAlign = Paint.Align.RIGHT
            val idxPersian = PersianDateHelper.toPersianDigits((idx + 1).toString())
            canvas.drawText(idxPersian, colIndexX, currentY + 16f, textPaint)
            canvas.drawText(item.productName.take(32), colDescX, currentY + 16f, textPaint)

            val qtyPersian = CurrencyFormatter.formatQuantity(item.quantity)
            canvas.drawText(qtyPersian, colQtyX, currentY + 16f, textPaint)
            canvas.drawText(item.unit, colUnitX, currentY + 16f, textPaint)

            val priceFormatted = CurrencyFormatter.formatAmount(item.unitPrice, "", false)
            canvas.drawText(priceFormatted, colPriceX + 35f, currentY + 16f, textPaint)

            val discFormatted = CurrencyFormatter.formatAmount(item.discount, "", false)
            canvas.drawText(discFormatted, colDiscountX + 25f, currentY + 16f, textPaint)

            textPaint.textAlign = Paint.Align.LEFT
            val totalFormatted = CurrencyFormatter.formatAmount(item.totalPrice, "", false)
            canvas.drawText(totalFormatted, colTotalX, currentY + 16f, textPaint)

            currentY += rowHeight
        }

        // 5. Totals & Summary Box
        currentY += 10f
        val summaryCardWidth = 260f
        val summaryCardLeft = margin
        val summaryCardRight = summaryCardLeft + summaryCardWidth
        val summaryRowCount =
            2 +
            (if (invoice.discountAmount > 0L) 1 else 0) +
            (if (invoice.taxAmount > 0L) 1 else 0) +
            (if (isReceiptOnlySale) 0 else if (invoice.paidAmount > 0L) 1 else 0) +
            (if (invoice.remainingBalance != 0L) 1 else 0)
        val summaryHeight = maxOf(96f, 18f + summaryRowCount * 17f + 12f)

        // Draw Summary Box
        paint.color = lightGray
        paint.style = Paint.Style.FILL
        canvas.drawRoundRect(summaryCardLeft, currentY, summaryCardRight, currentY + summaryHeight, 6f, 6f, paint)
        paint.color = borderGray
        paint.style = Paint.Style.STROKE
        canvas.drawRoundRect(summaryCardLeft, currentY, summaryCardRight, currentY + summaryHeight, 6f, 6f, paint)

        // Summary Lines inside the card
        textPaint.textSize = 9.5f
        var sY = currentY + 18f
        fun drawSummaryRow(label: String, value: String, isBold: Boolean = false, color: Int = darkText) {
            textPaint.color = color
            textPaint.isFakeBoldText = isBold
            textPaint.textAlign = Paint.Align.RIGHT
            canvas.drawText(label, summaryCardRight - 12f, sY, textPaint)
            textPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(value, summaryCardLeft + 12f, sY, textPaint)
            sY += 17f
        }

        drawSummaryRow("جمع اقلام:", CurrencyFormatter.formatAmount(invoice.subtotal, settings.currency))
        if (invoice.discountAmount > 0) {
            drawSummaryRow("تخفیف کلی:", CurrencyFormatter.formatAmount(invoice.discountAmount, settings.currency), color = Color.rgb(225, 29, 72))
        }
        if (invoice.taxAmount > 0) {
            drawSummaryRow("مالیات ارزش افزوده:", CurrencyFormatter.formatAmount(invoice.taxAmount, settings.currency))
        }
        if (isReceiptOnlySale) {
            drawSummaryRow(
                "مبلغ دریافتی ثبت‌شده:",
                CurrencyFormatter.formatAmount(invoice.paidAmount, settings.currency),
                isBold = true,
                color = Color.rgb(5, 150, 105)
            )
        } else {
            drawSummaryRow(
                "مبلغ قابل پرداخت:",
                CurrencyFormatter.formatAmount(invoice.finalTotal, settings.currency),
                isBold = true,
                color = primaryColor
            )
            if (invoice.paidAmount > 0L) {
                drawSummaryRow("مبلغ پرداخت شده:", CurrencyFormatter.formatAmount(invoice.paidAmount, settings.currency), color = Color.rgb(5, 150, 105))
            }
        }
        if (invoice.remainingBalance != 0L) {
            drawSummaryRow(
                InvoicePresentation.outstandingLabel(invoice.type, invoice.remainingBalance) + ":",
                CurrencyFormatter.formatAmount(kotlin.math.abs(invoice.remainingBalance), settings.currency),
                isBold = true,
                color = if (invoice.remainingBalance > 0L) Color.rgb(225, 29, 72) else Color.rgb(5, 150, 105)
            )
        }

        // Amount in Words on the right side of summary box
        val wordsBoxLeft = summaryCardRight + 15f
        val wordsBoxRight = pageWidth - margin
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = darkText
        textPaint.isFakeBoldText = true
        textPaint.textSize = 10f
        canvas.drawText("مبلغ به حروف:", wordsBoxRight, currentY + 20f, textPaint)

        textPaint.isFakeBoldText = false
        textPaint.textSize = 9f
        textPaint.color = mutedText
        val words = CurrencyFormatter.numberToPersianWords(InvoicePresentation.amountForWords(data), settings.currency)
        canvas.drawText(words, wordsBoxRight, currentY + 38f, textPaint)

        if (invoice.notes.isNotBlank()) {
            textPaint.color = darkText
            textPaint.isFakeBoldText = true
            canvas.drawText("توضیحات فاکتور:", wordsBoxRight, currentY + 62f, textPaint)
            textPaint.isFakeBoldText = false
            textPaint.color = mutedText
            canvas.drawText(invoice.notes.take(60), wordsBoxRight, currentY + 78f, textPaint)
        }

        // 6. Signatures and Stamp Block (bottom of page)
        val footerY = 740f
        paint.color = borderGray
        paint.strokeWidth = 0.8f
        canvas.drawLine(margin, footerY - 10f, pageWidth - margin, footerY - 10f, paint)

        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = darkText
        textPaint.isFakeBoldText = true
        textPaint.textSize = 9.5f
        canvas.drawText("مهر و امضای فروشنده", pageWidth - margin - 30f, footerY + 15f, textPaint)

        textPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("مهر و امضای خریدار", margin + 30f, footerY + 15f, textPaint)

        // Footer note
        textPaint.textAlign = Paint.Align.CENTER
        textPaint.color = mutedText
        textPaint.isFakeBoldText = false
        textPaint.textSize = 8.5f
        canvas.drawText(settings.invoiceFooterNote, pageWidth / 2, footerY + 60f, textPaint)

        pdfDoc.finishPage(page)

        // Save to cache directory
        val cacheDir = File(context.cacheDir, "invoices")
        if (!cacheDir.exists()) cacheDir.mkdirs()
        val file = File(cacheDir, "Invoice_${invoice.invoiceNumber}.pdf")
        FileOutputStream(file).use { out ->
            pdfDoc.writeTo(out)
        }
        pdfDoc.close()

        return file
    }

    fun sharePdf(context: Context, pdfFile: File) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            pdfFile
        )
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/pdf"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "فاکتور ${pdfFile.nameWithoutExtension}")
            putExtra(Intent.EXTRA_TEXT, "فاکتور صادر شده از طریق نرم‌افزار مدیر کسب‌وکار من")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری فاکتور"))
    }

    fun printPdf(context: Context, pdfFile: File, jobName: String = "چاپ فاکتور") {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
        val printAdapter = object : android.print.PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: LayoutResultCallback?,
                extras: android.os.Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback?.onLayoutCancelled()
                    return
                }
                val info = android.print.PrintDocumentInfo.Builder(pdfFile.name)
                    .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                    .setPageCount(1)
                    .build()
                callback?.onLayoutFinished(info, true)
            }

            override fun onWrite(
                pages: Array<out android.print.PageRange>?,
                destination: android.os.ParcelFileDescriptor?,
                cancellationSignal: android.os.CancellationSignal?,
                callback: WriteResultCallback?
            ) {
                try {
                    val input = java.io.FileInputStream(pdfFile)
                    val output = FileOutputStream(destination?.fileDescriptor)
                    input.copyTo(output)
                    input.close()
                    output.close()
                    callback?.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback?.onWriteFailed(e.message)
                }
            }
        }
        printManager.print(jobName, printAdapter, PrintAttributes.Builder().build())
    }

    fun sendInvoiceSms(context: Context, data: InvoiceWithItems, settings: BusinessSettings, recipientPhone: String) {
        val invoice = data.invoice
        val smsBody = if (InvoicePresentation.isReceiptOnlySale(data)) {
            """
                مشتری گرامی ${invoice.customerName}
                رسید دریافت شماره ${PersianDateHelper.toPersianDigits(invoice.invoiceNumber)} به مبلغ ${CurrencyFormatter.formatAmount(invoice.paidAmount, settings.currency)} ثبت شد.
                ${settings.businessName}
            """.trimIndent()
        } else {
            val balanceLine = if (invoice.remainingBalance != 0L) {
                "${InvoicePresentation.outstandingLabel(invoice.type, invoice.remainingBalance)}: ${CurrencyFormatter.formatAmount(kotlin.math.abs(invoice.remainingBalance), settings.currency)}"
            } else {
                "مانده حساب: تسویه شده"
            }
            """
                طرف حساب گرامی ${invoice.customerName}
                ${InvoicePresentation.documentTitle(data)} شماره ${PersianDateHelper.toPersianDigits(invoice.invoiceNumber)} به مبلغ ${CurrencyFormatter.formatAmount(invoice.finalTotal, settings.currency)} صادر شد.
                مبلغ پرداخت‌شده: ${CurrencyFormatter.formatAmount(invoice.paidAmount, settings.currency)}
                $balanceLine
                ${settings.businessName}
            """.trimIndent()
        }

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setData(Uri.parse("smsto:$recipientPhone"))
            putExtra("sms_body", smsBody)
        }
        context.startActivity(intent)
    }
}
