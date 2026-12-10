package br.rabelo.meutreino

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.health.services.client.HealthServices
import androidx.health.services.client.MeasureCallback
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataPointContainer
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.DeltaDataType
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import kotlinx.coroutines.flow.MutableStateFlow

/** Batimentos durante o treino (para guardar a média, o máximo e o valor em cada série). */
object HeartRate {
    val current = MutableStateFlow<Int?>(null)
    private var sum = 0L
    private var count = 0
    var max = 0
        private set

    fun reset() { sum = 0; count = 0; max = 0; current.value = null }
    fun add(bpm: Int) {
        if (bpm <= 0) return
        current.value = bpm
        sum += bpm; count++
        if (bpm > max) max = bpm
    }
    fun avg(): Int? = if (count == 0) null else (sum / count).toInt()
}

/**
 * Serviço em primeiro plano enquanto o treino está aberto:
 * lê os batimentos e mostra o treino como "atividade em andamento" no mostrador.
 */
class WorkoutService : Service() {
    companion object {
        const val CHANNEL = "treino"
        private const val NOTIF_ID = 3

        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, WorkoutService::class.java)) } catch (e: Exception) { }
        }
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, WorkoutService::class.java)) }
    }

    private var registered = false
    private val callback = object : MeasureCallback {
        override fun onAvailabilityChanged(dataType: DeltaDataType<*, *>, availability: Availability) {}
        override fun onDataReceived(data: DataPointContainer) {
            data.getData(DataType.HEART_RATE_BPM).lastOrNull()?.let { HeartRate.add(it.value.toInt()) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Timers.ensureChannels(this)
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Meu Treino")
            .setContentText("Treino em andamento")
            .setOngoing(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
        val ongoing = OngoingActivity.Builder(applicationContext, NOTIF_ID, builder)
            .setStaticIcon(R.drawable.ic_stat)
            .setTouchIntent(open)
            .setStatus(Status.Builder().addTemplate("Treino em andamento").build())
            .build()
        ongoing.apply(applicationContext)
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        if (!registered) {
            try {
                HealthServices.getClient(this).measureClient.registerMeasureCallback(DataType.HEART_RATE_BPM, callback)
                registered = true
            } catch (e: Exception) { }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        if (registered) {
            try { HealthServices.getClient(this).measureClient.unregisterMeasureCallbackAsync(DataType.HEART_RATE_BPM, callback) } catch (e: Exception) { }
            registered = false
        }
        super.onDestroy()
    }
}
