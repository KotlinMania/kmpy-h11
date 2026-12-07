// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_connection.py
// Note: test_against_stdlib_http.py is omitted because it exercises CPython stdlib socket, socketserver, threading, http.server, and urllib.
package io.github.kotlinmania.h11

import io.github.kotlinmania.kmpy.lang.PyRuntimeError
import io.github.kotlinmania.kmpy.lang.pyBytesJoin
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun assertTrailingData(expectedBytes: ByteArray, expectedClosed: Boolean, actual: List<Any?>) {
    assertEquals(2, actual.size)
    assertContentEquals(expectedBytes, actual[0] as ByteArray)
    assertEquals(expectedClosed, actual[1] as Boolean)
}

class ConnectionTest {
    @Test
    fun testKeepAlive() {
        assertTrue(keepAlive(Request(method = "GET", target = "/", headers = listOf("Host" to "Example.com"))))
        assertFalse(
            keepAlive(
                Request(method = "GET", target = "/", headers = listOf("Host" to "Example.com", "Connection" to "close")),
            ),
        )
        assertFalse(
            keepAlive(
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "Example.com", "Connection" to "a, b, cLOse, foo"),
                ),
            ),
        )
        assertFalse(Request(method = "GET", target = "/", headers = emptyList<Any>(), httpVersion = "1.0").let(::keepAlive))

        assertTrue(keepAlive(Response(statusCode = 200, headers = emptyList<Any>())))
        assertFalse(keepAlive(Response(statusCode = 200, headers = listOf("Connection" to "close"))))
        assertFalse(keepAlive(Response(statusCode = 200, headers = listOf("Connection" to "a, b, cLOse, foo"))))
        assertFalse(keepAlive(Response(statusCode = 200, headers = emptyList<Any>(), httpVersion = "1.0")))
    }

    @Test
    fun testBodyFraming() {
        fun makeHeaders(cl: Int?, te: Boolean): List<Pair<String, String>> {
            val h = mutableListOf<Pair<String, String>>()
            if (cl != null) {
                h += "Content-Length" to cl.toString()
            }
            if (te) {
                h += "Transfer-Encoding" to "chunked"
            }
            return h
        }

        fun resp(statusCode: Int = 200, cl: Int? = null, te: Boolean = false): Response =
            Response(statusCode = statusCode, headers = makeHeaders(cl, te))

        fun req(cl: Int? = null, te: Boolean = false): Request =
            Request(method = "GET", target = "/", headers = makeHeaders(cl, te) + ("Host" to "example.com"))

        for ((cl, te) in listOf(null to false, 100 to false, null to true, 100 to true)) {
            for ((meth, r) in listOf(
                "HEAD".encodeToByteArray() to resp(cl = cl, te = te),
                "GET".encodeToByteArray() to resp(statusCode = 204, cl = cl, te = te),
                "GET".encodeToByteArray() to resp(statusCode = 304, cl = cl, te = te),
            )) {
                assertEquals(listOf<Any?>("content-length", listOf(0)), bodyFraming(meth, r))
            }
        }

        for ((cl, te) in listOf(null to true, 100 to true)) {
            // Python _body_framing(None, req(...)) ignores request_method for Request events; ByteArray(0) matches statically typed requestMethod: ByteArray.
            assertEquals(listOf<Any?>("chunked", emptyList<Any?>()), bodyFraming(ByteArray(0), req(cl = cl, te = te)))
            assertEquals(listOf<Any?>("chunked", emptyList<Any?>()), bodyFraming("GET".encodeToByteArray(), resp(cl = cl, te = te)))
        }

        assertEquals(listOf<Any?>("content-length", listOf(100)), bodyFraming(ByteArray(0), req(cl = 100)))
        assertEquals(listOf<Any?>("content-length", listOf(100)), bodyFraming("GET".encodeToByteArray(), resp(cl = 100)))

        assertEquals(listOf<Any?>("content-length", listOf(0)), bodyFraming(ByteArray(0), req()))
        assertEquals(listOf<Any?>("http/1.0", emptyList<Any?>()), bodyFraming("GET".encodeToByteArray(), resp()))
    }

    @Test
    fun testConnectionBasicsAndContentLength() {
        assertFailsWith<IllegalArgumentException> {
            Connection("CLIENT")
        }

        val p = ConnectionPair()
        assertEquals(CLIENT, p.conn.getValue(CLIENT).ourRole)
        assertEquals(SERVER, p.conn.getValue(CLIENT).theirRole)
        assertEquals(SERVER, p.conn.getValue(SERVER).ourRole)
        assertEquals(CLIENT, p.conn.getValue(SERVER).theirRole)

        var data =
            p.send(
                CLIENT,
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "example.com", "Content-Length" to "10"),
                ),
            )
        assertContentEquals(
            "GET / HTTP/1.1\r\nHost: example.com\r\nContent-Length: 10\r\n\r\n".encodeToByteArray(),
            data,
        )

        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse), conn.states)
        }
        assertEquals(SendBody, p.conn.getValue(CLIENT).ourState)
        assertEquals(SendResponse, p.conn.getValue(CLIENT).theirState)
        assertEquals(SendResponse, p.conn.getValue(SERVER).ourState)
        assertEquals(SendBody, p.conn.getValue(SERVER).theirState)

        assertNull(p.conn.getValue(CLIENT).theirHttpVersion)
        assertContentEquals("1.1".encodeToByteArray(), p.conn.getValue(SERVER).theirHttpVersion)

        data = p.send(SERVER, InformationalResponse(statusCode = 100, headers = emptyList<Any>()))
        assertContentEquals("HTTP/1.1 100 \r\n\r\n".encodeToByteArray(), data)

        data = p.send(SERVER, Response(statusCode = 200, headers = listOf("Content-Length" to "11")))
        assertContentEquals("HTTP/1.1 200 \r\nContent-Length: 11\r\n\r\n".encodeToByteArray(), data)

        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendBody), conn.states)
        }
        assertContentEquals("1.1".encodeToByteArray(), p.conn.getValue(CLIENT).theirHttpVersion)
        assertContentEquals("1.1".encodeToByteArray(), p.conn.getValue(SERVER).theirHttpVersion)

        data = p.send(CLIENT, Data(data = "12345".encodeToByteArray()))
        assertContentEquals("12345".encodeToByteArray(), data)
        data =
            p.send(
                CLIENT,
                Data(data = "67890".encodeToByteArray()),
                expect = listOf(Data(data = "67890".encodeToByteArray()), EndOfMessage()),
            )
        assertContentEquals("67890".encodeToByteArray(), data)
        data = p.send(CLIENT, EndOfMessage(), expect = emptyList())
        assertContentEquals(ByteArray(0), data)

        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to DONE, SERVER to SendBody), conn.states)
        }

        data = p.send(SERVER, Data(data = "1234567890".encodeToByteArray()))
        assertContentEquals("1234567890".encodeToByteArray(), data)
        data =
            p.send(
                SERVER,
                Data(data = "1".encodeToByteArray()),
                expect = listOf(Data(data = "1".encodeToByteArray()), EndOfMessage()),
            )
        assertContentEquals("1".encodeToByteArray(), data)
        data = p.send(SERVER, EndOfMessage(), expect = emptyList())
        assertContentEquals(ByteArray(0), data)

        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to DONE, SERVER to DONE), conn.states)
        }
    }

    @Test
    fun testChunked() {
        val p = ConnectionPair()
        p.send(
            CLIENT,
            Request(
                method = "GET",
                target = "/",
                headers = listOf("Host" to "example.com", "Transfer-Encoding" to "chunked"),
            ),
        )
        var data =
            p.send(
                CLIENT,
                Data(data = "1234567890".encodeToByteArray(), chunkStart = true, chunkEnd = true),
            )
        assertContentEquals("a\r\n1234567890\r\n".encodeToByteArray(), data)
        data =
            p.send(
                CLIENT,
                Data(data = "abcde".encodeToByteArray(), chunkStart = true, chunkEnd = true),
            )
        assertContentEquals("5\r\nabcde\r\n".encodeToByteArray(), data)
        data = p.send(CLIENT, Data(data = ByteArray(0)), expect = emptyList())
        assertContentEquals(ByteArray(0), data)
        data = p.send(CLIENT, EndOfMessage(headers = listOf("hello" to "there")))
        assertContentEquals("0\r\nhello: there\r\n\r\n".encodeToByteArray(), data)

        p.send(SERVER, Response(statusCode = 200, headers = listOf("Transfer-Encoding" to "chunked")))
        p.send(SERVER, Data(data = "54321".encodeToByteArray(), chunkStart = true, chunkEnd = true))
        p.send(SERVER, Data(data = "12345".encodeToByteArray(), chunkStart = true, chunkEnd = true))
        p.send(SERVER, EndOfMessage())

        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to DONE, SERVER to DONE), conn.states)
        }
    }

    @Test
    fun testChunkBoundaries() {
        val conn = Connection(ourRole = SERVER)
        val request = ("POST / HTTP/1.1\r\nHost: example.com\r\nTransfer-Encoding: chunked\r\n\r\n").encodeToByteArray()
        conn.receiveData(request)
        assertEquals(
            Request(
                method = "POST",
                target = "/",
                headers = listOf("Host" to "example.com", "Transfer-Encoding" to "chunked"),
            ),
            conn.nextEvent(),
        )
        assertEquals(NeedData, conn.nextEvent())

        conn.receiveData("5\r\nhello\r\n".encodeToByteArray())
        assertEquals(Data(data = "hello".encodeToByteArray(), chunkStart = true, chunkEnd = true), conn.nextEvent())

        conn.receiveData("5\r\nhel".encodeToByteArray())
        assertEquals(Data(data = "hel".encodeToByteArray(), chunkStart = true, chunkEnd = false), conn.nextEvent())

        conn.receiveData("l".encodeToByteArray())
        assertEquals(Data(data = "l".encodeToByteArray(), chunkStart = false, chunkEnd = false), conn.nextEvent())

        conn.receiveData("o\r\n".encodeToByteArray())
        assertEquals(Data(data = "o".encodeToByteArray(), chunkStart = false, chunkEnd = true), conn.nextEvent())

        conn.receiveData("5\r\nhello".encodeToByteArray())
        assertEquals(Data(data = "hello".encodeToByteArray(), chunkStart = true, chunkEnd = true), conn.nextEvent())

        conn.receiveData("\r\n".encodeToByteArray())
        assertEquals(NeedData, conn.nextEvent())

        conn.receiveData("0\r\n\r\n".encodeToByteArray())
        assertEquals(EndOfMessage(), conn.nextEvent())
    }

    @Test
    fun testClientTalkingToHttp10Server() {
        val c = Connection(CLIENT)
        c.send(Request(method = "GET", target = "/", headers = listOf("Host" to "example.com")))
        c.send(EndOfMessage())
        assertEquals(DONE, c.ourState)
        assertEquals(
            listOf<Event>(Response(statusCode = 200, headers = emptyList<Any>(), httpVersion = "1.0", reason = "OK".encodeToByteArray())),
            receiveAndGet(c, "HTTP/1.0 200 OK\r\n\r\n".encodeToByteArray()),
        )
        assertEquals(MustClose, c.ourState)
        assertEquals(listOf<Event>(Data(data = "12345".encodeToByteArray())), receiveAndGet(c, "12345".encodeToByteArray()))
        assertEquals(listOf<Event>(Data(data = "67890".encodeToByteArray())), receiveAndGet(c, "67890".encodeToByteArray()))
        assertEquals(listOf(EndOfMessage(), ConnectionClosed()), receiveAndGet(c, ByteArray(0)))
        assertEquals(CLOSED, c.theirState)
    }

    @Test
    fun testServerTalkingToHttp10Client() {
        var c = Connection(SERVER)
        assertEquals(
            listOf(
                Request(method = "GET", target = "/", headers = emptyList<Any>(), httpVersion = "1.0"),
                EndOfMessage(),
            ),
            receiveAndGet(c, "GET / HTTP/1.0\r\n\r\n".encodeToByteArray()),
        )
        assertEquals(MustClose, c.theirState)
        assertContentEquals(
            "HTTP/1.1 200 \r\nConnection: close\r\n\r\n".encodeToByteArray(),
            c.send(Response(statusCode = 200, headers = emptyList<Any>())),
        )
        assertContentEquals("12345".encodeToByteArray(), c.send(Data(data = "12345".encodeToByteArray())))
        assertContentEquals(ByteArray(0), c.send(EndOfMessage()))
        assertEquals(MustClose, c.ourState)

        c = Connection(SERVER)
        assertEquals(
            listOf<Event>(
                Request(method = "POST", target = "/", headers = listOf("Content-Length" to "10"), httpVersion = "1.0"),
                Data(data = "1".encodeToByteArray()),
            ),
            receiveAndGet(c, "POST / HTTP/1.0\r\nContent-Length: 10\r\n\r\n1".encodeToByteArray()),
        )
        assertEquals(
            listOf(Data(data = "234567890".encodeToByteArray()), EndOfMessage()),
            receiveAndGet(c, "234567890".encodeToByteArray()),
        )
        assertEquals(MustClose, c.theirState)
        assertEquals(listOf<Event>(ConnectionClosed()), receiveAndGet(c, ByteArray(0)))
    }

    @Test
    fun testAutomaticTransferEncodingInResponse() {
        for (userHeaders in listOf(
            listOf("Transfer-Encoding" to "chunked"),
            emptyList(),
            listOf("Transfer-Encoding" to "chunked", "Content-Length" to "100"),
        )) {
            val p = ConnectionPair()
            p.send(
                CLIENT,
                listOf(
                    Request(method = "GET", target = "/", headers = listOf("Host" to "example.com")),
                    EndOfMessage(),
                ),
            )
            p.send(
                SERVER,
                Response(statusCode = 200, headers = userHeaders),
                expect = Response(statusCode = 200, headers = listOf("Transfer-Encoding" to "chunked")),
            )

            val c = Connection(SERVER)
            receiveAndGet(c, "GET / HTTP/1.0\r\n\r\n".encodeToByteArray())
            assertContentEquals(
                "HTTP/1.1 200 \r\nConnection: close\r\n\r\n".encodeToByteArray(),
                c.send(Response(statusCode = 200, headers = userHeaders)),
            )
            assertContentEquals("12345".encodeToByteArray(), c.send(Data(data = "12345".encodeToByteArray())))
        }
    }

    @Test
    fun testAutomagicConnectionCloseHandling() {
        val p = ConnectionPair()
        p.send(
            CLIENT,
            listOf(
                Request(method = "GET", target = "/", headers = listOf("Host" to "example.com", "Connection" to "close")),
                EndOfMessage(),
            ),
        )
        for (conn in p.conns) {
            assertEquals(MustClose, conn.states.getValue(CLIENT))
        }
        p.send(
            SERVER,
            listOf(Response(statusCode = 204, headers = emptyList<Any>()), EndOfMessage()),
            expect =
                listOf(
                    Response(statusCode = 204, headers = listOf("connection" to "close")),
                    EndOfMessage(),
                ),
        )
        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to MustClose, SERVER to MustClose), conn.states)
        }
    }

    @Test
    fun test100Continue() {
        fun setup(): ConnectionPair {
            val p = ConnectionPair()
            p.send(
                CLIENT,
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "example.com", "Content-Length" to "100", "Expect" to "100-continue"),
                ),
            )
            for (conn in p.conns) {
                assertTrue(conn.clientIsWaitingFor100Continue)
            }
            assertFalse(p.conn.getValue(CLIENT).theyAreWaitingFor100Continue)
            assertTrue(p.conn.getValue(SERVER).theyAreWaitingFor100Continue)
            return p
        }

        var p = setup()
        p.send(SERVER, InformationalResponse(statusCode = 100, headers = emptyList<Any>()))
        for (conn in p.conns) {
            assertFalse(conn.clientIsWaitingFor100Continue)
            assertFalse(conn.theyAreWaitingFor100Continue)
        }

        p = setup()
        p.send(SERVER, Response(statusCode = 200, headers = listOf("Transfer-Encoding" to "chunked")))
        for (conn in p.conns) {
            assertFalse(conn.clientIsWaitingFor100Continue)
            assertFalse(conn.theyAreWaitingFor100Continue)
        }

        p = setup()
        p.send(CLIENT, Data(data = "12345".encodeToByteArray()))
        for (conn in p.conns) {
            assertFalse(conn.clientIsWaitingFor100Continue)
            assertFalse(conn.theyAreWaitingFor100Continue)
        }
    }

    @Test
    fun testMaxIncompleteEventSizeCountermeasure() {
        var c = Connection(SERVER)
        c.receiveData("GET / HTTP/1.0\r\nEndless: ".encodeToByteArray())
        assertEquals(NeedData, c.nextEvent())
        assertFailsWith<RemoteProtocolError> {
            while (true) {
                c.receiveData("a".repeat(1024).encodeToByteArray())
                c.nextEvent()
            }
        }

        c = Connection(SERVER, maxIncompleteEventSize = 5000)
        c.receiveData("GET / HTTP/1.0\r\nBig: ".encodeToByteArray())
        c.receiveData("a".repeat(4000).encodeToByteArray())
        c.receiveData("\r\n\r\n".encodeToByteArray())
        assertEquals(
            listOf(
                Request(method = "GET", target = "/", httpVersion = "1.0", headers = listOf("big" to "a".repeat(4000))),
                EndOfMessage(),
            ),
            getAllEvents(c),
        )

        c = Connection(SERVER, maxIncompleteEventSize = 4000)
        c.receiveData("GET / HTTP/1.0\r\nBig: ".encodeToByteArray())
        c.receiveData("a".repeat(4000).encodeToByteArray())
        assertFailsWith<RemoteProtocolError> {
            c.nextEvent()
        }

        c = Connection(SERVER, maxIncompleteEventSize = 5000)
        c.receiveData("GET / HTTP/1.0\r\nContent-Length: 10000".encodeToByteArray())
        c.receiveData(("\r\n\r\n" + "a".repeat(10000)).encodeToByteArray())
        assertEquals(
            listOf(
                Request(method = "GET", target = "/", httpVersion = "1.0", headers = listOf("Content-Length" to "10000")),
                Data(data = "a".repeat(10000).encodeToByteArray()),
                EndOfMessage(),
            ),
            getAllEvents(c),
        )

        c = Connection(SERVER, maxIncompleteEventSize = 100)
        c.receiveData(("GET /1 HTTP/1.1\r\nHost: a\r\n\r\nGET /2 HTTP/1.1\r\nHost: b\r\n\r\n" + "X".repeat(1000)).encodeToByteArray())
        assertEquals(
            listOf(Request(method = "GET", target = "/1", headers = listOf("host" to "a")), EndOfMessage()),
            getAllEvents(c),
        )
        c.receiveData("X".repeat(1000).encodeToByteArray())
        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())
        c.startNextCycle()
        assertEquals(
            listOf(Request(method = "GET", target = "/2", headers = listOf("host" to "b")), EndOfMessage()),
            getAllEvents(c),
        )
        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())
        c.startNextCycle()
        assertFailsWith<RemoteProtocolError> {
            c.nextEvent()
        }
    }

    @Test
    fun testReuseSimple() {
        val p = ConnectionPair()
        p.send(
            CLIENT,
            listOf(Request(method = "GET", target = "/", headers = listOf("Host" to "a")), EndOfMessage()),
        )
        p.send(
            SERVER,
            listOf(
                Response(statusCode = 200, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                EndOfMessage(),
            ),
        )
        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to DONE, SERVER to DONE), conn.states)
            conn.startNextCycle()
        }

        p.send(
            CLIENT,
            listOf(Request(method = "DELETE", target = "/foo", headers = listOf("Host" to "a")), EndOfMessage()),
        )
        p.send(
            SERVER,
            listOf(
                Response(statusCode = 404, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                EndOfMessage(),
            ),
        )
    }

    @Test
    fun testPipelining() {
        val c = Connection(SERVER)
        assertEquals(NeedData, c.nextEvent())
        c.receiveData(
            (
                "GET /1 HTTP/1.1\r\nHost: a.com\r\nContent-Length: 5\r\n\r\n12345" +
                    "GET /2 HTTP/1.1\r\nHost: a.com\r\nContent-Length: 5\r\n\r\n67890" +
                    "GET /3 HTTP/1.1\r\nHost: a.com\r\n\r\n"
            ).encodeToByteArray(),
        )
        assertEquals(
            listOf(
                Request(method = "GET", target = "/1", headers = listOf("Host" to "a.com", "Content-Length" to "5")),
                Data(data = "12345".encodeToByteArray()),
                EndOfMessage(),
            ),
            getAllEvents(c),
        )
        assertEquals(DONE, c.theirState)
        assertEquals(SendResponse, c.ourState)
        assertEquals(PAUSED, c.nextEvent())

        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())
        assertEquals(DONE, c.theirState)
        assertEquals(DONE, c.ourState)
        c.startNextCycle()

        assertEquals(
            listOf(
                Request(method = "GET", target = "/2", headers = listOf("Host" to "a.com", "Content-Length" to "5")),
                Data(data = "67890".encodeToByteArray()),
                EndOfMessage(),
            ),
            getAllEvents(c),
        )
        assertEquals(PAUSED, c.nextEvent())
        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())
        c.startNextCycle()

        assertEquals(
            listOf(Request(method = "GET", target = "/3", headers = listOf("Host" to "a.com")), EndOfMessage()),
            getAllEvents(c),
        )
        assertEquals(NeedData, c.nextEvent())
        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())

        assertEquals(NeedData, c.nextEvent())
        c.receiveData("SADF".encodeToByteArray())
        assertEquals(PAUSED, c.nextEvent())
        assertTrailingData("SADF".encodeToByteArray(), false, c.trailingData)
        c.receiveData(ByteArray(0))
        assertTrailingData("SADF".encodeToByteArray(), true, c.trailingData)
        assertEquals(PAUSED, c.nextEvent())
        c.receiveData(ByteArray(0))
        assertEquals(PAUSED, c.nextEvent())
        assertFailsWith<PyRuntimeError> {
            c.receiveData("FDSA".encodeToByteArray())
        }
    }

    @Test
    fun testProtocolSwitch() {
        val cases =
            listOf(
                Triple(
                    Request(method = "CONNECT", target = "example.com:443", headers = listOf("Host" to "foo", "Content-Length" to "1")),
                    Response(statusCode = 404, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                    Response(statusCode = 200, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                ),
                Triple(
                    Request(method = "GET", target = "/", headers = listOf("Host" to "foo", "Content-Length" to "1", "Upgrade" to "a, b")),
                    Response(statusCode = 200, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                    InformationalResponse(statusCode = 101, headers = listOf("Upgrade" to "a")),
                ),
                Triple(
                    Request(method = "CONNECT", target = "example.com:443", headers = listOf("Host" to "foo", "Content-Length" to "1", "Upgrade" to "a, b")),
                    Response(statusCode = 404, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                    Response(statusCode = 200, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                ),
                Triple(
                    Request(method = "CONNECT", target = "example.com:443", headers = listOf("Host" to "foo", "Content-Length" to "1", "Upgrade" to "a, b")),
                    Response(statusCode = 404, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                    InformationalResponse(statusCode = 101, headers = listOf("Upgrade" to "b")),
                ),
            )

        for ((req, deny, accept) in cases) {
            fun setup(): ConnectionPair {
                val p = ConnectionPair()
                p.send(CLIENT, req)
                for (conn in p.conns) {
                    assertEquals(SendBody, conn.states.getValue(CLIENT))
                }
                p.send(CLIENT, listOf(Data(data = "1".encodeToByteArray()), EndOfMessage()))
                for (conn in p.conns) {
                    assertEquals(MightSwitchProtocol, conn.states.getValue(CLIENT))
                }
                assertEquals(PAUSED, p.conn.getValue(SERVER).nextEvent())
                return p
            }

            var p = setup()
            p.send(SERVER, deny)
            for (conn in p.conns) {
                assertEquals(mapOf<Any, Any>(CLIENT to DONE, SERVER to SendBody), conn.states)
            }
            p.send(SERVER, EndOfMessage())
            for (conn in p.conns) {
                conn.startNextCycle()
            }

            p = setup()
            p.send(SERVER, accept)
            for (conn in p.conns) {
                assertEquals(
                    mapOf<Any, Any>(CLIENT to SwitchedProtocol, SERVER to SwitchedProtocol),
                    conn.states,
                )
                conn.receiveData("123".encodeToByteArray())
                assertEquals(PAUSED, conn.nextEvent())
                conn.receiveData("456".encodeToByteArray())
                assertEquals(PAUSED, conn.nextEvent())
                assertTrailingData("123456".encodeToByteArray(), false, conn.trailingData)
            }

            p = setup()
            var sc = p.conn.getValue(SERVER)
            sc.receiveData("GET / HTTP/1.0\r\n\r\n".encodeToByteArray())
            assertEquals(PAUSED, sc.nextEvent())
            assertTrailingData("GET / HTTP/1.0\r\n\r\n".encodeToByteArray(), false, sc.trailingData)
            sc.send(deny)
            assertEquals(PAUSED, sc.nextEvent())
            sc.send(EndOfMessage())
            sc.startNextCycle()
            assertEquals(
                listOf(Request(method = "GET", target = "/", headers = emptyList<Any>(), httpVersion = "1.0"), EndOfMessage()),
                getAllEvents(sc),
            )

            p = setup()
            sc = p.conn.getValue(SERVER)
            sc.receiveData(ByteArray(0))
            assertEquals(PAUSED, sc.nextEvent())
            assertTrailingData(ByteArray(0), true, sc.trailingData)
            p.send(SERVER, accept)
            assertEquals(PAUSED, sc.nextEvent())

            p = setup()
            sc = p.conn.getValue(SERVER)
            sc.receiveData(ByteArray(0))
            assertEquals(PAUSED, sc.nextEvent())
            sc.send(deny)
            assertEquals(ConnectionClosed(), sc.nextEvent())

            p = setup()
            assertFailsWith<LocalProtocolError> {
                p.conn.getValue(CLIENT).send(Request(method = "GET", target = "/", headers = listOf("Host" to "a")))
            }
            p = setup()
            p.send(SERVER, accept)
            assertFailsWith<LocalProtocolError> {
                p.conn.getValue(SERVER).send(Data(data = "123".encodeToByteArray()))
            }
        }
    }

    @Test
    fun testCloseSimple() {
        for ((whoShotFirst, whoShotSecond) in listOf(CLIENT to SERVER, SERVER to CLIENT)) {
            fun setup(): ConnectionPair {
                val p = ConnectionPair()
                p.send(whoShotFirst, ConnectionClosed())
                for (conn in p.conns) {
                    assertEquals(
                        mapOf<Any, Any>(whoShotFirst to CLOSED, whoShotSecond to MustClose),
                        conn.states,
                    )
                }
                return p
            }

            var p = setup()
            assertEquals(ConnectionClosed(), p.conn.getValue(whoShotSecond).nextEvent())
            assertEquals(ConnectionClosed(), p.conn.getValue(whoShotSecond).nextEvent())
            p.conn.getValue(whoShotSecond).receiveData(ByteArray(0))
            assertEquals(ConnectionClosed(), p.conn.getValue(whoShotSecond).nextEvent())

            p = setup()
            p.send(whoShotSecond, ConnectionClosed())
            for (conn in p.conns) {
                assertEquals(CLOSED, conn.ourState)
                assertEquals(CLOSED, conn.theirState)
            }

            p = setup()
            assertFailsWith<PyRuntimeError> {
                p.conn.getValue(whoShotSecond).receiveData("123".encodeToByteArray())
            }

            p = setup()
            p.conn.getValue(whoShotFirst).receiveData("GET".encodeToByteArray())
            assertFailsWith<RemoteProtocolError> {
                p.conn.getValue(whoShotFirst).nextEvent()
            }
        }
    }

    @Test
    fun testCloseDifferentStates() {
        val req = listOf(Request(method = "GET", target = "/foo", headers = listOf("Host" to "a")), EndOfMessage())
        val resp =
            listOf(
                Response(statusCode = 200, headers = listOf("transfer-encoding".encodeToByteArray() to "chunked".encodeToByteArray())),
                EndOfMessage(),
            )

        var p = ConnectionPair()
        p.send(CLIENT, ConnectionClosed())
        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to CLOSED, SERVER to MustClose), conn.states)
        }

        p = ConnectionPair()
        p.send(CLIENT, req)
        p.send(CLIENT, ConnectionClosed())
        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to CLOSED, SERVER to SendResponse), conn.states)
        }

        p = ConnectionPair()
        p.send(CLIENT, req)
        assertFailsWith<LocalProtocolError> {
            p.conn.getValue(SERVER).send(ConnectionClosed())
        }
        p.conn.getValue(CLIENT).receiveData(ByteArray(0))
        assertFailsWith<RemoteProtocolError> {
            p.conn.getValue(CLIENT).nextEvent()
        }

        p = ConnectionPair()
        p.send(CLIENT, req)
        p.send(SERVER, resp)
        p.send(SERVER, ConnectionClosed())
        for (conn in p.conns) {
            assertEquals(mapOf<Any, Any>(CLIENT to MustClose, SERVER to CLOSED), conn.states)
        }

        p = ConnectionPair()
        p.send(CLIENT, req)
        p.send(SERVER, resp)
        p.send(CLIENT, ConnectionClosed())
        p.send(SERVER, ConnectionClosed())
        p.send(CLIENT, ConnectionClosed())
        p.send(SERVER, ConnectionClosed())

        p = ConnectionPair()
        p.send(CLIENT, Request(method = "GET", target = "/", headers = listOf("Host" to "a", "Content-Length" to "10")))
        assertFailsWith<LocalProtocolError> {
            p.conn.getValue(CLIENT).send(ConnectionClosed())
        }
        p.conn.getValue(SERVER).receiveData(ByteArray(0))
        assertFailsWith<RemoteProtocolError> {
            p.conn.getValue(SERVER).nextEvent()
        }
    }

    @Test
    fun testPipelinedClose() {
        val c = Connection(SERVER)
        c.receiveData(
            (
                "GET /1 HTTP/1.1\r\nHost: a.com\r\nContent-Length: 5\r\n\r\n12345" +
                    "GET /2 HTTP/1.1\r\nHost: a.com\r\nContent-Length: 5\r\n\r\n67890"
            ).encodeToByteArray(),
        )
        c.receiveData(ByteArray(0))
        assertEquals(
            listOf(
                Request(method = "GET", target = "/1", headers = listOf("host" to "a.com", "content-length" to "5")),
                Data(data = "12345".encodeToByteArray()),
                EndOfMessage(),
            ),
            getAllEvents(c),
        )
        assertEquals(DONE, c.states.getValue(CLIENT))
        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())
        assertEquals(DONE, c.states.getValue(SERVER))
        c.startNextCycle()
        assertEquals(
            listOf(
                Request(method = "GET", target = "/2", headers = listOf("host" to "a.com", "content-length" to "5")),
                Data(data = "67890".encodeToByteArray()),
                EndOfMessage(),
                ConnectionClosed(),
            ),
            getAllEvents(c),
        )
        assertEquals(mapOf<Any, Any>(CLIENT to CLOSED, SERVER to SendResponse), c.states)
        c.send(Response(statusCode = 200, headers = emptyList<Any>()))
        c.send(EndOfMessage())
        assertEquals(mapOf<Any, Any>(CLIENT to CLOSED, SERVER to MustClose), c.states)
        c.send(ConnectionClosed())
        assertEquals(mapOf<Any, Any>(CLIENT to CLOSED, SERVER to CLOSED), c.states)
    }

    @Test
    fun testSendfile() {
        // Python's duck-typed SendfilePlaceholder (__len__-only non-bytes object on Data.data: bytes) does not apply to statically typed Data(data: ByteArray); verify passthrough identity/bytes with a 10-byte ByteArray instead.
        fun setup(header: Pair<String, String>?, httpVersion: String, payload: ByteArray): Pair<Connection, List<ByteArray>?> {
            val c = Connection(SERVER)
            receiveAndGet(c, "GET / HTTP/$httpVersion\r\nHost: a\r\n\r\n".encodeToByteArray())
            val headers = mutableListOf<Pair<String, String>>()
            if (header != null) {
                headers += header
            }
            c.send(Response(statusCode = 200, headers = headers))
            return c to c.sendWithDataPassthrough(Data(data = payload))
        }

        val placeholder = "x".repeat(10).encodeToByteArray()
        val (c1, data1) = setup("Content-Length" to "10", "1.1", placeholder)
        assertNotNull(data1)
        assertEquals(1, data1.size)
        assertSame(placeholder, data1[0])
        c1.send(EndOfMessage())

        val (_, data2) = setup("Transfer-Encoding" to "chunked", "1.1", placeholder)
        assertNotNull(data2)
        assertTrue(data2.any { it === placeholder })
        assertContentEquals("a\r\nxxxxxxxxxx\r\n".encodeToByteArray(), pyBytesJoin(ByteArray(0), data2))

        val (c3, data3) = setup(null, "1.0", placeholder)
        assertNotNull(data3)
        assertEquals(1, data3.size)
        assertSame(placeholder, data3[0])
        assertEquals(SendBody, c3.ourState)
    }

    @Test
    fun testErrors() {
        for (role in listOf(CLIENT, SERVER)) {
            val c = Connection(ourRole = role)
            c.receiveData("gibberish\r\n\r\n".encodeToByteArray())
            assertFailsWith<RemoteProtocolError> {
                c.nextEvent()
            }
            assertEquals(ERROR, c.theirState)
            assertNotEquals<Any>(ERROR, c.ourState)
            assertFailsWith<RemoteProtocolError> {
                c.nextEvent()
            }
            if (role == SERVER) {
                assertContentEquals(
                    "HTTP/1.1 400 \r\nConnection: close\r\n\r\n".encodeToByteArray(),
                    c.send(Response(statusCode = 400, headers = emptyList<Any>())),
                )
            }
        }

        fun makeConn(role: Any): Connection {
            val c = Connection(ourRole = role)
            if (role == SERVER) {
                receiveAndGet(c, "GET / HTTP/1.0\r\n\r\n".encodeToByteArray())
                assertEquals(SendResponse, c.ourState)
            }
            return c
        }

        for (role in listOf(CLIENT, SERVER)) {
            val (good, bad) =
                if (role == CLIENT) {
                    Request(method = "GET", target = "/", headers = listOf("Host" to "example.com")) to
                        Request(method = "GET", target = "/", headers = listOf("Host" to "example.com"), httpVersion = "1.0")
                } else {
                    Response(statusCode = 200, headers = emptyList<Any>()) to
                        Response(statusCode = 200, headers = emptyList<Any>(), httpVersion = "1.0")
                }

            var c = makeConn(role)
            c.send(good)
            assertNotEquals<Any>(ERROR, c.ourState)

            c = makeConn(role)
            assertFailsWith<LocalProtocolError> {
                c.send(bad)
            }
            assertEquals(ERROR, c.ourState)
            assertNotEquals<Any>(ERROR, c.theirState)
            assertFailsWith<LocalProtocolError> {
                c.send(good)
            }

            c = makeConn(role)
            c.sendFailed()
            assertEquals(ERROR, c.ourState)
            assertNotEquals<Any>(ERROR, c.theirState)
            c.sendFailed()
            assertEquals(ERROR, c.ourState)
            assertNotEquals<Any>(ERROR, c.theirState)
        }
    }

    @Test
    fun testIdleReceiveNothing() {
        for (role in listOf(CLIENT, SERVER)) {
            val c = Connection(role)
            assertEquals(NeedData, c.nextEvent())
        }
    }

    @Test
    fun testConnectionDrop() {
        val c = Connection(SERVER)
        c.receiveData("GET /".encodeToByteArray())
        assertEquals(NeedData, c.nextEvent())
        c.receiveData(ByteArray(0))
        assertFailsWith<RemoteProtocolError> {
            c.nextEvent()
        }
    }

    @Test
    fun test408RequestTimeout() {
        val p = ConnectionPair()
        p.send(
            SERVER,
            Response(statusCode = 408, headers = listOf("connection".encodeToByteArray() to "close".encodeToByteArray())),
        )
    }

    @Test
    fun testEmptyRequest() {
        val c = Connection(SERVER)
        c.receiveData("\r\n".encodeToByteArray())
        assertFailsWith<RemoteProtocolError> {
            c.nextEvent()
        }
    }

    @Test
    fun testEmptyResponse() {
        val c = Connection(CLIENT)
        c.send(Request(method = "GET", target = "/", headers = listOf("Host" to "a")))
        c.receiveData("\r\n".encodeToByteArray())
        assertFailsWith<RemoteProtocolError> {
            c.nextEvent()
        }
    }

    @Test
    fun testEarlyDetectionOfInvalidRequest() {
        for (data in listOf(
            byteArrayOf(0x00),
            byteArrayOf(0x20),
            byteArrayOf(0x16, 0x03, 0x01, 0x00, 0xA5.toByte()),
        )) {
            val c = Connection(SERVER)
            c.receiveData(data)
            assertFailsWith<RemoteProtocolError> {
                c.nextEvent()
            }
        }
    }

    @Test
    fun testEarlyDetectionOfInvalidResponse() {
        for (data in listOf(
            byteArrayOf(0x00),
            byteArrayOf(0x20),
            byteArrayOf(0x16, 0x03, 0x03, 0x00, 0x31),
        )) {
            val c = Connection(CLIENT)
            c.receiveData(data)
            assertFailsWith<RemoteProtocolError> {
                c.nextEvent()
            }
        }
    }

    @Test
    fun testHeadFramingHeaders() {
        fun setup(method: ByteArray, httpVersion: ByteArray): Connection {
            val c = Connection(SERVER)
            c.receiveData(method + " / HTTP/".encodeToByteArray() + httpVersion + "\r\nHost: example.com\r\n\r\n".encodeToByteArray())
            assertEquals(Request::class, c.nextEvent()::class)
            assertEquals(EndOfMessage::class, c.nextEvent()::class)
            return c
        }

        for (method in listOf("GET".encodeToByteArray(), "HEAD".encodeToByteArray())) {
            var c = setup(method, "1.1".encodeToByteArray())
            assertContentEquals(
                "HTTP/1.1 200 \r\nTransfer-Encoding: chunked\r\n\r\n".encodeToByteArray(),
                c.send(Response(statusCode = 200, headers = emptyList<Any>())),
            )

            c = setup(method, "1.0".encodeToByteArray())
            assertContentEquals(
                "HTTP/1.1 200 \r\nConnection: close\r\n\r\n".encodeToByteArray(),
                c.send(Response(statusCode = 200, headers = emptyList<Any>())),
            )

            c = setup(method, "1.1".encodeToByteArray())
            assertContentEquals(
                "HTTP/1.1 200 \r\nTransfer-Encoding: chunked\r\n\r\n".encodeToByteArray(),
                c.send(
                    Response(
                        statusCode = 200,
                        headers = listOf("Content-Length" to "100", "Transfer-Encoding" to "chunked"),
                    ),
                ),
            )
        }
    }

    @Test
    fun testSpecialExceptionsForLostConnectionInMessageBody() {
        var c = Connection(SERVER)
        c.receiveData("POST / HTTP/1.1\r\nHost: example.com\r\nContent-Length: 100\r\n\r\n".encodeToByteArray())
        assertEquals(Request::class, c.nextEvent()::class)
        assertEquals(NeedData, c.nextEvent())
        c.receiveData("12345".encodeToByteArray())
        assertEquals(Data(data = "12345".encodeToByteArray()), c.nextEvent())
        c.receiveData(ByteArray(0))
        val exc1 =
            assertFailsWith<RemoteProtocolError> {
                c.nextEvent()
            }
        assertTrue("received 5 bytes" in exc1.message.orEmpty())
        assertTrue("expected 100" in exc1.message.orEmpty())

        c = Connection(SERVER)
        c.receiveData("POST / HTTP/1.1\r\nHost: example.com\r\nTransfer-Encoding: chunked\r\n\r\n".encodeToByteArray())
        assertEquals(Request::class, c.nextEvent()::class)
        assertEquals(NeedData, c.nextEvent())
        c.receiveData("8\r\n012345".encodeToByteArray())
        val dataEv = c.nextEvent() as Data
        assertContentEquals("012345".encodeToByteArray(), dataEv.data)
        c.receiveData(ByteArray(0))
        val exc2 =
            assertFailsWith<RemoteProtocolError> {
                c.nextEvent()
            }
        assertTrue("incomplete chunked read" in exc2.message.orEmpty())
    }
}
