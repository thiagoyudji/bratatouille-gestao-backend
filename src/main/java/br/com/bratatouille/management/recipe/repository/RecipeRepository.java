package br.com.bratatouille.management.recipe.repository;

import br.com.bratatouille.management.recipe.entity.Recipe;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RecipeRepository extends JpaRepository<Recipe, Long> {

    Optional<Recipe> findFirstByOutputItemIdAndActiveTrueOrderByIdAsc(Long outputItemId);
}