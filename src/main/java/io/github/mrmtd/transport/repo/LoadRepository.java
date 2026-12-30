package io.github.mrmtd.transport.repo;

import io.github.mrmtd.transport.model.DelayedShipment;
import io.github.mrmtd.transport.model.LoadEventSummary;
import io.github.mrmtd.transport.model.LoadStatus;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.KeysAndAttributes;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Read-only queries over transport.load and transport.load_event. DynamoDB has no joins, so each
 * method reads the load(s) first, then looks up carriers by id and events by load_id.
 */
@Repository
public class LoadRepository {

    /** DynamoDB's limit for one BatchGetItem. */
    private static final int MAX_BATCH_GET = 100;

    private final DynamoDbClient dynamo;
    /** Runs the per-load event queries of findDelayed a few at a time; they can't be batched. */
    private final ExecutorService eventLookups = Executors.newFixedThreadPool(5, Thread.ofVirtual().factory());

    public LoadRepository(DynamoDbClient dynamo) {
        this.dynamo = dynamo;
    }

    @PreDestroy
    void close() {
        eventLookups.shutdown();
    }

    /** One load with its carrier name and most recent event, or empty if the load number is unknown. */
    public Optional<LoadStatus> findStatus(String loadNumber) {
        return QueryLog.timed("load.findStatus",
                () -> dynamo.query(r -> r.tableName(Tables.LOAD).indexName(Tables.LOAD_BY_NUMBER)
                                .keyConditionExpression("load_number = :n")
                                .expressionAttributeValues(Attributes.item(":n", loadNumber)))
                        .items().stream().findFirst().map(this::toStatus),
                r -> r.isPresent() ? 1 : 0);
    }

    private LoadStatus toStatus(Map<String, AttributeValue> load) {
        Long carrierId = Attributes.longValue(load, "carrier_id");
        String carrierName = carrierId == null ? null : carrierNames(List.of(carrierId)).get(carrierId);
        LoadEventSummary lastEvent = events(Attributes.longValue(load, "id")).stream()
                .max(Comparator.comparing((Map<String, AttributeValue> e) -> Attributes.instant(e, "occurred_at"))
                        .thenComparing(e -> Attributes.longValue(e, "id")))
                .map(LoadRepository::toEvent)
                .orElse(null);
        Double rawHoursLate = DelayRule.hoursLate(load, Instant.now());
        return new LoadStatus(
                Attributes.string(load, "load_number"),
                Attributes.string(load, "status"),
                carrierId,
                carrierName,
                Attributes.string(load, "equipment_type"),
                Attributes.string(load, "origin_city"),
                Attributes.string(load, "origin_state"),
                Attributes.string(load, "destination_city"),
                Attributes.string(load, "destination_state"),
                Attributes.integer(load, "miles"),
                Attributes.timestamp(load, "pickup_scheduled_at"),
                Attributes.timestamp(load, "picked_up_at"),
                Attributes.timestamp(load, "delivery_scheduled_at"),
                Attributes.timestamp(load, "delivered_at"),
                DelayRule.display(rawHoursLate),
                DelayRule.isLate(rawHoursLate),
                lastEvent);
    }

    private static LoadEventSummary toEvent(Map<String, AttributeValue> event) {
        return new LoadEventSummary(
                Attributes.string(event, "event_type"),
                Attributes.timestamp(event, "occurred_at"),
                Attributes.string(event, "city"),
                Attributes.string(event, "state"),
                coordinate(event, "latitude"),
                coordinate(event, "longitude"),
                Attributes.string(event, "delay_reason"),
                Attributes.string(event, "notes"));
    }

    /** Always six decimals: DynamoDB drops trailing zeros, so put them back. */
    private static BigDecimal coordinate(Map<String, AttributeValue> event, String name) {
        BigDecimal value = Attributes.decimal(event, name);
        return value == null ? null : value.setScale(6);
    }

    private record LateLoad(Map<String, AttributeValue> item, double hoursLate) {
    }

    /**
     * Late loads more than {@code minHoursLate} hours late, most late first. Comparison and sorting use
     * the raw hours; only the returned value is rounded. Null filters are ignored.
     *
     * <p>Reads one carrier's loads when {@code carrierId} is given, otherwise the loads in each status
     * whose scheduled delivery is long enough ago that they could be this late.
     */
    public List<DelayedShipment> findDelayed(double minHoursLate, Long carrierId, String originState,
                                             String destinationState, boolean includeDelivered, int limit) {
        return QueryLog.timed("load.findDelayed", () -> {
            Instant now = Instant.now();
            double overHours = Math.max(minHoursLate, DelayRule.LATE_THRESHOLD_HOURS);
            List<String> statuses = includeDelivered ? List.of("IN_TRANSIT", "DELIVERED") : List.of("IN_TRANSIT");

            List<Map<String, AttributeValue>> candidates = new ArrayList<>();
            if (carrierId != null) {
                dynamo.queryPaginator(r -> r.tableName(Tables.LOAD).indexName(Tables.LOAD_BY_CARRIER)
                                .keyConditionExpression("carrier_id = :id")
                                .expressionAttributeValues(Attributes.item(":id", carrierId)))
                        .items().forEach(candidates::add);
            } else {
                // Capped at 100 years, so a huge minHoursLate can't overflow the date.
                Instant dueBefore = now.minus(Duration.ofSeconds((long) (Math.min(overHours, 876_000) * 3600)));
                for (String status : statuses) {
                    dynamo.queryPaginator(r -> r.tableName(Tables.LOAD).indexName(Tables.LOAD_BY_STATUS)
                                    .keyConditionExpression("#status = :status AND delivery_scheduled_at <= :due")
                                    .expressionAttributeNames(Map.of("#status", "status"))
                                    .expressionAttributeValues(Attributes.item(":status", status, ":due", dueBefore)))
                            .items().forEach(candidates::add);
                }
            }

            List<LateLoad> late = candidates.stream()
                    .filter(l -> statuses.contains(Attributes.string(l, "status")))
                    .filter(l -> originState == null || originState.equals(Attributes.string(l, "origin_state")))
                    .filter(l -> destinationState == null
                            || destinationState.equals(Attributes.string(l, "destination_state")))
                    .map(l -> new LateLoad(l, DelayRule.hoursLate(l, now)))
                    .filter(l -> l.hoursLate() > overHours)
                    .sorted(Comparator.comparingDouble(LateLoad::hoursLate).reversed()
                            .thenComparing(l -> Attributes.string(l.item(), "load_number")))
                    .limit(limit)
                    .toList();
            return toShipments(late);
        }, List::size);
    }

    private List<DelayedShipment> toShipments(List<LateLoad> late) {
        Map<Long, String> carrierNames = carrierNames(late.stream()
                .map(l -> Attributes.longValue(l.item(), "carrier_id")).filter(Objects::nonNull).distinct().toList());
        List<CompletableFuture<String>> reasons = late.stream()
                .map(l -> CompletableFuture.supplyAsync(
                        () -> latestDelayReason(Attributes.longValue(l.item(), "id")), eventLookups))
                .toList();

        List<DelayedShipment> shipments = new ArrayList<>(late.size());
        for (int i = 0; i < late.size(); i++) {
            var load = late.get(i).item();
            Long carrierId = Attributes.longValue(load, "carrier_id");
            shipments.add(new DelayedShipment(
                    Attributes.string(load, "load_number"),
                    Attributes.string(load, "status"),
                    carrierId,
                    carrierId == null ? null : carrierNames.get(carrierId),
                    Attributes.string(load, "origin_city"),
                    Attributes.string(load, "origin_state"),
                    Attributes.string(load, "destination_city"),
                    Attributes.string(load, "destination_state"),
                    Attributes.timestamp(load, "delivery_scheduled_at"),
                    Attributes.timestamp(load, "delivered_at"),
                    DelayRule.display(late.get(i).hoursLate()),
                    join(reasons.get(i))));
        }
        return shipments;
    }

    private String latestDelayReason(long loadId) {
        return events(loadId).stream()
                .filter(e -> "DELAY_REPORTED".equals(Attributes.string(e, "event_type")))
                .max(Comparator.comparing(e -> Attributes.instant(e, "occurred_at")))
                .map(e -> Attributes.string(e, "delay_reason"))
                .orElse(null);
    }

    /** All events of one load: about 7 on average, so the callers pick what they need in memory. */
    private List<Map<String, AttributeValue>> events(long loadId) {
        return dynamo.queryPaginator(r -> r.tableName(Tables.LOAD_EVENT).indexName(Tables.LOAD_EVENT_BY_LOAD)
                        .keyConditionExpression("load_id = :id")
                        .expressionAttributeValues(Attributes.item(":id", loadId)))
                .items().stream().toList();
    }

    private Map<Long, String> carrierNames(List<Long> ids) {
        Map<Long, String> names = new HashMap<>();
        for (int from = 0; from < ids.size(); from += MAX_BATCH_GET) {
            var keys = ids.subList(from, Math.min(ids.size(), from + MAX_BATCH_GET)).stream()
                    .map(id -> Attributes.item("id", id)).toList();
            var request = Map.of(Tables.CARRIER, KeysAndAttributes.builder().keys(keys).build());
            // The paginator also asks again for keys DynamoDB left unprocessed.
            dynamo.batchGetItemPaginator(r -> r.requestItems(request)).stream()
                    .flatMap(page -> page.responses().getOrDefault(Tables.CARRIER, List.of()).stream())
                    .forEach(c -> names.put(Attributes.longValue(c, "id"), Attributes.string(c, "name")));
        }
        return names;
    }

    private static <T> T join(CompletableFuture<T> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            throw e.getCause() instanceof RuntimeException cause ? cause : e;
        }
    }
}
