package com.aragonite.alexandria.core.ink

/** Pure selection policy for Boox panel refresh; kept separate so it is JVM-testable. */
internal object BooxRefreshPolicy {
    /** Alpha-composited tools whose settled gray/color needs a color-accurate waveform on Kaleido. */
    fun needsAccurateColor(kind: BrushKind): Boolean = when (kind) {
        BrushKind.TRANSLUCENT_MARKER, BrushKind.HIGHLIGHTER -> true
        else -> false
    }
}
