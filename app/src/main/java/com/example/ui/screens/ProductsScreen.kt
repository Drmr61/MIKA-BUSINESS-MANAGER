package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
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
import com.example.data.local.Product
import com.example.ui.theme.AmberWarning
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.calculateProductValueTotals
import com.example.util.CurrencyFormatter
import com.example.util.PersianDateHelper

@Composable
fun ProductsScreen(viewModel: BusinessViewModel) {
    val products by viewModel.products.collectAsStateWithLifecycle()
    val stockMovements by viewModel.stockMovements.collectAsStateWithLifecycle()
    val stockMovementsLoaded by viewModel.stockMovementsLoaded.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val currency = settings?.currency ?: "تومان"

    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("همه") } // همه, کمبود موجودی, کالاها, خدمات

    val editingProduct by viewModel.editingProduct.collectAsStateWithLifecycle()
    val stockAdjustProduct by viewModel.stockAdjustProduct.collectAsStateWithLifecycle()
    var productPendingDelete by remember { mutableStateOf<Product?>(null) }

    val filteredProducts = remember(products, searchQuery, selectedFilter) {
        products.filter { p ->
            val matchesFilter = when (selectedFilter) {
                "همه" -> true
                "کمبود موجودی" -> p.isLowStock
                "کالاها" -> !p.isService
                "خدمات" -> p.isService
                else -> true
            }
            val matchesSearch = if (searchQuery.isBlank()) true else {
                p.name.contains(searchQuery, ignoreCase = true) ||
                        p.code.contains(searchQuery, ignoreCase = true) ||
                        p.barcode.contains(searchQuery) ||
                        p.category.contains(searchQuery, ignoreCase = true)
            }
            matchesFilter && matchesSearch
        }
    }

    val productValueTotals = remember(products) {
        calculateProductValueTotals(products)
    }
    val totalPurchaseValue = productValueTotals.purchaseValue.value
    val totalSaleValue = productValueTotals.saleValue.value

    Scaffold(
        floatingActionButton = {
            FloatingActionButton(
                onClick = { viewModel.openProductDialog() },
                containerColor = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("add_product_fab")
            ) {
                Icon(Icons.Default.Add, contentDescription = "Add Product")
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

            // Inventory Valuation Header
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "ارزش موجودی کل انبار (قیمت خرید)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = CurrencyFormatter.formatAmount(totalPurchaseValue, currency),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "ارزش فروش: ${CurrencyFormatter.formatAmount(totalSaleValue, currency)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                        if (productValueTotals.overflowed) {
                            Text(
                                "هشدار: جمع ارزش موجودی از محدوده عددی قابل نمایش خارج شده است.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Default.Inventory2, contentDescription = null, tint = Color.White)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("product_search_input"),
                placeholder = { Text("جستجو بر اساس نام کالا، کد، بارکد یا دسته...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Filter chips
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(listOf("همه", "کمبود موجودی", "کالاها", "خدمات")) { filter ->
                    FilterChip(
                        selected = selectedFilter == filter,
                        onClick = { selectedFilter = filter },
                        label = { Text(filter) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // List of Products
            if (filteredProducts.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.Category,
                            contentDescription = null,
                            modifier = Modifier.size(64.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "هیچ کالا یا خدمتی یافت نشد.",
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
                    items(filteredProducts) { product ->
                        ProductItemCard(
                            product = product,
                            currency = currency,
                            onAdjustStock = { viewModel.openStockAdjustDialog(product) },
                            onEdit = { viewModel.openProductDialog(product) },
                            onDelete = { productPendingDelete = product }
                        )
                    }
                }
            }
        }
    }

    // Add / Edit Product Dialog
    if (editingProduct != null) {
        val product = editingProduct!!
        val hasWeightedCostHistory = stockMovements.any {
            it.productId == product.id &&
                (it.previousPurchaseUnitCost != null || it.newPurchaseUnitCost != null)
        }
        ProductEditDialog(
            initialProduct = product,
            currency = currency,
            purchasePriceEditable = product.id == 0L || (stockMovementsLoaded && !hasWeightedCostHistory),
            onDismiss = { viewModel.closeProductDialog() },
            onSave = { updated -> viewModel.saveProduct(updated) }
        )
    }

    // Confirm before deleting a product; invoice items keep their historical name and price snapshots.
    productPendingDelete?.let { product ->
        AlertDialog(
            onDismissRequest = { productPendingDelete = null },
            title = { Text("تأیید حذف کالا / خدمت") },
            text = {
                Text("آیا مطمئن هستید «${product.name}» حذف شود؟ اگر موجودی یا سابقه فاکتور و گردش انبار داشته باشد، حذف انجام نمی‌شود.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteProduct(product)
                        productPendingDelete = null
                    }
                ) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { productPendingDelete = null }) { Text("انصراف") }
            }
        )
    }

    // Stock Adjustment Dialog
    if (stockAdjustProduct != null) {
        StockAdjustDialog(
            product = stockAdjustProduct!!,
            currency = currency,
            onDismiss = { viewModel.closeStockAdjustDialog() },
            onConfirm = { delta, type, reason ->
                viewModel.recordStockAdjustment(delta, type, reason)
            }
        )
    }
}

@Composable
fun ProductItemCard(
    product: Product,
    currency: String,
    onAdjustStock: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = product.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        if (product.code.isNotBlank()) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(4.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant
                            ) {
                                Text(
                                    text = PersianDateHelper.toPersianDigits(product.code),
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "دسته: ${product.category} • واحد: ${product.unit}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                if (!product.isService) {
                    val stockColor = if (product.isLowStock) RoseExpense else EmeraldSuccess
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = stockColor.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "موجودی: ${CurrencyFormatter.formatQuantity(product.currentStock, product.unit)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = stockColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = "خدمت",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            // Pricing details
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "قیمت فروش: ${CurrencyFormatter.formatAmount(product.salePrice, currency)}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
                if (product.purchasePrice > 0) {
                    Text(
                        text = "میانگین موزون بهای خرید: ${CurrencyFormatter.formatAmount(product.purchasePrice, currency)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Divider()
            Spacer(modifier = Modifier.height(6.dp))

            // Action buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!product.isService) {
                    OutlinedButton(
                        onClick = onAdjustStock,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.height(34.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Icon(Icons.Default.SwapVert, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("گردش / اصلاح موجودی", fontSize = 11.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                }

                IconButton(onClick = onEdit, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                }

                IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Delete", tint = RoseExpense, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
fun ProductEditDialog(
    initialProduct: Product,
    currency: String,
    purchasePriceEditable: Boolean,
    onDismiss: () -> Unit,
    onSave: (Product) -> Unit
) {
    var name by remember { mutableStateOf(initialProduct.name) }
    var code by remember { mutableStateOf(initialProduct.code) }
    var barcode by remember { mutableStateOf(initialProduct.barcode) }
    var category by remember { mutableStateOf(initialProduct.category) }
    var unit by remember { mutableStateOf(initialProduct.unit) }
    var purchasePrice by remember { mutableStateOf(CurrencyFormatter.formatInput(initialProduct.purchasePrice.toString())) }
    var salePrice by remember { mutableStateOf(CurrencyFormatter.formatInput(initialProduct.salePrice.toString())) }
    var currentStock by remember { mutableStateOf(CurrencyFormatter.formatQuantityInput(initialProduct.currentStock.toString())) }
    var minStock by remember { mutableStateOf(CurrencyFormatter.formatQuantityInput(initialProduct.minStockAlert.toString())) }
    var isService by remember { mutableStateOf(initialProduct.isService) }
    var description by remember { mutableStateOf(initialProduct.description) }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initialProduct.id == 0L) "تعریف کالا یا خدمت جدید" else "ویرایش کالا / خدمت") },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = isService,
                            onCheckedChange = { isService = it },
                            enabled = initialProduct.id == 0L || initialProduct.isService || initialProduct.currentStock == 0.0
                        )
                        Text("این مورد خدمت است (بدون نیاز به مدیریت انبار)")
                    }
                }
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("نام کالا یا خدمت *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = code,
                            onValueChange = { code = it },
                            label = { Text("کد کالا") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = unit,
                            onValueChange = { unit = it },
                            label = { Text("واحد شمارش") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("دسته‌بندی") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = salePrice,
                            onValueChange = { salePrice = CurrencyFormatter.formatInput(it) },
                            label = { Text("قیمت فروش ($currency)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = purchasePrice,
                            onValueChange = { if (purchasePriceEditable) purchasePrice = CurrencyFormatter.formatInput(it) },
                            readOnly = !purchasePriceEditable,
                            label = {
                                Text(
                                    when {
                                        initialProduct.id == 0L -> "بهای اولیه خرید ($currency)"
                                        purchasePriceEditable -> "بهای مبنای موجودی افتتاحیه ($currency)"
                                        else -> "میانگین موزون بهای خرید ($currency)"
                                    }
                                )
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                }
                if (initialProduct.id > 0L && purchasePriceEditable && !initialProduct.isService) {
                    item {
                        Text(
                            "این کالا هنوز گردش جدید میانگین موزون ندارد؛ بهای مبنای موجودی افتتاحیه را فقط پیش از اولین فاکتور/گردش جدید اصلاح کنید.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (!isService) {
                    item {
                        if (initialProduct.id == 0L) {
                            OutlinedTextField(
                                value = currentStock,
                                onValueChange = { currentStock = CurrencyFormatter.formatQuantityInput(it) },
                                label = { Text("موجودی اولیه") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        } else {
                            Text(
                                text = "موجودی فعلی: ${CurrencyFormatter.formatQuantity(initialProduct.currentStock, initialProduct.unit)}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "برای تغییر موجودی از «عملیات انبار» استفاده کنید تا گردش انبار ثبت شود.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedTextField(
                            value = minStock,
                            onValueChange = { minStock = CurrencyFormatter.formatQuantityInput(it) },
                            label = { Text("حداقل موجودی (هشدار)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                }
                if (validationError != null) {
                    item {
                        Text(
                            text = validationError.orEmpty(),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                item {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = { Text("توضیحات تکمیلی") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedPurchasePrice = if (purchasePrice.isBlank()) {
                        0L
                    } else {
                        CurrencyFormatter.parseLongInput(purchasePrice)
                    }
                    val parsedSalePrice = if (salePrice.isBlank()) {
                        0L
                    } else {
                        CurrencyFormatter.parseLongInput(salePrice)
                    }
                    val parsedMinStock = if (isService) {
                        initialProduct.minStockAlert.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                    } else if (minStock.isBlank()) {
                        5.0
                    } else {
                        CurrencyFormatter.parseDoubleInput(minStock) ?: Double.NaN
                    }
                    val parsedInitialStock = if (initialProduct.id == 0L && !isService) {
                        if (currentStock.isBlank()) 0.0
                        else CurrencyFormatter.parseDoubleInput(currentStock) ?: Double.NaN
                    } else {
                        initialProduct.currentStock
                    }
                    validationError = when {
                        name.isBlank() -> "نام کالا یا خدمت الزامی است."
                        parsedPurchasePrice == null || parsedPurchasePrice < 0L ->
                            "قیمت خرید باید عددی معتبر و صفر یا بیشتر باشد."
                        parsedSalePrice == null || parsedSalePrice < 0L ->
                            "قیمت فروش باید عددی معتبر و صفر یا بیشتر باشد."
                        !parsedMinStock.isFinite() || parsedMinStock < 0.0 ->
                            "حداقل موجودی هشدار باید عددی معتبر و صفر یا بیشتر باشد."
                        !parsedInitialStock.isFinite() ->
                            "موجودی اولیه باید یک عدد معتبر باشد."
                        initialProduct.id == 0L && !isService && parsedInitialStock < 0.0 ->
                            "موجودی اولیه نمی‌تواند منفی باشد؛ موجودی منفی فقط از طریق فاکتور فروش ثبت می‌شود."
                        else -> null
                    }
                    if (validationError == null) {
                        onSave(
                            initialProduct.copy(
                                name = name.trim(),
                                code = code.trim(),
                                barcode = barcode.trim(),
                                category = category.trim().ifBlank { "عمومی" },
                                unit = unit.trim().ifBlank { "عدد" },
                                purchasePrice = parsedPurchasePrice ?: 0L,
                                salePrice = parsedSalePrice ?: 0L,
                                currentStock = if (initialProduct.id == 0L && !isService) parsedInitialStock else initialProduct.currentStock,
                                minStockAlert = parsedMinStock,
                                isService = isService,
                                description = description.trim()
                            )
                        )
                    }
                }
            ) {
                Text("ذخیره کالا")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )
}

@Composable
fun StockAdjustDialog(
    product: Product,
    currency: String,
    onDismiss: () -> Unit,
    onConfirm: (delta: Double, type: String, reason: String) -> Unit
) {
    var adjustType by remember { mutableStateOf("ورود_دستی") } // ورود_دستی, خروج_دستی, ضایعات, اصلاح_موجودی
    var amountInput by remember { mutableStateOf("1") }
    var reasonInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("عملیات انبار: ${product.name}") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("موجودی فعلی: ${CurrencyFormatter.formatQuantity(product.currentStock, product.unit)}", fontWeight = FontWeight.Bold)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = adjustType == "ورود_دستی",
                        onClick = { adjustType = "ورود_دستی" },
                        label = { Text("ورود به انبار", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = adjustType == "خروج_دستی",
                        onClick = { adjustType = "خروج_دستی" },
                        label = { Text("خروج از انبار", fontSize = 11.sp) }
                    )
                    FilterChip(
                        selected = adjustType == "ضایعات",
                        onClick = { adjustType = "ضایعات" },
                        label = { Text("ضایعات / خرابی", fontSize = 11.sp) }
                    )
                }

                OutlinedTextField(
                    value = amountInput,
                    onValueChange = { amountInput = CurrencyFormatter.formatQuantityInput(it) },
                    label = { Text("تعداد (${product.unit})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )

                OutlinedTextField(
                    value = reasonInput,
                    onValueChange = { reasonInput = it },
                    label = { Text("علت یا توضیحات تغییر موجودی") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val qty = CurrencyFormatter.parseDoubleInput(amountInput) ?: 0.0
                if (qty > 0) {
                    val delta = if (adjustType == "ورود_دستی") qty else -qty
                    val reason = reasonInput.ifBlank { adjustType }
                    onConfirm(delta, adjustType, reason)
                }
            }) {
                Text("ثبت عملیات")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("انصراف")
            }
        }
    )
}
