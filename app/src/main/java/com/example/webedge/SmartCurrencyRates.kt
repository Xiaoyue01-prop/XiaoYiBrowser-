package com.example.webedge

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.math.BigDecimal
import java.net.URL
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection

/** Public exchange rates only. Never persist or send a selected amount, page or account. */
internal object SmartCurrencyRates {
    const val ATTRIBUTION = "https://www.exchangerate-api.com/"
    private const val ENDPOINT = "https://open.er-api.com/v6/latest/USD"
    private const val DAY = 86_400L
    private const val RETRY_SECONDS = 3600L
    private val lock = Mutex()

    data class Snapshot(val rates: Map<String, BigDecimal>, val updated: Long, val next: Long) {
        fun stale(now: Long = System.currentTimeMillis() / 1000L): Boolean = now >= minOf(next, updated + DAY + 3600L)
    }

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("smart_currency_rates", Context.MODE_PRIVATE)
    private fun now() = System.currentTimeMillis() / 1000L

    internal fun parse(raw: String, clock: Long = now()): Snapshot? = runCatching {
        val data = JSONObject(raw)
        require(data.getString("result") == "success" && data.getString("base_code") == "USD")
        val updated = data.getLong("time_last_update_unix")
        val next = data.getLong("time_next_update_unix")
        require(updated > 0 && updated <= clock + 300L && next > updated && next - updated <= 3 * DAY)
        val values = data.getJSONObject("rates")
        val rates = SmartCurrency.codes.mapNotNull { code ->
            values.optString(code).toBigDecimalOrNull()?.takeIf {
                it.signum() > 0 && it >= BigDecimal("0.000000001") && it <= BigDecimal("1000000000") && it.precision() <= 32 && it.scale() in -9..24
            }?.let { code to it }
        }.toMap()
        require(rates["USD"]?.compareTo(BigDecimal.ONE) == 0 && rates.containsKey("VND") && rates.containsKey("TWD"))
        Snapshot(rates, updated, next)
    }.getOrNull()

    suspend fun cached(c: Context): Snapshot? = withContext(Dispatchers.IO) {
        prefs(c).getString("snapshot", null)?.let { parse(it) }
    }

    suspend fun refresh(c: Context): Snapshot? = withContext(Dispatchers.IO) {
        lock.withLock {
            val p = prefs(c)
            val old = p.getString("snapshot", null)?.let { parse(it) }
            val current = now()
            if (old != null && !old.stale(current)) return@withLock old
            val last = p.getLong("attempt", 0L)
            if (current - last in 0 until RETRY_SECONDS) return@withLock old
            p.edit().putLong("attempt", current).apply()
            try {
                val connection = URL(ENDPOINT).openConnection() as HttpsURLConnection
                val raw = try {
                    connection.instanceFollowRedirects = false
                    connection.connectTimeout = 7000
                    connection.readTimeout = 7000
                    connection.useCaches = false
                    connection.setRequestProperty("Accept", "application/json")
                    check(connection.responseCode == 200)
                    connection.inputStream.use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(4096)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            check(output.size() + count <= 65536)
                            output.write(buffer, 0, count)
                        }
                        output.toString("UTF-8")
                    }
                } finally { connection.disconnect() }
                val fresh = parse(raw) ?: return@withLock old
                if (old != null && fresh.updated < old.updated) return@withLock old
                p.edit().putString("snapshot", raw).apply()
                fresh
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { old }
        }
    }

    /** Opt in to daily refresh only after the first explicit currency conversion. */
    suspend fun schedule(c: Context) = withContext(Dispatchers.IO) {
        try {
            val request = PeriodicWorkRequestBuilder<SmartCurrencyWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(24, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(c.applicationContext).enqueueUniquePeriodicWork(
                "summit-smart-currency-daily", ExistingPeriodicWorkPolicy.KEEP, request)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* foreground refresh is still available */ }
    }
}

class SmartCurrencyWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        SmartCurrencyRates.refresh(applicationContext)
        // Foreground use can retry after the cooldown; periodic work remains scheduled.
        return Result.success()
    }
}
