package app.mycalorimeter

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class NutritionTest {
    private val food = Food("Дамплинги","100g","220","11","8","26","500",11,true)
    @Test fun servingAndPieceAreIndependent() {
        val cookie = food.copy(basis="serving",kcal="300",mass="20",count=null,
            approximate=false,servingG="60")
        assertEquals("200",cookie.calculate(2.toBigDecimal(),"piece")[0].format(0))
        assertEquals("300",cookie.calculate(1.toBigDecimal(),"serving")[0].format(0))
        assertEquals("150",cookie.calculate(30.toBigDecimal(),"g")[0].format(0))
        assertFalse(cookie.supports("ml"))
    }

    @Test fun volumeAndMass() {
        val liquid = food.copy(basis="100ml",kcal="80",servingG="250",servingMl="200")
        assertEquals("160",liquid.calculate(250.toBigDecimal(),"g")[0].format(0))
        assertEquals("160",liquid.calculate(1.toBigDecimal(),"serving")[0].format(0))
        assertEquals("≈ 320",liquid.calculate(11.toBigDecimal(),"piece")[0].format(0))
        assertEquals("200",liquid.copy(basis="100g").calculate(200.toBigDecimal(),"ml")[0].format(0))
        assertFalse(liquid.copy(servingMl=null).supports("piece"))
        assertFalse(liquid.copy(servingG=null).supports("g"))
        assertFalse(liquid.copy(servingG="0").supports("piece"))
    }
    @Test fun pieces() {
        val four = food.calculate(4.toBigDecimal(),"piece")
        assertEquals(listOf("≈ 400","≈ 20","≈ 14,5","≈ 47,3"), four.mapIndexed { i,m -> m.format(i) })
        assertEquals("≈ 1100", food.calculate(11.toBigDecimal(),"piece")[0].format(0))
        assertEquals("1100", food.calculate(500.toBigDecimal(),"g")[0].format(0))
    }
    @Test fun precision() {
        val half = food.copy(kcal="1").calculate(50.toBigDecimal(),"g")
        assertEquals("1",half[0].format(0))
        assertEquals("1",totals(listOf(half,half))[0].label(0))
        assertEquals("90",food.copy(kcal="240").calculate(decimal("37,5")!!,"g")[0].format(0))
    }
    @Test fun invalid() {
        assertNull(decimal("-1"))
        assertNull(decimal("1.2.3"))
        assertThrows(IllegalArgumentException::class.java) { food.calculate(0.toBigDecimal(),"g") }
        assertThrows(IllegalArgumentException::class.java) { food.calculate(1.toBigDecimal(),"ml") }
    }
    @Test fun averagesByMetric() {
        val now = LocalDate.of(2026,12,30)
        val meal = food.copy(kcal="1800",protein="90").calculate(100.toBigDecimal(),"g")
        val rough = listOf(Metric(Ratio(2200.toBigDecimal()),true), Metric(null),Metric(null),Metric(null))
        val days = mapOf(now to totals(listOf(meal)),
            now.minusDays(1) to totals(listOf(rough)),
            now.minusDays(2) to totals(listOf(meal)),
            now.minusDays(3) to totals(listOf(meal,List(4){ Metric(null) })))
        val avg = averages(days,now)
        assertEquals("≈ 2000",avg[0].first.format(0))
        assertEquals(2,avg[0].second)
        assertEquals("90",avg[1].first.format(1))
        assertEquals(1,avg[1].second)
    }
}
