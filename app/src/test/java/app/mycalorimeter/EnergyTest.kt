package app.mycalorimeter

import org.junit.Assert.*
import org.junit.Test

class EnergyTest {
    private fun calculate(sex: Sex, level: ActivityLevel, age: Int = 30, eligible: Boolean = true) =
        energyEstimate(age,170.toBigDecimal(),70.toBigDecimal(),sex,level,eligible)

    @Test fun allActivityLevels() {
        val men = ActivityLevel.entries.map { calculate(Sex.MALE,it)!! }
        val women = ActivityLevel.entries.map { calculate(Sex.FEMALE,it)!! }
        assertEquals(listOf(2520,2713,2902,3149),men.map { it.maintenance })
        assertEquals(listOf(2167,2337,2476,2723),women.map { it.maintenance })
        assertTrue(men.all { it.resting == 1618 })
        assertTrue(women.all { it.resting == 1452 })
    }

    @Test fun eligibilityAndBounds() {
        for (sex in Sex.entries) {
            assertNull(calculate(sex,ActivityLevel.LOW,eligible = false))
            for (age in listOf(18,79)) assertNull(calculate(sex,ActivityLevel.ACTIVE,age))
            for (age in listOf(19,78)) assertNotNull(calculate(sex,ActivityLevel.ACTIVE,age))
            assertNull(energyEstimate(30,170.toBigDecimal(),0.toBigDecimal(),sex,ActivityLevel.LOW,true))
        }
    }

    @Test fun estimatedAndMissingCalories() {
        val lunch = Metric(Ratio(550.toBigDecimal()),true)
        val breakfast = Metric(Ratio(390.toBigDecimal()))
        fun sum(vararg values: Metric) = totals(values.map { m -> List(4) { m } })[0]
        assertEquals(Balance(1060,true),balance(2000,sum(breakfast,lunch)))
        assertNull(balance(2000,sum(breakfast,Metric(null))))
        assertNull(balance(2000,sum(Metric(null))))
        assertEquals(Balance(2000,false),balance(2000,sum()))
        assertNull(balance(null,sum(breakfast)))
        assertEquals(Balance(-90,false),balance(300,sum(breakfast)))
        assertEquals(Balance(0,false),balance(390,sum(breakfast)))
    }

    @Test fun fractionalValuesRoundOnce() {
        val amount = Metric(Ratio(781.toBigDecimal(),2.toBigDecimal()))
        assertEquals(Balance(9,false),balance(400,Total(amount,1,1)))
        val estimate = energyEstimate(30,decimal("170,5")!!,decimal("70,5")!!,Sex.MALE,ActivityLevel.INACTIVE,true)
        assertEquals(Energy(1626,2530),estimate)
    }
}
