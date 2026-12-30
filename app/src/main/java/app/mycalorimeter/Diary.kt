package app.mycalorimeter

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.util.UUID

fun uuid() = UUID.randomUUID().toString()

@Entity(tableName = "product")
data class Product(@PrimaryKey val id: String, val currentVersion: String,
    @ColumnInfo(defaultValue = "0") val archived: Boolean = false)

@Entity(tableName = "product_version", indices = [Index("productId")],
    foreignKeys = [ForeignKey(Product::class, ["id"], ["productId"])])
data class Version(@PrimaryKey val id: String, val productId: String, @Embedded val food: Food,
    @ColumnInfo(defaultValue = "1") val revision: Int = 1)

@Entity(tableName = "portion", indices = [Index("versionId"), Index("batchId")],
    foreignKeys = [ForeignKey(Version::class, ["id"], ["versionId"]),
        ForeignKey(RecipeVersion::class, ["id"], ["batchId"])])
data class Portion(@PrimaryKey val id: String, val versionId: String?, val name: String,
    val amount: String, val unit: String, val estimate: String? = null, val batchId: String? = null)

@Entity(tableName = "diary_entry", indices = [Index("localDay"), Index("portionId")],
    foreignKeys = [ForeignKey(Portion::class, ["id"], ["portionId"])])
data class Entry(@PrimaryKey val id: String, val localDay: String, val meal: String,
    val portionId: String, val recorded: Long)

data class Line(@Embedded val entry: Entry, @Embedded(prefix = "p_") val portion: Portion,
    @Embedded(prefix = "v_") val version: Version?,
    @Relation(entity = RecipeVersion::class, parentColumn = "p_batchId", entityColumn = "id")
    val batch: Batch?) {
    fun metrics() = batch?.metrics(portion.amount.toBigDecimal(), portion.unit)
        ?: version?.food?.calculate(portion.amount.toBigDecimal(), portion.unit)
        ?: listOf(Metric(portion.estimate?.let { Ratio(it.toBigDecimal()) }, portion.estimate != null),
            Metric(null), Metric(null), Metric(null))
}

data class Recent(@Embedded val version: Version, val lastAmount: String?, val lastUnit: String?) {
    val compatible get() = lastUnit != null && lastAmount != null && version.food.supports(lastUnit)
    val suggestedUnit get() = if (compatible) lastUnit!! else version.food.baseUnit
    val suggestedAmount get() = if (compatible) lastAmount!! else defaultAmount(suggestedUnit)
}

@Entity(tableName = "measurement", indices = [Index("kind", "localDay", unique = true)])
data class Measurement(@PrimaryKey val id: String, val localDay: String, val kind: String, val reading: String)

@Dao
abstract class Diary {
    @Transaction
    @Query("""SELECT e.*, p.id p_id,p.versionId p_versionId,p.name p_name,p.amount p_amount,
        p.batchId p_batchId,
        p.unit p_unit,p.estimate p_estimate, v.id v_id,v.productId v_productId,v.name v_name,
        v.basis v_basis,v.kcal v_kcal,v.protein v_protein,v.fat v_fat,v.carbs v_carbs,
        v.mass v_mass,v.count v_count,v.approximate v_approximate,
        v.servingG v_servingG,v.servingMl v_servingMl,v.revision v_revision
        FROM diary_entry e JOIN portion p ON e.portionId=p.id
        LEFT JOIN product_version v ON p.versionId=v.id
        WHERE e.localDay BETWEEN :start AND :end ORDER BY e.recorded""")
    abstract fun lines(start: String, end: String): Flow<List<Line>>

    @Query("""SELECT v.*, p.amount lastAmount, p.unit lastUnit
        FROM product c JOIN product_version v ON v.id=c.currentVersion
        LEFT JOIN diary_entry e ON e.id=(
            SELECT d.id FROM diary_entry d JOIN portion s ON s.id=d.portionId
            JOIN product_version old ON old.id=s.versionId
            WHERE old.productId=c.id ORDER BY d.recorded DESC,d.id DESC LIMIT 1)
        LEFT JOIN portion p ON p.id=e.portionId WHERE c.archived=0 ORDER BY e.recorded DESC,v.name COLLATE LOCALIZED""")
    abstract fun recent(): Flow<List<Recent>>

    @Query("SELECT v.* FROM product p JOIN product_version v ON p.currentVersion=v.id WHERE p.archived=:archived ORDER BY v.name COLLATE LOCALIZED")
    abstract fun catalog(archived: Boolean): Flow<List<Version>>

    @Query("SELECT * FROM product_version WHERE productId=:productId ORDER BY revision DESC")
    abstract fun history(productId: String): Flow<List<Version>>

    @Query("UPDATE product SET archived=:archived WHERE id=:id")
    abstract suspend fun archiveProduct(id: String, archived: Boolean)

    @Query("UPDATE product SET currentVersion=:next WHERE id=:id AND currentVersion=:previous AND archived=0")
    protected abstract suspend fun advance(id: String,previous: String,next: String): Int

    @Transaction
    open suspend fun revise(previous: Version, food: Food) {
        val next = Version(uuid(),previous.productId,food,previous.revision + 1)
        insert(next)
        check(advance(previous.productId,previous.id,next.id) == 1)
    }

    @Insert protected abstract suspend fun insert(product: Product)
    @Insert protected abstract suspend fun insert(version: Version)
    @Insert protected abstract suspend fun insert(portion: Portion)
    @Insert protected abstract suspend fun insert(recipe: Recipe)
    @Insert protected abstract suspend fun insert(version: RecipeVersion)
    @Insert protected abstract suspend fun insert(parts: List<Ingredient>)

    @Transaction
    @Query("SELECT r.* FROM Recipe r LEFT JOIN recipe_version b ON b.recipeId=r.id " +
        "LEFT JOIN portion p ON p.batchId=b.id LEFT JOIN diary_entry e ON e.portionId=p.id " +
        "GROUP BY r.id ORDER BY r.archived, MAX(e.recorded) DESC, r.name")
    abstract fun cookbook(): Flow<List<CookbookItem>>

    @Query("UPDATE Recipe SET archived=:flag WHERE id=:id")
    abstract suspend fun archive(id: String, flag: Boolean)

    @Query("UPDATE Recipe SET currentId=:batch WHERE id=:id AND EXISTS (SELECT 1 FROM recipe_version WHERE id=:batch AND recipeId=:id)")
    abstract suspend fun setCurrent(id: String, batch: String): Int

    @Query("SELECT COALESCE(MAX(number),0) FROM recipe_version WHERE recipeId=:id")
    protected abstract suspend fun lastNumber(id: String): Int

    @Transaction
    open suspend fun createProduct(version: Version) {
        insert(Product(version.productId, version.id))
        insert(version)
    }

    @Transaction
    open suspend fun publish(original: Recipe?, name: String, label: String, grams: String?,
                             servings: String?, parts: List<Component>) {
        validateRecipe(name, grams, servings, parts)
        val batch = uuid()
        val recipe = original ?: Recipe(uuid(), name.trim(), batch, false).also { insert(it) }
        insert(RecipeVersion(batch, recipe.id, lastNumber(recipe.id) + 1,
            System.currentTimeMillis(), label.trim(), grams, servings))
        insert(parts.mapIndexed { i, part -> part.part.copy(batchId = batch, position = i) })
        check(setCurrent(recipe.id, batch) == 1)
    }
    @Upsert abstract suspend fun save(entry: Entry)
    @Delete abstract suspend fun remove(entry: Entry)

    @Transaction
    open suspend fun record(day: String, meal: String, portion: Portion, new: Version?, edit: Entry?) {
        if (new != null) createProduct(new)
        require(portion.batchId == null || (portion.versionId == null && portion.estimate == null))
        insert(portion)
        save(edit?.copy(portionId = portion.id, meal = meal)
            ?: Entry(uuid(), day, meal, portion.id, System.currentTimeMillis()))
    }

    @Query("SELECT * FROM measurement WHERE localDay BETWEEN :start AND :end ORDER BY localDay DESC")
    abstract fun measurements(start: String, end: String): Flow<List<Measurement>>
    @Upsert abstract suspend fun save(measurement: Measurement)
    @Delete abstract suspend fun remove(measurement: Measurement)
}

@Database(entities = [Product::class, Version::class, Portion::class, Entry::class, Measurement::class,
    Recipe::class, RecipeVersion::class, Ingredient::class, MenuTemplate::class, TemplateLine::class,
    CopyOperation::class, Snapshot::class, Goal::class, CalculatorProfile::class, DiarySettings::class], version = 6,
    autoMigrations = [AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6)])
abstract class AppDatabase : RoomDatabase() {
    abstract fun diary(): Diary
    abstract fun copies(): CopyDao
    abstract fun goals(): GoalDao
    abstract fun settings(): SettingsDao
}
