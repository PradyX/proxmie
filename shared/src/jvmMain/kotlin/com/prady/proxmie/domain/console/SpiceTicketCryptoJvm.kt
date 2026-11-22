package com.prady.proxmie.domain.console

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Desktop and Android share the JCE: the server's 162-byte answer is an X.509
 * SubjectPublicKeyInfo holding a 1024-bit RSA key, and the ticket is sealed with
 * EME-OAEP (PKCS#1 v2.0, SHA-1 and MGF1), which is what spice-server decrypts
 * with `RSA_PKCS1_OAEP_PADDING`. PKCS#1 v1.5 does not decrypt there: the server
 * answers permission-denied even for a valid ticket.
 */
actual fun spiceTicketEncryptor(): SpiceTicketEncryptor = SpiceTicketEncryptor { key, ticket ->
    try {
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(key))
        val cipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val encrypted = cipher.doFinal(ticket)
        if (encrypted.size == SpiceProtocol.ticketBytes) encrypted else null
    } catch (_: Exception) {
        null
    }
}
