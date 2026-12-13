package ma.mobility.orchestrator;

import java.util.List;

interface PricingGateway {
    /** Total du voyage en centimes (frais et remise multimodale inclus), calculé par le pricing-service. */
    long quoteTotalMinor(List<QuoteLine> lines);
}
