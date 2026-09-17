package com.aragonite.alexandria.app.notes

/** Finger manipulation is an explicit box hit, never ink or empty-space text creation. */
internal object WriterInteractionPolicy {
    fun canStartFingerBox(pointerCount: Int, drawing: Boolean, recentPen: Boolean, hitBox: Boolean) =
        pointerCount == 1 && !drawing && !recentPen && hitBox
}
