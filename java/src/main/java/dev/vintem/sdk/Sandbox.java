package dev.vintem.sdk;

import dev.vintem.sdk.model.Payment;

/** Plays the payer's side. Exists only in the sandbox; sent without the API key. */
public final class Sandbox {

    private final Transport transport;

    Sandbox(Transport transport) {
        this.transport = transport;
    }

    /** Pays a PENDING Pix charge as the payer's bank would. Not retried automatically. */
    public Payment payPix(String txid) {
        return transport.send("POST", "/sandbox/pix/" + Transport.segment(txid) + "/pay", null, null, Payment.class,
                false, false, RequestOptions.none()).value();
    }
}
