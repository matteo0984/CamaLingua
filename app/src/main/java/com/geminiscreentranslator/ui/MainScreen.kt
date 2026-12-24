package com.geminiscreentranslator.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geminiscreentranslator.data.Engine
import com.geminiscreentranslator.data.SettingsStore
import com.geminiscreentranslator.data.TargetLanguage
import com.geminiscreentranslator.gemini.GeminiClient
import com.geminiscreentranslator.gemini.GeminiException
import com.geminiscreentranslator.gemini.GeminiModels
import com.geminiscreentranslator.instant.InstantTranslator
import com.geminiscreentranslator.instant.PackState
import com.geminiscreentranslator.service.ScreenTranslateService
import com.geminiscreentranslator.service.ShortcutAccessibilityService
import com.geminiscreentranslator.service.ShortcutMode
import kotlinx.coroutines.launch

private enum class Guide { OVERLAY, ACCESSIBILITY }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val context = LocalContext.current
    val settings by SettingsStore.settings.collectAsStateWithLifecycle()
    var canOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var accessibilityOn by remember { mutableStateOf(ShortcutAccessibilityService.isEnabled(context)) }
    var guide by rememberSaveable { mutableStateOf<Guide?>(null) }

    fun applyFloating() {
        val service = ScreenTranslateService.instance
        if (service != null) {
            service.syncFloatingButton()
        } else if (SettingsStore.current.floatingEnabled && Settings.canDrawOverlays(context) &&
            !ScreenTranslateService.start(context)
        ) {
            toast(context, "Impossibile avviare il pulsante flottante. Riprova.")
        }
    }

    val notificationRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) toast(context, "Senza notifiche l'app funziona, ma non vedrai l'avviso di servizio attivo.")
    }

    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationRequest.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    // Al ritorno dalle impostazioni di sistema i permessi possono essere cambiati.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canOverlay = Settings.canDrawOverlays(context)
        accessibilityOn = ShortcutAccessibilityService.isEnabled(context)
        applyFloating()
        InstantTranslator.prepare()
    }

    guide?.let { current ->
        GuideDialog(
            guide = current,
            onDismiss = { guide = null },
            onOpen = {
                guide = null
                when (current) {
                    Guide.OVERLAY -> openSettings(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, forPackage = true)
                    Guide.ACCESSIBILITY -> openSettings(context, Settings.ACTION_ACCESSIBILITY_SETTINGS)
                }
            },
            onAppInfo = {
                guide = null
                openSettings(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, forPackage = true)
            },
        )
    }

    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("CamaLingua") },
                actions = {
                    Text(
                        "Versione $version",
                        Modifier.padding(end = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            EngineSection(settings.engine, settings.followScroll, settings.target)
            if (settings.engine == Engine.GEMINI) GeminiSection(settings.apiKey, settings.model)

            Section("Attivazione") {
                SwitchRow(
                    title = "Pulsante flottante",
                    subtitle = when {
                        !settings.floatingEnabled -> "Un cerchio trascinabile sopra le altre app"
                        canOverlay -> "Attivo: toccalo per tradurre lo schermo"
                        else -> "Manca il permesso di sovrapposizione"
                    },
                    warning = settings.floatingEnabled && !canOverlay,
                    checked = settings.floatingEnabled,
                ) { enabled ->
                    SettingsStore.setFloatingEnabled(enabled)
                    applyFloating()
                    if (enabled) {
                        if (canOverlay) askNotifications() else guide = Guide.OVERLAY
                    }
                }
                SwitchRow(
                    title = "Scorciatoia tasti",
                    subtitle = when {
                        !settings.shortcutEnabled -> "Avvia la traduzione con i tasti volume"
                        !canOverlay -> "Manca il permesso di sovrapposizione"
                        !accessibilityOn -> "Manca il servizio di accessibilità"
                        else -> "Attiva"
                    },
                    warning = settings.shortcutEnabled && !(canOverlay && accessibilityOn),
                    checked = settings.shortcutEnabled,
                ) { enabled ->
                    SettingsStore.setShortcutEnabled(enabled)
                    applyFloating()
                    if (enabled) {
                        when {
                            !canOverlay -> guide = Guide.OVERLAY
                            !accessibilityOn -> guide = Guide.ACCESSIBILITY
                            else -> askNotifications()
                        }
                    }
                }
                if (settings.shortcutEnabled) {
                    ShortcutMode.entries.forEach { mode ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .selectable(settings.shortcutMode == mode, role = Role.RadioButton) {
                                    SettingsStore.setShortcutMode(mode)
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = settings.shortcutMode == mode, onClick = null)
                            Text(mode.label, Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if ((settings.floatingEnabled || settings.shortcutEnabled) && !canOverlay) {
                    TextButton(onClick = { guide = Guide.OVERLAY }) { Text("Consenti la sovrapposizione") }
                }
                if (settings.shortcutEnabled && !accessibilityOn) {
                    TextButton(onClick = { guide = Guide.ACCESSIBILITY }) { Text("Attiva il servizio di accessibilità") }
                }
            }

            Text(
                "Alla prima traduzione Android chiede il permesso di catturare lo schermo. " +
                    "Resta valido finché non interrompi la condivisione, blocchi il telefono (da Android 15) o spegni il servizio.\n\n" +
                    if (settings.engine == Engine.GEMINI) {
                        "A ogni traduzione l'intera schermata viene inviata a Google. Con il piano gratuito Google può " +
                            "usarla per migliorare i propri prodotti: evita schermate con dati personali."
                    } else {
                        "Con la traduzione immediata la schermata resta sul telefono."
                    },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun EngineSection(selected: Engine, followScroll: Boolean, target: String) {
    val pack by InstantTranslator.packState.collectAsStateWithLifecycle()
    Section("Traduttore") {
        LanguageMenu(target)
        EngineRow(
            "Immediato", "Sul telefono, anche senza Internet. Ideale per post e interfacce", selected == Engine.INSTANT,
        ) { SettingsStore.setEngine(Engine.INSTANT) }
        EngineRow(
            "Gemini", "Capisce meglio slang e modi di dire, ma è più lento. Se non risponde subentra quello immediato",
            selected == Engine.GEMINI,
        ) { SettingsStore.setEngine(Engine.GEMINI) }
        if (selected == Engine.INSTANT) {
            SwitchRow(
                title = "Traduci mentre scorro",
                subtitle = "Tocca il cerchio per iniziare (diventa verde) e di nuovo per fermare. " +
                    "Tienilo premuto per una schermata singola con Testo e Copia",
                warning = false,
                checked = followScroll,
                onChange = SettingsStore::setFollowScroll,
            )
        }
        when (pack) {
            PackState.DOWNLOADING -> Text("Scarico la lingua: ${TargetLanguage.name(target)} (circa 30 MB, solo la prima volta). In 4G può richiedere qualche minuto…")
            PackState.READY -> Text("${TargetLanguage.title(target)}: pronto", color = MaterialTheme.colorScheme.primary)
            PackState.FAILED -> TextButton(onClick = InstantTranslator::prepare) {
                Text("Download non riuscito (${TargetLanguage.name(target)}): tocca per riprovare")
            }
            PackState.UNKNOWN -> Unit
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguageMenu(target: String) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded, { expanded = it }) {
        OutlinedTextField(
            value = TargetLanguage.title(target),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text("Traduci in") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded, { expanded = false }) {
            TargetLanguage.codes.forEach { code ->
                DropdownMenuItem(
                    text = { Text(TargetLanguage.title(code)) },
                    onClick = {
                        expanded = false
                        SettingsStore.setTarget(code)
                        InstantTranslator.prepare()
                    },
                )
            }
        }
    }
}

@Composable
private fun EngineRow(title: String, subtitle: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onSelect).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GeminiSection(savedKey: String, savedModel: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // remember e non rememberSaveable: la chiave in chiaro non deve finire nello stato salvato.
    var key by remember { mutableStateOf(savedKey) }
    var model by rememberSaveable { mutableStateOf(savedModel) }
    var visible by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    Section("Gemini") {
        OutlinedTextField(
            value = key,
            onValueChange = { key = it; status = null },
            label = { Text("API key") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
            trailingIcon = {
                TextButton(onClick = { visible = !visible }) { Text(if (visible) "Nascondi" else "Mostra") }
            },
        )
        ExposedDropdownMenuBox(expanded, { expanded = it }) {
            OutlinedTextField(
                value = model,
                onValueChange = { model = it; status = null },
                label = { Text("Modello") },
                supportingText = { Text("Scegli dall'elenco o scrivi il nome di un altro modello") },
                singleLine = true,
                trailingIcon = {
                    ExposedDropdownMenuDefaults.TrailingIcon(
                        expanded,
                        Modifier.menuAnchor(ExposedDropdownMenuAnchorType.SecondaryEditable),
                    )
                },
                modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable),
            )
            ExposedDropdownMenu(expanded, { expanded = false }) {
                GeminiModels.suggested.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(option.id)
                                Text(
                                    option.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        onClick = { model = option.id; expanded = false; status = null },
                    )
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                enabled = !verifying,
                onClick = {
                    // Gli incolla dal browser portano spesso spazi o a capo, illegali in un header.
                    val cleanKey = key.filterNot { it.isWhitespace() }
                    val cleanModel = model.trim().removePrefix("models/").ifEmpty { GeminiModels.DEFAULT }
                    key = cleanKey
                    model = cleanModel
                    SettingsStore.setModel(cleanModel)
                    if (!SettingsStore.setApiKey(cleanKey)) {
                        status = false to "Impossibile salvare la chiave in modo sicuro su questo dispositivo."
                    } else if (cleanKey.isEmpty()) {
                        status = true to "Chiave rimossa."
                    } else {
                        verifying = true
                        status = null
                        scope.launch {
                            status = try {
                                GeminiClient.verify(cleanKey, cleanModel)
                                true to "Salvato: chiave e modello funzionano."
                            } catch (e: GeminiException) {
                                false to "Salvato, ma la verifica è fallita. ${e.message}"
                            } finally {
                                verifying = false
                            }
                        }
                    }
                },
            ) { Text(if (verifying) "Verifica…" else "Salva") }
            TextButton(onClick = {
                openIntent(context, Intent(Intent.ACTION_VIEW, "https://aistudio.google.com/apikey".toUri()))
            }) { Text("Ottieni una chiave gratuita") }
        }
        status?.let { (ok, message) ->
            Text(
                message,
                color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    warning: Boolean,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun GuideDialog(guide: Guide, onDismiss: () -> Unit, onOpen: () -> Unit, onAppInfo: () -> Unit) {
    val restricted = "\n\nSe la voce è bloccata (\"Impostazione con limitazioni\"), apri Info app, tocca ⋮ in alto a destra " +
        "e scegli \"Consenti impostazioni con limitazioni\", poi riprova."
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (guide == Guide.OVERLAY) "Mostra sopra altre app" else "Servizio di accessibilità") },
        text = {
            Text(
                when (guide) {
                    Guide.OVERLAY ->
                        "Serve per mostrare il pulsante e la traduzione sopra le altre app. Nella schermata " +
                            "successiva scegli CamaLingua e attiva il permesso."
                    Guide.ACCESSIBILITY ->
                        "Serve per riconoscere la combinazione dei tasti volume mentre usi altre app. Il servizio " +
                            "riceve solo gli eventi dei tasti fisici: non legge lo schermo e non registra ciò che premi.\n\n" +
                            "Nella schermata successiva apri \"Scorciatoia traduzione schermo\" e attivala."
                } + if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) restricted else "",
            )
        },
        confirmButton = { TextButton(onClick = onOpen) { Text("Apri impostazioni") } },
        dismissButton = {
            Row {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    TextButton(onClick = onAppInfo) { Text("Info app") }
                }
                TextButton(onClick = onDismiss) { Text("Annulla") }
            }
        },
    )
}

private fun openSettings(context: Context, action: String, forPackage: Boolean = false) {
    val intent = Intent(action)
    if (forPackage) intent.data = Uri.fromParts("package", context.packageName, null)
    openIntent(context, intent)
}

private fun openIntent(context: Context, intent: Intent) {
    runCatching { context.startActivity(intent) }
        .onFailure { toast(context, "Impossibile aprire la schermata: cercala nelle impostazioni di Android.") }
}

private fun toast(context: Context, message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()
