// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_receivebuffer.py
package io.github.kotlinmania.h11

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReceiveBufferTest {
    @Test
    fun testReceivebuffer() {
        val b = ReceiveBuffer()
        assertFalse(b.bool())
        assertEquals(0, b.len())
        assertContentEquals(ByteArray(0), b.bytes())

        b.iadd("123".encodeToByteArray())
        assertTrue(b.bool())
        assertEquals(3, b.len())
        assertContentEquals("123".encodeToByteArray(), b.bytes())
        assertContentEquals("123".encodeToByteArray(), b.bytes())

        assertContentEquals("12".encodeToByteArray(), b.maybeExtractAtMost(2)?.toByteArray())
        assertTrue(b.bool())
        assertEquals(1, b.len())
        assertContentEquals("3".encodeToByteArray(), b.bytes())
        assertContentEquals("3".encodeToByteArray(), b.bytes())

        assertContentEquals("3".encodeToByteArray(), b.maybeExtractAtMost(10)?.toByteArray())
        assertContentEquals(ByteArray(0), b.bytes())

        assertNull(b.maybeExtractAtMost(10))
        assertFalse(b.bool())

        b.iadd("123\n456\r\n789\r\n".encodeToByteArray())

        assertContentEquals("123\n456\r\n".encodeToByteArray(), b.maybeExtractNextLine()?.toByteArray())
        assertContentEquals("789\r\n".encodeToByteArray(), b.bytes())

        assertContentEquals("789\r\n".encodeToByteArray(), b.maybeExtractNextLine()?.toByteArray())
        assertContentEquals(ByteArray(0), b.bytes())

        b.iadd("12\r".encodeToByteArray())
        assertNull(b.maybeExtractNextLine())
        assertContentEquals("12\r".encodeToByteArray(), b.bytes())

        b.iadd("345\n\r".encodeToByteArray())
        assertNull(b.maybeExtractNextLine())
        assertContentEquals("12\r345\n\r".encodeToByteArray(), b.bytes())

        b.iadd("\n6789aaa123\r\n".encodeToByteArray())
        assertContentEquals("12\r345\n\r\n".encodeToByteArray(), b.maybeExtractNextLine()?.toByteArray())
        assertContentEquals("6789aaa123\r\n".encodeToByteArray(), b.maybeExtractNextLine()?.toByteArray())
        assertNull(b.maybeExtractNextLine())
        assertContentEquals(ByteArray(0), b.bytes())

        b.iadd("123\r\na: b\r\nfoo:bar\r\n\r\ntrailing".encodeToByteArray())
        val lines = assertNotNull(b.maybeExtractLines())
        assertEquals(listOf("123", "a: b", "foo:bar"), lines.map { it.toByteArray().decodeToString() })
        assertContentEquals("trailing".encodeToByteArray(), b.bytes())

        assertNull(b.maybeExtractLines())

        b.iadd("\r\n\r".encodeToByteArray())
        assertNull(b.maybeExtractLines())

        assertContentEquals("trailing\r\n\r".encodeToByteArray(), b.maybeExtractAtMost(100)?.toByteArray())
        assertFalse(b.bool())

        b.iadd("\r\ntrailing".encodeToByteArray())
        assertEquals(emptyList(), b.maybeExtractLines()?.map { it.toByteArray().decodeToString() })
        assertContentEquals("trailing".encodeToByteArray(), b.bytes())
    }

    @Test
    fun testReceivebufferForInvalidDelimiter() {
        val cases =
            listOf(
                listOf(
                    "HTTP/1.1 200 OK\r\n".encodeToByteArray(),
                    "Content-type: text/plain\r\n".encodeToByteArray(),
                    "Connection: close\r\n".encodeToByteArray(),
                    "\r\n".encodeToByteArray(),
                    "Some body".encodeToByteArray(),
                ),
                listOf(
                    "HTTP/1.1 200 OK\n".encodeToByteArray(),
                    "Content-type: text/plain\n".encodeToByteArray(),
                    "Connection: close\n".encodeToByteArray(),
                    "\n".encodeToByteArray(),
                    "Some body".encodeToByteArray(),
                ),
                listOf(
                    "HTTP/1.1 200 OK\n".encodeToByteArray(),
                    "Content-type: text/plain\r\n".encodeToByteArray(),
                    "Connection: close\n".encodeToByteArray(),
                    "\n".encodeToByteArray(),
                    "Some body".encodeToByteArray(),
                ),
            )
        for (data in cases) {
            val b = ReceiveBuffer()
            for (line in data) {
                b.iadd(line)
            }
            val lines = assertNotNull(b.maybeExtractLines())
            assertEquals(
                listOf("HTTP/1.1 200 OK", "Content-type: text/plain", "Connection: close"),
                lines.map { it.toByteArray().decodeToString() },
            )
            assertContentEquals("Some body".encodeToByteArray(), b.bytes())
        }
    }
}
