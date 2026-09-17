package com.aragonite.alexandria.app.notes

import org.junit.Test
import kotlin.test.*

class WriterInteractionPolicyTest {
    @Test fun fingerCanManipulateOnlyAnExistingBoxWithoutPenOrMultipleContacts() {
        assertTrue(WriterInteractionPolicy.canStartFingerBox(1,false,false,true))
        assertFalse(WriterInteractionPolicy.canStartFingerBox(1,false,false,false))
        assertFalse(WriterInteractionPolicy.canStartFingerBox(2,false,false,true))
        assertFalse(WriterInteractionPolicy.canStartFingerBox(1,true,false,true))
        assertFalse(WriterInteractionPolicy.canStartFingerBox(1,false,true,true))
    }
}
