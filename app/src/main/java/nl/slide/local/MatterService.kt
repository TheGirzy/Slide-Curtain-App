package nl.slide.local

import android.app.*
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.IBinder
import android.util.Base64
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import chip.appserver.ChipAppServer
import chip.appserver.ChipAppServerDelegate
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
    val qrPayload by MatterService.qrPayload.collectAsState()
    var launchError by remember { mutableStateOf(false) }
    var enlarged by remember { mutableStateOf(false) }
    Text("Choose the curtain this phone will host.")
    motors.forEach { motor ->
        FilterChip(selected == motor.id, { selected = motor.id }, label = { Text(motor.name) },
            enabled = !running && (store.getString("matterMotor", null)?.let { it == motor.id } ?: true))
    }
    Text(message)
    if (code.isNotEmpty()) SelectionContainer { Text(code) }
    if (qrPayload.isNotEmpty()) {
        val modules = remember(qrPayload) { MatterQr.encode(qrPayload) }
        PairingQr(modules, Modifier.size(216.dp))
        TextButton({ enlarged = true }) { Text("Enlarge QR code") }
        if (enlarged) AlertDialog(onDismissRequest = { enlarged = false },
            text = { PairingQr(modules, Modifier.size(300.dp)) },
            confirmButton = { TextButton({ enlarged = false }) { Text("Done") } })
        OutlinedButton({
            val intent = Intent("com.google.android.gms.home.matter.ACTION_START_COMMISSIONING")
                .putExtra("com.google.android.gms.home.matter.EXTRA_ONBOARDING_PAYLOAD", qrPayload)
            launchError = try { context.startActivity(intent); false }
            catch (_: ActivityNotFoundException) { true }
        }) { Text("Add to Google Home") }
        if (launchError) Text("Open Google Home and scan the code from another phone.")
    }
    val intent = Intent(context, MatterService::class.java)
    if (running) Button({ context.stopService(intent) }) { Text("Stop Matter") }
    else Button({
        store.edit().putString("matterMotor", selected).apply()
        context.startForegroundService(intent)
    }, enabled = motors.any { it.id == selected }) { Text("Start Matter") }
}

@Composable
private fun PairingQr(modules: Array<BooleanArray>, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "Matter pairing QR code" }) {
        drawRect(Color.White)
        val pixel = (minOf(size.width, size.height) / (modules.size + 8)).toInt().coerceAtLeast(1).toFloat()
        val left = ((size.width - modules.size * pixel) / 2).toInt().toFloat()
        val top = ((size.height - modules.size * pixel) / 2).toInt().toFloat()
        modules.forEachIndexed { y, row ->
            row.forEachIndexed { x, dark ->
                if (dark) drawRect(Color.Black, Offset(left + x * pixel, top + y * pixel), Size(pixel, pixel))
            }
        }
    }
}

class MatterService : Service() {
    companion object {
        private const val vendorId = 0xfff1
        private const val productId = 0x8001
        internal val running = MutableStateFlow(false)
        internal val message = MutableStateFlow("Stopped")
        internal val code = MutableStateFlow("")
        internal val qrPayload = MutableStateFlow("")
        private val serial = Dispatchers.IO.limitedParallelism(1)
    }
    private val worker = CoroutineScope(SupervisorJob() + serial)
    private var server: ChipAppServer? = null
    private var platform: AndroidChipPlatform? = null
    private var multicast: WifiManager.MulticastLock? = null
    private var discovery: MatterWifiDiscovery? = null
    private val commissioning = MutableStateFlow<String?>(null)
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
                discovery?.restoreNetworkBinding()
                code.value = ""
                qrPayload.value = ""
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
        val pin = generateSequence {
            random.nextInt(99999998).toLong() + 1
        }.first { value ->
            value !in setOf(12345678L, 87654321L) && value.toString().padStart(8, '0').toSet().size > 1
        }
        val discriminator = random.nextInt(4096)
        val salt = ByteArray(32).also(random::nextBytes)
        val payload = OnboardingPayload(0, vendorId, productId, 0,
            mutableSetOf(DiscoveryCapability.ON_NETWORK), discriminator, pin)

        val wifi = applicationContext.getSystemService(WifiManager::class.java)!!
        multicast = wifi.createMulticastLock("slide-matter").also { it.acquire() }
        val accessory = DeviceApp()
        val configuration = object : PreferencesConfigurationManager(applicationContext) {
            override fun readConfigValueLong(namespace: String?, name: String?): Long {
                if (namespace == ConfigurationManager.kConfigNamespace_ChipFactory) {
                    if (name == ConfigurationManager.kConfigKey_ProductId) return productId.toLong()
                    if (name == ConfigurationManager.kConfigKey_DeviceTypeId) return 514
                }
                return super.readConfigValueLong(namespace, name)
            }
        }
        val resolver = MatterWifiDiscovery(applicationContext).also { discovery = it }
        check(resolver.bindToWifi()) { "Connect this phone to Wi-Fi before starting Matter" }
        platform = AndroidChipPlatform(AndroidBleManager(), AndroidNfcCommissioningManager(),
            PreferencesKeyValueStoreManager(applicationContext), configuration,
            resolver, NsdManagerServiceBrowser(applicationContext),
            ChipMdnsCallbackImpl(), DiagnosticDataProviderImpl(applicationContext))
        check(platform!!.updateCommissionableDataProviderData(null, Base64.encodeToString(salt, Base64.NO_WRAP),
            1000, pin, discriminator)) { "Matter setup credentials rejected" }
        accessory.preServerInit()
        server = ChipAppServer()
        check(server!!.startAppWithDelegate(object : ChipAppServerDelegate {
            override fun onCommissioningWindowOpened() { commissioning.value = null }
            override fun onCommissioningWindowClosed() { commissioning.value = "Pairing window closed" }
            override fun onCommissioningSessionEstablishmentStarted() { commissioning.value = "Pairing connection received" }
            override fun onCommissioningSessionEstablishmentError(error: Int) { commissioning.value = "Matter connection error ($error)" }
            override fun onCommissioningSessionStarted() { commissioning.value = "Pairing code accepted" }
            override fun onCommissioningSessionStopped() { commissioning.value = "Pairing session ended" }
        })) { "Matter server did not start" }
        MatterNative.attach()
        val parser = OnboardingPayloadParser()
        val manualCode = parser.getManualPairingCodeFromPayload(payload)
        val qrCode = parser.getQrCodeFromPayload(payload)
        val decodedQr = parser.parseQrCode(qrCode)
        val decodedManual = parser.parseManualPairingCode(manualCode)
        check(decodedQr.vendorId == vendorId && decodedQr.productId == productId &&
            decodedQr.getLongDiscriminatorValue() == discriminator && decodedQr.setupPinCode == pin &&
            DiscoveryCapability.ON_NETWORK in decodedQr.discoveryCapabilities &&
            decodedManual.getShortDiscriminatorValue() == discriminator ushr 8 && decodedManual.setupPinCode == pin) {
            "Matter setup code validation failed"
        }
        val curtain = MatterCurtain(motor)
        var nextRead = 0L
        while (currentCoroutineContext().isActive) {
            val command = MatterNative.take()
            if (command >= -1) {
                runCatching { if (command == -1) curtain.stop() else curtain.moveToLift(command) }
                    .onFailure { android.util.Log.w("SlideMatter", "Curtain command failed", it) }
            }
            val now = android.os.SystemClock.elapsedRealtime()
            if (now >= nextRead || command >= -1) {
                val lift = runCatching { curtain.currentLift() }.getOrDefault(-1)
                MatterNative.report(lift)
                val published = resolver.setupIdentity
                val matches = published == "$vendorId+$productId:$discriminator" || published == "null:$discriminator"
                val stage = commissioning.value ?: when {
                    published != null && !matches -> "Wi-Fi advertises a different setup identity ($published)"
                    else -> resolver.commissioningStatus
                }
                if (matches || !resolver.supportsScopedAdvertisements()) {
                    code.value = manualCode
                    qrPayload.value = qrCode
                } else {
                    code.value = ""
                    qrPayload.value = ""
                }
                message.value = if (lift >= 0) "Matter running: $stage" else "Matter running: $stage. Curtain unreachable."
                nextRead = now + 1500
            }
            delay(100)
        }
    }
}
