package org.theleakycauldron.diagonalley.cartservice.services.implementations;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.uuid.impl.TimeBasedReorderedGenerator;
import jakarta.persistence.EntityManager;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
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
import org.theleakycauldron.diagonalley.cartservice.exceptions.CartChangedException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.EmptyCartCheckoutException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.InvalidItemQuantityException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.NoCartFoundException;
import org.theleakycauldron.diagonalley.cartservice.exceptions.NoItemFoundInCartException;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartItemRepository;
import org.theleakycauldron.diagonalley.cartservice.repositories.DiagonAlleyRDBCartRepository;
import org.theleakycauldron.diagonalley.cartservice.services.DiagonAlleyCartService;
import org.theleakycauldron.diagonalley.commons.utils.DiagonAlleyUtils;
import org.theleakycauldron.diagonalley.inventoryservice.exceptions.InsufficientStockException;
import org.theleakycauldron.diagonalley.inventoryservice.services.DiagonAlleyStockService;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderItem;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;
import org.theleakycauldron.diagonalley.orderservice.services.DiagonAlleyOrderService;
import org.theleakycauldron.diagonalley.paymentservice.dtos.DiagonAlleyPaymentSessionDTO;
import org.theleakycauldron.diagonalley.paymentservice.services.DiagonAlleyPaymentService;
import org.theleakycauldron.diagonalley.productservice.exceptions.ProductNotFoundException;
import org.theleakycauldron.diagonalley.productservice.services.DiagonAlleyProductService;

@Slf4j
@Service
public class DiagonAlleyCartServiceImpl implements DiagonAlleyCartService {

    private final DiagonAlleyRDBCartRepository cartRepository;
    private final DiagonAlleyOrderService orderService;
    private final DiagonAlleyPaymentService paymentService;
    private final DiagonAlleyRDBCartItemRepository cartItemRepository;
    private final DiagonAlleyProductService productService;
    private final DiagonAlleyStockService stockService;
    private final TransactionTemplate transactionTemplate;
    private final EntityManager entityManager;
    private final TimeBasedReorderedGenerator timeBasedReorderedGenerator;

    // What a cart line was when it was read: product, quantity and unit price
    private record CartLine(String productId, int quantity, Double unitPrice) {
        static CartLine of(CartItem item) {
            return new CartLine(item.getProductId(), item.getQuantity(), item.getUnitPrice());
        }
    }

    public DiagonAlleyCartServiceImpl(
        DiagonAlleyRDBCartRepository cartRepository,
        DiagonAlleyOrderService orderService,
        DiagonAlleyPaymentService paymentService,
        DiagonAlleyRDBCartItemRepository cartItemRepository,
        DiagonAlleyProductService productService,
        DiagonAlleyStockService stockService,
        TransactionTemplate transactionTemplate,
        EntityManager entityManager,
        TimeBasedReorderedGenerator timeBasedReorderedGenerator
    ) {
        this.cartRepository = cartRepository;
        this.orderService = orderService;
        this.paymentService = paymentService;
        this.cartItemRepository = cartItemRepository;
        this.productService = productService;
        this.stockService = stockService;
        this.transactionTemplate = transactionTemplate;
        this.entityManager = entityManager;
        this.timeBasedReorderedGenerator = timeBasedReorderedGenerator;
    }


    @Override
    public DiagonAlleyAddItemToCartResponseDTO addItemToCart(String userId, DiagonAlleyAddItemToCartRequestDTO request) {

        if(request.getQuantity() < 1) {
            throw new InvalidItemQuantityException("Quantity must be at least 1");
        }

        LocalDateTime now = LocalDateTime.now();

        // The buyer does not set the price. The product's own selling price is used.
        double unitPrice = productService.getSellingPrice(request.getProductUuid());

        // The line is added under the same row lock that checkout takes, so the two cannot collide. If checkout
        // took the cart in the meantime, the next round starts a new one: the item is never lost.
        for(int attempt = 0; attempt < 3; attempt++) {
            // A user without a cart gets one, after the stock check so that a refused request leaves nothing behind.
            // Outside the transaction: losing the race to create the cart is handled in createCart.
            if(cartRepository.findCartByUserId(userId).isEmpty()) {
                requireAvailable(request.getProductUuid(), request.getQuantity());
                createCart(userId);
            }
            DiagonAlleyAddItemToCartResponseDTO response =
                    transactionTemplate.execute(status -> addToLockedCart(userId, request, unitPrice, now));
            if(response != null) {
                return response;
            }
        }
        throw new CartChangedException("The cart keeps changing, please try again");

    }

    // Returns null when the cart is gone: checkout took it between creating it and locking it
    private DiagonAlleyAddItemToCartResponseDTO addToLockedCart(
            String userId, DiagonAlleyAddItemToCartRequestDTO request, double unitPrice, LocalDateTime now) {

        Cart cart = readLocked(userId).orElse(null);
        if(cart == null) {
            return null;
        }

        // Checked before the cart is changed, so a refused request leaves nothing behind
        int alreadyInCart = cart.getItems().stream()
                .filter(item -> item.getProductId().equals(request.getProductUuid()))
                .findFirst()
                .map(CartItem::getQuantity)
                .orElse(0);
        requireAvailable(request.getProductUuid(), (long) alreadyInCart + request.getQuantity());

        // One line per product: adding it again raises the quantity, at today's price
        Optional<CartItem> existingItem = cart.getItems().stream()
                .filter(item -> item.getProductId().equals(request.getProductUuid()))
                .findFirst();
        if(existingItem.isPresent()) {
            CartItem cartItem = existingItem.get();
            cartItem.setQuantity(cartItem.getQuantity() + request.getQuantity());
            cartItem.setUnitPrice(unitPrice);
        } else {
            CartItem cartItem = CartItem.builder()
                                    .productId(request.getProductUuid())
                                    .quantity(request.getQuantity())
                                    .unitPrice(unitPrice)
                                    .build();
            cartItem.setCart(cart);
            cart.getItems().add(cartItem);
        }

        cart.setUpdatedAt(now);
        recalculateTotal(cart);

        Cart updatedCart = cartRepository.save(cart);

        return DiagonAlleyUtils.convertCartToCartResponseDto(userId, request, updatedCart, unitPrice);

    }

    @Override
    public DiagonAlleyRemoveItemFromCartResponseDTO removeItemFromCart(String userId, String productId) {

        return transactionTemplate.execute(status -> {
            Cart cart = readLocked(userId).orElseThrow(() -> new NoCartFoundException("No cart found"));

            cart.getItems().removeIf(cartItem -> cartItem.getProductId().equals(productId));

            cart.setUpdatedAt(LocalDateTime.now());
            recalculateTotal(cart);

            cartRepository.save(cart);

            return DiagonAlleyUtils.convertProductToCartResponseDTO(cart.getUuid().toString(), productId);
        });
    }

    @Override
    public DiagonAlleyUpdateCartResponseDTO updateItemQuantity(String userId, String productId, int quantity) {

        if(quantity < 0) {
            throw new InvalidItemQuantityException("Quantity cannot be negative");
        }

        return transactionTemplate.execute(status -> {
            Cart cart = readLocked(userId).orElseThrow(() -> new NoCartFoundException("No cart found"));
            CartItem cartItem = cart.getItems().stream()
                    .filter(item -> item.getProductId().equals(productId))
                    .findFirst()
                    .orElseThrow(() -> new NoItemFoundInCartException("No such item found in cart"));

            // Taking a line out always works, even when the stock ran out
            if (quantity > 0) {
                requireAvailable(productId, quantity);
            }

            LocalDateTime now = LocalDateTime.now();
            cart.setUpdatedAt(now);

            if (quantity == 0) {
                // ✅ Explicitly remove the item from the database
                cartItemRepository.delete(cartItem);
                cart.getItems().remove(cartItem);
            } else {
                cartItem.setQuantity(quantity);
            }

            recalculateTotal(cart);

            // ✅ Save cart
            cartRepository.save(cart);

            return DiagonAlleyUtils.convertCartToUpdateCartResponseDTO(cart, productId);
        });

    }

    @Override
    public DiagonAlleyGetCartResponseDTO getCart(String userId) {

        return DiagonAlleyUtils.convertCartToGetCartResponseDTO(findOrCreateCart(userId));

    }

    @Override
    public DiagonAlleyDeleteCartResponseDTO clearCart(String userId) {

        return transactionTemplate.execute(status -> {
            Cart cart = readLocked(userId).orElseThrow(() -> new CartAlreadyEmptyException("Cart is already empty"));
            cartRepository.delete(cart);

            return DiagonAlleyUtils.convertCartToDeleteCartResponseDTO(cart);
        });
    }

    @Override
    public DiagonAlleyPaymentResponseDTO checkout(String userId) {

        /*
         * 1. Get the cart and check that every product still exists and is in stock
         * 2. Create the payment session by delegating task to payment service. No transaction is open.
         * 3. In one transaction: lock the cart and compare it with what Stripe was asked to charge, take the
         *    stock, save the order by delegating to order service, and delete the cart
         * Whatever fails after step 2 closes the payment session: the buyer never got the link.
         */

        LocalDateTime now = LocalDateTime.now();
        // Random on purpose: the order id is a key in the public payment URLs, and time-based ids are easier to guess
        UUID uuid = UUID.randomUUID();

        Optional<Cart> cartOptional = cartRepository.findCartByUserId(userId);

        // TODO: Create new Exception
        Cart cart = cartOptional.orElseThrow(() -> new NoCartFoundException("No cart found"));

        if(cart.getItems().isEmpty()) {
            throw new EmptyCartCheckoutException("Cannot check out an empty cart");
        }

        List<CartLine> lines = cart.getItems().stream().map(CartLine::of).toList();
        // Billed for the lines that are sent to Stripe, never for the stored total
        double totalPrice = totalOf(lines);

        // An early answer, before Stripe is bothered. Another buyer can still be faster: the take below decides.
        lines.forEach(this::requireOrderable);

        Order order = Order.builder()
                        .userId(userId)
                        .billAmount(totalPrice)
                        .orderItems(lines.stream().map(line -> OrderItem.builder()
                                                                    .productId(line.productId())
                                                                    .quantity(line.quantity())
                                                                    .unitPrice(line.unitPrice())
                                                                    .totalPrice(line.quantity() * line.unitPrice())
                                                                    .build()
                                    ).collect(Collectors.toList())
                        )
                        .orderStatus(OrderStatus.CREATED)
                        .trackingNumber(uuid.toString())
                        .createdAt(now)
                        .updatedAt(now)
                        .isDeleted(false)
                        .uuid(uuid)
                        .build();
        order.getOrderItems().forEach(orderItem -> orderItem.setOrder(order));

        // No transaction is open while Stripe is called. If it fails, nothing has been stored yet.
        DiagonAlleyPaymentSessionDTO paymentSession = paymentService.createPaymentSession(order);
        order.setStripeSessionId(paymentSession.getSessionId());

        try {
            transactionTemplate.executeWithoutResult(status -> placeOrder(userId, order, lines));
        } catch(RuntimeException | Error e) {
            closeSessionQuietly(paymentSession.getSessionId());
            throw e;
        }

        return DiagonAlleyPaymentResponseDTO.builder()
                    .paymentLink(paymentSession.getPaymentLink())
                    .build();
    }

    // Everything that must succeed or fail together, in one transaction
    private void placeOrder(String userId, Order order, List<CartLine> expectedLines) {

        Cart cart = readLocked(userId).orElseThrow(() -> new NoCartFoundException("No cart found"));

        // The lock stops adds and a second checkout. What Stripe was asked to charge must still be what is in the cart.
        List<CartLine> currentLines = cart.getItems().stream().map(CartLine::of).sorted(BY_PRODUCT).toList();
        if(!currentLines.equals(expectedLines.stream().sorted(BY_PRODUCT).toList())) {
            throw new CartChangedException("The cart was changed while the payment was prepared, please check it and try again");
        }

        // Always in product-id order, so that two checkouts cannot wait for each other
        expectedLines.stream().sorted(BY_PRODUCT).forEach(line -> {
            if(!takeStock(line)) {
                throw new InsufficientStockException("Not enough stock for " + labelOf(line.productId())
                        + ": " + line.quantity() + " wanted");
            }
        });

        orderService.createOrder(order);
        cartRepository.delete(cart);
    }

    // The product-id order (as text): the same everywhere stock is taken or returned
    private static final Comparator<CartLine> BY_PRODUCT = Comparator.comparing(line -> productUuid(line.productId()).toString());

    private boolean takeStock(CartLine line) {
        return stockService.takeStock(productUuid(line.productId()), line.quantity());
    }

    private static UUID productUuid(String productId) {
        try {
            return UUID.fromString(productId);
        } catch(IllegalArgumentException e) {
            throw new InsufficientStockException("Product " + productId + " is no longer available");
        }
    }

    private void requireOrderable(CartLine line) {
        try {
            productService.getSellingPrice(line.productId());
        } catch(ProductNotFoundException e) {
            throw new InsufficientStockException(labelOf(line.productId()) + " is no longer available");
        }
        requireAvailable(line.productId(), line.quantity());
    }

    // The session was created but the order was not stored. A failure to close it must not hide the first error.
    private void closeSessionQuietly(String sessionId) {
        try {
            paymentService.closePaymentSession(sessionId);
        } catch(RuntimeException e) {
            log.error("Could not close payment session {} after the checkout failed", sessionId, e);
        }
    }

    // The product's name, or its id when no name can be found
    private String labelOf(String productId) {
        return productService.findProductName(productId).map(name -> "product '" + name + "'").orElse("product " + productId);
    }

    private Cart findOrCreateCart(String userId) {
        return cartRepository.findCartByUserId(userId).orElseGet(() -> createCart(userId));
    }

    private Cart createCart(String userId) {
        LocalDateTime now = LocalDateTime.now();
        Cart cart = Cart.builder()
                    .userId(userId)
                    .uuid(timeBasedReorderedGenerator.generate())
                    .items(new ArrayList<>())
                    .isDeleted(false)
                    .createdAt(now)
                    .updatedAt(now)
                    .build();
        try {
            return cartRepository.save(cart);
        } catch (DataIntegrityViolationException e) {
            // A request of the same user created the cart first (userId is unique)
            return cartRepository.findCartByUserId(userId).orElseThrow(() -> e);
        }
    }

    // An early warning only: nothing is reserved, so checkout checks again
    private void requireAvailable(String productId, long wanted) {
        // A cart line holds an int, so it never takes more than that, however large the stock is
        long available = Math.min(stockService.getAvailableQuantity(productId), Integer.MAX_VALUE);
        if (wanted > available) {
            throw new InsufficientStockException("Not enough stock for " + labelOf(productId)
                    + ": " + wanted + " wanted, " + available + " available");
        }
    }

    // The total always comes from the lines, so it cannot drift from them
    private void recalculateTotal(Cart cart) {
        cart.setTotalPrice(totalOf(cart.getItems().stream().map(CartLine::of).toList()));
    }

    // The one calculation of a total: exact, 2 decimals, half-up. Also what an order is billed.
    private static double totalOf(List<CartLine> lines) {
        BigDecimal total = BigDecimal.ZERO;
        for(CartLine line : lines) {
            total = total.add(BigDecimal.valueOf(line.unitPrice()).multiply(BigDecimal.valueOf(line.quantity())));
        }
        return total.setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

    // Every change of a cart starts here, inside a transaction: the row lock that checkout takes too, on what the
    // database holds now. A cart loaded earlier in this request would still show its old lines.
    private Optional<Cart> readLocked(String userId) {
        entityManager.clear();
        return cartRepository.findLockedByUserId(userId);
    }
}
