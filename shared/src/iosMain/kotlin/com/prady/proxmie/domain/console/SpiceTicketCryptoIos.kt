package com.prady.proxmie.domain.console

/**
 * iOS has no SPICE tunnel engine yet, so there is nothing to encrypt a ticket
 * for. Returning null keeps that gap explicit instead of pretending a ticket
 * was sent.
 */
actual fun spiceTicketEncryptor(): SpiceTicketEncryptor = SpiceTicketEncryptor { _, _ -> null }
