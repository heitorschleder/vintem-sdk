package dev.vintem.sdk.model;

/** One risk rule that fired, for example {@code high_amount}. */
public record RiskSignal(String rule, int score, String reason) {}
