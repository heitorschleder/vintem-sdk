package dev.vintem.sdk.model;

import java.util.List;

/** A score of 100 or more declines the payment with {@code risk_declined}. */
public record RiskAssessment(int score, List<RiskSignal> signals) {}
