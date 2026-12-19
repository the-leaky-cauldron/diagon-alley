package org.theleakycauldron.diagonalley.cartservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartRepository;
import org.springframework.test.web.servlet.ResultActions;
import org.theleakycauldron.diagonalley.cartservice.entities.Cart;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderItem;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.paymentservice.exceptions.StripeSessionNotCreatedException;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

// The spied repository below gives this class its own Spring context, so it needs its own database too
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:cart_api_tests;DB_CLOSE_DELAY=-1")
class CartApiTests extends AbstractApiTests {

    // Spied so that one test can make deleting the cart fail inside the checkout transaction
    @MockitoSpyBean
    private DiagonAlleyRDBCartRepository cartRepositorySpy;

    private final String user = uniqueEmail();
    private String token;

    @BeforeEach
    void signIn() {
        token = bearer(user);
    }

    private ResultActions updateQuantity(String authorization, String userIdParam, String productId, int quantity) throws Exception {
        return mvc.perform(put("/cart-service/item")
                .header("Authorization", authorization)
                .param("userId", userIdParam)
                .param("productId", productId)
                .param("quantity", String.valueOf(quantity)));
    }

    private ResultActions checkout(String authorization, String userIdParam) throws Exception {
        return mvc.perform(post("/cart-service/checkout")
                .header("Authorization", authorization)
                .param("userId", userIdParam));
    }

    /** Gives {@code email} a cart holding one unit of a fresh product, and returns the product uuid. */
    private String cartWithOneItem(String email) throws Exception {
        String productUuid = createProduct(email, 100.0, 0.0);
        getCart(bearer(email), email).andExpect(status().isOk());
        addToCart(bearer(email), productUuid, 1, 100.0).andExpect(status().isOk());
        return productUuid;
    }

    // ---- working behaviour ----

    @Test
    void getCart_createsAnEmptyCartForTheUser() throws Exception {
        getCart(token, user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user))
                .andExpect(jsonPath("$.products").isEmpty());

        assertThat(cartRepository.findCartByUserId(user)).isPresent();
    }

    @Test
    void addItem_putsTheProductInTheCart() throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, 3, 100.0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.productId").value(productUuid))
                .andExpect(jsonPath("$.quantity").value(3));

        List<StoredItem> items = storedCartItems(user);
        assertThat(items).hasSize(1);
        assertThat(items.get(0).productId()).isEqualTo(productUuid);
        assertThat(items.get(0).quantity()).isEqualTo(3);
    }

    @Test
    void updateItem_changesTheQuantity() throws Exception {
        String productUuid = cartWithOneItem(user);

        updateQuantity(token, user, productUuid, 5).andExpect(status().isOk());

        assertThat(storedCartItems(user)).extracting(StoredItem::quantity).containsExactly(5);
    }

    @Test
    void removeItem_takesTheProductOutOfTheCart() throws Exception {
        String productUuid = cartWithOneItem(user);

        deleteWithBody("/cart-service/item", token, Map.of("productId", productUuid))
                .andExpect(status().isOk());

        assertThat(storedCartItems(user)).isEmpty();
    }

    @Test
    void clearCart_deletesTheCart() throws Exception {
        cartWithOneItem(user);

        mvc.perform(delete("/cart-service/clear").header("Authorization", token).param("userId", user))
                .andExpect(status().isOk());

        assertThat(cartRepository.findCartByUserId(user)).isEmpty();
    }

    @Test
    void checkout_returnsThePaymentLinkAndStoresTheOrder() throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        getCart(token, user).andExpect(status().isOk());
        addToCart(token, productUuid, 2, 100.0).andExpect(status().isOk());

        checkout(token, user)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paymentLink").value(PAYMENT_LINK));

        verify(paymentService).createPaymentSession(any(Order.class));
        List<Order> orders = orderRepository.findAllOrdersByUserId(user);
        assertThat(orders).hasSize(1);
        assertThat(orders.get(0).getOrderStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(orders.get(0).getBillAmount()).isEqualTo(200.0);
        assertThat(orders.get(0).getStripeSessionId()).startsWith("cs_test_");
        assertThat(cartRepository.findCartByUserId(user)).isEmpty();
    }

    // ---- A3: the cart owner must come from the token ----

    @Test
    void getCart_ignoresAnotherUsersId() throws Exception {
        String owner = uniqueEmail();
        String productUuid = cartWithOneItem(owner);

        getCart(token, owner)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(user))
                .andExpect(jsonPath("$.products").isEmpty());

        assertThat(storedCartItems(owner)).extracting(StoredItem::productId).containsExactly(productUuid);
    }

    @Test
    void updateItem_cannotChangeAnotherUsersCart() throws Exception {
        String owner = uniqueEmail();
        String productUuid = cartWithOneItem(owner);

        updateQuantity(token, owner, productUuid, 9);

        assertThat(storedCartItems(owner)).extracting(StoredItem::quantity).containsExactly(1);
    }

    @Test
    void clearCart_cannotClearAnotherUsersCart() throws Exception {
        String owner = uniqueEmail();
        cartWithOneItem(owner);

        mvc.perform(delete("/cart-service/clear").header("Authorization", token).param("userId", owner));

        assertThat(cartRepository.findCartByUserId(owner)).isPresent();
    }

    @Test
    void checkout_cannotCheckOutAnotherUsersCart() throws Exception {
        String owner = uniqueEmail();
        cartWithOneItem(owner);

        checkout(token, owner);

        assertThat(cartRepository.findCartByUserId(owner)).isPresent();
        assertThat(orderRepository.findAllOrdersByUserId(owner)).isEmpty();
    }

    // ---- A6: the price comes from the product ----

    @Test
    void addItem_storesThePriceOfTheProductNotTheRequestedOne() throws Exception {
        String productUuid = createProduct(user, 200.0, 10.0);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, 1, 1.0).andExpect(status().isOk());

        assertThat(storedCartItems(user)).extracting(StoredItem::unitPrice).containsExactly(180.0);
    }

    @Test
    void addItem_withUnknownProduct_returns404() throws Exception {
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, UUID.randomUUID().toString(), 1, 10.0).andExpect(status().isNotFound());
    }

    @Test
    void addItem_responseTotalUsesTheProductPriceNotTheRequestedOne() throws Exception {
        String productUuid = createProduct(user, 200.0, 10.0);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, 2, 1.0)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPrice").value(360.0));

        getCart(token, user).andExpect(jsonPath("$.totalPrice").value(360.0));
    }

    @Test
    void addItem_whenRequestHasNoPriceField_works() throws Exception {
        String productUuid = createProduct(user, 50.0, 0.0);
        getCart(token, user).andExpect(status().isOk());

        mvc.perform(post("/cart-service/item")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("productUuid", productUuid, "quantity", 1))))
                .andExpect(status().isOk());

        assertThat(storedCartItems(user)).extracting(StoredItem::unitPrice).containsExactly(50.0);
    }

    @Test
    void addItem_withDeletedProduct_returns404() throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        var product = productRepository.findByUuid(UUID.fromString(productUuid)).orElseThrow();
        product.setDeleted(true);
        productRepository.save(product);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, 1, 100.0).andExpect(status().isNotFound());

        assertThat(storedCartItems(user)).isEmpty();
    }

    @Test
    void addItem_withMalformedProductId_returns404() throws Exception {
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, "not-a-uuid", 1, 10.0).andExpect(status().isNotFound());
    }

    // ---- C1: checkout order of work ----

    @Test
    void checkout_whenStripeFails_keepsTheCartAndStoresNoOrder() throws Exception {
        String productUuid = cartWithOneItem(user);
        when(paymentService.createPaymentSession(any(Order.class)))
                .thenThrow(new StripeSessionNotCreatedException("stripe down"));

        checkout(token, user).andExpect(status().isInternalServerError());

        assertThat(storedCartItems(user)).extracting(StoredItem::productId).containsExactly(productUuid);
        assertThat(orderRepository.findAllOrdersByUserId(user)).isEmpty();
    }

    @Test
    void checkout_whenTheTransactionFails_rollsBackTheOrderAndKeepsTheCart() throws Exception {
        String productUuid = cartWithOneItem(user);
        // The order is saved first, so it must be rolled back when deleting the cart fails
        doThrow(new IllegalStateException("database went away")).when(cartRepositorySpy).delete(any(Cart.class));

        checkout(token, user).andExpect(status().isInternalServerError());

        assertThat(orderRepository.findAllOrdersByUserId(user)).isEmpty();
        assertThat(storedCartItems(user)).extracting(StoredItem::productId).containsExactly(productUuid);
    }

    // ---- B1: missing cart and item ----

    @Test
    void updateItem_whenUserHasNoCart_returns404() throws Exception {
        updateQuantity(token, user, UUID.randomUUID().toString(), 1).andExpect(status().isNotFound());
    }

    @Test
    void removeItem_whenUserHasNoCart_returns404() throws Exception {
        deleteWithBody("/cart-service/item", token, Map.of("productId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Test
    void updateItem_whenItemIsNotInTheCart_returns404() throws Exception {
        getCart(token, user).andExpect(status().isOk());

        updateQuantity(token, user, UUID.randomUUID().toString(), 1).andExpect(status().isNotFound());
    }

    // ---- C2, C3: order items ----

    @Test
    void checkout_storesTheItemsOfTheOrder() throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        getCart(token, user).andExpect(status().isOk());
        addToCart(token, productUuid, 2, 100.0).andExpect(status().isOk());
        checkout(token, user).andExpect(status().isOk());

        List<OrderItem> items = inTransaction(() -> {
            Order order = orderRepository.findAllOrdersByUserId(user).get(0);
            return List.copyOf(order.getOrderItems());
        });

        assertThat(items).hasSize(1);
        assertThat(items.get(0).getProductId()).isEqualTo(productUuid);
        assertThat(items.get(0).getQuantity()).isEqualTo(2);
        assertThat(items.get(0).getUnitPrice()).isEqualTo(100.0);
    }

    // ---- C12: quantities ----

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void addItem_withNonPositiveQuantity_returns400(int quantity) throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, quantity, 100.0).andExpect(status().isBadRequest());
    }

    @Test
    void updateItem_withNegativeQuantity_returns400() throws Exception {
        String productUuid = cartWithOneItem(user);

        updateQuantity(token, user, productUuid, -1).andExpect(status().isBadRequest());
    }

    // ---- C4, C13, C12: new behaviour ----

    @Test
    void addItem_forAProductAlreadyInTheCart_mergesIntoOneLine() throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        getCart(token, user).andExpect(status().isOk());
        addToCart(token, productUuid, 2, 100.0).andExpect(status().isOk());
        addToCart(token, productUuid, 3, 100.0).andExpect(status().isOk());

        assertThat(storedCartItems(user)).extracting(StoredItem::productId, StoredItem::quantity, StoredItem::unitPrice)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(productUuid, 5, 100.0));
        assertThat(inTransaction(() -> cartRepository.findCartByUserId(user).orElseThrow().getTotalPrice())).isEqualTo(500.0);
    }

    @Test
    void addItem_whenTheUserHasNoCartYet_createsTheCart() throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);

        addToCart(token, productUuid, 1, 100.0).andExpect(status().isOk());

        assertThat(storedCartItems(user)).extracting(StoredItem::productId).containsExactly(productUuid);
    }

    @Test
    void addItem_withoutAProductId_returns400() throws Exception {
        mvc.perform(post("/cart-service/item")
                        .header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("quantity", 1))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void removeItem_withoutAProductId_returns400() throws Exception {
        deleteWithBody("/cart-service/item", token, Map.of())
                .andExpect(status().isBadRequest());
    }

    @Test
    void updateItem_withZero_removesTheLine() throws Exception {
        String productUuid = cartWithOneItem(user);

        updateQuantity(token, user, productUuid, 0).andExpect(status().isOk());

        assertThat(storedCartItems(user)).isEmpty();
    }

    @Test
    void checkout_withAnEmptyCart_returns409AndCreatesNoOrder() throws Exception {
        getCart(token, user).andExpect(status().isOk());

        checkout(token, user).andExpect(status().isConflict());

        assertThat(orderRepository.findAllOrdersByUserId(user)).isEmpty();
    }

    @Test
    void cart_twoCartsForOneUser_areRefusedByTheDatabase() {
        String email = uniqueEmail();
        cartRepository.saveAndFlush(Cart.builder().userId(email).uuid(UUID.randomUUID()).items(new java.util.ArrayList<>()).build());

        org.junit.jupiter.api.Assertions.assertThrows(org.springframework.dao.DataIntegrityViolationException.class,
                () -> cartRepository.saveAndFlush(Cart.builder().userId(email).uuid(UUID.randomUUID()).items(new java.util.ArrayList<>()).build()));
    }
}
