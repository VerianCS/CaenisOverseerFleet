package com.enderstorage.overseer.detector

import com.enderstorage.overseer.entity.AlertType
import com.enderstorage.overseer.entity.BaselineModel
import com.enderstorage.overseer.entity.BaselineModelId
import com.enderstorage.overseer.entity.Severity
import com.enderstorage.overseer.repository.AnomalyAlertRepository
import com.enderstorage.overseer.repository.BaselineModelRepository
import com.enderstorage.overseer.repository.MiningEventRepository
import com.enderstorage.sentinel.dto.BlockBreakTelemetry
import org.mockito.ArgumentMatchers
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Instant
import java.util.Optional
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class XrayDetectorTest {
    private val player = UUID.randomUUID()
    private val at = Instant.parse("2026-10-01T12:00:00Z")
    private val events = mock(MiningEventRepository::class.java)
    private val baselines = mock(BaselineModelRepository::class.java)
    private val alerts = mock(AnomalyAlertRepository::class.java)
    private val detector = XrayDetector(events, baselines, alerts)

    // Mockito matchers return null; the unchecked cast keeps Kotlin from null-checking it at the call site.
    @Suppress("UNCHECKED_CAST")
    private fun <T> anyOf(type: Class<T>): T { ArgumentMatchers.any(type); return null as T }

    private fun window(finds: Long, digs: Long) {
        `when`(events.countHiddenFinds(player, "srv", "world", at.minusSeconds(900), at)).thenReturn(finds)
        `when`(events.sumDigs(player, "srv", "world", at.minusSeconds(900), at)).thenReturn(digs)
    }

    private fun breakOf(block: String = "DIAMOND_ORE", topologyKnown: Boolean = true, hidden: Boolean = true) = BlockBreakTelemetry(
        playerId = player, playerName = "Steve", timestampMs = at.toEpochMilli(), world = "world", x = 1, y = -50, z = 2,
        blockType = block, isExposedToAirOrCave = !hidden, instanceId = "srv", topologyKnown = topologyKnown, hiddenFind = hidden)

    @Test
    fun `digging straight to hidden ore alerts, more strongly with more evidence`() {
        window(finds = 8, digs = 120)
        val alert = detector.evaluate(breakOf())!!
        assertEquals(AlertType.TOPOLOGICAL_OCCLUSION_XRAY, alert.alertType)
        assertEquals(Severity.MEDIUM, alert.severity)
        window(finds = 20, digs = 460)                                 // the simulated x-ray pace, 1 per 23
        assertEquals(Severity.HIGH, detector.evaluate(breakOf())!!.severity)
    }

    @Test
    fun `honest strip-mining does not alert, even on the luckiest simulated run`() {
        window(finds = 4, digs = 800)
        assertNull(detector.evaluate(breakOf()))
        window(finds = 8, digs = 800)
        assertNull(detector.evaluate(breakOf()))
    }

    @Test
    fun `insufficient or unusable evidence never alerts`() {
        window(finds = 4, digs = 10)
        assertNull(detector.evaluate(breakOf()))                       // fewer than 5 finds
        window(finds = 20, digs = 460)
        assertNull(detector.evaluate(breakOf(hidden = false)))         // cave ore, vein remainder, or an older agent
        assertNull(detector.evaluate(breakOf(block = "COAL_ORE")))     // not a valuable ore
        assertNull(detector.evaluate(breakOf(topologyKnown = false)))  // neighbour chunk was not loaded
    }

    @Test
    fun `a trained baseline allows a player's own higher rate`() {
        window(finds = 8, digs = 120)
        `when`(baselines.findById(BaselineModelId("srv", player, "world")))
            .thenReturn(Optional.of(BaselineModel("srv", player, "world", samples = 5000, occluded = 100)))
        assertNull(detector.evaluate(breakOf()))
        // Rows trained before digs were recorded hold ore counts and must not loosen or tighten anything.
        `when`(baselines.findById(BaselineModelId("srv", player, "world")))
            .thenReturn(Optional.of(BaselineModel("srv", player, "world", samples = 2000, occluded = 0)))
        assertEquals(Severity.MEDIUM, detector.evaluate(breakOf())?.severity)
    }

    @Test
    fun `two-minute cooldown suppresses repeat alerts`() {
        window(finds = 20, digs = 460)
        `when`(alerts.countByInstanceIdAndPlayerIdAndAlertTypeAndCreatedAtAfter(anyOf(String::class.java), anyOf(UUID::class.java),
            anyOf(AlertType::class.java), anyOf(Instant::class.java))).thenReturn(1L)
        assertNull(detector.evaluate(breakOf()))
    }
}
