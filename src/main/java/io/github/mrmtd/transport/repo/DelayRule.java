package io.github.mrmtd.transport.repo;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * The one definition of "late", used by every tool so they all agree.
 *
 * <p>Hours late = (delivered_at, or now while still on the road) minus delivery_scheduled_at.
 * A load is late when that raw, unrounded value is strictly greater than {@link #LATE_THRESHOLD_HOURS}.
 * Cancelled loads, and loads not yet picked up, are never late.
 *
 * <p>All comparisons, filters and sorting use the raw value. Rounding to one decimal happens only
 * when a value is put into a response ({@link #display(double)}), so a load 2.04 hours late is late
 * and shows as 2.0.
 */
public final class DelayRule {

    /** Grace period before a load counts as late, in hours. */
    public static final double LATE_THRESHOLD_HOURS = 2.0;

    private DelayRule() {
    }

    /** Raw hours late for a {@code load} item; null when not applicable. Never rounded. */
    static Double hoursLate(Map<String, AttributeValue> load, Instant now) {
        String status = Attributes.string(load, "status");
        if (!"IN_TRANSIT".equals(status) && !"DELIVERED".equals(status)) {
            return null;
        }
        Instant delivered = Attributes.instant(load, "delivered_at");
        Duration late = Duration.between(Attributes.instant(load, "delivery_scheduled_at"),
                delivered == null ? now : delivered);
        return late.toNanos() / 3_600e9;
    }

    /** True when the raw value is over the threshold. */
    public static boolean isLate(Double rawHoursLate) {
        return rawHoursLate != null && rawHoursLate > LATE_THRESHOLD_HOURS;
    }

    /** Rounds a raw value to one decimal for display. */
    public static double display(double rawHours) {
        return BigDecimal.valueOf(rawHours).setScale(1, RoundingMode.HALF_UP).doubleValue();
    }

    public static Double display(Double rawHours) {
        return rawHours == null ? null : display(rawHours.doubleValue());
    }
}
