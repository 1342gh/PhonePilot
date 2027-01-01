package com.phonepilot.android

import com.phonepilot.android.access.UiHierarchyParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UiHierarchyParserTest {

    private val xml = """
        <?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
        <hierarchy rotation="0">
          <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.example.app" content-desc="" clickable="false" enabled="true" focused="false" scrollable="false" long-clickable="false" password="false" bounds="[0,0][1080,2400]">
            <node index="0" text="搜索" resource-id="com.example.app:id/search" class="android.widget.EditText" package="com.example.app" content-desc="" clickable="true" enabled="true" focused="true" scrollable="false" long-clickable="true" password="false" bounds="[50,100][900,180]" />
            <node index="1" text="" resource-id="" class="android.widget.Button" package="com.example.app" content-desc="提交" clickable="true" enabled="true" focused="false" scrollable="false" long-clickable="false" password="false" bounds="[950,100][1050,180]" />
            <node index="2" text="123456" resource-id="com.example.app:id/pin" class="android.widget.EditText" package="com.example.app" content-desc="" clickable="true" enabled="true" focused="false" scrollable="false" long-clickable="false" password="true" bounds="[50,300][900,380]" />
            <node index="3" text="隐藏" resource-id="" class="android.widget.TextView" package="com.example.app" bounds="[0,0][0,0]" />
          </node>
        </hierarchy>
    """.trimIndent()

    @Test
    fun parsesAccessibilityEquivalentNodes() {
        val snapshot = UiHierarchyParser.parse(xml, isLocked = false, timestamp = 123L, generation = 7L)
        assertNotNull(snapshot)
        snapshot!!
        assertEquals("com.example.app", snapshot.packageName)
        assertEquals(7L, snapshot.generation)
        assertEquals(123L, snapshot.timestamp)
        assertFalse(snapshot.isLocked)
        // Zero-sized nodes are skipped; the other four are preserved in document order.
        assertEquals(4, snapshot.nodes.size)
        assertEquals("n0", snapshot.nodes[0].ref)
        assertEquals("n1", snapshot.nodes[1].ref)

        val search = snapshot.nodes[1]
        assertEquals("搜索", search.text)
        assertEquals("com.example.app:id/search", search.viewId)
        assertTrue(search.isClickable)
        assertTrue(search.isLongClickable)
        assertTrue(search.isEditable)
        assertTrue(search.isFocused)
        assertFalse(search.isPassword)
        assertEquals(50, search.left)
        assertEquals(180, search.bottom)
        assertEquals(475f, search.centerX, 0.01f)
        assertEquals(140f, search.centerY, 0.01f)

        val submit = snapshot.nodes[2]
        assertEquals("提交", submit.contentDescription)
        assertEquals("提交", submit.label)
        assertFalse(submit.isEditable)

        val pin = snapshot.nodes[3]
        assertTrue(pin.isPassword)
        assertTrue(pin.isEditable)
    }

    @Test
    fun malformedXmlReturnsNull() {
        assertNull(UiHierarchyParser.parse("<hierarchy><node", false, 0L, 0L))
    }

    @Test
    fun maxNodesIsHonored() {
        val snapshot = UiHierarchyParser.parse(xml, false, 0L, 0L, maxNodes = 2)
        assertNotNull(snapshot)
        assertEquals(2, snapshot!!.nodes.size)
        assertEquals(listOf("n0", "n1"), snapshot.nodes.map { it.ref })
    }
}
