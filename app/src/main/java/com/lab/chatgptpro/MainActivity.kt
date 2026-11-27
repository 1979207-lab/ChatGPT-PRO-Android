package com.lab.chatgptpro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChatGPTProApp() }
    }
}

private enum class ProviderMode { FREE, OPENAI }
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
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Добавь API-ключ бесплатного провайдера в настройках, чтобы начать.") }
    var freeKey by remember { mutableStateOf(SecureStore.get(context, "free_key")) }
    var openAiKey by remember { mutableStateOf(SecureStore.get(context, "openai_key")) }
    var messages by remember {
        mutableStateOf(listOf(ChatMessage("assistant", "Привет! Я ChatGPT PRO. Выбери режим, подключи провайдера в настройках и задай вопрос.")))
    }

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("ChatGPT PRO", fontWeight = FontWeight.Bold)
                            Text(if (mode == ProviderMode.FREE) "Бесплатный провайдер" else "OpenAI API", style = MaterialTheme.typography.labelSmall)
                        }
                    },
                    actions = {
                        IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Настройки") }
                        IconButton(onClick = { dark = !dark }) { Icon(if (dark) Icons.Default.LightMode else Icons.Default.DarkMode, "Тема") }
                    }
                )
            },
            bottomBar = {
                Surface(tonalElevation = 3.dp) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = message,
                            onValueChange = { message = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("Сообщение…") },
                            shape = RoundedCornerShape(24.dp),
                            maxLines = 5,
                            enabled = !busy
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(
                            enabled = !busy && message.isNotBlank(),
                            onClick = {
                                val prompt = message.trim()
                                message = ""
                                val key = if (mode == ProviderMode.FREE) freeKey else openAiKey
                                if (key.isBlank()) {
                                    status = "Сначала добавь ключ для выбранного режима в настройках."
                                } else {
                                    val history = messages + ChatMessage("user", prompt)
                                    messages = history
                                    busy = true
                                    status = "Отправляю запрос…"
                                    scope.launch {
                                        try {
                                            val answer = withContext(Dispatchers.IO) {
                                                ProviderApi.ask(mode, key, history)
                                            }
                                            messages = messages + ChatMessage("assistant", answer)
                                            status = "Готово"
                                        } catch (e: Exception) {
                                            status = "Ошибка: ${e.message ?: "не удалось связаться с провайдером"}"
                                        } finally {
                                            busy = false
                                        }
                                    }
                                }
                            }
                        ) {
                            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                            else Icon(Icons.Default.Send, "Отправить")
                        }
                    }
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Выбери режим", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = mode == ProviderMode.FREE, onClick = { mode = ProviderMode.FREE }, label = { Text("Бесплатный") }, leadingIcon = { Icon(Icons.Default.Eco, null) })
                                FilterChip(selected = mode == ProviderMode.OPENAI, onClick = { mode = ProviderMode.OPENAI }, label = { Text("OpenAI API") }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                            }
                            Text(
                                if (mode == ProviderMode.FREE)
                                    "Используется сторонняя модель Groq с доступной бесплатной квотой. Это не ChatGPT и не модель OpenAI."
                                else
                                    "Используется OpenAI API. Оплата API отдельная от подписки ChatGPT. Режим включается только вручную.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                items(messages) { item ->
                    val mine = item.role == "user"
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Surface(
                            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth(0.9f)
                        ) { Text(item.text, Modifier.padding(14.dp)) }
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

        if (showSettings) {
            ProviderSettingsDialog(
                dark = dark,
                freeKey = freeKey,
                openAiKey = openAiKey,
                onFreeKeyChange = { freeKey = it },
                onOpenAiKeyChange = { openAiKey = it },
                onDarkChange = { dark = it },
                onSave = {
                    SecureStore.put(context, "free_key", freeKey.trim())
                    SecureStore.put(context, "openai_key", openAiKey.trim())
                    showSettings = false
                    status = "Настройки сохранены на этом устройстве."
                },
                onDismiss = { showSettings = false }
            )
        }
    }
}

@Composable
private fun ProviderSettingsDialog(
    dark: Boolean,
    freeKey: String,
    openAiKey: String,
    onFreeKeyChange: (String) -> Unit,
    onOpenAiKeyChange: (String) -> Unit,
    onDarkChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки подключения") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Тёмная тема", Modifier.weight(1f))
                    Switch(checked = dark, onCheckedChange = onDarkChange)
                }
                Text("Бесплатный режим — Groq API", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = freeKey, onValueChange = onFreeKeyChange,
                    modifier = Modifier.fillMaxWidth(), label = { Text("Groq API-ключ") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true
                )
                Text("Ключ можно получить на console.groq.com. Доступность бесплатной квоты определяет провайдер.", style = MaterialTheme.typography.bodySmall)
                HorizontalDivider()
                Text("OpenAI API (необязательно)", fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = openAiKey, onValueChange = onOpenAiKeyChange,
                    modifier = Modifier.fillMaxWidth(), label = { Text("OpenAI API-ключ") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true
                )
                Text("Платное подключение. Без твоего ключа и ручного выбора оно не используется.", style = MaterialTheme.typography.bodySmall)
                Text("Ключи шифруются на устройстве. Запросы идут напрямую выбранному провайдеру; не публикуй ключи и не передавай их другим людям.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = onSave) { Text("Сохранить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

private object ProviderApi {
    fun ask(mode: ProviderMode, apiKey: String, history: List<ChatMessage>): String {
        val endpoint: String
        val model: String
        when (mode) {
            ProviderMode.FREE -> {
                endpoint = "https://api.groq.com/openai/v1/chat/completions"
                model = "openai/gpt-oss-20b"
            }
            ProviderMode.OPENAI -> {
                endpoint = "https://api.openai.com/v1/chat/completions"
                model = "gpt-4o-mini"
            }
        }
        val messageArray = JSONArray()
        history.forEach { message ->
            messageArray.put(JSONObject().put("role", message.role).put("content", message.text))
        }
        val body = JSONObject()
            .put("model", model)
            .put("messages", messageArray)
            .put("temperature", 0.7)
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
        }
        try {
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val detail = try { JSONObject(response).optJSONObject("error")?.optString("message") } catch (_: Exception) { null }
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() } ?: "HTTP $code")
            }
            val root = JSONObject(response)
            return root.getJSONArray("choices").getJSONObject(0)
                .getJSONObject("message").getString("content")
        } finally {
            connection.disconnect()
        }
    }
}
