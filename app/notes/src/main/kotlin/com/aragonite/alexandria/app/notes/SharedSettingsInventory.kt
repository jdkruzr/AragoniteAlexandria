package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.app.notes.SharedSettingsView.Section as S

/** Planned/informational Settings rows. The legacy Settings screen is retired; its controls all
 * have shared homes (audited 2026-10-05, the last being the Viwoods direct-ink toggle). */
internal object SharedSettingsInventory {
    class Item(val section:SharedSettingsView.Section,val title:Int,val detail:Int)
    val items=listOf(
        Item(S.ABOUT,R.string.settings_plan_licenses_title,R.string.settings_plan_licenses),
    )
}
