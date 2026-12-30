package app.mycalorimeter

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDate

@Composable
fun Summary(lines: List<Line>, start: LocalDate, end: LocalDate, today: LocalDate, open: (LocalDate) -> Unit) {
    val days = lines.groupBy { LocalDate.parse(it.entry.localDay) }
        .mapValues { (_, rows) -> totals(rows.map { it.metrics() }) }
    val dates = generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }.toList()
    val passed = dates.count { it < today }
    var selected by rememberSaveable { mutableIntStateOf(0) }
    Panel {
        Header("В среднем за сутки")
        Text("По записям за прошедшие дни",style = MaterialTheme.typography.bodySmall)
        averages(days,today).forEachIndexed { i,(metric,n) ->
            Row(Modifier.fillMaxWidth().clickable { selected = i }.padding(vertical = 10.dp)) {
                Text(nutrients[i],Modifier.weight(1f),color = if (selected == i)
                    MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                Text(metric.format(i) + if (i == 0) " ккал" else " г")
                Text("  ·  $n из $passed")
            }
        }
        Text("Дни с пропусками исключены для каждого показателя отдельно.",style = MaterialTheme.typography.bodySmall)
    }
    Header(nutrients[selected] + " по дням")
    val peak = days.values.mapNotNull { it[selected].metric.value?.format(1)?.replace(',','.')?.toFloatOrNull() }
        .maxOrNull()?.coerceAtLeast(1f) ?: 1f
    Panel {
        dates.forEach { date ->
            val total = days[date]?.get(selected)
            val value = total?.metric?.value?.format(1)?.replace(',','.')?.toFloatOrNull()
            Column(Modifier.fillMaxWidth().clickable { open(date) }.padding(vertical = 6.dp)) {
                Row {
                    Text(if (date == today) "Сегодня · день идёт" else date.title(),Modifier.weight(1f))
                    Text(total?.label(selected) ?: "Нет записей")
                }
                if (value != null) LinearProgressIndicator(progress = { value / peak },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
            }
        }
    }
}

private val measures = mapOf("weight" to "Вес, кг","waist" to "Талия, см","hips" to "Бёдра, см",
    "chest" to "Грудь, см","fat" to "Жир, %")

@Composable
fun Measures(vm: JournalModel, start: LocalDate, end: LocalDate, today: LocalDate, day: LocalDate) {
    var kind by rememberSaveable { mutableStateOf("weight") }
    val rows by remember(start,end) { vm.dao.measurements(start.toString(),end.toString()) }
        .collectAsState(initial = null)
    val entries = rows?.filter { it.kind == kind } ?: return
    var date by rememberSaveable { mutableStateOf(minOf(day,today).toString()) }
    val existing = entries.firstOrNull { it.localDay == date }
    var input by rememberSaveable(kind,date,existing) { mutableStateOf(existing?.reading.orEmpty().replace('.',',')) }
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = gap) {
        measures.forEach { (key,title) -> FilterChip(kind == key,{ kind = key },{ Text(title) }) }
    }
    if (start <= today) Panel {
        Text("Дата замера")
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = gap) {
            generateSequence(minOf(today,end)) { it.minusDays(1) }.takeWhile { it >= start }.forEach {
                FilterChip(date == it.toString(),{ date = it.toString() },{ Text(it.title()) })
            }
        }
        Field(measures.getValue(kind),input) { input = it }
        val value = decimal(input)?.takeIf { if (kind == "fat") it <= 100.toBigDecimal() else it.signum() > 0 }
        Button({
            vm.write { save(Measurement(existing?.id ?: uuid(), date, kind, value!!.toPlainString())) }
        },enabled = value != null && !vm.busy) { Text(if (existing == null) "Добавить замер" else "Обновить замер") }
    }
    Panel {
        Header("История")
        if (entries.isEmpty()) Text("За этот период замеров нет")
        if (entries.size > 1) {
            val delta = entries.first().reading.toBigDecimal() - entries.last().reading.toBigDecimal()
            Text("Изменение за период: " + (if (delta.signum() > 0) "+" else "") + delta.label())
        }
        entries.forEach { item ->
            Row(Modifier.fillMaxWidth().clickable { date = item.localDay }.padding(vertical = 10.dp)) {
                Text(LocalDate.parse(item.localDay).title(),Modifier.weight(1f))
                Text(item.reading.replace('.',','))
            }
        }
    }
}
