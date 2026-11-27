package com.lab.chatgptpro

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel("chat_reminders", "Напоминания", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val title = intent.getStringExtra("title")?.takeIf { it.isNotBlank() } ?: "Напоминание"
        val notification = NotificationCompat.Builder(context, "chat_reminders")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("ChatGPT PRO")
            .setContentText(title)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification) }
    }
}
