package app.mycalorimeter

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

fun decimal(raw: String): BigDecimal? = raw.trim().replace(',', '.')
    .takeIf { it.matches(Regex("""[0-9]{1,9}(\.[0-9]{1,6})?""")) }?.toBigDecimal()

fun BigDecimal.label() = stripTrailingZeros().toPlainString().replace('.', ',')

// Keep the denominator until display, even for recurring weights such as 500/11.
data class Ratio(val n: BigDecimal, val d: BigDecimal = BigDecimal.ONE) {
    init { require(d.signum() > 0) }
    operator fun plus(other: Ratio) = Ratio(n * other.d + other.n * d, d * other.d)
    fun format(scale: Int) = n.divide(d, scale, RoundingMode.HALF_UP).label()
}

data class Metric(val value: Ratio?, val estimated: Boolean = false, val partial: Boolean = false) {
    fun format(index: Int): String {
        if (value == null) return "—"
        return (if (estimated) "≈ " else "") + value.format(if (index == 0) 0 else 1)
    }
}

data class Food(
    val name: String, val basis: String, val kcal: String,
    val protein: String?, val fat: String?, val carbs: String?,
    val mass: String?, val count: Int?, val approximate: Boolean,
    val servingG: String? = null, val servingMl: String? = null
) {
    val baseUnit get() = when (basis) { "100g" -> "g"; "100ml" -> "ml"; else -> "serving" }

    fun supports(unit: String) = supportsUnit(basis,unit,servingG,servingMl,mass)

    fun calculate(quantity: BigDecimal, unit: String): List<Metric> {
        require(quantity.signum() > 0 && supports(unit))
        val pieces = unit == "piece"
        // Convert through a shared serving, keeping the ratio exact until display.
        val source = if (pieces) "g" else unit
        fun perServing(key: String) = when (key) {
            "g" -> servingG!!.toBigDecimal()
            "ml" -> servingMl!!.toBigDecimal()
            else -> BigDecimal.ONE
        }
        var multiplier = if (pieces) quantity * mass!!.toBigDecimal() else quantity
        var divisor = (if (basis == "serving") 1 else 100).toBigDecimal() *
            (if (pieces) count ?: 1 else 1).toBigDecimal()
        if (source != baseUnit) {
            multiplier *= perServing(baseUnit)
            divisor *= perServing(source)
        }
        return listOf(kcal, protein, fat, carbs).map {
            Metric(it?.let { v -> Ratio(v.toBigDecimal() * multiplier, divisor) },
                it != null && pieces && approximate)
        }
    }
}

fun supportsUnit(basis: String, unit: String, grams: String?, ml: String?, mass: String?): Boolean {
    val g = grams?.let(::positive) != null
    val v = ml?.let(::positive) != null
    val byWeight = basis == "100g" || (g && (basis == "serving" || basis == "100ml" && v))
    return when (unit) {
        "g" -> byWeight
        "ml" -> basis == "100ml" || (v && (basis == "serving" || basis == "100g" && g))
        "serving" -> basis == "serving" || basis == "100g" && g || basis == "100ml" && v
        "piece" -> byWeight && mass?.let(::positive) != null
        else -> false
    }
}

fun defaultAmount(unit: String) = if (unit == "serving" || unit == "piece") "1" else "100"

data class Total(val metric: Metric, val included: Int, val size: Int) {
    fun label(index: Int) = metric.format(index) +
        if (metric.partial && metric.value != null) " ($included из $size полностью)" else ""
}

fun totals(rows: List<List<Metric>>) = List(4) { i ->
    val known = rows.map { it[i] }.filter { it.value != null }
    val complete = known.count { !it.partial }
    Total(Metric(known.mapNotNull { it.value }.reduceOrNull(Ratio::plus),
        known.any { it.estimated }, complete < rows.size), complete, rows.size)
}

fun averages(days: Map<LocalDate, List<Total>>, today: LocalDate) = List(4) { i ->
    val complete = days.filterKeys { it < today }.values.map { it[i] }
        .filter { it.included > 0 && it.included == it.size }
    val sum = complete.mapNotNull { it.metric.value }.reduceOrNull(Ratio::plus)
    Metric(sum?.let { Ratio(it.n, it.d * complete.size.toBigDecimal()) },
        complete.any { it.metric.estimated }) to complete.size
}
