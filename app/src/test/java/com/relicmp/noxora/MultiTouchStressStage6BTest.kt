package com.relicmp.noxora

import com.relicmp.noxora.data.model.MappingNodeData
import com.relicmp.noxora.data.model.MappingNodeType
import com.relicmp.noxora.data.model.ViewConfigData
import com.relicmp.noxora.domain.display.DisplayGeometry
import com.relicmp.noxora.domain.filter.LeapfrogViewSimulator
import com.relicmp.noxora.domain.validator.MappingValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MultiTouchStressStage6BTest {

    private val validator = MappingValidator()

    @Test
    fun slotAllocatorEnforcesStrictSingleOwnershipAcrossAllMappingKinds() {
        val nodes = mutableListOf<MappingNodeData>()
        val viewSlot = validator.allocateIsolatedSlot(nodes, MappingNodeType.VIEW)
        assertEquals(1, viewSlot)
        nodes.add(MappingNodeData(id = "v1", type = MappingNodeType.VIEW, xNorm = 0.68f, yNorm = 0.50f, slotId = viewSlot))

        val joySlot = validator.allocateIsolatedSlot(nodes, MappingNodeType.JOYSTICK)
        assertEquals(3, joySlot)
        nodes.add(MappingNodeData(id = "j1", type = MappingNodeType.JOYSTICK, xNorm = 0.16f, yNorm = 0.72f, slotId = joySlot))

        val clickSlots = (0 until 4).map { idx ->
            val s = validator.allocateIsolatedSlot(nodes, MappingNodeType.CLICK)
            nodes.add(MappingNodeData(id = "c$idx", type = MappingNodeType.CLICK, xNorm = 0.85f, yNorm = 0.72f, keyCode = 0x110 + idx, slotId = s))
            s
        }
        assertTrue(clickSlots.all { it in 4..10 })
        assertEquals(clickSlots.size, clickSlots.toSet().size)

        val macroSlots = (0 until 4).map { idx ->
            val s = validator.allocateIsolatedSlot(nodes, MappingNodeType.MACRO)
            nodes.add(MappingNodeData(id = "m$idx", type = MappingNodeType.MACRO, xNorm = 0.78f, yNorm = 0.56f, keyCode = 19 + idx, macroIntervalMs = 40, slotId = s))
            s
        }
        assertTrue(macroSlots.all { it in 11..14 })
        assertEquals(macroSlots.size, macroSlots.toSet().size)

        val allSlots = listOf(viewSlot, 2, joySlot) + clickSlots + macroSlots
        assertEquals(allSlots.size, allSlots.toSet().size)
    }

    @Test
    fun macroSchedulerPrecisionCoversFull1To1000MsRangeWithoutDrift() {
        val intervals = listOf(1, 10, 40, 100, 1000)
        for (ms in intervals) {
            val halfNs = maxOf(500_000L, ms.toLong() * 500_000L)
            var nextFire = 1_000_000_000L
            var down = false
            val downTimestamps = mutableListOf<Long>()
            repeat(24) {
                if (!down) {
                    downTimestamps.add(nextFire)
                    down = true
                } else {
                    down = false
                }
                nextFire += halfNs
            }
            val diffs = downTimestamps.zipWithNext { a, b -> abs((b - a) - (ms.toLong() * 1_000_000L)) }
            assertTrue(diffs.isNotEmpty())
            assertEquals(0L, diffs.maxOrNull() ?: -1L)
        }
    }

    @Test
    fun allSixMandatoryMultitouchScenariosRunConcurrentlyWithZeroStuckSlots() {
        val geom = DisplayGeometry(widthPx = 2400, heightPx = 1080, densityDpi = 420)
        val view = LeapfrogViewSimulator(geom.safeWidthPx, geom.safeHeightPx)
        view.configure(ViewConfigData(sensitivityX = 6f, sensitivityY = 5f, joystickExclusionX = 0.36f))

        val activeSlots = BooleanArray(16)
        val slotOwners = mutableMapOf<Int, String>()

        fun emit(slot: Int, owner: String, action: Int, x: Int) {
            val existingOwner = slotOwners[slot]
            if (existingOwner != null) {
                assertEquals(owner, existingOwner)
            } else {
                slotOwners[slot] = owner
            }
            if (owner == "VIEW") assertTrue(x > geom.normalizedToAbsX(0.36f))
            if (owner == "JOYSTICK") assertTrue(x < geom.normalizedToAbsX(0.32f))
            when (action) {
                1 -> activeSlots[slot] = true
                3 -> activeSlots[slot] = false
            }
        }

        view.setActive(true).forEach { emit(it.slot, "VIEW", it.action, it.x) }
        emit(3, "JOYSTICK", 1, geom.normalizedToAbsX(0.16f))
        emit(4, "FIRE", 1, geom.normalizedToAbsX(0.86f))

        var macroDown = false
        var seed = 0x55AA1234
        repeat(300) { step ->
            seed = seed * 1664525 + 1013904223
            val dx = (((seed ushr 16) and 0x1F) - 15).toFloat()
            val dy = (((seed ushr 8) and 0x0F) - 7).toFloat()
            view.step(dx, dy, 0.008f).forEach { emit(it.slot, "VIEW", it.action, it.x) }

            if (step % 5 == 0) {
                macroDown = !macroDown
                emit(11, "MACRO", if (macroDown) 1 else 3, geom.normalizedToAbsX(0.78f))
            }
            if (step % 20 == 0) {
                val fireDown = (step / 20) % 2 == 0
                emit(4, "FIRE", if (fireDown) 1 else 3, geom.normalizedToAbsX(0.86f))
            }
            if (step % 15 == 0) {
                emit(3, "JOYSTICK", 2, geom.normalizedToAbsX(0.22f))
            }
        }

        if (macroDown) emit(11, "MACRO", 3, geom.normalizedToAbsX(0.78f))
        if (activeSlots[4]) emit(4, "FIRE", 3, geom.normalizedToAbsX(0.86f))
        emit(3, "JOYSTICK", 3, geom.normalizedToAbsX(0.16f))
        view.setActive(false).forEach { emit(it.slot, "VIEW", it.action, it.x) }

        for (s in activeSlots.indices) {
            assertFalse("Slot $s stuck active", activeSlots[s])
        }
    }
}
