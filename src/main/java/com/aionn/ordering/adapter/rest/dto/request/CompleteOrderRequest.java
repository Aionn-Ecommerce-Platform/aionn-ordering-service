package com.aionn.ordering.adapter.rest.dto.request;

import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /orders/{id}/complete}. The reason is optional for a buyer confirming
 * receipt and mandatory for a system admin manually completing an order.
 */
public record CompleteOrderRequest(@Size(max = 500) String reason) {
}
