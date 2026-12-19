package org.theleakycauldron.diagonalley.cartservice.services.implementations;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fasterxml.uuid.impl.TimeBasedReorderedGenerator;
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
import org.theleakycauldron.diagonalley.productservice.services.DiagonAlleyProductService;

@Service
public class DiagonAlleyCartServiceImpl implements DiagonAlleyCartService {

    private final DiagonAlleyRDBCartRepository cartRepository;
    private final DiagonAlleyOrderService orderService;
    private final DiagonAlleyPaymentService paymentService;
    private final DiagonAlleyRDBCartItemRepository cartItemRepository;
    private final DiagonAlleyProductService productService;
    private final DiagonAlleyStockService stockService;
    private final TransactionTemplate transactionTemplate;
    private final TimeBasedReorderedGenerator timeBasedReorderedGenerator;

    public DiagonAlleyCartServiceImpl(
        DiagonAlleyRDBCartRepository cartRepository,
        DiagonAlleyOrderService orderService,
        DiagonAlleyPaymentService paymentService,
        DiagonAlleyRDBCartItemRepository cartItemRepository,
        DiagonAlleyProductService productService,
        DiagonAlleyStockService stockService,
        TransactionTemplate transactionTemplate,
        TimeBasedReorderedGenerator timeBasedReorderedGenerator
    ) {
        this.cartRepository = cartRepository;
        this.orderService = orderService;
        this.paymentService = paymentService;
        this.cartItemRepository = cartItemRepository;
        this.productService = productService;
        this.stockService = stockService;
        this.transactionTemplate = transactionTemplate;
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

        // Checked before a cart is created or changed, so a refused request leaves nothing behind
        Optional<Cart> existingCart = cartRepository.findCartByUserId(userId);
        int alreadyInCart = existingCart
                .flatMap(existing -> existing.getItems().stream()
                        .filter(item -> item.getProductId().equals(request.getProductUuid()))
                        .findFirst())
                .map(CartItem::getQuantity)
                .orElse(0);
        requireAvailable(request.getProductUuid(), (long) alreadyInCart + request.getQuantity());

        // A user without a cart gets one
        Cart cart = existingCart.orElseGet(() -> createCart(userId));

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
        
        Optional<Cart> cartOptional = cartRepository.findCartByUserId(userId);

        if(cartOptional.isEmpty()) {
            throw new NoCartFoundException("No cart found");
        }
        
        Cart cart = cartOptional.get();

        cart.getItems().removeIf(cartItem -> cartItem.getProductId().equals(productId));

        cart.setUpdatedAt(LocalDateTime.now());
        recalculateTotal(cart);

        cartRepository.save(cart);

        return DiagonAlleyUtils.convertProductToCartResponseDTO(cart.getUuid().toString(), productId);
    }

    @Override
    public DiagonAlleyUpdateCartResponseDTO updateItemQuantity(String userId, String productId, int quantity) {

        if(quantity < 0) {
            throw new InvalidItemQuantityException("Quantity cannot be negative");
        }

        Cart cart = cartRepository.findCartByUserId(userId).orElseThrow(() -> new NoCartFoundException("No cart found"));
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

    }

    @Override
    public DiagonAlleyGetCartResponseDTO getCart(String userId) {

        return DiagonAlleyUtils.convertCartToGetCartResponseDTO(findOrCreateCart(userId));

    }

    @Override
    public DiagonAlleyDeleteCartResponseDTO clearCart(String userId) {

        Optional<Cart> cartOptional = cartRepository.findCartByUserId(userId);
        if(cartOptional.isEmpty()) {
            throw new CartAlreadyEmptyException("Cart is already empty");
        }

        Cart cart = cartOptional.get();
        cartRepository.delete(cart);

        return DiagonAlleyUtils.convertCartToDeleteCartResponseDTO(cart);
    }

    @Override
    public DiagonAlleyPaymentResponseDTO checkout(String userId) {

        /*
         * 1. Get the cart
         * 2. Create the payment session by delegating task to payment service
         * 3. In one transaction: save the order by delegating to order service, and delete the cart
         * 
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

        double totalPrice = cart.getTotalPrice();
        List<CartItem> cartItems = cart.getItems();

        Order order = Order.builder()
                        .userId(userId)
                        .billAmount(totalPrice)
                        .orderItems(cartItems.stream().map(cartItem -> OrderItem.builder()
                                                                    .productId(cartItem.getProductId())
                                                                    .quantity(cartItem.getQuantity())
                                                                    .unitPrice(cartItem.getUnitPrice())
                                                                    .totalPrice(cartItem.getQuantity() * cartItem.getUnitPrice())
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

        // Order and cart deletion succeed or fail together
        transactionTemplate.executeWithoutResult(status -> {
            orderService.createOrder(order);
            cartRepository.delete(cart);
        });

        return DiagonAlleyPaymentResponseDTO.builder()
                    .paymentLink(paymentSession.getPaymentLink())
                    .build();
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
            throw new InsufficientStockException("Not enough stock for product " + productId
                    + ": " + wanted + " wanted, " + available + " available");
        }
    }

    // The total always comes from the lines, so it cannot drift from them
    private void recalculateTotal(Cart cart) {
        BigDecimal total = BigDecimal.ZERO;
        for(CartItem item : cart.getItems()) {
            total = total.add(BigDecimal.valueOf(item.getUnitPrice()).multiply(BigDecimal.valueOf(item.getQuantity())));
        }
        cart.setTotalPrice(total.setScale(2, RoundingMode.HALF_UP).doubleValue());
    }
}
