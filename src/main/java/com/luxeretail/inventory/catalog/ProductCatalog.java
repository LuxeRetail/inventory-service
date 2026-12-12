package com.luxeretail.inventory.catalog;

public interface ProductCatalog {
    void requireStockable(String sku);
    void requireSellable(String sku);
}
