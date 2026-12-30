package app.mycalorimeter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.flow.combine

@Composable
fun DayGoal(goal: Int?, total: Total, open: () -> Unit) {
    val dark = LocalDarkTheme.current
    val left = balance(goal,total)
    if (goal != null) {
        if (left == null) {
            Text("Итог неполный · остаток неизвестен")
        } else {
            val prefix = if (left.kcal < 0) "Сверх цели на " else "Осталось "
            Text(prefix + (if (left.estimated) "≈ " else "") + abs(left.kcal) + " ккал",
                style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(
                progress = { (1f - left.kcal.toFloat() / goal).coerceIn(0f,1f) },
                modifier = Modifier.fillMaxWidth(),
                color = if (dark) MaterialTheme.colorScheme.primary else Color(0xFFBCED94),
                trackColor = if (dark) MaterialTheme.colorScheme.outlineVariant else Color(0xFF497568)
            )
        }
    }
    TextButton(open,colors = ButtonDefaults.textButtonColors(
        contentColor = if (dark) MaterialTheme.colorScheme.primary else Color(0xFFD8F8CF))) {
        Text(if (goal == null) "Калькулятор · задать цель" else "Цель $goal ккал · изменить")
    }
}

private val activities = mapOf(
    ActivityLevel.INACTIVE to ("Минимальная" to "Сидячая работа, бытовые дела и около получаса ходьбы в день."),
    ActivityLevel.LOW to ("Низкая" to "Помимо обычных дел, 60–80 минут быстрой ходьбы в день."),
    ActivityLevel.ACTIVE to ("Средняя" to "За день 30–50 минут быстрой ходьбы, 45 минут велосипеда и 40 минут парного тенниса."),
    ActivityLevel.VERY_ACTIVE to ("Очень высокая" to "Длительные ежедневные нагрузки, например 45 минут велосипеда, 25 минут бега и час парного тенниса.")
)

private val sources = mapOf(GoalSource.MAINTENANCE to "Поддержание веса",
    GoalSource.MANUAL to "Своя цель", GoalSource.OFF to "Без цели")

@Composable
private fun Option(label: String, selected: Boolean, choose: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = choose).padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected,null)
        Spacer(Modifier.width(10.dp))
        Text(label)
    }
}

@Composable
fun Calculator(vm: JournalModel, today: LocalDate) {
    Header("Калькулятор и цели")
    val inputs by remember(today) {
        combine(vm.goals.profile(),vm.goals.weight(today.toString()),vm.goals.history()) { p,w,h ->
            Triple(p,w,h)
        }
    }.collectAsState(initial = null)
    val (profile,last,history) = inputs ?: return
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    var mode by rememberSaveable { mutableStateOf(GoalSource.MAINTENANCE) }
    var manual by rememberSaveable { mutableStateOf("") }
    var age by rememberSaveable { mutableStateOf(profile?.age?.toString().orEmpty()) }
    var height by rememberSaveable { mutableStateOf(profile?.height.orEmpty().replace('.',',')) }
    var weight by rememberSaveable(last?.id,last?.reading) { mutableStateOf(last?.reading.orEmpty().replace('.',',')) }
    var sex by rememberSaveable { mutableStateOf(profile?.sex) }
    var activity by rememberSaveable { mutableStateOf(profile?.activity ?: ActivityLevel.INACTIVE) }
    // Ask again on reopening. Do not write pregnancy or lactation status to saved state.
    var eligible by remember { mutableStateOf<Boolean?>(null) }
    var confirming by remember { mutableStateOf(false) }
    val years = age.trim().toIntOrNull()
    val cm = positive(height)
    val kg = positive(weight)
    val selectedSex = sex
    val current = history.firstOrNull { it.effectiveDay <= date }
    val until = history.lastOrNull { it.effectiveDay > date }
    val estimate = if (years != null && cm != null && kg != null && selectedSex != null)
        energyEstimate(years,cm,kg,selectedSex,activity,eligible == true) else null
    val target = when (mode) {
        GoalSource.MAINTENANCE -> estimate?.maintenance
        GoalSource.MANUAL -> manual.trim().toIntOrNull()?.takeIf { it > 0 }
        GoalSource.OFF -> null
    }
    Panel {
        DateAction("Действует с ${LocalDate.parse(date).displayDate()}",LocalDate.parse(date)) { date = it.toString() }
        Text(current?.kcal?.let { "Цель на эту дату · $it ккал" } ?: "На эту дату цели нет")
        sources.forEach { (key,title) -> Option(title,mode == key) { mode = key } }
    }
    when (mode) {
        GoalSource.MANUAL -> Panel {
            Field("Цель в ккал за сутки",manual) { manual = it }
            if (manual.isNotEmpty() && target == null) Text("Введите положительное целое число.")
        }
        GoalSource.OFF -> Text("Дневник и история питания сохранятся.")
        GoalSource.MAINTENANCE -> {
            Panel {
                Text("Общий расчёт для взрослых 19–78 лет",style = MaterialTheme.typography.titleMedium)
                Option("Беременности и грудного вскармливания нет",eligible == true) { eligible = true }
                Option("Беременность или грудное вскармливание",eligible == false) { eligible = false }
                if (eligible == false) Text("Общий расчёт отключён. Можно продолжать вести дневник.")
            }
            if (eligible == true) {
                Panel {
                    Text("Пол для выбора формулы")
                    Row(horizontalArrangement = gap) {
                        FilterChip(sex == Sex.MALE,{ sex = Sex.MALE },{ Text("Мужской") })
                        FilterChip(sex == Sex.FEMALE,{ sex = Sex.FEMALE },{ Text("Женский") })
                    }
                    Field("Полных лет",age) { age = it }
                    if (age.isNotEmpty() && (years == null || years !in 19..78))
                        Text("Автоматический расчёт доступен с 19 до 78 лет.")
                    Field("Рост, см",height) { height = it }
                    Field("Вес, кг",weight) { weight = it }
                    if (last != null) TextButton({ weight = last.reading.replace('.',',') }) {
                        Text("Замер ${LocalDate.parse(last.localDay).displayDate()} · ${last.reading.replace('.',',')} кг")
                    }
                    Text("Разовый ввод веса не меняет историю замеров.",style = MaterialTheme.typography.bodySmall)
                }
                Panel {
                    Header("Активность")
                    Text("Оцените обычную неделю с учётом работы, ходьбы и тренировок. Ниже примеры одного дня.")
                    activities.forEach { (level,pair) ->
                        Option(pair.first,activity == level) { activity = level }
                        if (level == activity) Text(pair.second,style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Panel {
                    if (estimate == null) Text("Выберите пол и проверьте возраст, рост и вес.")
                    else {
                        Text("В покое · ≈ ${estimate.resting} ккал/сутки")
                        Text("Поддержание · ≈ ${estimate.maintenance} ккал/сутки",
                            style = MaterialTheme.typography.titleMedium)
                        Text("Это оценки. Реальный расход может отличаться. Поддержание уже учитывает расход в покое и привычную активность.")
                        Text("Миффлин — Сан Жеор, 1990 · Health Canada, EER",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    Button({ confirming = true },Modifier.fillMaxWidth(),
        enabled = !vm.busy && (target != null || (mode == GoalSource.OFF && current?.kcal != null))) {
        Text(target?.let { "Выбрать цель · $it ккал" } ?: if (mode == GoalSource.OFF) "Отключить цель" else "Выбрать цель")
    }
    if (confirming) AlertDialog(onDismissRequest = { confirming = false },
        title = { Text("Подтвердите изменение") },
        text = {
            Column(verticalArrangement = gap) {
                Text("С ${LocalDate.parse(date).displayDate()} · " + (target?.let { "$it ккал в сутки" } ?: "без цели"))
                if (current?.effectiveDay == date) Text("Настройка за эту дату будет заменена.")
                if (until != null) Text("С ${LocalDate.parse(until.effectiveDay).displayDate()} останется следующая настройка.")
                if (mode == GoalSource.MAINTENANCE) Text("Сохранятся возраст, рост, пол и активность. Вес берётся из замеров.")
            }
        },confirmButton = {
            Button({
                val settings = if (mode == GoalSource.MAINTENANCE)
                    CalculatorProfile(years!!,cm!!.toPlainString(),selectedSex!!,activity) else null
                val source = mode
                val effective = date
                confirming = false
                vm.write {
                    vm.goals.confirm(effective,target,source,settings)
                    vm.goToDay = effective
                }
            },enabled = !vm.busy) { Text("Подтвердить") }
        },dismissButton = { TextButton({ confirming = false }) { Text("Отмена") } })
    Panel {
        var expanded by rememberSaveable { mutableStateOf(false) }
        TextButton({ expanded = !expanded }) { Text("Есть ли минимальная калорийность?") }
        if (expanded) {
            Text("В некоторых программах снижения веса у взрослых с избыточным весом или ожирением использовали 1 200–1 500 ккал в сутки для женщин и 1 500–1 800 для мужчин.")
            Text("Нижняя граница диапазона и расход в покое не определяют безопасный минимум для конкретного человека. Рацион зависит от состояния здоровья и нагрузок.")
            Text("Источник · обзор NHLBI, 2013",style = MaterialTheme.typography.bodySmall)
        }
    }
    Panel {
        Header("История целей")
        if (history.isEmpty()) Text("Целей пока нет")
        history.forEach { goal ->
            Text("С ${LocalDate.parse(goal.effectiveDay).displayDate()} · ${sources[goal.source]}" +
                (goal.kcal?.let { " · $it ккал" } ?: ""))
        }
    }
}
