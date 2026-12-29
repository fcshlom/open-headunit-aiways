package com.andrerinas.openheadunit.aiways

import com.andrerinas.openheadunit.aap.protocol.proto.Control
import com.andrerinas.openheadunit.aiways.AiwaysPhoneCallPolicy.Asking
import com.google.protobuf.ByteString
import com.google.protobuf.UnknownFieldSet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiwaysPhoneCallTest {

    @Test
    fun `the service is an empty phone status service on channel 12`() {
        val service = UnknownFieldSet.parseFrom(AiwaysPhoneCall.service().toByteArray())
        assertEquals(setOf(1, 10), service.asMap().keys) // Service.id, Service.phone_status_service
        assertEquals(12L, service.getField(1).varintList.single())
        assertEquals(ByteString.EMPTY, service.getField(10).lengthDelimitedList.single())
    }

    @Test
    fun `a call is read by the protocol's field numbers`() {
        // PhoneStatus { calls = 1 { state 1, duration 2, number 3, id 4, number type 5, thumbnail 6 }, signal = 2 }
        fun varint(v: Long) = UnknownFieldSet.Field.newBuilder().addVarint(v).build()
        fun bytes(b: ByteString) = UnknownFieldSet.Field.newBuilder().addLengthDelimited(b).build()
        val call = UnknownFieldSet.newBuilder().addField(1, varint(4)).addField(2, varint(0))
            .addField(3, bytes(ByteString.copyFromUtf8("0501234567"))).addField(4, bytes(ByteString.copyFromUtf8("Test")))
            .addField(5, bytes(ByteString.copyFromUtf8("Mobile"))).addField(6, bytes(ByteString.copyFrom(byteArrayOf(1, 2, 3))))
            .build()
        val wire = UnknownFieldSet.newBuilder().addField(1, bytes(call.toByteString())).addField(2, varint(3)).build().toByteArray()

        val read = Control.Service.PhoneStatusService.parseFrom(wire).callsList.single()
        assertEquals(AiwaysPhoneCallPolicy.INCOMING, read.state.number)
        assertEquals("0501234567", read.callerNumber)
        assertEquals("Test", read.callerId)
        assertEquals("Mobile", read.callerNumberType)
        assertEquals(3, read.thumbnail.size())
    }

    @Test
    fun `the call that rings goes before the one that talks, and that before the one on hold`() {
        assertEquals(-1, AiwaysPhoneCallPolicy.mainCall(emptyList()))
        assertEquals("over", -1, AiwaysPhoneCallPolicy.mainCall(listOf(3)))
        assertEquals(1, AiwaysPhoneCallPolicy.mainCall(listOf(1, 4)))
        assertEquals(1, AiwaysPhoneCallPolicy.mainCall(listOf(2, 1)))
        assertEquals("muted", 1, AiwaysPhoneCallPolicy.mainCall(listOf(2, 6)))
        assertEquals(1, AiwaysPhoneCallPolicy.mainCall(listOf(3, 2)))
        assertEquals("a state we do not know", 0, AiwaysPhoneCallPolicy.mainCall(listOf(0)))
    }

    @Test
    fun `a change goes out at once, the same call only as the heartbeat`() {
        val first = AiwaysPhoneCallPolicy.Sent(state = 4, caller = "a", photoHash = 0, sentAt = 1_000)
        assertTrue(AiwaysPhoneCallPolicy.due(null, first))
        assertFalse(AiwaysPhoneCallPolicy.due(first, first.copy(sentAt = 2_000)))
        assertTrue("answered", AiwaysPhoneCallPolicy.due(first, first.copy(state = 1, sentAt = 2_000)))
        assertTrue("the picture came", AiwaysPhoneCallPolicy.due(first, first.copy(photoHash = 9, sentAt = 2_000)))
        assertTrue("another caller", AiwaysPhoneCallPolicy.due(first, first.copy(caller = "b", sentAt = 2_000)))
        assertTrue(AiwaysPhoneCallPolicy.due(first, first.copy(sentAt = 1_000 + AiwaysPhoneCallPolicy.HEARTBEAT_MS)))
    }

    @Test
    fun `sessions that end early without the channel stop the asking, for this version`() {
        var a = AiwaysPhoneCallPolicy.forVersion(Asking(0), 35)
        repeat(3) {
            assertTrue("after $it early ends", a.asks)
            a = AiwaysPhoneCallPolicy.afterSession(a, 2_000, opened = false)
        }
        assertFalse(a.asks)
        assertFalse(AiwaysPhoneCallPolicy.forVersion(a, 35).asks)
        assertTrue("the next version asks again", AiwaysPhoneCallPolicy.forVersion(a, 36).asks)
    }

    @Test
    fun `a session that held forgives the early ends before it`() {
        val a = AiwaysPhoneCallPolicy.afterSession(Asking(35, earlyEnds = 2), 600_000, opened = false)
        assertEquals(0, a.earlyEnds)
        assertFalse(a.proven)
    }

    @Test
    fun `once the phone opened the channel, a dropped link never stops the asking`() {
        var a = AiwaysPhoneCallPolicy.afterSession(Asking(35, earlyEnds = 2), 1_000, opened = true)
        repeat(10) { a = AiwaysPhoneCallPolicy.afterSession(a, 1_000, opened = false) }
        assertTrue(a.asks)
    }
}
