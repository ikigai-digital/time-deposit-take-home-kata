package org.ikigaidigital.interest

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class JobRequest(val requestedReferenceDate: LocalDate, val effectiveCutoffDate: LocalDate?)

data class JobReceipt(
    val operationId: UUID,
    val requestedReferenceDate: LocalDate,
    val effectiveCutoffDate: LocalDate?,
    val status: JobStatus,
)

data class InterestJob(
    val id: UUID,
    val requestedReferenceDate: LocalDate,
    val cutoffDate: LocalDate?,
    val status: JobStatus,
    val createdAt: Instant,
    val completedAt: Instant?,
    val scopeMaxDepositId: Int?,
)

enum class JobStatus {
    PENDING, PROCESSING, COMPLETED, COMPLETED_WITH_FAILURES, FAILED,
}
