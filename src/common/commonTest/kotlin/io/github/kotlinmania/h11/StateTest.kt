// upstream-python-test: h11 v0.16.0 h11-0.16.0/h11/tests/test_state.py
package io.github.kotlinmania.h11

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private val responseTypeForSwitch: Map<Any?, Any> =
    mapOf(
        SwitchUpgrade to InformationalResponse::class,
        SwitchConnect to Response::class,
        null to Response::class,
    )

class StateTest {
    @Test
    fun testConnectionState() {
        val cs = ConnectionState()
        assertEquals(mapOf<Any, Any>(CLIENT to IDLE, SERVER to IDLE), cs.states)

        cs.processEvent(CLIENT, Request::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse),
            cs.states,
        )

        assertFailsWith<LocalProtocolError> {
            cs.processEvent(CLIENT, Request::class)
        }
        assertEquals(
            mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse),
            cs.states,
        )

        cs.processEvent(SERVER, InformationalResponse::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse),
            cs.states,
        )

        cs.processEvent(SERVER, Response::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendBody),
            cs.states,
        )

        cs.processEvent(CLIENT, EndOfMessage::class)
        cs.processEvent(SERVER, EndOfMessage::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to DONE, SERVER to DONE),
            cs.states,
        )

        cs.processEvent(SERVER, ConnectionClosed::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to MustClose, SERVER to CLOSED),
            cs.states,
        )
    }

    @Test
    fun testConnectionStateKeepAlive() {
        val cs = ConnectionState()
        cs.processEvent(CLIENT, Request::class)
        cs.processKeepAliveDisabled()
        cs.processEvent(CLIENT, EndOfMessage::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to MustClose, SERVER to SendResponse),
            cs.states,
        )

        cs.processEvent(SERVER, Response::class)
        cs.processEvent(SERVER, EndOfMessage::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to MustClose, SERVER to MustClose),
            cs.states,
        )
    }

    @Test
    fun testConnectionStateKeepAliveInDone() {
        val cs = ConnectionState()
        cs.processEvent(CLIENT, Request::class)
        cs.processEvent(CLIENT, EndOfMessage::class)
        assertEquals(DONE, cs.states.getValue(CLIENT))
        cs.processKeepAliveDisabled()
        assertEquals(MustClose, cs.states.getValue(CLIENT))
    }

    @Test
    fun testConnectionStateSwitchDenied() {
        for (switchType in listOf(SwitchConnect, SwitchUpgrade)) {
            for (denyEarly in listOf(true, false)) {
                val cs = ConnectionState()
                cs.processClientSwitchProposal(switchType)
                cs.processEvent(CLIENT, Request::class)
                cs.processEvent(CLIENT, Data::class)
                assertEquals(
                    mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse),
                    cs.states,
                )
                assertTrue(switchType in cs.pendingSwitchProposals)

                if (denyEarly) {
                    cs.processEvent(SERVER, Response::class)
                    assertTrue(cs.pendingSwitchProposals.isEmpty())
                }

                cs.processEvent(CLIENT, EndOfMessage::class)

                if (denyEarly) {
                    assertEquals(
                        mapOf<Any, Any>(CLIENT to DONE, SERVER to SendBody),
                        cs.states,
                    )
                } else {
                    assertEquals(
                        mapOf<Any, Any>(CLIENT to MightSwitchProtocol, SERVER to SendResponse),
                        cs.states,
                    )
                    cs.processEvent(SERVER, InformationalResponse::class)
                    assertEquals(
                        mapOf<Any, Any>(CLIENT to MightSwitchProtocol, SERVER to SendResponse),
                        cs.states,
                    )
                    cs.processEvent(SERVER, Response::class)
                    assertEquals(
                        mapOf<Any, Any>(CLIENT to DONE, SERVER to SendBody),
                        cs.states,
                    )
                    assertTrue(cs.pendingSwitchProposals.isEmpty())
                }
            }
        }
    }

    @Test
    fun testConnectionStateProtocolSwitchAccepted() {
        for (switchEvent in listOf(SwitchUpgrade, SwitchConnect)) {
            val cs = ConnectionState()
            cs.processClientSwitchProposal(switchEvent)
            cs.processEvent(CLIENT, Request::class)
            cs.processEvent(CLIENT, Data::class)
            assertEquals(
                mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse),
                cs.states,
            )
            cs.processEvent(CLIENT, EndOfMessage::class)
            assertEquals(
                mapOf<Any, Any>(CLIENT to MightSwitchProtocol, SERVER to SendResponse),
                cs.states,
            )
            cs.processEvent(SERVER, InformationalResponse::class)
            assertEquals(
                mapOf<Any, Any>(CLIENT to MightSwitchProtocol, SERVER to SendResponse),
                cs.states,
            )
            cs.processEvent(SERVER, responseTypeForSwitch.getValue(switchEvent), switchEvent)
            assertEquals(
                mapOf<Any, Any>(CLIENT to SwitchedProtocol, SERVER to SwitchedProtocol),
                cs.states,
            )
        }
    }

    @Test
    fun testConnectionStateDoubleProtocolSwitch() {
        for (serverSwitch in listOf(null, SwitchUpgrade, SwitchConnect)) {
            val cs = ConnectionState()
            cs.processClientSwitchProposal(SwitchUpgrade)
            cs.processClientSwitchProposal(SwitchConnect)
            cs.processEvent(CLIENT, Request::class)
            cs.processEvent(CLIENT, EndOfMessage::class)
            assertEquals(
                mapOf<Any, Any>(CLIENT to MightSwitchProtocol, SERVER to SendResponse),
                cs.states,
            )
            cs.processEvent(SERVER, responseTypeForSwitch.getValue(serverSwitch), serverSwitch)
            if (serverSwitch == null) {
                assertEquals(
                    mapOf<Any, Any>(CLIENT to DONE, SERVER to SendBody),
                    cs.states,
                )
            } else {
                assertEquals(
                    mapOf<Any, Any>(CLIENT to SwitchedProtocol, SERVER to SwitchedProtocol),
                    cs.states,
                )
            }
        }
    }

    @Test
    fun testConnectionStateInconsistentProtocolSwitch() {
        val cases =
            listOf(
                emptyList<Any>() to SwitchConnect,
                emptyList<Any>() to SwitchUpgrade,
                listOf<Any>(SwitchUpgrade) to SwitchConnect,
                listOf<Any>(SwitchConnect) to SwitchUpgrade,
            )
        for ((clientSwitches, serverSwitch) in cases) {
            val cs = ConnectionState()
            for (clientSwitch in clientSwitches) {
                cs.processClientSwitchProposal(clientSwitch)
            }
            cs.processEvent(CLIENT, Request::class)
            assertFailsWith<LocalProtocolError> {
                cs.processEvent(SERVER, Response::class, serverSwitch)
            }
        }
    }

    @Test
    fun testConnectionStateKeepaliveProtocolSwitchInteraction() {
        val cs = ConnectionState()
        cs.processClientSwitchProposal(SwitchUpgrade)
        cs.processEvent(CLIENT, Request::class)
        cs.processKeepAliveDisabled()
        cs.processEvent(CLIENT, Data::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to SendBody, SERVER to SendResponse),
            cs.states,
        )
        cs.processEvent(CLIENT, EndOfMessage::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to MightSwitchProtocol, SERVER to SendResponse),
            cs.states,
        )
        cs.processEvent(SERVER, Response::class)
        assertEquals(
            mapOf<Any, Any>(CLIENT to MustClose, SERVER to SendBody),
            cs.states,
        )
    }

    @Test
    fun testConnectionStateReuse() {
        var cs = ConnectionState()
        assertFailsWith<LocalProtocolError> {
            cs.startNextCycle()
        }

        cs.processEvent(CLIENT, Request::class)
        cs.processEvent(CLIENT, EndOfMessage::class)
        assertFailsWith<LocalProtocolError> {
            cs.startNextCycle()
        }

        cs.processEvent(SERVER, Response::class)
        cs.processEvent(SERVER, EndOfMessage::class)
        cs.startNextCycle()
        assertEquals(
            mapOf<Any, Any>(CLIENT to IDLE, SERVER to IDLE),
            cs.states,
        )

        cs.processEvent(CLIENT, Request::class)
        cs.processKeepAliveDisabled()
        cs.processEvent(CLIENT, EndOfMessage::class)
        cs.processEvent(SERVER, Response::class)
        cs.processEvent(SERVER, EndOfMessage::class)
        assertFailsWith<LocalProtocolError> {
            cs.startNextCycle()
        }

        cs = ConnectionState()
        cs.processEvent(CLIENT, Request::class)
        cs.processEvent(CLIENT, EndOfMessage::class)
        cs.processEvent(CLIENT, ConnectionClosed::class)
        cs.processEvent(SERVER, Response::class)
        cs.processEvent(SERVER, EndOfMessage::class)
        assertFailsWith<LocalProtocolError> {
            cs.startNextCycle()
        }

        cs = ConnectionState()
        cs.processClientSwitchProposal(SwitchUpgrade)
        cs.processEvent(CLIENT, Request::class)
        cs.processEvent(CLIENT, EndOfMessage::class)
        cs.processEvent(SERVER, InformationalResponse::class, SwitchUpgrade)
        assertFailsWith<LocalProtocolError> {
            cs.startNextCycle()
        }

        cs = ConnectionState()
        cs.processClientSwitchProposal(SwitchUpgrade)
        cs.processEvent(CLIENT, Request::class)
        cs.processEvent(CLIENT, EndOfMessage::class)
        cs.processEvent(SERVER, Response::class)
        cs.processEvent(SERVER, EndOfMessage::class)
        cs.startNextCycle()
        assertEquals(
            mapOf<Any, Any>(CLIENT to IDLE, SERVER to IDLE),
            cs.states,
        )
    }

    @Test
    fun testServerRequestIsIllegal() {
        val cs = ConnectionState()
        assertFailsWith<LocalProtocolError> {
            cs.processEvent(SERVER, Request::class)
        }
    }
}
