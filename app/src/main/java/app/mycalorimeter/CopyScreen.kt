package app.mycalorimeter

import android.app.DatePickerDialog
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

fun LocalDate.displayDate(): String = format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))

class CopyDraft(val source: String, destination: LocalDate, rows: List<Line>, meal: String? = null) {
    val id = uuid()
    var target by mutableStateOf(destination)
    var replace by mutableStateOf(false)
    val choices = rows.map { Choice(it,meal ?: it.entry.meal) }.toMutableStateList()
}

@Composable
fun DateAction(label: String, initial: LocalDate, choose: (LocalDate) -> Unit) {
    val context = LocalContext.current
    val dialogTheme = if (LocalDarkTheme.current) android.R.style.Theme_Material_Dialog_Alert else 0
    TextButton({
        DatePickerDialog(context,dialogTheme,{ _,year,month,day -> choose(LocalDate.of(year,month+1,day)) },
            initial.year,initial.monthValue-1,initial.dayOfMonth).show()
    }) { Text(label) }
}

@Composable
fun CopyActions(vm: JournalModel, day: LocalDate, lines: List<Line>) {
    var dialog by remember { mutableStateOf("") }
    val latest by remember(day) { vm.copies.latest(day.toString()) }.collectAsState(null)
    Panel {
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ vm.fromDay(day.minusDays(1),day) },enabled = !vm.busy) { Text("Повторить вчера") }
            TextButton({ dialog = "load" }) { Text("Из шаблона") }
        }
        DateAction("Копировать из даты",day.minusDays(1)) { vm.fromDay(it,day) }
        if (lines.isNotEmpty()) TextButton({ dialog = "save" }) { Text("Сохранить как шаблон") }
        latest?.let { op ->
            TextButton({ vm.undoCopy(op.id) },enabled = !vm.busy) { Text("Отменить последнее копирование") }
        }
    }
    if (dialog == "save") {
        val groups = lines.groupBy { it.entry.meal }
        var chosen by remember { mutableStateOf(groups.keys.toSet()) }
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { dialog = "" },title = { Text("Новый шаблон") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Field("Название",name,number = false) { name = it }
                    groups.forEach { (meal,rows) ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(meal in chosen,{ chosen = if (it) chosen + meal else chosen - meal })
                            Text("${meals[meal]} · ${rows.size}")
                        }
                    }
                }
            },
            confirmButton = {
                Button({
                    val selected = lines.filter { it.entry.meal in chosen }
                    vm.write {
                        vm.copies.storeTemplate(name,selected)
                        dialog = ""
                    }
                },enabled = chosen.isNotEmpty() && name.isNotBlank() && !vm.busy) { Text("Сохранить") }
            },dismissButton = { TextButton({ dialog = "" }) { Text("Отмена") } })
    }
    if (dialog == "load") {
        val menus by remember { vm.copies.templates() }.collectAsState(emptyList())
        AlertDialog(onDismissRequest = { dialog = "" },title = { Text("Шаблоны") },text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (menus.isEmpty()) Text("Откройте день с записями и нажмите «Сохранить как шаблон».")
                menus.forEach { menu ->
                    TextButton({
                        vm.write {
                            val rows = vm.copies.template(menu.id)
                            vm.preview = CopyDraft("Шаблон «${menu.name}»",day,rows)
                            dialog = ""
                        }
                    },enabled = !vm.busy) { Text(menu.name) }
                }
            }
        },confirmButton = { TextButton({ dialog = "" }) { Text("Закрыть") } })
    }
}

private fun energy(rows: List<Line>): String =
    (if (rows.isEmpty()) "0" else totals(rows.map { it.metrics() })[0].label(0)) + " ккал"

@Composable
private fun ProductDialog(recent: List<Recent>, dismiss: () -> Unit, pick: (Recent) -> Unit) {
    var search by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss,title = { Text("Выберите продукт") },text = {
        Column {
            Field("Поиск",search,number = false) { search = it }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (recent.isEmpty()) Text("Сначала создайте продукт в дневнике.")
                recent.filter { it.version.food.name.contains(search.trim(),true) }.forEach { item ->
                    TextButton({ pick(item) }) { Text(item.version.food.name) }
                }
            }
        }
    },confirmButton = { TextButton(dismiss) { Text("Отмена") } })
}

private fun Recent.choice(old: Choice?): Choice {
    val food = version.food
    val unit = suggestedUnit
    val amount = suggestedAmount
    val p = Portion(uuid(),version.id,food.name,amount,unit)
    val origin = old?.line?.entry ?: Entry(uuid(),"","breakfast",p.id,0L)
    return Choice(Line(origin.copy(portionId = p.id),p,version,null),old?.target ?: "breakfast")
}

@Composable
fun CopyPreview(vm: JournalModel, draft: CopyDraft, recent: List<Recent>) {
    val date = draft.target.toString()
    val destination = key(date) {
        remember(date) { vm.dao.lines(date,date) }.collectAsState(initial = null).value
    }
    val plan = CopyPlan(draft.id,date,draft.replace,draft.choices.toList(),destination.orEmpty())
    var pick by remember { mutableStateOf<Int?>(null) }
    var confirm by remember { mutableStateOf<CopyPlan?>(null) }
    TextButton({ vm.preview = null }, enabled = !vm.busy) { Text("Отмена") }
    Header("Копирование")
    Text("Источник · ${draft.source}")
    DateAction("Куда · ${draft.target.displayDate()}",draft.target) { draft.target = it }
    if (draft.choices.isEmpty()) Text("В источнике нет записей.")
    else Text("Отметьте нужные строки и выберите, куда их добавить. Исходные записи сохранятся.",
        style = MaterialTheme.typography.bodyMedium)
    draft.choices.indices.groupBy { draft.choices[it].line.entry.meal }.forEach { (meal,indices) ->
        Text("Из раздела «${meals.getValue(meal)}»",style = MaterialTheme.typography.titleMedium)
        indices.forEach { index ->
            val choice = draft.choices[index]
            val line = choice.line
            val portion = line.portion
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(choice.checked,{ draft.choices[index] = choice.copy(checked = it) })
                    Text(portion.name + (line.batch?.let { " · № ${it.info.number}" } ?: ""),Modifier.weight(1f))
                    choice.adjusted()?.let { Text(energy(listOf(it))) }
                }
                if (choice.checked) {
                    if (line.version != null || line.batch != null) {
                        Field("Количество, ${units[portion.unit]}",choice.amount) {
                            draft.choices[index] = choice.copy(amount = it)
                        }
                    } else if (choice.estimate != null) {
                        Field("Оценка за порцию, ккал",choice.estimate) {
                            draft.choices[index] = choice.copy(estimate = it)
                        }
                    } else Text("Без оценки")
                    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        meals.forEach { (key,title) ->
                            FilterChip(choice.target == key,{ draft.choices[index] = choice.copy(target = key) },{ Text(title) })
                        }
                    }
                    when {
                        choice.adjusted() == null -> Text(if (choice.estimate != null) "Проверьте калорийность"
                            else "Введите положительное количество",color = MaterialTheme.colorScheme.error)
                        line.entry.localDay == date && choice.target == line.entry.meal ->
                            Text("Выберите другую дату или приём пищи",color = MaterialTheme.colorScheme.error)
                        plan.existing.any(choice::matches) -> Text("Такая порция уже есть · ${meals[choice.target]}",
                            color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton({ pick = index }) { Text("Заменить продукт") }
                }
            }
        }
    }
    OutlinedButton({ pick = -1 }) { Text("+ Продукт") }
    pick?.let { index ->
        ProductDialog(recent,{ pick = null }) { item ->
            if (index < 0) draft.choices.add(item.choice(null))
            else draft.choices[index] = item.choice(draft.choices[index])
            pick = null
        }
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(draft.replace,{ draft.replace = it })
            Text("Заменить выбранные приёмы целиком")
        }
        if (plan.valid && destination != null) {
            Text("Добавится · ${energy(plan.incoming)}")
            Text("Итого за день · ${energy(plan.result)}",style = MaterialTheme.typography.titleMedium)
        }
        Button({ if (draft.replace) confirm = plan else vm.commit(plan) },Modifier.fillMaxWidth(),
            enabled = plan.valid && destination != null && !vm.busy) {
            Text(if (draft.replace) "Проверить замену" else "Добавить в дневник")
        }
    }
    confirm?.let { pending ->
        AlertDialog(onDismissRequest = { confirm = null },title = { Text("Заменить приёмы?") },
            text = {
                val affected = pending.affected.joinToString { meals.getValue(it) }
                val removed = pending.existing.size - pending.retained.size
                Text("${draft.target.displayDate()} · $affected. Будут удалены записи ($removed) и добавлены выбранные порции.")
            },confirmButton = {
                Button({ confirm = null; vm.commit(pending) },enabled = !vm.busy) { Text("Заменить") }
            },dismissButton = { TextButton({ confirm = null }) { Text("Отмена") } })
    }
}

@Composable
fun UndoDialog(vm: JournalModel, review: UndoReview) {
    AlertDialog(onDismissRequest = { vm.review = null },title = { Text("Записи изменились") },text = {
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = gap) {
            Text(LocalDate.parse(review.expected.first().localDay).displayDate())
            Text("Восстановление отменит и более поздние изменения в этих приёмах.")
            listOf("После копирования" to review.expected,"Сейчас" to review.current,
                "После восстановления" to review.before).forEach { (label,entries) ->
                Text(label,style = MaterialTheme.typography.titleMedium)
                if (entries.isEmpty()) Text("Пусто")
                entries.forEach { entry ->
                    val p = review.portions.getValue(entry.portionId)
                    val value = if (p.versionId == null && p.batchId == null)
                        p.estimate?.let { "≈ $it ккал" } ?: "без оценки"
                    else "${p.amount} ${units[p.unit]}"
                    Text("${meals[entry.meal]} · ${p.name} · $value")
                }
            }
        }
    },confirmButton = {
        Button({ vm.undoCopy(review.operationId,review.current) },enabled = !vm.busy) { Text("Восстановить") }
    },dismissButton = { TextButton({ vm.review = null }) { Text("Оставить") } })
}
