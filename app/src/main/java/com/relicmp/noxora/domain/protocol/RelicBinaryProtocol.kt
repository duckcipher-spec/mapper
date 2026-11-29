package com.relicmp.noxora.domain.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder

object RelicBinaryProtocol {
    const val MAGIC: Int = 0x524D5031
    const val VERSION: Short = 1
    const val HEADER_SIZE: Int = 16
    const val HANDSHAKE_PAYLOAD_SIZE: Int = 16
    const val TELEMETRY_PAYLOAD_SIZE: Int = 32
    const val TEST_INJECT_PAYLOAD_SIZE: Int = 8
    const val DISPLAY_APPLY_PAYLOAD_SIZE: Int = 16
    const val DISPLAY_STATUS_PAYLOAD_SIZE: Int = 28

    const val MSG_HANDSHAKE_REQ: Short = 1
    const val MSG_HANDSHAKE_ACK: Short = 2
    const val MSG_SET_MODE: Short = 3
    const val MSG_HEARTBEAT: Short = 4
    const val MSG_ATTACH_MEMFD: Short = 5
    const val MSG_CONFIG_UPDATE: Short = 6
    const val MSG_STOP_DAEMON: Short = 7
    const val MSG_TELEMETRY: Short = 8
    const val MSG_ERROR: Short = 9
    const val MSG_TEST_INJECT: Short = 10
    const val MSG_DISPLAY_APPLY: Short = 11
    const val MSG_DISPLAY_CONFIRM: Short = 12
    const val MSG_DISPLAY_RESTORE: Short = 13
    const val MSG_DISPLAY_STATUS: Short = 14

    const val MODE_UI: Int = 0
    const val MODE_GAME: Int = 1
    const val MODE_TYPING: Int = 2
    const val MODE_FLAG_GRAB_ENABLE: Int = 1
    const val MODE_FLAG_GRAB_DISABLE: Int = 2

    data class Packet(
        val version: Short,
        val msgType: Short,
        val payload: ByteArray
    )

    data class TelemetryPacket(
        val inputLatencyUs: Long,
        val frameTimeUs: Long,
        val eventsPerSec: Int,
        val ringLatencyUs: Int,
        val detectedDevices: Int,
        val grabbedDevices: Int,
        val grabActive: Boolean
    )

    data class DisplayStatusPacket(
        val physWidth: Int,
        val physHeight: Int,
        val physDensity: Int,
        val activeWidth: Int,
        val activeHeight: Int,
        val activeDensity: Int,
        val dirty: Boolean,
        val pendingConfirm: Boolean,
        val remainingSec: Int,
        val statusCode: Int
    )

    sealed interface DecodeResult {
        data class Ok(val packet: Packet) : DecodeResult
        data class InvalidMagic(val actual: Int) : DecodeResult
        data class VersionMismatch(val actual: Short, val expected: Short) : DecodeResult
        data class ChecksumMismatch(val expected: Int, val actual: Int) : DecodeResult
        data class Truncated(val length: Int) : DecodeResult
    }

    fun crc32(data: ByteArray): Int {
        var crc = -1
        for (b in data) {
            crc = crc xor (b.toInt() and 0xFF)
            repeat(8) {
                val mask = -(crc and 1)
                crc = (crc ushr 1) xor (0xEDB88320.toInt() and mask)
            }
        }
        return crc.inv()
    }

    fun encode(msgType: Short, payload: ByteArray = ByteArray(0), version: Short = VERSION): ByteArray {
        val buf = ByteBuffer.allocate(HEADER_SIZE + payload.size).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(MAGIC)
        buf.putShort(version)
        buf.putShort(msgType)
        buf.putInt(payload.size)
        buf.putInt(crc32(payload))
        buf.put(payload)
        return buf.array()
    }

    fun encodeHandshakePayload(
        pid: Int,
        width: Int,
        height: Int,
        dpi: Int,
        authToken: Int = 0
    ): ByteArray {
        return ByteBuffer.allocate(HANDSHAKE_PAYLOAD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(pid)
            .putShort(width.toShort())
            .putShort(height.toShort())
            .putShort(dpi.toShort())
            .putShort(0)
            .putInt(authToken)
            .array()
    }

    fun encodeModePayload(mode: Int, flags: Int = 0): ByteArray {
        return ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(mode)
            .putInt(flags)
            .array()
    }

    fun encodeTestInjectPayload(xAbs: Int, yAbs: Int): ByteArray {
        return ByteBuffer.allocate(TEST_INJECT_PAYLOAD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(xAbs)
            .putInt(yAbs)
            .array()
    }

    fun encodeTelemetryPayload(packet: TelemetryPacket): ByteArray {
        return ByteBuffer.allocate(TELEMETRY_PAYLOAD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(packet.inputLatencyUs)
            .putLong(packet.frameTimeUs)
            .putInt(packet.eventsPerSec)
            .putInt(packet.ringLatencyUs)
            .putShort(packet.detectedDevices.toShort())
            .putShort(packet.grabbedDevices.toShort())
            .put(if (packet.grabActive) 1.toByte() else 0.toByte())
            .put(0)
            .put(0)
            .put(0)
            .array()
    }

    fun decodeTelemetryPayload(payload: ByteArray): TelemetryPacket? {
        if (payload.size < TELEMETRY_PAYLOAD_SIZE) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val inputLatencyUs = buf.long
        val frameTimeUs = buf.long
        val eventsPerSec = buf.int
        val ringLatencyUs = buf.int
        val detectedDevices = buf.short.toInt() and 0xFFFF
        val grabbedDevices = buf.short.toInt() and 0xFFFF
        val grabActive = buf.get().toInt() != 0
        return TelemetryPacket(
            inputLatencyUs = inputLatencyUs,
            frameTimeUs = frameTimeUs,
            eventsPerSec = eventsPerSec,
            ringLatencyUs = ringLatencyUs,
            detectedDevices = detectedDevices,
            grabbedDevices = grabbedDevices,
            grabActive = grabActive
        )
    }

    fun encodeDisplayApplyPayload(
        width: Int,
        height: Int,
        density: Int,
        confirmTimeoutSec: Int = 10
    ): ByteArray {
        return ByteBuffer.allocate(DISPLAY_APPLY_PAYLOAD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(width.coerceAtLeast(0))
            .putInt(height.coerceAtLeast(0))
            .putInt(density.coerceAtLeast(0))
            .putInt(confirmTimeoutSec.coerceIn(5, 20))
            .array()
    }

    fun encodeDisplayStatusPayload(packet: DisplayStatusPacket): ByteArray {
        return ByteBuffer.allocate(DISPLAY_STATUS_PAYLOAD_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(packet.physWidth)
            .putInt(packet.physHeight)
            .putInt(packet.physDensity)
            .putInt(packet.activeWidth)
            .putInt(packet.activeHeight)
            .putInt(packet.activeDensity)
            .put(if (packet.dirty) 1.toByte() else 0.toByte())
            .put(if (packet.pendingConfirm) 1.toByte() else 0.toByte())
            .put(packet.remainingSec.coerceIn(0, 255).toByte())
            .put(packet.statusCode.coerceIn(0, 255).toByte())
            .array()
    }

    fun decodeDisplayStatusPayload(payload: ByteArray): DisplayStatusPacket? {
        if (payload.size < DISPLAY_STATUS_PAYLOAD_SIZE) return null
        val buf = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        return DisplayStatusPacket(
            physWidth = buf.int,
            physHeight = buf.int,
            physDensity = buf.int,
            activeWidth = buf.int,
            activeHeight = buf.int,
            activeDensity = buf.int,
            dirty = buf.get().toInt() != 0,
            pendingConfirm = buf.get().toInt() != 0,
            remainingSec = buf.get().toInt() and 0xFF,
            statusCode = buf.get().toInt() and 0xFF
        )
    }

    fun decode(bytes: ByteArray): DecodeResult {
        if (bytes.size < HEADER_SIZE) {
            return DecodeResult.Truncated(bytes.size)
        }
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = buf.int
        if (magic != MAGIC) {
            return DecodeResult.InvalidMagic(magic)
        }
        val version = buf.short
        if (version != VERSION) {
            return DecodeResult.VersionMismatch(version, VERSION)
        }
        val msgType = buf.short
        val payloadLen = buf.int
        val expectedCrc = buf.int
        if (payloadLen < 0 || bytes.size < HEADER_SIZE + payloadLen) {
            return DecodeResult.Truncated(bytes.size)
        }
        val payload = ByteArray(payloadLen)
        buf.get(payload)
        val actualCrc = crc32(payload)
        if (actualCrc != expectedCrc) {
            return DecodeResult.ChecksumMismatch(expectedCrc, actualCrc)
        }
        return DecodeResult.Ok(Packet(version, msgType, payload))
    }
}
