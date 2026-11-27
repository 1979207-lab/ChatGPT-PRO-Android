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
