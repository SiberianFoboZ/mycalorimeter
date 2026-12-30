package app.mycalorimeter

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class RecipeTest {
    private val food = Food("Творог","100g","120","10","4","11",null,null,false)
    private val part = Component(Ingredient("one",0,"v","1000","g"),Version("v","p",food))
    private val first = Batch(RecipeVersion("one","r",1,0,"","800","4"),listOf(part))

    @Test fun oldYieldStaysInDiary() {
        val next = first.copy(info = first.info.copy(id = "two",number = 2,grams = "600"))
        val book = CookbookItem(Recipe("r","Блюдо","two",false),listOf(first,next))
        val line = Line(Entry("e","2026-12-01","lunch","p",0),
            Portion("p",null,"Блюдо","150","g",batchId = "one"),null,first)
        assertEquals("150",first.metrics(100.toBigDecimal(),"g")[0].format(0))
        assertEquals("300",first.metrics(1.toBigDecimal(),"serving")[0].format(0))
        assertEquals("300",book.current().metrics(150.toBigDecimal(),"g")[0].format(0))
        assertEquals("225",line.metrics()[0].format(0))
        assertEquals("two",book.current().info.id)
    }

    @Test fun portionsOnly() {
        val batch = first.copy(info = first.info.copy(grams = null))
        assertEquals("150",batch.metrics(positive("0,5")!!,"serving")[0].format(0))
        assertThrows(IllegalArgumentException::class.java) { batch.metrics(100.toBigDecimal(),"g") }
    }

    @Test fun partialProteinAndEstimatedWeight() {
        val extra = Component(Ingredient("one",1,"v2","2","piece"),
            Version("v2","p2",food.copy(protein = null,mass = "500",count = 11,approximate = true)))
        val metrics = first.copy(parts = listOf(part,extra)).metrics(1.toBigDecimal(),"serving")
        val day = totals(listOf(metrics))
        assertEquals("≈ 327",day[0].label(0))
        assertEquals("25",day[1].metric.format(1))
        assertTrue(day[1].metric.partial)
        val today = LocalDate.of(2026,12,30)
        val average = averages(mapOf(today.minusDays(1) to day),today)
        assertEquals(1,average[0].second)
        assertEquals(0,average[1].second)
        assertEquals(1,average[2].second)
    }

    @Test fun invalidRecipe() {
        for (output in listOf(null,"0","-1","1,2.3")) {
            assertThrows(IllegalArgumentException::class.java) {
                validateRecipe("Блюдо",output,null,listOf(part))
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validateRecipe("Блюдо","100",null,emptyList())
        }
    }
}
