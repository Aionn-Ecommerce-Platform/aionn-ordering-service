package com.aionn.ucpcommerce.adapter.rest;

import com.aionn.contracts.port.catalog.CatalogQueryPort;
import com.aionn.contracts.port.inventory.StockAvailabilityQueryPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CatalogStockEnricherTest {

    private final StockAvailabilityQueryPort stock = mock(StockAvailabilityQueryPort.class);
    private final CatalogStockEnricher enricher = new CatalogStockEnricher(stock);

    private static CatalogQueryPort.VariantView variant(String skuId, boolean available) {
        return new CatalogQueryPort.VariantView(skuId, "V " + skuId, BigDecimal.TEN, "VND", available,
                Map.of("size", "M"));
    }

    private static CatalogQueryPort.ProductView product(String id, CatalogQueryPort.VariantView... variants) {
        return new CatalogQueryPort.ProductView(id, "P " + id, "d", List.of(), List.of(variants),
                new CatalogQueryPort.RatingView(4.5, 2));
    }

    @Test
    void marksVariantsInventoryCannotShipAsOutOfStock() {
        when(stock.filterAvailable(any())).thenReturn(Set.of("sku-in"));
        CatalogQueryPort.ProductView view = product("p1", variant("sku-in", true), variant("sku-out", true),
                variant("sku-already-out", false));

        CatalogQueryPort.ProductView enriched = enricher.enrich(view);

        assertThat(enriched.variants()).extracting(CatalogQueryPort.VariantView::skuId)
                .containsExactly("sku-in", "sku-out", "sku-already-out");
        assertThat(enriched.variants()).extracting(CatalogQueryPort.VariantView::available)
                .containsExactly(true, false, false);
        // The rest of the product is untouched.
        assertThat(enriched.productId()).isEqualTo("p1");
        assertThat(enriched.rating()).isEqualTo(view.rating());
        assertThat(enriched.variants().get(0).attributeValues()).containsEntry("size", "M");
    }

    @Test
    void onlyAsksAboutVariantsCatalogConsidersAvailable() {
        when(stock.filterAvailable(any())).thenReturn(Set.of("sku-in"));
        CatalogQueryPort.ProductView view = product("p1", variant("sku-in", true), variant("sku-out", true),
                variant("sku-already-out", false));

        enricher.enrich(List.of(view));

        org.mockito.Mockito.verify(stock).filterAvailable(List.of("sku-in", "sku-out"));
    }

    @Test
    void servesTheCatalogViewWhenInventoryCannotAnswer() {
        when(stock.filterAvailable(any())).thenThrow(new IllegalStateException("inventory down"));
        CatalogQueryPort.ProductView view = product("p1", variant("sku-1", true));

        assertThat(enricher.enrich(view).variants().get(0).available()).isTrue();
        assertThat(enricher.enrich(List.of(view))).hasSize(1);
    }

    @Test
    void leavesAvailableVariantsWithoutSkuUntouched() {
        when(stock.filterAvailable(any())).thenReturn(Set.of("sku-in"));
        CatalogQueryPort.VariantView noSku = new CatalogQueryPort.VariantView(null, "No sku", BigDecimal.TEN, "VND",
                true, Map.of());
        CatalogQueryPort.ProductView view = product("p1", noSku, variant("sku-out", true));

        CatalogQueryPort.ProductView enriched = enricher.enrich(view);

        assertThat(enriched.variants().get(0).available()).isTrue();
        assertThat(enriched.variants().get(1).available()).isFalse();
    }

    @Test
    void passesThroughEmptyInputsAndVariantsWithoutAvailability() {
        assertThat(enricher.enrich((List<CatalogQueryPort.ProductView>) null)).isNull();
        assertThat(enricher.enrich(List.of())).isEmpty();
        assertThat(enricher.enrich((CatalogQueryPort.ProductView) null)).isNull();

        CatalogQueryPort.ProductView onlyUnavailable = product("p2", variant("sku-x", false));
        assertThat(enricher.enrich(onlyUnavailable)).isSameAs(onlyUnavailable);
        org.mockito.Mockito.verifyNoInteractions(stock);
    }
}
