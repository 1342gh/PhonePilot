package com.phonepilot.android

import com.phonepilot.android.tools.FinishTool
import com.phonepilot.android.tools.ObserveScreenTool
import com.phonepilot.android.tools.ToolRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ToolRegistryTest {

    private val registry = ToolRegistry(listOf(ObserveScreenTool(), FinishTool()))

    @Test
    fun looksUpToolsByName() {
        assertNotNull(registry.get("observe_screen"))
        assertNotNull(registry.get("finish"))
        assertNull(registry.get("unknown"))
    }

    @Test
    fun definitionsCarryNameDescriptionSchema() {
        val defs = registry.definitions()
        assertEquals(2, defs.size)
        val observe = defs.first { it.function.name == "observe_screen" }
        assertEquals("observe_screen", observe.function.name)
        assertEquals("object", observe.function.parameters["type"]?.toString()?.trim('"'))
    }
}
