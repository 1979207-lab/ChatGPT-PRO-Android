package com.lab.chatgptpro

import android.Manifest
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.RecognitionListener
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.os.Bundle
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChatGPTProApp() }
    }
}

private fun extractCodeBlocks(text: String): List<String> =
    Regex("```(?:[\\w+#.-]+)?\\s*([\\s\\S]*?)```")
        .findAll(text)
        .map { it.groupValues[1].trim() }
        .filter { it.isNotBlank() }
        .toList()

private fun copyChatText(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

internal enum class ProviderMode { FREE, OPENAI }
internal data class ChatMessage(val role: String, val text: String, val imageData: String? = null)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChatGPTProApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var dark by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(ProviderMode.FREE) }
    var message by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var showProjects by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    var showReminder by remember { mutableStateOf(false) }
    var reminderTitle by remember { mutableStateOf("") }
    var reminderMinutes by remember { mutableStateOf("30") }
    var reminderPermissionPending by remember { mutableStateOf(false) }
    var newProjectName by remember { mutableStateOf("") }
    var project by remember { mutableStateOf(LocalChatStore.loadProject(context)) }
    var projects by remember { mutableStateOf(LocalChatStore.loadProjects(context)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Выбери режим и подключи провайдера в настройках.") }
    var freeKey by remember { mutableStateOf(SecureStore.get(context, "free_key")) }
    var openAiKey by remember { mutableStateOf(SecureStore.get(context, "openai_key")) }
    var speakAnswers by remember { mutableStateOf(context.getSharedPreferences("chat_preferences", 0).getBoolean("speak_answers", true)) }
    var voiceDialogMode by remember { mutableStateOf(false) }
    var voiceSendRequested by remember { mutableStateOf(false) }
    var assistantMemory by remember { mutableStateOf(context.getSharedPreferences("chat_preferences", 0).getString("assistant_memory", "") ?: "") }
    var pendingImage by remember { mutableStateOf<String?>(null) }
    var pendingDocument by remember { mutableStateOf("") }
    var searchEnabled by remember { mutableStateOf(false) }
    var messages by remember { mutableStateOf(LocalChatStore.loadProjectMessages(context, project).ifEmpty { listOf(ChatMessage("assistant", "Привет! Я ChatGPT PRO. Могу работать с текстом, голосом, фотографиями и документами.")) }) }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes != null && bytes.size <= 8 * 1024 * 1024) {
                    pendingImage = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    status = "Фото прикреплено. Для анализа выбери OpenAI API."
                } else status = "Фото слишком большое (максимум 8 МБ)."
            } catch (e: Exception) { status = "Не удалось открыть фото: " + (e.message ?: "") }
        }
    }
    val documentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val text = withContext(Dispatchers.IO) { ExtendedDocumentReader.read(context, uri) }
                pendingDocument = text
                status = "Документ загружен. Его текст будет добавлен к следующему сообщению."
            } catch (e: Exception) { status = "Ошибка чтения документа: " + (e.message ?: "") }
        }
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            try {
                val content = messages.joinToString("\n\n") { (if (it.role == "user") "Вы: " else "Ассистент: ") + it.text }
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) } }
                status = "Переписка экспортирована."
            } catch (e: Exception) { status = "Не удалось экспортировать: " + (e.message ?: "") }
        }
    }
    val backupExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val data = ChatBackup.export(context)
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray(Charsets.UTF_8)) } }
            }.onSuccess { status = "Резервная копия сохранена." }.onFailure { status = "Ошибка резервного копирования: " + it.message }
        }
    }
    val backupImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            runCatching {
                val data = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("Файл недоступен") }
                ChatBackup.import(context, data)
            }.onSuccess { count ->
                projects = LocalChatStore.loadProjects(context)
                messages = LocalChatStore.loadProjectMessages(context, project)
                status = "Импортировано проектов: " + count
            }.onFailure { status = "Ошибка импорта: " + it.message }
        }
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && reminderPermissionPending) {
            runCatching { ReminderScheduler.schedule(context, reminderTitle.ifBlank { "Напоминание" }, reminderMinutes.toInt()) }
                .onSuccess { status = "Напоминание запланировано." }
                .onFailure { status = "Не удалось создать напоминание: " + it.message }
        } else if (!granted) status = "Без разрешения уведомлений напоминания не будут показываться."
        reminderPermissionPending = false
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (voiceDialogMode) startSpeechRecognition(context) { recognized -> message = recognized; voiceSendRequested = true }
            else startSpeechRecognition(context) { recognized -> message = (message + " " + recognized).trim() }
        } else { voiceDialogMode = false; status = "Для голосового ввода нужно разрешение на микрофон." }
    }

    val tts = remember { TextToSpeech(context) {} }
    DisposableEffect(Unit) { onDispose { tts.stop(); tts.shutdown() } }

    fun persist() { LocalChatStore.saveProjectMessages(context, project, messages) }
    fun sendMessage() {
        val prompt = (message.trim() + if (pendingDocument.isNotBlank()) "\n\nТекст документа:\n" + pendingDocument else "").trim()
        if (prompt.isBlank() && pendingImage == null) return
        val key = if (mode == ProviderMode.FREE) freeKey else openAiKey
        if (key.isBlank()) { status = "Сначала добавь API-ключ выбранного режима в настройках."; return }
        if (pendingImage != null && mode != ProviderMode.OPENAI) { status = "Анализ фотографий доступен в режиме OpenAI API."; return }
        val image = pendingImage
        message = ""; pendingImage = null; pendingDocument = ""
        val userMessage = ChatMessage("user", prompt.ifBlank { "Проанализируй прикреплённое изображение." }, image)
        val history = messages + userMessage
        messages = history
        LocalChatStore.saveProjectMessages(context, project, history)
        busy = true; status = "Отправляю запрос…"
        scope.launch {
            try {
                var contextHistory = history
                if (searchEnabled) {
                    val q = userMessage.text
                    val results = withContext(Dispatchers.IO) { ExtendedWebSearch.search(q) }
                    contextHistory = history.dropLast(1) + userMessage.copy(text = userMessage.text + "\n\nРезультаты поиска (DuckDuckGo):\n" + results)
                    status = "Поиск выполнен, формирую ответ с источниками…"
                }
                val answer = withContext(Dispatchers.IO) { ProviderApi.ask(mode, key, contextHistory, assistantMemory) }
                val updated = messages + ChatMessage("assistant", answer)
                messages = updated
                LocalChatStore.saveProjectMessages(context, project, updated)
                status = "Готово"
                if (speakAnswers) {
                    tts.language = Locale.getDefault()
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {}
                        override fun onError(utteranceId: String?) {
                            if (voiceDialogMode) startSpeechRecognition(context) { recognized -> message = recognized; voiceSendRequested = true }
                        }
                        override fun onDone(utteranceId: String?) {
                            if (voiceDialogMode) startSpeechRecognition(context) { recognized -> message = recognized; voiceSendRequested = true }
                        }
                    })
                    tts.speak(answer, TextToSpeech.QUEUE_FLUSH, null, "chat-answer")
                } else if (voiceDialogMode) {
                    startSpeechRecognition(context) { recognized -> message = recognized; voiceSendRequested = true }
                }
            } catch (e: Exception) { status = "Ошибка: " + (e.message ?: "не удалось связаться с провайдером") }
            finally { busy = false }
        }
    }

    LaunchedEffect(voiceSendRequested) {
        if (voiceSendRequested) {
            voiceSendRequested = false
            if (voiceDialogMode) sendMessage()
        }
    }

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Column {
                        Text("ChatGPT PRO", fontWeight = FontWeight.Bold)
                        Text(project, style = MaterialTheme.typography.labelSmall)
                    } },
                    actions = {
                        IconButton(onClick = { showProjects = true }) { Icon(Icons.Default.FolderOpen, "Проекты и история") }
                        IconButton(onClick = { exportPicker.launch("ChatGPT-PRO-chat.txt") }) { Icon(Icons.Default.FileDownload, "Экспорт переписки") }
                        IconButton(onClick = { showTools = true }) { Icon(Icons.Default.Build, "Дополнительные функции") }
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Настройки") }
                        IconButton(onClick = { dark = !dark }) { Icon(if (dark) Icons.Default.LightMode else Icons.Default.DarkMode, "Тема") }
                    }
                )
            },
            bottomBar = {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            IconButton(onClick = { imagePicker.launch("image/*") }, enabled = !busy) { Icon(Icons.Default.Image, "Прикрепить фото") }
                            IconButton(onClick = { documentPicker.launch(arrayOf("application/pdf", "text/plain", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")) }, enabled = !busy) { Icon(Icons.Default.AttachFile, "Прикрепить PDF или TXT") }
                            IconButton(onClick = { permissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }, enabled = !busy) { Icon(Icons.Default.Mic, "Голосовой ввод") }
                            IconButton(onClick = {
                                speakAnswers = !speakAnswers
                                context.getSharedPreferences("chat_preferences", 0).edit().putBoolean("speak_answers", speakAnswers).apply()
                                SecureStore.put(context, "speak_answers", speakAnswers.toString())
                                if (!speakAnswers) tts.stop()
                                status = if (speakAnswers) "Озвучивание ответов включено." else "Озвучивание ответов выключено."
                            }) { Icon(if (speakAnswers) Icons.Default.VolumeUp else Icons.Default.VolumeOff, if (speakAnswers) "Выключить озвучивание" else "Включить озвучивание") }
                            IconButton(onClick = {
                                if (voiceDialogMode) {
                                    voiceDialogMode = false
                                    voiceSendRequested = false
                                    tts.stop()
                                    status = "Голосовой диалог остановлен."
                                } else {
                                    voiceDialogMode = true
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    status = "Голосовой диалог включён. Говорите после сигнала."
                                }
                            }, enabled = !busy) { Icon(if (voiceDialogMode) Icons.Default.StopCircle else Icons.Default.RecordVoiceOver, if (voiceDialogMode) "Остановить голосовой диалог" else "Начать голосовой диалог", tint = if (voiceDialogMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                            IconButton(onClick = { searchEnabled = !searchEnabled }, enabled = !busy) { Icon(Icons.Default.TravelExplore, "Поиск в интернете", tint = if (searchEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                            IconButton(onClick = {
                                if (openAiKey.isBlank()) status = "Для генерации изображения нужен OpenAI API-ключ."
                                else {
                                    val prompt = message.trim()
                                    if (prompt.isBlank()) status = "Напиши описание изображения в поле сообщения."
                                    else {
                                        message = ""; busy = true; status = "Создаю изображение…"
                                        scope.launch {
                                            try {
                                                val b64 = withContext(Dispatchers.IO) { ImageGenerator.generate(openAiKey, prompt) }
                                                val updated = messages + ChatMessage("user", "Создать изображение: " + prompt) + ChatMessage("assistant", "Изображение создано.", b64)
                                                messages = updated
                                                LocalChatStore.saveProjectMessages(context, project, updated)
                                                status = "Изображение готово."
                                            } catch (e: Exception) { status = "Ошибка генерации: " + (e.message ?: "") }
                                            finally { busy = false }
                                        }
                                    }
                                }
                            }, enabled = !busy) { Icon(Icons.Default.AutoAwesome, "Генерация изображения") }
                            if (pendingImage != null) Text("Фото ✓", style = MaterialTheme.typography.labelSmall)
                            if (pendingDocument.isNotBlank()) Text("Файл ✓", style = MaterialTheme.typography.labelSmall)
                        }
                        Column(Modifier.fillMaxWidth()) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("Объясни проще", "Сократи", "Подробно", "Напиши код").forEach { command ->
                                    AssistChip(onClick = { message = (message + " " + command).trim() }, label = { Text(command) })
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(
                                    value = message, onValueChange = { message = it },
                                    modifier = Modifier.weight(1f).heightIn(min = 46.dp, max = 60.dp), placeholder = { Text("Сообщение…") },
                                    shape = RoundedCornerShape(20.dp), maxLines = 2, enabled = !busy
                                )
                                Spacer(Modifier.width(6.dp))
                                FilledIconButton(enabled = !busy && (message.isNotBlank() || pendingImage != null), onClick = { sendMessage() }) {
                                    if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                    else Icon(Icons.Default.Send, "Отправить")
                                }
                            }
                        }
                    }
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text("Режим работы", fontWeight = FontWeight.SemiBold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = mode == ProviderMode.FREE, onClick = { mode = ProviderMode.FREE }, label = { Text("Бесплатный") }, leadingIcon = { Icon(Icons.Default.Eco, null) })
                                FilterChip(selected = mode == ProviderMode.OPENAI, onClick = { mode = ProviderMode.OPENAI }, label = { Text("OpenAI API") }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                            }
                            Text(if (mode == ProviderMode.FREE) "Сторонняя модель Groq; бесплатная квота зависит от провайдера. Это не ChatGPT/OpenAI." else "OpenAI API оплачивается отдельно от подписки ChatGPT.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (searchEnabled) Text("Интернет-поиск включён", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                items(messages) { item ->
                    val mine = item.role == "user"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Surface(color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth(0.92f)) {
                            Column(Modifier.padding(12.dp)) {
                                if (item.text.isNotBlank()) SelectionContainer { Text(item.text) }
                                if (mine) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = { message = item.text }) { Icon(Icons.Default.Edit, null); Spacer(Modifier.width(4.dp)); Text("Изменить и отправить заново") } }
                                item.imageData?.let { encoded ->
                                    val bitmap = remember(encoded) { try { BitmapFactory.decodeByteArray(Base64.decode(encoded, Base64.DEFAULT), 0, Base64.decode(encoded, Base64.DEFAULT).size)?.asImageBitmap() } catch (_: Exception) { null } }
                                    bitmap?.let { Image(it, null, Modifier.fillMaxWidth().heightIn(max = 260.dp)) }
                                }
                                if (!mine && item.role == "assistant") {
                                    val codeBlocks = remember(item.text) { extractCodeBlocks(item.text) }
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        TextButton(onClick = {
                                            copyChatText(context, "Ответ", item.text)
                                            status = "Ответ скопирован."
                                        }) {
                                            Icon(Icons.Default.ContentCopy, "Копировать ответ")
                                            Spacer(Modifier.width(4.dp))
                                            Text("Копировать")
                                        }
                                        if (codeBlocks.isNotEmpty()) {
                                            TextButton(onClick = {
                                                copyChatText(context, "Код", codeBlocks.joinToString("\n\n"))
                                                status = "Код скопирован."
                                            }) {
                                                Icon(Icons.Default.Code, "Копировать код")
                                                Spacer(Modifier.width(4.dp))
                                                Text("Код")
                                            }
                                        }
                                        Spacer(Modifier.weight(1f))
                                        IconButton(onClick = { tts.speak(item.text, TextToSpeech.QUEUE_FLUSH, null, "chat-replay") }) { Icon(Icons.Default.VolumeUp, "Озвучить ответ") }
                                        IconButton(onClick = { message = "Продолжи предыдущий ответ более подробно." }) { Icon(Icons.Default.PlayArrow, "Продолжить ответ") }
                                        IconButton(onClick = { val lastQuestion = messages.lastOrNull { it.role == "user" }?.text.orEmpty(); message = "Предложи другой вариант ответа на вопрос: " + lastQuestion }) { Icon(Icons.Default.Refresh, "Другой вариант ответа") }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (busy) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        if (showTools) AlertDialog(
            onDismissRequest = { showTools = false },
            title = { Text("Дополнительные возможности") },
            text = {
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Сравнение двух провайдеров выполняет одинаковый запрос через Groq и OpenAI. Для этого нужны оба ключа.")
                    TextButton(onClick = {
                        val last = messages.lastOrNull { it.role == "user" }
                        if (last == null) status = "Сначала отправь вопрос."
                        else {
                            showTools = false; busy = true; status = "Сравниваю ответы двух провайдеров…"
                            scope.launch {
                                val result = withContext(Dispatchers.IO) { ModelComparison.compare(freeKey, openAiKey, listOf(last), assistantMemory) }
                                val updated = messages + ChatMessage("assistant", result)
                                messages = updated; LocalChatStore.saveProjectMessages(context, project, updated)
                                busy = false; status = "Сравнение готово."
                            }
                        }
                    }) { Text("Сравнить ответы Groq и OpenAI") }
                    TextButton(onClick = { showTools = false; backupExportPicker.launch("ChatGPT-PRO-backup.json") }) { Text("Создать резервную копию") }
                    TextButton(onClick = { showTools = false; backupImportPicker.launch(arrayOf("application/json", "text/*")) }) { Text("Восстановить резервную копию") }
                    TextButton(onClick = { showTools = false; showReminder = true }) { Text("Создать напоминание") }
                    TextButton(onClick = {
                        showTools = false
                        val image = pendingImage
                        val prompt = message.trim()
                        if (image == null) status = "Сначала прикрепи фото, затем напиши, что изменить."
                        else if (openAiKey.isBlank()) status = "Для редактирования нужен OpenAI API-ключ."
                        else if (prompt.isBlank()) status = "Напиши, что нужно изменить на фотографии."
                        else {
                            busy = true; pendingImage = null; message = ""; status = "Редактирую изображение…"
                            scope.launch {
                                runCatching { withContext(Dispatchers.IO) { ImageEditor.edit(openAiKey, image, prompt) } }
                                    .onSuccess { edited ->
                                        val updated = messages + ChatMessage("assistant", "Изображение отредактировано.", edited)
                                        messages = updated; LocalChatStore.saveProjectMessages(context, project, updated); status = "Редактирование завершено."
                                    }.onFailure { status = "Ошибка редактирования: " + it.message }
                                busy = false
                            }
                        }
                    }) { Text("Редактировать прикреплённое фото") }
                    Text("Синхронизация между устройствами пока требует защищённого серверного хранилища; локальная резервная копия уже доступна.")
                }
            },
            confirmButton = { TextButton(onClick = { showTools = false }) { Text("Закрыть") } }
        )
        if (showReminder) AlertDialog(
            onDismissRequest = { showReminder = false },
            title = { Text("Новое напоминание") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = reminderTitle, onValueChange = { reminderTitle = it }, label = { Text("Что напомнить") }, singleLine = true)
                    OutlinedTextField(value = reminderMinutes, onValueChange = { reminderMinutes = it.filter(Char::isDigit).take(5) }, label = { Text("Через сколько минут") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                        reminderPermissionPending = true
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        runCatching { ReminderScheduler.schedule(context, reminderTitle.ifBlank { "Напоминание" }, reminderMinutes.toInt()) }
                            .onSuccess { status = "Напоминание запланировано." }
                            .onFailure { status = "Не удалось создать напоминание: " + it.message }
                    }
                    showReminder = false
                }) { Text("Запланировать") }
            },
            dismissButton = { TextButton(onClick = { showReminder = false }) { Text("Отмена") } }
        )
        if (showSettings) ProviderSettingsDialog(
            dark = dark, freeKey = freeKey, openAiKey = openAiKey, speakAnswers = speakAnswers,
            onFreeKeyChange = { freeKey = it }, onOpenAiKeyChange = { openAiKey = it },
            onDarkChange = { dark = it }, onSpeakChange = { speakAnswers = it },
            memory = assistantMemory,
            onMemoryChange = { assistantMemory = it },
            onSave = {
                context.getSharedPreferences("chat_preferences", 0).edit().putBoolean("speak_answers", speakAnswers).putString("assistant_memory", assistantMemory.trim()).apply()
                SecureStore.put(context, "free_key", freeKey.trim())
                SecureStore.put(context, "openai_key", openAiKey.trim())
                SecureStore.put(context, "speak_answers", speakAnswers.toString())
                showSettings = false; status = "Настройки сохранены на устройстве."
            }, onDismiss = { showSettings = false }
        )
        if (showProjects) AlertDialog(
            onDismissRequest = { showProjects = false },
            title = { Text("Проекты и история") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    projects.forEach { name ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                LocalChatStore.saveProject(context, name); project = name
                                messages = LocalChatStore.loadProjectMessages(context, name).ifEmpty { listOf(ChatMessage("assistant", "Новый диалог проекта: " + name)) }
                                LocalChatStore.saveProjectMessages(context, name, messages); showProjects = false
                            }, modifier = Modifier.weight(1f)) { Text(name) }
                        }
                    }
                    OutlinedTextField(value = newProjectName, onValueChange = { newProjectName = it }, label = { Text("Название нового проекта") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = newProjectName.trim()
                    if (name.isNotBlank()) {
                        projects = (projects + name).distinct(); LocalChatStore.saveProjects(context, projects)
                        project = name; LocalChatStore.saveProject(context, name)
                        messages = listOf(ChatMessage("assistant", "Новый проект: " + name))
                        LocalChatStore.saveProjectMessages(context, name, messages)
                        newProjectName = ""; showProjects = false
                    }
                }) { Text("Создать") }
            },
            dismissButton = { TextButton(onClick = { showProjects = false }) { Text("Закрыть") } }
        )
    }
}

private fun startSpeechRecognition(context: android.content.Context, onText: (String) -> Unit) {
    if (!SpeechRecognizer.isRecognitionAvailable(context)) return
    val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
    recognizer.setRecognitionListener(object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onError(error: Int) { recognizer.destroy() }
        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) onText(text)
            recognizer.destroy()
        }
        override fun onPartialResults(partialResults: Bundle?) {}
        override fun onEvent(eventType: Int, params: Bundle?) {}
    })
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
        putExtra(RecognizerIntent.EXTRA_PROMPT, "Говорите…")
    }
    recognizer.startListening(intent)
}

@Composable
private fun ProviderSettingsDialog(
    dark: Boolean, freeKey: String, openAiKey: String, speakAnswers: Boolean, memory: String,
    onFreeKeyChange: (String) -> Unit, onOpenAiKeyChange: (String) -> Unit,
    onDarkChange: (Boolean) -> Unit, onSpeakChange: (Boolean) -> Unit, onMemoryChange: (String) -> Unit,
    onSave: () -> Unit, onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Настройки") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Тёмная тема", Modifier.weight(1f)); Switch(checked = dark, onCheckedChange = onDarkChange)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Озвучивать ответы", Modifier.weight(1f)); Switch(checked = speakAnswers, onCheckedChange = onSpeakChange)
                }
                OutlinedTextField(value = memory, onValueChange = onMemoryChange, modifier = Modifier.fillMaxWidth(), label = { Text("Память помощника") }, minLines = 2, placeholder = { Text("Например: отвечай по-русски и кратко") })
                Text("Эти заметки хранятся только на телефоне и добавляются к запросам.", style = MaterialTheme.typography.bodySmall)
                Text("Бесплатный режим — Groq API", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = freeKey, onValueChange = onFreeKeyChange, modifier = Modifier.fillMaxWidth(), label = { Text("Groq API-ключ") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Text("Ключ можно получить на console.groq.com. Бесплатная квота зависит от провайдера.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("OpenAI API (необязательно)", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = openAiKey, onValueChange = onOpenAiKeyChange, modifier = Modifier.fillMaxWidth(), label = { Text("OpenAI API-ключ") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                Text("Нужен для анализа фото и генерации изображений. API оплачивается отдельно.", style = MaterialTheme.typography.bodySmall)
                Text("Ключи шифруются на устройстве. Не передавай APK с личным ключом другим людям.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

internal object ProviderApi {
    fun ask(mode: ProviderMode, apiKey: String, history: List<ChatMessage>, memory: String = ""): String {
        val endpoint: String
        val model: String
        when (mode) {
            ProviderMode.FREE -> { endpoint = "https://api.groq.com/openai/v1/chat/completions"; model = "openai/gpt-oss-20b" }
            ProviderMode.OPENAI -> { endpoint = "https://api.openai.com/v1/chat/completions"; model = "gpt-4o-mini" }
        }
        val messageArray = JSONArray()
        if (memory.isNotBlank()) messageArray.put(JSONObject().put("role", "system").put("content", "Память и предпочтения пользователя: " + memory.take(2000)))
        history.forEach { m ->
            val content: Any = if (m.imageData != null && mode == ProviderMode.OPENAI) {
                JSONArray().put(JSONObject().put("type", "text").put("text", m.text))
                    .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64," + m.imageData)))
            } else m.text
            messageArray.put(JSONObject().put("role", m.role).put("content", content))
        }
        val body = JSONObject().put("model", model).put("messages", messageArray).put("temperature", 0.7)
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 90000; doOutput = true
            setRequestProperty("Authorization", "Bearer " + apiKey); setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "HTTP " + code)
            }
            return JSONObject(response).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
        } finally { connection.disconnect() }
    }
}
