package de.pecus.api.repositories.usuarios;

import java.io.Serializable;

import org.springframework.data.jpa.repository.JpaRepository;

import de.pecus.api.entities.SubCategoryDO;

/** SubCategory rows that products link to; the API exposes no subCategory routes. */
public interface SubCategoryRepository extends JpaRepository<SubCategoryDO, Serializable> {
}
