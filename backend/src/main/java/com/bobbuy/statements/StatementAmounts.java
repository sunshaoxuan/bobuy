package com.bobbuy.statements;

import static java.lang.Math.*;

/** Credit positive, debt negative. Applying a balance changes the collection target only. */
public record StatementAmounts(long opening, long total, long creditUsed, long debtAdded,
                               long due, long net, long closing) {
    public static StatementAmounts calculate(long opening, long total, Long use, long net) {
        long available = opening >= 0 ? min(opening, total) : negateExact(opening);
        long applied = use == null ? available : use;
        if (total < 0 || applied < 0 || applied > available || net < 0)
            throw new IllegalArgumentException("Invalid balance application");
        long credit = opening > 0 ? applied : 0;
        long debt = opening < 0 ? applied : 0;
        return new StatementAmounts(opening, total, credit, debt, subtractExact(addExact(total, debt), credit),
                net, subtractExact(addExact(opening, net), total));
    }
}
