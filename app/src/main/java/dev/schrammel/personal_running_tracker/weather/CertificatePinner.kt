package dev.schrammel.personal_running_tracker.weather

import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Pins api.open-meteo.com's leaf certificate to prevent MITM even if a rogue CA
 * is trusted by the system store.
 *
 * To obtain the current SPKI SHA-256 pin for api.open-meteo.com:
 *   echo -n | openssl s_client -connect api.open-meteo.com:443 2>/dev/null \
 *     | openssl x509 -pubkey -noout \
 *     | openssl pkey -pubin -outform der \
 *     | openssl dgst -sha256 -binary | base64
 *
 * Replace the placeholder below with the resulting base64 string, then the
 * pin is enforced on every weather request.
 */
object CertificatePinner {
    // BASE64-encoded SHA-256 of api.open-meteo.com's leaf certificate SPKI.
    // Obtain via the openssl command above and paste the result here.
    private const val PINNED_SHA256 = "REPLACE_WITH_ACTUAL_OPEN_METEO_SPKI_SHA256_BASE64"

    private val hostname = "api.open-meteo.com"

    /** Installs certificate pinning on [connection] if a pin is configured. */
    fun installOn(connection: HttpsURLConnection) {
        if (PINNED_SHA256 == "REPLACE_WITH_ACTUAL_OPEN_METEO_SPKI_SHA256_BASE64") return
        val context = SSLContext.getInstance("TLS")
        context.init(
            null,
            arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {}
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                    if (chain.isEmpty()) throw java.security.cert.CertificateException("Empty certificate chain")
                    for (cert in chain) {
                        if (matchesPin(cert)) return
                    }
                    throw java.security.cert.CertificateException("Certificate pin mismatch for $hostname")
                }
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }),
            SecureRandom(),
        )
        connection.sslSocketFactory = context.socketFactory
        connection.hostnameVerifier = object : HostnameVerifier {
            override fun verify(hostname: String, session: javax.net.ssl.SSLSession): Boolean {
                return hostname == this@CertificatePinner.hostname
            }
        }
    }

    private fun matchesPin(cert: X509Certificate): Boolean {
        val spki = cert.publicKey.encoded
        if (spki.isEmpty()) return false
        val digest = MessageDigest.getInstance("SHA-256").digest(spki)
        val pin = Base64.encodeToString(digest, Base64.DEFAULT).trim()
        return pin == PINNED_SHA256
    }
}
