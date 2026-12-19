package org.theleakycauldron.diagonalley.cartservice.services.implementations;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mockito;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyAddItemToCartRequestDTO;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyAddItemToCartResponseDTO;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyDeleteCartResponseDTO;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyGetCartResponseDTO;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyPaymentResponseDTO;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyRemoveItemFromCartResponseDTO;
import org.theleakycauldron.diagonalley.cartservice.dtos.DiagonAlleyUpdateCartResponseDTO;
import org.theleakycauldron.diagonalley.cartservice.entities.Cart;
import org.theleakycauldron.diagonalley.cartservice.entities.CartItem;
import org.theleakycauldron.diagonalley.cartservice.exceptions.CartAlreadyEmptyException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.EmptyCartCheckoutException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.InvalidItemQuantityException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.NoCartFoundException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.NoItemFoundInCartException;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartItemRepository;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartRepository;
import org.theleakycauldron.diagonalley.inventoryservice.exceptions.InsufficientStockException;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.services.DiagonAlleyOrderService;
import org.theleakycauldron.diagonalley.paymentservice.dtos.DiagonAlleyPaymentSessionDTO;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.StripeSessionNotCreatedException;
import org.theleakycauldron.diagonalley.paymentservice.services.DiagonAlleyPaymentService;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductNotFoundException;
import org.theleakycauldron.diagonalley.productservice.services.DiagonAlleyProductService;

class DiagonAlleyCartServiceImplTests {

    // Checkout takes stock by product uuid, so its tests use real uuids
    private static final String PRODUCT_1 = "11111111-aaaa-4aaa-8aaa-aaaaaaaaaaaa";
    private static final String PRODUCT_2 = "22222222-bbbb-4bbb-8bbb-bbbbbbbbbbbb";

    private DiagonAlleyRDBCartRepository cartRepository;

    private DiagonAlleyOrderService orderService;

    private DiagonAlleyPaymentService paymentService;

    private DiagonAlleyRDBCartItemRepository cartItemRepository;

    private DiagonAlleyProductService productService;

    private DiagonAlleyStockService stockService;

    private EntityManager entityManager;

    private PlatformTransactionManager transactionManager;

    private DiagonAlleyCartServiceImpl service;

    @BeforeEach
    void setUp() {
        cartRepository = Mockito.mock(DiagonAlleyRDBCartRepository.class);
        orderService = Mockito.mock(DiagonAlleyOrderService.class);
        paymentService = Mockito.mock(DiagonAlleyPaymentService.class);
        cartItemRepository = Mockito.mock(DiagonAlleyRDBCartItemRepository.class);
        productService = Mockito.mock(DiagonAlleyProductService.class);
        stockService = Mockito.mock(DiagonAlleyStockService.class);
        entityManager = Mockito.mock(EntityManager.class);
        // Plenty of stock, so these tests keep testing the cart and not the stock check
        when(stockService.getAvailableQuantity(any())).thenReturn(Long.MAX_VALUE);
        when(stockService.takeStock(any(), org.mockito.ArgumentMatchers.anyInt())).thenReturn(true);
        transactionManager = Mockito.mock(PlatformTransactionManager.class);
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        when(productService.getSellingPrice(any())).thenReturn(10.0);
        service = new DiagonAlleyCartServiceImpl(cartRepository, orderService, paymentService, cartItemRepository,
                productService, stockService, new TransactionTemplate(transactionManager), entityManager,
                com.fasterxml.uuid.Generators.timeBasedReorderedGenerator());
    }

    @Test
    void addItemToCart_appendsItemAndUpdatesTotal() {
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("11111111-2222-3333-4444-555555555555"))
                .userId("user-1")
                .items(new ArrayList<>())
                .totalPrice(0.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        when(productService.getSellingPrice("product-1")).thenReturn(12.5);
        DiagonAlleyAddItemToCartRequestDTO request = new DiagonAlleyAddItemToCartRequestDTO("product-1", 2);

        DiagonAlleyAddItemToCartResponseDTO response = service.addItemToCart("user-1", request);

        assertEquals("user-1", response.getUserId());
        assertEquals("product-1", response.getProductId());
        assertEquals(2, response.getQuantity());
        assertEquals(25.0, response.getTotalPrice());
        assertEquals(1, cart.getItems().size());
        assertEquals(25.0, cart.getTotalPrice());
        assertEquals(cart, cart.getItems().get(0).getCart());
        verify(cartRepository).save(cart);
    }

    @Test
    void addItemToCart_createsCartWhenMissing() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());
        when(cartRepository.save(any(Cart.class))).thenAnswer(invocation -> invocation.getArgument(0));
        // The cart that was just created is the one found under the lock
        when(cartRepository.findLockedByUserId("user-1")).thenAnswer(invocation -> {
            ArgumentCaptor<Cart> created = ArgumentCaptor.forClass(Cart.class);
            verify(cartRepository).save(created.capture());
            return Optional.of(created.getValue());
        });

        DiagonAlleyAddItemToCartResponseDTO response =
                service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 1));

        ArgumentCaptor<Cart> cartCaptor = ArgumentCaptor.forClass(Cart.class);
        verify(cartRepository, atLeastOnce()).save(cartCaptor.capture());
        Cart saved = cartCaptor.getValue();
        assertEquals("user-1", saved.getUserId());
        assertEquals(1, saved.getItems().size());
        assertEquals("product-1", response.getProductId());
    }

    @Test
    void addItemToCart_mergesQuantityForSameProduct() {
        CartItem existing = CartItem.builder().productId("product-1").quantity(1).unitPrice(10.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(existing)))
                .totalPrice(10.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 2));

        assertEquals(1, cart.getItems().size());
        assertEquals(3, cart.getItems().get(0).getQuantity());
        assertEquals(30.0, cart.getTotalPrice());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, -10})
    void addItemToCart_rejectsNonPositiveQuantity(int quantity) {
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        assertThrows(InvalidItemQuantityException.class,
                () -> service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", quantity)));
        assertEquals(0, cart.getItems().size());
        assertEquals(0.0, cart.getTotalPrice());
    }

    @Test
    void removeItemFromCart_removesItemAndReducesTotal() {
        CartItem cartItem = CartItem.builder().productId("product-1").quantity(2).unitPrice(15.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("22222222-3333-4444-5555-666666666666"))
                .userId("user-1")
                .items(new ArrayList<>(List.of(cartItem)))
                .totalPrice(30.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        DiagonAlleyRemoveItemFromCartResponseDTO response = service.removeItemFromCart("user-1", "product-1");

        assertEquals("product-1", response.getProductId());
        assertEquals(0, cart.getItems().size());
        assertEquals(0.0, cart.getTotalPrice());
        verify(cartRepository).save(cart);
    }

    @Test
    void removeItemFromCart_withDuplicateRowsLeavesCorrectTotal() {
        Cart cart = Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(
                        CartItem.builder().productId("product-1").quantity(1).unitPrice(10.0).build(),
                        CartItem.builder().productId("product-1").quantity(1).unitPrice(10.0).build(),
                        CartItem.builder().productId("product-2").quantity(1).unitPrice(5.0).build()
                )))
                .totalPrice(25.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        service.removeItemFromCart("user-1", "product-1");

        assertEquals(1, cart.getItems().size());
        assertEquals(5.0, cart.getTotalPrice());
    }

    @Test
    void removeItemFromCart_throwsWhenCartMissing() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.empty());

        assertThrows(NoCartFoundException.class, () -> service.removeItemFromCart("user-1", "product-1"));
    }

    @Test
    void updateItemQuantity_withZeroRemovesItem() {
        CartItem cartItem = CartItem.builder().productId("product-1").quantity(2).unitPrice(12.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("33333333-4444-5555-6666-777777777777"))
                .userId("user-1")
                .items(new ArrayList<>(List.of(cartItem)))
                .totalPrice(24.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        DiagonAlleyUpdateCartResponseDTO response = service.updateItemQuantity("user-1", "product-1", 0);

        assertEquals("product-1", response.getProductId());
        assertEquals(0, cart.getItems().size());
        assertEquals(0.0, cart.getTotalPrice());
        verify(cartItemRepository).delete(cartItem);
        verify(cartRepository).save(cart);
    }

    @Test
    void updateItemQuantity_withPositiveQuantityUpdatesItem() {
        CartItem cartItem = CartItem.builder().productId("product-1").quantity(2).unitPrice(12.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("44444444-5555-6666-7777-888888888888"))
                .userId("user-1")
                .items(new ArrayList<>(List.of(cartItem)))
                .totalPrice(24.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        DiagonAlleyUpdateCartResponseDTO response = service.updateItemQuantity("user-1", "product-1", 3);

        assertEquals("product-1", response.getProductId());
        assertEquals(3, cartItem.getQuantity());
        assertEquals(36.0, cart.getTotalPrice());
        verify(cartItemRepository, never()).delete(any());
        verify(cartRepository).save(cart);
    }

    @Test
    void addItemToCart_beyondTheStock_throwsAndCreatesNoCart() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());
        when(stockService.getAvailableQuantity("product-1")).thenReturn(2L);

        assertThrows(InsufficientStockException.class,
                () -> service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 3)));

        verify(cartRepository, never()).save(any());
    }

    @Test
    void updateItemQuantity_beyondTheStock_throwsAndKeepsTheLine() {
        CartItem cartItem = CartItem.builder().productId("product-1").quantity(2).unitPrice(12.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(cartItem)))
                .totalPrice(24.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(stockService.getAvailableQuantity("product-1")).thenReturn(2L);

        assertThrows(InsufficientStockException.class, () -> service.updateItemQuantity("user-1", "product-1", 3));

        assertEquals(2, cartItem.getQuantity());
        verify(cartRepository, never()).save(any());
    }

    @Test
    void updateItemQuantity_toZero_doesNotLookAtTheStock() {
        CartItem cartItem = CartItem.builder().productId("product-1").quantity(2).unitPrice(12.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(cartItem)))
                .totalPrice(24.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);
        when(stockService.getAvailableQuantity("product-1")).thenReturn(0L);

        service.updateItemQuantity("user-1", "product-1", 0);

        assertEquals(0, cart.getItems().size());
        verify(stockService, never()).getAvailableQuantity(any());
    }

    @Test
    void updateItemQuantity_rejectsNegativeQuantity() {
        CartItem cartItem = CartItem.builder().productId("product-1").quantity(2).unitPrice(12.0).build();
        Cart cart = Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(cartItem)))
                .totalPrice(24.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));

        assertThrows(InvalidItemQuantityException.class, () -> service.updateItemQuantity("user-1", "product-1", -1));
        assertEquals(2, cartItem.getQuantity());
        assertEquals(24.0, cart.getTotalPrice());
    }

    @Test
    void updateItemQuantity_throwsWhenCartMissing() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.empty());

        assertThrows(NoCartFoundException.class, () -> service.updateItemQuantity("user-1", "product-1", 1));
    }

    @Test
    void updateItemQuantity_throwsWhenItemMissing() {
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("55555555-6666-7777-8888-999999999999"))
                .userId("user-1")
                .items(new ArrayList<>())
                .totalPrice(0.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));

        assertThrows(NoItemFoundInCartException.class, () -> service.updateItemQuantity("user-1", "product-1", 1));
    }

    @Test
    void getCart_createsCartWhenMissing() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());
        when(cartRepository.save(any(Cart.class))).thenAnswer(invocation -> invocation.getArgument(0));

        DiagonAlleyGetCartResponseDTO response = service.getCart("user-1");

        assertEquals("user-1", response.getUserId());
        assertEquals(0.0, response.getTotalPrice());
        assertEquals(0, response.getProducts().size());
        verify(cartRepository).save(any(Cart.class));
    }

    @Test
    void clearCart_deletesCartWhenPresent() {
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa"))
                .userId("user-1")
                .items(new ArrayList<>())
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));

        DiagonAlleyDeleteCartResponseDTO response = service.clearCart("user-1");

        assertEquals("user-1", response.getUserId());
        assertEquals("66666666-7777-8888-9999-aaaaaaaaaaaa", response.getCartId());
        verify(cartRepository).delete(cart);
    }

    @Test
    void clearCart_throwsWhenCartMissing() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.empty());

        assertThrows(CartAlreadyEmptyException.class, () -> service.clearCart("user-1"));
    }

    @Test
    void checkout_createsOrderDeletesCartAndReturnsPaymentLink() {
        Cart cart = Cart.builder()
                .uuid(UUID.fromString("77777777-8888-9999-aaaa-bbbbbbbbbbbb"))
                .userId("user-1")
                .items(new ArrayList<>(List.of(
                        CartItem.builder().productId(PRODUCT_1).quantity(2).unitPrice(15.0).build(),
                        CartItem.builder().productId(PRODUCT_2).quantity(1).unitPrice(20.0).build()
                )))
                .totalPrice(50.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(paymentService.createPaymentSession(any(Order.class))).thenReturn(session());

        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);

        DiagonAlleyPaymentResponseDTO response = service.checkout("user-1");

        verify(orderService).createOrder(orderCaptor.capture());
        verify(cartRepository).delete(cart);
        assertEquals("https://stripe.test/session", response.getPaymentLink());

        Order order = orderCaptor.getValue();
        assertEquals("user-1", order.getUserId());
        assertEquals(OrderStatus.CREATED, order.getOrderStatus());
        assertEquals(50.0, order.getBillAmount());
        assertEquals(2, order.getOrderItems().size());
        assertEquals(PRODUCT_1, order.getOrderItems().get(0).getProductId());
        assertNotNull(order.getTrackingNumber());
        assertFalse(order.isDeleted());
        assertEquals("cs_test_1", order.getStripeSessionId());
    }

    @Test
    void checkout_callsStripeBeforeAnyTransactionIsOpened() {
        Cart cart = cartWithOneItem();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(paymentService.createPaymentSession(any(Order.class))).thenReturn(session());

        service.checkout("user-1");

        InOrder inOrder = inOrder(paymentService, transactionManager, orderService, cartRepository);
        inOrder.verify(paymentService).createPaymentSession(any(Order.class));
        inOrder.verify(transactionManager).getTransaction(any());
        inOrder.verify(orderService).createOrder(any(Order.class));
        inOrder.verify(cartRepository).delete(cart);
        inOrder.verify(transactionManager).commit(any());
    }

    @Test
    void checkout_whenSavingTheOrderFails_rollsBackAndDoesNotDeleteTheCart() {
        Cart cart = cartWithOneItem();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(paymentService.createPaymentSession(any(Order.class))).thenReturn(session());
        when(orderService.createOrder(any(Order.class))).thenThrow(new IllegalStateException("database went away"));

        assertThrows(IllegalStateException.class, () -> service.checkout("user-1"));

        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
        verify(cartRepository, never()).delete(any(Cart.class));
    }

    @Test
    void checkout_whenDeletingTheCartFails_rollsBackTheOrderToo() {
        Cart cart = cartWithOneItem();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(paymentService.createPaymentSession(any(Order.class))).thenReturn(session());
        doThrow(new IllegalStateException("database went away")).when(cartRepository).delete(cart);

        assertThrows(IllegalStateException.class, () -> service.checkout("user-1"));

        // Order and cart share one transaction, so rolling it back undoes the order save as well
        verify(transactionManager).rollback(any());
        verify(transactionManager, never()).commit(any());
    }

    @Test
    void addItemToCart_usesTheSellingPriceOfTheProduct() {
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);
        when(productService.getSellingPrice("product-1")).thenReturn(180.0);

        DiagonAlleyAddItemToCartResponseDTO response =
                service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 2));

        assertEquals(180.0, cart.getItems().get(0).getUnitPrice());
        assertEquals(360.0, cart.getTotalPrice());
        assertEquals(360.0, response.getTotalPrice());
    }

    @Test
    void addItemToCart_whenProductIsUnknown_addsNothing() {
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(productService.getSellingPrice("product-1")).thenThrow(new ProductNotFoundException("Product not found"));

        assertThrows(ProductNotFoundException.class,
                () -> service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 1)));

        assertEquals(0, cart.getItems().size());
        verify(cartRepository, never()).save(any());
    }

    @Test
    void checkout_throwsWhenCartMissing() {
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty());

        assertThrows(NoCartFoundException.class, () -> service.checkout("user-1"));
    }

    @Test
    void checkout_keepsCartWhenPaymentFails() {
        Cart cart = cartWithOneItem();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(paymentService.createPaymentSession(any(Order.class))).thenThrow(new StripeSessionNotCreatedException("stripe down"));

        assertThrows(StripeSessionNotCreatedException.class, () -> service.checkout("user-1"));

        verify(cartRepository, never()).delete(any(Cart.class));
        verify(orderService, never()).createOrder(any());
    }

    @Test
    void checkout_linksEveryOrderItemToItsOrder() {
        Cart cart = cartWithOneItem();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(paymentService.createPaymentSession(any(Order.class))).thenReturn(session());
        ArgumentCaptor<Order> orderCaptor = ArgumentCaptor.forClass(Order.class);

        service.checkout("user-1");

        verify(orderService).createOrder(orderCaptor.capture());
        Order order = orderCaptor.getValue();
        assertEquals(1, order.getOrderItems().size());
        order.getOrderItems().forEach(item -> assertSame(order, item.getOrder()));
    }

    @Test
    void checkout_rejectsEmptyCart() {
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));

        assertThrows(EmptyCartCheckoutException.class, () -> service.checkout("user-1"));

        verify(orderService, never()).createOrder(any());
        verify(paymentService, never()).createPaymentSession(any());
    }

    @Test
    void addItemToCart_forAProductAlreadyInTheCart_takesTheCurrentPrice() {
        CartItem existing = CartItem.builder().productId("product-1").quantity(1).unitPrice(10.0).build();
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1")
                .items(new ArrayList<>(List.of(existing))).totalPrice(10.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);
        when(productService.getSellingPrice("product-1")).thenReturn(12.0);

        service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 2));

        assertEquals(1, cart.getItems().size());
        assertEquals(3, existing.getQuantity());
        assertEquals(12.0, existing.getUnitPrice());
        assertEquals(36.0, cart.getTotalPrice());
    }

    @Test
    void addItemToCart_roundsTheTotalToTwoDecimals() {
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);
        when(productService.getSellingPrice("product-1")).thenReturn(0.1);

        service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 3));

        assertEquals(0.3, cart.getTotalPrice());
    }

    @Test
    void addItemToCart_repairsATotalThatNoLongerMatchesTheLines() {
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(999.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.save(cart)).thenReturn(cart);

        service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 1));

        assertEquals(10.0, cart.getTotalPrice());
    }

    @Test
    void addItemToCart_whenAnotherRequestCreatedTheCartFirst_usesThatCart() {
        Cart winner = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty(), Optional.of(winner));
        when(cartRepository.save(any(Cart.class)))
                .thenThrow(new DataIntegrityViolationException("unique index idx_user_id"))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(winner));

        service.addItemToCart("user-1", new DiagonAlleyAddItemToCartRequestDTO("product-1", 1));

        assertEquals(1, winner.getItems().size());
    }

    @Test
    void getCart_whenAnotherRequestCreatedTheCartFirst_returnsThatCart() {
        Cart winner = Cart.builder().uuid(UUID.randomUUID()).userId("user-1").items(new ArrayList<>()).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.empty(), Optional.of(winner));
        when(cartRepository.save(any(Cart.class))).thenThrow(new DataIntegrityViolationException("unique index idx_user_id"));

        DiagonAlleyGetCartResponseDTO response = service.getCart("user-1");

        assertEquals("user-1", response.getUserId());
    }

    @Test
    void removeItemFromCart_recalculatesTheTotalFromTheRemainingLines() {
        Cart cart = Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(
                        CartItem.builder().productId("product-1").quantity(1).unitPrice(10.0).build(),
                        CartItem.builder().productId("product-2").quantity(3).unitPrice(5.0).build()
                )))
                .totalPrice(0.0)
                .build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));

        service.removeItemFromCart("user-1", "product-1");

        assertEquals(15.0, cart.getTotalPrice());
    }

    @Test
    void updateItemQuantity_recalculatesTheTotalFromTheLines() {
        CartItem first = CartItem.builder().productId("product-1").quantity(1).unitPrice(10.0).build();
        CartItem second = CartItem.builder().productId("product-2").quantity(1).unitPrice(5.0).build();
        Cart cart = Cart.builder().uuid(UUID.randomUUID()).userId("user-1")
                .items(new ArrayList<>(List.of(first, second))).totalPrice(0.0).build();
        when(cartRepository.findCartByUserId("user-1")).thenReturn(Optional.of(cart));
        when(cartRepository.findLockedByUserId("user-1")).thenReturn(Optional.of(cart));

        service.updateItemQuantity("user-1", "product-1", 4);

        assertEquals(45.0, cart.getTotalPrice());
    }

    private DiagonAlleyPaymentSessionDTO session() {
        return DiagonAlleyPaymentSessionDTO.builder()
                .sessionId("cs_test_1")
                .paymentLink("https://stripe.test/session")
                .build();
    }

    private Cart cartWithOneItem() {
        return Cart.builder()
                .uuid(UUID.randomUUID())
                .userId("user-1")
                .items(new ArrayList<>(List.of(CartItem.builder().productId(PRODUCT_1).quantity(2).unitPrice(15.0).build())))
                .totalPrice(30.0)
                .build();
    }
}
