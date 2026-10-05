package com.aragonite.alexandria.app.notes

import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class ForkIdentityQualificationTest {
    private val context get()=InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun separatePackageAndPrivateStorageKeepOriginalAppsOutOfScope() {
        assertEquals("com.aragonite.alexandria.qualification",context.packageName)
        assertTrue(context.getDatabasePath("identity-check.db").absolutePath.contains("/com.aragonite.alexandria.qualification/"))
        assertEquals(PackageManager.PERMISSION_DENIED,context.checkSelfPermission(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE))
        assertEquals("com.aragonite.alexandria.app.notes.SettingsQualificationActivity",SettingsQualificationActivity::class.java.name)
    }
    @Test fun launcherHasNewNameAndNormalEditorRemainsDisabled() {
        val pm=context.packageManager
        val setup=pm.getActivityInfo(ComponentName(context,SetupQualificationActivity::class.java),0)
        assertEquals("Alexandria Integration",setup.loadLabel(pm).toString())
        assertTrue(setup.exported);assertTrue(setup.enabled)
        // The production launcher and hosts stay disabled (and the launcher unexported) in the harness.
        for(name in listOf("LibraryActivityRead","NotebookActivityNote","SettingsActivity")) {
            val info=pm.getActivityInfo(ComponentName(context.packageName,"com.aragonite.alexandria.app.notes.$name"),PackageManager.MATCH_DISABLED_COMPONENTS)
            assertFalse(name,info.enabled)
        }
        assertFalse(pm.getActivityInfo(ComponentName(context.packageName,"com.aragonite.alexandria.app.notes.LibraryActivityRead"),
            PackageManager.MATCH_DISABLED_COMPONENTS).exported)
        val settings=pm.getActivityInfo(ComponentName(context,SettingsQualificationActivity::class.java),0)
        assertFalse(settings.exported)
    }
}
