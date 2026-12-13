package com.luxeretail.inventory.config;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeDefinition;
import software.amazon.awssdk.services.dynamodb.model.BillingMode;
import software.amazon.awssdk.services.dynamodb.model.KeySchemaElement;
import software.amazon.awssdk.services.dynamodb.model.KeyType;
import software.amazon.awssdk.services.dynamodb.model.ResourceInUseException;
import software.amazon.awssdk.services.dynamodb.model.ScalarAttributeType;
import software.amazon.awssdk.services.dynamodb.model.TableStatus;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DynamoDbSettings.class)
class DynamoDbConfig {
    @Bean
    DynamoDbClient dynamoDbClient(DynamoDbSettings settings) {
        var client = DynamoDbClient.builder().region(Region.of(settings.region()))
                .httpClientBuilder(UrlConnectionHttpClient.builder())
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(5)));
        if (settings.endpoint() != null) {
            client.endpointOverride(settings.endpoint())
                    .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create("local", "local")));
        }
        return client.build();
    }

    @Bean
    @Profile("local")
    @org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "app.dynamodb.auto-create-tables", havingValue = "true")
    ApplicationRunner createLocalTables(DynamoDbClient client, DynamoDbSettings settings) {
        return args -> {
            createTable(client, settings.locationsTable(), List.of(key("location_id", KeyType.HASH)));
            createTable(client, settings.stockTable(), List.of(key("sku", KeyType.HASH), key("location_id", KeyType.RANGE)));
            createTable(client, settings.reservationsTable(),
                    List.of(key("order_id", KeyType.HASH), key("location_sku_key", KeyType.RANGE)));
        };
    }

    @Bean
    @Profile("local")
    HealthIndicator dynamoDbHealthIndicator(DynamoDbClient client, DynamoDbSettings settings) {
        return () -> {
            try {
                for (String name : List.of(settings.locationsTable(), settings.stockTable(), settings.reservationsTable())) {
                    if (client.describeTable(request -> request.tableName(name)).table().tableStatus() != TableStatus.ACTIVE) {
                        return Health.down().build();
                    }
                }
                return Health.up().build();
            } catch (SdkException unavailable) {
                return Health.down().build();
            }
        };
    }

    private static void createTable(DynamoDbClient client, String name, List<KeySchemaElement> keys) {
        var attributes = keys.stream().map(key -> AttributeDefinition.builder().attributeName(key.attributeName())
                .attributeType(ScalarAttributeType.S).build()).toList();
        try {
            client.createTable(table -> table.tableName(name).keySchema(keys).attributeDefinitions(attributes)
                    .billingMode(BillingMode.PAY_PER_REQUEST));
        } catch (ResourceInUseException alreadyExists) {
        }
        try (var waiter = client.waiter()) {
            waiter.waitUntilTableExists(request -> request.tableName(name)).matched().response()
                    .orElseThrow(() -> new IllegalStateException("DynamoDB table unavailable: " + name));
        }
    }

    private static KeySchemaElement key(String name, KeyType type) {
        return KeySchemaElement.builder().attributeName(name).keyType(type).build();
    }
}
