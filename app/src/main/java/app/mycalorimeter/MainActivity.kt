package app.mycalorimeter

import android.app.Application
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.core.view.WindowCompat
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class JournalModel(app: Application) : AndroidViewModel(app) {
    private val db = Room.databaseBuilder(app, AppDatabase::class.java, "diary.db")
        .addMigrations(migration1To2).build()
    val dao = db.diary()
    val goals = db.goals()
    val copies = db.copies()
    var preview by mutableStateOf<CopyDraft?>(null)
    var review by mutableStateOf<UndoReview?>(null)
    var goToDay by mutableStateOf<String?>(null)
    fun fromDay(source: LocalDate, target: LocalDate, meal: String? = null) = write {
        val rows = lines(source.toString(),source.toString()).first()
            .filter { meal == null || it.entry.meal == meal }
        preview = CopyDraft(source.displayDate(),target,rows)
    }
    fun commit(plan: CopyPlan) = write {
        copies.applyPlan(plan)
        preview = null
        goToDay = plan.day
        viewModelScope.launch {
            messages.currentSnackbarData?.dismiss()
            if (messages.showSnackbar("Рацион скопирован","Отменить") == SnackbarResult.ActionPerformed)
                undoCopy(plan.id)
        }
    }
    fun undoCopy(id: String, confirmed: List<Entry>? = null) = write {
        review = copies.undo(id,confirmed)
        messages.currentSnackbarData?.dismiss()
        if (review == null) viewModelScope.launch { messages.showSnackbar("Копирование отменено") }
    }
    private val prefs = app.getSharedPreferences("settings", 0)
    var zone by mutableStateOf(ZoneId.systemDefault())
    var theme by mutableIntStateOf(0)
    var initialized by mutableStateOf(false)
    var generation by mutableIntStateOf(0)
    var lastExport by mutableLongStateOf(prefs.getLong("lastExport",0))
    var pending by mutableStateOf<PreparedBackup?>(null)
        private set
    var fileStatus by mutableStateOf<String?>(null)
    var fileMessage by mutableStateOf<String?>(null)

    private fun applySettings(settings: DiarySettings) {
        zone = ZoneId.of(settings.zone)
        theme = settings.theme
    }

    init {
        viewModelScope.launch {
            db.settings().initialize(DiarySettings(prefs.getString("zone",null) ?: zone.id,prefs.getInt("theme",0)))
            applySettings(db.settings().current())
            initialized = true
        }
    }
    fun choose(i: Int) = write {
        db.settings().theme(i)
        theme = i
    }

    private fun fileJob(status: String, failure: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        fileStatus = status
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fileMessage = failure
            } finally {
                fileStatus = null
                busy = false
            }
        }
    }
    fun export(uri: Uri) = fileJob("Сохраняем копию…","Не удалось записать копию. Проверьте доступ и свободное место.") {
        withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            checkNotNull(resolver.openOutputStream(uri,"wt")).use { exportBackup(db,it) }
        }
        lastExport = System.currentTimeMillis()
        prefs.edit().putLong("lastExport",lastExport).apply()
        fileMessage = "Резервная копия сохранена."
    }
    fun inspect(uri: Uri) = fileJob("Проверяем файл…","Файл недоступен, повреждён или имеет неподдерживаемый формат. Дневник не изменён.") {
        val app = getApplication<Application>()
        pending = withContext(Dispatchers.IO) {
            checkNotNull(app.contentResolver.openInputStream(uri)).use { prepareBackup(app,it) }
        }
    }
    fun discardBackup() {
        pending?.close()
        pending = null
    }
    fun restore() = fileJob("Восстанавливаем дневник…","Восстановление не удалось. Изменения отменены.") {
        val backup = requireNotNull(pending)
        val settings = backup.database.settings().current()
        withContext(Dispatchers.IO) { restoreBackup(db,backup) }
        applySettings(settings)
        messages.currentSnackbarData?.dismiss()
        discardBackup()
        generation++
        fileMessage = "Дневник восстановлен."
    }
    var busy by mutableStateOf(false)
    var error by mutableStateOf(false)
    var editor by mutableStateOf<Editor?>(null)
    var draft by mutableStateOf<RecipeDraft?>(null)
    val messages = SnackbarHostState()
    fun write(closeEditor: Boolean = false, action: suspend Diary.() -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                dao.action()
                if (closeEditor) editor = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = true
            } finally { busy = false }
        }
    }
    fun delete(entry: Entry) = write(closeEditor = true) {
        remove(entry)
        viewModelScope.launch {
            if (messages.showSnackbar("Запись удалена","Отменить") == SnackbarResult.ActionPerformed)
                write { save(entry) }
        }
    }
    override fun onCleared() {
        discardBackup()
        db.close()
    }
}

val LocalDarkTheme = staticCompositionLocalOf { false }

private val nightColors = darkColorScheme(
    primary = Color(0xFF91D6B2), onPrimary = Color(0xFF092C1D),
    background = Color(0xFF101010), onBackground = Color(0xFFF4F4F4),
    surface = Color(0xFF1D1D1D), onSurface = Color(0xFFF4F4F4),
    surfaceVariant = Color(0xFF363636), onSurfaceVariant = Color(0xFFCECECE),
    surfaceDim = Color(0xFF151515), surfaceBright = Color(0xFF393939),
    surfaceContainerLowest = Color(0xFF101010), surfaceContainerLow = Color(0xFF191919),
    surfaceContainer = Color(0xFF222222), surfaceContainerHigh = Color(0xFF292929),
    surfaceContainerHighest = Color(0xFF333333), surfaceTint = Color.Transparent,
    secondaryContainer = Color(0xFF393939), onSecondaryContainer = Color.White,
    outline = Color(0xFF939393), outlineVariant = Color(0xFF494949)
)

class MainActivity : ComponentActivity() {
    private val model by viewModels<JournalModel>()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = model.theme == 2 || (model.theme == 0 && isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window,window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            MaterialTheme(colorScheme = if (dark) nightColors
            else lightColorScheme(primary = Color(0xFF17654F), background = Color(0xFFF4F6F1),
                surface = Color.White, surfaceVariant = Color(0xFFE6EFE8),
                onSurfaceVariant = Color(0xFF354D41))) {
                CompositionLocalProvider(LocalDarkTheme provides dark) {
                    if (model.initialized) key(model.generation) {
                        Journal(model)
                        BackupDialogs(model)
                    }
                }
            }
        }
    }
}

val meals = linkedMapOf("breakfast" to "Завтрак","lunch" to "Обед","dinner" to "Ужин","snack" to "Перекусы")
val units = mapOf("g" to "г","ml" to "мл","piece" to "шт.","serving" to "порц.")
val nutrients = listOf("Энергия","Белки","Жиры","Углеводы")
fun LocalDate.title() = format(DateTimeFormatter.ofPattern("d MMMM",Locale.forLanguageTag("ru")))
val gap = Arrangement.spacedBy(12.dp)

@Composable
fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

@Composable
fun Header(text: String) = Text(text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)

@Composable
fun Journal(vm: JournalModel) {
    var today by remember { mutableStateOf(LocalDate.now(vm.zone)) }
    LaunchedEffect(vm) {
        while (true) {
            today = LocalDate.now(vm.zone)
            kotlinx.coroutines.delay(30000)
        }
    }
    var date by rememberSaveable { mutableStateOf(today.toString()) }
    val day = LocalDate.parse(date)
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var month by rememberSaveable { mutableStateOf(false) }
    val start = when {
        tab == 0 -> day
        month -> day.withDayOfMonth(1)
        else -> day.minusDays(day.dayOfWeek.value - 1L)
    }
    val end = when {
        tab == 0 -> day
        month -> start.plusMonths(1).minusDays(1)
        else -> start.plusDays(6)
    }
    val edit = vm.editor
    val recent by remember { vm.dao.recent() }.collectAsState(emptyList())
    val preview = vm.preview
    LaunchedEffect(vm.goToDay) {
        vm.goToDay?.let { date = it; tab = 0; vm.goToDay = null }
    }
    vm.review?.let { UndoDialog(vm,it) }
    BackHandler(edit != null || tab != 0 || preview != null) {
        if (!vm.busy) when {
            edit != null -> vm.editor = null
            preview != null -> vm.preview = null
            vm.draft != null -> vm.draft = null
            else -> tab = 0
        }
    }
    if (vm.error) AlertDialog(onDismissRequest = { vm.error = false },
        confirmButton = { TextButton({ vm.error = false }) { Text("Понятно") } },
        text = { Text("Не удалось сохранить. Проверьте данные и повторите попытку.") })
    Scaffold(snackbarHost = { SnackbarHost(vm.messages) }, bottomBar = {
        if (edit == null && vm.draft == null && preview == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            val icons = listOf(Icons.Default.Home, Icons.Default.DateRange, Icons.Default.Person, Icons.Default.Settings, Icons.AutoMirrored.Filled.List)
            val labels = listOf("Дневник","Сводка","Замеры","Ещё","Рецепты")
            listOf(0,4,1,2,3).forEach { i ->
                NavigationBarItem(tab == i || (tab in 5..6 && i == 3), { tab = i }, icon = { Icon(icons[i],null) },
                    label = { Text(labels[i]) }, colors = NavigationBarItemDefaults.colors(
                        indicatorColor = MaterialTheme.colorScheme.surfaceVariant))
            }
        }
    }) { insets ->
        key(tab, edit, date, vm.draft, preview) {
            Column(Modifier.padding(insets).imePadding().fillMaxSize().verticalScroll(rememberScrollState())
                .padding(16.dp), verticalArrangement = gap) {
                if (preview != null) {
                    CopyPreview(vm,preview,recent)
                    return@Column
                }
                if (edit != null) {
                    FoodEditor(vm,edit,recent,date)
                    return@Column
                }
                if (tab == 4) {
                    Cookbook(vm)
                    return@Column
                }
                if (tab == 5) {
                    Calculator(vm,today)
                    return@Column
                }
                if (tab == 6) {
                    Products(vm)
                    return@Column
                }
                if (tab == 3) {
                    OutlinedButton({ tab = 6 },Modifier.fillMaxWidth()) { Text("Мои продукты") }
                    Header("Цели питания")
                    Button({ tab = 5 },Modifier.fillMaxWidth()) { Text("Калькулятор и история целей") }
                    BackupPanel(vm)
                    Header("Оформление")
                    listOf("Как в системе","Светлая","Тёмная").forEachIndexed { i,name ->
                        Row(Modifier.fillMaxWidth().clickable { vm.choose(i) }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(vm.theme == i,{ vm.choose(i) })
                            Text(name)
                        }
                    }
                    return@Column
                }
                if (tab == 0) Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                    Header("Дневник")
                    TextButton({ tab = 6 }) { Text("Мои продукты") }
                } else Header(if (tab == 1) "Статистика" else "Мои замеры")
                if (tab != 0) Row(horizontalArrangement = gap) {
                    FilterChip(!month,{ month = false },{ Text("Неделя") })
                    FilterChip(month,{ month = true },{ Text("Месяц") })
                }
                fun move(step: Long) {
                    date = when {
                        tab == 0 -> day.plusDays(step)
                        month -> day.plusMonths(step)
                        else -> day.plusWeeks(step)
                    }.toString()
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ move(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft,"Назад") }
                    TextButton({ date = today.toString() }, Modifier.weight(1f)) {
                        Text(if (tab != 0) "${start.title()} – ${end.title()} · ${end.year}"
                            else if (day == today) "Сегодня · ${day.title()}" else "${day.title()} ${day.year}")
                    }
                    IconButton({ move(1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,"Вперёд") }
                }
                if (tab == 2) {
                    key(month) { Measures(vm,start,end,today,day) }
                    return@Column
                }
                val lines by remember(start,end) { vm.dao.lines(start.toString(),end.toString()) }
                    .collectAsState(emptyList())
                if (tab == 0) Day(vm,lines,day) { tab = 5 }
                else Summary(lines,start,end,today) { date = it.toString(); tab = 0 }
            }
        }
    }
}

@Composable
fun Day(vm: JournalModel, lines: List<Line>, day: LocalDate, openGoals: () -> Unit) {
    val total = totals(lines.map { it.metrics() })
    val summaryColor = if (LocalDarkTheme.current) MaterialTheme.colorScheme.surfaceContainerHigh else Color(0xFF124E40)
    Surface(color = summaryColor,contentColor = Color.White, shape = RoundedCornerShape(26.dp)) {
        Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = gap) {
            Text("Съедено за день")
            Text((if (lines.isEmpty()) "0" else total[0].label(0)) + " ккал",
                style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            val goal by remember(day) { vm.goals.active(day.toString()) }.collectAsState(null)
            DayGoal(goal?.kcal,total[0],openGoals)
            if (total.drop(1).any { it.metric.value != null }) Row {
                for (i in 1..3) Column(Modifier.weight(1f)) {
                    Text(nutrients[i],style = MaterialTheme.typography.labelMedium)
                    Text(total[i].label(i) + " г")
                }
            } else if (lines.isEmpty()) Text("Нажмите + рядом с приёмом пищи",style = MaterialTheme.typography.bodyMedium)
        }
    }
    CopyActions(vm,day,lines)
    meals.forEach { (id,name) ->
        val items = lines.filter { it.entry.meal == id }
        Panel {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f),style = MaterialTheme.typography.titleMedium)
                if (items.isNotEmpty()) Text(totals(items.map { it.metrics() })[0].label(0) + " ккал")
                IconButton({ vm.editor = Editor(id) }) { Icon(Icons.Default.Add,"Добавить · $name", tint = MaterialTheme.colorScheme.primary) }
                if (items.isNotEmpty()) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert,"Меню · $name") }
                        DropdownMenu(menu,{ menu = false }) {
                            DropdownMenuItem(text = { Text("Копировать в другой день") },onClick = {
                                menu = false
                                vm.fromDay(day,day.plusDays(1),id)
                            })
                            meals.filterKeys { it != id }.forEach { (target,label) ->
                                DropdownMenuItem(text = { Text("Копировать в «$label»") },onClick = {
                                    menu = false
                                    vm.preview = CopyDraft(day.displayDate(),day,items,target)
                                })
                            }
                        }
                    }
                }
            }
            items.forEach { line ->
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { vm.editor = Editor(id,line) }.padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(line.portion.name)
                        Text(if (line.batch != null) "№ ${line.batch.info.number} · ${line.portion.amount.replace('.',',')} ${units[line.portion.unit]}"
                            else if (line.version == null) if (line.portion.estimate == null) "Без оценки" else "На глаз"
                            else line.portion.amount.replace('.',',') + " " + units[line.portion.unit],
                            style = MaterialTheme.typography.bodySmall)
                    }
                    Text(line.metrics()[0].format(0) + " ккал")
                }
            }
        }
    }
}
