package app.mycalorimeter

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class CopyTest {
    private val source = "2026-12-01"
    private val day = "2026-12-02"
    private val food = Food("Хлеб","100g","250",null,null,null,null,null,false)
    private val bread = Line(Entry("bread",source,"breakfast","p",1),
        Portion("p","v","Хлеб","100","g"),Version("v","product",food),null)
    private val coffee = Line(Entry("coffee",day,"breakfast","coffee",2),
        Portion("coffee",null,"Кофе","1","serving","50"),null,null)
    private val cheese = Line(Entry("cheese",source,"breakfast","cheese",3),
        Portion("cheese",null,"Сыр","1","serving","90"),null,null)
    private val choices = listOf(Choice(bread,amount = "60"),Choice(cheese,checked = false))
    private val plan = CopyPlan("op",day,false,choices,listOf(coffee))

    @Test fun previewAndUndo() = runBlocking {
        assertTrue(plan.valid)
        assertEquals("≈ 200",totals(plan.result.map { it.metrics() })[0].label(0))
        assertEquals("100",bread.portion.amount)
        val db = Memory(plan.existing)
        db.applyPlan(plan)
        db.applyPlan(plan)
        assertEquals(2,db.rows.size)
        assertEquals("60",db.foods.getValue(db.rows.last().portionId).amount)
        assertNull(db.undo(plan.id))
        db.applyPlan(plan)
        assertEquals(listOf(coffee.entry),db.rows)
    }

    @Test fun conflictRequiresFreshApproval() = runBlocking {
        val dinner = cheese.copy(entry = cheese.entry.copy(localDay = day,meal = "dinner"))
        val replace = plan.copy(replace = true,existing = listOf(coffee,dinner))
        val db = Memory(replace.existing)
        db.applyPlan(replace)
        assertFalse(db.rows.contains(coffee.entry))
        assertTrue(db.rows.contains(dinner.entry))
        db.rows.add(cheese.entry.copy(localDay = day))
        val review = requireNotNull(db.undo(plan.id))
        assertEquals(3,db.rows.size)
        db.rows.removeAt(1)
        val changed = requireNotNull(db.undo(plan.id,review.current))
        assertNull(db.undo(plan.id,changed.current))
        assertEquals(setOf(coffee.entry,dinner.entry),db.rows.toSet())
    }

    @Test fun guardsAndDuplicateDetection() {
        assertEquals("70.5",Choice(cheese,estimate = "70,5").adjusted()?.portion?.estimate)
        assertEquals("90",cheese.portion.estimate)
        assertNull(Choice(cheese,estimate = "-1").adjusted())
        assertFalse(plan.copy(day = source).valid)
        assertTrue(plan.copy(day = source,choices = listOf(Choice(bread,target = "lunch"))).valid)
        assertFalse(plan.copy(choices = listOf(Choice(bread,amount = "0"))).valid)
        assertFalse(plan.copy(choices = emptyList()).valid)
        assertTrue(Choice(bread,amount = "100,0").matches(bread))
        assertFalse(Choice(bread,target = "lunch").matches(bread))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { Memory(emptyList()).applyPlan(plan) }
        }
    }

    @Test fun templateRetainsVersionAndMissingValues() = runBlocking {
        val recipe = bread.copy(portion = Portion("r",null,"Суп","150","g",batchId = "old"),version = null)
        val unknown = cheese.copy(portion = cheese.portion.copy(estimate = null))
        val db = Memory(listOf(recipe,unknown))
        db.storeTemplate("Обед",listOf(recipe,unknown))
        assertEquals(listOf("r","cheese"),db.saved.map { it.portionId })
        val request = plan.copy(choices = listOf(Choice(recipe),Choice(unknown)),existing = emptyList())
        db.applyPlan(request)
        db.applyPlan(request)
        val copies = db.rows.filter { it.localDay == day }.map { db.foods.getValue(it.portionId) }
        assertEquals(2,copies.size)
        assertEquals("old",copies.first().batchId)
        assertNull(copies.last().estimate)
        assertNotEquals("r",copies.first().id)
    }

    // Exercise the real transaction methods with in-memory implementations of the SQL primitives.
    private class Memory(lines: List<Line>) : CopyDao() {
        val rows = lines.map { it.entry }.toMutableList()
        val foods = lines.associate { it.portion.id to it.portion }.toMutableMap()
        val saved = mutableListOf<TemplateLine>()
        private val ops = mutableMapOf<String,CopyOperation>()
        private val history = mutableListOf<Snapshot>()
        override fun templates() = flowOf(emptyList<MenuTemplate>())
        override fun latest(day: String) = flowOf<CopyOperation?>(null)
        override suspend fun template(id: String) = emptyList<Line>()
        override suspend fun insert(menu: MenuTemplate) {}
        override suspend fun insert(lines: List<TemplateLine>) { saved.addAll(lines) }
        override suspend fun operation(id: String) = ops[id]
        override suspend fun entries(day: String) = rows.filter { it.localDay == day }
        override suspend fun snapshots(id: String) = history.filter { it.operationId == id }
        override suspend fun portions(ids: List<String>) = ids.map { foods.getValue(it) }
        override suspend fun insert(op: CopyOperation) { check(ops.put(op.id,op) == null) }
        override suspend fun insert(row: Snapshot) { history.add(row) }
        override suspend fun insert(entry: Entry) { rows.add(entry) }
        override suspend fun insert(portion: Portion) { foods[portion.id] = portion }
        override suspend fun remove(rows: List<Entry>) { this.rows.removeAll(rows.toSet()) }
        override suspend fun update(op: CopyOperation) { ops[op.id] = op }
    }
}
