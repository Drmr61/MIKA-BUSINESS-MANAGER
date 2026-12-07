package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "bank_accounts")
data class BankAccount(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String, // e.g. صندوق فروشگاه, بانک ملت شعبه مرکزی, کارتخوان سامان
    val type: String = "بانک", // صندوق, بانک, کارتخوان
    val accountNumber: String = "",
    val cardNumber: String = "",
    val bankName: String = "",
    val currentBalance: Long = 0L,
    val isActive: Boolean = true
)

@Entity(tableName = "business_settings")
data class BusinessSettings(
    @PrimaryKey
    val id: Int = 1,
    val businessName: String = "مدیریت کسب‌وکار من",
    val ownerName: String = "مدیریت",
    val phoneNumber: String = "۰۲۱-۸۸۸۸۸۸۸۸",
    val mobileNumber: String = "۰۹۱۲۰۰۰۰۰۰۰",
    val address: String = "تهران، خیابان ولیعصر",
    val nationalId: String = "",
    val taxPercent: Double = 10.0,
    val currency: String = "تومان", // تومان, ریال
    val preventNegativeStock: Boolean = true,
    val isPinLockEnabled: Boolean = false,
    val pinCode: String = "", // Legacy plain PIN (migrated to passwordHash on first login)
    val passwordHash: String = "", // PBKDF2-HMAC-SHA256 versioned salt & hash
    val isBiometricEnabled: Boolean = false, // Biometric fingerprint authentication toggle
    val isSecuritySetupCompleted: Boolean = false, // Set to true once user sets initial password
    val lockTimeoutMinutes: Int = 0, // 0 = Immediately upon app backgrounding/exit
    val invoiceFooterNote: String = "با تشکر از حسن انتخاب شما. فاقد اعتبار بدون مهر و امضا."
)
