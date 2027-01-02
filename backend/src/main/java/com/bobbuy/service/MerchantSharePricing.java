package com.bobbuy.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Currency;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;

/** One order, one currency. The caller supplies the complete selection and verifies ownership. */
public final class MerchantSharePricing {
    private MerchantSharePricing() {}

    public enum Mode { PIECE, PER_100G }
    public enum Source { MANUAL, ALLOCATED, ORDER_SNAPSHOT, MERCHANT }
    public enum State { PENDING, ESTIMATED, CONFIRMED, BILLED, GIFT }
    public enum Issue { MISSING_SPEC, MISSING_WEIGHT, MISMATCH, INVALID_AMOUNT, NO_PRICE }

    public record Key(long orderId, long lineId, String shareId) {
        public Key {
            if (blank(shareId)) throw new IllegalArgumentException("Missing share ID");
        }
    }

    public record Basis(Currency currency, String spec, String unit, Mode mode) {
        public Basis {
            Objects.requireNonNull(mode);
            if (currency.getDefaultFractionDigits() < 0) throw new IllegalArgumentException("Unknown precision");
        }
    }

    public record Rate(Basis basis, BigDecimal unitPrice, String reference) {}

    /** D supplies a verified net total for this exact allocation, never a unit cost. */
    public record Allocation(Key key, Basis basis, BigDecimal paid, String receiptRef) {}

    public record Manual(Rate rate, boolean packageTotal, String reason) {
        public Manual {
            Objects.requireNonNull(rate);
            if (packageTotal && blank(reason)) throw new IllegalArgumentException("Missing override reason");
        }
    }

    public record Share(Key key, Basis basis, int quantity, BigDecimal grams,
                        Allocation allocation, Rate snapshot, Rate merchant, Manual manual,
                        Previous previous) {
        public Share {
            Objects.requireNonNull(key);
            if (quantity <= 0 || (basis.mode == Mode.PER_100G && quantity != 1))
                throw new IllegalArgumentException("Expected positive pieces or one package");
            if (allocation != null && !key.equals(allocation.key))
                throw new IllegalArgumentException("Wrong allocation");
            if (previous != null && (!key.equals(previous.key) || !basis.equals(previous.basis)))
                throw new IllegalArgumentException("Wrong previous price");
        }
    }

    public record Price(Source source, BigDecimal amount, String reference) {
        public Price {
            Objects.requireNonNull(source);
            if (amount.signum() <= 0 || blank(reference)) throw new IllegalArgumentException("Invalid price");
        }
    }

    /** Persisted final total, including its original source. A statement reference implies billing. */
    public record Previous(Key key, Basis basis, Price price, boolean confirmed, String statementRef) {
        public Previous {
            Objects.requireNonNull(price);
            if (statementRef != null && (!confirmed || blank(statementRef)))
                throw new IllegalArgumentException("Invalid billing state");
            price.amount.setScale(basis.currency.getDefaultFractionDigits(), RoundingMode.UNNECESSARY);
        }
    }

    public record Detail(Key key, Price defaultPrice, Price finalPrice, State state, Issue issue,
                         BigDecimal difference, String statementRef) {
        public boolean eligibleForStatement() {
            return state == State.CONFIRMED;
        }
    }

    public record Summary(Currency currency, List<Detail> details, BigDecimal knownAmount,
                          int pendingCount, int estimatedCount) {
        public Summary {
            details = List.copyOf(details);
        }

        public boolean amountComplete() { return pendingCount == 0 && estimatedCount == 0; }
        public String pricingVersion() { return "C2_V1"; }
        public boolean legacySettlementAllowed() { return false; }
    }

    public static Summary calculate(Currency currency, List<Share> shares) {
        if (shares.isEmpty()) throw new IllegalArgumentException("Empty selection");
        long orderId = shares.get(0).key.orderId;
        var keys = new HashSet<Key>();
        var details = new ArrayList<Detail>();
        BigDecimal known = null;
        int pending = 0;
        int estimated = 0;
        for (Share share : shares) {
            if (share.key.orderId != orderId) throw new IllegalArgumentException("Mixed orders");
            if (!share.basis.currency.equals(currency) || !keys.add(share.key))
                throw new IllegalArgumentException("Mixed currencies or duplicate share");
            Detail detail = resolve(share);
            details.add(detail);
            if (detail.state == State.PENDING) pending++;
            if (detail.state == State.ESTIMATED) estimated++;
            if (detail.finalPrice != null) {
                BigDecimal amount = detail.finalPrice.amount;
                known = known == null ? amount : known.add(amount);
            }
        }
        return new Summary(currency, details, known, pending, estimated);
    }

    private static Detail resolve(Share s) {
        Candidate candidate = defaultFor(s);
        Previous old = s.previous;
        Price chosen = candidate.price;
        Issue issue = candidate.issue;
        State state = State.ESTIMATED;
        if (old != null && old.confirmed) {
            chosen = old.price;
            state = old.statementRef == null ? State.CONFIRMED : State.BILLED;
        } else if (s.manual != null) {
            Candidate manual = fromRate(s, s.manual.rate, Source.MANUAL, s.manual.packageTotal);
            chosen = manual.price;
            issue = manual.issue;
        } else if (old != null && old.price.source == Source.MANUAL) {
            chosen = old.price;
        }
        if (chosen == null) state = State.PENDING;
        // For a replacement show the change from the old estimate. For a protected
        // price show how far the new default is from the retained customer total.
        boolean replacedEstimate = old != null && !old.confirmed && old.price.source != Source.MANUAL
                && s.manual == null;
        Price baseline = replacedEstimate ? old.price : chosen;
        BigDecimal delta = candidate.price == null || baseline == null ? null
                : candidate.price.amount.subtract(baseline.amount);
        return new Detail(s.key, candidate.price, chosen, state, chosen == null ? issue : null, delta,
                old == null ? null : old.statementRef);
    }

    private record Candidate(Price price, Issue issue) {}

    private static Candidate defaultFor(Share s) {
        Candidate result = new Candidate(null, missingSpec(s) ? Issue.MISSING_SPEC : Issue.NO_PRICE);
        if (s.allocation != null) {
            Allocation a = s.allocation;
            result = total(s, a.basis, a.paid, a.receiptRef, Source.ALLOCATED);
        }
        if (result.price == null && s.snapshot != null)
            result = fromRate(s, s.snapshot, Source.ORDER_SNAPSHOT, false);
        if (result.price == null && s.merchant != null)
            result = fromRate(s, s.merchant, Source.MERCHANT, false);
        return result;
    }

    private static Candidate fromRate(Share s, Rate rate, Source source, boolean packageTotal) {
        if (missingSpec(s)) return new Candidate(null, Issue.MISSING_SPEC);
        if (!s.basis.equals(rate.basis) || (packageTotal && s.basis.mode != Mode.PER_100G))
            return new Candidate(null, Issue.MISMATCH);
        BigDecimal amount = rate.unitPrice;
        if (amount == null) return new Candidate(null, Issue.NO_PRICE);
        if (!packageTotal) {
            if (s.basis.mode == Mode.PIECE) {
                amount = amount.multiply(BigDecimal.valueOf(s.quantity));
            } else {
                if (s.grams == null || s.grams.signum() <= 0) return new Candidate(null, Issue.MISSING_WEIGHT);
                amount = amount.multiply(s.grams).movePointLeft(2);
            }
            amount = amount.setScale(s.basis.currency.getDefaultFractionDigits(), RoundingMode.HALF_UP);
        }
        return total(s, rate.basis, amount, rate.reference, source);
    }

    private static Candidate total(Share s, Basis basis, BigDecimal amount, String ref, Source source) {
        if (missingSpec(s)) return new Candidate(null, Issue.MISSING_SPEC);
        if (!s.basis.equals(basis)) return new Candidate(null, Issue.MISMATCH);
        if (blank(ref) || amount == null) return new Candidate(null, Issue.NO_PRICE);
        int scale = basis.currency.getDefaultFractionDigits();
        if (amount.signum() <= 0 || amount.stripTrailingZeros().scale() > scale)
            return new Candidate(null, Issue.INVALID_AMOUNT);
        return new Candidate(new Price(source, amount.setScale(scale), ref), null);
    }

    private static boolean missingSpec(Share s) {
        return blank(s.basis.spec) || blank(s.basis.unit);
    }

    private static boolean blank(String value) { return value == null || value.isBlank(); }
}
