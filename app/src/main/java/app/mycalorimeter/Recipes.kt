package app.mycalorimeter

import androidx.room.*
import java.math.BigDecimal

@Entity
data class Recipe(@PrimaryKey val id: String, val name: String, val currentId: String, val archived: Boolean)

@Entity(tableName = "recipe_version", indices = [Index("recipeId", "number", unique = true)],
    foreignKeys = [ForeignKey(Recipe::class, ["id"], ["recipeId"])])
data class RecipeVersion(@PrimaryKey val id: String, val recipeId: String, val number: Int,
    val created: Long, val label: String, val grams: String?, val servings: String?) {
    fun output(unit: String) = when (unit) {
        "g" -> grams
        "serving" -> servings
        else -> null
    }
    fun defaultUnit() = if (grams != null) "g" else "serving"
}

@Entity(primaryKeys = ["batchId","position"], indices = [Index("productVersionId")],
    foreignKeys = [ForeignKey(RecipeVersion::class, ["id"], ["batchId"]),
        ForeignKey(Version::class, ["id"], ["productVersionId"])])
data class Ingredient(val batchId: String, val position: Int, val productVersionId: String,
    val amount: String, val unit: String)

data class Component(
    @Embedded val part: Ingredient,
    @Relation(parentColumn = "productVersionId", entityColumn = "id") val product: Version
) {
    fun metrics() = product.food.calculate(part.amount.toBigDecimal(), part.unit)
}

data class Batch(
    @Embedded val info: RecipeVersion,
    @Relation(entity = Ingredient::class, parentColumn = "id", entityColumn = "batchId")
    val parts: List<Component>
) {
    fun metrics(quantity: BigDecimal, unit: String): List<Metric> {
        val output = requireNotNull(info.output(unit)).toBigDecimal()
        require(quantity.signum() > 0 && output.signum() > 0 && parts.isNotEmpty())
        return totals(parts.map { it.metrics() }).map { total ->
            val scaled = total.metric.value?.let { Ratio(it.n * quantity, it.d * output) }
            total.metric.copy(value = scaled)
        }
    }
}

data class CookbookItem(
    @Embedded val recipe: Recipe,
    @Relation(entity = RecipeVersion::class, parentColumn = "id", entityColumn = "recipeId")
    val batches: List<Batch>
) {
    fun current() = batches.single { it.info.id == recipe.currentId }
}

fun positive(input: String) = decimal(input)?.takeIf { it.signum() > 0 }

fun validateRecipe(name: String, grams: String?, servings: String?, parts: List<Component>) {
    require(name.isNotBlank() && parts.isNotEmpty())
    require(grams != null || servings != null)
    require(grams == null || positive(grams) != null)
    require(servings == null || positive(servings) != null)
    parts.forEach {
        require(it.part.productVersionId == it.product.id && positive(it.part.amount) != null)
        it.metrics()
    }
}
