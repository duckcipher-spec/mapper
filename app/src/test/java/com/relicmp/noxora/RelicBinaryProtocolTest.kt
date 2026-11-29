package com.relicmp.noxora

import com.relicmp.noxora.domain.protocol.RelicBinaryProtocol
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class RelicBinaryProtocolTest {

    @Test
    fun encodesAndDecodesHandshakePacketWithAuthToken() {
        val payload = RelicBinaryProtocol.encodeHandshakePayload(
            pid = 4321,
            width = 2400,
            height = 1080,
            dpi = 420,
            authToken = 0x1A2B3C4D
        )
        assertEquals(RelicBinaryProtocol.HANDSHAKE_PAYLOAD_SIZE, payload.size)
        val frame = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_HANDSHAKE_REQ, payload)
        val decoded = RelicBinaryProtocol.decode(frame)
        assertTrue(decoded is RelicBinaryProtocol.DecodeResult.Ok)
        val pkt = (decoded as RelicBinaryProtocol.DecodeResult.Ok).packet
        assertEquals(RelicBinaryProtocol.VERSION, pkt.version)
        assertEquals(RelicBinaryProtocol.MSG_HANDSHAKE_REQ, pkt.msgType)
        assertArrayEquals(payload, pkt.payload)
        val parsedToken = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN).getInt(12)
        assertEquals(0x1A2B3C4D, parsedToken)
    }

    @Test
    fun encodesAndDecodesTelemetryPayload() {
        val src = RelicBinaryProtocol.TelemetryPacket(
            inputLatencyUs = 420L,
            frameTimeUs = 8300L,
            eventsPerSec = 1000,
            ringLatencyUs = 95,
            detectedDevices = 2,
            grabbedDevices = 2,
            grabActive = true
        )
        val payload = RelicBinaryProtocol.encodeTelemetryPayload(src)
        assertEquals(RelicBinaryProtocol.TELEMETRY_PAYLOAD_SIZE, payload.size)
        val frame = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_TELEMETRY, payload)
        val decoded = RelicBinaryProtocol.decode(frame)
        assertTrue(decoded is RelicBinaryProtocol.DecodeResult.Ok)
        val pkt = (decoded as RelicBinaryProtocol.DecodeResult.Ok).packet
        val parsed = RelicBinaryProtocol.decodeTelemetryPayload(pkt.payload)
        assertNotNull(parsed)
        assertEquals(src, parsed)
        assertNull(RelicBinaryProtocol.decodeTelemetryPayload(ByteArray(4)))
    }

    @Test
    fun encodesTestInjectPacket() {
        val payload = RelicBinaryProtocol.encodeTestInjectPayload(1200, 540)
        assertEquals(RelicBinaryProtocol.TEST_INJECT_PAYLOAD_SIZE, payload.size)
        val frame = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_TEST_INJECT, payload)
        val decoded = RelicBinaryProtocol.decode(frame)
        assertTrue(decoded is RelicBinaryProtocol.DecodeResult.Ok)
        val pkt = (decoded as RelicBinaryProtocol.DecodeResult.Ok).packet
        assertEquals(RelicBinaryProtocol.MSG_TEST_INJECT, pkt.msgType)
        val buf = ByteBuffer.wrap(pkt.payload).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(1200, buf.int)
        assertEquals(540, buf.int)
    }

    @Test
    fun rejectsBadVersionAndCorruptedChecksum() {
        val badVer = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_HEARTBEAT, ByteArray(0), version = 9)
        assertTrue(RelicBinaryProtocol.decode(badVer) is RelicBinaryProtocol.DecodeResult.VersionMismatch)

        val valid = RelicBinaryProtocol.encode(RelicBinaryProtocol.MSG_SET_MODE, byteArrayOf(1, 0, 0, 0))
        valid[valid.lastIndex] = 99
        assertTrue(RelicBinaryProtocol.decode(valid) is RelicBinaryProtocol.DecodeResult.ChecksumMismatch)
    }
}
