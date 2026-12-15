package com.mrspidy32.flaregate.tunnel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflaredMetricsParserTest {

    @Test
    fun `parses quic cloudflared prometheus metrics accurately`() {
        val sample = """
            # HELP cloudflared_tunnel_total_requests Total requests proxied
            cloudflared_tunnel_concurrent_requests_per_tunnel 2
            cloudflared_tunnel_ha_connections 1
            cloudflared_tunnel_request_errors 1
            cloudflared_tunnel_server_locations{connection_id="0",edge_location="maa01"} 1
            cloudflared_tunnel_total_requests 25
            quic_client_receive_bytes{conn_index="0"} 12400
            quic_client_sent_bytes{conn_index="0"} 48600
            quic_client_smoothed_rtt{conn_index="0"} 18
        """.trimIndent()

        val parsed = CloudflaredMetricsParser.parsePrometheus(sample)
        assertEquals("maa01", parsed.edgeLocation)
        assertEquals("quic", parsed.protocol)
        assertEquals(1, parsed.haConnections)
        assertEquals(25L, parsed.totalRequests)
        assertEquals(1L, parsed.requestErrors)
        assertEquals(2, parsed.concurrentRequests)
        assertEquals(18, parsed.smoothedRttMs)
        assertEquals(12400L, parsed.rxBytes)
        assertEquals(48600L, parsed.txBytes)
        assertEquals(61000L, parsed.totalBytes)
        assertEquals(4.0, parsed.errorRatePercent, 0.001)
        assertFalse(parsed.isUidTrafficFallback)
    }

    @Test
    fun `falls back to uid byte deltas in http2 mode without quic metrics`() {
        val sample = """
            cloudflared_tunnel_ha_connections 2
            cloudflared_tunnel_request_errors 0
            cloudflared_tunnel_server_locations{connection_id="0",edge_location="ams19"} 1
            cloudflared_tunnel_total_requests 10
        """.trimIndent()

        val parsed = CloudflaredMetricsParser.parsePrometheus(
            metricsBody = sample,
            fallbackProtocol = "http2",
            uidDeltaRxBytes = 2048L,
            uidDeltaTxBytes = 1024L,
        )
        assertEquals("ams19", parsed.edgeLocation)
        assertEquals("http2", parsed.protocol)
        assertEquals(2, parsed.haConnections)
        assertNull(parsed.smoothedRttMs)
        assertEquals(3072L, parsed.totalBytes)
        assertTrue(parsed.isUidTrafficFallback)
    }

    @Test
    fun `extracts metrics endpoint edge location and protocol from log lines`() {
        assertEquals(
            "127.0.0.1:20241",
            CloudflaredMetricsParser.parseMetricsHostPort(
                "2026-12-14T06:12:30Z INF Starting metrics server on 127.0.0.1:20241/metrics",
            ),
        )
        val reg = "2026-12-14T06:12:31Z INF Registered tunnel connection connIndex=0 event=0 ip=::1 location=maa01 protocol=quic"
        assertEquals("maa01", CloudflaredMetricsParser.parseEdgeLocationFromLog(reg))
        assertEquals("quic", CloudflaredMetricsParser.parseProtocolFromLog(reg))
    }
}
