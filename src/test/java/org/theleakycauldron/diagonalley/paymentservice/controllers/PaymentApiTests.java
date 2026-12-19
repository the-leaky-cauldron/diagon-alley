package org.theleakycauldron.diagonalley.paymentservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.UUID;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

class PaymentApiTests extends AbstractApiTests {

    @Autowired
    private Environment environment;

    private OrderStatus statusOf(String orderUuid) {
        return orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow().getOrderStatus();
    }

    private void forceStatus(String orderUuid, OrderStatus orderStatus) {
        Order order = orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow();
        order.setOrderStatus(orderStatus);
        orderRepository.save(order);
    }

    @Test
    void failureCallback_isPublicAndAnswers200ForAnExistingOrder() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());

        mvc.perform(get("/payment/failure").param("orderId", orderUuid))
                .andExpect(status().isOk());
    }

    @Disabled("A4: anybody can mark an unpaid order as paid by calling the public success URL")
    @Test
    void successCallback_doesNotMarkAnUnpaidOrderAsPaid() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());

        mvc.perform(get("/payment/success").param("orderId", orderUuid).param("amount", "200"));

        assertThat(statusOf(orderUuid)).isNotEqualTo(OrderStatus.PAYMENT_COMPLETED);
    }

    @Disabled("A5: the public failure URL moves a paid order back to PAYMENT_PENDING")
    @Test
    void failureCallback_doesNotChangeAPaidOrder() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        forceStatus(orderUuid, OrderStatus.PAYMENT_COMPLETED);

        mvc.perform(get("/payment/failure").param("orderId", orderUuid));

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
    }

    @Disabled("B2: OrderNotFoundException answers 500, because its advice is not a @ControllerAdvice")
    @Test
    void failureCallback_forUnknownOrder_returns404() throws Exception {
        mvc.perform(get("/payment/failure").param("orderId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Disabled("B2: OrderNotFoundException answers 500, because its advice is not a @ControllerAdvice")
    @Test
    void successCallback_forUnknownOrder_returns404() throws Exception {
        mvc.perform(get("/payment/success").param("orderId", UUID.randomUUID().toString()).param("amount", "1"))
                .andExpect(status().isNotFound());
    }

    @Disabled("C9: stripe.cancel.url points to /payment/cancel, which the app does not serve")
    @Test
    void stripeCancelUrl_isAPathTheAppServes() throws Exception {
        String path = URI.create(environment.getProperty("stripe.cancel.url")).getPath();

        mvc.perform(get(path).param("orderId", UUID.randomUUID().toString()))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isNotEqualTo(404));
    }
}
