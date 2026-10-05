package com.aragonite.alexandria.core.ink

import android.content.Context
import android.eink.EPDCDevice
import android.eink.api.ViewAPI
import android.graphics.Rect
import android.view.View
import android.eink.view.FBHandSurface
import android.eink.view.HWSurfaceView
import android.eink.view.IAhwTouchListenerV2
import android.eink.view.IFBHandSurface
import android.util.Log
import android.view.SurfaceView

/**
 * [IReaderAhwPort] over the device's boot-classpath `android.eink.*` (compiled against
 * `:core:ink-ireader-stubs`, never packaged). Constructed only after [IReaderInkBackend.isAvailable].
 * Every vendor call is caught and logged.
 */
internal class VendorAhwPort : IReaderAhwPort {
    private var fb: IFBHandSurface? = null
    private var v2: IAhwTouchListenerV2? = null
    private var live: Boolean? = null

    /**
     * Owner token for the firmware's reference-counted disable list. That list is an ArrayList that
     * accepts duplicates (probe), so [setLive] calls it only on transitions.
     */
    private val token = Any()

    override fun createSurface(context: Context): SurfaceView {
        HiddenApiAccess.ensure()
        return HWSurfaceView(context)
    }

    override fun connect(surface: SurfaceView, listener: IReaderAhwPort.Listener): Boolean {
        disconnect()
        val hw = surface as? HWSurfaceView ?: run {
            Log.e(TAG, "input surface is ${surface.javaClass.name}, not HWSurfaceView; no firmware ink")
            return false
        }
        return try {
            val handle = hw.getFBSurface()
            // A new FBHandSurface starts with auto handwrite ON; close it before anything can ink.
            handle.disableAutoHandWrite(token)
            live = false
            handle.setAhwEnableLineMode(false)
            val callback = object : IAhwTouchListenerV2 {
                override fun onAhwAddPoint(p: IAhwTouchListenerV2.ParamAddPoint) {
                    val h = p.point
                    listener.onPoint(h.action, h.x, h.y, h.eventtime, h.pressure, h.tilt)
                }
                override fun onAhwAddTrack(t: IAhwTouchListenerV2.ParamAddTrack) = listener.onTrack()
                override fun onAhwSetPen(p: IAhwTouchListenerV2.ParamSetPen) {}
            }
            (handle as FBHandSurface).addAhwTouchListenerV2(callback)
            fb = handle; v2 = callback
            true
        } catch (t: Throwable) {
            Log.w(TAG, "connect failed", t)
            false
        }
    }

    override fun disconnect() {
        val handle = fb ?: return
        try {
            setLive(false)
            v2?.let { (handle as? FBHandSurface)?.removeAhwTouchListenerV2(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "disconnect failed", t)
        }
        fb = null; v2 = null; live = null
    }

    override fun setLive(live: Boolean) {
        val handle = fb ?: return
        if (this.live == live) return
        try {
            if (live) handle.enableAutoHandWrite(token) else handle.disableAutoHandWrite(token)
            this.live = live
            Log.d(TAG, "gate ${if (live) "open" else "closed"}")
        } catch (t: Throwable) {
            Log.w(TAG, "setLive($live) failed", t)
        }
    }

    override fun setPen(type: Int, widthPx: Float, color: Int) {
        val handle = fb ?: return
        try {
            handle.setAhwPenType(type)
            handle.setAhwPenWidth(widthPx)
            handle.setAhwPenColor(color)
        } catch (t: Throwable) {
            Log.w(TAG, "setPen failed", t)
        }
    }

    override fun invalidateQuietly(view: View, dirty: Rect): Boolean = try {
        ViewAPI.invalidate(view, dirty, ViewAPI.getUpdateMode(view) or IReaderInkLogic.IGNORE_REFRESH)
        true
    } catch (t: Throwable) {
        Log.w(TAG, "quiet invalidate failed", t)
        false
    }

    override fun refresh(mode: Int) {
        try {
            EPDCDevice.forceRefresh(mode)
        } catch (t: Throwable) {
            Log.w(TAG, "forceRefresh failed", t)
        }
    }

    private companion object { const val TAG = "IReaderAhwPort" }
}
