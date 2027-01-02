package de.pecus.api.repositories.usuarios;

import org.springframework.data.domain.Limit;
import java.io.Serializable;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import de.pecus.api.entities.ResultItemDO;

/**
 * Result lines of evaluations. {@link #findByEvaluationId} returns rows in
 * insertion order; the filtered lists return the newest rows first, so that a
 * limit drops the oldest ones.
 */
public interface ResultItemRepository extends JpaRepository<ResultItemDO, Serializable> {

    @Query("SELECT r FROM ResultItemDO r WHERE r.active = true AND r.evaluationId = :evaluationId ORDER BY r.id ASC")
    List<ResultItemDO> findByEvaluationId(@Param("evaluationId") Long evaluationId);

    @Query("SELECT r FROM ResultItemDO r WHERE r.active = true AND r.productId = :productId AND r.substanceId = :substanceId "
            + "AND EXISTS (SELECT p.id FROM ProductDO p WHERE p.id = r.productId AND" + ProductRepository.VISIBLE + ") ORDER BY r.id DESC")
    List<ResultItemDO> findByProductIdAndSubstanceId(@Param("productId") Long productId, @Param("substanceId") Long substanceId, @Param("user") Long user, Limit limit);

    @Query("SELECT r FROM ResultItemDO r WHERE r.active = true AND r.productId = :productId "
            + "AND EXISTS (SELECT p.id FROM ProductDO p WHERE p.id = r.productId AND" + ProductRepository.VISIBLE + ") ORDER BY r.id DESC")
    List<ResultItemDO> findByProductId(@Param("productId") Long productId, @Param("user") Long user, Limit limit);

    @Query("SELECT r FROM ResultItemDO r WHERE r.active = true AND r.substanceId = :substanceId "
            + "AND EXISTS (SELECT p.id FROM ProductDO p WHERE p.id = r.productId AND" + ProductRepository.VISIBLE + ") ORDER BY r.id DESC")
    List<ResultItemDO> findBySubstanceId(@Param("substanceId") Long substanceId, @Param("user") Long user, Limit limit);
}
