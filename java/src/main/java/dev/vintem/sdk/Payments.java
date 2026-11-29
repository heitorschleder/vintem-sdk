package dev.vintem.sdk;

import dev.vintem.sdk.model.CapturePayment;
import dev.vintem.sdk.model.CreateCardPayment;
import dev.vintem.sdk.model.CreatePixCharge;
import dev.vintem.sdk.model.Payment;
import dev.vintem.sdk.model.PaymentPage;
import dev.vintem.sdk.model.RefundPayment;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Spliterator;
import java.util.Spliterators;
import java.util.UUID;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

/**
 * Card payments and Pix charges.
 *
 * <p>Every POST here sends an {@code Idempotency-Key} and is retried automatically on connection
 * failures and 503s; the key is generated once per call unless {@link RequestOptions} carries one,
 * and the result tells which key was used and whether the server replayed an earlier result.
 */
public final class Payments {

    private final Transport transport;

    Payments(Transport transport) {
        this.transport = transport;
    }

    /** Authorizes a card payment. A decline is a payment with status DECLINED, not an exception. */
    public Idempotent<Payment> createCard(CreateCardPayment input, RequestOptions options) {
        return post("/payments/card", input, options);
    }

    public Idempotent<Payment> createCard(CreateCardPayment input) {
        return createCard(input, RequestOptions.none());
    }

    /** Creates a Pix charge; it starts PENDING with a BR Code in {@code pix.copyPaste}. */
    public Idempotent<Payment> createPix(CreatePixCharge input, RequestOptions options) {
        return post("/payments/pix", input, options);
    }

    public Idempotent<Payment> createPix(CreatePixCharge input) {
        return createPix(input, RequestOptions.none());
    }

    public Payment get(UUID id) {
        return transport.send("GET", path(id), null, null, Payment.class, false, true, RequestOptions.none()).value();
    }

    /**
     * One page, newest first.
     *
     * @param limit 1 to 100, or null for the server default (20)
     * @param startingAfter the last id of the previous page, or null for the first page
     */
    public PaymentPage list(Integer limit, UUID startingAfter) {
        var query = new LinkedHashMap<String, Object>();
        query.put("limit", limit);
        query.put("startingAfter", startingAfter);
        return transport.send("GET", "/payments", query, null, PaymentPage.class, false, true, RequestOptions.none())
                .value();
    }

    /**
     * Every payment, newest first, fetching the next page only when the stream reaches it.
     *
     * @param pageSize 1 to 100
     */
    public Stream<Payment> listAll(int pageSize) {
        if (pageSize < 1 || pageSize > 100) {
            throw new IllegalArgumentException("pageSize must be 1 to 100");
        }
        var pages = new PageIterator(pageSize);
        return StreamSupport.stream(
                Spliterators.spliteratorUnknownSize(pages, Spliterator.ORDERED | Spliterator.NONNULL), false);
    }

    /** Captures the full authorized amount. */
    public Idempotent<Payment> capture(UUID id) {
        return capture(id, null, RequestOptions.none());
    }

    public Idempotent<Payment> capture(UUID id, CapturePayment input) {
        return capture(id, input, RequestOptions.none());
    }

    /**
     * Captures part or all of an authorization.
     *
     * @param input null (or a null amount) captures the full authorized amount; null sends no body
     */
    public Idempotent<Payment> capture(UUID id, CapturePayment input, RequestOptions options) {
        return post(path(id) + "/capture", input, options);
    }

    /** Releases an authorization that was not captured. */
    public Idempotent<Payment> voidPayment(UUID id, RequestOptions options) {
        return post(path(id) + "/void", null, options);
    }

    public Idempotent<Payment> voidPayment(UUID id) {
        return voidPayment(id, RequestOptions.none());
    }

    /** Refunds part or all of a captured card payment or a paid Pix charge. */
    public Idempotent<Payment> refund(UUID id, RefundPayment input, RequestOptions options) {
        return post(path(id) + "/refunds", input, options);
    }

    public Idempotent<Payment> refund(UUID id, RefundPayment input) {
        return refund(id, input, RequestOptions.none());
    }

    private Idempotent<Payment> post(String path, Object body, RequestOptions options) {
        return transport.send("POST", path, null, body, Payment.class, true, true, options).toIdempotent();
    }

    private static String path(UUID id) {
        return "/payments/" + id;
    }

    private final class PageIterator implements Iterator<Payment> {
        private final int pageSize;
        private Iterator<Payment> current = List.<Payment>of().iterator();
        private UUID lastId;
        private boolean hasMore = true;

        PageIterator(int pageSize) {
            this.pageSize = pageSize;
        }

        @Override
        public boolean hasNext() {
            while (!current.hasNext() && hasMore) {
                PaymentPage page = list(pageSize, lastId);
                List<Payment> data = page.data() == null ? List.of() : page.data();
                current = data.iterator();
                hasMore = page.hasMore() && !data.isEmpty();
                if (!data.isEmpty()) {
                    lastId = data.getLast().id();
                }
            }
            return current.hasNext();
        }

        @Override
        public Payment next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return current.next();
        }
    }
}
