package nl.slide.local

import android.app.*
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.util.Base64
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.selection.SelectionContainer
import chip.appserver.ChipAppServer
import chip.platform.*
import com.matter.virtual.device.app.DeviceApp
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import matter.onboardingpayload.*
import java.security.SecureRandom

internal object MatterNative {
    external fun attach()
    external fun take(): Int
    external fun report(value: Int)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MatterSettings(motors: List<Motor>) {
    val context = LocalContext.current
    val store = remember { motorStore(context.applicationContext) }
    var selected by remember { mutableStateOf(store.getString("matterMotor", null)) }
    val running by MatterService.running.collectAsState()
    val message by MatterService.message.collectAsState()
    val code by MatterService.code.collectAsState()
    Text("Choose the curtain this phone will host.")
    motors.forEach { motor ->
        FilterChip(selected == motor.id, { selected = motor.id }, label = { Text(motor.name) },
            enabled = !running && (store.getString("matterMotor", null)?.let { it == motor.id } ?: true))
    }
    Text(message)
    if (code.isNotEmpty()) SelectionContainer { Text(code) }
    val intent = Intent(context, MatterService::class.java)
    if (running) Button({ context.stopService(intent) }) { Text("Stop Matter") }
    else Button({
        store.edit().putString("matterMotor", selected).apply()
        context.startForegroundService(intent)
    }, enabled = motors.any { it.id == selected }) { Text("Start Matter") }
}

class MatterService : Service() {
    companion object {
        internal val running = MutableStateFlow(false)
        internal val message = MutableStateFlow("Stopped")
        internal val code = MutableStateFlow("")
        private val serial = Dispatchers.IO.limitedParallelism(1)
    }
    private val worker = CoroutineScope(SupervisorJob() + serial)
    private var server: ChipAppServer? = null
    private var platform: AndroidChipPlatform? = null
    private var multicast: WifiManager.MulticastLock? = null
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)!!
        manager.createNotificationChannel(NotificationChannel("matter", "Matter curtain", NotificationManager.IMPORTANCE_LOW))
        val screen = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(38, Notification.Builder(this,"matter").setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("Slide Local Matter").setContentIntent(screen).setOngoing(true).build())
        if (!running.value) {
            running.value = true
            worker.launch {
                try { runAccessory() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { message.value = e.localizedMessage ?: "Matter stopped"; stopSelf() }
                catch (_: LinkageError) { message.value = "Matter library could not start"; stopSelf() }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        worker.cancel()
        CoroutineScope(serial).launch {
            try { server?.stopApp() }
            finally {
                multicast?.release()
                code.value = ""
                if (running.value && !message.value.startsWith("Matter library")) {
                    if (message.value == "Starting…" || message.value.startsWith("Matter running")) message.value = "Stopped"
                }
                running.value = false
            }
        }
        super.onDestroy()
    }

    private suspend fun runAccessory() {
        message.value = "Starting…"
        val store = motorStore(applicationContext)
        val motorId = store.getString("matterMotor", null)
        val motor = savedMotors(store).first { it.id == motorId }
        val random = SecureRandom()
        val pin = store.getLong("matterPin", 0).takeIf { it > 0 } ?: generateSequence {
            random.nextInt(99999998).toLong() + 1
        }.first { value ->
            value !in setOf(12345678L, 87654321L) && value.toString().padStart(8, '0').toSet().size > 1
        }
        val discriminator = store.getInt("matterDiscriminator", -1).takeIf { it >= 0 } ?: random.nextInt(4096)
        store.edit().putLong("matterPin", pin).putInt("matterDiscriminator", discriminator).commit()
        val salt = ByteArray(32).also(random::nextBytes)
        val payload = OnboardingPayload(vendorId = 0xfff1, productId = 0x8003,
            discoveryCapabilities = mutableSetOf(DiscoveryCapability.ON_NETWORK),
            discriminator = discriminator, setupPinCode = pin)

        val wifi = applicationContext.getSystemService(WifiManager::class.java)!!
        multicast = wifi.createMulticastLock("slide-matter").also { it.acquire() }
        val accessory = DeviceApp()
        val configuration = object : PreferencesConfigurationManager(applicationContext) {
            override fun readConfigValueLong(namespace: String?, name: String?): Long {
                if (namespace == ConfigurationManager.kConfigNamespace_ChipFactory) {
                    if (name == ConfigurationManager.kConfigKey_DeviceTypeId) return 514
                }
                return super.readConfigValueLong(namespace, name)
            }
        }
        platform = AndroidChipPlatform(AndroidBleManager(), AndroidNfcCommissioningManager(),
            PreferencesKeyValueStoreManager(applicationContext), configuration,
            NsdManagerServiceResolver(applicationContext), NsdManagerServiceBrowser(applicationContext),
            ChipMdnsCallbackImpl(), DiagnosticDataProviderImpl(applicationContext))
        check(platform!!.updateCommissionableDataProviderData(null, Base64.encodeToString(salt, Base64.NO_WRAP),
            1000, pin, discriminator)) { "Matter setup credentials rejected" }
        accessory.preServerInit()
        server = ChipAppServer()
        check(server!!.startApp()) { "Matter server did not start" }
        accessory.postServerInit(514)
        MatterNative.attach()
        code.value = OnboardingPayloadParser().getManualPairingCodeFromPayload(payload)
        val curtain = MatterCurtain(motor)
        var nextRead = 0L
        while (currentCoroutineContext().isActive) {
            val command = MatterNative.take()
            if (command >= -1) runCatching { if (command == -1) curtain.stop() else curtain.moveToLift(command) }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= nextRead || command >= -1) {
                val lift = runCatching { curtain.currentLift() }.getOrDefault(-1)
                MatterNative.report(lift)
                message.value = if (lift >= 0) "Matter running" else "Matter running · curtain unreachable"
                nextRead = now + 1500
            }
            delay(100)
        }
    }
}
