package org.theleakycauldron.diagonalley.paymentservice.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import com.stripe.exception.InvalidRequestException;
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

    // ---- closePaymentSession ----

    /** A session that Stripe will expire when asked: it reads "open" until expire() is called, then "expired". */
    private Session expirableSession() throws Exception {
        Session session = mock(Session.class);
        AtomicBoolean expired = new AtomicBoolean();
        when(session.getPaymentStatus()).thenReturn("unpaid");
        when(session.getStatus()).thenAnswer(invocation -> expired.get() ? "expired" : "open");
        when(session.expire()).thenAnswer(invocation -> {
            expired.set(true);
            return session;
        });
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);
        return session;
    }

    private static InvalidRequestException stripeRefuses() {
        return new InvalidRequestException("This Session cannot be expired", null, null, null, 400, null);
    }

    @Test
    void closePaymentSession_expiresAnOpenSession_andReportsItClosed() throws Exception {
        Session session = expirableSession();

        assertEquals(PaymentStatus.FAILED, service.closePaymentSession("cs_test_123"));

        verify(session).expire();
    }

    @Test
    void closePaymentSession_forASessionThatAlreadyExpired_reportsItClosed() throws Exception {
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("unpaid");
        when(session.getStatus()).thenReturn("expired");
        // Stripe refuses to expire it again; that must not matter
        when(session.expire()).thenThrow(stripeRefuses());
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);

        assertEquals(PaymentStatus.FAILED, service.closePaymentSession("cs_test_123"));
    }

    @Test
    void closePaymentSession_forAPaidSession_reportsSuccessAndDoesNotExpireIt() throws Exception {
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("paid");
        when(session.getStatus()).thenReturn("complete");
        // A completed session cannot be expired, and Stripe says so
        when(session.expire()).thenThrow(stripeRefuses());
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);

        assertEquals(PaymentStatus.SUCCESS, service.closePaymentSession("cs_test_123"));
    }

    @Test
    void closePaymentSession_whenStripeWillNotCloseAnUnpaidSession_reportsPending() throws Exception {
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("unpaid");
        when(session.getStatus()).thenReturn("complete");
        when(session.expire()).thenThrow(stripeRefuses());
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);

        assertEquals(PaymentStatus.PENDING, service.closePaymentSession("cs_test_123"));
    }

    @Test
    void closePaymentSession_whenTheBuyerPaysBetweenTheLookupAndTheExpiry_looksAgainAndReportsSuccess() throws Exception {
        // Open at the lookup, then paid: Stripe refuses to expire it, and the second lookup shows the payment
        Session open = mock(Session.class);
        when(open.getPaymentStatus()).thenReturn("unpaid");
        when(open.getStatus()).thenReturn("open");
        when(open.expire()).thenThrow(stripeRefuses());
        Session paid = mock(Session.class);
        when(paid.getPaymentStatus()).thenReturn("paid");
        when(paid.getStatus()).thenReturn("complete");
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(open, paid);

        assertEquals(PaymentStatus.SUCCESS, service.closePaymentSession("cs_test_123"));

        verify(open).expire();
        sessionStatic.verify(() -> Session.retrieve("cs_test_123"), org.mockito.Mockito.times(2));
    }

    @Test
    void closePaymentSession_whenTheSessionExpiresByItselfBetweenTheLookupAndTheExpiry_reportsClosed() throws Exception {
        Session open = mock(Session.class);
        when(open.getPaymentStatus()).thenReturn("unpaid");
        when(open.getStatus()).thenReturn("open");
        when(open.expire()).thenThrow(stripeRefuses());
        Session expired = mock(Session.class);
        when(expired.getPaymentStatus()).thenReturn("unpaid");
        when(expired.getStatus()).thenReturn("expired");
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(open, expired);

        assertEquals(PaymentStatus.FAILED, service.closePaymentSession("cs_test_123"));
    }

    @Test
    void closePaymentSession_whenStripeCannotBeReachedForTheSecondLookup_throws() throws Exception {
        Session open = mock(Session.class);
        when(open.getPaymentStatus()).thenReturn("unpaid");
        when(open.getStatus()).thenReturn("open");
        when(open.expire()).thenThrow(stripeRefuses());
        sessionStatic.when(() -> Session.retrieve("cs_test_123"))
                .thenReturn(open).thenThrow(new ApiConnectionException("network down"));

        assertThrows(PaymentStatusNotAvailableException.class, () -> service.closePaymentSession("cs_test_123"));
    }

    @Test
    void closePaymentSession_whenStripeCannotBeReachedForTheLookup_throws() {
        sessionStatic.when(() -> Session.retrieve("cs_test_123"))
                .thenThrow(new ApiConnectionException("network down"));

        PaymentStatusNotAvailableException thrown = assertThrows(PaymentStatusNotAvailableException.class,
                () -> service.closePaymentSession("cs_test_123"));

        assertInstanceOf(ApiConnectionException.class, thrown.getCause());
    }

    @Test
    void closePaymentSession_whenStripeCannotBeReachedForTheExpiry_throwsInsteadOfReportingClosed() throws Exception {
        Session session = mock(Session.class);
        when(session.getPaymentStatus()).thenReturn("unpaid");
        when(session.getStatus()).thenReturn("open");
        when(session.expire()).thenThrow(new ApiConnectionException("network down"));
        sessionStatic.when(() -> Session.retrieve("cs_test_123")).thenReturn(session);

        PaymentStatusNotAvailableException thrown = assertThrows(PaymentStatusNotAvailableException.class,
                () -> service.closePaymentSession("cs_test_123"));

        assertInstanceOf(ApiConnectionException.class, thrown.getCause());
    }

    @Test
    void closePaymentSession_usesTheConfiguredApiKey() throws Exception {
        expirableSession();

        service.closePaymentSession("cs_test_123");

        assertEquals(API_KEY, Stripe.apiKey);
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
