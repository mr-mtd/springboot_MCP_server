package io.github.mrmtd.transport.repo;

import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Converts between Java values and DynamoDB attributes. A null column is stored as a missing attribute.
 *
 * <p>Timestamps are UTC strings that always have six decimals ({@code 2026-12-30T07:22:06.000000Z}).
 * The fixed width matters: DynamoDB sorts and compares them as text, so it must match time order.
 */
public final class Attributes {

    private static final DateTimeFormatter TIMESTAMP =
            DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSS'Z'").withZone(ZoneOffset.UTC);

    private Attributes() {
    }

    public static AttributeValue of(Object value) {
        return switch (value) {
            case String s -> AttributeValue.fromS(s);
            case BigDecimal d -> AttributeValue.fromN(d.toPlainString());
            case Number n -> AttributeValue.fromN(n.toString());
            case Boolean b -> AttributeValue.fromBool(b);
            case Instant t -> AttributeValue.fromS(TIMESTAMP.format(t));
            default -> throw new IllegalArgumentException("Unsupported attribute type " + value.getClass());
        };
    }

    /** An item from name, value, name, value...; null values are left out. */
    public static Map<String, AttributeValue> item(Object... namesAndValues) {
        Map<String, AttributeValue> item = new LinkedHashMap<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            if (namesAndValues[i + 1] != null) {
                item.put((String) namesAndValues[i], of(namesAndValues[i + 1]));
            }
        }
        return item;
    }

    public static String string(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        return value == null ? null : value.s();
    }

    public static BigDecimal decimal(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        return value == null ? null : new BigDecimal(value.n());
    }

    public static Long longValue(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        return value == null ? null : Long.valueOf(value.n());
    }

    public static Integer integer(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        return value == null ? null : Integer.valueOf(value.n());
    }

    public static boolean bool(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        return value != null && Boolean.TRUE.equals(value.bool());
    }

    public static Instant instant(Map<String, AttributeValue> item, String name) {
        AttributeValue value = item.get(name);
        return value == null ? null : Instant.parse(value.s());
    }

    public static OffsetDateTime timestamp(Map<String, AttributeValue> item, String name) {
        Instant value = instant(item, name);
        return value == null ? null : value.atOffset(ZoneOffset.UTC);
    }
}
