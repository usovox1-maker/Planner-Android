package ru.planner.standalone

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

internal class AppSecurity(context: Context) {
    val preferences: SharedPreferences = context.getSharedPreferences("app_security", Context.MODE_PRIVATE)
    private val application = context.applicationContext
    private val alias = "planner_app_pin_v1"
    val configured get() = preferences.contains("verifier")
    val biometricEnabled get() = preferences.getBoolean("biometric_enabled", false)

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(!configured)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY).setDigests(KeyProperties.DIGEST_SHA256).build())
        }.generateKey()
    }

    private fun verifier(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, 600000, 256)
        val derived = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
        return try { Mac.getInstance("HmacSHA256").apply { init(key()) }.doFinal(derived) } finally { derived.fill(0) }
    }

    private fun encode(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)
    private fun decode(value: String) = Base64.decode(value, Base64.NO_WRAP)

    @Synchronized fun setup(pin: String) {
        require(!configured && pin.length in 6..12 && pin.all { it in '0'..'9' })
        val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
        check(preferences.edit().putString("salt", encode(salt)).putString("verifier", encode(verifier(pin, salt))).commit())
        ReminderWorker.refresh(application)
    }

    fun remainingSeconds(): Long = ((preferences.getLong("until", 0L) - System.currentTimeMillis()).coerceAtLeast(0L) + 999) / 1000

    @Synchronized fun verify(pin: String): Boolean {
        if (!configured || remainingSeconds() > 0) return false
        val valid = MessageDigest.isEqual(
            decode(requireNotNull(preferences.getString("verifier", null))),
            verifier(pin, decode(requireNotNull(preferences.getString("salt", null))))
        )
        val attempts = if (valid) 0 else preferences.getInt("attempts", 0) + 1
        val wait = if (attempts >= 5) 30L * (1L shl (attempts - 5).coerceIn(0, 7)) else 0L
        check(preferences.edit().putInt("attempts", attempts).putLong("until", if (wait == 0L) 0L else System.currentTimeMillis() + wait * 1000).commit())
        return valid
    }

    @Synchronized fun changePin(old: String, replacement: String): Boolean {
        require(replacement.length in 6..12 && replacement.all { it in '0'..'9' })
        if (!verify(old)) return false
        val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
        check(preferences.edit().putString("salt", encode(salt)).putString("verifier", encode(verifier(replacement, salt))).putInt("attempts", 0).putLong("until", 0).commit())
        return true
    }

    fun setBiometricEnabled(enabled: Boolean) {
        check(!enabled || configured)
        preferences.edit().putBoolean("biometric_enabled", enabled).apply()
    }
}

@Composable
fun PlannerEntry(
    tasks: TaskDao,
    shopping: ShoppingDao,
    notes: NoteDao,
    recipes: RecipeDao,
    movies: MovieDao,
    birthdays: BirthdayDao,
    sharedUrl: String,
    consumeShare: () -> Unit,
    widgetRequest: String = "",
    consumeWidget: () -> Unit = {}
) {
    val context = LocalContext.current
    val security = remember { AppSecurity(context.applicationContext) }
    var configured by remember { mutableStateOf(security.configured) }
    var locked by rememberSaveable { mutableStateOf(security.configured) }
    val activity = LocalActivity.current
    val owner = LocalLifecycleOwner.current

    DisposableEffect(security.preferences) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "verifier") configured = security.configured
        }
        security.preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { security.preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    DisposableEffect(owner, activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && activity?.isChangingConfigurations != true && security.configured) locked = true
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val plannerState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    if (configured && locked) {
        AppLockScreen(security) { locked = false }
    } else plannerState.SaveableStateProvider("unlocked-planner") {
        Planner(tasks, shopping, notes, recipes, movies, birthdays, sharedUrl, consumeShare, widgetRequest, consumeWidget)
    }
}

@Composable
private fun AppLockScreen(security: AppSecurity, onUnlocked: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? FragmentActivity
    DisposableEffect(activity) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    val scope = rememberCoroutineScope()
    var pin by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var remaining by remember { mutableLongStateOf(security.remainingSeconds()) }
    LaunchedEffect(remaining) { if (remaining > 0) { delay(1000); remaining = security.remainingSeconds() } }
    val biometricAvailable = BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    val prompt = remember(activity) {
        activity?.let { host ->
            BiometricPrompt(host, ContextCompat.getMainExecutor(context), object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onUnlocked() }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON && errorCode != BiometricPrompt.ERROR_USER_CANCELED) error = errString.toString()
                }
            })
        }
    }
    val promptInfo = remember {
        BiometricPrompt.PromptInfo.Builder()
            .setTitle("Разблокировать Planner")
            .setSubtitle("Подтвердите личность")
            .setNegativeButtonText("Ввести PIN")
            .build()
    }
    LaunchedEffect(prompt, security.biometricEnabled, biometricAvailable) {
        if (security.biometricEnabled && biometricAvailable) prompt?.authenticate(promptInfo)
    }
    val dark = context.getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("theme", "light") == "dark"
    val colors = if (dark) darkColorScheme(primary = Color(0xFF5DBDB0), background = Color(0xFF111514), surface = Color(0xFF1A201F), onSurface = Color(0xFFECEBE6)) else lightColorScheme(primary = Color(0xFF0B4F4A), background = Color(0xFFF6F4EE), surface = Color.White, onSurface = Color(0xFF111111))
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Text("Planner заблокирован", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(12.dp))
        Text("Для продолжения подтвердите личность.")
        if (security.biometricEnabled && biometricAvailable) {
            Spacer(Modifier.height(16.dp))
            PlannerButton(enabled = !busy, onClick = { prompt?.authenticate(promptInfo) }) { Text("Отпечаток пальца") }
        }
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it.filter(Char::isDigit).take(12); error = "" },
            label = { Text("PIN-код") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        )
        if (remaining > 0) Text("Повторите попытку через ${remaining} с.", color = MaterialTheme.colorScheme.error)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(12.dp))
        PlannerButton(enabled = !busy && pin.length in 6..12 && remaining == 0L, onClick = {
            val candidate = pin
            pin = ""; busy = true
            scope.launch {
                val valid = withContext(Dispatchers.IO) { security.verify(candidate) }
                busy = false
                remaining = security.remainingSeconds()
                if (valid) onUnlocked() else error = "Неверный PIN-код"
            }
        }) { Text(if (busy) "Проверка…" else "Разблокировать") }
            }
        }
    }
}

@Composable
fun AppSecuritySettings(back: () -> Unit) {
    val context = LocalContext.current
    val security = remember { AppSecurity(context.applicationContext) }
    var configured by remember { mutableStateOf(security.configured) }
    var biometric by remember { mutableStateOf(security.biometricEnabled) }
    val available = BiometricManager.from(context).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    var oldPin by rememberSaveable { mutableStateOf("") }
    var newPin by rememberSaveable { mutableStateOf("") }
    var confirmation by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf("") }
    var saved by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = back) { Text("Назад") }
        Text("Защита приложения", style = MaterialTheme.typography.headlineMedium)
        Text(if (configured) "PIN-код установлен. При каждом возвращении в приложение после сворачивания потребуется разблокировка." else "Установите PIN-код, чтобы включить блокировку приложения.")
        if (configured) {
            OutlinedTextField(oldPin, { oldPin = it.filter(Char::isDigit).take(12) }, label = { Text("Текущий PIN") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        }
        OutlinedTextField(newPin, { newPin = it.filter(Char::isDigit).take(12); saved = false }, label = { Text(if (configured) "Новый PIN (6–12 цифр)" else "PIN (6–12 цифр)") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        OutlinedTextField(confirmation, { confirmation = it.filter(Char::isDigit).take(12); saved = false }, label = { Text("Повторите PIN") }, visualTransformation = PasswordVisualTransformation(), keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.NumberPassword), modifier = Modifier.fillMaxWidth())
        PlannerButton(enabled = newPin.length in 6..12 && newPin == confirmation && (!configured || oldPin.length in 6..12), onClick = {
            try {
                if (configured) {
                    if (!security.changePin(oldPin, newPin)) error = "Неверный текущий PIN"
                    else { error = ""; saved = true }
                } else {
                    security.setup(newPin); configured = true; saved = true; error = ""
                    if (available) { security.setBiometricEnabled(true); biometric = true }
                }
                oldPin = ""; newPin = ""; confirmation = ""
            } catch (e: Exception) { error = "Не удалось сохранить PIN" }
        }) { Text(if (configured) "Изменить PIN" else "Установить PIN") }
        if (configured) {
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Отпечаток пальца", style = MaterialTheme.typography.titleMedium)
                    Text(if (available) "Разблокировка биометрией устройства" else "На устройстве нет доступной биометрии", style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = biometric, onCheckedChange = {
                    if (!it || available) { security.setBiometricEnabled(it); biometric = it }
                }, enabled = available)
            }
        }
        if (saved) Text("Настройки защиты сохранены", color = MaterialTheme.colorScheme.primary)
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
    }
}
