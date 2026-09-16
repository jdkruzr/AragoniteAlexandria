package com.aragonite.alexandria.app.notes

import org.junit.Test
import kotlin.test.*

class ReadingDefaultsTest {
    @Test fun defaultsAreValidAndNonFiniteOrOutOfRangeValuesAreRejected() {
        val values=ReadingDefaults.defaults.mapValues {it.value.toString()}
        assertEquals(ReadingDefaults.defaults,ReadingDefaults.validate(values))
        for(value in listOf("NaN","Infinity","-1","1000",""))assertFails {ReadingDefaults.validate(values+("fontSize" to value))}
        assertEquals(20.0,ReadingDefaults.validate(values+("annotationLines" to "20")).getValue("annotationLines"))
    }
    @Test fun metadataOnlyLogsNeverContainTaskContentOrProviderErrors() {
        val dir=kotlin.io.path.createTempDirectory("settings-logs").toFile()
        try {
            FileLogger(dir,enabled=true,metadataOnly=true).log("CalDAV","private task title and secret-key")
            val text=java.io.File(dir,"alexandria.log").readText()
            assertFalse(text.contains("private task"));assertFalse(text.contains("secret-key"));assertTrue(text.contains("CalDAV"))
        } finally {dir.deleteRecursively()}
    }
}
