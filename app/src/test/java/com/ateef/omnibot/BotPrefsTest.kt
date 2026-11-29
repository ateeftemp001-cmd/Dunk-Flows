package com.ateef.omnibot

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ateef.omnibot.model.BotPrefs
import com.ateef.omnibot.model.BotStateRepository
import com.ateef.omnibot.model.StrategyType
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BotPrefsTest {

    @Test
    fun `app name matches OmniBot`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("OmniBot", context.getString(R.string.app_name))
    }

    @Test
    fun `msPerPixel defaults to 1_20 and persists step adjustments`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals(1.20f, BotPrefs.getMsPerPixel(context), 0.001f)

        BotStateRepository.syncFromPrefs(context)
        val updated = BotStateRepository.adjustMsPerPixel(context, 0.02f)
        assertEquals(1.22f, updated, 0.001f)
        assertEquals(1.22f, BotPrefs.getMsPerPixel(context), 0.001f)
    }

    @Test
    fun `strategy selection persists in SharedPreferences`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        BotPrefs.setStrategy(context, StrategyType.UNIVERSAL_COLOR_TRIGGER)
        assertEquals(StrategyType.UNIVERSAL_COLOR_TRIGGER, BotPrefs.getStrategy(context))
    }
}
