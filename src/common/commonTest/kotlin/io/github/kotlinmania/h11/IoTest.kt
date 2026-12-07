// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_io.py
package io.github.kotlinmania.h11

import io.github.kotlinmania.kmpy.lang.PyByteArray
import io.github.kotlinmania.kmpy.lang.pyBytesJoin
import io.github.kotlinmania.kmpy.lang.pyCall0
import io.github.kotlinmania.kmpy.lang.pyCallVararg
import io.github.kotlinmania.kmpy.lang.pyGetAttr
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val simpleCases: List<Triple<List<Any>, Event, ByteArray>> =
    listOf(
        Triple(
            listOf(CLIENT, IDLE),
            Request(
                method = "GET",
                target = "/a",
                headers = listOf("Host" to "foo", "Connection" to "close"),
            ),
            "GET /a HTTP/1.1\r\nHost: foo\r\nConnection: close\r\n\r\n".encodeToByteArray(),
        ),
        Triple(
            listOf(SERVER, SendResponse),
            Response(
                statusCode = 200,
                headers = listOf("Connection" to "close"),
                reason = "OK".encodeToByteArray(),
            ),
            "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n".encodeToByteArray(),
        ),
        Triple(
            listOf(SERVER, SendResponse),
            Response(
                statusCode = 200,
                headers = emptyList<Any>(),
                reason = "OK".encodeToByteArray(),
            ),
            "HTTP/1.1 200 OK\r\n\r\n".encodeToByteArray(),
        ),
        Triple(
            listOf(SERVER, SendResponse),
            InformationalResponse(
                statusCode = 101,
                headers = listOf("Upgrade" to "websocket"),
                reason = "Upgrade".encodeToByteArray(),
            ),
            "HTTP/1.1 101 Upgrade\r\nUpgrade: websocket\r\n\r\n".encodeToByteArray(),
        ),
        Triple(
            listOf(SERVER, SendResponse),
            InformationalResponse(
                statusCode = 101,
                headers = emptyList<Any>(),
                reason = "Upgrade".encodeToByteArray(),
            ),
            "HTTP/1.1 101 Upgrade\r\n\r\n".encodeToByteArray(),
        ),
    )

private fun dowrite(writer: Any, obj: Any): ByteArray {
    val gotList = mutableListOf<ByteArray>()
    val appendFn: Writer = { chunk: ByteArray -> gotList.add(chunk) }
    pyCallVararg(writer, listOf(obj, appendFn))
    return pyBytesJoin(ByteArray(0), gotList)
}

private fun tw(writer: Any, obj: Any, expected: ByteArray?) {
    val got = dowrite(writer, obj)
    assertContentEquals(assertNotNull(expected), got)
}

private fun makebuf(data: ByteArray): ReceiveBuffer {
    val buf = ReceiveBuffer()
    buf.iadd(data)
    return buf
}

private fun tr(reader: Any, data: ByteArray, expected: Any?) {
    fun checkEvent(got: Any?) {
        assertEquals(expected, got)
        val headersObj =
            when (got) {
                is Request -> got.headers
                is ResponseBase -> got.headers
                is EndOfMessage -> got.headers
                else -> null
            }
        if (headersObj != null) {
            for (pair in headersObj) {
                assertEquals(2, pair.size)
            }
        }
    }

    val buf1 = makebuf(data)
    checkEvent(pyCallVararg(reader, listOf(buf1)))
    assertFalse(buf1.bool())

    val buf2 = ReceiveBuffer()
    for (i in data.indices) {
        assertNull(pyCallVararg(reader, listOf(buf2)))
        buf2.iadd(data.copyOfRange(i, i + 1))
    }
    checkEvent(pyCallVararg(reader, listOf(buf2)))

    val buf3 = makebuf(data)
    buf3.iadd("trailing".encodeToByteArray())
    checkEvent(pyCallVararg(reader, listOf(buf3)))
    assertContentEquals("trailing".encodeToByteArray(), buf3.bytes())
}

private fun runReaderIter(reader: Any, buf: ReceiveBuffer, doEof: Boolean): List<Event> {
    val out = mutableListOf<Event>()
    while (true) {
        val event = pyCallVararg(reader, listOf(buf)) as? Event ?: break
        out += event
        if (event is EndOfMessage) {
            break
        }
    }
    if (doEof) {
        assertFalse(buf.bool())
        val eofFn = pyGetAttr(reader, "read_eof")
        val eofEvent = pyCall0(assertNotNull(eofFn)) as Event
        out += eofEvent
    }
    return out
}

private fun runReader(reader: Any, buf: ReceiveBuffer, doEof: Boolean): List<Event> =
    normalizeDataEvents(runReaderIter(reader, buf, doEof))

private fun tBodyReader(
    thunk: () -> Any,
    data: ByteArray,
    expected: List<Event>?,
    expectLocalError: Boolean = false,
    doEof: Boolean = false,
) {
    val buf1 = makebuf(data)
    try {
        val got = runReader(thunk(), buf1, doEof)
        assertFalse(expectLocalError)
        assertEquals(assertNotNull(expected), got)
    } catch (e: LocalProtocolError) {
        if (!expectLocalError) {
            throw e
        }
    }

    val reader = thunk()
    val buf2 = ReceiveBuffer()
    val events = mutableListOf<Event>()
    try {
        for (i in data.indices) {
            events += runReader(reader, buf2, false)
            buf2.iadd(data.copyOfRange(i, i + 1))
        }
        events += runReader(reader, buf2, doEof)
        assertFalse(expectLocalError)
        assertEquals(assertNotNull(expected), normalizeDataEvents(events))
    } catch (e: LocalProtocolError) {
        if (!expectLocalError) {
            throw e
        }
    }

    val expectedList = expected.orEmpty()
    val isComplete = expectedList.any { it is EndOfMessage }
    if (isComplete && !doEof && !expectLocalError) {
        val buf3 = makebuf(data + "trailing".encodeToByteArray())
        assertEquals(expectedList, runReader(thunk(), buf3, false))
    }
}

class IoTest {
    @Test
    fun testWritersSimple() {
        for ((key, event, binary) in simpleCases) {
            tw(WRITERS.getValue(key), event, binary)
        }
    }

    @Test
    fun testReadersSimple() {
        for ((key, event, binary) in simpleCases) {
            tr(READERS.getValue(key), binary, event)
        }
    }

    @Test
    fun testWritersUnusual() {
        tw(
            ::writeHeaders,
            normalizeAndValidate(listOf("foo" to "bar", "baz" to "quux")),
            "foo: bar\r\nbaz: quux\r\n\r\n".encodeToByteArray(),
        )
        tw(::writeHeaders, Headers(emptyList()), "\r\n".encodeToByteArray())

        assertFailsWith<LocalProtocolError> {
            tw(
                ::writeRequest,
                Request(
                    method = "GET",
                    target = "/",
                    headers = listOf("Host" to "foo", "Connection" to "close"),
                    httpVersion = "1.0",
                ),
                null,
            )
        }
        assertFailsWith<LocalProtocolError> {
            tw(
                ::writeAnyResponse,
                Response(
                    statusCode = 200,
                    headers = listOf("Connection" to "close"),
                    httpVersion = "1.0",
                ),
                null,
            )
        }
    }

    @Test
    fun testReadersUnusual() {
        val clientIdle = READERS.getValue(listOf(CLIENT, IDLE))
        val serverResp = READERS.getValue(listOf(SERVER, SendResponse))

        tr(
            clientIdle,
            "HEAD /foo HTTP/1.0\r\nSome: header\r\n\r\n".encodeToByteArray(),
            Request(
                method = "HEAD",
                target = "/foo",
                headers = listOf("Some" to "header"),
                httpVersion = "1.0",
            ),
        )

        tr(
            clientIdle,
            "HEAD /foo HTTP/1.0\r\n\r\n".encodeToByteArray(),
            Request(method = "HEAD", target = "/foo", headers = emptyList<Any>(), httpVersion = "1.0"),
        )

        tr(
            serverResp,
            "HTTP/1.0 200 OK\r\nSome: header\r\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("Some" to "header"),
                httpVersion = "1.0",
                reason = "OK".encodeToByteArray(),
            ),
        )

        tr(
            serverResp,
            "HTTP/1.0 200 OK\r\nFoo: a a a a a \r\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("Foo" to "a a a a a"),
                httpVersion = "1.0",
                reason = "OK".encodeToByteArray(),
            ),
        )

        tr(
            serverResp,
            "HTTP/1.0 200 OK\r\nFoo:\r\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("Foo" to ""),
                httpVersion = "1.0",
                reason = "OK".encodeToByteArray(),
            ),
        )

        tr(
            serverResp,
            "HTTP/1.0 200 OK\r\nFoo: \t \t \r\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("Foo" to ""),
                httpVersion = "1.0",
                reason = "OK".encodeToByteArray(),
            ),
        )

        tr(
            serverResp,
            "HTTP/1.0 200\r\nFoo: bar\r\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("Foo" to "bar"),
                httpVersion = "1.0",
                reason = ByteArray(0),
            ),
        )

        tr(
            serverResp,
            "HTTP/1.1 200 OK\r\nSomeHeader: val\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("SomeHeader" to "val"),
                httpVersion = "1.1",
                reason = "OK",
            ),
        )

        tr(
            serverResp,
            "HTTP/1.1 200 OK\nSomeHeader1: val1\nSomeHeader2: val2\n\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("SomeHeader1" to "val1", "SomeHeader2" to "val2"),
                httpVersion = "1.1",
                reason = "OK",
            ),
        )

        tr(
            serverResp,
            "HTTP/1.1 200 OK\r\nSomeHeader1: val1\nSomeHeader2: val2\n\r\n".encodeToByteArray(),
            Response(
                statusCode = 200,
                headers = listOf("SomeHeader1" to "val1", "SomeHeader2" to "val2"),
                httpVersion = "1.1",
                reason = "OK",
            ),
        )

        tr(
            clientIdle,
            (
                "HEAD /foo HTTP/1.1\r\n" +
                    "Host: example.com\r\n" +
                    "Some: multi-line\r\n" +
                    " header\r\n" +
                    "\tnonsense\r\n" +
                    "    \t   \t\tI guess\r\n" +
                    "Connection: close\r\n" +
                    "More-nonsense: in the\r\n" +
                    "    last header  \r\n\r\n"
            ).encodeToByteArray(),
            Request(
                method = "HEAD",
                target = "/foo",
                headers =
                    listOf(
                        "Host" to "example.com",
                        "Some" to "multi-line header nonsense I guess",
                        "Connection" to "close",
                        "More-nonsense" to "in the last header",
                    ),
            ),
        )

        assertFailsWith<LocalProtocolError> {
            tr(clientIdle, "HEAD /foo HTTP/1.1\r\n  folded: line\r\n\r\n".encodeToByteArray(), null)
        }
        assertFailsWith<LocalProtocolError> {
            tr(clientIdle, "HEAD /foo HTTP/1.1\r\nfoo  : line\r\n\r\n".encodeToByteArray(), null)
        }
        assertFailsWith<LocalProtocolError> {
            tr(clientIdle, "HEAD /foo HTTP/1.1\r\nfoo\t: line\r\n\r\n".encodeToByteArray(), null)
        }
        assertFailsWith<LocalProtocolError> {
            tr(clientIdle, "HEAD /foo HTTP/1.1\r\n: line\r\n\r\n".encodeToByteArray(), null)
        }
    }

    @Test
    fun testObsoleteLineFoldBytes() {
        val folded =
            obsoleteLineFold(
                listOf(
                    "aaa".encodeToByteArray(),
                    "bbb".encodeToByteArray(),
                    "  ccc".encodeToByteArray(),
                    "ddd".encodeToByteArray(),
                ),
            )
        assertEquals(3, folded.size)
        assertTrue(folded[0].contentEquals("aaa".encodeToByteArray()))
        assertTrue(folded[1].contentEquals("bbb ccc".encodeToByteArray()))
        assertTrue(folded[2].contentEquals("ddd".encodeToByteArray()))
    }

    @Test
    fun testContentLengthReader() {
        tBodyReader({ ContentLengthReader(0) }, ByteArray(0), listOf(EndOfMessage()))
        tBodyReader(
            { ContentLengthReader(10) },
            "0123456789".encodeToByteArray(),
            listOf(Data(data = "0123456789".encodeToByteArray()), EndOfMessage()),
        )
    }

    @Test
    fun testHttp10Reader() {
        tBodyReader({ Http10Reader() }, ByteArray(0), listOf(EndOfMessage()), doEof = true)
        tBodyReader(
            { Http10Reader() },
            "asdf".encodeToByteArray(),
            listOf(Data(data = "asdf".encodeToByteArray())),
            doEof = false,
        )
        tBodyReader(
            { Http10Reader() },
            "asdf".encodeToByteArray(),
            listOf(Data(data = "asdf".encodeToByteArray()), EndOfMessage()),
            doEof = true,
        )
    }

    @Test
    fun testChunkedReader() {
        tBodyReader({ ChunkedReader() }, "0\r\n\r\n".encodeToByteArray(), listOf(EndOfMessage()))
        tBodyReader(
            { ChunkedReader() },
            "0\r\nSome: header\r\n\r\n".encodeToByteArray(),
            listOf(EndOfMessage(headers = listOf("Some" to "header"))),
        )
        tBodyReader(
            { ChunkedReader() },
            ("5\r\n01234\r\n10\r\n0123456789abcdef\r\n0\r\nSome: header\r\n\r\n").encodeToByteArray(),
            listOf(
                Data(data = "012340123456789abcdef".encodeToByteArray()),
                EndOfMessage(headers = listOf("Some" to "header")),
            ),
        )
        tBodyReader(
            { ChunkedReader() },
            "5\r\n01234\r\n10\r\n0123456789abcdef\r\n0\r\n\r\n".encodeToByteArray(),
            listOf(Data(data = "012340123456789abcdef".encodeToByteArray()), EndOfMessage()),
        )
        val xAA = "x".repeat(0xAA)
        tBodyReader(
            { ChunkedReader() },
            ("aA\r\n$xAA\r\n0\r\n\r\n").encodeToByteArray(),
            listOf(Data(data = xAA.encodeToByteArray()), EndOfMessage()),
        )
        tBodyReader({ ChunkedReader() }, ("9".repeat(100) + "\r\nxxx").encodeToByteArray(), null, expectLocalError = true)
        tBodyReader({ ChunkedReader() }, "10\u0000\r\nxxx".encodeToByteArray(), null, expectLocalError = true)
        tBodyReader(
            { ChunkedReader() },
            ("5; hello=there\r\nxxxxx\r\n0; random=\"junk\"; some=more; canbe=lonnnnngg\r\n\r\n").encodeToByteArray(),
            listOf(Data(data = "xxxxx".encodeToByteArray()), EndOfMessage()),
        )
        tBodyReader(
            { ChunkedReader() },
            "5   \t \r\n01234\r\n0\r\n\r\n".encodeToByteArray(),
            listOf(Data(data = "01234".encodeToByteArray()), EndOfMessage()),
        )
        tBodyReader({ ChunkedReader() }, "3\r\nxxx__1a\r\n".encodeToByteArray(), null, expectLocalError = true)
        tBodyReader({ ChunkedReader() }, "3\r\nxxx\r_1a\r\n".encodeToByteArray(), null, expectLocalError = true)
        tBodyReader({ ChunkedReader() }, "3\r\nxxx_\n1a\r\n".encodeToByteArray(), null, expectLocalError = true)
    }

    @Test
    fun testContentLengthWriter() {
        var w = ContentLengthWriter(5)
        assertContentEquals("123".encodeToByteArray(), dowrite(w, Data(data = "123".encodeToByteArray())))
        assertContentEquals("45".encodeToByteArray(), dowrite(w, Data(data = "45".encodeToByteArray())))
        assertContentEquals(ByteArray(0), dowrite(w, EndOfMessage()))

        w = ContentLengthWriter(5)
        assertFailsWith<LocalProtocolError> {
            dowrite(w, Data(data = "123456".encodeToByteArray()))
        }

        w = ContentLengthWriter(5)
        dowrite(w, Data(data = "123".encodeToByteArray()))
        assertFailsWith<LocalProtocolError> {
            dowrite(w, Data(data = "456".encodeToByteArray()))
        }

        w = ContentLengthWriter(5)
        dowrite(w, Data(data = "123".encodeToByteArray()))
        assertFailsWith<LocalProtocolError> {
            dowrite(w, EndOfMessage())
        }

        w = ContentLengthWriter(5)
        assertContentEquals("123".encodeToByteArray(), dowrite(w, Data(data = "123".encodeToByteArray())))
        assertContentEquals("45".encodeToByteArray(), dowrite(w, Data(data = "45".encodeToByteArray())))
        assertFailsWith<LocalProtocolError> {
            dowrite(w, EndOfMessage(headers = listOf("Etag" to "asdf")))
        }
    }

    @Test
    fun testChunkedWriter() {
        val w = ChunkedWriter()
        assertContentEquals("3\r\naaa\r\n".encodeToByteArray(), dowrite(w, Data(data = "aaa".encodeToByteArray())))
        assertContentEquals(
            ("14\r\n" + "a".repeat(20) + "\r\n").encodeToByteArray(),
            dowrite(w, Data(data = "a".repeat(20).encodeToByteArray())),
        )
        assertContentEquals(ByteArray(0), dowrite(w, Data(data = ByteArray(0))))
        assertContentEquals("0\r\n\r\n".encodeToByteArray(), dowrite(w, EndOfMessage()))
        assertContentEquals(
            "0\r\nEtag: asdf\r\na: b\r\n\r\n".encodeToByteArray(),
            dowrite(w, EndOfMessage(headers = listOf("Etag" to "asdf", "a" to "b"))),
        )
    }

    @Test
    fun testHttp10Writer() {
        val w = Http10Writer()
        assertContentEquals("1234".encodeToByteArray(), dowrite(w, Data(data = "1234".encodeToByteArray())))
        assertContentEquals(ByteArray(0), dowrite(w, EndOfMessage()))
        assertFailsWith<LocalProtocolError> {
            dowrite(w, EndOfMessage(headers = listOf("Etag" to "asdf")))
        }
    }

    @Test
    fun testRejectGarbageAfterRequestLine() {
        assertFailsWith<LocalProtocolError> {
            tr(
                READERS.getValue(listOf(SERVER, SendResponse)),
                "HTTP/1.0 200 OK\u0000xxxx\r\n\r\n".encodeToByteArray(),
                null,
            )
        }
    }

    @Test
    fun testRejectGarbageAfterResponseLine() {
        assertFailsWith<LocalProtocolError> {
            tr(
                READERS.getValue(listOf(CLIENT, IDLE)),
                "HEAD /foo HTTP/1.1 xxxxxx\r\nHost: a\r\n\r\n".encodeToByteArray(),
                null,
            )
        }
    }

    @Test
    fun testRejectGarbageInHeaderLine() {
        assertFailsWith<LocalProtocolError> {
            tr(
                READERS.getValue(listOf(CLIENT, IDLE)),
                "HEAD /foo HTTP/1.1\r\nHost: foo\u0000bar\r\n\r\n".encodeToByteArray(),
                null,
            )
        }
    }

    @Test
    fun testRejectNonVcharInPath() {
        val clientIdle = READERS.getValue(listOf(CLIENT, IDLE))
        for (badChar in listOf(0x00, 0x20, 0x7F, 0xEE)) {
            val message = PyByteArray("HEAD /".encodeToByteArray())
            message.append(badChar)
            message.extend(" HTTP/1.1\r\nHost: foobar\r\n\r\n".encodeToByteArray())
            assertFailsWith<LocalProtocolError> {
                tr(clientIdle, message.toByteArray(), null)
            }
        }
    }

    @Test
    fun testAllowSomeGarbageInCookies() {
        tr(
            READERS.getValue(listOf(CLIENT, IDLE)),
            ("HEAD /foo HTTP/1.1\r\nHost: foo\r\nSet-Cookie: ___utmvafIumyLc=kUd\u0001UpAt; path=/; Max-Age=900\r\n\r\n")
                .encodeToByteArray(),
            Request(
                method = "HEAD",
                target = "/foo",
                headers =
                    listOf(
                        "Host" to "foo",
                        "Set-Cookie" to "___utmvafIumyLc=kUd\u0001UpAt; path=/; Max-Age=900",
                    ),
            ),
        )
    }

    @Test
    fun testHostComesFirst() {
        tw(
            ::writeHeaders,
            normalizeAndValidate(listOf("foo" to "bar", "Host" to "example.com")),
            "Host: example.com\r\nfoo: bar\r\n\r\n".encodeToByteArray(),
        )
    }
}
