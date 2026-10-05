// Compile-time signatures for the iReader/Zhangyue firmware ink API (android.eink.*), which ships
// in the device's boot classpath (framework.jar) on the Musnap Ocean. Consumers depend on this
// module with `compileOnly` ONLY: it must never be packaged, so the device's real classes are the
// ones that load. Bodies throw like android.jar stubs. Signatures are copied from the decompiled
// framework in ~/ocean-re/decompiled/framework-jadx/sources/android/eink/ — add members as needed,
// never invent ones the firmware lacks.
plugins {
    id("forestnote.android.library")
}

android {
    namespace = "com.aragonite.alexandria.core.ink.ireaderstubs"
}
