package org.ikigaidigital.configuration

import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("interest-payment.worker")
data class WorkerProperties(
    val enabled: Boolean = true,
    val batchSize: Int,
    val concurrency: Int,
    val pollingInterval: Duration,
    val maxAttempts: Int,
    val initialRetryDelay: Duration,
    val maxRetryDelay: Duration,
    val leaseDuration: Duration,
) {
    init {
        require(batchSize > 0) { "batchSize must be positive" }
        require(concurrency > 0) { "concurrency must be positive" }
        require(maxAttempts > 0) { "maxAttempts must be positive" }
        require(pollingInterval.toMillis() > 0) { "pollingInterval must be at least one millisecond" }
        require(initialRetryDelay.toMillis() > 0) { "initialRetryDelay must be at least one millisecond" }
        require(maxRetryDelay >= initialRetryDelay) { "maxRetryDelay must be at least initialRetryDelay" }
        require(leaseDuration.toMillis() > 0) { "leaseDuration must be at least one millisecond" }
    }
}
