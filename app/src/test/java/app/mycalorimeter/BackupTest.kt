package app.mycalorimeter

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.room.Room
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class BackupTest {
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private val today = "2026-12-30"
    private val settings = DiarySettings("Asia/Krasnoyarsk",2)

    @Before fun init() {
        context = RuntimeEnvironment.getApplication()
        db = Room.inMemoryDatabaseBuilder(context,AppDatabase::class.java).allowMainThreadQueries().build()
        runBlocking { db.settings().initialize(settings) }
    }
    @After fun close() = db.close()

    @Test fun androidFileAndExportDate() {
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("settings",0)
        prefs.edit().putString("zone","Asia/Krasnoyarsk").putInt("theme",2).commit()
        val vm = ViewModelProvider(owner,ViewModelProvider.AndroidViewModelFactory(app))[JournalModel::class.java]
        fun awaitIdle() {
            val limit = System.nanoTime() + 10_000_000_000L
            while (!vm.initialized || vm.busy) {
                shadowOf(Looper.getMainLooper()).idle()
                check(System.nanoTime() < limit)
                Thread.sleep(10)
            }
        }
        try {
            awaitIdle()
            assertEquals(2,vm.theme)
            assertEquals("Asia/Krasnoyarsk",vm.zone.id)
            val uri = Uri.fromFile(context.cacheDir.resolve("diary.json"))
            vm.export(uri)
            awaitIdle()
            val exported = vm.lastExport
            assertTrue(exported > 0)
            vm.choose(1)
            awaitIdle()
            vm.inspect(uri)
            awaitIdle()
            assertEquals(0,vm.pending?.summary?.count)
            assertEquals(1,vm.theme)
            vm.restore()
            awaitIdle()
            assertEquals(2,vm.theme)
            assertNull(vm.pending)
            vm.export(Uri.fromFile(context.cacheDir))
            awaitIdle()
            assertEquals(exported,vm.lastExport)
            assertTrue(vm.fileMessage!!.contains("Не удалось"))
        } finally {
            owner.viewModelStore.clear()
        }
    }

    private fun export(): String {
        val out = ByteArrayOutputStream()
        exportBackup(db,out)
        return out.toString("UTF-8")
    }

    private suspend fun seed() {
        val dao = db.diary()
        val food = Food("Творог","100g","120","10","4",null,null,null,false)
        val v = Version(uuid(),uuid(),food)
        dao.createProduct(v)
        val part = Component(Ingredient("",0,v.id,"1000","g"),v)
        dao.publish(null,"Сырники","Классика","800","4",listOf(part))
        val recipe = dao.cookbook().first().single().recipe
        dao.record(today,"breakfast",Portion(uuid(),null,recipe.name,"150","g",batchId=recipe.currentId),null,null)
        dao.publish(recipe,recipe.name,"Новая","600",null,listOf(part))
        dao.archive(recipe.id,true)
        dao.save(Measurement(uuid(),today,"weight","80.5"))
        db.goals().confirm(today,2520,GoalSource.MAINTENANCE,
            CalculatorProfile(30,"170",Sex.MALE,ActivityLevel.INACTIVE))
        val rows = dao.lines(today,today).first()
        db.copies().storeTemplate("Моё меню",rows)
        db.copies().applyPlan(CopyPlan(uuid(),"2026-12-31",false,rows.map { Choice(it) },emptyList()))
    }

    @Test fun fullRoundTrip() = runBlocking(Dispatchers.IO) {
        seed()
        val json = export()
        prepareBackup(context,json.byteInputStream()).use { preview ->
            assertEquals(BackupSummary(2,today,"2026-12-31",1,1,1,1,1),preview.summary)
            db.settings().theme(1)
            db.diary().record(today,"dinner",Portion(uuid(),null,"Кофе","1","serving","50"),null,null)
            restoreBackup(db,preview)
        }
        assertEquals(json,export())
        assertEquals(settings,db.settings().current())
        val line = db.diary().lines(today,today).first().single()
        assertEquals("225",line.metrics()[0].format(0))
        assertTrue(line.metrics()[3].value == null)
        val operation = requireNotNull(db.copies().latest("2026-12-31").first())
        assertNull(db.copies().undo(operation.id))
        assertTrue(db.diary().lines("2026-12-31","2026-12-31").first().isEmpty())
    }

    @Test fun invalidInputAndCancellationPreserveDiary() = runBlocking(Dispatchers.IO) {
        seed()
        val json = export()
        val line = db.diary().lines(today,today).first().single()
        val batch = line.portion.batchId!!
        val invalid = listOf(
            json.replace("\"batchId\":\"$batch\"", "\"batchId\":\"${uuid()}\""),
            json.replace("\"version\":2", "\"version\":99"),
            json.replace("\"unit\":\"g\"", "\"unit\":\"ml\""),
            json.replace("\"theme\":2", "\"theme\":2,\"theme\":1"),
            json.replace(line.entry.id,line.portion.id),
            json.replace("2026-12-30","2026-02-30"),
            json.dropLast(4), json + "[]"
        )
        invalid.forEach { bad ->
            assertNotEquals(json,bad)
            assertThrows(Exception::class.java) { prepareBackup(context,bad.byteInputStream()).close() }
        }
        prepareBackup(context,json.byteInputStream()).close()
        assertEquals(json,export())
    }

    @Test fun legacyFileHasNoProductExtensions() = runBlocking(Dispatchers.IO) {
        seed()
        val legacy = org.json.JSONObject(export())
        legacy.put("version",1)
        val tables = legacy.getJSONObject("tables")
        tables.getJSONArray("product").getJSONObject(0).remove("archived")
        val v = tables.getJSONArray("product_version").getJSONObject(0)
        for (field in listOf("revision","servingG","servingMl")) v.remove(field)
        prepareBackup(context,legacy.toString().byteInputStream()).use { restoreBackup(db,it) }
        val product = db.diary().catalog(false).first().single()
        assertEquals(1,product.revision)
        assertNull(product.food.servingG)
        assertEquals("225",db.diary().lines(today,today).first().single().metrics()[0].format(0))
    }

    @Test fun revisionsArchiveAndReuse() = runBlocking(Dispatchers.IO) {
        val dao = db.diary()
        val v = Version(uuid(),uuid(),Food("Дамплинги","100g","220","11","8","26","500",11,true))
        val portion = Portion(uuid(),v.id,v.food.name,"4","piece")
        dao.record(today,"lunch",portion,v,null)
        db.copies().storeTemplate("Обед",dao.lines(today,today).first())
        dao.publish(null,"Блюдо","",null,"1",listOf(Component(Ingredient("",0,v.id,"4","piece"),v)))
        dao.revise(v,v.food.copy(count=10))
        val latest = dao.recent().first().single()
        assertEquals("piece",latest.suggestedUnit)
        assertEquals("4",latest.suggestedAmount)
        assertEquals("≈ 440",latest.version.food.calculate(4.toBigDecimal(),"piece")[0].format(0))
        dao.revise(latest.version,v.food.copy(basis="100ml",mass=null,count=null,approximate=false,servingMl="250"))
        val now = dao.recent().first().single()
        assertFalse(now.compatible)
        assertEquals("ml",now.suggestedUnit)
        assertEquals("100",now.suggestedAmount)
        dao.archiveProduct(v.productId,true)
        assertTrue(dao.recent().first().isEmpty())
        prepareBackup(context,export().byteInputStream()).use { restoreBackup(db,it) }
        assertEquals("250",dao.catalog(true).first().single().food.servingMl)
        assertEquals("≈ 400",dao.lines(today,today).first().single().metrics()[0].format(0))
        val template = db.copies().templates().first().single()
        assertEquals("≈ 400",db.copies().template(template.id).single().metrics()[0].format(0))
        assertEquals("≈ 400",dao.cookbook().first().single().current().metrics(1.toBigDecimal(),"serving")[0].format(0))
        dao.archiveProduct(v.productId,false)
        assertEquals(3,dao.catalog(false).first().single().revision)
        assertEquals(3,dao.history(v.productId).first().size)
    }

    @Test fun restoreRollsBackOnWriteFailure() = runBlocking(Dispatchers.IO) {
        seed()
        prepareBackup(context,export().byteInputStream()).use { preview ->
            db.settings().theme(1)
            val original = export()
            db.openHelper.writableDatabase.execSQL("CREATE TRIGGER reject BEFORE INSERT ON diary_entry BEGIN SELECT RAISE(ABORT,'test'); END")
            assertThrows(Exception::class.java) { restoreBackup(db,preview) }
            assertEquals(original,export())
        }
    }
}
