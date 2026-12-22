package ru.planner.standalone
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.view.WindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CycleMenu(birthdays: BirthdayDao, movies: MovieDao, wide: Boolean, settings: AppearanceSettings, navigate: (Int) -> Unit, request: String = "", consumeAdd: () -> Unit = {}, onEditorState:(Boolean)->Unit={}) {
    var planSettingsOpen by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf(false) }
    var birthdayOpen by remember { mutableStateOf(false) }
    var moviesOpen by remember { mutableStateOf(false) }
    var settingsOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var trashOpen by remember { mutableStateOf(false) }
    var backupOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var privateTrashOpen by remember { mutableStateOf(false) }
    var appSecurityOpen by remember { mutableStateOf(false) }
    var notificationSettingsOpen by remember { mutableStateOf(false) }
    LaunchedEffect(request) {
        if (request in listOf("birthday","show-birthdays","movie","show-movies") || request.startsWith("open:b:") || request.startsWith("open:m:")) {
            planSettingsOpen=false; settingsOpen=false; opened=false; trashOpen=false; backupOpen=false; privateTrashOpen=false; appSecurityOpen=false; notificationSettingsOpen=false
            moviesOpen = request in listOf("movie","show-movies") || request.startsWith("open:m:")
            birthdayOpen = !moviesOpen
            if(request in listOf("show-birthdays","show-movies")) consumeAdd()
        }
    }
    ReportEditorState(planSettingsOpen || opened || birthdayOpen || moviesOpen || settingsOpen || trashOpen || backupOpen || privateTrashOpen || appSecurityOpen || notificationSettingsOpen,onEditorState)
    BackHandler(enabled = planSettingsOpen || opened || birthdayOpen || moviesOpen || settingsOpen || trashOpen || backupOpen || privateTrashOpen || appSecurityOpen || notificationSettingsOpen) { when { notificationSettingsOpen -> notificationSettingsOpen=false; appSecurityOpen -> appSecurityOpen=false; planSettingsOpen -> planSettingsOpen=false; privateTrashOpen -> privateTrashOpen=false; backupOpen -> backupOpen=false; trashOpen -> trashOpen=false; settingsOpen -> settingsOpen=false; birthdayOpen -> birthdayOpen=false; moviesOpen -> moviesOpen=false; else -> opened=false } }
    if (planSettingsOpen) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { TextButton(onClick={planSettingsOpen=false}){Text("Назад")}; Text("Настройки плана",style=MaterialTheme.typography.titleLarge); PlanPreferences() }
    else if (backupOpen) BackupScreen { backupOpen = false }
    else if (privateTrashOpen) CycleGate({ privateTrashOpen = false }, true)
    else if (appSecurityOpen) AppSecuritySettings { appSecurityOpen = false }
    else if (notificationSettingsOpen) NotificationSettings { notificationSettingsOpen = false }
    else if (trashOpen) TrashScreen(PlannerDb.get(LocalContext.current).trash(), { trashOpen = false }, { privateTrashOpen = true })
    else if (settingsOpen) AppearanceScreen(settings) { settingsOpen = false }
    else if (birthdayOpen) BirthdayScreen(birthdays, { birthdayOpen = false }, request, consumeAdd)
    else if (moviesOpen) Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { moviesOpen = false }) { Text("Назад") }
        Box(Modifier.weight(1f)) { Movies(movies, wide, request, consumeAdd) }
    }
    else if (opened) CycleGate({ opened = false })
    else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top=8.dp,bottom=84.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
        Text("Ещё", style = MaterialTheme.typography.titleLarge)
        PlannerCard {
        OutlinedButton(onClick = { moviesOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Фильмы") }
        OutlinedButton(onClick = { birthdayOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Дни рождения") }
        OutlinedButton(onClick = { opened = true }, modifier = Modifier.fillMaxWidth()) { Text("Цикл · защищённый раздел") }
        }
        PlannerCard { Text("Настройки и данные",style=MaterialTheme.typography.titleMedium)
        OutlinedButton(onClick = { backupOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Резервная копия") }
        OutlinedButton(onClick = { trashOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Корзина") }
        OutlinedButton(onClick = { planSettingsOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Настройки плана") }
        OutlinedButton(onClick = { settingsOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Настройки оформления") }
        OutlinedButton(onClick = { appSecurityOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Защита приложения") }
        OutlinedButton(onClick = { notificationSettingsOpen = true }, modifier = Modifier.fillMaxWidth()) { Text("Уведомления") }
        settings.order.filter { it in settings.hidden }.forEach { index ->
            OutlinedButton(onClick = { navigate(index) }, modifier = Modifier.fillMaxWidth()) { Text(AppearanceSettings.names[index]) }
        }
        }
        PlannerCard { Text("Приложение",style=MaterialTheme.typography.titleMedium); UpdateCheck() }
    }
}
@Composable
private fun CycleGate(back: () -> Unit, trashInitiallyOpen: Boolean = false) {
    val context = LocalContext.current
    val security = remember { CycleSecurity(context.applicationContext) }
    val owner = LocalLifecycleOwner.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var configured by remember { mutableStateOf(security.configured) }
    var unlocked by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val preferences = remember { context.getSharedPreferences("cycle_security", android.content.Context.MODE_PRIVATE) }
    var biometricEnabled by remember { mutableStateOf(preferences.getBoolean("biometric_enabled", false)) }
    var pinVerified by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<BiometricPrompt?>(null) }
    val available = BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    var generation by remember { mutableIntStateOf(0) }
    var securityDialog by remember { mutableStateOf("") }
    var oldPin by remember { mutableStateOf("") }
    var newPin by remember { mutableStateOf("") }
    var repeatPin by remember { mutableStateOf("") }
    var dialogError by remember { mutableStateOf("") }
    fun openSecurityDialog(action:String){oldPin="";newPin="";repeatPin="";dialogError="";securityDialog=action}
    if(securityDialog.isNotEmpty() && unlocked) AlertDialog(onDismissRequest={if(!busy)securityDialog=""},title={Text(if(securityDialog=="reset")"Сбросить код и данные цикла?" else "Сменить код")},text={
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            if(securityDialog=="reset")Text("Все записи и настройки защищённого раздела будут удалены безвозвратно. Другие разделы не изменятся.")
            OutlinedTextField(oldPin,{oldPin=it.filter{c->c in '0'..'9'}.take(12)},label={Text("Текущий PIN")},enabled=!busy,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword))
            if(securityDialog=="change"){
                OutlinedTextField(newPin,{newPin=it.filter{c->c in '0'..'9'}.take(12)},label={Text("Новый PIN")},enabled=!busy,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword))
                OutlinedTextField(repeatPin,{repeatPin=it.filter{c->c in '0'..'9'}.take(12)},label={Text("Повторите новый PIN")},enabled=!busy,visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword))
            }
            if(dialogError.isNotBlank())Text(dialogError,color=MaterialTheme.colorScheme.error)
        }
    },confirmButton={TextButton(enabled=!busy&&oldPin.length>=6&&(securityDialog=="reset"||(newPin.length>=6&&newPin==repeatPin)),onClick={
        val action=securityDialog;val old=oldPin;val replacement=newPin;busy=true;oldPin="";newPin="";repeatPin=""
        scope.launch {
            try {
                val result=withContext(Dispatchers.IO){if(action=="reset")security.resetPinAndData(old){CycleVault(context).clearAll()} else security.changePin(old,replacement)}
                if(result){securityDialog="";if(action=="reset"){configured=false;unlocked=false;pinVerified=false;biometricEnabled=false}}
                else dialogError="Неверный код или временная блокировка"
            } catch(e:Exception){dialogError="Не удалось выполнить операцию"}finally{busy=false}
        }
    }){Text(if(securityDialog=="reset")"Удалить данные" else "Сохранить",color=if(securityDialog=="reset")MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)}},dismissButton={TextButton(enabled=!busy,onClick={securityDialog=""}){Text("Отмена")}})
    DisposableEffect(owner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { generation++; unlocked = false; pinVerified = false; pin = ""; confirmation = ""; securityDialog=""; oldPin=""; newPin=""; repeatPin=""; prompt?.cancelAuthentication() }
        }
        owner.lifecycle.addObserver(observer)
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            generation++
            prompt?.cancelAuthentication()
            owner.lifecycle.removeObserver(observer)
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
    fun authenticate(enabling: Boolean) {
        val host = activity as? FragmentActivity ?: return
        val attempt = generation
        busy = true
        error = ""
        val next = BiometricPrompt(host, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                busy = false
                if (attempt != generation || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
                if (enabling && pinVerified && unlocked) {
                    preferences.edit().putBoolean("biometric_enabled", true).apply()
                    biometricEnabled = true
                } else if (!enabling && biometricEnabled && configured) {
                    unlocked = true
                    pinVerified = false
                }
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                busy = false
                error = "Биометрический вход отменён или недоступен"
            }
        })
        prompt = next
        next.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle("Защищённый раздел «Цикл»")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG).setNegativeButtonText("Отмена").build())
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(onClick = back) { Text("Назад") }
        Text("Цикл", style = MaterialTheme.typography.headlineLarge)
        if (unlocked) {
            CycleRecords(Modifier.weight(1f),trashInitiallyOpen,{unlocked=false;pinVerified=false;back()},{openSecurityDialog("change")},{openSecurityDialog("reset")})
            if (pinVerified) Row {
                Text("Биометрический вход", Modifier.weight(1f))
                Switch(checked = biometricEnabled, enabled = !busy && (available || biometricEnabled), onCheckedChange = {
                    if (it) authenticate(true) else {
                        preferences.edit().putBoolean("biometric_enabled", false).apply()
                        biometricEnabled = false
                    }
                })
            }

        } else {
            Text(if (configured) "Введи PIN-код" else "Создай PIN-код из 6–12 цифр")
            OutlinedTextField(pin, { pin = it.filter { c -> c in '0'..'9' }.take(12) }, enabled = !busy, label = { Text("PIN-код") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            if (!configured) OutlinedTextField(confirmation, { confirmation = it.filter { c -> c in '0'..'9' }.take(12) }, enabled = !busy, label = { Text("Повтори PIN-код") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            PlannerButton(enabled = !busy && pin.length >= 6 && (configured || pin == confirmation), onClick = {
                val candidate = pin
                val attemptGeneration = generation
                busy = true; pin = ""; confirmation = ""; error = ""
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) { if (!configured) { security.setup(candidate); true } else security.verify(candidate) }
                        configured = security.configured
                        unlocked = result && generation == attemptGeneration && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                        pinVerified = unlocked
                        if (!result) error = if (security.remainingSeconds() > 0) "Повтори через " + security.remainingSeconds() + " сек." else "Неверный PIN-код"
                    } catch (e: Exception) { error = "Не удалось выполнить проверку PIN-кода" }
                    finally { busy = false }
                }
            }) { Text(if (configured) "Войти" else "Создать PIN-код") }
            if (configured && biometricEnabled && available) OutlinedButton(enabled = !busy, onClick = { authenticate(false) }) { Text("Войти по биометрии") }
            if (busy) LinearProgressIndicator()
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }
}
