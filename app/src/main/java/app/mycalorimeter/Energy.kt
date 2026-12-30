package app.mycalorimeter

import java.math.BigDecimal
import java.math.RoundingMode

enum class Sex { MALE, FEMALE }
enum class ActivityLevel { INACTIVE, LOW, ACTIVE, VERY_ACTIVE }

data class Energy(val resting: Int, val maintenance: Int)

// All coefficients are in hundredths. Height in cm, weight in kg.
private data class Equation(val constant: Int, val age: Int, val height: Int, val weight: Int) {
    fun evaluate(years: Int, cm: BigDecimal, kg: BigDecimal): Int? {
        val value = (constant - age * years).toBigDecimal() +
            cm * height.toBigDecimal() + kg * weight.toBigDecimal()
        val rounded = value.movePointLeft(2).setScale(0, RoundingMode.HALF_UP)
        return rounded.takeIf { it.signum() > 0 && it <= Int.MAX_VALUE.toBigDecimal() }?.toInt()
    }
}

// Health Canada, EER equations for adults, in ActivityLevel order.
private val maintenanceEquations = mapOf(
    Sex.MALE to listOf(
        Equation(75307,1083,650,1410), Equation(58147,1083,830,1494),
        Equation(100482,1083,652,1591), Equation(-51788,1083,1561,1911)
    ),
    Sex.FEMALE to listOf(
        Equation(58490,701,572,1171), Equation(57577,701,660,1214),
        Equation(71025,701,654,1234), Equation(51183,701,907,1256)
    )
)

fun energyEstimate(age: Int, cm: BigDecimal, kg: BigDecimal, sex: Sex,
                   activity: ActivityLevel, eligible: Boolean): Energy? {
    if (!eligible || age !in 19..78 || cm.signum() <= 0 || kg.signum() <= 0) return null
    val rest = Equation(if (sex == Sex.MALE) 500 else -16100,500,625,1000)
    val daily = maintenanceEquations.getValue(sex)[activity.ordinal]
    return Energy(rest.evaluate(age,cm,kg) ?: return null, daily.evaluate(age,cm,kg) ?: return null)
}

data class Balance(val kcal: Long, val estimated: Boolean)

fun balance(goal: Int?, total: Total): Balance? {
    if (goal == null || total.included != total.size || total.metric.partial) return null
    val consumed = total.metric.value
    if (consumed == null) return if (total.size == 0) Balance(goal.toLong(),false) else null
    // Round once, consistently with the displayed daily total.
    val rounded = consumed.n.divide(consumed.d,0,RoundingMode.HALF_UP)
    if (rounded > Long.MAX_VALUE.toBigDecimal()) return null
    return Balance(goal.toLong() - rounded.toLong(), total.metric.estimated)
}
