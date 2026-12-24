package com.enderstorage.overseer.fleet

import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals

class RconPoolTest {
    private fun packet(id: Int, type: Int, body: String) = ByteBuffer.allocate(body.length + 14).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(body.length + 10).putInt(id).putInt(type).put(body.toByteArray()).putShort(0).array()

    /** Like Minecraft: a second packet that arrives before the first is answered drops the connection. */
    private fun minecraftLikeServer(reply: List<String>) = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).also { server ->
        thread(isDaemon = true) {
            server.accept().use { socket ->
                val input = DataInputStream(socket.getInputStream())
                while (true) {
                    val length = Integer.reverseBytes(input.readInt())
                    val frame = ByteBuffer.wrap(input.readNBytes(length)).order(ByteOrder.LITTLE_ENDIAN)
                    val id = frame.int; val type = frame.int
                    Thread.sleep(100)
                    if (input.available() > 0) return@thread
                    val command = String(frame.array(), 8, length - 10)
                    when {
                        type == 3 -> socket.getOutputStream().write(packet(id, 2, ""))
                        command.isEmpty() -> socket.getOutputStream().write(packet(id, 0, "Unknown command"))
                        else -> reply.forEach { socket.getOutputStream().write(packet(id, 0, it)) }
                    }
                }
            }
        }
    }

    @Test
    fun `reads multi-packet output without pipelining, and reuses the connection`() {
        minecraftLikeServer(listOf("first ", "second")).use { server ->
            val pool = RconPool()
            repeat(2) { assertEquals("first second", pool.execute("srv", "127.0.0.1", server.localPort, "pw", "list") {}) }
            pool.close()
        }
    }
}
