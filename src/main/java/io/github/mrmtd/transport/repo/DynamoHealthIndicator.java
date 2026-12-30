package io.github.mrmtd.transport.repo;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

/**
 * Reports DOWN when the tables can't be reached, for example because the instance role lost access.
 * The deploy job waits on this. DescribeTable uses no read capacity.
 */
@Component("dynamodb")
class DynamoHealthIndicator implements HealthIndicator {

    private final DynamoDbClient dynamo;

    DynamoHealthIndicator(DynamoDbClient dynamo) {
        this.dynamo = dynamo;
    }

    @Override
    public Health health() {
        try {
            String status = dynamo.describeTable(r -> r.tableName(Tables.LOAD)).table().tableStatusAsString();
            return Health.up().withDetail("table", Tables.LOAD).withDetail("status", status).build();
        } catch (SdkException e) {
            return Health.down(e).build();
        }
    }
}
