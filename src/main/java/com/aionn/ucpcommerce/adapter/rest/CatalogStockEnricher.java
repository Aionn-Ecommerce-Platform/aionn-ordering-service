package com.aionn.ucpcommerce.adapter.rest;

import com.aionn.contracts.port.catalog.CatalogQueryPort;
import com.aionn.contracts.port.inventory.StockAvailabilityQueryPort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Catalog marks a variant available when it has a price; whether it can actually ship is
 * inventory's call. This narrows each variant's {@code available} flag to the SKUs inventory
 * reports in stock. If inventory cannot answer, the catalog view is served unchanged so a stock
 * outage never hides the whole catalog from agents.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class CatalogStockEnricher {

    private final StockAvailabilityQueryPort stockAvailabilityQueryPort;

    List<CatalogQueryPort.ProductView> enrich(List<CatalogQueryPort.ProductView> products) {
        if (products == null || products.isEmpty()) {
            return products;
        }
        List<String> skuIds = products.stream()
                .filter(p -> p.variants() != null)
                .flatMap(p -> p.variants().stream())
                .filter(v -> v.available() && v.skuId() != null)
                .map(CatalogQueryPort.VariantView::skuId)
                .distinct()
                .toList();
        if (skuIds.isEmpty()) {
            return products;
        }
        Set<String> inStock = inStock(skuIds);
        if (inStock == null) {
            return products;
        }
        return products.stream().map(p -> withStock(p, inStock)).toList();
    }

    CatalogQueryPort.ProductView enrich(CatalogQueryPort.ProductView product) {
        if (product == null) {
            return null;
        }
        return enrich(List.of(product)).get(0);
    }

    private Set<String> inStock(Collection<String> skuIds) {
        try {
            return stockAvailabilityQueryPort.filterAvailable(skuIds);
        } catch (RuntimeException ex) {
            log.warn("Stock availability lookup failed for {} sku(s); serving catalog availability: {}",
                    skuIds.size(), ex.getMessage());
            return null;
        }
    }

    private static CatalogQueryPort.ProductView withStock(CatalogQueryPort.ProductView p, Set<String> inStock) {
        if (p.variants() == null) {
            return p;
        }
        List<CatalogQueryPort.VariantView> variants = p.variants().stream()
                .map(v -> v.available() && v.skuId() != null && !inStock.contains(v.skuId())
                        ? new CatalogQueryPort.VariantView(v.skuId(), v.displayName(), v.price(),
                                v.originalPrice(), v.currency(), false, v.attributeValues(), v.parcel())
                        : v)
                .filter(Objects::nonNull)
                .toList();
        return new CatalogQueryPort.ProductView(p.productId(), p.name(), p.description(), p.imageUrls(),
                variants, p.rating());
    }
}
