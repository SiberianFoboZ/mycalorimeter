package app.mycalorimeter

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private fun String.displayNumber() = replace('.',',')

@Composable
private fun FoodDetails(food: Food) {
    val basis = when (food.basis) {
        "100g" -> "100 г"
        "100ml" -> "100 мл"
        else -> "порцию"
    }
    Text("${food.kcal.displayNumber()} ккал на $basis",style = MaterialTheme.typography.titleMedium)
    if (listOf(food.protein,food.fat,food.carbs).any { it != null }) {
        Text("Б ${food.protein?.displayNumber() ?: "—"}   Ж ${food.fat?.displayNumber() ?: "—"}   У ${food.carbs?.displayNumber() ?: "—"}  г")
    }
    val serving = listOfNotNull(food.servingG?.let { it.displayNumber() + " г" },
        food.servingMl?.let { it.displayNumber() + " мл" })
    if (serving.isNotEmpty()) Text("Порция · " + serving.joinToString(" / "))
    food.mass?.let {
        val weight = Ratio(it.toBigDecimal(),(food.count ?: 1).toBigDecimal()).format(2)
        val pack = food.count?.let { n -> " · ${it.displayNumber()} г / $n шт." }.orEmpty()
        Text("1 шт. " + (if (food.approximate) "≈ " else "") + "$weight г$pack")
    }
}

@Composable
fun Products(vm: JournalModel) {
    var search by rememberSaveable { mutableStateOf("") }
    var archived by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    val versions = key(archived) {
        remember { vm.dao.catalog(archived) }.collectAsState(initial = null).value
    }
    Header("Мои продукты")
    Field("Поиск по названию",search,number = false) { search = it }
    Row(verticalAlignment = Alignment.CenterVertically,horizontalArrangement = gap) {
        Button({
            vm.editor = Editor("",catalog = true,initialName = search.trim())
        },enabled = !vm.busy) { Text("Новый продукт") }
        TextButton({ archived = !archived; expanded = null; search = "" }) {
            Text(if (archived) "К продуктам" else "Архив")
        }
    }
    if (versions == null) return
    val matches = versions.filter { it.food.name.contains(search.trim(),true) }
    if (matches.isEmpty()) Text(when {
        search.isNotBlank() -> "Совпадений нет"
        archived -> "Архив пуст"
        else -> "Здесь появятся продукты из дневника и рецептов. Можно заранее добавить продукт по этикетке."
    })
    matches.forEach { version ->
        val id = version.productId
        key(id) {
            Panel {
                Header(version.food.name)
                FoodDetails(version.food)
                if (version.revision > 1) {
                    TextButton({ expanded = if (expanded == id) null else id }) {
                        Text(if (expanded == id) "Свернуть историю" else "История · версия № ${version.revision}")
                    }
                    if (expanded == id) {
                        val history by remember(id) { vm.dao.history(id) }.collectAsState(emptyList())
                        history.filter { it.id != version.id }.forEach { old ->
                            HorizontalDivider()
                            Text("№ ${old.revision} · ${old.food.name}")
                            FoodDetails(old.food)
                        }
                    }
                }
                Row(horizontalArrangement = gap) {
                    if (!archived) OutlinedButton({
                        vm.editor = Editor("",catalog = true,original = version)
                    },enabled = !vm.busy) { Text("Изменить") }
                    TextButton({
                        val moveToArchive = !archived
                        vm.write { archiveProduct(id,moveToArchive) }
                    },enabled = !vm.busy) { Text(if (archived) "Восстановить" else "В архив") }
                }
            }
        }
    }
}
