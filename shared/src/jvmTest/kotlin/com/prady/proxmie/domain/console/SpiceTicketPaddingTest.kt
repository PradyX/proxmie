package com.prady.proxmie.domain.console

import java.security.KeyPairGenerator
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertContentEquals

/**
 * Pins the padding the ticket is sealed with. spice-server decrypts the ticket
 * with `RSA_PKCS1_OAEP_PADDING`, so a ciphertext made with PKCS#1 v1.5 is read
 * as a bad password even when the ticket itself is valid.
 */
class SpiceTicketPaddingTest {

    @Test
    fun theTicketOpensWithOaepSha1AndCarriesThePasswordAndNul() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val encrypted = spiceTicketEncryptor().encrypt(
            pair.public.encoded,
            "synthetic-ticket".encodeToByteArray() + 0,
        ) ?: error("the desktop encryptor returned nothing")

        val opener = Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding")
        opener.init(Cipher.DECRYPT_MODE, pair.private)
        assertContentEquals("synthetic-ticket\u0000".encodeToByteArray(), opener.doFinal(encrypted))
    }
}
