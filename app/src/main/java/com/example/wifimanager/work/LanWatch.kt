package com.example.wifimanager.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.example.wifimanager.MainActivity
import com.example.wifimanager.model.LanDevice
import com.example.wifimanager.scan.LanScanner
import com.example.wifimanager.scan.NetTools
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class KnownDevice(
    val key: String, val label: String, val ip: String, val vendor: String?,
    val firstSeen: Long, val lastSeen: Long, val trusted: Boolean
)

/** Zoznam zariadení zo skenov na pozadí + zoznam dôveryhodných (SharedPreferences). */
class LanWatchStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("lanwatch", Context.MODE_PRIVATE)

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }
    var intervalMin: Int
        get() = prefs.getInt("interval", 30)
        set(v) { prefs.edit().putInt("interval", v).apply() }
    var baselineDone: Boolean
        get() = prefs.getBoolean("baseline", false)
        set(v) { prefs.edit().putBoolean("baseline", v).apply() }

    fun load(): List<KnownDevice> = runCatching {
        val a = JSONArray(prefs.getString("known", "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            KnownDevice(o.getString("k"), o.getString("l"), o.getString("i"), o.optString("v").ifBlank { null },
                o.getLong("f"), o.getLong("s"), o.getBoolean("t"))
        }
    }.getOrDefault(emptyList())

    fun save(list: List<KnownDevice>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("k", it.key).put("l", it.label).put("i", it.ip).put("v", it.vendor ?: "")
            .put("f", it.firstSeen).put("s", it.lastSeen).put("t", it.trusted)) }
        prefs.edit().putString("known", a.toString()).apply()
    }

    fun setTrusted(key: String, trusted: Boolean) = save(load().map { if (it.key == key) it.copy(trusted = trusted) else it })
    fun forget(key: String) = save(load().filterNot { it.key == key })
    fun clear() { prefs.edit().remove("known").putBoolean("baseline", false).apply() }
}

object LanWatch {
    const val NAME = "lan-watch"
    private const val CHANNEL = "lanwatch"

    fun key(d: LanDevice) = d.mac ?: d.hostname?.let { "name:$it" } ?: "ip:${d.ip}"

    fun schedule(ctx: Context, minutes: Int) {
        val req = PeriodicWorkRequestBuilder<LanWatchWorker>(minutes.coerceAtLeast(15).toLong(), TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build()).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(NAME) }

    fun runNow(ctx: Context) {
        WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<LanWatchWorker>().build())
    }

    fun notify(ctx: Context, fresh: List<KnownDevice>) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Strážca siete", NotificationManager.IMPORTANCE_DEFAULT))
        val pi = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val text = fresh.take(3).joinToString(", ") { "${it.label} (${it.ip})" } + if (fresh.size > 3) " a ďalšie" else ""
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(if (fresh.size == 1) "Nové zariadenie v sieti" else "Nové zariadenia v sieti (${fresh.size})")
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi).setAutoCancel(true).build()
        NotificationManagerCompat.from(ctx).notify(4711, n)
    }
}

class LanWatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (NetTools.ownIp(ctx) == null) return Result.success()
        var last = emptyList<LanDevice>()
        try { LanScanner(ctx).scan(null, null, 24) { d, _ -> last = d } } catch (e: Exception) { return Result.retry() }
        if (last.isEmpty()) return Result.success()

        val store = LanWatchStore(ctx)
        val known = store.load().associateBy { it.key }.toMutableMap()
        val now = System.currentTimeMillis()
        val fresh = mutableListOf<KnownDevice>()
        val baseline = !store.baselineDone
        last.filterNot { it.isSelf }.forEach { d ->
            val k = LanWatch.key(d)
            val label = d.hostname ?: d.vendor ?: d.kind.second
            val old = known[k]
            if (old == null) {
                val nd = KnownDevice(k, label, d.ip, d.vendor, now, now, trusted = baseline)
                known[k] = nd
                if (!baseline) fresh += nd
            } else known[k] = old.copy(ip = d.ip, lastSeen = now, label = if (old.label.startsWith("Zariadenie")) label else old.label)
        }
        store.save(known.values.sortedByDescending { it.lastSeen })
        store.baselineDone = true
        if (fresh.isNotEmpty()) LanWatch.notify(ctx, fresh)
        return Result.success()
    }
}
