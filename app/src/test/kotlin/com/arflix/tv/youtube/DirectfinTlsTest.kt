package com.arflix.tv.youtube

import java.io.IOException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectfinTlsTest {
    @Test fun classifiesNestedFailuresWithoutLoggingPrivateText() {
        val failure = SSLHandshakeException("private.example token=secret")
        failure.initCause(CertPathValidatorException("Trust anchor for certification path not found"))
        assertEquals("; tls=untrusted_chain", directfinTlsDiagnostic(failure))
        assertEquals("; tls=expired", directfinTlsDiagnostic(
            SSLHandshakeException("private.example").apply { initCause(CertificateExpiredException()) }
        ))
        assertEquals("; tls=hostname_mismatch", directfinTlsDiagnostic(
            SSLPeerUnverifiedException("Hostname private.example not verified")
        ))
        assertEquals("; tls=unknown", directfinTlsDiagnostic(SSLHandshakeException("private.example")))
        assertEquals("", directfinTlsDiagnostic(IOException("private.example")))
    }
}
