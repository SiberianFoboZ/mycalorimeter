package app.mycalorimeter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.format.DateTimeFormatter

class RecipeDraft(val original: Recipe? = null, source: Batch? = null) {
    var name by mutableStateOf(original?.name.orEmpty())
    var label by mutableStateOf("")
    var grams by mutableStateOf(source?.info?.grams.orEmpty())
    var servings by mutableStateOf(source?.info?.servings.orEmpty())
    val parts = source?.parts.orEmpty().sortedBy { it.part.position }.toMutableStateList()
}

private fun RecipeVersion.title() = "№ $number" + if (label.isBlank()) "" else " · $label"

private fun RecipeVersion.description() = listOfNotNull(
    grams?.let { it.replace('.',',') + " г" },
    servings?.let { it.replace('.',',') + " порц." }
).joinToString(" · ")

private fun macros(metrics: List<Metric>) = (1..3).joinToString("   ") { i ->
    val m = metrics[i]
    val suffix = if (m.value != null && m.partial) " (частично)" else ""
    "${nutrients[i].first()} ${m.format(i)}$suffix"
}

@Composable
private fun NutritionCard(parts: List<Component>, grams: String?, servings: String?) {
    val total = totals(parts.map { it.metrics() })
    Text("Всё блюдо · ${total[0].label(0)} ккал",style = MaterialTheme.typography.titleMedium)
    if (total.drop(1).any { it.metric.value != null }) Text(macros(total.map { it.metric }) + " · г")
    val batch = Batch(RecipeVersion("","",0,0,"",grams,servings),parts)
    if (grams != null) Text("100 г · ${batch.metrics(100.toBigDecimal(),"g")[0].format(0)} ккал")
    if (servings != null) Text("1 порция · ${batch.metrics(1.toBigDecimal(),"serving")[0].format(0)} ккал")
}

@Composable
fun Cookbook(vm: JournalModel) {
    val draft = vm.draft
    if (draft != null) {
        DraftEditor(vm,draft)
        return
    }
    val books by remember { vm.dao.cookbook() }.collectAsState(emptyList())
    var archive by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    Header("Мои рецепты")
    Row(horizontalArrangement = gap) {
        Button({ vm.draft = RecipeDraft() }) { Text("Новый рецепт") }
        TextButton({ archive = !archive }) { Text(if (archive) "К рецептам" else "Архив") }
    }
    val shown = books.filter { it.recipe.archived == archive }
    if (shown.isEmpty()) Text(if (archive) "Архив пуст" else
        "Добавьте продукты и укажите вес готового блюда или число порций. Каждую новую партию можно сохранить отдельной версией.")
    shown.forEach { book ->
        val recipe = book.recipe
        key(recipe.id) {
            var selected by rememberSaveable(recipe.currentId) { mutableStateOf(recipe.currentId) }
            val batch = book.batches.firstOrNull { it.info.id == selected } ?: book.current()
            Panel {
                Header(recipe.name)
                Text("Текущая версия ${book.current().info.title()}")
                TextButton({ expanded = if (expanded == recipe.id) null else recipe.id }) {
                    Text(if (expanded == recipe.id) "Свернуть" else "Состав и версии (${book.batches.size})")
                }
                if (expanded == recipe.id) {
                    book.batches.sortedByDescending { it.info.number }.forEach { b ->
                        val date = Instant.ofEpochMilli(b.info.created).atZone(vm.zone)
                            .format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
                        FilterChip(selected == b.info.id, { selected = b.info.id }, {
                            Text("${b.info.title()} · $date · ${b.info.description()}")
                        })
                    }
                    batch.parts.sortedBy { it.part.position }.forEach {
                        Text("${it.product.food.name} · ${it.part.amount.replace('.',',')} ${units[it.part.unit]} · ${it.metrics()[0].format(0)} ккал")
                    }
                    HorizontalDivider()
                }
                NutritionCard(batch.parts,batch.info.grams,batch.info.servings)
                if (expanded == recipe.id) {
                    if (!archive) {
                        if (selected != recipe.currentId) OutlinedButton({
                            vm.write { check(setCurrent(recipe.id,batch.info.id) == 1) }
                        },enabled = !vm.busy) { Text("Сделать текущей") }
                        Button({ vm.draft = RecipeDraft(recipe,batch) }) { Text("Новая версия на основе № ${batch.info.number}") }
                    }
                    TextButton({ vm.write { archive(recipe.id,!recipe.archived) } },enabled = !vm.busy) {
                        Text(if (archive) "Восстановить" else "В архив")
                    }
                }
            }
        }
    }
}

@Composable
private fun DraftEditor(vm: JournalModel, draft: RecipeDraft) {
    TextButton({ vm.draft = null }, enabled = !vm.busy) { Text("Отмена") }
    if (draft.original == null) {
        Header("Новый рецепт")
        Field("Название блюда",draft.name,number = false) { draft.name = it }
    } else Header("${draft.name} · новая версия")
    Field("Подпись версии (необязательно)",draft.label,number = false) { draft.label = it }
    Text("Ингредиенты",style = MaterialTheme.typography.titleMedium)
    val validAmounts = draft.parts.all { positive(it.part.amount) != null }
    draft.parts.forEachIndexed { index,c ->
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.product.food.name,Modifier.weight(1f))
                TextButton({ draft.parts.removeAt(index) }) { Text("Убрать") }
            }
            Field("Количество, ${units[c.part.unit]}",c.part.amount) {
                draft.parts[index] = c.copy(part = c.part.copy(amount = it.replace(',','.')))
            }
            if (positive(c.part.amount) != null) Text(c.metrics()[0].format(0) + " ккал")
            else Text("Укажите положительное количество",color = MaterialTheme.colorScheme.error)
        }
    }
    OutlinedButton({ vm.editor = Editor("",ingredient = true) },Modifier.fillMaxWidth(),enabled = !vm.busy) {
        Text("+ Ингредиент")
    }
    Text("Выход после приготовления",style = MaterialTheme.typography.titleMedium)
    Text("Укажите вес без посуды, количество равных порций или оба значения.")
    Field("Вес блюда, г",draft.grams) { draft.grams = it }
    Field("Порции",draft.servings) { draft.servings = it }
    val grams = positive(draft.grams)?.toPlainString()
    val servings = positive(draft.servings)?.toPlainString()
    val valid = validAmounts && draft.parts.isNotEmpty() && draft.name.isNotBlank() &&
        (draft.grams.isBlank() || grams != null) && (draft.servings.isBlank() || servings != null) &&
        (grams != null || servings != null)
    if (validAmounts && draft.parts.isNotEmpty()) Panel { NutritionCard(draft.parts,grams,servings) }
    Button({
        val parts = draft.parts.map { it.copy(part = it.part.copy(amount = positive(it.part.amount)!!.toPlainString())) }
        vm.write {
            publish(draft.original,draft.name,draft.label,grams,servings,parts)
            vm.draft = null
        }
    },Modifier.fillMaxWidth(), enabled = valid && !vm.busy) { Text("Сохранить как текущую версию") }
}

@Composable
fun RecipePicker(vm: JournalModel, edit: Editor, date: String) {
    val books by remember { vm.dao.cookbook() }.collectAsState(initial = null)
    val old = edit.line
    var recipeId by rememberSaveable { mutableStateOf(old?.batch?.info?.recipeId) }
    val items = books ?: return
    val book = items.find { it.recipe.id == recipeId }
    if (book == null) {
        Header("Выберите рецепт")
        val active = items.filterNot { it.recipe.archived }
        if (active.isEmpty()) Text("Создайте блюдо в разделе «Рецепты» на нижней панели.")
        active.forEach { item ->
            Panel {
                TextButton({ recipeId = item.recipe.id }) { Text(item.recipe.name) }
                Text("${item.current().info.title()} · ${item.current().info.description()}")
            }
        }
        return
    }
    Header(book.recipe.name)
    var selected by rememberSaveable { mutableStateOf(old?.batch?.info?.id ?: book.recipe.currentId) }
    val batch = book.batches.single { it.info.id == selected }
    var unit by rememberSaveable { mutableStateOf(old?.portion?.unit ?: batch.info.defaultUnit()) }
    var amount by rememberSaveable { mutableStateOf(old?.portion?.amount ?: if (unit == "g") "100" else "1") }
    fun switchUnit(next: String) {
        unit = next
        amount = if (next == "g") "100" else "1"
    }
    Text("Версия для этой записи")
    book.batches.sortedByDescending { it.info.number }.forEach { b ->
        val preview = positive(amount)?.takeIf { b.info.output(unit) != null }
            ?.let { b.metrics(it,unit)[0].format(0) + " ккал" }
        Row(Modifier.fillMaxWidth().clickable {
            selected = b.info.id
            if (b.info.output(unit) == null) switchUnit(b.info.defaultUnit())
        },verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected == b.info.id,null)
            Column(Modifier.padding(10.dp)) {
                Text(b.info.title() + if (b.info.id == book.recipe.currentId) " · текущая" else "")
                Text(listOfNotNull(b.info.description(),preview).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
    Row(horizontalArrangement = gap) {
        if (batch.info.grams != null) FilterChip(unit == "g",{ if (unit != "g") switchUnit("g") },{ Text("Граммы") })
        if (batch.info.servings != null) FilterChip(unit == "serving",{ if (unit != "serving") switchUnit("serving") },{ Text("Порции") })
    }
    Field("Съедено, ${units[unit]}",amount) { amount = it }
    val quantity = positive(amount)
    if (quantity == null) {
        Text("Укажите положительное количество")
        return
    }
    val values = batch.metrics(quantity,unit)
    if (values.drop(1).any { it.value != null }) Text(macros(values) + " · г")
    Button({
        val portion = Portion(uuid(),null,book.recipe.name,quantity.toPlainString(),unit,batchId = selected)
        vm.write(closeEditor = true) { record(date,edit.meal,portion,null,old?.entry) }
    },Modifier.fillMaxWidth(),enabled = !vm.busy) {
        Text((if (old == null) "Добавить" else "Сохранить") + " ${values[0].format(0)} ккал")
    }
}
