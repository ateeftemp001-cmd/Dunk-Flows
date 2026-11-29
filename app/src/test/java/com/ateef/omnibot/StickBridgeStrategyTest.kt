package com.ateef.omnibot

import android.graphics.Bitmap
import android.graphics.Color
import com.ateef.omnibot.strategy.StickBridgeStrategy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StickBridgeStrategyTest {

    @Test
    fun `detects dark left pillar and bright gold target accurately`() = runTest {
        val screenW = 1000
        val screenH = 2000
        val bitmap = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888)

        val skyColor = Color.rgb(210, 235, 250)
        val pillarColor = Color.rgb(18, 22, 30)
        val goldColor = Color.rgb(255, 210, 0)

        // Populate strip rows [1100..1380] directly into Bitmap pixel buffer
        val stripYStart = 1100
        val stripYEnd = 1380
        val stripHeight = stripYEnd - stripYStart
        val stripPixels = IntArray(screenW * stripHeight) { skyColor }

        for (y in 0 until stripHeight) {
            val rowOffset = y * screenW
            // Dark pillar on the left (x = 120..259)
            for (x in 120 until 260) {
                stripPixels[rowOffset + x] = pillarColor
            }
            // Bright yellow/gold Double-Score square (x = 740..780 -> center 760)
            for (x in 740..780) {
                stripPixels[rowOffset + x] = goldColor
            }
        }
        bitmap.setPixels(stripPixels, 0, screenW, 0, stripYStart, screenW, stripHeight)

        val strategy = StickBridgeStrategy()
        val stats = strategy.executeTurn(
            bitmap = bitmap,
            screenW = screenW,
            screenH = screenH,
            msPerPx = 1.20f,
        )

        assertTrue("startX should be near 259, got ${stats.startX}", stats.startX in 258..260)
        assertTrue("targetX should be near 760, got ${stats.targetX}", stats.targetX in 759..761)
        val expectedHold = ((stats.targetX - stats.startX) * 1.20f).toLong()
        assertEquals(expectedHold, stats.holdMs)

        bitmap.recycle()
    }
}
