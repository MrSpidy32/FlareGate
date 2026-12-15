package com.mrspidy32.flaregate.tunnel

import com.mrspidy32.flaregate.model.TunnelMetrics

/**
 * Parses Prometheus text exposition metrics exposed by cloudflared (`127.0.0.1:20241/metrics`)
 * and extracts immediate connection metadata from stdout log lines.
 */
object CloudflaredMetricsParser {

    private val metricsServerRegex =
        Regex("""Starting metrics server on\s+(127\.0\.0\.1:\d+)/metrics""")
    private val edgeLocationLabelRegex =
        Regex("""edge_location="([^"]+)"""")
    private val registeredLocRegex =
        Regex("""location=([a-zA-Z0-9-]+)""")
    private val registeredProtocolRegex =
        Regex("""protocol=([a-zA-Z0-9-]+)""")
    private val initialProtocolRegex =
        Regex("""Initial protocol\s+([a-zA-Z0-9-]+)""", RegexOption.IGNORE_CASE)

    fun parseMetricsHostPort(logLine: String): String? =
        metricsServerRegex.find(logLine)?.groupValues?.getOrNull(1)

    fun parseEdgeLocationFromLog(logLine: String): String? =
        registeredLocRegex.find(logLine)?.groupValues?.getOrNull(1)

    fun parseProtocolFromLog(logLine: String): String? =
        registeredProtocolRegex.find(logLine)?.groupValues?.getOrNull(1)
            ?: initialProtocolRegex.find(logLine)?.groupValues?.getOrNull(1)

    fun parsePrometheus(
        metricsBody: String,
        fallbackEdgeLocation: String = "",
        fallbackProtocol: String = "",
        uidDeltaRxBytes: Long = 0L,
        uidDeltaTxBytes: Long = 0L,
        serverRequests: Long = 0L,
    ): TunnelMetrics {
        val edges = linkedSetOf<String>()
        var haConnections = 0
        var totalRequests = 0L
        var requestErrors = 0L
        var concurrentRequests = 0
        var quicRxBytes = 0L
        var quicTxBytes = 0L
        var rttSum = 0.0
        var rttCount = 0

        for (rawLine in metricsBody.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith('#')) continue

            val spaceIdx = line.lastIndexOf(' ')
            if (spaceIdx <= 0) continue
            val value = line.substring(spaceIdx + 1).trim().toDoubleOrNull() ?: continue
            val nameAndLabels = line.substring(0, spaceIdx)
            val metricName = nameAndLabels.substringBefore('{')

            when (metricName) {
                "cloudflared_tunnel_server_locations" -> {
                    if (value > 0.0) {
                        val loc = edgeLocationLabelRegex.find(nameAndLabels)?.groupValues?.getOrNull(1)
                        if (!loc.isNullOrBlank()) edges += loc
                    }
                }

                "cloudflared_tunnel_ha_connections" -> haConnections = value.toInt().coerceAtLeast(0)
                "cloudflared_tunnel_total_requests" -> totalRequests = value.toLong().coerceAtLeast(0L)
                "cloudflared_tunnel_request_errors" -> requestErrors = value.toLong().coerceAtLeast(0L)
                "cloudflared_tunnel_concurrent_requests_per_tunnel" ->
                    concurrentRequests = value.toInt().coerceAtLeast(0)

                "quic_client_receive_bytes" -> quicRxBytes += value.toLong().coerceAtLeast(0L)
                "quic_client_sent_bytes" -> quicTxBytes += value.toLong().coerceAtLeast(0L)
                "quic_client_smoothed_rtt" -> {
                    if (value > 0.0) {
                        rttSum += value
                        rttCount++
                    }
                }
            }
        }

        val hasQuicBytes = (quicRxBytes + quicTxBytes) > 0L
        val rx = if (hasQuicBytes) quicRxBytes else uidDeltaRxBytes.coerceAtLeast(0L)
        val tx = if (hasQuicBytes) quicTxBytes else uidDeltaTxBytes.coerceAtLeast(0L)
        val resolvedEdge = if (edges.isNotEmpty()) edges.joinToString(", ") else fallbackEdgeLocation
        val resolvedProtocol = when {
            fallbackProtocol.isNotBlank() -> fallbackProtocol
            hasQuicBytes -> "quic"
            haConnections > 0 -> "http2"
            else -> ""
        }

        return TunnelMetrics(
            edgeLocation = resolvedEdge,
            protocol = resolvedProtocol,
            haConnections = haConnections,
            totalRequests = maxOf(totalRequests, serverRequests),
            requestErrors = requestErrors,
            concurrentRequests = concurrentRequests,
            smoothedRttMs = if (rttCount > 0) (rttSum / rttCount).toInt() else null,
            rxBytes = rx,
            txBytes = tx,
            serverRequests = serverRequests,
            isUidTrafficFallback = !hasQuicBytes && (rx + tx) > 0L,
        )
    }
}
