package com.aragonite.alexandria.app.notes

import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.MainThread

/** One destination-owned refresh after its frame is submitted, never a timer over an old screen. */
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
        val listener=object:ViewTreeObserver.OnDrawListener {
            private var fired=false
            override fun onDraw() {
                if(fired) return
                fired=true
                // Removing this listener inside onDraw is forbidden. Posting also puts the
                // refresh after frame submission, not merely after an Activity's onResume.
                host.post {
                    if(cancelled) return@post
                    cancel()
                    if(host.isAttachedToWindow && host.isShown && eligible()) refresh(host)
                }
            }
        }
        val attachment=object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view:View) {}
            override fun onViewDetachedFromWindow(view:View) {cancel()}
        }
        pendingHost=host
        cancelPending={
            cancelled=true
            if(observer.isAlive) observer.removeOnDrawListener(listener)
            host.removeOnAttachStateChangeListener(attachment)
            pendingHost=null;cancelPending=null
        }
        observer.addOnDrawListener(listener)
        host.addOnAttachStateChangeListener(attachment)
        host.invalidate()
    }

    fun cancel() {cancelPending?.invoke()}
}
