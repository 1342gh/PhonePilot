package com.phonepilot.android.access

import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Converts a `uiautomator dump` XML hierarchy into the same ScreenSnapshot model the
 * AccessibilityService path uses. Kept free of Android framework calls so it can be unit-tested.
 */
internal object UiHierarchyParser {

    private val boundsRegex = Regex("""\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]""")

    fun parse(
        xml: String,
        isLocked: Boolean,
        timestamp: Long,
        generation: Long,
        maxNodes: Int = 250
    ): ScreenSnapshot? {
        val document = try {
            DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
                .newDocumentBuilder()
                .parse(InputSource(StringReader(xml)))
        } catch (_: Exception) {
            return null
        }

        val elements = document.getElementsByTagName("node")
        var packageName = ""
        val nodes = ArrayList<NodeInfo>()
        for (i in 0 until elements.length) {
            val el = elements.item(i) as? Element ?: continue
            if (packageName.isBlank()) packageName = el.getAttribute("package").orEmpty().trim()
            if (nodes.size >= maxNodes) break

            val bounds = boundsRegex.find(el.getAttribute("bounds").orEmpty())?.groupValues ?: continue
            val left = bounds[1].toIntOrNull() ?: continue
            val top = bounds[2].toIntOrNull() ?: continue
            val right = bounds[3].toIntOrNull() ?: continue
            val bottom = bounds[4].toIntOrNull() ?: continue
            if (right <= left || bottom <= top) continue

            val className = el.getAttribute("class").orEmpty().ifBlank { null }
            nodes += NodeInfo(
                ref = "n${nodes.size}",
                className = className,
                text = el.getAttribute("text").orEmpty().ifBlank { null },
                contentDescription = el.getAttribute("content-desc").orEmpty().ifBlank { null },
                viewId = el.getAttribute("resource-id").orEmpty().ifBlank { null },
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                isClickable = el.getAttribute("clickable") == "true",
                isLongClickable = el.getAttribute("long-clickable") == "true",
                isEditable = className?.contains("EditText", ignoreCase = true) == true ||
                    className?.contains("AutoCompleteTextView", ignoreCase = true) == true,
                isScrollable = el.getAttribute("scrollable") == "true",
                isChecked = el.getAttribute("checked") == "true",
                isEnabled = el.getAttribute("enabled") != "false",
                isFocused = el.getAttribute("focused") == "true",
                isPassword = el.getAttribute("password") == "true",
                inputType = 0
            )
        }
        return ScreenSnapshot(
            packageName = packageName,
            activityName = null,
            title = null,
            isLocked = isLocked,
            timestamp = timestamp,
            generation = generation,
            nodes = nodes
        )
    }
}
