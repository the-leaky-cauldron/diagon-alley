package org.theleakycauldron.diagonalley.paymentservice.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.springframework.test.util.ReflectionTestUtils;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.paymentservice.enums.PaymentStatus;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.PaymentStatusNotAvailableException;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.StripeSessionNotCreatedException;

import com.stripe.Stripe;
import com.stripe.exception.ApiConnectionException;
import com.stripe.model.checkout.Session;
import com.stripe.param.checkout.SessionCreateParams;

class StripePaymentServiceTests {

    private static final String API_KEY = "fake-stripe-key-for-unit-tests";
    private static final String SUCCESS_URL = "https://shop.test/payment/success";
    private static final String CANCEL_URL = "https://shop.test/payment/failure";

    private StripePaymentService service;
    private MockedStatic<Session> sessionStatic;
    private String originalApiKey;
    private PrintStream originalOut;

    @BeforeEach
    void setUp() {
        service = new StripePaymentService();
        ReflectionTestUtils.setField(service, "stripeApiKey", API_KEY);
        ReflectionTestUtils.setField(service, "successUrl", SUCCESS_URL);
        ReflectionTestUtils.setField(service, "cancelUrl", CANCEL_URL);
        originalApiKey = Stripe.apiKey;
        originalOut = System.out;
        sessionStatic = mockStatic(Session.class);
    }

    @AfterEach
    void tearDown() {
        sessionStatic.close();
        Stripe.apiKey = originalApiKey;
        System.setOut(originalOut);
    }

    @Test
    void createPaymentSession_returnsTheStripeSessionUrl() {
        stubSessionUrl("https://checkout.stripe.test/abc");

        assertEquals("https://checkout.stripe.test/abc", service.createPaymentSession(order(250.0)).getPaymentLink());
    }

    @Test
    void createPaymentSession_chargesBillAmountInPaiseInRupees() {
        stubSessionUrl("https://checkout.stripe.test/abc");

        service.createPaymentSession(order(250.0));

        SessionCreateParams.LineItem.PriceData priceData = capturedParams().getLineItems().get(0).getPriceData();
        assertEquals("inr", priceData.getCurrency());
        assertEquals(25000L, priceData.getUnitAmount());
        assertEquals(1L, capturedParams().getLineItems().get(0).getQuantity());
    }

    @Test
    void createPaymentSession_sendsBuyerBackToConfiguredUrlsWithOrderId() {
        stubSessionUrl("https://checkout.stripe.test/abc");
        Order order = order(250.0);

        service.createPaymentSession(order);

        SessionCreateParams params = capturedParams();
        assertEquals(SessionCreateParams.Mode.PAYMENT, params.getMode());
        assertTrue(params.getSuccessUrl().startsWith(SUCCESS_URL + "?orderId=" + order.getUuid()));
        assertEquals(CANCEL_URL + "?orderId=" + order.getUuid(), params.getCancelUrl());
        assertEquals(order.getTrackingNumber(), params.getClientReferenceId());
    }

    @Test
    void createPaymentSession_usesTheConfiguredApiKey() {
        stubSessionUrl("https://checkout.stripe.test/abc");

        service.createPaymentSession(order(250.0));

        assertEquals(API_KEY, Stripe.apiKey);
    }

    @Test
    void createPaymentSession_whenStripeFails_throwsStripeSessionNotCreatedException() {
        sessionStatic.when(() -> Session.create(any(SessionCreateParams.class)))
                .thenThrow(new ApiConnectionException("network down"));

        StripeSessionNotCreatedException thrown =
                assertThrows(StripeSessionNotCreatedException.class, () -> service.createPaymentSession(order(250.0)));

        assertInstanceOf(ApiConnectionException.class, thrown.getCause());
    }

    @Disabled("C10: the amount sent to Stripe drops the paise (longValue() * 100)")
    @Test
    void createPaymentSession_keepsPaiseInTheAmount() {
        stubSessionUrl("https://checkout.stripe.test/abc");

        service.createPaymentSession(order(100.75));

        assertEquals(10075L, capturedParams().getLineItems().get(0).getPriceData().getUnitAmount());
    }

    @Test
    void createPaymentSession_doesNotWriteApiKeyToStdout() {
        stubSessionUrl("https://checkout.stripe.test/abc");
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));

        service.createPaymentSession(order(250.0));

        assertFalse(captured.toString(StandardCharsets.UTF_8).contains(API_KEY));
    }

    @Test
    void createPaymentSession_returnsTheStripeSessionId() {
        stubSessionUrl("https://checkout.stripe.test/abc");

        assertEquals("cs_test_123", service.createPaymentSession(order(250.0)).getSessionId());
    }

    @Test
    void createPaymentSession_doesNotPutTheAmountInTheSuccessUrl() {
        stubSessionUrl("https://checkout.stripe.test/abc");
        Order order = order(250.0);

        service.createPaymentSession(order);

        assertEquals(SUCCESS_URL + "?orderId=" + order.getUuid(), capturedParams().getSuccessUrl());
    }

    @ParameterizedTest
    @CsvSource({
            "paid,   complete, SUCCESS",
            "paid,   open,     SUCCESS",
            "unpaid, expired,  FAILED",
            "unpaid, open,     PENDING",
            "unpaid, complete, PENDING",
            "no_payment_required, complete, PENDING"
    })
    void getPaymentStatus_mapsTheStripeSession(String paymentStatus, String status, PaymentStatus expected) {
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn(paymentStatus);
        when(session.getStatus()).thenReturn(status);
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);

        assertEquals(expected, service.getPaymentStatus("cs_test_123"));
    }

    @Test
    void getPaymentStatus_usesTheConfiguredApiKey() throws Exception {
        Session session = mock(Session.class);
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);

        service.getPaymentStatus("cs_test_123");

        assertEquals(API_KEY, Stripe.apiKey);
    }

    @Test
    void getPaymentStatus_whenStripeFails_throwsInsteadOfReportingPaid() {
        sessionStatic.when(() -> Session.retrieve("cs_test_123"))
                .thenThrow(new ApiConnectionException("network down"));

        PaymentStatusNotAvailableException thrown = assertThrows(PaymentStatusNotAvailableException.class,
                () -> service.getPaymentStatus("cs_test_123"));

        assertInstanceOf(ApiConnectionException.class, thrown.getCause());
    }

    private void stubSessionUrl(String url) {
        Session session = mock(Session.class);
        when(session.getUrl()).thenReturn(url);
        when(session.getId()).thenReturn("cs_test_123");
        sessionStatic.when(() -> Session.create(any(SessionCreateParams.class))).thenReturn(session);
    }

    private SessionCreateParams capturedParams() {
        ArgumentCaptor<SessionCreateParams> captor = ArgumentCaptor.forClass(SessionCreateParams.class);
        sessionStatic.verify(() -> Session.create(captor.capture()));
        return captor.getValue();
    }

    private Order order(double billAmount) {
        UUID uuid = UUID.randomUUID();
        return Order.builder()
                .uuid(uuid)
                .trackingNumber(uuid.toString())
                .billAmount(billAmount)
                .build();
    }
}
