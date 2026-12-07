package nl.slide.local

import android.app.*
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import kotlin.math.roundToInt

private fun validOrigin(value: String) = runCatching {
    val uri = URI(value)
    uri.scheme == "https" && !uri.host.isNullOrEmpty() && uri.userInfo == null &&
        uri.path.isNullOrEmpty() && uri.query == null && uri.fragment == null
}.getOrDefault(false)

@Composable
fun RelaySettings() {
    val context = LocalContext.current
    val store = remember { motorStore(context.applicationContext) }
    var origin by remember { mutableStateOf(store.getString("origin", "").orEmpty()) }
    var key by remember { mutableStateOf(store.getString("phoneKey", "").orEmpty()) }
    val status by RelayService.status.collectAsState()
    val active by RelayService.active.collectAsState()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    OutlinedTextField(origin,{origin=it},singleLine=true,enabled=!active,label={Text("Relay HTTPS address")})
    OutlinedTextField(key,{key=it},singleLine=true,enabled=!active,label={Text("This phone’s relay key")},
        visualTransformation=PasswordVisualTransformation())
    Text(status)
    if (active) Button(onClick={
        context.stopService(Intent(context,RelayService::class.java))
    }) { Text("Stop relay") }
    else Button(enabled=validOrigin(origin.trim().trimEnd('/')) && key.trim().length >= 32,onClick={
        store.edit().putString("origin",origin.trim().trimEnd('/')).putString("phoneKey",key.trim()).apply()
        permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        context.startForegroundService(Intent(context,RelayService::class.java))
    }) { Text("Start relay") }
}

class RelayService : Service() {
    companion object {
        val status = MutableStateFlow("Stopped")
        val active = MutableStateFlow(false)
    }
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loop: Job? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags:Int, startId:Int):Int {
        val notifications = getSystemService(NotificationManager::class.java)!!
        notifications.createNotificationChannel(NotificationChannel("slideRelay","Google Home relay",NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(37,Notification.Builder(this,"slideRelay").setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Slide Local").setContentText("Google Home relay enabled").setContentIntent(open).setOngoing(true).build())
        active.value = true
        if (loop == null) loop = worker.launch { runRelay() }
        return START_STICKY
    }
    override fun onDestroy() {
        worker.cancel()
        active.value = false
        status.value = "Stopped"
        super.onDestroy()
    }
    private fun post(origin:String,key:String,path:String,data:JSONObject):JSONObject {
        require(validOrigin(origin))
        val c = URL(origin + path).openConnection() as HttpsURLConnection
        try {
            c.instanceFollowRedirects=false
            c.requestMethod="POST"
            c.doOutput=true
            c.connectTimeout=3000
            c.readTimeout=3500
            c.setRequestProperty("Authorization","Bearer $key")
            c.setRequestProperty("Content-Type","application/json")
            c.outputStream.use { it.write(data.toString().toByteArray()) }
            check(c.responseCode==200) { "Relay HTTP ${c.responseCode}" }
            return c.inputStream.bufferedReader().use { JSONObject(it.readText()) }
        } finally { c.disconnect() }
    }
    private suspend fun runRelay() {
        val store = motorStore(applicationContext)
        val network = getSystemService(ConnectivityManager::class.java)!!
        while (currentCoroutineContext().isActive) {
            var sleep = 1500L
            try {
                val wifi = network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
                if (!wifi) {
                    status.value = "Waiting for Wi-Fi"
                    delay(5000)
                    continue
                }
                val motors = savedMotors(store)
                val reports = coroutineScope { motors.map { m -> async {
                    runCatching { val raw = SlideApi.info(m).second
                        JSONObject().put("id",m.id).put("name",m.name).put("percent",(100*m.convert(raw)).roundToInt())
                    }.getOrNull()
                } }.awaitAll().filterNotNull() }
                val origin = store.getString("origin","").orEmpty()
                val key = store.getString("phoneKey","").orEmpty()
                val start = SystemClock.elapsedRealtime()
                val job = post(origin,key,"/phone/poll",JSONObject().put("devices",JSONArray(reports)))
                currentCoroutineContext().ensureActive()
                status.value = "Connected · ${reports.size} reachable"
                if (job.has("key")) {
                    val ok = runCatching {
                        val motor = motors.first { it.id==job.getString("device") }
                        SlideApi.info(motor)
                        currentCoroutineContext().ensureActive()
                        check(SystemClock.elapsedRealtime()-start < job.getLong("ttl"))
                        if (job.optBoolean("stop")) SlideApi.request(motor,"Stop")
                        else {
                            val percent = job.getInt("percent")
                            require(percent in 0..100)
                            SlideApi.request(motor,"SetPos",JSONObject().put("pos",motor.convert(percent/100.0)))
                        }
                    }.isSuccess
                    post(origin,key,"/phone/ack",JSONObject().put("key",job.getString("key")).put("ok",ok))
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status.value=e.localizedMessage ?: "Relay unavailable"; sleep=5000 }
            delay(sleep)
        }
    }
}
