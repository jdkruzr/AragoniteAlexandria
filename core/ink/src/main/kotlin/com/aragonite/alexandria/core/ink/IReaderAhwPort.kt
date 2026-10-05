package com.aragonite.alexandria.core.ink

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.SurfaceView

/**
 * The only seam between [IReaderInkBackend] and the vendor `android.eink.*` API. Expressed in our
 * own types so the backend's behavior is testable on the JVM with a fake, and so vendor classes are
 * loaded only on a device that has them ([VendorAhwPort]).
 */
internal interface IReaderAhwPort {
    /** Firmware callbacks, delivered on the main looper (probe-verified). Copy, never retain. */
    interface Listener {
        fun onPoint(action: Int, x: Float, y: Float, eventTime: Long, pressure: Float, tilt: Float)
        fun onTrack()
    }

    /** A SurfaceView whose holder binds the firmware surface on its first post after surfaceChanged. */
    fun createSurface(context: Context): SurfaceView

    /** Take [surface]'s firmware handle, close the gate, and register [listener]. False if unusable. */
    fun connect(surface: SurfaceView, listener: Listener): Boolean

    /** Close the gate and unregister. Never call from inside a firmware callback (vendor CME). */
    fun disconnect()

    /** Open/close the firmware ink gate. Implementations call the vendor only on transitions. */
    fun setLive(live: Boolean)

    fun setPen(type: Int, widthPx: Float, color: Int)

    /**
     * Invalidate [dirty] in [view] so its pixels reach the window buffer WITHOUT a panel update
     * (`EINK_EPDC_IGNORE_REFRESH`). False when the vendor call is unavailable.
     */
    fun invalidateQuietly(view: View, dirty: Rect): Boolean

    /** Display-wide non-blocking refresh with an `EinkMode` value (`EPDCDevice.forceRefresh`). */
    fun refresh(mode: Int)
}
