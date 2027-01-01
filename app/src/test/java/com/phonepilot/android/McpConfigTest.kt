package com.phonepilot.android

import com.phonepilot.android.mcp.McpServerConfig
import com.phonepilot.android.mcp.decodeMcpServers
import com.phonepilot.android.mcp.encodeMcpServers
import com.phonepilot.android.mcp.sanitizeMcpToolName
import org.junit.Assert.assertEquals
import org.junit.Test

class McpConfigTest {

    @Test
    fun sanitizesRemoteToolNamesForFunctionCalling() {
        assertEquals("weather_get_forecast", sanitizeMcpToolName("weather.get/forecast"))
        assertEquals("___", sanitizeMcpToolName("工具?"))
    }

    @Test
    fun configListRoundTripsThroughDataStoreJson() {
        val servers = listOf(
            McpServerConfig("id-1", "home-pc", "https://example.test/mcp"),
            McpServerConfig("id-2", "disabled", "http://127.0.0.1:8765/mcp", enabled = false)
        )
        val decoded = decodeMcpServers(encodeMcpServers(servers))
        assertEquals(servers.map { it.id to it.url }, decoded.map { it.id to it.url })
        assertEquals(false, decoded[1].enabled)
    }
}
