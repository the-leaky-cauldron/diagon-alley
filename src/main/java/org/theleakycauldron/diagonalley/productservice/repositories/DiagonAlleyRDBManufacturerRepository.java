package org.theleakycauldron.diagonalley.productservice.repositories;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import org.theleakycauldron.diagonalley.productservice.entities.Manufacturer;

import java.util.Optional;

/**
 * @author: Vijaysurya Mandala
 * @github: github/mandalavijaysurya (<a href="https://www.github.com/mandalavijaysurya"> Github</a>)
 */

@Repository
public interface DiagonAlleyRDBManufacturerRepository extends JpaRepository<Manufacturer, Long> {
    Optional<Manufacturer> findByName(String name);

    // Older data can hold several manufacturers with one name; any of them will do
    Optional<Manufacturer> findFirstByNameOrderByIdAsc(String name);
    void deleteByName(String name);
}
