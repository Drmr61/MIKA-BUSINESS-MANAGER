package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.viewmodel.BusinessViewModel
import com.example.util.PersianDateHelper

@Composable
fun InvoicesScreen(viewModel: BusinessViewModel) {
    val invoices by viewModel.invoices.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("همه") } // همه, فروش, خرید, برگشت فروش, برگشت خرید, پرداخت‌نشده, باطل شده
    var showFabMenu by remember { mutableStateOf(false) }

    val filterOptions = listOf("همه", "فروش", "خرید", "برگشت فروش", "برگشت خرید", "پرداخت‌نشده", "باطل شده")

    val filteredInvoices = remember(invoices, searchQuery, selectedFilter) {
        invoices.filter { inv ->
            val matchesFilter = when (selectedFilter) {
                "همه" -> true
                "فروش" -> inv.type == "فروش"
                "خرید" -> inv.type == "خرید"
                "برگشت فروش" -> inv.type == "برگشت_فروش"
                "برگشت خرید" -> inv.type == "برگشت_خرید"
                "پرداخت‌نشده" -> inv.remainingBalance > 0 && inv.status == "قطعی"
                "باطل شده" -> inv.status == "باطل شده"
                else -> true
            }
            val matchesSearch = if (searchQuery.isBlank()) true else {
                inv.invoiceNumber.contains(searchQuery, ignoreCase = true) ||
                        inv.customerName.contains(searchQuery, ignoreCase = true) ||
                        inv.dateShamsi.contains(searchQuery)
            }
            matchesFilter && matchesSearch
        }
    }

    Scaffold(
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (showFabMenu) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            showFabMenu = false
                            viewModel.openCreateInvoice("خرید")
                        },
                        containerColor = MaterialTheme.colorScheme.secondary,
                        icon = { Icon(Icons.Default.ShoppingCart, contentDescription = null) },
                        text = { Text("فاکتور خرید جدید") },
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                    ExtendedFloatingActionButton(
                        onClick = {
                            showFabMenu = false
                            viewModel.openCreateInvoice("برگشت_فروش")
                        },
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        icon = { Icon(Icons.Default.AssignmentReturn, contentDescription = null) },
                        text = { Text("برگشت از فروش") },
                        modifier = Modifier.padding(bottom = 8.dp).testTag("fab_sales_return_invoice")
                    )
                    ExtendedFloatingActionButton(
                        onClick = {
                            showFabMenu = false
                            viewModel.openCreateInvoice("برگشت_خرید")
                        },
                        containerColor = MaterialTheme.colorScheme.secondary,
                        icon = { Icon(Icons.Default.AssignmentReturn, contentDescription = null) },
                        text = { Text("برگشت از خرید") },
                        modifier = Modifier.padding(bottom = 8.dp).testTag("fab_purchase_return_invoice")
                    )
                    ExtendedFloatingActionButton(
                        onClick = {
                            showFabMenu = false
                            viewModel.openCreateInvoice("فروش")
                        },
                        containerColor = MaterialTheme.colorScheme.primary,
                        icon = { Icon(Icons.Default.Receipt, contentDescription = null) },
                        text = { Text("فاکتور فروش جدید") },
                        modifier = Modifier.padding(bottom = 8.dp).testTag("fab_new_sale_invoice")
                    )
                }
                FloatingActionButton(
                    onClick = { showFabMenu = !showFabMenu },
                    containerColor = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("invoices_fab")
                ) {
                    Icon(
                        imageVector = if (showFabMenu) Icons.Default.Close else Icons.Default.Add,
                        contentDescription = "New Invoice"
                    )
                }
            }
        }
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(16.dp))

            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("invoice_search_input"),
                placeholder = { Text("جستجو در شماره فاکتور یا نام شخص...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Clear, contentDescription = "Clear")
                        }
                    }
                },
                singleLine = true
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Filter Chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(filterOptions) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // List of Invoices
            if (filteredInvoices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.ReceiptLong,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "فاکتوری با این مشخصات یافت نشد.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 80.dp)
                ) {
                    items(filteredInvoices) { invoice ->
                        InvoiceItemCard(
                            invoice = invoice,
                            currency = currency,
                            onClick = { viewModel.openInvoicePreview(invoice.id) }
                        )
                    }
                }
            }
        }
    }
}
