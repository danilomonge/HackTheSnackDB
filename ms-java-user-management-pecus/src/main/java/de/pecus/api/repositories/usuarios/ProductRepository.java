package de.pecus.api.repositories.usuarios;

import java.io.Serializable;
import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import de.pecus.api.entities.ProductDO;
import de.pecus.api.util.SearchText;

/**
 * Active products. {@code user} is the account that asks, or null: private products
 * are only found for the account that created them.
 */
public interface ProductRepository extends JpaRepository<ProductDO, Serializable> {

	/** Condition on a product {@code p}. */
	String VISIBLE = " p.active = true AND (p.privateProduct = false OR p.creatorUsername = :user) ";

	@Query("SELECT p FROM ProductDO p WHERE" + VISIBLE + "AND p.name = :name "
			+ "ORDER BY CASE WHEN p.creatorUsername = :user THEN 0 ELSE 1 END, p.id")
	List<ProductDO> findAllByName(@Param("name") String name, @Param("user") Long user);

	/** The product with this name; the user's own one if somebody else has a public one too. */
	default ProductDO findByName(String name, Long user) {
		List<ProductDO> found = findAllByName(name, user);
		return found.isEmpty() ? null : found.get(0);
	}

	@Query("SELECT p FROM ProductDO p WHERE" + VISIBLE + "AND p.id = :id")
	ProductDO findVisible(@Param("id") Long id, @Param("user") Long user);

	@Query("SELECT p FROM ProductDO p WHERE" + VISIBLE
			+ "AND (:name IS NULL OR (TRANSLATE(UPPER(p.name),'" + SearchText.ACCENTED + "','" + SearchText.PLAIN
			+ "') LIKE %:name%))")
	Page<ProductDO> findList(@Param("name") String name, @Param("user") Long user, Pageable pageable);
}
