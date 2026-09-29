package com.aragonite.alexandria.app.notes

import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in read-only firmware diagnostics. See docs/research/boox-einkwise-2026-09.md. */
class BooxRefreshProbeTest {
    @Test fun inspectCurrentFirmwareConfiguration() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("booxEinkProbe") == "true")
        fun report(message: String) {
            Log.i("AlexandriaEinkProbe", message)
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", "$message\n") })
        }
        val context = instrumentation.targetContext
        instrumentation.startActivitySync(Intent(context, SetupQualificationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        instrumentation.waitForIdleSync()
        val bypass = Class.forName("org.lsposed.hiddenapibypass.HiddenApiBypass")
        bypass.getMethod("addHiddenApiExemptions", Array<String>::class.java)
            .invoke(null, arrayOf("") as Any)
        val helper = Class.forName("android.onyx.optimization.EInkHelper")
        helper.declaredMethods.filter { it.name.contains("Refresh") || it.name.contains("Flicker") }
            .sortedBy { it.name }.forEach { report("available: $it") }
        val rawGet = helper.getDeclaredMethod("getAppScopeRefreshMode").apply { isAccessible = true }
        val configGet = helper.getDeclaredMethod("getAppConfigFromService", List::class.java)
            .apply { isAccessible = true }
        fun config() = configGet.invoke(null, listOf(context.packageName)).toString()
        val epd = Class.forName("com.onyx.android.sdk.api.device.epd.EpdController")
        val sdkGet = epd.getMethod("getAppScopeRefreshMode")
        val original = rawGet.invoke(null) as Int
        val originalConfig = config()
        report("before: raw=$original sdk=${sdkGet.invoke(null)} config=$originalConfig")
    }
}
