package com.bobbuy.model;

import java.math.BigDecimal;

/** Private catalog metadata. Cost is per sale unit, independent of the offer and paid costs. */
public record MerchantProductBasis(Mode mode,String unit,BigDecimal referenceCost,String currency,long revision) {
    public enum Mode { PIECE, PER_100G }
}
