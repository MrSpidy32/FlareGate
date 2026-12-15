package com.mrspidy32.flaregate.tunnel

import com.mrspidy32.flaregate.model.LocalOriginMode
import com.mrspidy32.flaregate.model.TunnelMode
import com.mrspidy32.flaregate.model.TunnelSettings
import com.mrspidy32.flaregate.model.TunnelTokenInfo
import java.nio.charset.StandardCharsets
import java.util.Base64

object CloudflaredParser {

    private val quickTunnelUrlRegex =
        Regex("""https://([a-zA-Z0-9-]+)\.trycloudflare\.com""")

    private val reservedQuickSubdomains = setOf("api", "www")

    private val registeredConnectionRegex =
        Regex("""Registered tunnel connection|Connection\s+[a-f0-9-]+\s+registered""", RegexOption.IGNORE_CASE)

    private val accountTagJsonRegex = Regex(""""a"\s*:\s*"([^"]+)"""")
    private val tunnelIdJsonRegex = Regex(""""t"\s*:\s*"([^"]+)"""")
    private val tunnelSecretJsonRegex = Regex(""""s"\s*:\s*"([^"]+)"""")

    fun parseQuickTunnelUrl(line: String): String? =
        quickTunnelUrlRegex.findAll(line)
            .firstOrNull { match ->
                val subdomain = match.groupValues.getOrNull(1)?.lowercase().orEmpty()
                subdomain.isNotEmpty() && subdomain !in reservedQuickSubdomains
            }
            ?.value

    fun isTunnelConnectedLog(line: String): Boolean =
        registeredConnectionRegex.containsMatchIn(line)

    /**
     * Validates and extracts metadata from a Base64-encoded Cloudflare Tunnel Token (`{"a":...,"t":...,"s":...}`).
     */
    fun parseTokenInfo(rawToken: String): Result<TunnelTokenInfo> {
        val cleaned = rawToken.trim().replace("\\s+".toRegex(), "")
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Cloudflare tunnel token cannot be empty."))
        }

        val decodedJson = decodeBase64Flexible(cleaned)
            ?: return Result.failure(IllegalArgumentException("Invalid token format: expected Base64 tunnel token from Cloudflare Zero Trust."))

        val accountTag = accountTagJsonRegex.find(decodedJson)?.groupValues?.get(1).orEmpty()
        val tunnelId = tunnelIdJsonRegex.find(decodedJson)?.groupValues?.get(1).orEmpty()
        val secret = tunnelSecretJsonRegex.find(decodedJson)?.groupValues?.get(1).orEmpty()

        if (accountTag.isBlank() || tunnelId.isBlank() || secret.isBlank()) {
            return Result.failure(IllegalArgumentException("Token is missing required Cloudflare tunnel credentials."))
        }

        return Result.success(TunnelTokenInfo(accountTag = accountTag, tunnelId = tunnelId))
    }

    private fun decodeBase64Flexible(input: String): String? {
        val decoders = listOf(
            Base64.getDecoder(),
            Base64.getUrlDecoder(),
        )
        for (decoder in decoders) {
            try {
                val bytes = decoder.decode(input)
                val text = String(bytes, StandardCharsets.UTF_8)
                if (text.trimStart().startsWith("{")) {
                    return text
                }
            } catch (_: IllegalArgumentException) {
                // Try next Base64 variant.
            }
        }
        return null
    }

    fun normalizeTargetUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return TunnelSettings.DEFAULT_LOCAL_TARGET_URL
        if (trimmed.all { it.isDigit() }) {
            return "http://127.0.0.1:$trimmed"
        }
        if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true) ||
            trimmed.startsWith("tcp://", ignoreCase = true)
        ) {
            return trimmed
        }
        return "http://$trimmed"
    }

    fun normalizeOptionalPublicUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun buildCommandArgs(
        binaryPath: String,
        settings: TunnelSettings,
        overrideLocalOriginUrl: String? = null,
    ): List<String> {
        val args = mutableListOf(
            binaryPath,
            "tunnel",
            "--no-autoupdate",
            "--protocol",
            settings.protocol.cliFlag,
        )

        when (settings.mode) {
            TunnelMode.QUICK -> {
                if (settings.originMode == LocalOriginMode.HELLO_WORLD) {
                    args += "--hello-world"
                } else {
                    val target = overrideLocalOriginUrl?.takeIf { it.isNotBlank() }
                        ?: normalizeTargetUrl(settings.localTargetUrl)
                    args += "--url"
                    args += target
                }
            }

            TunnelMode.TOKEN -> {
                val cleanToken = settings.cfToken.trim().replace("\\s+".toRegex(), "")
                args += "run"
                args += "--token"
                args += cleanToken
            }
        }
        return args
    }

    fun extractFriendlyError(recentLines: List<String>, exitCode: Int): String {
        val joined = recentLines.joinToString("\n")
        return when {
            joined.contains("Provided Tunnel token is not valid", ignoreCase = true) ||
                joined.contains("failed to parse tunnel token", ignoreCase = true) ->
                "Invalid Cloudflare tunnel token. Check the token in Zero Trust and try again."

            joined.contains("failed to request quick Tunnel", ignoreCase = true) ||
                joined.contains("api.trycloudflare.com", ignoreCase = true) ->
                "Could not reach Cloudflare Quick Tunnel API. Check your internet connection."

            joined.contains("connection refused", ignoreCase = true) &&
                joined.contains(":53", ignoreCase = true) ->
                "DNS lookup failed on device network. Try switching DNS or protocol (HTTP/2)."

            joined.contains("ERR", ignoreCase = true) -> {
                val lastErr = recentLines.lastOrNull { it.contains("ERR", ignoreCase = true) }
                    ?.substringAfter("ERR", missingDelimiterValue = "")
                    ?.trim()
                    ?.take(140)
                    .orEmpty()
                if (lastErr.isNotBlank()) lastErr else "Tunnel stopped unexpectedly (exit code $exitCode)."
            }

            else -> "Tunnel stopped unexpectedly (exit code $exitCode)."
        }
    }
}
