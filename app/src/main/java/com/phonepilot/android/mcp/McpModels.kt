package com.phonepilot.android.mcp

import com.phonepilot.android.util.Json
import com.phonepilot.android.util.KeystoreCrypto
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A user-configured remote MCP server. Tokens are stored encrypted by Android Keystore. */
@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val tokenEncrypted: String = ""
) {
    val authToken: String
        get() = if (tokenEncrypted.isBlank()) "" else KeystoreCrypto.decrypt(tokenEncrypted)
}

private val serverListSerializer = ListSerializer(McpServerConfig.serializer())

fun decodeMcpServers(json: String): List<McpServerConfig> =
    runCatching { Json.instance.decodeFromString(serverListSerializer, json) }.getOrDefault(emptyList())

fun encodeMcpServers(servers: List<McpServerConfig>): String =
    Json.instance.encodeToString(serverListSerializer, servers)
