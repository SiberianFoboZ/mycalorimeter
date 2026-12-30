package app.mycalorimeter

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

data class Editor(val meal: String, val line: Line? = null, val ingredient: Boolean = false,
    val catalog: Boolean = false, val original: Version? = null, val initialName: String = "")

@Composable
fun Field(label: String, value: String, modifier: Modifier = Modifier,
          number: Boolean = true, change: (String) -> Unit) {
    OutlinedTextField(value, change, modifier.fillMaxWidth(), singleLine = true,
        label = { Text(label) }, keyboardOptions = KeyboardOptions(
            keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text))
}

@Composable
fun FoodEditor(vm: JournalModel, edit: Editor, recent: List<Recent>, date: String) {
    val old = edit.line
    val original = edit.original
    val initial = original?.food
    var search by rememberSaveable { mutableStateOf("") }
    var mode by rememberSaveable { mutableStateOf(when {
        edit.catalog -> "new"
        old == null -> "list"
        old.batch != null -> "recipe"
        old.version == null -> "rough"
        else -> "known"
    }) }
    var selected by rememberSaveable { mutableStateOf(old?.version?.id) }
    val version = old?.version?.takeIf { it.id == selected } ?: recent.find { it.version.id == selected }?.version
    var amount by rememberSaveable { mutableStateOf(old?.portion?.amount ?: "100") }
    var unit by rememberSaveable { mutableStateOf(old?.portion?.unit ?: "g") }
    var name by rememberSaveable { mutableStateOf(initial?.name ?: old?.portion?.name ?: edit.initialName) }
    var kcal by rememberSaveable { mutableStateOf(initial?.kcal ?: old?.portion?.estimate ?: "") }
    var protein by rememberSaveable { mutableStateOf(initial?.protein.orEmpty()) }
    var fat by rememberSaveable { mutableStateOf(initial?.fat.orEmpty()) }
    var carbs by rememberSaveable { mutableStateOf(initial?.carbs.orEmpty()) }
    var mass by rememberSaveable { mutableStateOf(initial?.mass.orEmpty()) }
    var count by rememberSaveable { mutableStateOf(initial?.count?.toString().orEmpty()) }
    var approx by rememberSaveable { mutableStateOf(initial?.approximate == true && initial.count == null) }
    var basis by rememberSaveable { mutableStateOf(initial?.basis ?: "100g") }
    var grams by rememberSaveable { mutableStateOf(initial?.servingG.orEmpty()) }
    var ml by rememberSaveable { mutableStateOf(initial?.servingMl.orEmpty()) }
    var unknown by rememberSaveable { mutableStateOf(old != null && old.version == null && old.portion.estimate == null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton({ vm.editor = null }, enabled = !vm.busy) { Text("Отмена") }
        Text(if (edit.catalog) "Мои продукты" else if (edit.ingredient) "Ингредиент" else meals.getValue(edit.meal),
            Modifier.weight(1f),style = MaterialTheme.typography.titleMedium)
        if (old != null) TextButton({ vm.delete(old.entry) }, enabled = !vm.busy) {
            Text("Удалить",color = MaterialTheme.colorScheme.error)
        }
    }
    if (old != null && mode != "list") TextButton({
        selected = null
        mode = "list"
        kcal = ""
        unknown = false
    }) { Text("Заменить запись") }
    if (mode == "recipe") {
        RecipePicker(vm,edit,date)
        return
    }
    if (mode == "list") {
        Header(if (edit.ingredient) "Выберите продукт" else "Добавить еду")
        if (!edit.ingredient && old == null) OutlinedButton({ mode = "recipe" },Modifier.fillMaxWidth()) { Text("Мои рецепты") }
        Field("Поиск по названию",search,number = false) { search = it }
        Row(horizontalArrangement = gap) {
            Button({
                name = search.trim()
                amount = "100"
                unit = "g"
                basis = "100g"
                mode = "new"
            }) { Text("Новый продукт") }
            if (!edit.ingredient) OutlinedButton({ name = search.trim(); mode = "rough" }) { Text("На глаз") }
        }
        if (recent.isEmpty()) Text("Создайте первый продукт по этикетке. В следующий раз здесь появится последняя порция.")
        else Text("Мои продукты",style = MaterialTheme.typography.titleMedium)
        recent.filter { it.version.food.name.contains(search.trim(),true) }.forEach { item ->
            val f = item.version.food
            Surface(Modifier.fillMaxWidth().clickable {
                selected = item.version.id
                amount = item.suggestedAmount
                unit = item.suggestedUnit
                mode = "known"
            },shape = MaterialTheme.shapes.large) {
                Column(Modifier.padding(16.dp)) {
                    Text(f.name,style = MaterialTheme.typography.titleMedium)
                    Text(if (!item.compatible) "Выбрать порцию" else
                        "${item.suggestedAmount.replace('.',',')} ${units[item.suggestedUnit]} · " +
                            f.calculate(item.suggestedAmount.toBigDecimal(),item.suggestedUnit)[0].format(0) + " ккал")
                }
            }
        }
        return
    }
    fun submit(portion: Portion, new: Version? = null) {
        vm.write(closeEditor = true) {
            if (edit.ingredient) {
                val draft = requireNotNull(vm.draft)
                val product = requireNotNull(new ?: version)
                if (new != null) createProduct(new)
                draft.parts.add(Component(Ingredient("",draft.parts.size,product.id,portion.amount,portion.unit),product))
            } else record(date,edit.meal,portion,new,old?.entry)
        }
    }
    val save = if (old == null) "Добавить" else "Сохранить"
    val energy = decimal(kcal)?.toPlainString()
    if (mode == "rough") {
        Header("На глаз")
        Field(if (unknown) "Название" else "Название (необязательно)",name,number = false) { name = it }
        if (!unknown) Field("Ккал за всё съеденное",kcal) { kcal = it }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(unknown,{ unknown = it })
            Text("Без оценки")
        }
        Button({
            submit(Portion(uuid(),null,name.trim().ifEmpty { "Примерная порция" },"1","serving",
                if (unknown) null else energy))
        },Modifier.fillMaxWidth(), enabled = !vm.busy && if (unknown) name.isNotBlank() else energy != null) {
            Text(if (unknown || energy == null) save else "$save ≈ $energy ккал")
        }
        return
    }
    val creating = mode == "new"
    val massValue = decimal(mass)?.takeIf { it.signum() > 0 }
    val countValue = count.toIntOrNull()?.takeIf { it > 0 }
    if (creating) {
        Header(if (initial == null) "Новый продукт" else "Изменить продукт")
        Field("Название",name,number = false) { name = it }
        Text("Данные с этикетки")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            mapOf("100g" to "100 г","100ml" to "100 мл","serving" to "Порция").forEach { (key,title) ->
                FilterChip(basis == key,{
                    basis = key
                    unit = when (key) { "100g" -> "g"; "100ml" -> "ml"; else -> "serving" }
                    amount = if (key == "serving") "1" else "100"
                },{ Text(title) })
            }
        }
        Field("Ккал",kcal) { kcal = it }
        Text("БЖУ в граммах · по желанию",style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Field("Белки",protein,Modifier.weight(1f)) { protein = it }
            Field("Жиры",fat,Modifier.weight(1f)) { fat = it }
            Field("Углев.",carbs,Modifier.weight(1f)) { carbs = it }
        }
        Panel {
            Text("Одна порция · по желанию",style = MaterialTheme.typography.titleMedium)
            Text("Для перевода между граммами и миллилитрами укажите оба значения для одной и той же порции.")
            Row(horizontalArrangement = gap) {
                Field("Вес, г",grams,Modifier.weight(1f)) { grams = it }
                Field("Объём, мл",ml,Modifier.weight(1f)) { ml = it }
            }
        }
        Panel {
            Text("Считать в штуках · по желанию",style = MaterialTheme.typography.titleMedium)
            Text("Укажите вес одной штуки или массу нетто и число штук в пачке.")
            Field("Вес, г",mass) {
                mass = it
                if (it.isBlank()) { count = ""; approx = false }
            }
            if (mass.isNotBlank()) {
                Field("Штук в пачке",count) { count = it }
                if (count.isBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(approx,{ approx = it })
                    Text("Примерный вес")
                }
                if (massValue != null && countValue != null)
                    Text("1 шт. ≈ " + Ratio(massValue,countValue.toBigDecimal()).format(2) + " г")
            }
        }
    } else Header(version?.food?.name ?: "Загрузка…")
    val pieces = mass.isNotBlank()
    val servingG = positive(grams)?.toPlainString()
    val servingMl = positive(ml)?.toPlainString()
    val unitError = when {
        grams.isNotBlank() && servingG == null || ml.isNotBlank() && servingMl == null ->
            "Вес и объём порции должны быть положительными."
        pieces && massValue == null -> "Укажите положительный вес."
        pieces && count.isNotBlank() && countValue == null -> "Число штук в пачке должно быть целым и положительным."
        pieces && basis == "serving" && servingG == null -> "Для штук укажите вес одной порции."
        pieces && basis == "100ml" && (servingG == null || servingMl == null) ->
            "Для штук укажите вес и объём одной порции."
        else -> null
    }
    val valid = name.isNotBlank() && energy != null &&
        listOf(protein,fat,carbs).all { it.isBlank() || decimal(it) != null } &&
        unitError == null
    val food = if (!creating) version?.food else if (!valid) null else Food(name.trim(),basis,energy!!,
        decimal(protein)?.toPlainString(),decimal(fat)?.toPlainString(),decimal(carbs)?.toPlainString(),
        if (pieces) massValue!!.toPlainString() else null, if (pieces) countValue else null,
        pieces && (approx || countValue != null),servingG,servingMl)
    if (creating && unitError != null) Text(unitError,color = MaterialTheme.colorScheme.error)
    if (edit.catalog) {
        if (original != null) Text("Изменения попадут в версию № ${original.revision + 1}. Дневник, шаблоны и состав сохранённых блюд останутся прежними.")
        if (food == null && unitError == null) Text("Заполните название, ккал и проверьте значения БЖУ.")
        Button({
            val card = requireNotNull(food)
            vm.write(closeEditor = true) {
                if (original == null) createProduct(Version(uuid(),uuid(),card))
                else revise(original,card)
            }
        },Modifier.fillMaxWidth(),enabled = !vm.busy && food != null && food != initial) {
            Text(if (original == null) "Сохранить продукт" else "Сохранить новую версию")
        }
        return
    }
    if (food != null) {
        val available = units.keys.filter { food.supports(it) }
        if (available.size > 1 || unit !in available) Row(Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = gap) {
            available.forEach { key ->
                FilterChip(unit == key,{
                    if (unit != key) { unit = key; amount = defaultAmount(key) }
                },{ Text(units.getValue(key)) })
            }
        }
        if (unit !in available) {
            Text("Выберите доступную единицу измерения.")
            return
        }
    }
    val quantity = decimal(amount)?.takeIf { it.signum() > 0 }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (unit == "piece") IconButton({ amount = (quantity!! - 1.toBigDecimal()).label() },
            enabled = quantity != null && quantity > 1.toBigDecimal()) { Text("−") }
        Field((if (edit.ingredient) "Количество" else "Съедено") + ", ${units[unit]}",amount,Modifier.weight(1f)) { amount = it }
        if (unit == "piece") IconButton({ amount = ((quantity ?: 0.toBigDecimal()) + 1.toBigDecimal()).label() }) { Text("+") }
    }
    if (food != null && quantity != null) {
        val values = food.calculate(quantity,unit)
        if (unit == "piece") {
            val weight = Ratio(quantity * food.mass!!.toBigDecimal(), (food.count ?: 1).toBigDecimal())
            Text("Вес " + (if (food.approximate) "≈ " else "") + weight.format(2) + " г")
        }
        if (values.drop(1).any { it.value != null })
            Text((1..3).joinToString("   ") { "${nutrients[it].first()} ${values[it].format(it)} г" })
        Button({
            val v = version ?: Version(uuid(),uuid(),food)
            submit(Portion(uuid(),v.id,food.name,quantity.toPlainString(),unit),if (creating) v else null)
        },Modifier.fillMaxWidth(),enabled = !vm.busy) {
            Text((if (creating && old == null) "Сохранить и добавить" else save) + " ${values[0].format(0)} ккал")
        }
    } else Text("Укажите название, ккал и положительное количество. Проверьте числа в заполненных полях.")
}
