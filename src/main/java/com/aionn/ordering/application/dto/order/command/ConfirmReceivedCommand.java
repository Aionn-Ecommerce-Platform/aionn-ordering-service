package com.aionn.ordering.application.dto.order.command;

import com.aionn.sharedkernel.application.command.Command;

/**
 * Buyer confirms that a shipped order has been received ("Đã nhận hàng").
 * {@code userId} is the authenticated buyer; ownership is enforced by the service.
 */
public record ConfirmReceivedCommand(String orderId, String userId) implements Command {
}
