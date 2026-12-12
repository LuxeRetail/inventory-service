package com.luxeretail.inventory.catalog;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@Component
public final class HttpProductCatalog implements ProductCatalog {
    private final RestClient client;
    public HttpProductCatalog(@Value("${app.product.base-url:http://localhost:8082}") String baseUrl) {
        var factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(2000);
        factory.setReadTimeout(5000);
        client = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public void requireStockable(String sku) {
        try {
            var row = client.get().uri("/api/products/variants/{sku}/catalog", sku).retrieve().body(CatalogSku.class);
            if (row == null || !sku.equals(row.sku()) || row.productId() == null
                    || !validStatus(row.productStatus()) || !validStatus(row.variantStatus())) {
                throw invalid();
            }
            if ("ARCHIVED".equals(row.productStatus()) || "ARCHIVED".equals(row.variantStatus())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Archived catalog SKU cannot be stocked");
            }
        } catch (HttpClientErrorException.NotFound missing) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Catalog SKU does not exist");
        } catch (RestClientException unavailable) { throw unavailable(); }
    }

    public void requireSellable(String sku) {
        try {
            var row = client.get().uri("/api/products/variants/{sku}", sku).retrieve().body(SellableSku.class);
            if (row == null || !sku.equals(row.sku()) || row.productId() == null
                    || row.unitPriceMinor() == null || row.unitPriceMinor() < 0
                    || row.currency() == null || !row.currency().matches("[A-Z]{3}")) { throw invalid(); }
        } catch (HttpClientErrorException.NotFound missing) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "SKU is not sellable");
        } catch (RestClientException unavailable) { throw unavailable(); }
    }

    private static boolean validStatus(String status) {
        return java.util.Set.of("DRAFT", "ACTIVE", "INACTIVE", "ARCHIVED").contains(status == null ? "" : status);
    }
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Product returned an invalid catalog response");
    }
    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Product service is unavailable");
    }
    @JsonIgnoreProperties(ignoreUnknown = true)
    record CatalogSku(String sku, String productId, String productStatus, String variantStatus) {}
    @JsonIgnoreProperties(ignoreUnknown = true)
    record SellableSku(String sku, String productId, Long unitPriceMinor, String currency) {}
}
