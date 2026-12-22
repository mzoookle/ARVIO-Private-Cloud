package com.arflix.tv.youtube

import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

// Messages can contain private hosts and certificate details. Emit fixed labels only.
internal fun directfinTlsDiagnostic(error: Throwable): String {
    val chain = generateSequence(error) { it.cause }.take(10).toList()
    if (chain.none { it is SSLException }) return ""
    fun mentions(fragment: String) = chain.any { it.message?.contains(fragment, ignoreCase = true) == true }
    val reason = when {
        chain.any { it is CertificateExpiredException } || mentions("certificate expired") -> "expired"
        chain.any { it is CertificateNotYetValidException } || mentions("not yet valid") -> "not_yet_valid"
        mentions("trust anchor") || mentions("unable to find valid certification path") -> "untrusted_chain"
        mentions("hostname") && mentions("not verified") -> "hostname_mismatch"
        chain.any { it is SSLPeerUnverifiedException } -> "peer_unverified"
        chain.any { it is CertPathValidatorException } -> "certificate_path"
        chain.any { it is CertificateException } -> "certificate"
        mentions("protocol_version") || mentions("protocol version") -> "protocol_version"
        mentions("unrecognized_name") || mentions("unrecognized name") -> "sni"
        mentions("connection closed") || mentions("connection reset") || mentions("end of stream") -> "connection_closed"
        else -> "unknown"
    }
    return "; tls=$reason"
}
