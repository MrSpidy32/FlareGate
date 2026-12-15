package com.mrspidy32.flaregate.tunnel

import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelProtocol
import com.mrspidy32.flaregate.model.TunnelSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class CloudflaredParserTest {

    @Test
    fun `parseQuickTunnelUrl extracts trycloudflare url from banner lines`() {
        val logLine = "2026-12-14T04:15:00Z INF |  https://solar-meadow-flare-demo.trycloudflare.com  |"
        assertEquals(
            "https://solar-meadow-flare-demo.trycloudflare.com",
            CloudflaredParser.parseQuickTunnelUrl(logLine),
        )
    }

    @Test
    fun `parseQuickTunnelUrl returns null for non-tunnel urls`() {
        assertNull(CloudflaredParser.parseQuickTunnelUrl("INF Connecting to https://api.trycloudflare.com"))
        assertNull(CloudflaredParser.parseQuickTunnelUrl("INF Starting tunnel"))
    }

    @Test
    fun `isTunnelConnectedLog detects edge registration messages`() {
        assertTrue(
            CloudflaredParser.isTunnelConnectedLog(
                "2026-12-14T04:15:01Z INF Registered tunnel connection connIndex=0 connection=abc-123 location=sin01",
            ),
        )
        assertFalse(CloudflaredParser.isTunnelConnectedLog("INF Requesting new quick Tunnel on trycloudflare.com..."))
    }

    @Test
    fun `parseTokenInfo decodes valid cloudflare tunnel token`() {
        val json = """{"a":"acc123tag","t":"11111111-2222-3333-4444-555555555555","s":"c2VjcmV0"}"""
        val token = Base64.getEncoder().encodeToString(json.toByteArray(StandardCharsets.UTF_8))

        val parsed = CloudflaredParser.parseTokenInfo("  $token \n ").getOrThrow()
        assertEquals("acc123tag", parsed.accountTag)
        assertEquals("11111111-2222-3333-4444-555555555555", parsed.tunnelId)
    }

    @Test
    fun `parseTokenInfo rejects invalid or incomplete tokens`() {
        assertTrue(CloudflaredParser.parseTokenInfo("").isFailure)
        assertTrue(CloudflaredParser.parseTokenInfo("not-base64-!!!").isFailure)

        val incomplete = Base64.getEncoder().encodeToString("""{"a":"only-account"}""".toByteArray())
        assertTrue(CloudflaredParser.parseTokenInfo(incomplete).isFailure)
    }

    @Test
    fun `normalizeTargetUrl handles ports hosts and schemes`() {
        assertEquals("http://127.0.0.1:8080", CloudflaredParser.normalizeTargetUrl(""))
        assertEquals("http://127.0.0.1:3000", CloudflaredParser.normalizeTargetUrl("3000"))
        assertEquals("http://localhost:5173", CloudflaredParser.normalizeTargetUrl("localhost:5173"))
        assertEquals("https://192.168.1.10:8443", CloudflaredParser.normalizeTargetUrl("https://192.168.1.10:8443"))
    }

    @Test
    fun `buildCommandArgs constructs quick url, hello world, and token commands`() {
        val bin = "/data/app/lib/arm64/libcloudflared.so"

        val quickArgs = CloudflaredParser.buildCommandArgs(
            bin,
            TunnelSettings(
                mode = TunnelMode.QUICK,
                localTargetUrl = "9000",
                originMode = LocalOriginMode.LOCAL_URL,
                protocol = TunnelProtocol.HTTP2,
            ),
        )
        assertEquals(
            listOf(bin, "tunnel", "--no-autoupdate", "--protocol", "http2", "--url", "http://127.0.0.1:9000"),
            quickArgs,
        )

        val demoArgs = CloudflaredParser.buildCommandArgs(
            bin,
            TunnelSettings(
                mode = TunnelMode.QUICK,
                originMode = LocalOriginMode.HELLO_WORLD,
                protocol = TunnelProtocol.AUTO,
            ),
        )
        assertEquals(
            listOf(bin, "tunnel", "--no-autoupdate", "--protocol", "auto", "--hello-world"),
            demoArgs,
        )

        val tokenArgs = CloudflaredParser.buildCommandArgs(
            bin,
            TunnelSettings(
                mode = TunnelMode.TOKEN,
                cfToken = " eyJ0ZXN0IjoxfQ== ",
                protocol = TunnelProtocol.QUIC,
            ),
        )
        assertEquals(
            listOf(bin, "tunnel", "--no-autoupdate", "--protocol", "quic", "run", "--token", "eyJ0ZXN0IjoxfQ=="),
            tokenArgs,
        )
    }

    @Test
    fun `extractFriendlyError maps common cloudflared errors`() {
        assertTrue(
            CloudflaredParser.extractFriendlyError(
                listOf("ERR Provided Tunnel token is not valid"),
                1,
            ).contains("Invalid Cloudflare tunnel token"),
        )
        assertTrue(
            CloudflaredParser.extractFriendlyError(
                listOf("failed to request quick Tunnel: timeout"),
                1,
            ).contains("Quick Tunnel API"),
        )
    }
}
