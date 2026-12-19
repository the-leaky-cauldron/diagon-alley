package org.theleakycauldron.diagonalley.support;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartRepository;
import org.theleakycauldron.diagonalley.orderservice.repositories.DiagonAlleyOrderRepository;
import org.theleakycauldron.diagonalley.paymentservice.dtos.DiagonAlleyPaymentSessionDTO;
import org.theleakycauldron.diagonalley.paymentservice.services.DiagonAlleyPaymentService;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyElasticProductRepository;
import org.theleakycauldron.diagonalley.productservice.repositories.DiagonAlleyRDBProductRepository;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;

/**
 * Shared setup for tests that send real HTTP requests through the whole app: security filter,
 * controllers, advices, services and JPA on H2. All subclasses share one Spring context.
 * Tests are deliberately not transactional, so every request commits like in production.
 * Each test uses its own user email and product names instead of cleaning up.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:api_tests;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
public abstract class AbstractApiTests {

    protected static final String PAYMENT_LINK = "https://pay.test/session/abc";

    // Creating the real repository connects to Elasticsearch, and sending needs a Kafka broker
    @MockitoBean
    protected KafkaTemplate<String, String> kafkaTemplate;

    @MockitoBean
    protected DiagonAlleyElasticProductRepository elasticProductRepository;

    // The real one calls Stripe over the network
    @MockitoBean
    protected DiagonAlleyPaymentService paymentService;

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected DiagonAlleyRDBProductRepository productRepository;

    @Autowired
    protected DiagonAlleyRDBCartRepository cartRepository;

    @Autowired
    protected DiagonAlleyOrderRepository orderRepository;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Value("${jwt.secret}")
    private String jwtSecret;

    @BeforeEach
    void stubExternalServices() {
        when(kafkaTemplate.send(anyString(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(paymentService.createPaymentSession(org.mockito.ArgumentMatchers.any()))
                .thenAnswer(invocation -> DiagonAlleyPaymentSessionDTO.builder()
                        .sessionId("cs_test_" + UUID.randomUUID())
                        .paymentLink(PAYMENT_LINK)
                        .build());
    }

    // ---- identities and tokens ----

    protected static String uniqueEmail() {
        return "user-" + UUID.randomUUID() + "@diagon.test";
    }

    protected static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    protected String tokenFor(String email) {
        return tokenFor(email, new Date(System.currentTimeMillis() + 3_600_000));
    }

    protected String tokenFor(String email, Date expiration) {
        return Jwts.builder()
                .claim("email", email)
                .issuedAt(new Date(System.currentTimeMillis() - 7_200_000))
                .expiration(expiration)
                .signWith(signingKey())
                .compact();
    }

    protected String bearer(String email) {
        return "Bearer " + tokenFor(email);
    }

    private SecretKey signingKey() {
        return Keys.hmacShaKeyFor(jwtSecret.getBytes());
    }

    // ---- request helpers ----

    protected String json(Object body) throws Exception {
        return objectMapper.writeValueAsString(body);
    }

    protected JsonNode body(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected <T> T inTransaction(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(transactionManager).execute(status -> work.get());
    }

    protected String createCategory(String user, String name) throws Exception {
        mvc.perform(post("/product-service/category")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(Map.of("category", name))))
                .andExpect(status().isCreated());
        return name;
    }

    protected Map<String, Object> productRequest(String name, String category, double price, double discount) {
        return Map.of(
                "name", name,
                "description", "A test product",
                "manufacturer", unique("maker"),
                "productCategory", category,
                "price", price,
                "discount", discount,
                "imageUrl", "https://example.com/image.png",
                "tags", List.of("test"),
                "rating", 4.5);
    }

    /** Creates a category and a product through the API and returns the product uuid. */
    protected String createProduct(String user, double price, double discount) throws Exception {
        String category = createCategory(user, unique("category"));
        ResultActions result = mvc.perform(post("/product-service/product")
                        .header("Authorization", bearer(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json(productRequest(unique("product"), category, price, discount))))
                .andExpect(status().isCreated());
        return body(result).get("uuid").asText();
    }

    protected ResultActions getCart(String token, String userIdParam) throws Exception {
        return mvc.perform(get("/cart-service")
                .header("Authorization", token)
                .param("userId", userIdParam));
    }

    /** {@code price} is what an old client still sends. The server ignores it. */
    protected ResultActions addToCart(String token, String productUuid, int quantity, double price) throws Exception {
        return mvc.perform(post("/cart-service/item")
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(Map.of("productUuid", productUuid, "quantity", quantity, "price", price))));
    }

    /** Creates a product, puts it in the user's cart, checks out, and returns the new order's uuid. */
    protected String placeOrder(String email) throws Exception {
        String token = bearer(email);
        String productUuid = createProduct(email, 100.0, 0.0);
        getCart(token, email).andExpect(status().isOk());
        addToCart(token, productUuid, 2, 100.0).andExpect(status().isOk());
        mvc.perform(post("/cart-service/checkout").header("Authorization", token).param("userId", email))
                .andExpect(status().isOk());
        return orderRepository.findAllOrdersByUserId(email).get(0).getUuid().toString();
    }

    protected ResultActions deleteWithBody(String url, String token, Object body) throws Exception {
        return mvc.perform(delete(url)
                .header("Authorization", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json(body)));
    }

    /** A stored cart line, read back from the database. */
    protected record StoredItem(String productId, int quantity, Double unitPrice) {
    }

    protected List<StoredItem> storedCartItems(String userEmail) {
        return inTransaction(() -> cartRepository.findCartByUserId(userEmail)
                .map(cart -> cart.getItems().stream()
                        .map(i -> new StoredItem(i.getProductId(), i.getQuantity(), i.getUnitPrice()))
                        .toList())
                .orElse(null));
    }
}
