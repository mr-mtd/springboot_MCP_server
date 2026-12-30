package io.github.mrmtd.transport;

import org.yaml.snakeyaml.Yaml;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.GlobalSecondaryIndex;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.ProvisionedThroughput;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Reads db/dynamodb/tables.yaml, so tests use the same definitions CloudFormation does. */
@SuppressWarnings("unchecked")
record TableTemplate(Map<String, Map<String, Object>> resources) {

    static TableTemplate load() {
        try (var in = Files.newInputStream(Path.of("db/dynamodb/tables.yaml"))) {
            Map<String, Object> template = new Yaml().load(in);
            return new TableTemplate((Map<String, Map<String, Object>>) template.get("Resources"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    List<Map<String, Object>> tables() {
        return ofType("AWS::DynamoDB::Table");
    }

    List<Map<String, Object>> ofType(String type) {
        return resources.values().stream().filter(r -> type.equals(r.get("Type")))
                .map(r -> (Map<String, Object>) r.get("Properties")).toList();
    }

    static List<Map<String, Object>> indexes(Map<String, Object> table) {
        return (List<Map<String, Object>>) table.get("GlobalSecondaryIndexes");
    }

    void createTables(DynamoDbClient db) {
        for (var table : tables()) {
            db.createTable(r -> r.tableName((String) table.get("TableName"))
                    .attributeDefinitions(((List<Map<String, String>>) table.get("AttributeDefinitions")).stream()
                            .map(a -> AttributeDefinition.builder().attributeName(a.get("AttributeName"))
                                    .attributeType(a.get("AttributeType")).build()).toList())
                    .keySchema(keys(table))
                    .provisionedThroughput(capacity(table))
                    .globalSecondaryIndexes(indexes(table).stream()
                            .map(i -> GlobalSecondaryIndex.builder().indexName((String) i.get("IndexName"))
                                    .keySchema(keys(i))
                                    .projection(p -> p.projectionType(
                                            ((Map<String, String>) i.get("Projection")).get("ProjectionType")))
                                    .provisionedThroughput(capacity(i)).build()).toList()));
        }
    }

    private static List<KeySchemaElement> keys(Map<String, Object> source) {
        return ((List<Map<String, String>>) source.get("KeySchema")).stream()
                .map(k -> KeySchemaElement.builder().attributeName(k.get("AttributeName"))
                        .keyType(k.get("KeyType")).build()).toList();
    }

    static ProvisionedThroughput capacity(Map<String, Object> source) {
        var units = (Map<String, Integer>) source.get("ProvisionedThroughput");
        return ProvisionedThroughput.builder().readCapacityUnits(units.get("ReadCapacityUnits").longValue())
                .writeCapacityUnits(units.get("WriteCapacityUnits").longValue()).build();
    }
}
