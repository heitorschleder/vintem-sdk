package dev.vintem.sdk.model;

import java.time.Instant;

/**
 * @param copyPaste the BR Code, to show as a QR code or a copy-and-paste string
 */
public record PixDetails(String txid, String copyPaste, Instant expiresAt) {}
