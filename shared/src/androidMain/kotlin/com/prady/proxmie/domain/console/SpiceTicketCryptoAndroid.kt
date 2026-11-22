package com.prady.proxmie.domain.console

import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Android's JCE, identical to the desktop one: the server's 162-byte answer is
 * an X.509 SubjectPublicKeyInfo holding a 1024-bit RSA key, and the ticket is
 * encrypted with PKCS#1 v1.5 as spice-server's ticketing expects.
 */
actual fun spiceTicketEncryptor(): SpiceTicketEncryptor = SpiceTicketEncryptor { key, ticket ->
    try {
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(key))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val encrypted = cipher.doFinal(ticket)
        if (encrypted.size == SpiceProtocol.ticketBytes) encrypted else null
    } catch (_: Exception) {
        null
    }
}
