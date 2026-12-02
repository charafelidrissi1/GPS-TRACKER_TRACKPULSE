package com.trackpulse.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.trackpulse.app.LocalSession
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import kotlinx.coroutines.launch

@Composable
fun SplashScreen(onNeedSetup: () -> Unit, onNeedLogin: () -> Unit, onReady: () -> Unit) {
    val session = LocalSession.current
    val booting by session.booting.collectAsState()
    val user by session.user.collectAsState()
    val setupRequired by session.setupRequired.collectAsState()
    val branding by session.branding.collectAsState()

    LaunchedEffect(booting, user, setupRequired) {
        if (!booting) {
            when {
                setupRequired -> onNeedSetup()
                user != null -> onReady()
                else -> onNeedLogin()
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            branding.platform_name,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(8.dp))
        Text("Fleet GPS tracking", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(24.dp))
        CircularProgressIndicator()
    }
}

@Composable
private fun ServerUrlField() {
    val session = LocalSession.current
    val url by session.serverUrl.collectAsState()
    var editing by remember(url) { mutableStateOf(url) }
    var dirty by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusOk by remember { mutableStateOf<Boolean?>(null) }
    var checking by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = if (dirty) editing else url,
        onValueChange = { editing = it; dirty = true; status = null; statusOk = null },
        label = { Text("Server URL") },
        placeholder = { Text("https://trackpulse.giggty.com") },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        modifier = Modifier.fillMaxWidth()
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (dirty && editing.trim() != url) {
            TextButton(onClick = { session.setServerUrl(editing); dirty = false }) {
                Text("Apply server URL")
            }
        }
        TextButton(
            onClick = {
                checking = true; status = null; statusOk = null
                val target = if (dirty) editing else url
                val t0 = System.currentTimeMillis()
                kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                    val ok = runCatching {
                        com.trackpulse.app.data.ServiceLocator.provider?.let { p ->
                            com.trackpulse.app.data.safeCall(p, { it.status() }, target).isSuccess
                        } == true
                    }.getOrDefault(false)
                    val ms = System.currentTimeMillis() - t0
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                        checking = false
                        statusOk = ok
                        status = if (ok) "Server Online • ${ms}ms" else "Unreachable — check URL/network"
                    }
                }
            },
            enabled = !checking
        ) { Text(if (checking) "Testing…" else "Test connection") }
    }
    if (status != null) {
        val c = if (statusOk == true) androidx.compose.ui.graphics.Color(0xFF0E9F6E) else MaterialTheme.colorScheme.error
        Text(status!!, color = c, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun LoginScreen(onLoggedIn: () -> Unit, onNeedSetup: () -> Unit) {
    val session = LocalSession.current
    val busy by session.authBusy.collectAsState()
    val error by session.authError.collectAsState()
    val setupRequired by session.setupRequired.collectAsState()
    val branding by session.branding.collectAsState()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    LaunchedEffect(setupRequired) {
        if (setupRequired) onNeedSetup()
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            branding.platform_name,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(4.dp))
        Text("Sign in to your fleet", style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(16.dp))
        ServerUrlField()
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = username, onValueChange = { username = it },
            label = { Text("Username") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it },
            label = { Text("Password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            ErrorBar(error!!, onDismiss = { session.clearAuthError() })
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { session.login(username, password) { ok -> if (ok) onLoggedIn() } },
            enabled = !busy && username.isNotBlank() && password.isNotEmpty(),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (busy) "Signing in…" else "Sign in")
        }
        if (busy) {
            Spacer(Modifier.height(8.dp))
            LoadingRow("Contacting server…")
        }
    }
}

@Composable
fun SetupScreen(onDone: () -> Unit) {
    val session = LocalSession.current
    val busy by session.authBusy.collectAsState()
    val error by session.authError.collectAsState()
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    val mismatch = password.isNotEmpty() && confirm.isNotEmpty() && password != confirm

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            "Create administrator",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Spacer(Modifier.height(4.dp))
        Text(
            "First run: this creates the admin account for the server.",
            style = MaterialTheme.typography.bodyMedium
        )
        Spacer(Modifier.height(16.dp))
        ServerUrlField()
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = username, onValueChange = { username = it },
            label = { Text("Admin username") }, singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password, onValueChange = { password = it },
            label = { Text("Password (min 8 chars)") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = confirm, onValueChange = { confirm = it },
            label = { Text("Confirm password") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
            isError = mismatch
        )
        if (error != null) {
            Spacer(Modifier.height(8.dp))
            ErrorBar(error!!, onDismiss = { session.clearAuthError() })
        }
        Spacer(Modifier.height(16.dp))
        Button(
            onClick = { session.setup(username, password) { ok -> if (ok) onDone() } },
            enabled = !busy && username.trim().length >= 3 &&
                password.length >= 8 && !mismatch,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (busy) "Creating…" else "Create admin & sign in")
        }
    }
}
