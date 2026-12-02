package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Hesabdary Mika AI", appName)
  }

  @Test
  fun securityLockoutUsesPersistentApplicationPreferences() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    com.example.util.SecurityHelper.resetLockout(context)
    assertEquals(0, com.example.util.SecurityHelper.getFailedAttempts(context))
    assertEquals(false, com.example.util.SecurityHelper.isLockedOut(context))

    repeat(4) {
      com.example.util.SecurityHelper.recordFailedAttempt(context)
    }
    assertEquals(4, com.example.util.SecurityHelper.getFailedAttempts(context))
    assertEquals(false, com.example.util.SecurityHelper.isLockedOut(context))

    assertEquals(30L, com.example.util.SecurityHelper.recordFailedAttempt(context))
    assertEquals(true, com.example.util.SecurityHelper.isLockedOut(context))
    assertTrue(com.example.util.SecurityHelper.getRemainingLockoutSeconds(context) > 0L)

    com.example.util.SecurityHelper.resetLockout(context)
    assertEquals(false, com.example.util.SecurityHelper.isLockedOut(context))
    assertEquals(0L, com.example.util.SecurityHelper.getRemainingLockoutSeconds(context))
  }
}
