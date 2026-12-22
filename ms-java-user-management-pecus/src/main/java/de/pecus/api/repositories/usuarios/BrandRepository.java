package de.pecus.api.repositories.usuarios;

import java.io.Serializable;

import org.springframework.data.jpa.repository.JpaRepository;

import de.pecus.api.entities.BrandDO;

/** Brand rows that products link to; the API exposes no brand routes. */
public interface BrandRepository extends JpaRepository<BrandDO, Serializable> {
}
