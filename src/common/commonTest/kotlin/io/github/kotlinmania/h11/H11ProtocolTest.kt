// port-lint: tests h11/tests/test_connection.py
package io.github.kotlinmania.h11

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class H11ProtocolTest {
    private fun drainEvents(conn: Connection): List<Event> {
        val events = mutableListOf<Event>()
        while (true) {
            val ev = conn.nextEvent()
            if (ev === NeedData || ev === PAUSED) break
            events.add(ev as Event)
            if (ev is EndOfMessage || ev is ConnectionClosed) break
        }
        return events
    }

    @Test
    fun versionAndProductIdMatchUpstream() {
        assertEquals("0.16.0", version)
        assertEquals("python-h11/0.16.0", PRODUCT_ID)
    }

    @Test
    fun getRoundTripAndKeepAliveCycle() {
        val client = Connection(CLIENT)
        val server = Connection(SERVER)

        val reqWire =
            checkNotNull(
                client.send(
                    Request(
                        method = "GET",
                        target = "/hello",
                        headers = listOf("Host" to "example.com"),
                    ),
                ),
            )
        val reqEom = checkNotNull(client.send(EndOfMessage()))
        server.receiveData(reqWire + reqEom)

        val serverEvents = drainEvents(server)
        assertEquals(2, serverEvents.size)
        val req = assertIs<Request>(serverEvents[0])
        assertEquals("GET", req.method.decodeToString())
        assertEquals("/hello", req.target.decodeToString())
        assertIs<EndOfMessage>(serverEvents[1])

        val respWire =
            checkNotNull(
                server.send(
                    Response(
                        statusCode = 200,
                        reason = "OK",
                        headers = listOf("Content-Length" to "5"),
                    ),
                ),
            )
        val bodyWire = checkNotNull(server.send(Data(data = "world".encodeToByteArray())))
        val respEom = checkNotNull(server.send(EndOfMessage()))
        client.receiveData(respWire + bodyWire + respEom)

        val clientEvents = drainEvents(client)
        assertEquals(3, clientEvents.size)
        val resp = assertIs<Response>(clientEvents[0])
        assertEquals(200, resp.statusCode)
        val body = assertIs<Data>(clientEvents[1])
        assertEquals("world", body.data.decodeToString())
        assertIs<EndOfMessage>(clientEvents[2])

        assertSame(DONE, client.ourState)
        assertSame(DONE, client.theirState)
        client.startNextCycle()
        server.startNextCycle()
        assertSame(IDLE, client.ourState)
        assertSame(IDLE, server.ourState)

        // Second cycle reuses the connection with Content-Length POST body
        val postReq =
            checkNotNull(
                client.send(
                    Request(
                        method = "POST",
                        target = "/items",
                        headers = listOf("Host" to "example.com", "Content-Length" to "4"),
                    ),
                ),
            )
        val postData = checkNotNull(client.send(Data(data = "ping".encodeToByteArray())))
        val postEom = checkNotNull(client.send(EndOfMessage()))
        server.receiveData(postReq + postData + postEom)

        val postEvents = drainEvents(server)
        assertEquals(3, postEvents.size)
        assertEquals("POST", assertIs<Request>(postEvents[0]).method.decodeToString())
        assertEquals("ping", assertIs<Data>(postEvents[1]).data.decodeToString())
        assertIs<EndOfMessage>(postEvents[2])
    }

    @Test
    fun chunkedTransferEncodingRoundTrip() {
        val client = Connection(CLIENT)
        val server = Connection(SERVER)

        val reqBytes =
            checkNotNull(
                client.send(
                    Request(
                        method = "POST",
                        target = "/upload",
                        headers = listOf("Host" to "example.com", "Transfer-Encoding" to "chunked"),
                    ),
                ),
            ) +
                checkNotNull(client.send(Data(data = "hello ".encodeToByteArray()))) +
                checkNotNull(client.send(Data(data = "chunked!".encodeToByteArray()))) +
                checkNotNull(client.send(EndOfMessage()))

        server.receiveData(reqBytes)
        val events = drainEvents(server)
        assertIs<Request>(events.first())
        assertIs<EndOfMessage>(events.last())
        val received =
            events.filterIsInstance<Data>().joinToString("") { it.data.decodeToString() }
        assertEquals("hello chunked!", received)
    }

    @Test
    fun headersNormalizationCommaHelpersAndErrors() {
        val headers =
            normalizeAndValidate(
                listOf(
                    "Host" to "example.com",
                    "Connection" to "keep-alive, Upgrade",
                ),
            )
        val connValues = getCommaHeader(headers, "connection".encodeToByteArray())
        assertEquals(2, connValues.size)
        assertContentEquals("keep-alive".encodeToByteArray(), connValues[0])
        assertContentEquals("upgrade".encodeToByteArray(), connValues[1])

        val updated = setCommaHeader(headers, "connection".encodeToByteArray(), listOf("close".encodeToByteArray()))
        val updatedValues = getCommaHeader(updated, "connection".encodeToByteArray())
        assertEquals(1, updatedValues.size)
        assertContentEquals("close".encodeToByteArray(), updatedValues[0])

        val expectReq =
            Request(
                method = "PUT",
                target = "/upload",
                headers = listOf("Host" to "example.com", "Expect" to "100-continue"),
            )
        assertTrue(hasExpect100Continue(expectReq))
        assertFalse(
            hasExpect100Continue(
                Request(method = "GET", target = "/", headers = listOf("Host" to "example.com")),
            ),
        )

        assertFailsWith<LocalProtocolError> {
            Request(method = "GET", target = "/", headers = emptyList<Any?>())
        }
        assertFailsWith<LocalProtocolError> {
            Response(statusCode = 199, headers = emptyList<Any?>())
        }
        val badClient = Connection(CLIENT)
        assertFailsWith<LocalProtocolError> {
            badClient.send(Response(statusCode = 200, headers = emptyList<Any?>()))
        }
        val badServer = Connection(SERVER)
        badServer.receiveData("NOT HTTP REQUEST\r\n\r\n".encodeToByteArray())
        val remoteErr =
            assertFailsWith<RemoteProtocolError> {
                badServer.nextEvent()
            }
        assertNotNull(remoteErr)
    }
}
