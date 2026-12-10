package br.rabelo.meutreino

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * Fim do descanso (ou da série por tempo) agendado com alarme exato:
 * vibra no pulso na hora certa mesmo com a tela apagada.
 */
object Timers {
    private const val REQ = 42
    const val CHANNEL_ALERT = "alerta"
    const val NOTIF_ALERT = 7

    fun schedule(ctx: Context, atMillis: Long, title: String, text: String) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = pending(ctx, title, text)
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
    }

    fun cancel(ctx: Context) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pending(ctx, "", ""))
    }

    private fun pending(ctx: Context, title: String, text: String): PendingIntent {
        val i = Intent(ctx, TimerReceiver::class.java).putExtra("title", title).putExtra("text", text)
        return PendingIntent.getBroadcast(ctx, REQ, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    fun vibrate(ctx: Context, long: Boolean) {
        val v: Vibrator = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        val effect = if (long) VibrationEffect.createWaveform(longArrayOf(0, 450, 150, 450, 150, 700), -1)
        else VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE)
        v.vibrate(effect)
    }

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ALERT, "Fim do descanso", NotificationManager.IMPORTANCE_HIGH).apply {
            enableVibration(false) // a vibração é feita pelo app
        })
        nm.createNotificationChannel(NotificationChannel(WorkoutService.CHANNEL, "Treino em andamento", NotificationManager.IMPORTANCE_LOW))
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        Timers.vibrate(ctx, long = true)
        Timers.ensureChannels(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, Timers.CHANNEL_ALERT)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(intent.getStringExtra("title") ?: "Fim do descanso")
            .setContentText(intent.getStringExtra("text") ?: "")
            .setContentIntent(open)
            .setFullScreenIntent(open, true)
            .setAutoCancel(true)
            .setTimeoutAfter(15000)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .build()
        try { NotificationManagerCompat.from(ctx).notify(Timers.NOTIF_ALERT, n) } catch (e: SecurityException) { }
    }
}
