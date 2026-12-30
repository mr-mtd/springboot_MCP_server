package io.github.mrmtd.transport.seed;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

import java.time.Instant;

/** Loads the synthetic data when the app starts with the {@code seed} profile, then the app exits. */
@Component
@Profile("seed")
class SeedRunner implements ApplicationRunner {

    private final DynamoDbClient dynamo;

    SeedRunner(DynamoDbClient dynamo) {
        this.dynamo = dynamo;
    }

    @Override
    public void run(ApplicationArguments args) {
        new Seeder(dynamo).seed(Instant.now());
    }
}
