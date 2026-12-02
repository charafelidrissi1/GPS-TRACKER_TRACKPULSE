package com.trackpulse.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CarRepair
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.trackpulse.app.LocalSession
import com.trackpulse.app.data.ApiProvider
import com.trackpulse.app.data.Expense
import com.trackpulse.app.data.ServiceLocator
import com.trackpulse.app.data.safeCall
import com.trackpulse.app.ui.EmptyState
import com.trackpulse.app.ui.ErrorBar
import com.trackpulse.app.ui.LoadingRow
import com.trackpulse.app.ui.formatDateTime
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------
// Navigation helper (route registered in Nav.kt, opened from Devices/Reports).
// ---------------------------------------------------------------------------

object ExpenseNav {
    const val ROUTE = "expenses/{imei}"
    fun path(imei: String) = "expenses/$imei"
}

// ---------------------------------------------------------------------------
// Category catalogue (matches the design screenshots).
// ---------------------------------------------------------------------------

private const val GROUP_UNAVOIDABLE = "unavoidable"
private const val GROUP_AVOIDABLE = "avoidable"

private data class ExpenseCategory(
    val name: String,
    val group: String,
    val icon: ImageVector,
    val tint: Color
)

private val UnavoidableCategories = listOf(
    ExpenseCategory("Fuel", GROUP_UNAVOIDABLE, Icons.Filled.LocalGasStation, Color(0xFFF59E0B)),
    ExpenseCategory("Tyre", GROUP_UNAVOIDABLE, Icons.Filled.DirectionsCar, Color(0xFF64748B)),
    ExpenseCategory("Maintenance", GROUP_UNAVOIDABLE, Icons.Filled.Build, Color(0xFF0EA5E9)),
    ExpenseCategory("Break Down", GROUP_UNAVOIDABLE, Icons.Filled.Warning, Color(0xFFEF4444)),
    ExpenseCategory("Accident", GROUP_UNAVOIDABLE, Icons.Filled.CarRepair, Color(0xFFDC2626)),
    ExpenseCategory("Depreciation", GROUP_UNAVOIDABLE, Icons.Filled.AttachMoney, Color(0xFF8B5CF6)),
    ExpenseCategory("Financing", GROUP_UNAVOIDABLE, Icons.Filled.AccountBalance, Color(0xFF6366F1))
)

private val AvoidableCategories = listOf(
    ExpenseCategory("Fines", GROUP_AVOIDABLE, Icons.Filled.Receipt, Color(0xFFF43F5E)),
    ExpenseCategory("Toll Roads", GROUP_AVOIDABLE, Icons.Filled.Speed, Color(0xFF10B981))
)

private val AllCategories = UnavoidableCategories + AvoidableCategories

private val UnavoidablePill = Color(0xFF1E293B)
private val AvoidablePill = Color(0xFF059669)

private fun fmtAmount(v: Double, currency: String): String =
    "%s %s".format(Locale.US, "%,.2f".format(Locale.US, v), currency)

// ---------------------------------------------------------------------------
// ViewModel
// ---------------------------------------------------------------------------

class ExpensesViewModel(val provider: ApiProvider) : ViewModel() {
    private val _imei = MutableStateFlow("")
    val imei: StateFlow<String> = _imei.asStateFlow()

    private val _deviceName = MutableStateFlow("")
    val deviceName: StateFlow<String> = _deviceName.asStateFlow()

    private val _expenses = MutableStateFlow<List<Expense>>(emptyList())
    val expenses: StateFlow<List<Expense>> = _expenses.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _currency = MutableStateFlow("MAD")
    val currency: StateFlow<String> = _currency.asStateFlow()

    var serverUrl = ""

    fun attach(url: String, imei: String) {
        val imeiChanged = _imei.value != imei
        serverUrl = url
        if (imeiChanged) {
            _imei.value = imei
            _expenses.value = emptyList()
            _error.value = null
        }
        if (url.isBlank() || imei.isBlank()) return
        if (_expenses.value.isEmpty() || imeiChanged) {
            resolveName()
            refresh()
        }
    }

    private fun resolveName() {
        val target = _imei.value
        if (serverUrl.isBlank() || target.isBlank()) return
        viewModelScope.launch {
            val dev = safeCall(provider, { it.devices() }, serverUrl).getOrNull()
            _deviceName.value = dev?.devices?.find { it.imei == target }?.displayName ?: target
        }
    }

    fun refresh() {
        val target = _imei.value
        if (serverUrl.isBlank() || target.isBlank()) return
        viewModelScope.launch {
            _loading.value = true
            _error.value = null
            safeCall(provider, { it.expenses(target) }, serverUrl)
                .onSuccess { list ->
                    _expenses.value = list.expenses
                    list.expenses.firstOrNull { it.currency.isNotBlank() }?.let {
                        _currency.value = it.currency
                    }
                }
                .onFailure { _error.value = it.message }
            _loading.value = false
        }
    }

    fun setCurrency(c: String) {
        _currency.value = c
    }

    fun addExpense(
        group: String,
        category: String,
        amount: Double,
        currency: String,
        note: String,
        done: (Boolean) -> Unit
    ) {
        val target = _imei.value
        if (serverUrl.isBlank() || target.isBlank()) {
            done(false)
            return
        }
        viewModelScope.launch {
            _saving.value = true
            _error.value = null
            val body: Map<String, Any> = mapOf(
                "category_group" to group,
                "category" to category,
                "amount" to amount,
                "currency" to currency,
                "note" to note,
                "timestamp_ms" to System.currentTimeMillis()
            )
            safeCall(provider, { api -> api.createExpense(target, body) }, serverUrl)
                .onSuccess { resp ->
                    if (resp.isSuccessful) {
                        _currency.value = currency
                        refresh()
                        done(true)
                    } else {
                        val detail = runCatching { resp.errorBody()?.string() }.getOrNull()
                        _error.value = if (!detail.isNullOrBlank()) detail else "Save failed (${resp.code()})"
                        done(false)
                    }
                }
                .onFailure {
                    _error.value = it.message
                    done(false)
                }
            _saving.value = false
        }
    }

    fun deleteExpense(id: Long) {
        val target = _imei.value
        if (serverUrl.isBlank() || target.isBlank()) return
        viewModelScope.launch {
            _error.value = null
            safeCall(provider, { api -> api.deleteExpense(target, id) }, serverUrl)
                .onSuccess { refresh() }
                .onFailure { _error.value = it.message }
        }
    }

    fun clearError() {
        _error.value = null
    }
}

object ExpensesVmFactory : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        val provider = ServiceLocator.provider ?: error("ServiceLocator not initialized")
        return ExpensesViewModel(provider) as T
    }
}

// ---------------------------------------------------------------------------
// Screen
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpensesScreen(
    imei: String,
    onBack: () -> Unit,
    vm: ExpensesViewModel = viewModel(factory = ExpensesVmFactory)
) {
    val session = LocalSession.current
    val serverUrl by session.serverUrl.collectAsState()
    val expenses by vm.expenses.collectAsState()
    val loading by vm.loading.collectAsState()
    val error by vm.error.collectAsState()
    val currency by vm.currency.collectAsState()
    val deviceName by vm.deviceName.collectAsState()

    var active by remember { mutableStateOf<ExpenseCategory?>(null) }

    LaunchedEffect(serverUrl, imei) { vm.attach(serverUrl, imei) }

    val total = remember(expenses) { expenses.sumOf { it.amount } }
    val unavoidableTotal = remember(expenses) {
        expenses.filter { it.category_group == GROUP_UNAVOIDABLE }.sumOf { it.amount }
    }
    val avoidableTotal = remember(expenses) {
        expenses.filter { it.category_group == GROUP_AVOIDABLE }.sumOf { it.amount }
    }
    fun categoryTotal(name: String): Double =
        expenses.filter { it.category.equals(name, ignoreCase = true) }.sumOf { it.amount }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        deviceName.ifBlank { imei }.ifBlank { "Expenses" },
                        fontWeight = FontWeight.Bold
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { vm.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Reload")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding)
        ) {
            // Total summary banner
            item(key = "total") {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    )
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            "Total expenses",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            fmtAmount(total, currency),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("MAD", "USD", "EUR").forEach { c ->
                                FilterChip(
                                    selected = currency == c,
                                    onClick = { vm.setCurrency(c) },
                                    label = { Text(c) }
                                )
                            }
                        }
                    }
                }
            }

            if (error != null) {
                item(key = "error") {
                    ErrorBar(error!!, onRetry = { vm.refresh() }, onDismiss = { vm.clearError() })
                }
            }

            if (loading && expenses.isEmpty()) {
                item(key = "loading") { LoadingRow("Loading expenses…") }
            }

            if (!loading && expenses.isEmpty() && error == null) {
                item(key = "empty") {
                    EmptyState(
                        "No expenses yet",
                        "Tap a category below to log the first expense."
                    )
                }
            }

            item(key = "group-unavoidable") {
                GroupHeader(
                    title = "Unavoidable Expense",
                    total = fmtAmount(unavoidableTotal, currency),
                    pill = UnavoidablePill
                )
            }
            UnavoidableCategories.forEach { cat ->
                item(key = "cat-${cat.name}") {
                    CategoryRow(
                        cat = cat,
                        amount = fmtAmount(categoryTotal(cat.name), currency),
                        count = expenses.count { it.category.equals(cat.name, ignoreCase = true) },
                        onOpen = { active = cat }
                    )
                }
            }

            item(key = "group-avoidable") {
                GroupHeader(
                    title = "Avoidable Expense",
                    total = fmtAmount(avoidableTotal, currency),
                    pill = AvoidablePill
                )
            }
            AvoidableCategories.forEach { cat ->
                item(key = "cat-${cat.name}") {
                    CategoryRow(
                        cat = cat,
                        amount = fmtAmount(categoryTotal(cat.name), currency),
                        count = expenses.count { it.category.equals(cat.name, ignoreCase = true) },
                        onOpen = { active = cat }
                    )
                }
            }

            item(key = "bottom-space") { Spacer(Modifier.height(16.dp)) }
        }
    }

    active?.let { cat ->
        val entries = remember(expenses, cat) {
            expenses.filter { it.category.equals(cat.name, ignoreCase = true) }
                .sortedByDescending { it.timestamp_ms }
        }
        ExpenseDialog(
            cat = cat,
            entries = entries,
            currency = currency,
            onDismiss = { active = null },
            onSave = { amount, cur, note ->
                vm.addExpense(cat.group, cat.name, amount, cur, note) { ok ->
                    if (ok) active = null
                }
            },
            onDelete = { id -> vm.deleteExpense(id) }
        )
    }
}

@Composable
private fun GroupHeader(title: String, total: String, pill: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Box(
            modifier = Modifier.clip(CircleShape).background(pill).padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(title, color = Color.White, fontWeight = FontWeight.Bold)
        }
        Text(total, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun CategoryRow(cat: ExpenseCategory, amount: String, count: Int, onOpen: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
            .clickable(onClick = onOpen),
        elevation = CardDefaults.cardElevation(1.dp)
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(44.dp).clip(CircleShape).background(cat.tint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(cat.icon, contentDescription = null, tint = cat.tint, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(cat.name, fontWeight = FontWeight.SemiBold)
                if (count > 0) {
                    Text(
                        "$count ${if (count == 1) "entry" else "entries"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text(amount, fontWeight = FontWeight.Bold)
            Icon(Icons.Filled.ChevronRight, contentDescription = null)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ExpenseDialog(
    cat: ExpenseCategory,
    entries: List<Expense>,
    currency: String,
    onDismiss: () -> Unit,
    onSave: (Double, String, String) -> Unit,
    onDelete: (Long) -> Unit
) {
    var amountText by remember(cat) { mutableStateOf("") }
    var curText by remember(cat, currency) { mutableStateOf(currency) }
    var noteText by remember(cat) { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<Expense?>(null) }

    val amount = amountText.replace(',', '.').toDoubleOrNull()
    val canSave = amount != null && amount > 0 && !saving

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Log ${cat.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { amountText = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(12) },
                    label = { Text("Amount") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("MAD", "USD", "EUR").forEach { c ->
                        FilterChip(
                            selected = curText == c,
                            onClick = { curText = c },
                            label = { Text(c) }
                        )
                    }
                }
                OutlinedTextField(
                    value = curText,
                    onValueChange = { curText = it.take(8).uppercase(Locale.US) },
                    label = { Text("Currency") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it.take(200) },
                    label = { Text("Note (optional)") },
                    singleLine = true
                )
                if (entries.isEmpty()) {
                    Text(
                        "No entries yet for ${cat.name}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Text(
                        "Recent entries",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold
                    )
                    entries.take(10).forEach { e ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    fmtAmount(e.amount, e.currency.ifBlank { curText }),
                                    fontWeight = FontWeight.SemiBold
                                )
                                val whenText = if (e.timestamp_ms > 0) formatDateTime(e.timestamp_ms) else e.created_at
                                val sub = listOfNotNull(
                                    whenText.takeIf { it.isNotBlank() },
                                    e.note?.takeIf { it.isNotBlank() }
                                ).joinToString(" • ")
                                if (sub.isNotBlank()) {
                                    Text(
                                        sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            if (e.id != null) {
                                IconButton(onClick = { confirmDelete = e }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete entry")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (amount != null) {
                        saving = true
                        onSave(amount, curText.ifBlank { "MAD" }, noteText.trim())
                    }
                },
                enabled = canSave
            ) {
                if (saving) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                }
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Save")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Icon(Icons.Filled.Close, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Close")
            }
        }
    )

    confirmDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete entry?") },
            text = {
                Text("Remove ${fmtAmount(e.amount, e.currency.ifBlank { currency })} from ${cat.name}?")
            },
            confirmButton = {
                Button(onClick = {
                    e.id?.let(onDelete)
                    confirmDelete = null
                }) { Text("Delete") }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmDelete = null }) { Text("Cancel") }
            }
        )
    }
}
