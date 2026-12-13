package com.andrerinas.openheadunit.aap

import android.os.SystemClock
import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import com.andrerinas.openheadunit.connection.projection.SocketProjectionConnection
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.anyBoolean
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any

/**
 * The car's logs from November and December show Android Auto's head unit server taking the TCP
 * connection and then never answering the version request, for minutes at a time. Every retry
 * had sent three requests. A resend reaches that server only as a duplicate, and after one it
 * stops answering, so a socket now sends one request and gives it the whole budget.
 */
class VersionRequestCountTest {
    private fun handshake(connection: ProjectionConnection): AapTransport {
        val transport = mock(AapTransport::class.java, CALLS_REAL_METHODS)
        val method = AapTransport::class.java.getDeclaredMethod("handshake", ProjectionConnection::class.java)
            .apply { isAccessible = true }
        assertEquals(false, method.invoke(transport, connection))
        return transport
    }

    @Test fun `a silent head unit server gets one version request and the whole budget for it`() =
        mockStatic(SystemClock::class.java).use { clock ->
            var now = 0L
            clock.`when`<Long> { SystemClock.elapsedRealtime() }.thenAnswer { now }
            val connection = mock(SocketProjectionConnection::class.java)
            `when`(connection.isConnected).thenReturn(true)
            `when`(connection.sendBlocking(any(), anyInt(), anyInt())).thenReturn(10)
            val readTimeouts = mutableListOf<Int>()
            `when`(connection.recvBlocking(any(), anyInt(), anyInt(), anyBoolean())).thenAnswer { invocation ->
                val timeout = invocation.getArgument<Int>(2)
                readTimeouts += timeout
                now += timeout
                0 // a socket read that timed out
            }

            val failure = handshake(connection).lastHandshakeFailure
            verify(connection, times(1)).sendBlocking(any(), anyInt(), anyInt())
            assertEquals(listOf(10_000), readTimeouts)
            assertEquals(AapTransport.HandshakeFailure.PEER_SILENT, failure)
        }

    @Test fun `USB keeps three version requests for one that got lost`() =
        mockStatic(SystemClock::class.java).use { clock ->
            var now = 0L
            clock.`when`<Long> { SystemClock.elapsedRealtime() }.thenAnswer { now }
            // Neither a socket nor a single-message tunnel: the handshake treats it as USB.
            val connection = mock(ProjectionConnection::class.java)
            `when`(connection.isSingleMessage).thenReturn(false)
            `when`(connection.isConnected).thenReturn(true)
            `when`(connection.sendBlocking(any(), anyInt(), anyInt())).thenReturn(10)
            `when`(connection.recvBlocking(any(), anyInt(), anyInt(), anyBoolean())).thenAnswer { invocation ->
                now += invocation.getArgument<Int>(2)
                -1 // a USB read that timed out
            }

            val failure = handshake(connection).lastHandshakeFailure
            verify(connection, times(3)).sendBlocking(any(), anyInt(), anyInt())
            assertEquals(AapTransport.HandshakeFailure.PEER_SILENT, failure)
        }
}
