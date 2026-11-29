package dev.vintem.sdk;

import dev.vintem.sdk.model.BlockCard;
import dev.vintem.sdk.model.BlockedCard;
import java.util.List;
import java.util.UUID;

/** The merchant's card blocklist. These calls are not retried automatically. */
public final class BlockedCards {

    private final Transport transport;

    BlockedCards(Transport transport) {
        this.transport = transport;
    }

    /** Blocks the card used in one of the merchant's card payments; blocking it again returns the entry. */
    public BlockedCard block(UUID paymentId, String reason) {
        return transport.send("POST", "/risk/blocked-cards", null, new BlockCard(paymentId, reason),
                BlockedCard.class, false, true, RequestOptions.none()).value();
    }

    public List<BlockedCard> list() {
        return transport.getList("/risk/blocked-cards", null, BlockedCard.class);
    }

    public void unblock(UUID id) {
        transport.send("DELETE", "/risk/blocked-cards/" + id, null, null, Void.class, false, true,
                RequestOptions.none());
    }
}
