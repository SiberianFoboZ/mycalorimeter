package app.mycalorimeter

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private const val warning = "JSON содержит личные данные в открытом виде. Храните файл в надёжном месте вне телефона, например на ПК через USB."

@Composable
private fun ExportButton(vm: JournalModel, title: String) {
    var warn by rememberSaveable { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) vm.export(it)
    }
    OutlinedButton({ warn = true },Modifier.fillMaxWidth(),enabled = !vm.busy) { Text(title) }
    if (warn) AlertDialog(onDismissRequest = { warn = false },
        title = { Text("Экспорт дневника") },text = { Text(warning) },
        confirmButton = {
            Button({
                warn = false
                val time = Instant.now().atZone(vm.zone).format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))
                create.launch("MyCalorimeter_$time.json")
            }) { Text("Выбрать файл") }
        },dismissButton = { TextButton({ warn = false }) { Text("Отмена") } })
}

@Composable
fun BackupPanel(vm: JournalModel) {
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) vm.inspect(it)
    }
    Panel {
        Header("Резервная копия")
        Text(if (vm.lastExport == 0L) "На этом устройстве ещё нет отметки об экспорте."
            else "Последний экспорт · " + Instant.ofEpochMilli(vm.lastExport).atZone(vm.zone)
                .format(DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")))
        Text("При удалении приложения или потере телефона можно потерять записи.",
            style = MaterialTheme.typography.bodyMedium)
        ExportButton(vm,"Сохранить в JSON")
        TextButton({ open.launch(arrayOf("application/json","text/plain","application/octet-stream")) },
            enabled = !vm.busy) { Text("Восстановить из файла") }
    }
}

@Composable
fun BackupDialogs(vm: JournalModel) {
    val backup = vm.pending
    if (backup != null && vm.fileStatus == null) {
        val summary = backup.summary
        fun date(value: String) = LocalDate.parse(value).displayDate()
        AlertDialog(onDismissRequest = { vm.discardBackup() },
            title = { Text("Заменить дневник?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement = gap) {
                    Text("Записей в файле · ${summary.count}")
                    if (summary.first != null && summary.last != null)
                        Text("${date(summary.first)} — ${date(summary.last)}")
                    else Text("В копии нет записей питания.")
                    Text("Продукты · ${summary.products}\nРецепты · ${summary.recipes}\nШаблоны · ${summary.templates}\nЗамеры · ${summary.measurements}\nЦели · ${summary.goals}")
                    Text("Все текущие данные и настройки будут заменены. Объединения записей нет.")
                    ExportButton(vm,"Сначала сохранить текущие данные")
                }
            },
            confirmButton = { Button({ vm.restore() },enabled = !vm.busy) { Text("Заменить всё") } },
            dismissButton = { TextButton({ vm.discardBackup() }) { Text("Отмена") } })
    }
    vm.fileStatus?.let { status ->
        AlertDialog(onDismissRequest = {}, title = { Text(status) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) }, confirmButton = {})
    }
    vm.fileMessage?.let { message ->
        AlertDialog(onDismissRequest = { vm.fileMessage = null },text = { Text(message) },
            confirmButton = { TextButton({ vm.fileMessage = null }) { Text("Понятно") } })
    }
}
