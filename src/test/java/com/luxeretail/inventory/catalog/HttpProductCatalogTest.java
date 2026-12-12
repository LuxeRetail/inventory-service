package com.luxeretail.inventory.catalog;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class HttpProductCatalogTest {
    HttpServer server; String base, body; int status;
    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            var bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); exchange.close();
        });
        server.start(); base = "http://127.0.0.1:" + server.getAddress().getPort();
    }
    @AfterEach void stop() { server.stop(0); }
    @Test void draftsCanBeStockedButArchivedAndUnknownCannot() {
        status = 200; body = "{\"sku\":\"SKU1\",\"productId\":\"p1\",\"productStatus\":\"DRAFT\",\"variantStatus\":\"DRAFT\"}";
        new HttpProductCatalog(base).requireStockable("SKU1");
        body = body.replace("DRAFT", "ARCHIVED"); assertStatus(409, false);
        status = 404; body = "{}"; assertStatus(404, false); assertStatus(409, true);
    }
    @Test void unknownIdentityAndUpstreamFailuresDoNotBypassValidation() {
        status = 200; body = "{}"; assertStatus(502, false); assertStatus(502, true);
        body = "{\"sku\":\"other\",\"productId\":\"p\",\"unitPriceMinor\":1,\"currency\":\"USD\"}"; assertStatus(502, true);
        body = "{}";
        for (int code : new int[] {401, 403, 429, 500, 503}) { status = code; assertStatus(503, false); assertStatus(503, true); }
    }
    private void assertStatus(int expected, boolean sellable) {
        assertEquals(expected, assertThrows(ResponseStatusException.class, () -> {
            if (sellable) { new HttpProductCatalog(base).requireSellable("SKU1"); }
            else { new HttpProductCatalog(base).requireStockable("SKU1"); }
        }).getStatusCode().value());
    }
}
