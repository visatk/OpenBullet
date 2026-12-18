package com.drkingbd.openbullet

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.drkingbd.openbullet.data.local.WordlistFileStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("OpenBullet", appName)
  }

  @Test
  fun `wordlistFileStore writes atomically without leaving tmp artifacts`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = WordlistFileStore(context)
    val lines = listOf("user1@example.com:pass1", "user2@example.com:pass2")
    store.writeLines("wl_atomic_test", lines)

    val loaded = store.readLines("wl_atomic_test")
    assertEquals(lines, loaded)

    val dir = File(context.filesDir, "wordlists")
    assertFalse(File(dir, "wl_atomic_test.txt.tmp").exists())

    store.delete("wl_atomic_test")
    assertEquals(emptyList<String>(), store.readLines("wl_atomic_test"))
  }
}

