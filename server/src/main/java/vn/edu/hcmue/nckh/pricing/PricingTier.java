package vn.edu.hcmue.nckh.pricing;

/**
 * Duration-based survey pricing tiers defined in PRD §5.2.
 * Surveys exceeding 20 minutes are rejected until policy is approved.
 */
public enum PricingTier {
    S,
    M,
    L
}
