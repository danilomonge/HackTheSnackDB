package de.pecus.api.repositories.usuarios;

import java.io.Serializable;

import org.springframework.data.jpa.repository.JpaRepository;

import de.pecus.api.entities.CategoryDO;

/** Category rows that products link to; the API exposes no category routes. */
public interface CategoryRepository extends JpaRepository<CategoryDO, Serializable> {
}
