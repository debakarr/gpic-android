package com.gpic.android.data.api

import kotlin.random.Random

/**
 * Port of gphotos/retry.py
 */
data class RetryConfig(
    val maxRetries: Int = 3,
    val initialDelayMs: Long = 1000,
    val maxDelayMs: Long = 30_000,
    val backoffFactor: Double = 2.0,
)

fun calculateBackoff(attempt: Int, config: RetryConfig): Long {
    var delay = config.initialDelayMs * Math.pow(config.backoffFactor, attempt.toDouble())
    delay = minOf(delay, config.maxDelayMs.toDouble())
    val jitter = Random.nextDouble(0.0, delay * 0.1)
    return (delay + jitter).toLong()
}

fun shouldRetry(statusCode: Int): Boolean = statusCode >= 500 || statusCode == 429

/** Fallback HTTP 429 wait schedule from `gpic-core` (`core-v1`): 10s, 20s, 40s, 60s. */
internal val QUOTA_WAITS_MS = longArrayOf(10_000L, 20_000L, 40_000L, 60_000L)

/**
 * Wait duration in milliseconds for HTTP 429 rate-limit responses.
 * Uses integer `Retry-After` seconds when valid and `> 0`, otherwise falls back to
 * [QUOTA_WAITS_MS] indexed by 1-based [quotaHit] (capped at 60s).
 */
fun rateLimitDelayMs(quotaHit: Int, retryAfterHeader: String?): Long {
    val parsedSec = retryAfterHeader?.trim()?.toLongOrNull()
    if (parsedSec != null && parsedSec > 0L) {
        return parsedSec * 1000L
    }
    val idx = (quotaHit - 1).coerceIn(0, QUOTA_WAITS_MS.lastIndex)
    return QUOTA_WAITS_MS[idx]
}
