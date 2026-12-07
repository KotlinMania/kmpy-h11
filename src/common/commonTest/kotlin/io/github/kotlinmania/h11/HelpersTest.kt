// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_helpers.py
package io.github.kotlinmania.h11

import kotlin.test.Test
import kotlin.test.assertEquals

class HelpersTest {
    @Test
    fun testNormalizeDataEvents() {
        assertEquals(
            listOf(
                Data(data = "12".encodeToByteArray()),
                Response(statusCode = 200, headers = emptyList<Any>()),
                Data(data = "34".encodeToByteArray()),
                EndOfMessage(),
                Data(data = "567".encodeToByteArray()),
            ),
            normalizeDataEvents(
                listOf(
                    Data(data = "1".encodeToByteArray()),
                    Data(data = "2".encodeToByteArray()),
                    Response(statusCode = 200, headers = emptyList<Any>()),
                    Data(data = "3".encodeToByteArray()),
                    Data(data = "4".encodeToByteArray()),
                    EndOfMessage(),
                    Data(data = "5".encodeToByteArray()),
                    Data(data = "6".encodeToByteArray()),
                    Data(data = "7".encodeToByteArray()),
                ),
            ),
        )
    }
}
