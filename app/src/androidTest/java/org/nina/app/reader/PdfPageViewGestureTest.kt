package org.nina.app.reader

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfPageViewGestureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun tap(view: PdfPageView, x: Float) {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(now, now, action, x, 250f, 0).also {
                view.onTouchEvent(it)
                it.recycle()
            }
        }
    }

    @Test fun doubleTapZoomsWithoutTurningAPage() {
        val pageTurns = AtomicInteger()
        lateinit var view: PdfPageView
        instrumentation.runOnMainSync {
            view = PdfPageView(instrumentation.targetContext).apply {
                layout(0, 0, 800, 1000)
                onTap = { pageTurns.incrementAndGet() }
            }
            tap(view, 80f)
        }
        SystemClock.sleep(70)
        instrumentation.runOnMainSync { tap(view, 80f) }
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout().toLong() + 50)
        instrumentation.runOnMainSync {
            assertEquals(2f, view.zoom, 0f)
            assertEquals("Zoom gesture must not also turn a page", 0, pageTurns.get())
        }
    }

    @Test fun singleTapStillReachesTheReadingZone() {
        val pageTurns = AtomicInteger()
        instrumentation.runOnMainSync {
            val view = PdfPageView(instrumentation.targetContext).apply {
                layout(0, 0, 800, 1000)
                onTap = { x -> assertEquals(80f, x, 0f); pageTurns.incrementAndGet() }
            }
            tap(view, 80f)
        }
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout().toLong() + 50)
        assertEquals(1, pageTurns.get())
    }
}
