package io.github.mrmtd.transport.seed;

import io.github.mrmtd.transport.repo.Attributes;
import io.github.mrmtd.transport.repo.Tables;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughputExceededException;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Writes {@link SyntheticData} to the tables. Safe to run again: ids are the same every time, so rows
 * are replaced, and rows left over from a longer earlier run are deleted.
 *
 * <p>The tables are sized for the free tier (7 event writes a second), so a full load against AWS
 * takes about half an hour. When DynamoDB throttles, this waits and carries on.
 */
public class Seeder {

    private static final Logger log = LoggerFactory.getLogger(Seeder.class);

    /** DynamoDB's limit for one BatchWriteItem. */
    private static final int BATCH = 25;
    private static final long MAX_WAIT_MS = 5_000;

    private final DynamoDbClient dynamo;

    public Seeder(DynamoDbClient dynamo) {
        this.dynamo = dynamo;
    }

    public void seed(Instant now) {
        SyntheticData data = SyntheticData.generate(now);
        // Each table has its own write capacity, so load them side by side.
        CompletableFuture.allOf(
                CompletableFuture.runAsync(() -> replace(Tables.CARRIER, data.carriers())),
                CompletableFuture.runAsync(() -> replace(Tables.LOAD, data.loads())),
                CompletableFuture.runAsync(() -> replace(Tables.LOAD_EVENT, data.events()))).join();
    }

    private void replace(String table, List<Map<String, AttributeValue>> items) {
        write(table, items.stream().map(i -> WriteRequest.builder().putRequest(p -> p.item(i)).build()).toList());

        List<WriteRequest> leftovers = dynamo.scanPaginator(r -> r.tableName(table)
                        .projectionExpression("id")
                        .filterExpression("id > :last")
                        .expressionAttributeValues(Attributes.item(":last", items.size())))
                .items().stream()
                .map(key -> WriteRequest.builder().deleteRequest(d -> d.key(key)).build()).toList();
        write(table, leftovers);
        log.info("{}: wrote {} rows, deleted {} old ones", table, items.size(), leftovers.size());
    }

    private void write(String table, List<WriteRequest> requests) {
        for (int from = 0; from < requests.size(); from += BATCH) {
            writeBatch(table, requests.subList(from, Math.min(requests.size(), from + BATCH)));
            if (from > 0 && from % 1_000 == 0) {
                log.info("{}: {} of {}", table, from, requests.size());
            }
        }
    }

    private void writeBatch(String table, List<WriteRequest> batch) {
        List<WriteRequest> pending = new ArrayList<>(batch);
        long waitMs = 200;
        while (true) {
            try {
                var request = Map.of(table, pending);
                pending = dynamo.batchWriteItem(r -> r.requestItems(request))
                        .unprocessedItems().getOrDefault(table, List.of());
            } catch (ProvisionedThroughputExceededException e) {
                log.debug("{}: throttled", table);
            }
            if (pending.isEmpty()) {
                return;
            }
            sleep(waitMs);
            waitMs = Math.min(MAX_WAIT_MS, waitMs * 2);
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while loading data", e);
        }
    }
}
