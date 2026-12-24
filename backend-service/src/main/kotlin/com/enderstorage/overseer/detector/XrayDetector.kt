package com.enderstorage.overseer.detector

import com.enderstorage.sentinel.dto.BlockBreakTelemetry
import com.enderstorage.overseer.entity.*
import com.enderstorage.overseer.repository.AnomalyAlertRepository
import com.enderstorage.overseer.repository.BaselineModelRepository
import com.enderstorage.overseer.repository.MiningEventRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import java.time.Instant
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Flags players who reach hidden ore with far less digging than chance allows.
 * Simulated on 4,624 generated Paper 26.3 chunks: honest strip-mining needs 200-267 blocks per hidden vein (luckiest of
 * 120 runs: 100), digging straight to ore about 23.
 */
@Component
class XrayDetector(
    private val events: MiningEventRepository, private val baselines: BaselineModelRepository, private val alerts: AnomalyAlertRepository
) {
    fun evaluate(t: BlockBreakTelemetry): AnomalyAlert? {
        if (!t.hiddenFind || !t.topologyKnown || t.gameMode != "SURVIVAL" || !valuable(t.blockType)) return null
        val at = Instant.ofEpochMilli(t.timestampMs)
        val from = at.minusSeconds(900)
        val finds = events.countHiddenFinds(t.playerId,t.instanceId,t.world,from,at)
        if (finds < 5) return null
        val digs = events.sumDigs(t.playerId,t.instanceId,t.world,from,at)
        // A trained player's own rate, with a two-sigma margin, applies only when it is above the default.
        val own = baselines.findByIdOrNull(BaselineModelId(t.instanceId,t.playerId,t.world))?.takeIf { it.samples >= 1000 }
            ?.let { (it.occluded + 2 * sqrt(it.occluded.toDouble()) + 1) / it.samples } ?: 0.0
        val rate = maxOf(HONEST_RATE, own)
        val chance = chanceOfAtLeast(finds, digs * rate)
        if (chance >= 1e-4) return null
        if (alerts.countByInstanceIdAndPlayerIdAndAlertTypeAndCreatedAtAfter(t.instanceId,t.playerId,
            AlertType.TOPOLOGICAL_OCCLUSION_XRAY,Instant.now().minusSeconds(120)) > 0) return null
        return AnomalyAlert(playerId=t.playerId,playerName=t.playerName,instanceId=t.instanceId,
            alertType=AlertType.TOPOLOGICAL_OCCLUSION_XRAY,
            // Supporting evidence, never sufficient for automatic containment.
            severity=if (chance < 1e-6) Severity.HIGH else Severity.MEDIUM,
            diagnosticData="$finds hidden veins in $digs blocks dug (1 per ${digs / finds}); limit 1 per ${(1 / rate).toInt()}. Review the route before acting.",
            world=t.world,x=t.x,y=t.y,z=t.z)
    }
    private fun valuable(type: String) = type.endsWith("DIAMOND_ORE") || type.endsWith("GOLD_ORE") || type.endsWith("EMERALD_ORE") || type == "ANCIENT_DEBRIS"

    /** Poisson P(X >= count). */
    private fun chanceOfAtLeast(count: Long, mean: Double): Double {
        var term = exp(-mean)
        var below = 0.0
        for (i in 1..count) { below += term; term *= mean / i }
        return 1 - below
    }
    private companion object { const val HONEST_RATE = 1 / 100.0 }
}
