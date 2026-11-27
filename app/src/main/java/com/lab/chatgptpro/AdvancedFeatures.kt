package com.lab.chatgptpro

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal object LocalChatStore {
    private const val PREFS = "chat_history"
    fun saveProjectMessages(context: Context, project: String, messages: List<ChatMessage>) {
        val array = JSONArray()
        messages.forEach { m -> array.put(JSONObject().put("role", m.role).put("text", m.text).put("image", m.imageData ?: "")) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("messages_" + project, array.toString()).apply()
    }
    fun loadProjectMessages(context: Context, project: String): List<ChatMessage> = try {
        val array = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("messages_" + project, "[]"))
        (0 until array.length()).map { i ->
            val o = array.getJSONObject(i)
            ChatMessage(o.getString("role"), o.getString("text"), o.optString("image").takeIf { it.isNotBlank() })
        }
    } catch (_: Exception) { emptyList() }
    fun saveProject(context: Context, project: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("current_project", project).apply()
    }
    fun loadProject(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("current_project", "Мой проект") ?: "Мой проект"
    fun saveProjects(context: Context, projects: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("projects", JSONArray(projects).toString()).apply()
    }
    fun loadProjects(context: Context): List<String> = try {
        val a = JSONArray(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("projects", """["Мой проект"]"""))
        (0 until a.length()).map { a.getString(it) }.ifEmpty { listOf("Мой проект") }
    } catch (_: Exception) { listOf("Мой проект") }
}

internal object DocumentReader {
    fun read(context: Context, uri: Uri): String {
        val type = context.contentResolver.getType(uri).orEmpty()
        if (type.contains("pdf") || uri.toString().lowercase().endsWith(".pdf")) {
            PDFBoxResourceLoader.init(context)
            val stream = context.contentResolver.openInputStream(uri) ?: error("Файл недоступен")
            return PDDocument.load(stream).use { PDFTextStripper().getText(it).take(30000) }
        }
        return context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(30000) }
            ?: error("Файл недоступен")
    }
}

internal object WebSearch {
    fun search(query: String): String {
        val url = URL("https://api.duckduckgo.com/?q=" + java.net.URLEncoder.encode(query, "UTF-8") + "&format=json&no_html=1&skip_disambig=1")
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 12000; c.readTimeout = 15000
        try {
            val root = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val out = StringBuilder()
            val abstract = root.optString("AbstractText")
            if (abstract.isNotBlank()) out.append(abstract).append("\nИсточник: ").append(root.optString("AbstractURL")).append("\n")
            val related = root.optJSONArray("RelatedTopics") ?: JSONArray()
            for (i in 0 until minOf(related.length(), 8)) {
                val item = related.optJSONObject(i) ?: continue
                val text = item.optString("Text"); val first = item.optString("FirstURL")
                if (text.isNotBlank() && first.isNotBlank()) out.append("- ").append(text).append(" (").append(first).append(")\n")
            }
            return out.toString().ifBlank { "Поисковый сервис не вернул кратких результатов." }
        } finally { c.disconnect() }
    }
}

internal object ImageGenerator {
    fun generate(apiKey: String, prompt: String): String {
        val c = URL("https://api.openai.com/v1/images/generations").openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.connectTimeout = 20000; c.readTimeout = 120000; c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer " + apiKey); c.setRequestProperty("Content-Type", "application/json")
        try {
            val body = JSONObject().put("model", "gpt-image-1").put("prompt", prompt).put("size", "1024x1024").put("quality", "low").put("n", 1)
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) throw IllegalStateException(try { JSONObject(text).optJSONObject("error")?.optString("message") ?: "HTTP " + code } catch (_: Exception) { "HTTP " + code })
            return JSONObject(text).getJSONArray("data").getJSONObject(0).getString("b64_json")
        } finally { c.disconnect() }
    }
}


internal object ExtendedDocumentReader {
    fun read(context: Context, uri: Uri): String {
        val name = (uri.lastPathSegment ?: "").lowercase()
        val type = context.contentResolver.getType(uri).orEmpty().lowercase()
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Файл недоступен")
        if (name.endsWith(".docx") || type.contains("wordprocessingml")) {
            val xml = zipEntry(bytes, "word/document.xml") ?: error("В DOCX не найден документ")
            return xml.replace(Regex("</w:p>"), "\n").replace(Regex("<[^>]+>"), "").xmlUnescape().take(50000)
        }
        if (name.endsWith(".xlsx") || type.contains("spreadsheetml")) {
            val sharedXml = zipEntry(bytes, "xl/sharedStrings.xml").orEmpty()
            val shared = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).findAll(sharedXml)
                .map { it.groupValues[1].replace(Regex("<[^>]+>"), "").xmlUnescape() }.toList()
            val sheet = zipEntry(bytes, "xl/worksheets/sheet1.xml") ?: error("В XLSX не найден первый лист")
            return Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(sheet).joinToString("\n") { row ->
                Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1]).joinToString("\t") { cell ->
                    val body = cell.groupValues[2]
                    val v = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)
                    if (cell.groupValues[1].contains("t=\"s\"")) shared.getOrNull(v?.toIntOrNull() ?: -1).orEmpty()
                    else v ?: Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1).orEmpty().xmlUnescape()
                }
            }.take(50000)
        }
        return DocumentReader.read(context, uri)
    }
    private fun zipEntry(bytes: ByteArray, wanted: String): String? {
        java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) { val entry = zip.nextEntry ?: break; if (entry.name == wanted) return zip.readBytes().toString(Charsets.UTF_8) }
        }
        return null
    }
    private fun String.xmlUnescape() = replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
}

internal object ExtendedWebSearch {
    fun search(query: String): String {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val c = (URL("https://html.duckduckgo.com/html/?q=" + encoded).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000; readTimeout = 20000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Chrome/120 Safari/537.36")
        }
        try {
            val html = c.inputStream.bufferedReader().use { it.readText() }
            val pattern = Regex("(?s)<a[^>]*class=\"result__a\"[^>]*href=\"(.*?)\"[^>]*>(.*?)</a>.*?<a[^>]*class=\"result__snippet\"[^>]*>(.*?)</a>")
            val results = pattern.findAll(html).take(8).mapIndexed { index, m ->
                val href = m.groupValues[1]
                val title = m.groupValues[2].replace(Regex("<[^>]+>"), "").htmlUnescape()
                val snippet = m.groupValues[3].replace(Regex("<[^>]+>"), "").htmlUnescape()
                (index + 1).toString() + ". " + title + "\n" + snippet + "\nИсточник: " + href
            }.toList()
            return results.joinToString("\n\n").ifBlank { "Поиск не вернул результатов. Попробуйте изменить запрос." }
        } finally { c.disconnect() }
    }
    private fun String.htmlUnescape() = replace("&amp;", "&").replace("&quot;", "\"").replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
}

internal object ChatBackup {
    fun export(context: Context): String {
        val root = JSONObject().put("format", "chatgpt-pro-backup-v1").put("projects", JSONArray())
        LocalChatStore.loadProjects(context).forEach { name ->
            val items = JSONArray()
            LocalChatStore.loadProjectMessages(context, name).forEach { m -> items.put(JSONObject().put("role", m.role).put("text", m.text).put("image", m.imageData ?: "")) }
            root.getJSONArray("projects").put(JSONObject().put("name", name).put("messages", items))
        }
        return root.toString(2)
    }
    fun import(context: Context, json: String): Int {
        val root = JSONObject(json)
        require(root.optString("format") == "chatgpt-pro-backup-v1") { "Неподдерживаемый формат резервной копии" }
        val array = root.getJSONArray("projects"); val names = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val p = array.getJSONObject(i); val name = p.getString("name").take(80); val a = p.getJSONArray("messages")
            val messages = (0 until a.length()).map { j ->
                val m = a.getJSONObject(j); ChatMessage(m.getString("role"), m.getString("text"), m.optString("image").takeIf { it.isNotBlank() })
            }
            LocalChatStore.saveProjectMessages(context, name, messages); names.add(name)
        }
        LocalChatStore.saveProjects(context, (LocalChatStore.loadProjects(context) + names).distinct())
        return names.size
    }
}

internal object ModelComparison {
    fun compare(freeKey: String, openAiKey: String, history: List<ChatMessage>, memory: String): String {
        val a = if (freeKey.isNotBlank()) runCatching { ProviderApi.ask(ProviderMode.FREE, freeKey, history, memory) }.fold({ it }, { "Ошибка Groq: " + it.message }) else "Не добавлен Groq API-ключ."
        val b = if (openAiKey.isNotBlank()) runCatching { ProviderApi.ask(ProviderMode.OPENAI, openAiKey, history, memory) }.fold({ it }, { "Ошибка OpenAI: " + it.message }) else "Не добавлен OpenAI API-ключ."
        return "СРАВНЕНИЕ ОТВЕТОВ\n\nGROQ (сторонняя модель):\n" + a + "\n\nOPENAI API:\n" + b
    }
}

internal object ImageEditor {
    fun edit(apiKey: String, imageBase64: String, prompt: String): String {
        val boundary = "----ChatGPTPro" + System.currentTimeMillis()
        val image = android.util.Base64.decode(imageBase64, android.util.Base64.DEFAULT)
        val c = (URL("https://api.openai.com/v1/images/edits").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; connectTimeout = 20000; readTimeout = 120000; doOutput = true
            setRequestProperty("Authorization", "Bearer " + apiKey); setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
        }
        try {
            c.outputStream.use { out ->
                fun field(name: String, value: String) { out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n").toByteArray()) }
                field("model", "gpt-image-1"); field("prompt", prompt)
                out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"image\"; filename=\"source.png\"\r\nContent-Type: image/png\r\n\r\n").toByteArray())
                out.write(image); out.write(("\r\n--" + boundary + "--\r\n").toByteArray())
            }
            val code = c.responseCode; val stream = if (code in 200..299) c.inputStream else c.errorStream
            val body = stream.bufferedReader().use { it.readText() }
            if (code !in 200..299) throw IllegalStateException(try { JSONObject(body).optJSONObject("error")?.optString("message") ?: "HTTP " + code } catch (_: Exception) { "HTTP " + code })
            return JSONObject(body).getJSONArray("data").getJSONObject(0).getString("b64_json")
        } finally { c.disconnect() }
    }
}

internal object ReminderScheduler {
    fun schedule(context: Context, title: String, delayMinutes: Int) {
        require(delayMinutes in 1..10080) { "Интервал должен быть от 1 минуты до 7 дней" }
        val intent = android.content.Intent(context, ReminderReceiver::class.java).putExtra("title", title)
        val pending = android.app.PendingIntent.getBroadcast(context, (System.currentTimeMillis() % Int.MAX_VALUE).toInt(), intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE)
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as android.app.AlarmManager
        alarm.setAndAllowWhileIdle(android.app.AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + delayMinutes * 60000L, pending)
    }
}
