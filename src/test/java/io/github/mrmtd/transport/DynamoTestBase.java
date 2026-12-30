package io.github.mrmtd.transport;

import io.github.mrmtd.transport.seed.Seeder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

import java.net.URI;
import java.time.Instant;

/**
 * Starts one DynamoDB Local container for all tests, set up like AWS: the tables come from
 * db/dynamodb/tables.yaml and the data from the same {@link Seeder} the seed profile runs.
 */
public abstract class DynamoTestBase {

    private static final GenericContainer<?> DYNAMO =
            new GenericContainer<>("amazon/dynamodb-local:3.3.0").withExposedPorts(8000);

    /** Direct access to the database, for finding rows to test with. */
    protected static final DynamoDbClient DB;

    static {
        DYNAMO.start();
        DB = DynamoDbClient.builder()
                .endpointOverride(URI.create(endpoint()))
                .region(Region.US_EAST_2)
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("test", "test")))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .build();
        TableTemplate.load().createTables(DB);
        new Seeder(DB).seed(Instant.now());
    }

    private static String endpoint() {
        return "http://" + DYNAMO.getHost() + ":" + DYNAMO.getMappedPort(8000);
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        // The app finds credentials with the default chain, so give it the same throwaway ones.
        System.setProperty("aws.accessKeyId", "test");
        System.setProperty("aws.secretAccessKey", "test");
        registry.add("transport.dynamodb.endpoint", DynamoTestBase::endpoint);
    }
}
