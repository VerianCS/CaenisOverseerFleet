package com.enderstorage.overseer.detector

import com.enderstorage.sentinel.dto.BlockBreakTelemetry
import com.enderstorage.overseer.entity.*
import com.enderstorage.overseer.fleet.FleetService
import org.springframework.stereotype.Component
import java.util.UUID
import kotlin.math.ceil

@Component
class FastMiningDetector(private val fleet: FleetService) {
    private class Dig(val at: Long, val observed: Int, val theoretical: Double)
    // shortcut: in memory for the 4096 most recent players, so a restart forgets partial runs; persist it if the core is ever replicated.
    private val runs = object : LinkedHashMap<Pair<String,UUID>,ArrayDeque<Dig>>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String,UUID>,ArrayDeque<Dig>>) = size > 4096
    }

    fun evaluate(t: BlockBreakTelemetry): AnomalyAlert? {
        val delta = t.breakDeltaMs ?: return null
        if (!t.timingReliable || t.gameMode != "SURVIVAL" || delta < 0) return null
        val hardness = MinecraftMechanicsRegistry.getHardness(t.blockType)
        if (hardness <= 0) return null
        var speed = MinecraftMechanicsRegistry.getToolMultiplier(t.toolUsed).toDouble()
        if (speed > 1 && t.toolEfficiencyLevel > 0) speed += t.toolEfficiencyLevel.toDouble() * t.toolEfficiencyLevel + 1
        speed *= 1 + 0.2 * t.hasteLevel
        speed *= when(t.fatigueLevel) { 0 -> 1.0; 1 -> 0.3; 2 -> 0.09; 3 -> 0.0027; else -> 0.00081 }
        if (t.underwater && !t.aquaAffinity) speed /= 5
        if (!t.onGround) speed /= 5
        val damage = speed / hardness / (if(t.canHarvest) 30 else 100)
        if (damage >= 1) return null
        val native = t.nativeBreakSpeed?.takeIf { it.isFinite() && it > 0 }
        if (native != null && native >= 1) return null
        val theoretical = minOf(ceil(1 / damage) * 50, native?.let { ceil(1 / it) * 50 } ?: Double.MAX_VALUE)
        val tolerance = fleet.get(t.instanceId).configuration.jitterMs
        if (theoretical <= tolerance + 50) return evaluateRun(t, Dig(t.timestampMs, delta, theoretical))
        if (delta >= theoretical - tolerance) return null
        val ratio = delta / theoretical
        return alert(t, when { ratio < .35 -> Severity.CRITICAL; ratio < .6 -> Severity.HIGH; else -> Severity.MEDIUM },
            "Observed ${delta}ms; theoretical ${theoretical.toLong()}ms; tolerance ${tolerance}ms. Timing begins at block damage.")
    }

    /** One quick dig is within network jitter; over twenty, early and late packets cancel out and a speed-up does not. */
    private fun evaluateRun(t: BlockBreakTelemetry, dig: Dig): AnomalyAlert? = synchronized(runs) {
        val run = runs.getOrPut(t.instanceId to t.playerId) { ArrayDeque() }
        run.removeAll { it.at < dig.at - 900_000 }
        run.addLast(dig)
        if (run.size < 20) return null
        val observed = run.sumOf { it.observed }
        val theoretical = run.sumOf { it.theoretical }
        val ratio = observed / theoretical
        if (ratio >= .8) { run.removeFirst(); return null }
        run.clear()
        // Never CRITICAL: a statistical run must not trigger automated containment.
        alert(t, if (ratio < .6) Severity.HIGH else Severity.MEDIUM,
            "20 quick digs took ${observed}ms; theoretical ${theoretical.toLong()}ms. Each is too short to judge alone.")
    }

    private fun alert(t: BlockBreakTelemetry, severity: Severity, diagnostic: String) = AnomalyAlert(
        playerId=t.playerId,playerName=t.playerName,instanceId=t.instanceId,
        alertType=AlertType.FAST_MINING_TEMPORAL_BREACH,severity=severity,diagnosticData=diagnostic,
        world=t.world,x=t.x,y=t.y,z=t.z
    )
}
