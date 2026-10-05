package com.aragonite.alexandria.core.ink

import android.content.Context
import android.view.SurfaceView
import io.github.ireaderunofficial.ink.AhwListener
import io.github.ireaderunofficial.ink.AhwSession

/**
 * [IReaderAhwPort] over the unofficial iReader ink SDK (`../ireader_ink_sdk_unofficial`), which calls
 * the device's boot-classpath `android.eink.*`. Constructed only after [IReaderInkBackend.isAvailable].
 * The SDK catches and logs every vendor call.
 */
internal class VendorAhwPort : IReaderAhwPort {
    private val session = AhwSession()

    override fun createSurface(context: Context): SurfaceView {
        HiddenApiAccess.ensure() // HWSurfaceView reflects SurfaceView internals.
        return AhwSession.createSurface(context)
    }

    override fun connect(surface: SurfaceView, listener: IReaderAhwPort.Listener): Boolean =
        session.connect(surface, object : AhwListener {
            override fun onPoint(action: Int, x: Float, y: Float, eventTime: Long, pressure: Float, tilt: Float) =
                listener.onPoint(action, x, y, eventTime, pressure, tilt)
            override fun onTrack() = listener.onTrack()
        })

    override fun disconnect() = session.disconnect()
    override fun setLive(live: Boolean) = session.setLive(live)
    override fun setPen(type: Int, widthPx: Float, color: Int) = session.setPen(type, widthPx, color)
    override fun refresh(mode: Int) = AhwSession.refresh(mode)
}
