package app.mycalorimeter

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "meal_template")
data class MenuTemplate(@PrimaryKey val id: String, val name: String)

@Entity(tableName = "template_line", indices = [Index("templateId"), Index("portionId")],
    foreignKeys = [ForeignKey(MenuTemplate::class, ["id"], ["templateId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(Portion::class, ["id"], ["portionId"])])
data class TemplateLine(@PrimaryKey val id: String, val templateId: String, val meal: String,
    val portionId: String, val position: Int)

@Entity(tableName = "diary_operation", indices = [Index("day","created")])
data class CopyOperation(@PrimaryKey val id: String, val day: String, val created: Long,
    val replace: Boolean, val undone: Boolean = false)

@Entity(tableName = "operation_line", primaryKeys = ["operationId","after","id"],
    indices = [Index("portionId")],
    foreignKeys = [ForeignKey(CopyOperation::class, ["id"], ["operationId"]),
        ForeignKey(Portion::class, ["id"], ["portionId"])])
data class Snapshot(val operationId: String, val after: Boolean, @Embedded val entry: Entry)

data class Choice(val line: Line, val target: String = line.entry.meal,
    val amount: String = line.portion.amount, val checked: Boolean = true,
    val estimate: String? = line.portion.estimate) {
    fun adjusted(): Line? {
        val p = line.portion
        if (estimate != null) {
            val kcal = decimal(estimate) ?: return null
            return line.copy(portion = p.copy(estimate = kcal.toPlainString()))
        }
        if (p.versionId == null && p.batchId == null) return line
        val quantity = positive(amount) ?: return null
        return line.copy(portion = p.copy(amount = quantity.toPlainString()))
    }

    fun matches(other: Line): Boolean {
        val p = line.portion
        val same = when {
            line.version != null -> line.version.productId == other.version?.productId
            p.batchId != null -> p.batchId == other.portion.batchId
            else -> p.id == other.portion.id
        }
        return same && other.entry.meal == target && p.unit == other.portion.unit &&
            positive(amount)?.compareTo(other.portion.amount.toBigDecimal()) == 0
    }
}

data class CopyPlan(val id: String, val day: String, val replace: Boolean,
    val choices: List<Choice>, val existing: List<Line>) {
    val selected = choices.filter { it.checked }
    val affected = selected.map { it.target }.toSet()
    val incoming = selected.mapNotNull { c ->
        c.adjusted()?.let { it.copy(entry = it.entry.copy(meal = c.target)) }
    }
    val valid = selected.isNotEmpty() && incoming.size == selected.size &&
        selected.none { it.line.entry.localDay == day && it.line.entry.meal == it.target }
    val retained = existing.filterNot { replace && it.entry.meal in affected }
    val result = retained + incoming
}

data class UndoReview(val operationId: String, val expected: List<Entry>, val current: List<Entry>,
    val before: List<Entry>, val portions: Map<String,Portion>)

@Dao
abstract class CopyDao {
    @Query("SELECT * FROM meal_template ORDER BY name")
    abstract fun templates(): Flow<List<MenuTemplate>>

    @Transaction
    @Query("""SELECT t.id, '' AS localDay, t.meal, t.portionId, t.position AS recorded,
        p.id p_id,p.versionId p_versionId,p.name p_name,p.amount p_amount,p.batchId p_batchId,
        p.unit p_unit,p.estimate p_estimate, v.id v_id,v.productId v_productId,v.name v_name,
        v.basis v_basis,v.kcal v_kcal,v.protein v_protein,v.fat v_fat,v.carbs v_carbs,
        v.mass v_mass,v.count v_count,v.approximate v_approximate,
        v.servingG v_servingG,v.servingMl v_servingMl,v.revision v_revision
        FROM template_line t JOIN portion p ON t.portionId=p.id
        LEFT JOIN product_version v ON p.versionId=v.id
        WHERE t.templateId=:id ORDER BY t.position""")
    abstract suspend fun template(id: String): List<Line>

    @Insert protected abstract suspend fun insert(menu: MenuTemplate)
    @Insert protected abstract suspend fun insert(lines: List<TemplateLine>)
    @Transaction
    open suspend fun storeTemplate(name: String, rows: List<Line>) {
        require(name.isNotBlank() && rows.isNotEmpty())
        val menu = MenuTemplate(uuid(),name.trim())
        insert(menu)
        insert(rows.mapIndexed { i,line ->
            TemplateLine(uuid(),menu.id,line.entry.meal,line.portion.id,i)
        })
    }

    @Query("SELECT * FROM diary_operation WHERE day=:day AND undone=0 ORDER BY created DESC, rowid DESC LIMIT 1")
    abstract fun latest(day: String): Flow<CopyOperation?>

    @Query("SELECT * FROM diary_operation WHERE id=:id")
    protected abstract suspend fun operation(id: String): CopyOperation?
    @Query("SELECT * FROM diary_entry WHERE localDay=:day ORDER BY recorded,id")
    protected abstract suspend fun entries(day: String): List<Entry>
    @Query("SELECT * FROM operation_line WHERE operationId=:id")
    protected abstract suspend fun snapshots(id: String): List<Snapshot>
    @Query("SELECT * FROM portion WHERE id IN (:ids)")
    protected abstract suspend fun portions(ids: List<String>): List<Portion>
    @Insert protected abstract suspend fun insert(op: CopyOperation)
    @Insert protected abstract suspend fun insert(row: Snapshot)
    @Insert protected abstract suspend fun insert(entry: Entry)
    @Insert protected abstract suspend fun insert(portion: Portion)
    @Delete protected abstract suspend fun remove(rows: List<Entry>)
    @Update protected abstract suspend fun update(op: CopyOperation)

    @Transaction
    open suspend fun applyPlan(plan: CopyPlan) {
        if (operation(plan.id) != null) return
        require(plan.valid)
        val day = entries(plan.day)
        check(day.toSet() == plan.existing.map { it.entry }.toSet())
        val op = CopyOperation(plan.id,plan.day,System.currentTimeMillis(),plan.replace)
        insert(op)
        val before = day.filter { it.meal in plan.affected }
        before.forEach { insert(Snapshot(op.id,false,it)) }
        if (plan.replace) remove(before)
        plan.incoming.forEach { line ->
            val copy = line.portion.copy(id = uuid())
            insert(copy)
            insert(Entry(uuid(),plan.day,line.entry.meal,copy.id,op.created))
        }
        entries(plan.day).filter { it.meal in plan.affected }.forEach { insert(Snapshot(op.id,true,it)) }
    }

    @Transaction
    open suspend fun undo(id: String, confirmed: List<Entry>? = null): UndoReview? {
        val op = operation(id) ?: return null
        if (op.undone) return null
        val history = snapshots(id)
        val before = history.filterNot { it.after }.map { it.entry }
        val after = history.filter { it.after }.map { it.entry }
        check(after.isNotEmpty())
        val affected = after.map { it.meal }.toSet()
        val current = entries(op.day).filter { it.meal in affected }
        if (current.toSet() != after.toSet() && current != confirmed) {
            val ids = (before + after + current).map { it.portionId }.distinct()
            val details = ids.chunked(500).flatMap { portions(it) }.associateBy { it.id }
            return UndoReview(id,after,current,before,details)
        }
        remove(current)
        before.forEach { insert(it) }
        update(op.copy(undone = true))
        return null
    }
}
