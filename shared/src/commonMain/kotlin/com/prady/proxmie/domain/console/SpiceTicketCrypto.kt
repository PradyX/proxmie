package com.prady.proxmie.domain.console

/**
 * Encrypts the SPICE ticket with the ticketing public key the server sent in
 * its link reply. SPICE uses RSA PKCS#1 v1.5 with a 1024-bit key, so the answer
 * is always 128 bytes; a platform that cannot do that returns null and the
 * caller reports the gap rather than sending a plaintext ticket.
 */
fun interface SpiceTicketEncryptor {
    fun encrypt(publicKeyDer: ByteArray, ticket: ByteArray): ByteArray?
}

/** The platform's RSA implementation; iOS returns null until it has one. */
expect fun spiceTicketEncryptor(): SpiceTicketEncryptor
