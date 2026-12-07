package nl.slide.local

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private val vm: Curtains by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { vm.poll() } }
        setContent {
            val scheme = if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { App(vm) }
            }
        }
    }
}

@Composable
private fun Help(message: String) {
    var visible by remember { mutableStateOf(false) }
    TextButton(onClick = { visible = true }, modifier = Modifier.semantics { contentDescription = "Help" }) { Text("?") }
    if (visible) AlertDialog(onDismissRequest = { visible = false }, text = { Text(message) },
        confirmButton = { TextButton(onClick = { visible = false }) { Text("Got it") } })
}

@Composable
private fun App(vm: Curtains) {
    var page by rememberSaveable { mutableStateOf("home") }
    var selected by rememberSaveable { mutableStateOf("") }
    val m = vm.motors.find { it.id == selected }
    BackHandler(page != "home") { page = "home" }
    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (page != "home") TextButton(onClick = { page = "home" }) { Text("Back") }
            Text(when(page) { "add" -> "Add curtain"; "setup" -> "Mount & calibrate"; "relay" -> "Google Home (Matter)"; else -> "Curtains" },
                style = MaterialTheme.typography.headlineMedium)
        }
        if (page == "relay") { MatterSettings(vm.motors) } else if (page == "add") {
            Add(vm) { selected = it.id; page = "setup" }
        } else if (page == "setup" && m != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Panels gather at")
                Help("Choose where the fabric stacks when open. Center means two panels meet in the middle and stack at opposite ends. This setting changes the preview on this phone.")
            }
            Row { listOf("Left","Center","Right").forEach { side ->
                FilterChip(selected = m.mounting == side, onClick = { vm.save(m.copy(mounting = side)) },
                    label = { Text(side) })
            } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Invert direction")
                Switch(checked = m.inverted, onCheckedChange = { vm.save(m.copy(inverted = it)) })
                Help("If Open physically closes this curtain, enable inversion. Use the same setting on other phones and in Home Assistant.")
            }
            var confirm by remember { mutableStateOf(false) }
            Row { Button(onClick = { confirm = true }) { Text("Calibrate travel") }
                Help("The motor learns its travel limits. Keep the track clear and watch the full cycle. When movement ends, test Open and Close.") }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Start calibration?") },
                text = { Text("The curtain will move. Check that the track is clear.") },
                confirmButton = { TextButton(onClick = { confirm = false; vm.command(m,"Calibrate") }) { Text("Start") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
            MotorCard(vm,m,null)
            Button(onClick = { page = "home" }) { Text("Done") }
        } else {
            if (vm.motors.size > 1) {
                Text("All curtains")
                Controls { method, target -> vm.motors.toList().forEach { vm.command(it,method,target) } }
            }
            vm.motors.forEach { device -> key(device.id) {
                MotorCard(vm,device) { selected = device.id; page = "setup" }
            } }
            Button(onClick = { page = "add" }) { Text("+  Add curtain") }
            OutlinedButton(onClick = { page = "relay" }) { Text("Google Home (Matter)") }
        }
    }
}

@Composable
private fun Add(vm: Curtains, done: (Motor) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var ip by rememberSaveable { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    OutlinedTextField(name,{name=it},singleLine=true,label={Text("Room or name")})
    Discovery { ip = it }
    OutlinedTextField(ip,{ip=it},singleLine=true,label={Text("Motor IP address")})
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Find motor")
        Help("Open the router’s connected-device list. Look for Slide or Espressif. On a paired motor, two short reset presses toggle local mode. Five quick flashes means local mode is on.")
    }
    OutlinedTextField(code,{code=it},singleLine=true,label={Text("Device code (if required)")},
        visualTransformation = PasswordVisualTransformation())
    Button(enabled = !busy && ip.isNotBlank() && name.isNotBlank(), onClick = {
        busy = true
        scope.launch {
            try { done(vm.add(Motor(ip.trim(),code.trim(),name.trim()))) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.localizedMessage ?: "Connection failed" }
            finally { busy = false }
        }
    }) { Text(if (busy) "Connecting…" else "Connect") }
    if (error.isNotEmpty()) Text(error)
}

@Composable
private fun Controls(send: (String, Double?) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = { send("SetPos",1.0) }) { Text("Open") }
        Button(onClick = { send("Stop",null) }) { Text("Stop") }
        OutlinedButton(onClick = { send("SetPos",0.0) }) { Text("Close") }
    }
}

@Composable
private fun MotorCard(vm: Curtains, m: Motor, configure: (() -> Unit)?) {
    val position = vm.positions[m.id]?.let { m.convert(it).toFloat() }
    var drag by remember(m.id,m.inverted) { mutableStateOf<Float?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m.name,Modifier.weight(1f),style=MaterialTheme.typography.titleLarge)
                if (configure != null) TextButton(onClick = configure) { Text("Setup") }
            }
            if (position != null) {
                val shown = drag ?: position
                val fabricColor = MaterialTheme.colorScheme.primary
                val windowColor = MaterialTheme.colorScheme.surfaceVariant
                Canvas(Modifier.fillMaxWidth().height(62.dp)) {
                    val fabric = size.width * (1f - shown)
                    val left = when(m.mounting) { "Left" -> fabric; "Right" -> 0f; else -> fabric/2 }
                    val right = fabric - left
                    val color = fabricColor
                    drawRect(windowColor)
                    drawRect(color,size=Size(left, size.height))
                    drawRect(color,Offset(size.width-right,0f),Size(right,size.height))
                }
                Text("${(shown*100).roundToInt()}% open")
                Slider(value = shown,onValueChange = { drag = it },onValueChangeFinished = {
                    drag?.let { vm.command(m,"SetPos",it.toDouble()) }; drag = null
                },modifier=Modifier.semantics { contentDescription = "Percent open" })
            } else {
                LaunchedEffect(Unit) { drag = null }
                Text(vm.errors[m.id] ?: "Reading position…")
            }
            Controls { method,target -> vm.command(m,method,target) }
            vm.actions[m.id]?.takeIf { it.isNotBlank() }?.let { Text(it) }
        }
    }
}

