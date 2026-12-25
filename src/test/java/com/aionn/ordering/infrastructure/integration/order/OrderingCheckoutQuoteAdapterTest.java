package com.aionn.ordering.infrastructure.integration.order;

import com.aionn.contracts.port.ordering.CheckoutQuotePort;
import com.aionn.ordering.application.port.out.CatalogPricingGateway;
import com.aionn.ordering.application.port.out.ShippingGateway;
import com.aionn.ordering.application.port.out.VoucherGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderingCheckoutQuoteAdapterTest {

    private static final String MERCHANT = "merchant-1";
    private static final String USER = "user-1";
    private static final String CURRENCY = "VND";

    @Mock
    private CatalogPricingGateway pricingGateway;

    @Mock
    private ShippingGateway shippingGateway;

    @Mock
    private VoucherGateway voucherGateway;

    private OrderingCheckoutQuoteAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new OrderingCheckoutQuoteAdapter(pricingGateway, shippingGateway, voucherGateway);
    }

    @Test
    void previewsPlatformShopAndShippingVoucherDiscounts() {
        CatalogPricingGateway.SkuPricing sku = new CatalogPricingGateway.SkuPricing(
                "sku-1", MERCHANT, "wh-1", BigDecimal.valueOf(100), CURRENCY, true,
                List.of("cat-1"), null, new CatalogPricingGateway.SkuPricing.Parcel(500, null, null, null));
        when(pricingGateway.resolve(List.of("sku-1"))).thenReturn(Map.of("sku-1", sku));
        when(shippingGateway.quote(eq("ucp-quote"), eq(MERCHANT), any(), eq(CURRENCY), anyList(), any()))
                .thenReturn(new ShippingGateway.ShippingQuote(BigDecimal.valueOf(30000), CURRENCY));
        when(voucherGateway.describe("PLAT10")).thenReturn(new VoucherGateway.VoucherInfo(true, null, false));
        when(voucherGateway.describe("SHOP20")).thenReturn(new VoucherGateway.VoucherInfo(true, MERCHANT, false));
        when(voucherGateway.describe("SHIP30")).thenReturn(new VoucherGateway.VoucherInfo(true, null, true));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("PLAT10"), isNull(), any(), eq(CURRENCY),
                eq(List.of("cat-1"))))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.TEN, CURRENCY, true, null));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("SHOP20"), isNull(), any(), eq(CURRENCY),
                eq(List.of("cat-1"))))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.valueOf(20), CURRENCY, true, null));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("SHIP30"), isNull(), any(), eq(CURRENCY),
                eq(List.of("cat-1"))))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.valueOf(30000), CURRENCY, true, null, true));

        CheckoutQuotePort.Quote quote = adapter.quote(new CheckoutQuotePort.QuoteRequest(
                USER,
                List.of(new CheckoutQuotePort.Line("sku-1", 2)),
                CURRENCY,
                null,
                new CheckoutQuotePort.ShippingAddress("addr-1", "Buyer", "+8490", "123 Main", "W", "D", "P", "VN"),
                List.of("PLAT10", "SHOP20", "SHIP30"),
                null));

        assertThat(quote.currency()).isEqualTo(CURRENCY);
        assertThat(quote.subtotalMinor()).isEqualTo(200L);
        assertThat(quote.shippingMinor()).isEqualTo(30000L);
        assertThat(quote.discountMinor()).isEqualTo(30030L);
        assertThat(quote.totalMinor()).isEqualTo(170L);
        assertThat(quote.appliedDiscounts()).containsExactly(
                new CheckoutQuotePort.AppliedDiscount("PLAT10", 10L, false),
                new CheckoutQuotePort.AppliedDiscount("SHOP20", 20L, false),
                new CheckoutQuotePort.AppliedDiscount("SHIP30", 30000L, true));
        verify(voucherGateway).preview(eq(USER), eq(MERCHANT), eq("PLAT10"), isNull(),
                argThat((BigDecimal amount) -> amount.compareTo(BigDecimal.valueOf(200)) == 0), eq(CURRENCY),
                eq(List.of("cat-1")));
        verify(voucherGateway).preview(eq(USER), eq(MERCHANT), eq("SHOP20"), isNull(),
                argThat((BigDecimal amount) -> amount.compareTo(BigDecimal.valueOf(190)) == 0), eq(CURRENCY),
                eq(List.of("cat-1")));
        verify(voucherGateway).preview(eq(USER), eq(MERCHANT), eq("SHIP30"), isNull(),
                argThat((BigDecimal amount) -> amount.compareTo(BigDecimal.valueOf(200)) == 0), eq(CURRENCY),
                eq(List.of("cat-1")));
    }

    @Test
    void unknownVoucherSelectionDoesNotBreakQuoteAndReturnsGrossTotals() {
        CatalogPricingGateway.SkuPricing sku = new CatalogPricingGateway.SkuPricing(
                "sku-1", MERCHANT, "wh-1", BigDecimal.valueOf(100), CURRENCY, true,
                List.of(), null, new CatalogPricingGateway.SkuPricing.Parcel(500, null, null, null));
        when(pricingGateway.resolve(List.of("sku-1"))).thenReturn(Map.of("sku-1", sku));
        when(shippingGateway.quote(eq("ucp-quote"), eq(MERCHANT), any(), eq(CURRENCY), anyList(), any()))
                .thenReturn(new ShippingGateway.ShippingQuote(BigDecimal.valueOf(30000), CURRENCY));
        when(voucherGateway.describe("UNKNOWN")).thenReturn(new VoucherGateway.VoucherInfo(false, null, false));

        CheckoutQuotePort.Quote quote = adapter.quote(new CheckoutQuotePort.QuoteRequest(
                USER,
                List.of(new CheckoutQuotePort.Line("sku-1", 2)),
                CURRENCY,
                null,
                new CheckoutQuotePort.ShippingAddress("addr-1", "Buyer", "+8490", "123 Main", "W", "D", "P", "VN"),
                List.of("UNKNOWN"),
                null));

        assertThat(quote.discountMinor()).isZero();
        assertThat(quote.totalMinor()).isEqualTo(30200L);
        assertThat(quote.appliedDiscounts()).isEmpty();
    }

    @Test
    void previewReceivesOrderIdAndSkipsUnusableVoucher() {
        CatalogPricingGateway.SkuPricing sku = new CatalogPricingGateway.SkuPricing(
                "sku-1", MERCHANT, "wh-1", BigDecimal.valueOf(100), CURRENCY, true,
                List.of(), null, new CatalogPricingGateway.SkuPricing.Parcel(500, null, null, null));
        when(pricingGateway.resolve(List.of("sku-1"))).thenReturn(Map.of("sku-1", sku));
        when(shippingGateway.quote(eq("ucp-quote"), eq(MERCHANT), any(), eq(CURRENCY), anyList(), any()))
                .thenReturn(new ShippingGateway.ShippingQuote(BigDecimal.valueOf(30000), CURRENCY));
        when(voucherGateway.describe("PLAT10")).thenReturn(new VoucherGateway.VoucherInfo(true, null, false));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("PLAT10"), eq("order-1"), any(), eq(CURRENCY),
                anyList()))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.ZERO, CURRENCY, false, "voucher-already-used"));

        CheckoutQuotePort.Quote quote = adapter.quote(new CheckoutQuotePort.QuoteRequest(
                USER,
                List.of(new CheckoutQuotePort.Line("sku-1", 2)),
                CURRENCY,
                null,
                new CheckoutQuotePort.ShippingAddress("addr-1", "Buyer", "+8490", "123 Main", "W", "D", "P", "VN"),
                List.of("PLAT10"),
                "order-1"));

        assertThat(quote.discountMinor()).isZero();
        assertThat(quote.totalMinor()).isEqualTo(30200L);
        assertThat(quote.appliedDiscounts()).isEmpty();
        verify(voucherGateway).preview(eq(USER), eq(MERCHANT), eq("PLAT10"), eq("order-1"), any(),
                eq(CURRENCY), anyList());
    }

    @Test
    void keepsTheValidVouchersWhenOneCodeIsUnknown() {
        CatalogPricingGateway.SkuPricing sku = new CatalogPricingGateway.SkuPricing(
                "sku-1", MERCHANT, "wh-1", BigDecimal.valueOf(100), CURRENCY, true,
                List.of(), null, new CatalogPricingGateway.SkuPricing.Parcel(500, null, null, null));
        when(pricingGateway.resolve(List.of("sku-1"))).thenReturn(Map.of("sku-1", sku));
        when(voucherGateway.describe("PLAT10")).thenReturn(new VoucherGateway.VoucherInfo(true, null, false));
        when(voucherGateway.describe("BOGUS")).thenReturn(new VoucherGateway.VoucherInfo(false, null, false));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("PLAT10"), isNull(), any(), eq(CURRENCY), anyList()))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.TEN, CURRENCY, true, null));

        // No destination yet: merchandise and its voucher are still priced; shipping is zero.
        CheckoutQuotePort.Quote quote = adapter.quote(new CheckoutQuotePort.QuoteRequest(
                USER,
                List.of(new CheckoutQuotePort.Line("sku-1", 1)),
                CURRENCY,
                null,
                null,
                List.of("PLAT10", "BOGUS"),
                null));

        assertThat(quote.shippingMinor()).isZero();
        assertThat(quote.discountMinor()).isEqualTo(10L);
        assertThat(quote.totalMinor()).isEqualTo(90L);
        assertThat(quote.appliedDiscounts())
                .containsExactly(new CheckoutQuotePort.AppliedDiscount("PLAT10", 10L, false));
        verify(voucherGateway, org.mockito.Mockito.never()).preview(any(), any(), eq("BOGUS"), any(), any(), any(),
                anyList());
    }

    @Test
    void keepsOnlyTheFirstValidVoucherForASlotWhenTwoCompete() {
        CatalogPricingGateway.SkuPricing sku = new CatalogPricingGateway.SkuPricing(
                "sku-1", MERCHANT, "wh-1", BigDecimal.valueOf(100), CURRENCY, true,
                List.of(), null, new CatalogPricingGateway.SkuPricing.Parcel(500, null, null, null));
        when(pricingGateway.resolve(List.of("sku-1"))).thenReturn(Map.of("sku-1", sku));
        when(voucherGateway.describe("FIRST")).thenReturn(new VoucherGateway.VoucherInfo(true, null, false));
        when(voucherGateway.describe("SECOND")).thenReturn(new VoucherGateway.VoucherInfo(true, null, false));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("FIRST"), isNull(), any(), eq(CURRENCY), anyList()))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.TEN, CURRENCY, true, null));

        CheckoutQuotePort.Quote quote = adapter.quote(new CheckoutQuotePort.QuoteRequest(
                USER,
                List.of(new CheckoutQuotePort.Line("sku-1", 1)),
                CURRENCY,
                null,
                null,
                List.of("FIRST", "SECOND"),
                null));

        assertThat(quote.appliedDiscounts())
                .containsExactly(new CheckoutQuotePort.AppliedDiscount("FIRST", 10L, false));
        verify(voucherGateway, org.mockito.Mockito.never()).preview(any(), any(), eq("SECOND"), any(), any(), any(),
                anyList());
    }

    @Test
    void previewLooksUpEachDistinctCodeOnceAndAtMostTheLookupBound() {
        CatalogPricingGateway.SkuPricing sku = new CatalogPricingGateway.SkuPricing(
                "sku-1", MERCHANT, "wh-1", BigDecimal.valueOf(100), CURRENCY, true,
                List.of(), null, new CatalogPricingGateway.SkuPricing.Parcel(500, null, null, null));
        when(pricingGateway.resolve(List.of("sku-1"))).thenReturn(Map.of("sku-1", sku));
        List<String> codes = new java.util.ArrayList<>();
        codes.add(" PLAT10 ");
        codes.add("PLAT10");
        for (int i = 0; i < 30; i++) {
            codes.add("UNKNOWN-" + i);
        }
        when(voucherGateway.describe("PLAT10")).thenReturn(new VoucherGateway.VoucherInfo(true, null, false));
        when(voucherGateway.describe(org.mockito.ArgumentMatchers.startsWith("UNKNOWN-")))
                .thenReturn(new VoucherGateway.VoucherInfo(false, null, false));
        when(voucherGateway.preview(eq(USER), eq(MERCHANT), eq("PLAT10"), isNull(), any(), eq(CURRENCY), anyList()))
                .thenReturn(new VoucherGateway.Discount(BigDecimal.TEN, CURRENCY, true, null));

        CheckoutQuotePort.Quote quote = adapter.quote(new CheckoutQuotePort.QuoteRequest(
                USER,
                List.of(new CheckoutQuotePort.Line("sku-1", 1)),
                CURRENCY,
                null,
                null,
                codes,
                null));

        assertThat(quote.discountMinor()).isEqualTo(10L);
        // PLAT10 once (its duplicate is skipped) plus nine unknown codes: the bound is 10 lookups.
        verify(voucherGateway, org.mockito.Mockito.times(1)).describe("PLAT10");
        verify(voucherGateway, org.mockito.Mockito.times(OrderingCheckoutQuoteAdapter.MAX_PREVIEW_VOUCHER_LOOKUPS - 1))
                .describe(org.mockito.ArgumentMatchers.startsWith("UNKNOWN-"));
        verify(voucherGateway, org.mockito.Mockito.never()).describe("UNKNOWN-9");
    }
}
