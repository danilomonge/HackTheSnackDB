package de.pecus.api.repositories.usuarios;

import java.io.Serializable;

import org.springframework.data.jpa.repository.JpaRepository;

import de.pecus.api.entities.EvaluationDO;

public interface EvaluationRepository extends JpaRepository<EvaluationDO, Serializable> {

    /** The most recently saved active evaluation of a product, or null. */
    EvaluationDO findFirstByProductIdAndActiveTrueOrderByIdDesc(Long productId);
}
