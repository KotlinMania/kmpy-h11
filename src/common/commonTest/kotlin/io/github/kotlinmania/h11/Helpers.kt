// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/helpers.py
package io.github.kotlinmania.h11

import kotlin.test.assertEquals

fun getAllEvents(conn: Connection): List<Event> {
    val gotEvents = mutableListOf<Event>()
    while (true) {
        val event = conn.nextEvent()
        if (event == NeedData || event == PAUSED) {
            break
        }
        val typed = event as Event
        gotEvents += typed
        if (typed is ConnectionClosed) {
            break
        }
    }
    return gotEvents
}

fun receiveAndGet(conn: Connection, data: ByteArray): List<Event> {
    conn.receiveData(data)
    return getAllEvents(conn)
}

fun normalizeDataEvents(inEvents: List<Event>): List<Event> {
    val outEvents = mutableListOf<Event>()
    for (raw in inEvents) {
        val event =
            if (raw is Data) {
                Data(data = raw.data.copyOf(), chunkStart = false, chunkEnd = false)
            } else {
                raw
            }
        val last = outEvents.lastOrNull()
        if (last is Data && event is Data) {
            outEvents[outEvents.lastIndex] =
                Data(
                    data = last.data + event.data,
                    chunkStart = last.chunkStart,
                    chunkEnd = last.chunkEnd,
                )
        } else {
            outEvents += event
        }
    }
    return outEvents
}

class ConnectionPair {
    val conn: Map<Any, Connection> =
        mapOf(
            CLIENT to Connection(CLIENT),
            SERVER to Connection(SERVER),
        )
    val other: Map<Any, Any> =
        mapOf(
            CLIENT to SERVER,
            SERVER to CLIENT,
        )

    val conns: Collection<Connection>
        get() = conn.values

    fun send(
        role: Any,
        sendEvents: List<Event>,
        expect: List<Event>? = null,
    ): ByteArray {
        val out = mutableListOf<Byte>()
        var closed = false
        for (sendEvent in sendEvents) {
            val newData = conn.getValue(role).send(sendEvent)
            if (newData == null) {
                closed = true
            } else {
                for (b in newData) {
                    out += b
                }
            }
        }
        val data = out.toByteArray()
        val peer = conn.getValue(other.getValue(role))
        if (data.isNotEmpty()) {
            peer.receiveData(data)
        }
        if (closed) {
            peer.receiveData(ByteArray(0))
        }
        val gotEvents = getAllEvents(peer)
        val expectedEvents = expect ?: sendEvents
        assertEquals(expectedEvents, gotEvents)
        return data
    }

    fun send(
        role: Any,
        sendEvent: Event,
        expect: List<Event>? = null,
    ): ByteArray = send(role, listOf(sendEvent), expect)

    fun send(
        role: Any,
        sendEvent: Event,
        expect: Event,
    ): ByteArray = send(role, listOf(sendEvent), listOf(expect))
}
