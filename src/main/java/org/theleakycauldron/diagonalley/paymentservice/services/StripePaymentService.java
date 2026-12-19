package org.theleakycauldron.diagonalley.paymentservice.services;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.paymentservice.dtos.DiagonAlleyPaymentSessionDTO;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.StripeSessionNotCreatedException;

import com.stripe.Stripe;
import com.stripe.exception.InvalidRequestException;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;

@Service
public class StripePaymentService implements DiagonAlleyPaymentService {
    


    @Value("${stripe.api.key}")
    private String stripeApiKey;

    @Value("${stripe.success.url}")
    private String successUrl;

    @Value("${stripe.cancel.url}")
    private String cancelUrl;

    @Override
    public DiagonAlleyPaymentSessionDTO createPaymentSession(Order order) {
        try {
            Stripe.apiKey = stripeApiKey;

            // Create line items for the session
            List<SessionCreateParams.LineItem> lineItems = new ArrayList<>();
            
            SessionCreateParams.LineItem lineItem = SessionCreateParams.LineItem.builder()
                .setPriceData(
                    SessionCreateParams.LineItem.PriceData.builder()
                        .setCurrency("inr")
                        .setUnitAmount(toPaise(order.getBillAmount()))
                        .setProductData(
                            SessionCreateParams.LineItem.PriceData.ProductData.builder()
                                .setName("Order #" + order.getTrackingNumber())
                                .setDescription("Payment for order " + order.getTrackingNumber())
                                .build()
                        )
                        .build()
                )
                .setQuantity(1L)
                .build();
            
            lineItems.add(lineItem);

            // Create the checkout session
            SessionCreateParams params = SessionCreateParams.builder()
                    .setExpiresAt((System.currentTimeMillis() / 1000) + (30 * 60))
                .setMode(SessionCreateParams.Mode.PAYMENT)
                .setSuccessUrl(successUrl + "?orderId=" + order.getUuid())
                .setCancelUrl(cancelUrl + "?orderId=" + order.getUuid())
                .addAllLineItem(lineItems)
                .setClientReferenceId(order.getTrackingNumber()) // To identify the order in webhooks
                .putMetadata("orderId", order.getTrackingNumber())
                .build();
            Session session = Session.create(params);
            return DiagonAlleyPaymentSessionDTO.builder()
                    .sessionId(session.getId())
                    .paymentLink(session.getUrl())
                    .build();
            
        } catch (Exception e) {
            throw new StripeSessionNotCreatedException("Error creating Stripe session", e);
        }
    }

    // Rupees to paise through BigDecimal, so 100.75 becomes 10075 and nothing is dropped
    private static long toPaise(double rupees) {
        return BigDecimal.valueOf(rupees).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    @Override
    public PaymentStatus getPaymentStatus(String sessionId) {
        return statusOf(retrieve(sessionId));
    }

    @Override
    public PaymentStatus closePaymentSession(String sessionId) {
        Session session = retrieve(sessionId);
        PaymentStatus known = statusOf(session);
        if (known != PaymentStatus.PENDING) {
            return known;
        }
        try {
            session.expire();
            return PaymentStatus.FAILED;
        } catch (InvalidRequestException refused) {
            // Stripe refuses to expire a session that is no longer open. The buyer may have paid between
            // the lookup and the expire call, so look again before answering.
            return statusOf(retrieve(sessionId));
        } catch (Exception e) {
            throw new PaymentStatusNotAvailableException("Could not close the payment session at Stripe", e);
        }
    }

    private Session retrieve(String sessionId) {
        try {
            Stripe.apiKey = stripeApiKey;
            return Session.retrieve(sessionId);
        } catch (Exception e) {
            throw new PaymentStatusNotAvailableException("Could not read the payment status from Stripe", e);
        }
    }

    private static PaymentStatus statusOf(Session session) {
        if ("paid".equals(session.getPaymentStatus())) {
            return PaymentStatus.SUCCESS;
        }
        if ("expired".equals(session.getStatus())) {
            return PaymentStatus.FAILED;
        }
        return PaymentStatus.PENDING;
    }

}
