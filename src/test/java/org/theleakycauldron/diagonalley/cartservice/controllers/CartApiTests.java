package org.theleakycauldron.diagonalley.cartservice.controllers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderItem;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.support.AbstractApiTests;

class CartApiTests extends AbstractApiTests {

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

        verify(paymentService).getPaymentLink(any(Order.class));
        List<Order> orders = orderRepository.findAllOrdersByUserId(user);
        assertThat(orders).hasSize(1);
        assertThat(orders.get(0).getOrderStatus()).isEqualTo(OrderStatus.CREATED);
        assertThat(orders.get(0).getBillAmount()).isEqualTo(200.0);
        assertThat(cartRepository.findCartByUserId(user)).isEmpty();
    }

    // ---- A3: the cart owner must come from the token ----

    @Disabled("A3: GET /cart-service trusts the userId query parameter")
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

    @Disabled("A3: PUT /cart-service/item trusts the userId query parameter")
    @Test
    void updateItem_cannotChangeAnotherUsersCart() throws Exception {
        String owner = uniqueEmail();
        String productUuid = cartWithOneItem(owner);

        updateQuantity(token, owner, productUuid, 9);

        assertThat(storedCartItems(owner)).extracting(StoredItem::quantity).containsExactly(1);
    }

    @Disabled("A3: DELETE /cart-service/clear trusts the userId query parameter")
    @Test
    void clearCart_cannotClearAnotherUsersCart() throws Exception {
        String owner = uniqueEmail();
        cartWithOneItem(owner);

        mvc.perform(delete("/cart-service/clear").header("Authorization", token).param("userId", owner));

        assertThat(cartRepository.findCartByUserId(owner)).isPresent();
    }

    @Disabled("A3: POST /cart-service/checkout trusts the userId query parameter")
    @Test
    void checkout_cannotCheckOutAnotherUsersCart() throws Exception {
        String owner = uniqueEmail();
        cartWithOneItem(owner);

        checkout(token, owner);

        assertThat(cartRepository.findCartByUserId(owner)).isPresent();
        assertThat(orderRepository.findAllOrdersByUserId(owner)).isEmpty();
    }

    // ---- A6: the price comes from the product ----

    @Disabled("A6: the unit price is whatever the request sends")
    @Test
    void addItem_storesThePriceOfTheProductNotTheRequestedOne() throws Exception {
        String productUuid = createProduct(user, 200.0, 10.0);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, 1, 1.0).andExpect(status().isOk());

        assertThat(storedCartItems(user)).extracting(StoredItem::unitPrice).containsExactly(180.0);
    }

    @Disabled("A6: an unknown product is accepted")
    @Test
    void addItem_withUnknownProduct_returns404() throws Exception {
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, UUID.randomUUID().toString(), 1, 10.0).andExpect(status().isNotFound());
    }

    // ---- B1: missing cart and item ----

    @Disabled("B1: the NoCartFound handler has the wrong parameter type, so it fails and the error escapes")
    @Test
    void updateItem_whenUserHasNoCart_returns404() throws Exception {
        updateQuantity(token, user, UUID.randomUUID().toString(), 1).andExpect(status().isNotFound());
    }

    @Disabled("B1: the NoCartFound handler has the wrong parameter type, so it fails and the error escapes")
    @Test
    void removeItem_whenUserHasNoCart_returns404() throws Exception {
        deleteWithBody("/cart-service/item", token, Map.of("productId", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());
    }

    @Disabled("B1: the NoItemFoundInCart handler has the wrong parameter type, so it fails and the error escapes")
    @Test
    void updateItem_whenItemIsNotInTheCart_returns404() throws Exception {
        getCart(token, user).andExpect(status().isOk());

        updateQuantity(token, user, UUID.randomUUID().toString(), 1).andExpect(status().isNotFound());
    }

    // ---- C2, C3: order items ----

    @Disabled("C2/C3: order items are never linked to their order, so the stored order has none")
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

    @Disabled("C12: a quantity of zero or less is accepted when adding")
    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void addItem_withNonPositiveQuantity_returns400(int quantity) throws Exception {
        String productUuid = createProduct(user, 100.0, 0.0);
        getCart(token, user).andExpect(status().isOk());

        addToCart(token, productUuid, quantity, 100.0).andExpect(status().isBadRequest());
    }

    @Disabled("C12: a negative quantity is accepted when updating")
    @Test
    void updateItem_withNegativeQuantity_returns400() throws Exception {
        String productUuid = cartWithOneItem(user);

        updateQuantity(token, user, productUuid, -1).andExpect(status().isBadRequest());
    }
}
