package com.lab.chatgptpro

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ChatGPTProApp() }
    }
}

private enum class ProviderMode { FREE, OPENAI }

@Composable
private fun ChatGPTProApp() {
    var dark by remember { mutableStateOf(false) }
    var mode by remember { mutableStateOf(ProviderMode.FREE) }
    var message by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }
    var messages by remember { mutableStateOf(listOf("Привет! Я ChatGPT PRO. Выбери режим и напиши сообщение.")) }

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Column {
                            Text("ChatGPT PRO", fontWeight = FontWeight.Bold)
                            Text(if (mode == ProviderMode.FREE) "Бесплатный режим" else "OpenAI API", style = MaterialTheme.typography.labelSmall)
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
                            value = message, onValueChange = { message = it },
                            modifier = Modifier.weight(1f), placeholder = { Text("Сообщение…") },
                            shape = RoundedCornerShape(24.dp), maxLines = 4
                        )
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton(onClick = {
                            if (message.isNotBlank()) {
                                messages = messages + "Вы: $message"
                                message = ""
                            }
                        }) { Icon(Icons.Default.Send, "Отправить") }
                    }
                }
            }
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
                contentPadding = PaddingValues(vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text("Какой режим использовать?", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(selected = mode == ProviderMode.FREE, onClick = { mode = ProviderMode.FREE }, label = { Text("Бесплатный") }, leadingIcon = { Icon(Icons.Default.Eco, null) })
                                FilterChip(selected = mode == ProviderMode.OPENAI, onClick = { mode = ProviderMode.OPENAI }, label = { Text("OpenAI API") }, leadingIcon = { Icon(Icons.Default.AutoAwesome, null) })
                            }
                            Text(
                                if (mode == ProviderMode.FREE) "Сторонний провайдер с бесплатной квотой. Это не модели OpenAI; лимиты зависят от провайдера."
                                else "Подключение OpenAI API. Нужен собственный API-ключ; оплата API отдельная от подписки ChatGPT. Автоматического переключения на платный режим не будет.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                items(messages) { item ->
                    val mine = item.startsWith("Вы:")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                        Surface(
                            color = if (mine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth(0.88f)
                        ) { Text(item, Modifier.padding(14.dp)) }
                    }
                }
                item {
                    Text("Пока это стартовый интерфейс. Подключение реальных моделей и синхронизация истории будут добавлены следующим этапом.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text("Настройки") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Тема приложения")
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Тёмная тема", Modifier.weight(1f))
                            Switch(checked = dark, onCheckedChange = { dark = it })
                        }
                        Text("Провайдеры подключаются отдельно. Не вставляй API-ключи в открытый GitHub-репозиторий.", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Готово") } }
            )
        }
    }
}
