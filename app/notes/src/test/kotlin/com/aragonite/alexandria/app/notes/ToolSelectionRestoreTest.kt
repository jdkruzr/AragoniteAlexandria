package com.aragonite.alexandria.app.notes

import com.aragonite.alexandria.core.ink.PenVariant
import com.aragonite.alexandria.core.ink.Tool
import org.junit.Assert.*
import org.junit.Test

class ToolSelectionRestoreTest {
    @Test fun restoresPenWithoutSelectingOrWritingAndUsesItsRememberedWidth() {
        var callbacks = 0
        val logic = ToolSelectionLogic(onToolSelected = { callbacks++ })
        logic.selectTool(Tool.Lasso)
        logic.loadPenWidthValues(mapOf(PenVariant.PENCIL_8B to 63))
        assertEquals(PenVariant.PENCIL_8B, logic.restorePenVariant("PENCIL_8B"))
        assertEquals(63, logic.activePenWidthValue())
        assertEquals(Tool.Lasso, logic.getActiveTool())
        assertEquals(1, callbacks)
        assertEquals(PenVariant.FOUNTAIN, logic.restorePenVariant("FUTURE_PEN"))
        assertEquals(1, callbacks)
    }
}
