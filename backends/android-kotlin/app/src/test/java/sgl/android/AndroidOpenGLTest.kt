package sgl.android

import android.view.KeyEvent
import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sgl.proxy.ProxyKey

class AndroidOpenGLTest {
    @Test
    fun captureReversesRowsAndKeepsRgbaChannels() {
        val buffer = ByteBuffer.allocateDirect(16)
        buffer.put(ByteArray(16) { it.toByte() })
        buffer.rewind()
        assertArrayEquals(
            byteArrayOf(8, 9, 10, 11, 12, 13, 14, 15, 0, 1, 2, 3, 4, 5, 6, 7),
            topDownPixels(buffer, 2, 2),
        )
    }

    @Test
    fun directionsUseScalaSingletonsAndLeaveSystemKeysToAndroid() {
        val right = checkNotNull(gameKey(KeyEvent.KEYCODE_DPAD_RIGHT))
        try {
            right.down()
            assertTrue(ProxyKey.right().pressed())
            assertFalse(ProxyKey.left().pressed())
        } finally {
            right.up()
        }
        assertFalse(ProxyKey.right().pressed())
        assertSame(ProxyKey.left(), gameKey(KeyEvent.KEYCODE_DPAD_LEFT))
        assertNull(gameKey(KeyEvent.KEYCODE_BACK))
        assertNull(gameKey(KeyEvent.KEYCODE_VOLUME_UP))
    }
}
