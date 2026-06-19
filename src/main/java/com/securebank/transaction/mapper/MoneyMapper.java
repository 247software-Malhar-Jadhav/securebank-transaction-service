package com.securebank.transaction.mapper;

import com.securebank.contracts.common.v1.Money;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Converts between the protobuf {@link Money} wire type and {@link BigDecimal}.
 *
 * <p>Wire contract (from common.proto): {@code amount = units + nanos / 1e9}. We never
 * put floating-point money on the wire or in the DB; on the Java side we use BigDecimal
 * with scale 4, matching the {@code NUMERIC(19,4)} ledger columns.
 *
 * <p>Pure static utility — no state, hence the private constructor.
 */
public final class MoneyMapper {

    /** DB/domain scale for money. Matches NUMERIC(19,4) in the ledger schema. */
    private static final int MONEY_SCALE = 4;
    private static final BigDecimal NANOS_PER_UNIT = BigDecimal.valueOf(1_000_000_000L);

    private MoneyMapper() {
    }

    /** proto Money -> BigDecimal (scale 4). */
    public static BigDecimal toBigDecimal(Money money) {
        BigDecimal units = BigDecimal.valueOf(money.getUnits());
        BigDecimal fraction = BigDecimal.valueOf(money.getNanos()).divide(NANOS_PER_UNIT);
        return units.add(fraction).setScale(MONEY_SCALE, RoundingMode.HALF_EVEN);
    }

    /** BigDecimal + currency -> proto Money (splits whole units and nanos). */
    public static Money toMoney(BigDecimal amount, String currency) {
        BigDecimal normalized = amount.setScale(MONEY_SCALE, RoundingMode.HALF_EVEN);
        long units = normalized.longValue();
        // Fractional remainder expressed in nanos (10^-9).
        BigDecimal fraction = normalized.subtract(BigDecimal.valueOf(units));
        int nanos = fraction.multiply(NANOS_PER_UNIT).setScale(0, RoundingMode.HALF_EVEN).intValue();
        return Money.newBuilder()
                .setCurrency(currency == null ? "" : currency)
                .setUnits(units)
                .setNanos(nanos)
                .build();
    }
}
