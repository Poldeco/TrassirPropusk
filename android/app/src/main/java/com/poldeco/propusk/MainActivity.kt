package com.poldeco.propusk

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Navy = Color(0xFF0F2A4A)
private val Orange = Color(0xFFF0731A)
private val Green = Color(0xFF1B7F4B)
private val Muted = Color(0xFF5B6675)

private const val CONTACT = "Hacuna_matata_73"
/** Пароль меняет только TRASSIR: там нужны почта и символы с картинки. */
private const val RECOVERY = "https://ru.cloud.trassir.com/user-forgot-password"
private const val VERSION = "версия ${BuildConfig.VERSION_NAME}"

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private var wasStopped = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (BuildConfig.DEBUG) { intent.getStringExtra("server")?.let(vm::demoServer); intent.getStringExtra("demo")?.let { vm.demo(it, intent.getStringExtra("photo")) } }
        if (BuildConfig.DEBUG) intent.getStringExtra("updates")?.let(vm.updater::source)
        setContent {
            MaterialTheme(lightColorScheme(primary = Navy, secondary = Orange, background = Color(0xFFF6F7F9), surface = Color.White)) {
                Box { Root(vm); Splash(vm) }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (wasStopped) vm.resumed()
        wasStopped = false
        vm.updater.auto()
    }

    override fun onStop() { super.onStop(); wasStopped = true; if (!isChangingConfigurations) vm.left() }
}

@Composable
private fun Root(vm: MainViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    // Снимки экрана запрещены только там, где вводят пароль
    val window = (LocalContext.current as ComponentActivity).window
    LaunchedEffect(s.screen == Screen.Login) {
        if (s.screen == Screen.Login && !BuildConfig.DEBUG) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    LaunchedEffect(s.message) { s.message?.let { snack.showSnackbar(it); vm.messageShown() } }
    BackHandler(s.screen is Screen.New || s.screen is Screen.Settings || s.screen is Screen.Card) { vm.back() }
    if (s.askName && s.splash == null) NameDialog(vm)
    val u by vm.updater.state.collectAsStateWithLifecycle()
    if (u.ask && !s.askName && s.splash == null && !s.busy && (s.screen == Screen.List || s.screen == Screen.Login || s.screen == Screen.Settings)) UpdateDialog(u, vm.updater)
    when (val sc = s.screen) {
        Screen.Login -> LoginScreen(s, vm)
        Screen.List -> ListScreen(s, vm, snack)
        Screen.New -> NewScreen(s, vm)
        Screen.Settings -> SettingsScreen(s, vm)
        is Screen.Card -> s.visits.firstOrNull { it.guid == sc.guid }?.let { CardScreen(s, it, vm) } ?: LaunchedEffect(Unit) { vm.back() }
    }
}

/** Заставка при запуске. Вход и загрузка заявок идут под ней, касание закрывает её сразу. */
@Composable
private fun Splash(vm: MainViewModel) {
    val s by vm.state.collectAsStateWithLifecycle()
    var photo by remember { mutableStateOf(s.splash) }
    s.splash?.let { photo = it }
    LaunchedEffect(Unit) { delay(2200); vm.closeSplash() }
    AnimatedVisibility(s.splash != null, enter = EnterTransition.None, exit = fadeOut(tween(350))) {
        val p = photo ?: return@AnimatedVisibility
        BoxWithConstraints(Modifier.fillMaxSize().background(Navy).clickable(remember { MutableInteractionSource() }, null) { vm.closeSplash() }) {
            // Стоя фото сверху, лёжа слева: здания не обрезаются до полосы
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize()) {
                SplashPhoto(p, Modifier.fillMaxHeight().weight(1f), Alignment.CenterEnd)
                SplashTitle(Modifier.fillMaxHeight().weight(1f))
            } else Column(Modifier.fillMaxSize()) {
                SplashPhoto(p, Modifier.fillMaxWidth().weight(1.5f), Alignment.BottomCenter)
                SplashTitle(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun SplashPhoto(p: Photo, modifier: Modifier, edge: Alignment) = Box(modifier) {
    Image(painterResource(p.image), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    val fade = listOf(Color.Transparent, Navy)
    if (edge == Alignment.CenterEnd) Box(Modifier.fillMaxHeight().fillMaxWidth(0.3f).align(edge).background(Brush.horizontalGradient(fade)))
    else Box(Modifier.fillMaxWidth().fillMaxHeight(0.3f).align(edge).background(Brush.verticalGradient(fade)))
}

@Composable
private fun SplashTitle(modifier: Modifier) =
    Column(modifier.navigationBarsPadding().padding(24.dp), Arrangement.spacedBy(10.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text("Заказ пропусков", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Box(Modifier.size(56.dp, 4.dp).background(Orange, RoundedCornerShape(2.dp)))
        Text(VERSION, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium)
    }

/** Общий каркас. Содержимое не шире [width] и стоит по центру, чтобы на планшете поля не растягивались; вырез камеры и панели учтены с боков. */
@Composable
private fun Page(title: String, subtitle: String = "", back: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
                 fab: @Composable () -> Unit = {}, snack: SnackbarHostState? = null, width: Dp = 600.dp, body: @Composable () -> Unit) {
    val insets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Scaffold(containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = insets, floatingActionButton = fab,
        snackbarHost = { snack?.let { SnackbarHost(it) } }, topBar = { Header(title, subtitle, back, actions, insets) }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad), Alignment.TopCenter) { Box(Modifier.widthIn(max = width).fillMaxWidth()) { body() } }
    }
}

/** Высота шапки постоянна, поэтому крупный системный шрифт в ней ограничен, а на узком экране заголовок мельче. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Header(title: String, subtitle: String, back: (() -> Unit)?, actions: @Composable RowScope.() -> Unit, insets: WindowInsets) {
    val d = LocalDensity.current
    val screen = LocalConfiguration.current.screenWidthDp
    val scale = d.fontScale.coerceAtMost(if (screen < 360) 1f else 1.2f)
    val narrow = screen / scale < 380
    CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
        TopAppBar(title = {
            Column {
                Text(title, style = if (narrow) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }, navigationIcon = { back?.let { IconButton(it) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") } } }, actions = actions,
            windowInsets = insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Navy, titleContentColor = Color.White, navigationIconContentColor = Color.White, actionIconContentColor = Color.White))
    }
}

/** Системное поле ввода: в полях Compose Яндекс Клавиатура при сворачивании откатывает набранный текст. */
@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit, type: Int, enabled: Boolean = true, lines: Int = 1, max: Int = 100, hint: String = "") = Column {
    Text(label, style = MaterialTheme.typography.labelLarge, color = Muted)
    Spacer(Modifier.height(4.dp))
    Surface(shape = RoundedCornerShape(10.dp), border = BorderStroke(1.dp, Color(0xFFB9C1CC)), color = Color.White) {
        val change by rememberUpdatedState(onChange)
        AndroidView({ c ->
            EditText(c).apply {
                background = null
                textSize = 18f
                setTextColor(Navy.toArgb())
                setHintTextColor(0xFF9AA3AF.toInt())
                this.hint = hint
                inputType = type
                contentDescription = label
                filters = arrayOf(InputFilter.LengthFilter(max))
                if (lines > 1) { minLines = lines; gravity = android.view.Gravity.TOP }
                // Лёжа клавиатура не должна закрывать весь экран своим полем
                imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or if (lines > 1) 0 else EditorInfo.IME_ACTION_NEXT
                val p = (12 * resources.displayMetrics.density).toInt()
                setPadding(p, p, p, p)
                setText(value)
                doAfterTextChanged { change(it.toString()) }
            }
        }, Modifier.fillMaxWidth(), update = {
            it.isEnabled = enabled
            if (it.text.toString() != value) { it.setText(value); it.setSelection(it.text.length) }
        })
    }
}

@Composable
private fun ErrorText(e: String?) { e?.let { Text(it, color = MaterialTheme.colorScheme.error) } }

@Composable
private fun BigButton(text: String, busy: Boolean, onClick: () -> Unit) =
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 54.dp), enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = Navy)) {
        if (busy) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) else Text(text, style = MaterialTheme.typography.titleMedium)
    }

@Composable
private fun LoginScreen(s: UiState, vm: MainViewModel) = Page("Заказ пропусков", VERSION) {
    val saved = remember { vm.saved() }
    var login by remember { mutableStateOf(saved?.first ?: s.login) }
    var password by remember { mutableStateOf(saved?.second.orEmpty()) }
    var known by remember { mutableStateOf(saved != null) }
    var noBrowser by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Text("Введите логин и пароль, с которыми вы входите в TRASSIR.")
        Field("Логин", login, { login = it }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, !s.busy)
        Field("Пароль", password, { password = it }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, !s.busy)
        ErrorText(s.error)
        BigButton("Войти", s.busy) { vm.signIn(login, password) }
        TextButton({ noBrowser = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RECOVERY))) }.isFailure }, Modifier.align(Alignment.CenterHorizontally), enabled = !s.busy) { Text("Забыли пароль?") }
        if (noBrowser) Text("Откройте на любом устройстве: $RECOVERY")
        Text("Логин и пароль запоминаются только на этом телефоне в зашифрованном виде.", style = MaterialTheme.typography.bodySmall, color = Muted)
        if (known) TextButton({ vm.forget(); login = ""; password = ""; known = false }, enabled = !s.busy) { Text("Забыть логин и пароль") }
    }
}

@Composable
private fun ListScreen(s: UiState, vm: MainViewModel, snack: SnackbarHostState) {
    var query by remember { mutableStateOf("") }
    var leaving by remember { mutableStateOf(false) }
    Page("Заявки на пропуск", listOf(s.server, VERSION).filter { it.isNotEmpty() }.joinToString(" · "), actions = {
        IconButton({ vm.refresh() }, enabled = !s.busy) { Icon(Icons.Default.Refresh, "Обновить") }
        IconButton({ vm.openSettings() }, enabled = !s.busy) { Icon(Icons.Default.Settings, "Настройки") }
        IconButton({ leaving = true }, enabled = !s.busy) { Icon(Icons.AutoMirrored.Filled.Logout, "Выйти") }
    }, fab = {
        if (s.templates.isNotEmpty() && !s.busy) ExtendedFloatingActionButton({ vm.startNew() }, containerColor = Orange, contentColor = Color.White) {
            Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Заказать пропуск")
        }
    }, snack = snack, width = 1000.dp) {
        Column {
            if (s.busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = Orange)
            Column(Modifier.padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(12.dp))
                ErrorText(s.error)
                if (s.visits.isNotEmpty()) Field("Поиск", query, { query = it }, InputType.TYPE_CLASS_TEXT, hint = "Имя или номер машины")
            }
            val shown = s.visits.search(query)
            if (s.loaded && shown.isEmpty()) Text(if (s.templates.isEmpty()) "Вам не назначен ни один вид пропуска. Обратитесь к администратору СКУД." else if (query.isBlank()) "Заявок пока нет" else "Ничего не найдено", Modifier.padding(24.dp), color = Muted)
            // На телефоне один столбец, на планшете и в развороте два и больше
            LazyVerticalGrid(GridCells.Adaptive(300.dp), contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(shown, { it.guid }) { v ->
                    Card({ vm.open(v.guid) }, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White), elevation = CardDefaults.cardElevation(1.dp)) {
                        Column(Modifier.padding(14.dp), Arrangement.spacedBy(4.dp)) {
                            Row { Text(v.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold); Text(date(v.createdMs), style = MaterialTheme.typography.bodySmall, color = Muted) }
                            if (v.plates.isNotEmpty()) Text(v.plates.joinToString(", "))
                            Text(v.status.title, color = color(v.status), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
    if (leaving) Confirm("Выйти из учётной записи?", "Логин и пароль останутся в полях входа, вводить их заново не придётся. Стереть их можно на экране входа.", "Выйти", { leaving = false }) { vm.signOut() }
}

@Composable
private fun UpdateDialog(u: Update, up: Updater) {
    val work = u.stage == Stage.Loading || u.stage == Stage.Installing
    AlertDialog({ if (!work) up.postpone() }, title = { Text("Вышла новая версия") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Text("Версия ${u.version}. Логин, пароль и имя сохранятся. На время установки программа закроется, потом откройте её с иконки.")
            when (u.stage) {
                Stage.Loading -> { Text("Скачивание: ${u.percent} %"); LinearProgressIndicator({ u.percent / 100f }, Modifier.fillMaxWidth(), color = Orange) }
                Stage.Installing -> { Text("Установка…"); LinearProgressIndicator(Modifier.fillMaxWidth(), color = Orange) }
                Stage.Failed -> ErrorText(u.error)
                else -> Text("Если телефон спросит, разрешите этой программе устанавливать приложения.", style = MaterialTheme.typography.bodySmall, color = Muted)
            }
        }
    }, confirmButton = { TextButton({ up.accept() }, enabled = !work) { Text(if (u.stage == Stage.Failed) "Повторить" else "Обновить") } },
        dismissButton = { TextButton({ up.postpone() }, enabled = !work) { Text("Позже") } })
}

/** Окно, а не отдельный экран: начатая заявка остаётся на месте. */
@Composable
private fun PlateHelp(close: () -> Unit) = AlertDialog(close, title = { Text("Номер машины") }, text = {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        PLATE_HELP.forEach { (sign, text) -> Column { Text(sign, color = Navy, fontWeight = FontWeight.SemiBold); Text(text) } }
        Text(PLATE_WARNING, color = Color(0xFFB45309))
    }
}, confirmButton = { TextButton(close) { Text("Понятно") } })

@Composable
private fun NameDialog(vm: MainViewModel) {
    var name by remember { mutableStateOf("") }
    AlertDialog({ vm.closeName() }, title = { Text("Введите имя") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
            Field("Имя для заявок", name, { name = it }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, hint = "Например, Иван")
            Text("Имя нужно в каждой заявке на пропуск. Введите его один раз, дальше оно будет подставляться само. Изменить имя можно в настройках.")
        }
    }, confirmButton = { TextButton({ vm.saveName(name) }, enabled = name.isNotBlank()) { Text("Сохранить") } },
        dismissButton = { TextButton({ vm.closeName() }) { Text("Позже") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewScreen(s: UiState, vm: MainViewModel) = Page("Новый пропуск", back = { vm.back() }) {
    val d = s.draft
    val t = s.templates.firstOrNull { it.id == d.templateId }
    var open by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    if (help) PlateHelp { help = false }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Column {
            Text("Вид пропуска", style = MaterialTheme.typography.labelLarge, color = Muted)
            Spacer(Modifier.height(4.dp))
            Box {
                OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !s.busy, shape = RoundedCornerShape(10.dp)) {
                    Text(t?.name ?: "Выберите", Modifier.weight(1f)); Text("▾")
                }
                DropdownMenu(open, { open = false }) { s.templates.forEach { x -> DropdownMenuItem({ Text(x.name) }, { open = false; vm.edit(d.copy(templateId = x.id)) }) } }
            }
        }
        Field("Имя посетителя", d.name, { vm.edit(vm.state.value.draft.copy(name = it)) }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS, !s.busy)
        if (t?.plate == true) Field(if (t.plateRequired) "Номер машины" else "Номер машины (если есть)", d.plate, { vm.edit(vm.state.value.draft.copy(plate = it)) },
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS, !s.busy, max = 20, hint = "А123ВС77")
        if (t?.plate == true) TextButton({ help = true }) { Text("Какие знаки можно вводить?") }
        Field("Примечание (необязательно)", d.comment, { vm.edit(vm.state.value.draft.copy(comment = it)) },
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, !s.busy, lines = 2, max = 300)
        ErrorText(s.error)
        BigButton("Отправить заявку", s.busy) { vm.send() }
    }
}

@Composable
private fun SettingsScreen(s: UiState, vm: MainViewModel) = Page("Настройки", VERSION, back = { vm.back() }) {
    var name by remember { mutableStateOf(s.name) }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp)) {
        Field("Имя для заявок", name, { name = it }, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        Text("Подставляется в каждую новую заявку. В самой заявке его можно изменить.", style = MaterialTheme.typography.bodySmall, color = Muted)
        BigButton("Сохранить", false) { vm.saveSettings(name) }
        val context = LocalContext.current
        HorizontalDivider()
        val u by vm.updater.state.collectAsStateWithLifecycle()
        Text("Обновление", style = MaterialTheme.typography.titleMedium)
        Text(when (u.stage) {
            Stage.Checking -> "Проверяю…"
            Stage.Latest -> "У вас последняя версия"
            Stage.Failed -> u.error
            Stage.Loading -> "Скачивается версия ${u.version}: ${u.percent} %"
            Stage.Available, Stage.Ready, Stage.Installing -> "Есть новая версия ${u.version}"
            Stage.None -> "Программа сама проверяет новые версии"
        }, style = MaterialTheme.typography.bodySmall, color = Muted)
        OutlinedButton({ vm.updater.check(manual = true) }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = u.stage != Stage.Checking && u.stage != Stage.Loading && u.stage != Stage.Installing) { Text("Проверить обновление", textAlign = TextAlign.Center) }
        HorizontalDivider()
        Text("Вопросы и помощь", style = MaterialTheme.typography.titleMedium)
        var help by remember { mutableStateOf(false) }
        if (help) PlateHelp { help = false }
        OutlinedButton({ help = true }, Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("Как вводить номер машины", textAlign = TextAlign.Center) }
        OutlinedButton({
            // Нет ни Telegram, ни браузера: контакт всё равно виден на кнопке
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/$CONTACT"))) }
        }, Modifier.fillMaxWidth().heightIn(min = 50.dp)) { Text("Telegram: @$CONTACT", textAlign = TextAlign.Center) }
    }
}

@Composable
private fun CardScreen(s: UiState, v: Visit, vm: MainViewModel) = Page("Заявка", back = { vm.back() }) {
    var asking by remember { mutableStateOf(false) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
        Text(v.name, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(v.status.title, color = color(v.status), style = MaterialTheme.typography.titleMedium)
        Line("Номер машины", v.plates.joinToString(", "))
        Line("Вид пропуска", s.templates.firstOrNull { it.id == v.templateId }?.name.orEmpty())
        Line("Примечание", v.comment)
        Line("Кто заказал", v.author)
        Line("Создана", date(v.createdMs))
        ErrorText(s.error)
        OutlinedButton({ asking = true }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !s.busy,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(if (s.busy) "Подождите…" else "Удалить заявку") }
    }
    if (asking) Confirm("Удалить заявку?", "Посетитель «${v.name}» не сможет пройти по этому пропуску.", "Удалить", { asking = false }) { vm.remove(v) }
}

@Composable
private fun Line(label: String, value: String) {
    if (value.isNotBlank()) Column { Text(label, style = MaterialTheme.typography.labelLarge, color = Muted); Text(value) }
}

@Composable
private fun Confirm(title: String, text: String, action: String, close: () -> Unit, run: () -> Unit) =
    AlertDialog(close, title = { Text(title) }, text = { Text(text) }, confirmButton = { TextButton({ close(); run() }) { Text(action) } }, dismissButton = { TextButton(close) { Text("Отмена") } })

private fun color(s: Status) = when (s) {
    Status.ISSUED -> Green
    Status.CREATED, Status.APPROVED -> Color(0xFFB45309)
    Status.REJECTED, Status.ERROR -> Color(0xFFB3261E)
    else -> Muted
}

private fun date(ms: Long): String = if (ms <= 0) "" else SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru")).format(Date(ms))
