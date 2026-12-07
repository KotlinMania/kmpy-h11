// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_util.py
package io.github.kotlinmania.h11

import io.github.kotlinmania.kmpy.lang.PyByteArray
import io.github.kotlinmania.kmpy.lang.PyBytesRegex
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private class TestSentinelS : Sentinel()

private class TestSentinelS2 : Sentinel()

class UtilTest {
    @Test
    fun testProtocolError() {
        assertFailsWith<IllegalArgumentException> {
            ProtocolError("abstract base class")
        }
    }

    @Test
    fun testLocalProtocolError() {
        try {
            throw LocalProtocolError("foo")
        } catch (e: LocalProtocolError) {
            assertEquals("foo", e.message)
            assertEquals(400, e.errorStatusHint)
        }

        try {
            throw LocalProtocolError("foo", errorStatusHint = 418)
        } catch (e: LocalProtocolError) {
            assertEquals("foo", e.message)
            assertEquals(418, e.errorStatusHint)
        }

        fun thunk(): Nothing = throw LocalProtocolError("a", errorStatusHint = 420)

        try {
            try {
                thunk()
            } catch (exc1: LocalProtocolError) {
                exc1.reraiseAsRemoteProtocolError()
            }
        } catch (exc2: RemoteProtocolError) {
            assertEquals(RemoteProtocolError::class, exc2::class)
            assertEquals("a", exc2.message)
            assertEquals(420, exc2.errorStatusHint)
        }
    }

    @Test
    fun testValidate() {
        val myRe = PyBytesRegex("(?P<group1>[0-9]+)\\.(?P<group2>[0-9]+)".encodeToByteArray())
        assertFailsWith<LocalProtocolError> {
            validate(myRe, "0.".encodeToByteArray())
        }

        val groups = validate(myRe, "0.1".encodeToByteArray())
        assertEquals(setOf("group1", "group2"), groups.keys)
        assertContentEquals("0".encodeToByteArray(), groups.getValue("group1"))
        assertContentEquals("1".encodeToByteArray(), groups.getValue("group2"))

        assertFailsWith<LocalProtocolError> {
            validate(myRe, "0.1xx".encodeToByteArray())
        }
        assertFailsWith<LocalProtocolError> {
            validate(myRe, "0.1\n".encodeToByteArray())
        }
    }

    @Test
    fun testValidateFormatting() {
        val myRe = PyBytesRegex("foo".encodeToByteArray())

        val exc1 =
            assertFailsWith<LocalProtocolError> {
                validate(myRe, ByteArray(0), "oops")
            }
        assertTrue("oops" in exc1.message.orEmpty())

        val exc2 =
            assertFailsWith<LocalProtocolError> {
                validate(myRe, ByteArray(0), "oops {}")
            }
        assertTrue("oops {}" in exc2.message.orEmpty())

        val exc3 =
            assertFailsWith<LocalProtocolError> {
                validate(myRe, ByteArray(0), "oops {} xx", 10)
            }
        assertTrue("oops 10 xx" in exc3.message.orEmpty())
    }

    @Test
    fun testMakeSentinel() {
        val s = TestSentinelS()
        assertEquals("TestSentinelS", s.repr())
        assertEquals(TestSentinelS::class, TestSentinelS::class)
        assertTrue(TestSentinelS::class in setOf(TestSentinelS::class))

        val s2 = TestSentinelS2()
        assertEquals("TestSentinelS2", s2.repr())
        assertNotEquals<Any>(TestSentinelS::class, TestSentinelS2::class)
        assertFalse(TestSentinelS::class in setOf<Any>(TestSentinelS2::class))
    }

    @Test
    fun testBytesify() {
        assertContentEquals("123".encodeToByteArray(), bytesify("123".encodeToByteArray()))
        assertContentEquals("123".encodeToByteArray(), bytesify(PyByteArray("123".encodeToByteArray())))
        assertContentEquals("123".encodeToByteArray(), bytesify("123"))

        assertFailsWith<IllegalArgumentException> {
            bytesify("\u1234")
        }
        assertFailsWith<IllegalArgumentException> {
            bytesify(10)
        }
    }
}
