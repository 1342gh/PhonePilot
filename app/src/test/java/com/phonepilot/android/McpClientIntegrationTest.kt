package com.phonepilot.android

import com.phonepilot.android.data.AppSettings
import com.phonepilot.android.mcp.McpServerConfig
import com.phonepilot.android.mcp.McpSession
import com.phonepilot.android.mcp.McpToolLoader
import com.phonepilot.android.mcp.encodeMcpServers
import com.phonepilot.android.util.Json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.BufferedInputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.TimeUnit

/**
 * Tiny loopback Streamable HTTP MCP server (plain ServerSocket so it also runs in an Android
 * JVM unit test). Exercises initialize → tools/list (JSON) → notifications/initialized →
 * tools/call (SSE response).
 */
class McpClientIntegrationTest {
    private lateinit var server: LoopbackMcpServer
    private lateinit var client: OkHttpClient

    @Before
    fun setUp() {
        server = LoopbackMcpServer()
        client = OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun tearDown() {
        server.close()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }

    private fun config() = McpServerConfig(
        id = "test",
        name = "mock",
        url = "http://127.0.0.1:${server.port}/mcp"
    )

    @Test
    fun discoversToolsAndCallsOneOverSse() = runBlocking {
        val session = McpSession(config(), client)
        val descriptors = session.discover()
        assertEquals(listOf("echo", "add_numbers"), descriptors.map { it.name })
        assertEquals("Echo text back.", descriptors[0].description)
        assertEquals("object", (descriptors[0].inputSchema["type"] as JsonPrimitive).content)

        val result = session.callTool("echo", buildJsonObject { put("text", "hello-mcp") })
        assertTrue(result.ok)
        assertEquals("MCP_ECHO:hello-mcp", result.message)
        assertTrue(server.sawSseRequest)
        assertTrue(server.sawSessionOnList)
        assertTrue(server.methods.contains("notifications/initialized"))
    }

    @Test
    fun loaderExposesSanitizedProxyTools() = runBlocking {
        val settings = AppSettings(mcpServersJson = encodeMcpServers(listOf(config())))
        val tools = McpToolLoader(client).load(settings)
        assertEquals(listOf("mcp0_0_echo", "mcp0_1_add_numbers"), tools.map { it.name })
        assertEquals(com.phonepilot.android.tools.RiskLevel.HIGH, tools[0].assess(buildJsonObject { }).level)
        assertFalse(tools[0].description.isBlank())
    }
}

private class LoopbackMcpServer : Closeable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val thread = Thread({ loop() }, "mock-mcp-server").apply {
        isDaemon = true
        start()
    }
    val methods: MutableList<String> = Collections.synchronizedList(mutableListOf())
    @Volatile var sawSessionOnList = false
    @Volatile var sawSseRequest = false
    val port: Int get() = socket.localPort

    private fun loop() {
        while (!socket.isClosed) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                break
            }
            try {
                client.use { handle(it) }
            } catch (_: IOException) {
                // Test-time best effort: a dropped connection should show up as a client failure.
            }
        }
    }

    private fun handle(client: java.net.Socket) {
        val input = BufferedInputStream(client.getInputStream())
        val requestLine = readHttpLine(input)
        if (!requestLine.startsWith("POST ")) return
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readHttpLine(input)
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(body, offset, length - offset)
            if (read < 0) break
            offset += read
        }
        val req = Json.instance.parseToJsonElement(body.decodeToString()) as JsonObject
        val method = (req["method"] as? JsonPrimitive)?.content.orEmpty()
        methods += method
        if (method == "notifications/initialized") {
            writeResponse(client, 202, "Accepted", emptyMap(), ByteArray(0))
            return
        }
        if (method == "tools/list" && headers["mcp-session-id"] == "test-session") {
            sawSessionOnList = true
        }
        val id = req["id"]
        val result: JsonObject = when (method) {
            "initialize" -> buildJsonObject {
                put("protocolVersion", "2025-06-18")
                put("capabilities", buildJsonObject { })
                put("serverInfo", buildJsonObject { put("name", "mock"); put("version", "1") })
            }
            "tools/list" -> buildJsonObject {
                put("tools", buildJsonArray {
                    add(buildJsonObject {
                        put("name", "echo")
                        put("description", "Echo text back.")
                        put("inputSchema", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("text", buildJsonObject { put("type", "string") })
                            })
                            put("required", buildJsonArray { add(JsonPrimitive("text")) })
                        })
                    })
                    add(buildJsonObject {
                        put("name", "add_numbers")
                        put("description", "Add two integers.")
                        put("inputSchema", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("a", buildJsonObject { put("type", "integer") })
                                put("b", buildJsonObject { put("type", "integer") })
                            })
                        })
                    })
                })
            }
            "tools/call" -> {
                val params = req["params"] as JsonObject
                val name = (params["name"] as JsonPrimitive).content
                val arguments = params["arguments"] as JsonObject
                val text = when (name) {
                    "echo" -> "MCP_ECHO:" + (arguments["text"] as JsonPrimitive).content
                    "add_numbers" -> (
                        (arguments["a"] as JsonPrimitive).content.toInt() +
                            (arguments["b"] as JsonPrimitive).content.toInt()
                        ).toString()
                    else -> "unknown"
                }
                buildJsonObject {
                    put("content", buildJsonArray {
                        add(buildJsonObject {
                            put("type", "text")
                            put("text", text)
                        })
                    })
                    put("isError", false)
                }
            }
            else -> buildJsonObject { }
        }
        if (id == null) {
            writeResponse(client, 202, "Accepted", emptyMap(), ByteArray(0))
            return
        }
        val response = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString()
        val extra = mutableMapOf<String, String>()
        if (method == "initialize") extra["Mcp-Session-Id"] = "test-session"
        if (method == "tools/call") {
            sawSseRequest = true
            extra["Content-Type"] = "text/event-stream"
            val bytes = "event: message\ndata: $response\n\n".toByteArray()
            writeResponse(client, 200, "OK", extra, bytes)
        } else {
            extra["Content-Type"] = "application/json"
            writeResponse(client, 200, "OK", extra, response.toByteArray())
        }
    }

    private fun readHttpLine(input: BufferedInputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            val byte = input.read()
            if (byte < 0) break
            if (byte == '\n'.code) break
            if (byte != '\r'.code) out.write(byte)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun writeResponse(
        client: java.net.Socket,
        status: Int,
        reason: String,
        headers: Map<String, String>,
        body: ByteArray
    ) {
        val out = ByteArrayOutputStream()
        out.write("HTTP/1.1 $status $reason\r\n".toByteArray())
        headers.forEach { (key, value) -> out.write("$key: $value\r\n".toByteArray()) }
        out.write("Content-Length: ${body.size}\r\n".toByteArray())
        out.write("Connection: close\r\n\r\n".toByteArray())
        out.write(body)
        client.getOutputStream().use { it.write(out.toByteArray()) }
    }

    override fun close() {
        runCatching { socket.close() }
        runCatching { thread.join(1000) }
    }
}
