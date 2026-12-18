package br.com.bratatouille.management.recipe.repository;

import br.com.bratatouille.management.recipe.entity.RecipeVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
public interface RecipeVersionRepository extends JpaRepository<RecipeVersion, Long> {

    List<RecipeVersion> findByRecipeIdOrderByVersionNumberDesc(Long recipeId);

    @Query("select max(v.versionNumber) from RecipeVersion v where v.recipe.id = :recipeId")
    Integer findMaxVersionNumber(@Param("recipeId") Long recipeId);
}
