package com.itsyourap.rustone

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.activity.result.contract.ActivityResultContracts
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.telecom.TelecomManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.itsyourap.rustone.jio.JioProvisioningClient
import com.itsyourap.rustone.jio.SipCredentialsStore
import com.itsyourap.rustone.telecom.SipCallBridge
import com.itsyourap.rustone.telecom.CallAudioRouter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        runCatching { com.itsyourap.rustone.telecom.RusTonePhoneAccount.register(this) }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 41)
        }
        setContent { RusToneScreen(this) }
    }

    override fun onDestroy() {
        // Do not tear down an active SIP call on a simple screen recreation.
        super.onDestroy()
    }
}

@Composable
private fun RusToneScreen(context: Context) {
    val scope = rememberCoroutineScope()
    val provisioner = remember { JioProvisioningClient(context) }
    val secureStore = remember { SipCredentialsStore(context) }
    var busy by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf<JioProvisioningClient.RouterLine?>(null) }
    var challenge by remember { mutableStateOf<JioProvisioningClient.OtpChallenge?>(null) }
    var credentials by remember { mutableStateOf(secureStore.load()) }
    var otp by remember { mutableStateOf("") }
    var number by remember { mutableStateOf("") }
    val contactPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            result.data?.data?.let { uri ->
                readPickedPhoneNumber(context, uri)?.let { picked ->
                    number = picked.filter { it.isDigit() || it == '+' }
                }
            }
        }
    }
    var page by remember { mutableStateOf("Dialer") }
    var status by remember { mutableStateOf(if (credentials != null) "Saved SIP setup found. Connect to your JioAirFiber Wi-Fi to refresh it." else "Connect to your JioAirFiber Wi-Fi and complete setup to start calling.") }
    var callState by remember { mutableStateOf(SipCallBridge.State.ENDED) }
    var callMessage by remember { mutableStateOf("Ready") }
    var callNumber by remember { mutableStateOf("") }
    var showCall by remember { mutableStateOf(false) }
    var muted by remember { mutableStateOf(false) }
    var speaker by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var showRecordConsent by remember { mutableStateOf(false) }
    var connectedAt by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var recents by remember { mutableStateOf(listOf<String>()) }

    fun updateCallState(state: SipCallBridge.State, detail: String?) {
        Handler(Looper.getMainLooper()).post {
            callState = state
            callMessage = detail ?: when (state) {
                SipCallBridge.State.REGISTERING -> "Connecting to Jio voice service…"
                SipCallBridge.State.REGISTERED -> "Jio voice service registered"
                SipCallBridge.State.INCOMING -> "Incoming call"
                SipCallBridge.State.RINGING -> "Calling…"
                SipCallBridge.State.CONNECTED -> "Connected"
                SipCallBridge.State.FAILED -> "Call failed"
                SipCallBridge.State.ENDED -> "Call ended"
            }
            if (state == SipCallBridge.State.INCOMING) { showCall = true; callNumber = "Incoming Jio fixed-line call" }
            if (state == SipCallBridge.State.CONNECTED && connectedAt == 0L) {
                connectedAt = System.currentTimeMillis()
                CallAudioRouter.setSpeaker(context, speaker)
            }
            if (state == SipCallBridge.State.ENDED || state == SipCallBridge.State.FAILED) {
                connectedAt = 0L
                muted = false
                speaker = false
                recording = false
                CallAudioRouter.reset(context)
            }
        }
    }

    LaunchedEffect(Unit) {
        callState = SipCallBridge.currentState()
        if (callState == SipCallBridge.State.INCOMING) {
            showCall = true
            callNumber = "Incoming Jio fixed-line call"
        }
        SipCallBridge.setStateListener { state, detail -> updateCallState(state, detail) }
        if (credentials != null) {
            try {
                context.startForegroundService(
                    Intent(context, com.itsyourap.rustone.telecom.SipRegistrationService::class.java)
                )
                status = "Saved Jio credentials found. Connecting to voice service…"
            } catch (e: Exception) {
                status = "Voice service could not start: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    LaunchedEffect(callState, connectedAt) {
        while (callState == SipCallBridge.State.CONNECTED && connectedAt > 0L) {
            elapsed = (System.currentTimeMillis() - connectedAt) / 1000L
            delay(1000)
        }
    }

    fun runTask(progress: String, task: suspend () -> String) {
        if (busy) return
        busy = true
        status = progress
        scope.launch {
            status = try { task() }
            catch (e: Exception) { "Error: ${e.message ?: e.javaClass.simpleName}" }
            busy = false
        }
    }

    fun placeCall() {
        val destination = number.filter { it.isDigit() || it == '+' }
        val saved = credentials
        if (saved == null || destination.isBlank() || showCall) return
        callNumber = destination
        callMessage = "Starting secure SIP connection…"
        callState = SipCallBridge.State.REGISTERING
        showCall = true
        connectedAt = 0L
        recents = (listOf(destination) + recents.filterNot { it == destination }).take(12)
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    SipCallBridge.setStateListener { state, detail -> updateCallState(state, detail) }
                    SipCallBridge.start(saved)
                    SipCallBridge.startOutgoing(destination) { state, detail -> updateCallState(state, detail) }
                }
            } catch (e: Exception) {
                updateCallState(SipCallBridge.State.FAILED, e.message ?: "Unable to start SIP engine")
            }
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        primary = androidx.compose.ui.graphics.Color(0xFF43D17D),
        onPrimary = androidx.compose.ui.graphics.Color(0xFF062515),
        background = androidx.compose.ui.graphics.Color(0xFF0B1014),
        surface = androidx.compose.ui.graphics.Color(0xFF151D23)
    )) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (showCall) {
                CallScreen(
                    number = callNumber,
                    message = callMessage,
                    state = callState,
                    elapsed = elapsed,
                    muted = muted,
                    speaker = speaker,
                    recording = recording,
                    onRecord = {
                        if (recording) {
                            SipCallBridge.stopRecording()
                            recording = false
                            status = "Call recording saved in RusTone app storage."
                        } else {
                            showRecordConsent = true
                        }
                    },
                    onMute = {
                        muted = !muted
                        SipCallBridge.setMuted(muted)
                    },
                    onSpeaker = {
                        speaker = !speaker
                        CallAudioRouter.setSpeaker(context, speaker)
                    },
                    onKey = { digit -> SipCallBridge.sendDtmf(digit) },
                    onAnswer = { scope.launch { withContext(Dispatchers.IO) { SipCallBridge.answer("incoming") } } },
                    onEnd = {
                        scope.launch { withContext(Dispatchers.IO) { SipCallBridge.disconnect("active") } }
                        callMessage = "Ending call…"
                    },
                    onClose = { showCall = false }
                )
                if (showRecordConsent) {
                    AlertDialog(
                        onDismissRequest = { showRecordConsent = false },
                        title = { Text("Record this call?") },
                        text = { Text("Recording captures both sides of the SIP call. Start only after informing the other participant and obtaining any consent required by local law. The WAV file will be stored in RusTone app storage.") },
                        confirmButton = {
                            TextButton(onClick = {
                                showRecordConsent = false
                                try {
                                    val folder = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: context.filesDir, "RusTone")
                                    if (!folder.exists() && !folder.mkdirs()) error("Could not create recording folder")
                                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                                    SipCallBridge.startRecording(File(folder, "RusTone-$stamp.wav").absolutePath)
                                    recording = true
                                } catch (e: Exception) {
                                    status = "Recording could not start: ${e.message ?: e.javaClass.simpleName}"
                                }
                            }) { Text("Start recording") }
                        },
                        dismissButton = { TextButton(onClick = { showRecordConsent = false }) { Text("Cancel") } }
                    )
                }
            } else {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("RusTone", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                            Text("JioAirFiber calling", color = MaterialTheme.colorScheme.secondary)
                        }
                        Surface(shape = CircleShape, color = if (credentials != null) MaterialTheme.colorScheme.primary.copy(alpha = .16f) else MaterialTheme.colorScheme.surface) {
                            Text(if (callState == SipCallBridge.State.REGISTERED) " ONLINE " else if (credentials != null) " SIP SAVED " else " SETUP ", modifier = Modifier.padding(10.dp), color = if (credentials != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Dialer", "Recent", "Setup").forEach { tab ->
                            FilterChip(selected = page == tab, onClick = { page = tab }, label = { Text(tab) })
                        }
                    }
                    when (page) {
                        "Dialer" -> {
                            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                                Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text("JIO FIXED LINE", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary)
                                    Text(if (number.isBlank()) "Enter a number" else number, fontSize = 27.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
                                    OutlinedButton(onClick = {
                                        contactPicker.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                                    }, modifier = Modifier.fillMaxWidth()) { Text("Choose from Samsung / phone contacts") }
                                    HorizontalDivider()
                                    val keys = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("*", "0", "#"))
                                    keys.forEach { row ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            row.forEach { key ->
                                                OutlinedButton(onClick = { number += key }, modifier = Modifier.weight(1f).height(62.dp)) {
                                                    Text(key, fontSize = 24.sp, fontWeight = FontWeight.Medium)
                                                }
                                            }
                                        }
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        TextButton(onClick = { if (number.isNotEmpty()) number = number.dropLast(1) }, modifier = Modifier.weight(1f)) { Text("⌫ Delete") }
                                        Button(onClick = { placeCall() }, enabled = credentials != null && number.isNotBlank(), modifier = Modifier.weight(2f).height(56.dp), colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)) {
                                            Text("Call", fontSize = 19.sp, fontWeight = FontWeight.Bold)
                                        }
                                        TextButton(onClick = { number = "" }, modifier = Modifier.weight(1f)) { Text("Clear") }
                                    }
                                }
                            }
                            if (credentials == null) {
                                Card {
                                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("One-time setup required", style = MaterialTheme.typography.titleMedium)
                                        Text("Pair RusTone with your JioAirFiber router to securely obtain the SIP calling credentials.")
                                        Button(onClick = { page = "Setup" }, modifier = Modifier.fillMaxWidth()) { Text("Set up voice line") }
                                    }
                                }
                            }
                            Text(callMessage, style = MaterialTheme.typography.labelMedium, color = if (callState == SipCallBridge.State.REGISTERED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary)
                            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        }
                        "Recent" -> {
                            Text("RECENT CALLS", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                            if (recents.isEmpty()) Text("Your recent calls will appear here.")
                            recents.forEach { item ->
                                Card {
                                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(item, fontWeight = FontWeight.SemiBold)
                                            Text("Outgoing · this device", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                        }
                                        TextButton(onClick = { number = item; page = "Dialer" }) { Text("Call") }
                                    }
                                }
                            }
                        }
                        else -> {
                            Text("JIOAIRFIBER SETUP", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                            Text("Router: JIDU6811 · Firmware R3.2.6", style = MaterialTheme.typography.titleMedium)
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(TelecomManager.ACTION_CHANGE_PHONE_ACCOUNTS))
                                    }.onFailure {
                                        status = "Open Samsung Phone settings and enable RusTone under Calling accounts."
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("Enable RusTone in Samsung Phone") }
                            Text(line?.let { "Voice number: ${it.number}\nRouter: ${it.host}\nModel: ${it.routerMode}" } ?: "Discover the voice line while connected to your JioAirFiber Wi-Fi.")
                            Button(enabled = !busy, onClick = {
                                runTask("Discovering JioAirFiber router…") {
                                    val found = withContext(Dispatchers.IO) { provisioner.discoverLine() }
                                    line = found
                                    "Voice line found: ${found.number}. Check authorization or request the one-time OTP."
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Working…" else "Find router / voice line") }
                            OutlinedButton(enabled = !busy && line != null, onClick = {
                                val current = line ?: return@OutlinedButton
                                runTask("Checking existing Jio authorization…") {
                                    val found = withContext(Dispatchers.IO) { provisioner.checkExistingPairing(current) }
                                    secureStore.save(found)
                                    credentials = found
                                    context.startForegroundService(Intent(context, com.itsyourap.rustone.telecom.SipRegistrationService::class.java))
                                    "Authorization confirmed. Encrypted SIP credentials saved; voice service is starting."
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Check existing authorization") }
                            Button(enabled = !busy && line != null, onClick = {
                                val current = line ?: return@Button
                                runTask("Requesting OTP from Jio router…") {
                                    challenge = withContext(Dispatchers.IO) { provisioner.beginPermanentPairing(current.host) }
                                    "OTP request sent${challenge?.maskedDestination?.let { " to $it" }.orEmpty()}."
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Send one-time OTP") }
                            if (challenge != null) {
                                OutlinedTextField(value = otp, onValueChange = { otp = it.filter(Char::isDigit).take(8) }, label = { Text("Jio OTP") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Button(enabled = !busy && otp.length >= 4, onClick = {
                                    val session = challenge ?: return@Button
                                    val current = line ?: return@Button
                                    val code = otp
                                    runTask("Verifying OTP and saving SIP credentials…") {
                                        val fresh = withContext(Dispatchers.IO) {
                                            provisioner.verifyPermanentPairing(session, code)
                                            provisioner.fetchPermanentCredentials(current)
                                        }
                                        secureStore.save(fresh)
                                        credentials = fresh
                                        challenge = null
                                        otp = ""
                                        SipCallBridge.setStateListener { state, detail -> updateCallState(state, detail) }
                                        context.startForegroundService(Intent(context, com.itsyourap.rustone.telecom.SipRegistrationService::class.java))
                                        "Pairing complete. Encrypted credentials saved; voice service is starting."
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Verify OTP and finish setup") }
                            }
                            if (credentials != null) {
                                Card {
                                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Voice account saved", fontWeight = FontWeight.Bold)
                                        Text("Number: ${credentials!!.number}\nSIP domain: ${credentials!!.homeDomain}\nRouter proxy: ${credentials!!.router}:5068 TLS", style = MaterialTheme.typography.bodySmall)
                                        Text("Password is protected by Android Keystore.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                    }
                                }
                                OutlinedButton(enabled = !busy && line != null, onClick = {
                                    val current = line ?: return@OutlinedButton
                                    runTask("Refreshing credentials…") {
                                        val fresh = withContext(Dispatchers.IO) { provisioner.fetchPermanentCredentials(current) }
                                        secureStore.save(fresh)
                                        credentials = fresh
                                        withContext(Dispatchers.IO) {
                                            SipCallBridge.stop()
                                            SipCallBridge.start(fresh)
                                        }
                                        "SIP credentials refreshed and voice service restarted."
                                    }
                                }, modifier = Modifier.fillMaxWidth()) { Text("Refresh credentials") }
                                TextButton(onClick = { secureStore.clear(); credentials = null; status = "Saved credentials cleared." }) { Text("Forget saved SIP credentials") }
                            }
                            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                            Text("Keep JioJoin available as a fallback until real incoming/outgoing calls and two-way audio have been tested on this router.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CallScreen(
    number: String,
    message: String,
    state: SipCallBridge.State,
    elapsed: Long,
    muted: Boolean,
    speaker: Boolean,
    recording: Boolean,
    onRecord: () -> Unit,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onKey: (String) -> Unit,
    onAnswer: () -> Unit,
    onEnd: () -> Unit,
    onClose: () -> Unit
) {
    var showKeypad by remember { mutableStateOf(false) }
    val time = "%02d:%02d".format(elapsed / 60, elapsed % 60)
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceEvenly
    ) {
        Text("RusTone", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surface, modifier = Modifier.size(112.dp)) {
                Box(contentAlignment = Alignment.Center) { Text("☎", fontSize = 48.sp, color = MaterialTheme.colorScheme.primary) }
            }
            Text(number, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(if (state == SipCallBridge.State.CONNECTED) time else message, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.secondary)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
        }
        if (showKeypad) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("*", "0", "#")).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        row.forEach { digit -> OutlinedButton(onClick = { onKey(digit) }, modifier = Modifier.weight(1f)) { Text(digit, fontSize = 20.sp) } }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CallAction("Mute", if (muted) "ON" else "OFF", muted, onMute)
                CallAction("Speaker", if (speaker) "ON" else "OFF", speaker, onSpeaker)
                CallAction("Keypad", "123", false) { showKeypad = true }
            }
            if (state == SipCallBridge.State.CONNECTED) {
                OutlinedButton(onClick = onRecord, modifier = Modifier.fillMaxWidth()) {
                    Text(if (recording) "Stop recording" else "Record call", color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                }
                if (recording) Text("● RECORDING", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
            }
        }
        if (state == SipCallBridge.State.INCOMING) {
            Button(
                onClick = onAnswer,
                modifier = Modifier.size(width = 180.dp, height = 58.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
            ) { Text("Answer", fontSize = 18.sp) }
        }
        Button(
            onClick = onEnd,
            modifier = Modifier.size(width = 180.dp, height = 58.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
        ) { Text(if (state == SipCallBridge.State.INCOMING) "Decline" else "End call", fontSize = 18.sp) }
        if (state == SipCallBridge.State.ENDED || state == SipCallBridge.State.FAILED) {
            TextButton(onClick = onClose) { Text("Back to dialer") }
        }
    }
}

@Composable
private fun CallAction(label: String, value: String, active: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        OutlinedButton(onClick = onClick, shape = CircleShape, modifier = Modifier.size(76.dp)) {
            Text(value, fontWeight = FontWeight.Bold)
        }
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}
