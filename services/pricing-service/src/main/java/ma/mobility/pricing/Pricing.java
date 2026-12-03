package ma.mobility.pricing;

import java.util.List;

/** Résultat d'un calcul, sans persistance. Tous les montants sont en centimes MAD. */
public record Pricing(List<PricedLine> lines, long subtotalMinor, long feesMinor, boolean multimodal,
                      long discountMinor, long totalMinor) {}
