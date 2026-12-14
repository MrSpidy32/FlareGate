package com.mrspidy32.flaregate.tunnel

import android.content.Context
import android.net.ConnectivityManager
import android.util.Base64
import java.io.File
import java.net.Inet6Address
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

object AndroidNetworkEnv {

    private val fallbackDnsServers = listOf("1.1.1.1:53", "1.0.0.1:53", "8.8.8.8:53")

    fun resolveDnsServers(context: Context): String {
        val discovered = linkedSetOf<String>()
        try {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val linkProps = cm?.getLinkProperties(cm.activeNetwork)
            linkProps?.dnsServers?.forEach { addr ->
                val host = addr.hostAddress ?: return@forEach
                val cleanHost = host.substringBefore('%')
                val formatted = if (addr is Inet6Address) "[$cleanHost]:53" else "$cleanHost:53"
                discovered += formatted
            }
        } catch (_: Throwable) {
            // Fall back to public resolvers below.
        }
        discovered.addAll(fallbackDnsServers)
        return discovered.joinToString(",")
    }

    /**
     * Exports Android's trusted X.509 CAs to a PEM file so Go's crypto/x509 can verify TLS on Android 8-16.
     */
    fun ensureCaBundleFile(context: Context): File? {
        val outFile = File(context.filesDir, "cacerts.pem")
        if (outFile.exists() && outFile.length() > 4096) {
            return outFile
        }
        return try {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            val certs = tmf.trustManagers
                .filterIsInstance<X509TrustManager>()
                .flatMap { it.acceptedIssuers.toList() }
                .distinctBy { it.encoded.contentHashCode() }

            if (certs.isEmpty()) return null

            val pem = buildString {
                for (cert: X509Certificate in certs) {
                    val b64 = Base64.encodeToString(cert.encoded, Base64.NO_WRAP)
                    append("-----BEGIN CERTIFICATE-----\n")
                    b64.chunked(64).forEach { line ->
                        append(line).append('\n')
                    }
                    append("-----END CERTIFICATE-----\n")
                }
            }
            outFile.writeText(pem)
            outFile
        } catch (_: Throwable) {
            null
        }
    }
}
