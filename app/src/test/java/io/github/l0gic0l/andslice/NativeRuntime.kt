package io.github.l0gic0l.andslice

import android.graphics.Bitmap
import java.nio.ByteBuffer

/**
 * Has Robolectric's native Android code look up its Java classes now, on the test's own thread. It does that
 * once, when it is first needed, and aborts the whole test run if the lookup fails. On GitHub that happened
 * on a worker thread of the app ("Class not found: java/nio/ShortBuffer").
 */
fun prepareNativeRuntime() {
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocateDirect(4))
}
