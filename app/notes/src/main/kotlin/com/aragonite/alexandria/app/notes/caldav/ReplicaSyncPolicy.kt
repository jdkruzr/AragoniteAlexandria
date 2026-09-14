package com.aragonite.alexandria.app.notes.caldav

/** Device-local consent, excluded from library copies and sync rows. */
data class ReplicaSyncPolicy(val enabled:Boolean=false,val minutes:Int=15) {
    init {require(minutes in 0..1440)}
}
