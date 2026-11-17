package com.example

import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.BusinessSettings
import com.example.ui.screens.*
import com.example.ui.theme.BusinessManagerTheme
import com.example.ui.viewmodel.BusinessViewModel
import com.example.ui.viewmodel.ScreenTab

class MainActivity : FragmentActivity() {

    private val viewModel: BusinessViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BusinessManagerTheme {
                // Ensure 100% Right-To-Left layout for Persian language
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    BusinessManagerApp(viewModel = viewModel)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        // Respect the configured background lock delay (0 means immediate lock).
        viewModel.onAppBackgrounded()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BusinessManagerApp(viewModel: BusinessViewModel) {
    val isUnlocked by viewModel.isUnlocked.collectAsStateWithLifecycle()
    val isSetupRequired by viewModel.isSetupRequired.collectAsStateWithLifecycle()
    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val showCreateInvoice by viewModel.showCreateInvoice.collectAsStateWithLifecycle()
    val createInvoiceType by viewModel.createInvoiceType.collectAsStateWithLifecycle()
    val editingInvoice by viewModel.editingInvoice.collectAsStateWithLifecycle()
    val previewInvoice by viewModel.previewInvoice.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val statusMessage by viewModel.statusMessage.collectAsStateWithLifecycle()
    val entryReminders by viewModel.entryReminders.collectAsStateWithLifecycle()
    var showEntryReminders by remember { mutableStateOf(false) }
    LaunchedEffect(isUnlocked, entryReminders) { if (isUnlocked && entryReminders.isNotEmpty()) showEntryReminders = true }

    val snackbarHostState = remember { SnackbarHostState() }
    var showMoreMenu by remember { mutableStateOf(false) }

    LaunchedEffect(statusMessage) {
        statusMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.clearStatusMessage()
        }
    }

    var showSplash by rememberSaveable { mutableStateOf(true) }

    // Display 5-second Splash Screen on app launch
    if (showSplash) {
        SplashScreen(
            onTimeout = {
                showSplash = false
            }
        )
        return
    }

    // If app is PIN/password locked or first run setup is required, present LockScreen
    if (!isUnlocked) {
        LockScreen(
            isSetupMode = isSetupRequired,
            isBiometricEnabled = settings?.isBiometricEnabled == true,
            onSetupPassword = { p, c -> viewModel.setupInitialPassword(p, c) },
            onUnlockPassword = { p -> viewModel.unlockApp(p) },
            onBiometricSuccess = { viewModel.unlockWithBiometric() }
        )
        return
    }

    // Full screen Create/Edit Invoice subscreen
    if (showCreateInvoice) {
        BackHandler {
            viewModel.closeCreateInvoice()
        }
        CreateInvoiceScreen(
            viewModel = viewModel,
            initialType = createInvoiceType,
            editingInvoice = editingInvoice,
            onClose = { viewModel.closeCreateInvoice() }
        )
        return
    }

    // Handle back button on sub-tabs to return to Dashboard
    if (currentTab != ScreenTab.DASHBOARD) {
        BackHandler {
            viewModel.selectTab(ScreenTab.DASHBOARD)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                title = {
                    Text(
                        text = when (currentTab) {
                            ScreenTab.DASHBOARD -> settings?.businessName ?: "داشبورد"
                            ScreenTab.INVOICES -> "فاکتورها"
                            ScreenTab.PRODUCTS -> "کالاها و انبار"
                            ScreenTab.CUSTOMERS -> "اشخاص و طرف‌حساب‌ها"
                            ScreenTab.ACCOUNTING -> "حسابداری"
                            ScreenTab.REPORTS -> "گزارش‌ها"
                            ScreenTab.NOTES -> "یادداشت‌ها"
                            ScreenTab.LOANS -> "وام و اقساط"
                            ScreenTab.HISTORY -> "تاریخچه عملیات"
                            ScreenTab.SETTINGS -> "تنظیمات"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                },
                actions = {
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.testTag("nav_more_button")
                        ) {
                            Icon(Icons.Default.MoreVert, contentDescription = "سایر بخش‌ها")
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("گزارش‌ها") },
                                leadingIcon = { Icon(Icons.Default.Assessment, contentDescription = null) },
                                modifier = Modifier.testTag("nav_reports_button"),
                                onClick = { showMoreMenu = false; viewModel.selectTab(ScreenTab.REPORTS) }
                            )
                            DropdownMenuItem(
                                text = { Text("یادداشت‌ها") },
                                leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) },
                                modifier = Modifier.testTag("nav_notes_button"),
                                onClick = { showMoreMenu = false; viewModel.selectTab(ScreenTab.NOTES) }
                            )
                            DropdownMenuItem(
                                text = { Text("وام و اقساط") },
                                leadingIcon = { Icon(Icons.Default.AccountBalance, contentDescription = null) },
                                onClick = { showMoreMenu = false; viewModel.selectTab(ScreenTab.LOANS) }
                            )
                            DropdownMenuItem(
                                text = { Text("تاریخچه عملیات") },
                                leadingIcon = { Icon(Icons.Default.History, contentDescription = null) },
                                onClick = { showMoreMenu = false; viewModel.selectTab(ScreenTab.HISTORY) }
                            )
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("تنظیمات") },
                                leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                modifier = Modifier.testTag("nav_settings_button"),
                                onClick = { showMoreMenu = false; viewModel.selectTab(ScreenTab.SETTINGS) }
                            )
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                modifier = Modifier.testTag("bottom_nav_bar"),
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 4.dp
            ) {
                val primaryTabs = listOf(
                    Triple(ScreenTab.DASHBOARD, "داشبورد", Icons.Default.Dashboard),
                    Triple(ScreenTab.INVOICES, "فاکتورها", Icons.Default.Receipt),
                    Triple(ScreenTab.PRODUCTS, "انبار", Icons.Default.Inventory),
                    Triple(ScreenTab.CUSTOMERS, "اشخاص", Icons.Default.People),
                    Triple(ScreenTab.ACCOUNTING, "حسابداری", Icons.Default.AccountBalanceWallet)
                )

                primaryTabs.forEach { (tab, title, icon) ->
                    NavigationBarItem(
                        selected = currentTab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        icon = { Icon(icon, contentDescription = title) },
                        label = { Text(title, fontSize = 11.sp, fontWeight = if (currentTab == tab) FontWeight.Bold else FontWeight.Normal) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = MaterialTheme.colorScheme.secondary,
                            selectedTextColor = MaterialTheme.colorScheme.secondary,
                            indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                ScreenTab.DASHBOARD -> DashboardScreen(viewModel = viewModel)
                ScreenTab.INVOICES -> InvoicesScreen(viewModel = viewModel)
                ScreenTab.PRODUCTS -> ProductsScreen(viewModel = viewModel)
                ScreenTab.CUSTOMERS -> CustomersScreen(viewModel = viewModel)
                ScreenTab.ACCOUNTING -> AccountingScreen(viewModel = viewModel)
                ScreenTab.REPORTS -> ReportsScreen(viewModel = viewModel)
                ScreenTab.NOTES -> NotesScreen(viewModel = viewModel)
                ScreenTab.LOANS -> LoansScreen(viewModel = viewModel)
                ScreenTab.HISTORY -> AuditHistoryScreen(viewModel = viewModel)
                ScreenTab.SETTINGS -> SettingsScreen(viewModel = viewModel)
            }
        }
    }

    // Modal Invoice Preview Dialog
    previewInvoice?.let { data ->
        InvoicePreviewDialog(
            data = data,
            settings = settings ?: BusinessSettings(),
            onDismiss = { viewModel.closeInvoicePreview() },
            onCancelInvoice = { viewModel.cancelInvoice(data.invoice) },
            onEditInvoice = { viewModel.openEditInvoice(data.invoice.id) }
        )
    }
    if (showEntryReminders && isUnlocked && entryReminders.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showEntryReminders = false },
            title = { Text("یادآوری‌های امروز") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    entryReminders.forEach { reminder ->
                        Column {
                            Text(reminder.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            Text(reminder.message, style = MaterialTheme.typography.bodyMedium)
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showEntryReminders = false }) { Text("متوجه شدم") } }
        )
    }
}
