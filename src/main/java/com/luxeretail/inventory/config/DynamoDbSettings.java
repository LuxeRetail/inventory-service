package com.luxeretail.inventory.config;

import java.net.URI;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("inventory.dynamodb")
public record DynamoDbSettings(String region, URI endpoint, String locationsTable, String stockTable,
                               String reservationsTable) {}
