package org.theleakycauldron.diagonalley.orderservice.repositories;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyOrderLineDTO;
import org.theleakycauldron.diagonalley.orderservice.entities.Order;
import org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus;

@Repository
public interface DiagonAlleyOrderRepository extends JpaRepository<Order, Long> {
    
    Optional<Order> findOrderByUuid(UUID uuid);
    List<Order> findAllOrdersByUserId(String userId);

    /**
     * Moves an open order (CREATED or PAYMENT_PENDING) to {@code newStatus}. Returns the rows changed: 1 for
     * the one caller that ended the order, 0 for everyone else. Orders already loaded are not refreshed.
     */
    @Transactional
    @Modifying
    @Query("update orders o set o.orderStatus = :newStatus, o.updatedAt = :now where o.uuid = :uuid "
            + "and o.orderStatus in (org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus.CREATED, "
            + "org.theleakycauldron.diagonalley.orderservice.entities.OrderStatus.PAYMENT_PENDING)")
    int changeStatusIfOpen(@Param("uuid") UUID uuid, @Param("newStatus") OrderStatus newStatus, @Param("now") LocalDateTime now);

    // Scalar queries always read the database, never an order already loaded in the persistence context
    @Query("select o.orderStatus from orders o where o.uuid = :uuid")
    Optional<OrderStatus> findStatusByUuid(@Param("uuid") UUID uuid);

    @Query("select new org.theleakycauldron.diagonalley.orderservice.dtos.DiagonAlleyOrderLineDTO(i.productId, i.quantity) "
            + "from OrderItem i where i.order.uuid = :uuid")
    List<DiagonAlleyOrderLineDTO> findLinesByOrderUuid(@Param("uuid") UUID uuid);

    @Query("select o.uuid from orders o where o.orderStatus in :statuses and o.createdAt < :createdBefore order by o.createdAt")
    List<UUID> findUuidsByStatusInAndCreatedAtBefore(@Param("statuses") Collection<OrderStatus> statuses,
                                                     @Param("createdBefore") LocalDateTime createdBefore);

}
