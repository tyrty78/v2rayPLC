package com.v2ray.ang.trusttunnel

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

/**
 * JVM tests for the trust-store export fed to the TrustTunnel client via SSL_CERT_FILE
 * (TtCompanion.caBundlePem). The AndroidCAStore itself is device-only; here the same code
 * path runs against an in-memory JKS store holding a real X.509 certificate.
 */
class TtCaBundleTest {

    // Self-signed EC P-256 CA generated for this test (CN=TT Test CA).
    private val certPem = """
        -----BEGIN CERTIFICATE-----
        MIIBfzCCASWgAwIBAgIUO4GQ/PwDkjXaGTlK+tlYMMadx+cwCgYIKoZIzj0EAwIw
        FTETMBEGA1UEAwwKVFQgVGVzdCBDQTAeFw0yNjExMzAwNDI0MDlaFw0zNjExMjcw
        NDI0MDlaMBUxEzARBgNVBAMMClRUIFRlc3QgQ0EwWTATBgcqhkjOPQIBBggqhkjO
        PQMBBwNCAAS1vHMameKm99Hwg8/LXa9uyaa2HXuLYfom/qNVba+OgzT36pgxNB9u
        j0u8FEtUWjlZhJU+OxUJI0F9SqzaP3s+o1MwUTAdBgNVHQ4EFgQUwAGPSX66pByt
        1QuTuZfmqEKEYsMwHwYDVR0jBBgwFoAUwAGPSX66pByt1QuTuZfmqEKEYsMwDwYD
        VR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAgNIADBFAiEA3qq/g5Dx//60cUzeQp1W
        FBOB9dkgS4+gAQN3GYLtVIYCICRgbeUiabRfJzA+rq0dRkizqb2C/Nn5iXpO8HeB
        orEd
        -----END CERTIFICATE-----
    """.trimIndent()

    private fun certificate(): X509Certificate =
        CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certPem.toByteArray())) as X509Certificate

    private fun emptyStore(): KeyStore =
        KeyStore.getInstance("JKS").apply { load(null, null) }

    @Test
    fun exportsTrustedCertificateAsPem() {
        val store = emptyStore()
        store.setCertificateEntry("tt-test-ca", certificate())

        val bundle = TtCompanion.caBundlePem(store)

        assertTrue(bundle != null)
        assertEquals(1, Regex("-----BEGIN CERTIFICATE-----").findAll(bundle!!).count())
        assertEquals(1, Regex("-----END CERTIFICATE-----").findAll(bundle).count())
        // Same DER as the source certificate: strip headers/whitespace and compare bodies.
        val body = bundle.lines()
            .filter { !it.startsWith("-----") && it.isNotBlank() }
            .joinToString("")
        val sourceBody = certPem.lines()
            .filter { !it.startsWith("-----") && it.isNotBlank() }
            .joinToString("")
        assertEquals(sourceBody, body)
    }

    @Test
    fun exportsEveryTrustedEntry() {
        val store = emptyStore()
        store.setCertificateEntry("ca-a", certificate())
        store.setCertificateEntry("ca-b", certificate())

        val bundle = TtCompanion.caBundlePem(store)

        assertEquals(2, Regex("-----BEGIN CERTIFICATE-----").findAll(bundle!!).count())
    }

    @Test
    fun skipsKeyEntries() {
        val store = emptyStore()
        val keyPair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        store.setKeyEntry(
            "not-a-ca",
            keyPair.private,
            "password".toCharArray(),
            arrayOf(certificate()),
        )

        assertNull(TtCompanion.caBundlePem(store))
    }

    @Test
    fun emptyStoreYieldsNull() {
        assertNull(TtCompanion.caBundlePem(emptyStore()))
    }
}