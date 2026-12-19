package org.theleakycauldron.diagonalley.inventoryservice.repositories;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import org.theleakycauldron.diagonalley.inventoryservice.entities.Stock;

@Repository
public interface DiagonAlleyRDBStockRepository extends JpaRepository<Stock, Long> {

    /**
     * Adds {@code change} (negative to remove) unless the quantity would go below 0. Returns the rows
     * changed: 0 means the change was refused or the product has no stock row. Stock entities are never
     * loaded, so the bulk update leaves no stale copy in the persistence context.
     */
    @Transactional
    @Modifying
    @Query("update Stock s set s.quantity = s.quantity + :change where s.productId = :productId and s.quantity + :change >= 0")
    int addToQuantity(@Param("productId") UUID productId, @Param("change") long change);

    // A scalar query always reads the database, never the persistence context
    @Query("select s.quantity from Stock s where s.productId = :productId")
    Optional<Long> findQuantityByProductId(@Param("productId") UUID productId);
}
