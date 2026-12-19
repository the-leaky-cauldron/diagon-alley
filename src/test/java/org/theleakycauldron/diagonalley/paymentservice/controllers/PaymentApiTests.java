package org.theleakycauldron.diagonalley.paymentservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException;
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

    @Test
    void successCallback_doesNotMarkAnUnpaidOrderAsPaid() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());

        mvc.perform(get("/payment/success").param("orderId", orderUuid).param("amount", "200"));

        assertThat(statusOf(orderUuid)).isNotEqualTo(OrderStatus.PAYMENT_COMPLETED);
    }

    @Test
    void failureCallback_doesNotChangeAPaidOrder() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        forceStatus(orderUuid, OrderStatus.PAYMENT_COMPLETED);

        mvc.perform(get("/payment/failure").param("orderId", orderUuid));

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
    }

    @Test
    void failureCallback_forAPaidOrder_returns409() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        forceStatus(orderUuid, OrderStatus.PAYMENT_COMPLETED);

        mvc.perform(get("/payment/failure").param("orderId", orderUuid))
                .andExpect(status().isConflict());
    }

    @Test
    void failureCallback_forAnUnpaidOrder_cancelsIt() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());

        mvc.perform(get("/payment/failure").param("orderId", orderUuid)).andExpect(status().isOk());

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.CANCELLED);
    }

    @Test
    void failureCallback_whenStripeWillNotCloseTheSession_returns409AndChangesNothing() throws Exception {
        String email = uniqueEmail();
        String orderUuid = placeOrder(email);
        clearInvocations(kafkaTemplate);
        when(paymentService.closePaymentSession(anyString())).thenReturn(PaymentStatus.PENDING);

        mvc.perform(get("/payment/failure").param("orderId", orderUuid))
                .andExpect(status().isConflict());

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.CREATED);
        assertThat(statusEventsFor(email)).isEmpty();
    }

    @Test
    void successCallback_forACancelledOrder_returns409WithoutAskingStripe() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        mvc.perform(get("/payment/failure").param("orderId", orderUuid)).andExpect(status().isOk());
        // Stripe would say paid, which must not matter: the order is cancelled and its stock is back
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.SUCCESS);

        mvc.perform(get("/payment/success").param("orderId", orderUuid))
                .andExpect(status().isConflict());

        verify(paymentService, never()).getPaymentStatus(anyString());
        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.CANCELLED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"send throws", "future fails"})
    void failureCallback_whenKafkaFails_keepsTheCancellationAndAnswers200(String how) throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        if (how.equals("send throws")) {
            when(kafkaTemplate.send(anyString(), anyString())).thenThrow(new IllegalStateException("broker down"));
        } else {
            when(kafkaTemplate.send(anyString(), anyString()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
        }

        mvc.perform(get("/payment/failure").param("orderId", orderUuid)).andExpect(status().isOk());

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.CANCELLED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"send throws", "future fails"})
    void successCallback_whenKafkaFails_keepsThePaymentAndAnswers200(String how) throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.SUCCESS);
        if (how.equals("send throws")) {
            when(kafkaTemplate.send(anyString(), anyString())).thenThrow(new IllegalStateException("broker down"));
        } else {
            when(kafkaTemplate.send(anyString(), anyString()))
                    .thenReturn(CompletableFuture.failedFuture(new IllegalStateException("broker down")));
        }

        mvc.perform(get("/payment/success").param("orderId", orderUuid)).andExpect(status().isOk());

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
    }

    @Test
    void successCallback_forAnUnpaidOrder_returns409AndLeavesTheOrderAlone() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.PENDING);

        mvc.perform(get("/payment/success").param("orderId", orderUuid))
                .andExpect(status().isConflict());

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.CREATED);
    }

    @Test
    void successCallback_forAPaidSession_completesTheOrderAndTakesTheAmountFromTheOrder() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.SUCCESS);

        // The amount in the URL is optional and ignored. The order was for 2 x 100.
        mvc.perform(get("/payment/success").param("orderId", orderUuid).param("amount", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("200")))
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Paid: ₹1."))));

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.PAYMENT_COMPLETED);
    }

    @Test
    void successCallback_asksStripeAboutTheSessionStoredOnTheOrder() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.SUCCESS);
        String sessionId = orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow().getStripeSessionId();

        mvc.perform(get("/payment/success").param("orderId", orderUuid)).andExpect(status().isOk());

        verify(paymentService).getPaymentStatus(sessionId);
    }

    @Test
    void successCallback_calledTwice_sendsExactlyOneKafkaEvent() throws Exception {
        String email = uniqueEmail();
        String orderUuid = placeOrder(email);
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.SUCCESS);

        mvc.perform(get("/payment/success").param("orderId", orderUuid)).andExpect(status().isOk());
        mvc.perform(get("/payment/success").param("orderId", orderUuid)).andExpect(status().isOk());

        verify(kafkaTemplate, times(1)).send(eq("order-status-changed"),
                argThat((String message) -> message.contains(email) && message.contains("PAYMENT_COMPLETED")));
        verify(paymentService, times(1)).getPaymentStatus(anyString());
    }

    @Test
    void successCallback_whenTheStatusLookupFails_returns502AndLeavesTheOrderAlone() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        when(paymentService.getPaymentStatus(anyString()))
                .thenThrow(new PaymentStatusNotAvailableException("stripe down", new RuntimeException("secret-detail")));

        mvc.perform(get("/payment/success").param("orderId", orderUuid))
                .andExpect(status().isBadGateway());

        assertThat(statusOf(orderUuid)).isEqualTo(OrderStatus.CREATED);
    }

    @Test
    void failureCallback_forUnknownOrder_returns404() throws Exception {
        mvc.perform(get("/payment/failure").param("orderId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void successCallback_forUnknownOrder_returns404() throws Exception {
        mvc.perform(get("/payment/success").param("orderId", UUID.randomUUID().toString()).param("amount", "1"))
                .andExpect(status().isNotFound());
    }

    @Test
    void stripeCancelUrl_isAPathTheAppServes() throws Exception {
        String path = URI.create(environment.getProperty("stripe.cancel.url")).getPath();
        // A real order: an unknown order id would also answer 404, which says nothing about the path
        String orderUuid = placeOrder(uniqueEmail());

        mvc.perform(get(path).param("orderId", orderUuid))
                .andExpect(status().isOk());
    }

    @Test
    void successCallback_showsThePaiseInTheMessage() throws Exception {
        String orderUuid = placeOrder(uniqueEmail());
        Order order = orderRepository.findOrderByUuid(UUID.fromString(orderUuid)).orElseThrow();
        order.setBillAmount(100.75);
        orderRepository.save(order);
        when(paymentService.getPaymentStatus(anyString())).thenReturn(PaymentStatus.SUCCESS);

        mvc.perform(get("/payment/success").param("orderId", orderUuid))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("\u20b9100.75")));
    }

    @Test
    void successCallback_withMalformedOrderId_returns400() throws Exception {
        mvc.perform(get("/payment/success").param("orderId", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void failureCallback_withMalformedOrderId_returns400() throws Exception {
        mvc.perform(get("/payment/failure").param("orderId", "not-a-uuid"))
                .andExpect(status().isBadRequest());
    }
}
