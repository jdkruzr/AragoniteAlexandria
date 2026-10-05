package com.aragonite.alexandria.app.notes

import android.os.Bundle

/** The production Settings host driven by the isolated harness. */
class SettingsQualificationActivity:SettingsActivity() {
    override fun onCreate(saved:Bundle?) {
        check(packageName=="com.aragonite.alexandria.qualification")
        QualificationHarness.install()
        super.onCreate(saved)
    }
    companion object {const val OPEN_SYNC=SettingsActivity.OPEN_SYNC}
}
