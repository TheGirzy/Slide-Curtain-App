package nl.slide.local

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

internal fun motorStore(app: android.content.Context) = EncryptedSharedPreferences.create(app, "motors",
        MasterKey.Builder(app).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM)
internal fun savedMotors(store: android.content.SharedPreferences): List<Motor> {
    val rows = JSONArray(store.getString("list", "[]"))
    return List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        Motor(row.getString("ip"), row.getString("code"), row.getString("name"),
            row.getString("id"), row.getString("mount"), row.getBoolean("invert"))
    }
}

class Curtains(app: Application) : AndroidViewModel(app) {
    private val store = motorStore(app)
    val motors = mutableStateListOf<Motor>()
    val positions = mutableStateMapOf<String, Double>()
    val errors = mutableStateMapOf<String, String>()
    val actions = mutableStateMapOf<String, String>()
    private val locks = mutableMapOf<String, Mutex>()
    private fun lock(m: Motor) = locks.getOrPut(m.id) { Mutex() }

    init { motors.addAll(savedMotors(store)) }

    fun save(m: Motor) {
        val index = motors.indexOfFirst { it.id == m.id }
        if (index >= 0) motors[index] = m else motors.add(m)
        val rows = JSONArray()
        motors.forEach { rows.put(JSONObject().put("ip", it.ip).put("code", it.code)
            .put("name", it.name).put("id", it.id).put("mount", it.mounting).put("invert", it.inverted)) }
        store.edit().putString("list", rows.toString()).apply()
    }

    suspend fun add(m: Motor): Motor {
        val (id, raw) = withContext(Dispatchers.IO) { SlideApi.info(m) }
        val existing = motors.find { it.id == id }
        val result = m.copy(id = id, inverted = existing?.inverted ?: false,
            mounting = existing?.mounting ?: m.mounting)
        save(result)
        positions[id] = raw
        return result
    }

    suspend fun poll() {
        while (true) {
            coroutineScope {
                motors.toList().forEach { m -> launch {
                    lock(m).withLock {
                        try {
                            positions[m.id] = withContext(Dispatchers.IO) { SlideApi.info(m).second }
                            errors.remove(m.id)
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) {
                            positions.remove(m.id)
                            errors[m.id] = e.localizedMessage ?: "Offline"
                        }
                    }
                } }
            }
            delay(1500)
        }
    }

    fun command(m: Motor, method: String, open: Double? = null) {
        viewModelScope.launch {
            lock(m).withLock {
                try {
                    withContext(Dispatchers.IO) {
                        SlideApi.info(m)
                        val body = open?.let { JSONObject().put("pos", m.convert(it)) }
                        SlideApi.request(m, method, body)
                    }
                    actions[m.id] = if (method == "Calibrate") "Calibration requested" else ""
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { actions[m.id] = e.localizedMessage ?: "Command failed" }
            }
        }
    }
}
