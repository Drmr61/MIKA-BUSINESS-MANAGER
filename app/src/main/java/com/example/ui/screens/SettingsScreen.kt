package com.example.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.BusinessSettings
import com.example.ui.theme.RoseExpense
import com.example.ui.viewmodel.BusinessViewModel
import com.example.util.BackupHelper
import com.example.util.CurrencyFormatter

@Composable
fun SettingsScreen(viewModel: BusinessViewModel) {
    val context = LocalContext.current
    val currentSettings by viewModel.settings.collectAsStateWithLifecycle()

    var businessName by remember(currentSettings) { mutableStateOf(currentSettings?.businessName ?: "") }
    var ownerName by remember(currentSettings) { mutableStateOf(currentSettings?.ownerName ?: "") }
    var phoneNumber by remember(currentSettings) { mutableStateOf(currentSettings?.phoneNumber ?: "") }
    var mobileNumber by remember(currentSettings) { mutableStateOf(currentSettings?.mobileNumber ?: "") }
    var address by remember(currentSettings) { mutableStateOf(currentSettings?.address ?: "") }
    var nationalId by remember(currentSettings) { mutableStateOf(currentSettings?.nationalId ?: "") }
    var currency by remember(currentSettings) { mutableStateOf(currentSettings?.currency ?: "تومان") }
    var taxPercent by remember(currentSettings) { mutableStateOf((currentSettings?.taxPercent ?: 10.0).toString()) }
    var preventNegativeStock by remember(currentSettings) { mutableStateOf(currentSettings?.preventNegativeStock ?: true) }
    var invoiceFooterNote by remember(currentSettings) { mutableStateOf(currentSettings?.invoiceFooterNote ?: "") }

    // Security & Lock settings
    var isPinLockEnabled by remember(currentSettings) { mutableStateOf(currentSettings?.isPinLockEnabled ?: false) }
    var isBiometricEnabled by remember(currentSettings) { mutableStateOf(currentSettings?.isBiometricEnabled ?: false) }
    var lockTimeoutMinutes by remember(currentSettings) { mutableStateOf(currentSettings?.lockTimeoutMinutes ?: 0) }

    var showRestoreDialog by remember { mutableStateOf(false) }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var showPinLockAuthDialog by remember { mutableStateOf(false) }
    var targetPinLockState by remember { mutableStateOf(false) }
    var showBiometricAuthDialog by remember { mutableStateOf(false) }
    var targetBiometricState by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(top = 16.dp, bottom = 80.dp)
    ) {
        // Save Button at Top
        item {
            Button(
                onClick = {
                    val s = currentSettings
                    val updated = BusinessSettings(
                        id = 1,
                        businessName = businessName.trim(),
                        ownerName = ownerName.trim(),
                        phoneNumber = phoneNumber.trim(),
                        mobileNumber = mobileNumber.trim(),
                        address = address.trim(),
                        nationalId = nationalId.trim(),
                        currency = currency,
                        taxPercent = CurrencyFormatter.parseDoubleInput(taxPercent) ?: 10.0,
                        preventNegativeStock = preventNegativeStock,
                        lockTimeoutMinutes = lockTimeoutMinutes,
                        invoiceFooterNote = invoiceFooterNote.trim()
                    )
                    viewModel.updateBusinessProfileSettings(updated)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_settings_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("ذخیره تنظیمات", fontWeight = FontWeight.Bold)
            }
        }

        // 1. Business Profile Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("مشخصات و هویت کسب‌وکار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                    OutlinedTextField(
                        value = businessName,
                        onValueChange = { businessName = it },
                        label = { Text("نام فروشگاه یا شرکت *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = ownerName,
                        onValueChange = { ownerName = it },
                        label = { Text("نام صاحب کسب‌وکار / مدیریت") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = phoneNumber,
                            onValueChange = { phoneNumber = it },
                            label = { Text("تلفن ثابت") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = mobileNumber,
                            onValueChange = { mobileNumber = it },
                            label = { Text("تلفن همراه") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }

                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        label = { Text("نشانی کسب‌وکار") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 2
                    )

                    OutlinedTextField(
                        value = nationalId,
                        onValueChange = { nationalId = it },
                        label = { Text("کد اقتصادی / شناسه ملی") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            }
        }

        // 2. Financial & Invoicing Settings
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("تنظیمات مالی و فاکتور", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                    Text("واحد پول برنامه:", style = MaterialTheme.typography.labelMedium)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        FilterChip(
                            selected = currency == "تومان",
                            onClick = { currency = "تومان" },
                            label = { Text("تومان") }
                        )
                        FilterChip(
                            selected = currency == "ریال",
                            onClick = { currency = "ریال" },
                            label = { Text("ریال") }
                        )
                    }

                    OutlinedTextField(
                        value = taxPercent,
                        onValueChange = { taxPercent = it },
                        label = { Text("درصد مالیات بر ارزش افزوده پیش‌فرض (%)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = invoiceFooterNote,
                        onValueChange = { invoiceFooterNote = it },
                        label = { Text("متن پاورقی فاکتورها (شرایط معامله / تشکر)") },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 3
                    )
                }
            }
        }

        // 3. Security & App Lock (قفل امنیتی و بیومتریک)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("قفل امنیتی نرم‌افزار (رمز عبور / بیومتریک)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("محافظت از اطلاعات مالی و اسناد با رمزگذاری ایمن PBKDF2", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = isPinLockEnabled,
                            onCheckedChange = {
                                targetPinLockState = it
                                showPinLockAuthDialog = true
                            }
                        )
                    }

                    if (isPinLockEnabled) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                        // Change Password Button
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("رمز عبور ورود", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                Text("تغییر رمز عبور فعلی با استانداردهای امنیتی", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            OutlinedButton(
                                onClick = { showChangePasswordDialog = true },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تغییر رمز", fontSize = 11.sp)
                            }
                        }

                        // Biometric Login Switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Fingerprint, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text("ورود با اثر انگشت / تشخیص چهره", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                                    Text("ورود سریع بدون نیاز به واردکردن رمز", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Switch(
                                checked = isBiometricEnabled,
                                onCheckedChange = { newState ->
                                    targetBiometricState = newState
                                    showBiometricAuthDialog = true
                                }
                            )
                        }

                        // Lock Timeout Selection
                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("زمان قفل خودکار برنامه:", style = MaterialTheme.typography.labelMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(
                                    0 to "بلافاصله",
                                    1 to "۱ دقیقه",
                                    5 to "۵ دقیقه",
                                    15 to "۱۵ دقیقه"
                                ).forEach { (min, label) ->
                                    FilterChip(
                                        selected = lockTimeoutMinutes == min,
                                        onClick = { lockTimeoutMinutes = min },
                                        label = { Text(label, fontSize = 10.sp) }
                                    )
                                }
                            }
                        }

                        // Lock Now Button
                        OutlinedButton(
                            onClick = { viewModel.lockApp() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = RoseExpense)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("قفل‌کردن فوری برنامه اکنون", fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        // 4. Backup & Restore (پشتیبان‌گیری و بازیابی)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("امنیت داده‌ها و پشتیبان‌گیری", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "اطلاعات شما به صورت کاملاً امن و محلی روی گوشی ذخیره می‌شود. برای جلوگیری از دست رفتن اطلاعات، حتماً نسخه پشتیبان تهیه فرمایید.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                viewModel.exportBackup { file ->
                                    BackupHelper.shareBackupFile(context, file)
                                }
                            },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("تهیه پشتیبان (Export)", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = { showRestoreDialog = true },
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("بازیابی (Restore)", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    // Restore Dialog
    if (showRestoreDialog) {
        var jsonInput by remember { mutableStateOf("") }
        var isConfirming by remember { mutableStateOf(false) }

        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("بازیابی نسخه پشتیبان") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "توجه: بازیابی اطلاعات، اطلاعات مشتریان، کالاها و تنظیمات را از متن پشتیبان بازگردانی می‌کند.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RoseExpense
                    )
                    OutlinedTextField(
                        value = jsonInput,
                        onValueChange = { jsonInput = it },
                        label = { Text("متن فایل پشتیبان (JSON)") },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp, max = 220.dp),
                        maxLines = 10
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (jsonInput.isNotBlank()) {
                            viewModel.restoreBackup(jsonInput)
                            showRestoreDialog = false
                        }
                    }
                ) {
                    Text("شروع بازیابی")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }

    // Confirm PIN lock changes with the current password.
    if (showPinLockAuthDialog) {
        var authPassword by remember { mutableStateOf("") }
        var authError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showPinLockAuthDialog = false },
            title = { Text(if (targetPinLockState) "فعال‌سازی قفل برنامه" else "غیرفعال‌سازی قفل برنامه") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("برای تغییر وضعیت قفل، رمز عبور فعلی برنامه را وارد کنید:")
                    if (authError != null) {
                        Text(
                            authError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = RoseExpense
                        )
                    }
                    OutlinedTextField(
                        value = authPassword,
                        onValueChange = { authPassword = it; authError = null },
                        label = { Text("رمز عبور فعلی") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val result = viewModel.togglePinLockEnabled(targetPinLockState, authPassword)
                        if (result.first) {
                            isPinLockEnabled = targetPinLockState
                            showPinLockAuthDialog = false
                        } else {
                            authError = result.second
                        }
                    }
                ) { Text("تأیید") }
            },
            dismissButton = {
                TextButton(onClick = { showPinLockAuthDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }

    // Change Password Dialog
    if (showChangePasswordDialog) {
        var oldPassword by remember { mutableStateOf("") }
        var newPassword by remember { mutableStateOf("") }
        var confirmPassword by remember { mutableStateOf("") }
        var errorMessage by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showChangePasswordDialog = false },
            title = { Text("تغییر رمز عبور ورود") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (errorMessage != null) {
                        Text(
                            text = errorMessage!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = RoseExpense
                        )
                    }
                    OutlinedTextField(
                        value = oldPassword,
                        onValueChange = { oldPassword = it; errorMessage = null },
                        label = { Text("رمز عبور فعلی") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it; errorMessage = null },
                        label = { Text("رمز عبور جدید (حداقل ۴ کاراکتر)") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; errorMessage = null },
                        label = { Text("تکرار رمز عبور جدید") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val result = viewModel.changePassword(oldPassword, newPassword, confirmPassword)
                        if (result.first) {
                            showChangePasswordDialog = false
                        } else {
                            errorMessage = result.second
                        }
                    }
                ) {
                    Text("ثبت رمز جدید")
                }
            },
            dismissButton = {
                TextButton(onClick = { showChangePasswordDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }

    // Biometric Auth Confirmation Dialog
    if (showBiometricAuthDialog) {
        var authPassword by remember { mutableStateOf("") }
        var authError by remember { mutableStateOf<String?>(null) }

        AlertDialog(
            onDismissRequest = { showBiometricAuthDialog = false },
            title = { Text(if (targetBiometricState) "فعال‌سازی اثر انگشت" else "غیرفعال‌سازی اثر انگشت") },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "برای تغییر وضعیت ورود بیومتریک، لطفاً رمز عبور فعلی برنامه را وارد کنید:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (authError != null) {
                        Text(
                            text = authError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = RoseExpense
                        )
                    }
                    OutlinedTextField(
                        value = authPassword,
                        onValueChange = { authPassword = it; authError = null },
                        label = { Text("رمز عبور فعلی") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val result = viewModel.setBiometricEnabled(targetBiometricState, authPassword)
                        if (result.first) {
                            isBiometricEnabled = targetBiometricState
                            showBiometricAuthDialog = false
                        } else {
                            authError = result.second
                        }
                    }
                ) {
                    Text("تأیید")
                }
            },
            dismissButton = {
                TextButton(onClick = { showBiometricAuthDialog = false }) {
                    Text("انصراف")
                }
            }
        )
    }
}
