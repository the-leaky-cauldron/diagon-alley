package org.theleakycauldron.diagonalley.cartservice.repositories;

import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.theleakycauldron.diagonalley.cartservice.entities.Cart;

@Repository
public interface DiagonAlleyRDBCartRepository extends JpaRepository<Cart, Long> {

    Optional<Cart> findCartByUserId(String userId);

    /**
     * Reads the cart with a row lock, held until the transaction ends. Needs a transaction. A cart that is
     * already loaded in the persistence context comes back as loaded, so start from a cleared context.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CARTS c where c.userId = :userId")
    Optional<Cart> findLockedByUserId(@Param("userId") String userId);
    
}
