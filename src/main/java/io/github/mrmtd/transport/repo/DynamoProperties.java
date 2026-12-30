package io.github.mrmtd.transport.repo;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param region      AWS region the tables are in
 * @param endpoint    overrides the AWS endpoint, for DynamoDB Local; blank uses AWS
 * @param callTimeout limit for one call, including the SDK's retries
 */
@ConfigurationProperties("transport.dynamodb")
public record DynamoProperties(
        @DefaultValue("us-east-2") String region,
        @DefaultValue("") String endpoint,
        @DefaultValue("5s") Duration callTimeout) {
}
