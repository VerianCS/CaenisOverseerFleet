package com.enderstorage.overseer.controller

import com.enderstorage.overseer.fleet.AuditService
import com.enderstorage.overseer.fleet.FleetService
import com.enderstorage.overseer.security.*
import com.enderstorage.overseer.entity.ReviewStatus
import com.enderstorage.overseer.entity.Severity
import com.enderstorage.overseer.repository.AnomalyAlertRepository
import com.enderstorage.overseer.repository.AuditEventRepository
import com.enderstorage.overseer.repository.MiningEventRepository
import com.enderstorage.overseer.service.LiveChanges
import org.springframework.data.repository.findByIdOrNull
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ResponseStatusException
import java.time.Instant

data class AlertReview(val status: ReviewStatus, val note: String? = null)

@RestController
@RequestMapping("/api/v1/deck")
class ObservationDeckController(
    private val events: MiningEventRepository, private val alerts: AnomalyAlertRepository, private val audit: AuditEventRepository,
    private val fleet: FleetService, private val secrets: Secrets, private val journal: AuditService, private val changes: LiveChanges
) {
    @GetMapping("/scopes")
    fun scopes() = fleet.all().map { mapOf("id" to it.id,"name" to it.name,"worlds" to (it.health?.worlds ?: emptyList<String>())) }
    @GetMapping("/map")
    fun map(@RequestParam instanceId: String, @RequestParam(defaultValue="world") world: String,
        @RequestParam minX: Int,@RequestParam maxX: Int,@RequestParam minZ: Int,@RequestParam maxZ: Int,
        @RequestParam(defaultValue="60") minutesBack: Int,@RequestParam(defaultValue="2000") limit: Int,
        @RequestParam(defaultValue="0") cellSize: Int,@AuthenticationPrincipal account: Account): List<Map<String,Any?>> {
        require(minX in -30000000..30000000 && maxX in minX..30000000 && minZ in -30000000..30000000 && maxZ in minZ..30000000)
        require(world.length in 1..64)
        val minutes = minutesBack.coerceIn(1,1440)
        val max = limit.coerceIn(1,2000)
        val rows = if(cellSize > 0) events.mapClusters(instanceId,world,minX,minZ,maxX,maxZ,minutes,max,cellSize.coerceIn(16,2048))
            else events.mapPoints(instanceId,world,minX,minZ,maxX,maxZ,minutes,max)
        return rows.map { row ->
            row.toMutableMap().also {
                if(account.role == Role.ANALYST && it["playerId"] != null) {
                    val alias = secrets.alias(it["playerId"].toString()); it["playerId"]=alias; it["playerName"]=alias
                }
            }
        }
    }
    @GetMapping("/alerts")
    fun alerts(@RequestParam(required=false) instanceId: String?,@RequestParam(required=false) status: ReviewStatus?,@RequestParam(defaultValue="") q: String,
        @RequestParam(defaultValue="50") limit: Int,@AuthenticationPrincipal account: Account): List<Map<String,Any?>> {
        // Analysts search only public diagnostics; their real UUID/name must not become a search oracle.
        return alerts.search(instanceId,status?.name,"%${q.take(100)}%",account.role != Role.ANALYST,limit.coerceIn(1,200)).map { row ->
                row.toMutableMap().also {
                    if(account.role == Role.ANALYST) {
                        val alias=secrets.alias(it["playerId"].toString()); it["playerId"]=alias; it["playerName"]=alias
                        // Notes are free text and may name the player.
                        it["reviewNote"]=null; it["reviewedBy"]=null
                    }
                }
            }
    }
    @PutMapping("/alerts/{id}/review")
    @PreAuthorize("hasAnyRole('SUPERADMIN','MODERATOR')")
    @Transactional
    fun review(@PathVariable id: Long,@RequestBody input: AlertReview,@AuthenticationPrincipal account: Account) {
        val note = input.note?.trim()?.takeIf { it.isNotEmpty() }
        require(note == null || (note.length <= 500 && '\u0000' !in note)) { "Review notes are limited to 500 characters" }
        val alert = alerts.findByIdOrNull(id) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND,"Alert not found")
        // Reopening clears the verdict; the audit log keeps who decided what.
        val open = input.status == ReviewStatus.OPEN
        alert.reviewStatus = input.status
        alert.reviewedBy = if(open) null else account.username
        alert.reviewedAt = if(open) null else Instant.now()
        alert.reviewNote = if(open) null else note
        journal.record(account.id.toString(),alert.instanceId,"ALERT_REVIEW","Alert $id: ${input.status}","SUCCEEDED",note ?: "")
        changes.changed("tactical")
    }
    @GetMapping("/stats")
    fun stats() = mapOf(
        "totalEventsLogged" to events.count(),
        "activeThreatsCount" to alerts.count(),
        "criticalThreatsCount" to alerts.countBySeverity(Severity.CRITICAL),
        "eventsPerSecond" to events.countByCreatedAtAfter(Instant.now().minusSeconds(60)) / 60.0,
        "automatedInterventions" to audit.countByActorAndOutcome("automation","SUCCEEDED"),
        "reviews" to alerts.reviewTotals()
    )
}
