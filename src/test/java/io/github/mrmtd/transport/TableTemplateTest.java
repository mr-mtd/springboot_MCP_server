package io.github.mrmtd.transport;

import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughput;

import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Guards two things that would only show up on AWS: the bill, and what the server is allowed to do. */
class TableTemplateTest {

    private final TableTemplate template = TableTemplate.load();

    @Test
    void capacityStaysInTheFreeTier() {
        List<ProvisionedThroughput> all = template.tables().stream()
                .flatMap(t -> Stream.concat(Stream.of(t), TableTemplate.indexes(t).stream()))
                .map(TableTemplate::capacity).toList();

        assertThat(all.stream().mapToLong(ProvisionedThroughput::readCapacityUnits).sum()).isLessThanOrEqualTo(25);
        assertThat(all.stream().mapToLong(ProvisionedThroughput::writeCapacityUnits).sum()).isLessThanOrEqualTo(25);
        assertThat(template.tables()).allSatisfy(t -> assertThat(t.get("BillingMode")).isEqualTo("PROVISIONED"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void serverRoleCanOnlyRead() {
        var policy = template.ofType("AWS::IAM::Policy").getFirst();
        var statements = (List<Map<String, Object>>) ((Map<String, Object>) policy.get("PolicyDocument")).get("Statement");

        assertThat(statements).hasSize(1);
        assertThat((List<String>) statements.getFirst().get("Action")).containsExactlyInAnyOrder(
                "dynamodb:GetItem", "dynamodb:BatchGetItem", "dynamodb:Query", "dynamodb:DescribeTable");
    }
}
