package com.aionn.ordering.application.port.in.order;

import com.aionn.ordering.application.dto.order.command.ConfirmReceivedCommand;
import com.aionn.ordering.application.dto.order.result.OrderResult;

public interface ConfirmReceivedInputPort {
    OrderResult execute(ConfirmReceivedCommand command);
}
