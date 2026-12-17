package com.studybuddy.probe

import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * '화면도 같이 보기'용 화면 캡처.
 * Android 14+에서는 MediaProjection 하나당 가상 화면을 한 번만 만들 수 있으므로
 * 처음에 만들어 두고, 평소에는 화면 연결을 끊어(setSurface(null)) 비용을 0으로 둔다.
 * 찍을 때만 연결해 첫 프레임 한 장을 JPEG로 받는다.
 */
class ScreenGrabber(projection: MediaProjection, screenW: Int, screenH: Int, dpi: Int) {

    private val width = 600
    private val height = (screenH.toLong() * width / screenW).toInt()
    private val thread = HandlerThread("grab").apply { start() }
    private val handler = Handler(thread.looper)
    private val reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
    private val display: VirtualDisplay = projection.createVirtualDisplay(
        "studyprobe-grab", width, height, dpi,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, null, null, handler,
    ) ?: error("가상 화면을 만들 수 없습니다")
    private val waiting = AtomicBoolean(false)

    /** 한 장 찍어 base64 JPEG로 돌려준다. 실패하거나 시간이 지나면 null. */
    fun grab(onResult: (String?) -> Unit) {
        if (!waiting.compareAndSet(false, true)) { onResult(null); return }
        reader.setOnImageAvailableListener({ r ->
            val img = r.acquireLatestImage() ?: return@setOnImageAvailableListener
            if (!waiting.get()) { img.close(); return@setOnImageAvailableListener }
            try {
                val plane = img.planes[0]
                val rowPadding = plane.rowStride - plane.pixelStride * width
                val bmp = Bitmap.createBitmap(width + rowPadding / plane.pixelStride, height, Bitmap.Config.ARGB_8888)
                bmp.copyPixelsFromBuffer(plane.buffer)
                val cropped = Bitmap.createBitmap(bmp, 0, 0, width, height)
                val out = ByteArrayOutputStream()
                cropped.compress(Bitmap.CompressFormat.JPEG, 70, out)
                finish(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), onResult)
            } catch (_: Exception) {
                finish(null, onResult)
            } finally {
                img.close()
            }
        }, handler)
        display.surface = reader.surface
        handler.postDelayed({ if (waiting.get()) finish(null, onResult) }, 1500)
    }

    private fun finish(result: String?, onResult: (String?) -> Unit) {
        if (!waiting.compareAndSet(true, false)) return
        display.surface = null
        reader.setOnImageAvailableListener(null, null)
        onResult(result)
    }

    fun release() {
        runCatching { display.release() }
        runCatching { reader.close() }
        thread.quitSafely()
    }
}
