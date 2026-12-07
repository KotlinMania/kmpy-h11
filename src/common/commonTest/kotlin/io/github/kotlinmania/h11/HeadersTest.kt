// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_headers.py
package io.github.kotlinmania.h11

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeadersTest {
    @Test
    fun testNormalizeAndValidate() {
        assertTrue(normalizeAndValidate(listOf("foo" to "bar")).equals(listOf("foo".encodeToByteArray() to "bar".encodeToByteArray())))
        assertTrue(
            normalizeAndValidate(listOf("foo".encodeToByteArray() to "bar".encodeToByteArray()))
                .equals(listOf("foo".encodeToByteArray() to "bar".encodeToByteArray())),
        )

        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo ".encodeToByteArray() to "bar"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf(" foo".encodeToByteArray() to "bar"))
        }

        val excInfo1 =
            assertFailsWith<LocalProtocolError> {
                normalizeAndValidate(listOf("foo bar".encodeToByteArray() to "baz".encodeToByteArray()))
            }
        assertTrue("foo bar" in excInfo1.message.orEmpty())
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo\u0000bar".encodeToByteArray() to "baz".encodeToByteArray()))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(
                listOf(
                    byteArrayOf('f'.code.toByte(), 'o'.code.toByte(), 'o'.code.toByte(), 0xFF.toByte(), 'b'.code.toByte(), 'a'.code.toByte(), 'r'.code.toByte()) to
                        "baz".encodeToByteArray(),
                ),
            )
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo\u0001bar".encodeToByteArray() to "baz".encodeToByteArray()))
        }

        val excInfo2 =
            assertFailsWith<LocalProtocolError> {
                normalizeAndValidate(listOf("foo" to "bar\rbaz"))
            }
        assertTrue("bar\\rbaz" in excInfo2.message.orEmpty())
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo" to "bar\nbaz"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo" to "bar\u0000baz"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo" to "barbaz  "))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo" to "  barbaz"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo" to "barbaz\t"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("foo" to "\tbarbaz"))
        }

        assertTrue(
            normalizeAndValidate(listOf("Content-Length" to "1"))
                .equals(listOf("content-length".encodeToByteArray() to "1".encodeToByteArray())),
        )
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("Content-Length" to "asdf"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("Content-Length" to "1x"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("Content-Length" to "1", "Content-Length" to "2"))
        }
        assertTrue(
            normalizeAndValidate(listOf("Content-Length" to "0", "Content-Length" to "0"))
                .equals(listOf("content-length".encodeToByteArray() to "0".encodeToByteArray())),
        )
        assertTrue(
            normalizeAndValidate(listOf("Content-Length" to "0 , 0"))
                .equals(listOf("content-length".encodeToByteArray() to "0".encodeToByteArray())),
        )
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(
                listOf("Content-Length" to "1", "Content-Length" to "1", "Content-Length" to "2"),
            )
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("Content-Length" to "1 , 1,2"))
        }
        assertFailsWith<LocalProtocolError> {
            normalizeAndValidate(listOf("Content-Length" to "1".repeat(21)))
        }

        assertTrue(
            normalizeAndValidate(listOf("Transfer-Encoding" to "chunked"))
                .equals(listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
        )
        assertTrue(
            normalizeAndValidate(listOf("Transfer-Encoding" to "cHuNkEd"))
                .equals(listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
        )
        val excTe1 =
            assertFailsWith<LocalProtocolError> {
                normalizeAndValidate(listOf("Transfer-Encoding" to "gzip"))
            }
        assertEquals(501, excTe1.errorStatusHint)
        val excTe2 =
            assertFailsWith<LocalProtocolError> {
                normalizeAndValidate(listOf("Transfer-Encoding" to "chunked", "Transfer-Encoding" to "gzip"))
            }
        assertEquals(501, excTe2.errorStatusHint)
    }

    @Test
    fun testGetSetCommaHeader() {
        var headers =
            normalizeAndValidate(
                listOf(
                    "Connection" to "close",
                    "whatever" to "something",
                    "connectiON" to "fOo,, , BAR",
                ),
            )

        val commaValues = getCommaHeader(headers, "connection".encodeToByteArray())
        assertEquals(listOf("close", "foo", "bar"), commaValues.map { it.decodeToString() })

        headers =
            setCommaHeader(
                headers,
                "newthing".encodeToByteArray(),
                listOf("a".encodeToByteArray(), "b".encodeToByteArray()),
            )

        assertFailsWith<LocalProtocolError> {
            setCommaHeader(
                headers,
                "newthing".encodeToByteArray(),
                listOf("  a".encodeToByteArray(), "b".encodeToByteArray()),
            )
        }

        assertEquals(
            normalizeAndValidate(
                listOf(
                    "connection" to "close",
                    "whatever" to "something",
                    "connection" to "fOo,, , BAR",
                    "newthing" to "a",
                    "newthing" to "b",
                ),
            ),
            headers,
        )

        headers =
            setCommaHeader(
                headers,
                "whatever".encodeToByteArray(),
                listOf("different thing".encodeToByteArray()),
            )

        assertEquals(
            normalizeAndValidate(
                listOf(
                    "connection" to "close",
                    "connection" to "fOo,, , BAR",
                    "newthing" to "a",
                    "newthing" to "b",
                    "whatever" to "different thing",
                ),
            ),
            headers,
        )
        assertContentEquals("different thing".encodeToByteArray(), headers[4][1])
    }

    @Test
    fun testHas100Continue() {
        assertTrue(
            hasExpect100Continue(
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "example.com", "Expect" to "100-continue"),
                ),
            ),
        )
        assertFalse(
            hasExpect100Continue(
                Request(method = "GET", target = "/", headers = listOf("Host" to "example.com")),
            ),
        )
        assertTrue(
            hasExpect100Continue(
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "example.com", "Expect" to "100-Continue"),
                ),
            ),
        )
        assertFalse(
            hasExpect100Continue(
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "example.com", "Expect" to "100-continue"),
                    httpVersion = "1.0",
                ),
            ),
        )
    }
}
