package sgl.android

import android.content.Context
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import sgl.`Input$`
import sgl.proxy.ProxyKey

internal fun gameKey(code: Int): ProxyKey? = when (code) {
    KeyEvent.KEYCODE_DPAD_UP -> ProxyKey.arrowUp()
    KeyEvent.KEYCODE_DPAD_DOWN -> ProxyKey.arrowDown()
    KeyEvent.KEYCODE_DPAD_LEFT -> ProxyKey.left()
    KeyEvent.KEYCODE_DPAD_RIGHT -> ProxyKey.right()
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> ProxyKey.enter()
    KeyEvent.KEYCODE_SPACE -> ProxyKey.space()
    else -> null
}

/** Touches come on the UI thread; `dispatch` runs their delivery on the game's thread (the GLES
 *  thread, or the canvas game loop at its next frame), so the game never sees input while it
 *  updates. Without one (tests), they are delivered at once. */
class AndroidInputListener internal constructor(context: Context, private val dispatch: ((Runnable) -> Unit)?): View.OnTouchListener {
    constructor(context: Context) : this(context, null)

    // Android pointer IDs may be sparse. SGL tracks ten simultaneous touches.
    private val ids = IntArray(10) { -1 }

    val gestureDetector = GestureDetector(context, GameGestureListener())
    init {
        //no long press, user can long press and then scroll
        gestureDetector.setIsLongpressEnabled(false)
    }

    override fun onTouch(view: View?, event: MotionEvent?): Boolean {
        if(view == null || event == null)
            return false

        gestureDetector.onTouchEvent(event)

        if (dispatch == null) {
            deliver(event)
        } else {
            val copy = MotionEvent.obtain(event)
            dispatch(Runnable {
                try { deliver(copy) } finally { copy.recycle() }
            })
        }
        return true
    }

    private fun deliver(event: MotionEvent) {
        /*
         * Multi-touch on android starts with a first ACTION_DOWN event for the
         * very first pointer, then following down are ACTION_POINTER_DOWN, and
         * first up (as long as one finger is still left) is ACTION_POINTER_UP.
         * We only have the notion of Up and Down, with the pointer id to track
         * a multitouch gesture. A down or up event concerns one pointer only,
         * the one at getActionIndex(), even though it reports every pointer on
         * the screen: sending them all would make a finger resting on the
         * screen go down and up with each tap of another finger. Moves are
         * reported for every pointer.
         */

        val input = `Input$`.`MODULE$`.inputProcessor()
        val p = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val slot = ids.indexOf(-1)
                if (slot < 0) return
                ids[slot] = event.getPointerId(p)
                input.touchDown(event.getX(p).toInt(), event.getY(p).toInt(), slot)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val slot = ids.indexOf(event.getPointerId(p))
                if (slot < 0) return
                ids[slot] = -1
                input.touchUp(event.getX(p).toInt(), event.getY(p).toInt(), slot)
            }
            MotionEvent.ACTION_CANCEL -> releaseTouches()
            MotionEvent.ACTION_MOVE -> for (i in 0 until event.pointerCount) {
                val slot = ids.indexOf(event.getPointerId(i))
                if (slot < 0) continue
                for (h in 0 until event.historySize) {
                    input.touchMoved(event.getHistoricalX(i, h).toInt(), event.getHistoricalY(i, h).toInt(), slot)
                }
                input.touchMoved(event.getX(i).toInt(), event.getY(i).toInt(), slot)
            }
        }
    }

    internal fun releaseTouches() {
        val input = `Input$`.`MODULE$`
        for (slot in ids.indices) {
            if (ids[slot] >= 0) {
                ids[slot] = -1
                input.inputProcessor().touchCancel(input.touchX(slot), input.touchY(slot), slot)
            }
        }
    }
}

//TODO: must reintegrate these scrolling detection somewhere in the framework
class GameGestureListener: GestureDetector.SimpleOnGestureListener() {
//    override fun onScroll(ev1: MotionEvent, ev2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
//        //inputBuffer.touchScrollVector match {
//        //  case None =>
//        //    //inputBuffer.touchScrollVector = Some((distanceX, distanceY))
//        //  case Some((dx, dy)) =>
//        //    //inputBuffer.touchScrollVector = Some((dx + distanceX, dy + distanceY))
//        //}
//        return true
//    }
    override fun onSingleTapUp(event: MotionEvent): Boolean {
        val x = event.getX().toInt()
        val y = event.getY().toInt()
        //inputBuffer.touchPoint =  Some((x, y))
        return true
    }
}