package io.github.mrmtd.transport.repo;

import io.github.mrmtd.transport.model.CarrierDetails;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Read-only queries over transport.carrier. */
@Repository
public class CarrierRepository {

    private final DynamoDbClient dynamo;

    public CarrierRepository(DynamoDbClient dynamo) {
        this.dynamo = dynamo;
    }

    /**
     * Looks a carrier up by id or by MC number (exactly one should be non-null), then counts its loads
     * from the carrier_id index. MC numbers are stored in upper case, so any case matches.
     */
    public Optional<CarrierDetails> findDetails(Long carrierId, String mcNumber) {
        return QueryLog.timed("carrier.findDetails",
                () -> (carrierId != null ? findById(carrierId) : findByMcNumber(mcNumber)).map(this::toDetails),
                r -> r.isPresent() ? 1 : 0);
    }

    private Optional<Map<String, AttributeValue>> findById(long id) {
        var response = dynamo.getItem(r -> r.tableName(Tables.CARRIER).key(Attributes.item("id", id)));
        return response.hasItem() ? Optional.of(response.item()) : Optional.empty();
    }

    private Optional<Map<String, AttributeValue>> findByMcNumber(String mcNumber) {
        return dynamo.query(r -> r.tableName(Tables.CARRIER).indexName(Tables.CARRIER_BY_MC_NUMBER)
                        .keyConditionExpression("mc_number = :mc")
                        .expressionAttributeValues(Attributes.item(":mc", mcNumber.toUpperCase(Locale.ROOT))))
                .items().stream().findFirst();
    }

    private CarrierDetails toDetails(Map<String, AttributeValue> carrier) {
        long id = Attributes.longValue(carrier, "id");
        Instant now = Instant.now();
        Instant cutoff = now.minus(Duration.ofDays(90));
        int open = 0;
        int delivered = 0;
        int late = 0;
        for (var load : dynamo.queryPaginator(r -> r.tableName(Tables.LOAD).indexName(Tables.LOAD_BY_CARRIER)
                .keyConditionExpression("carrier_id = :id")
                .expressionAttributeValues(Attributes.item(":id", id))).items()) {
            switch (Attributes.string(load, "status")) {
                case "ASSIGNED", "IN_TRANSIT" -> open++;
                case "DELIVERED" -> {
                    if (!Attributes.instant(load, "delivered_at").isBefore(cutoff)) {
                        delivered++;
                        if (DelayRule.isLate(DelayRule.hoursLate(load, now))) {
                            late++;
                        }
                    }
                }
                default -> { }
            }
        }
        Double onTimePct = delivered == 0 ? null
                : BigDecimal.valueOf(100.0 * (delivered - late) / delivered)
                        .setScale(1, RoundingMode.HALF_UP).doubleValue();
        return new CarrierDetails(
                id,
                Attributes.string(carrier, "name"),
                Attributes.string(carrier, "mc_number"),
                Attributes.string(carrier, "dot_number"),
                Attributes.string(carrier, "scac"),
                Attributes.string(carrier, "contact_email"),
                Attributes.string(carrier, "phone"),
                Attributes.string(carrier, "home_state"),
                Attributes.string(carrier, "safety_rating"),
                Attributes.bool(carrier, "active"),
                open,
                delivered,
                late,
                onTimePct);
    }
}
