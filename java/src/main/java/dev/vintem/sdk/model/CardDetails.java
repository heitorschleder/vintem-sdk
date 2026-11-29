package dev.vintem.sdk.model;

/** Card data for an authorization. {@link #toString()} shows only the last four digits. */
public record CardDetails(String number, int expMonth, int expYear, String cvc, String holderName) {

    @Override
    public String toString() {
        return "CardDetails[last4=" + (number == null ? "" : number.substring(Math.max(0, number.length() - 4))) + "]";
    }
}
