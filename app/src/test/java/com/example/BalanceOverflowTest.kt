package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.BankAccount
import com.example.data.local.Customer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BalanceOverflowTest {

    @Test
    fun customerBalanceUpdateRejectsOverflowWithoutChangingStoredInteger() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.customerDao()
            val id = dao.insertCustomer(Customer(name = "آزمون", currentBalance = Long.MAX_VALUE))

            assertEquals(0, dao.adjustCustomerBalance(id, 1L))
            assertEquals(Long.MAX_VALUE, dao.getCustomerByIdDirect(id)?.currentBalance)
            assertEquals(1, dao.adjustCustomerBalance(id, -1L))
            assertEquals(Long.MAX_VALUE - 1L, dao.getCustomerByIdDirect(id)?.currentBalance)

            val minId = dao.insertCustomer(Customer(name = "آزمون حداقل", currentBalance = Long.MIN_VALUE))
            assertEquals(0, dao.adjustCustomerBalance(minId, -1L))
            assertEquals(Long.MIN_VALUE, dao.getCustomerByIdDirect(minId)?.currentBalance)
        } finally {
            db.close()
        }
    }

    @Test
    fun bankBalanceUpdateRejectsOverflowWithoutChangingStoredInteger() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.accountAndSettingsDao()
            val id = dao.insertAccount(BankAccount(title = "آزمون", currentBalance = Long.MAX_VALUE))

            assertEquals(0, dao.adjustAccountBalance(id, 1L))
            assertEquals(Long.MAX_VALUE, dao.getAccountByIdDirect(id)?.currentBalance)
            assertEquals(1, dao.adjustAccountBalance(id, -1L))
            assertEquals(Long.MAX_VALUE - 1L, dao.getAccountByIdDirect(id)?.currentBalance)

            val minId = dao.insertAccount(BankAccount(title = "آزمون حداقل", currentBalance = Long.MIN_VALUE))
            assertEquals(0, dao.adjustAccountBalance(minId, -1L))
            assertEquals(Long.MIN_VALUE, dao.getAccountByIdDirect(minId)?.currentBalance)
        } finally {
            db.close()
        }
    }
}
