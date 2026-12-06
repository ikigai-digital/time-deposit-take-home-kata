package org.ikigaidigital.observability

import io.micrometer.core.instrument.Gauge
import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.binder.MeterBinder
import org.ikigaidigital.repository.postgres.PostgresDepositClaimRepository
import org.ikigaidigital.repository.postgres.PostgresInterestJobRepository
import org.ikigaidigital.repository.postgres.PostgresTimeDepositRepository
import org.ikigaidigital.domain.ClaimStatus
import org.ikigaidigital.domain.JobStatus
import org.springframework.stereotype.Component

@Component
class InterestPaymentMetrics(
    private val jobs: PostgresInterestJobRepository,
    private val claims: PostgresDepositClaimRepository,
    private val deposits: PostgresTimeDepositRepository,
) : MeterBinder {
    override fun bindTo(registry: MeterRegistry) {
        for (status in JobStatus.entries) {
            Gauge.builder("interest.payment.jobs", jobs) { it.countByStatus(status).toDouble() }
                .tag("status", status.name)
                .register(registry)
        }

        for (status in ClaimStatus.entries) {
            Gauge.builder("interest.payment.claims", claims) { it.countByStatus(status).toDouble() }
                .tag("status", status.name)
                .register(registry)
        }

        Gauge.builder("interest.payment.claims.expired", claims) { it.countExpired().toDouble() }
            .register(registry)
        Gauge.builder("interest.payment.deposits.unresolved", deposits) { it.countUnresolved().toDouble() }
            .register(registry)
    }
}
