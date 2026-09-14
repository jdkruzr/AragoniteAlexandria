package com.aragonite.alexandria.app.notes

import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.MainThread

/** One destination-owned refresh after rendering, never a timer over an old screen. */
@MainThread
internal class AfterDrawRefresh {
    private var pendingHost:View?=null
    private var cancelPending:(()->Unit)?=null

    fun request(host:View,eligible:()->Boolean,refresh:(View)->Unit) {
        if(!eligible() || !host.isAttachedToWindow || !host.isShown) return
        if(pendingHost===host) {host.invalidate();return}
        cancel()
        val observer=host.viewTreeObserver
        var cancelled=false
        val finish=Runnable {
            if(!cancelled) {
                cancel()
                if(host.isAttachedToWindow && host.isShown && eligible()) refresh(host)
            }
        }
        val committed=Runnable {
            // Submission is not presentation. Give the compositor the following frame boundary
            // before asking the panel to clean up; this is not a panel-completion guarantee.
            if(!cancelled) host.postOnAnimation(finish)
        }
        val hardware=host.isHardwareAccelerated
        val listener=object:ViewTreeObserver.OnDrawListener {
            private var fired=false
            override fun onDraw() {
                if(fired) return
                fired=true
                // Software windows have no frame-commit callback. Leave the draw traversal
                // before scheduling their fallback. OnDraw + post alone is NOT a hardware
                // submission barrier: RenderThread may still be working on the new page.
                host.post(committed)
            }
        }
        val attachment=object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view:View) {}
            override fun onViewDetachedFromWindow(view:View) {cancel()}
        }
        pendingHost=host
        cancelPending={
            cancelled=true
            if(observer.isAlive) {
                if(hardware) observer.unregisterFrameCommitCallback(committed)
                else observer.removeOnDrawListener(listener)
            }
            host.removeCallbacks(committed)
            host.removeCallbacks(finish)
            host.removeOnAttachStateChangeListener(attachment)
            pendingHost=null;cancelPending=null
        }
        if(hardware) observer.registerFrameCommitCallback(committed)
        else observer.addOnDrawListener(listener)
        host.addOnAttachStateChangeListener(attachment)
        host.invalidate()
    }

    fun cancel() {cancelPending?.invoke()}
}
