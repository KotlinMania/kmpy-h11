// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_events.py
package io.github.kotlinmania.h11

import io.github.kotlinmania.kmpy.lang.PyByteArray
import io.github.kotlinmania.kmpy.lang.pyRepr
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class EventsTest {
    @Test
    fun testEvents() {
        assertFailsWith<LocalProtocolError> {
            Request(
                method = "GET",
                target = "/",
                headers = listOf("a" to "b"),
                httpVersion = "1.1",
            )
        }

        var req =
            Request(
                method = "GET",
                target = "/",
                headers = listOf("a" to "b"),
                httpVersion = "1.0",
            )
        assertContentEquals("GET".encodeToByteArray(), req.method)
        assertContentEquals("/".encodeToByteArray(), req.target)
        assertEquals(normalizeAndValidate(listOf("a" to "b")), req.headers)
        assertTrue(req.headers.equals(listOf("a".encodeToByteArray() to "b".encodeToByteArray())))
        assertContentEquals("1.0".encodeToByteArray(), req.httpVersion)

        req =
            Request(
                method = "GET",
                target = "/",
                headers = listOf("a" to "b", "hOSt" to "example.com"),
                httpVersion = "1.1",
            )
        assertEquals(
            normalizeAndValidate(listOf("a" to "b", "host" to "example.com")),
            req.headers,
        )

        assertFailsWith<LocalProtocolError> {
            Request(
                method = "GET",
                target = "/",
                headers = listOf("Host" to "a", "Host" to "a"),
                httpVersion = "1.1",
            )
        }
        assertFailsWith<LocalProtocolError> {
            Request(
                method = "GET",
                target = "/",
                headers = listOf("Host" to "a", "Host" to "a"),
                httpVersion = "1.0",
            )
        }

        for (badChar in listOf('\u0000', '\r', '\n', '\u000C', '\u000B')) {
            assertFailsWith<LocalProtocolError> {
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "a", "Foo" to "asd$badChar"),
                    httpVersion = "1.0",
                )
            }
        }

        Request(
            method = "GET",
            target = "/",
            headers = listOf("Host" to "a", "Foo" to "asd\u0001\u0002\u007F"),
            httpVersion = "1.0",
        )

        var target = PyByteArray("/".encodeToByteArray())
        for (badByte in listOf(0x00, 0x20, 0x7F, 0xEE)) {
            target = PyByteArray("/".encodeToByteArray())
            target.append(badByte)
            assertFailsWith<LocalProtocolError> {
                Request(
                    method = "GET",
                    target = target,
                    headers = listOf("Host" to "a"),
                    httpVersion = "1.1",
                )
            }
        }

        assertFailsWith<LocalProtocolError> {
            Request(
                method = "GET / HTTP/1.1",
                target = target,
                headers = listOf("Host" to "a"),
                httpVersion = "1.1",
            )
        }

        val ir = InformationalResponse(statusCode = 100, headers = listOf("Host" to "a"))
        assertEquals(100, ir.statusCode)
        assertEquals(normalizeAndValidate(listOf("host" to "a")), ir.headers)
        assertContentEquals("1.1".encodeToByteArray(), ir.httpVersion)

        assertFailsWith<LocalProtocolError> {
            InformationalResponse(statusCode = 200, headers = listOf("Host" to "a"))
        }

        val resp = Response(statusCode = 204, headers = emptyList<Any>(), httpVersion = "1.0")
        assertEquals(204, resp.statusCode)
        assertTrue(resp.headers.equals(emptyList<Any>()))
        assertContentEquals("1.0".encodeToByteArray(), resp.httpVersion)

        assertFailsWith<LocalProtocolError> {
            Response(statusCode = 100, headers = emptyList<Any>(), httpVersion = "1.0")
        }
        // Python's dynamic type checks Response(status_code="100") / InformationalResponse(status_code=b"100") are enforced statically by statusCode: Int in Kotlin.

        val d = Data(data = "asdf".encodeToByteArray())
        assertContentEquals("asdf".encodeToByteArray(), d.data)

        val eom = EndOfMessage()
        assertTrue(eom.headers.equals(emptyList<Any>()))

        val cc = ConnectionClosed()
        assertEquals("ConnectionClosed()", pyRepr(cc))
    }

    @Test
    fun testIntenumStatusCode() {
        val r = Response(statusCode = 200, headers = emptyList<Any>(), httpVersion = "1.0")
        assertEquals(200, r.statusCode)
        assertEquals(Int::class, r.statusCode::class)
    }

    @Test
    fun testHeaderCasing() {
        val r =
            Request(
                method = "GET",
                target = "/",
                headers = listOf("Host" to "example.org", "Connection" to "keep-alive"),
                httpVersion = "1.1",
            )
        assertEquals(2, r.headers.len())
        assertEquals(2, r.headers[0].size)
        assertContentEquals("host".encodeToByteArray(), r.headers[0][0])
        assertContentEquals("example.org".encodeToByteArray(), r.headers[0][1])
        assertEquals(
            normalizeAndValidate(listOf("host" to "example.org", "connection" to "keep-alive")),
            r.headers,
        )
        val raw = r.headers.rawItems()
        assertEquals(2, raw.size)
        assertContentEquals("Host".encodeToByteArray(), raw[0][0])
        assertContentEquals("example.org".encodeToByteArray(), raw[0][1])
        assertContentEquals("Connection".encodeToByteArray(), raw[1][0])
        assertContentEquals("keep-alive".encodeToByteArray(), raw[1][1])
    }
}
