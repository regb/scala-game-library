package sgl.android

import android.app.Activity
import android.view.MotionEvent
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import sgl.`Input$`

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class AndroidTouchTest {
    @Test
    fun sparseAndroidPointerIdsKeepTheirSlotUntilUpOrCancel() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val view = View(controller.get())
        val listener = AndroidInputListener(controller.get())
        val input = `Input$`.`MODULE$`
        fun send(action: Int, vararg ids: Int) {
            val event = MotionEvent.obtain(
                0L, 5L, action, ids.size,
                Array(ids.size) { MotionEvent.PointerProperties().apply { id = ids[it] } },
                Array(ids.size) { MotionEvent.PointerCoords().apply { x = ids[it].toFloat() } },
                0, 0, 1f, 1f, 0, 0, 0, 0,
            )
            try {
                assertTrue(listener.onTouch(view, event))
            } finally {
                event.recycle()
            }
        }
        try {
            send(MotionEvent.ACTION_DOWN, 15)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 15, 22)
            assertTrue(input.isTouched(0))
            assertTrue(input.isTouched(1))
            send(MotionEvent.ACTION_POINTER_UP, 15, 22)
            send(MotionEvent.ACTION_MOVE, 22)
            assertFalse(input.isTouched(0))
            assertEquals(22, input.touchX(1))
            send(MotionEvent.ACTION_CANCEL, 22)
            assertFalse(input.isTouched(1))

            // A game can tell a touch that the system took from one that was lifted.
            val seen = ArrayList<String>()
            input.setInputProcessor(object : sgl.InputProcessor {
                override fun touchUp(x: Int, y: Int, pointer: Int): Boolean { seen.add("up $pointer"); return true }
                override fun touchCancel(x: Int, y: Int, pointer: Int): Boolean { seen.add("cancel $x $pointer"); return true }
            })
            send(MotionEvent.ACTION_DOWN, 15)
            send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 15, 22)
            send(MotionEvent.ACTION_POINTER_UP, 15, 22)
            send(MotionEvent.ACTION_CANCEL, 22)
            assertEquals(listOf("up 0", "cancel 22 1"), seen)
            assertFalse(input.isTouched(1))
        } finally {
            input.clearInputProcessor()
            listener.releaseTouches()
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun withADispatcherTouchesReachTheGameOnlyWhenTheQueueRuns() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val view = View(controller.get())
        val queue = ArrayList<Runnable>()
        val listener = AndroidInputListener(controller.get()) { task -> queue.add(task) }
        val input = `Input$`.`MODULE$`
        val event = MotionEvent.obtain(0L, 5L, MotionEvent.ACTION_DOWN, 7f, 9f, 0)
        try {
            assertTrue(listener.onTouch(view, event))
        } finally {
            event.recycle()
        }
        try {
            // Canvas mode: the game loop runs the queue at its next frame, not the UI thread now.
            assertFalse(input.isTouched(0))
            assertEquals(1, queue.size)
            queue.forEach { it.run() }
            assertTrue(input.isTouched(0))
            assertEquals(7, input.touchX(0))
        } finally {
            listener.releaseTouches()
            controller.pause().stop().destroy()
        }
    }
}
