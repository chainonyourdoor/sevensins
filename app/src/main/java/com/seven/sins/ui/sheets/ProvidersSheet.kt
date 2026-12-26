package com.seven.sins.ui.sheets

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Login
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.engine.AccountProfile
import com.seven.sins.engine.CustomProvider
import com.seven.sins.engine.ProviderApiMode
import com.seven.sins.engine.ProviderTestResult
import com.seven.sins.ui.components.AppSubPageScaffold
import com.seven.sins.ui.components.PagePillButton
import com.seven.sins.ui.components.PageSectionLabel
import com.seven.sins.ui.components.PageTextField
import com.seven.sins.ui.components.SearchableModelPickerDialog
import com.seven.sins.ui.theme.JetBrainsMonoFamily
import com.seven.sins.ui.theme.LocalAppFontFamily
import com.seven.sins.ui.theme.LocalClaudeColors
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.m3SegmentedShape
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProvidersPage(
    providers: List<CustomProvider>,
    agyProfiles: List<AccountProfile>,
    strings: UiStrings,
    onBack: () -> Unit,
    onSaveProvider: (
        id: String?,
        name: String,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        models: List<String>,
        defaultModel: String,
        enabled: Boolean,
        setActive: Boolean
    ) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onActivateProvider: (String) -> Unit,
    onTestProvider: suspend (String) -> ProviderTestResult,
    onDiscoverModels: suspend (
        id: String?,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String
    ) -> ProviderTestResult,
    onSwitchAgyAccount: (String) -> Unit,
    onLoginAgyAccount: (String) -> Unit,
    onLogoutAgyAccount: (String) -> Unit,
    onBackupAgyVault: () -> Unit,
    onRestoreAgyVault: () -> Unit
) {
    val colors = LocalClaudeColors.current
    val appFont = LocalAppFontFamily.current
    val scope = rememberCoroutineScope()

    var showEditor by remember { mutableStateOf(false) }
    var editingId by remember { mutableStateOf<String?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var apiModeInput by remember { mutableStateOf(ProviderApiMode.OPENAI_COMPATIBLE) }
    var baseUrlInput by remember { mutableStateOf("") }
    var apiKeyInput by remember { mutableStateOf("") }
    var selectedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var defaultModelInput by remember { mutableStateOf("") }
    var manualModelInput by remember { mutableStateOf("") }

    var fetchingModels by remember { mutableStateOf(false) }
    var fetchStatus by remember { mutableStateOf<ProviderTestResult?>(null) }
    var fetchedCatalog by remember { mutableStateOf<List<String>>(emptyList()) }
    var showModelPicker by remember { mutableStateOf(false) }

    var testingId by remember { mutableStateOf<String?>(null) }
    var testResult by remember { mutableStateOf<Pair<String, ProviderTestResult>?>(null) }
    var quickImportProvider by remember { mutableStateOf<Pair<CustomProvider, List<String>>?>(null) }
    var confirmDeleteProvider by remember { mutableStateOf<CustomProvider?>(null) }
    var confirmLogoutProfile by remember { mutableStateOf<AccountProfile?>(null) }

    fun openNewEditor() {
        editingId = null
        nameInput = ""
        apiModeInput = ProviderApiMode.OPENAI_COMPATIBLE
        baseUrlInput = "https://api.openai.com/v1"
        apiKeyInput = ""
        selectedModels = emptyList()
        defaultModelInput = ""
        manualModelInput = ""
        fetchStatus = null
        fetchedCatalog = emptyList()
        showEditor = true
    }

    fun openEdit(p: CustomProvider) {
        editingId = p.id
        nameInput = p.name
        apiModeInput = p.apiMode
        baseUrlInput = p.baseUrl
        apiKeyInput = ""
        selectedModels = p.models
        defaultModelInput = p.defaultModel.ifBlank { p.models.firstOrNull().orEmpty() }
        manualModelInput = ""
        fetchStatus = null
        fetchedCatalog = p.models
        showEditor = true
    }

    if (showModelPicker) {
        SearchableModelPickerDialog(
            availableModels = fetchedCatalog,
            initiallySelected = selectedModels,
            strings = strings,
            onDismiss = { showModelPicker = false },
            onConfirm = { picked ->
                selectedModels = picked
                if (defaultModelInput !in picked) {
                    defaultModelInput = picked.firstOrNull().orEmpty()
                }
                showModelPicker = false
            }
        )
    }

    quickImportProvider?.let { (prov, discovered) ->
        SearchableModelPickerDialog(
            availableModels = discovered,
            initiallySelected = prov.models,
            strings = strings,
            onDismiss = { quickImportProvider = null },
            onConfirm = { picked ->
                val defModel = prov.defaultModel.takeIf { it in picked } ?: picked.firstOrNull().orEmpty()
                onSaveProvider(
                    prov.id,
                    prov.name,
                    prov.apiMode,
                    prov.baseUrl,
                    "",
                    picked,
                    defModel,
                    prov.enabled,
                    prov.active
                )
                quickImportProvider = null
            }
        )
    }

    confirmDeleteProvider?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDeleteProvider = null },
            containerColor = colors.bgSurface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(if (strings.isId) "Hapus Provider?" else "Delete Provider?", fontFamily = appFont) },
            text = { Text(target.name, fontFamily = appFont) },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteProvider(target.id)
                    confirmDeleteProvider = null
                }) { Text(strings.delete, color = colors.danger, fontFamily = appFont) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteProvider = null }) {
                    Text(strings.cancel, color = colors.textSecondary, fontFamily = appFont)
                }
            }
        )
    }

    confirmLogoutProfile?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmLogoutProfile = null },
            containerColor = colors.bgSurface,
            titleContentColor = colors.textPrimary,
            textContentColor = colors.textSecondary,
            title = { Text(if (strings.isId) "Keluar Akun #${target.id}?" else "Sign out Account #${target.id}?", fontFamily = appFont) },
            text = { Text(target.email ?: "Slot #${target.id}", fontFamily = appFont) },
            confirmButton = {
                TextButton(onClick = {
                    onLogoutAgyAccount(target.id)
                    confirmLogoutProfile = null
                }) { Text(strings.logout, color = colors.danger, fontFamily = appFont) }
            },
            dismissButton = {
                TextButton(onClick = { confirmLogoutProfile = null }) {
                    Text(strings.cancel, color = colors.textSecondary, fontFamily = appFont)
                }
            }
        )
    }

    AppSubPageScaffold(
        title = "Providers & API Keys",
        subtitle = if (strings.isId) "Auto-sync ke Hermes & OpenCode" else "Auto-synced to Hermes & OpenCode",
        onBack = {
            if (showEditor) showEditor = false else onBack()
        },
        trailing = {
            if (!showEditor) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.accent)
                        .clickable { openNewEditor() }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Outlined.Add, null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
                        Text(
                            text = if (strings.isId) "Tambah" else "Add",
                            fontFamily = appFont,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            color = colors.onAccent
                        )
                    }
                }
            }
        }
    ) {
        if (showEditor) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(colors.bgSurface)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (editingId == null) {
                        if (strings.isId) "Provider Custom Baru" else "New Custom Provider"
                    } else {
                        "Edit Provider"
                    },
                    fontFamily = appFont,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    color = colors.textPrimary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ProviderApiMode.OPENAI_COMPATIBLE to "OpenAI API",
                        ProviderApiMode.ANTHROPIC_COMPATIBLE to "Anthropic API"
                    ).forEach { (mode, label) ->
                        val sel = apiModeInput == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (sel) colors.accent else colors.bgElevated)
                                .clickable { apiModeInput = mode }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                color = if (sel) colors.onAccent else colors.textPrimary
                            )
                        }
                    }
                }

                PageTextField(
                    label = if (strings.isId) "Nama Provider" else "Provider Name",
                    value = nameInput,
                    placeholder = "OpenRouter / Custom Proxy",
                    onValueChange = { nameInput = it }
                )
                PageTextField(
                    label = "Base URL",
                    value = baseUrlInput,
                    placeholder = "https://api.example.com/v1",
                    mono = true,
                    onValueChange = { baseUrlInput = it }
                )
                PageTextField(
                    label = when {
                        editingId == null -> "API Key"
                        strings.isId -> "API Key (kosongkan jika tetap)"
                        else -> "API Key (leave blank to keep)"
                    },
                    value = apiKeyInput,
                    placeholder = "sk-...",
                    mono = true,
                    onValueChange = { apiKeyInput = it }
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.heroContainer)
                            .clickable(enabled = !fetchingModels && baseUrlInput.isNotBlank()) {
                                fetchingModels = true
                                fetchStatus = null
                                scope.launch {
                                    val res = onDiscoverModels(
                                        editingId,
                                        apiModeInput,
                                        baseUrlInput.trim(),
                                        apiKeyInput.trim()
                                    )
                                    fetchStatus = res
                                    fetchingModels = false
                                    if (res.ok && res.discoveredModels.isNotEmpty()) {
                                        fetchedCatalog = (res.discoveredModels + selectedModels).distinct()
                                        showModelPicker = true
                                    }
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            if (fetchingModels) {
                                CircularProgressIndicator(
                                    strokeWidth = 2.dp,
                                    color = colors.onHeroContainer,
                                    modifier = Modifier.size(15.dp)
                                )
                            } else {
                                Icon(
                                    Icons.Outlined.CloudDownload,
                                    null,
                                    tint = colors.onHeroContainer,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                            Text(
                                text = if (fetchingModels) {
                                    if (strings.isId) "Mengambil model..." else "Fetching models..."
                                } else {
                                    if (strings.isId) "Fetch Daftar Model" else "Fetch Models"
                                },
                                fontFamily = appFont,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                color = colors.onHeroContainer
                            )
                        }
                    }

                    if (fetchedCatalog.isNotEmpty()) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.bgElevated)
                                .clickable { showModelPicker = true }
                                .padding(horizontal = 13.dp, vertical = 11.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(Icons.Outlined.Tune, null, tint = colors.textPrimary, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "${selectedModels.size}/${fetchedCatalog.size}",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = colors.textPrimary
                                )
                            }
                        }
                    }
                }

                fetchStatus?.let { st ->
                    Text(
                        text = "${st.message} (${st.latencyMs}ms)",
                        fontFamily = appFont,
                        fontSize = 12.sp,
                        color = if (st.ok) colors.success else colors.danger
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (strings.isId) "Model Dipilih (ketuk untuk jadikan Default)" else "Selected Models (tap to set Default)",
                        fontFamily = appFont,
                        fontSize = 11.5.sp,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 4.dp)
                    )
                    if (selectedModels.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            selectedModels.forEach { m ->
                                val isDef = m == defaultModelInput
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(if (isDef) colors.accent else colors.bgElevated)
                                        .clickable { defaultModelInput = m }
                                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    if (isDef) {
                                        Icon(Icons.Rounded.Check, null, tint = colors.onAccent, modifier = Modifier.size(13.dp))
                                    }
                                    Text(
                                        text = m,
                                        fontFamily = JetBrainsMonoFamily,
                                        fontSize = 11.5.sp,
                                        color = if (isDef) colors.onAccent else colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Remove",
                                        tint = if (isDef) colors.onAccent.copy(alpha = 0.8f) else colors.textTertiary,
                                        modifier = Modifier
                                            .size(14.dp)
                                            .clickable {
                                                val next = selectedModels.filterNot { it == m }
                                                selectedModels = next
                                                if (defaultModelInput == m) {
                                                    defaultModelInput = next.firstOrNull().orEmpty()
                                                }
                                            }
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.bgElevated)
                            .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            if (manualModelInput.isEmpty()) {
                                Text(
                                    text = if (strings.isId) "Tambah ID model manual (opsional)..." else "Add custom model ID (optional)...",
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.sp,
                                    color = colors.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = manualModelInput,
                                onValueChange = { manualModelInput = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 12.5.sp,
                                    color = colors.textPrimary
                                ),
                                cursorBrush = SolidColor(colors.accent),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (manualModelInput.isNotBlank()) colors.accent else colors.bgSurface)
                                .clickable(enabled = manualModelInput.isNotBlank()) {
                                    val clean = manualModelInput.trim()
                                    if (clean.isNotEmpty() && clean !in selectedModels) {
                                        selectedModels = selectedModels + clean
                                        if (defaultModelInput.isBlank()) defaultModelInput = clean
                                    }
                                    manualModelInput = ""
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = "Add model",
                                tint = if (manualModelInput.isNotBlank()) colors.onAccent else colors.textTertiary,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PagePillButton(
                        icon = Icons.Rounded.Check,
                        label = if (strings.isId) "Simpan & Sync" else "Save & Sync",
                        containerColor = colors.accent,
                        contentColor = colors.onAccent,
                        enabled = nameInput.isNotBlank() && baseUrlInput.isNotBlank(),
                        modifier = Modifier.weight(1f)
                    ) {
                        val finalModels = buildList {
                            addAll(selectedModels)
                            val extra = manualModelInput.trim()
                            if (extra.isNotEmpty() && extra !in this) add(extra)
                        }
                        val defModel = defaultModelInput.trim().ifBlank { finalModels.firstOrNull().orEmpty() }
                        onSaveProvider(
                            editingId,
                            nameInput.trim(),
                            apiModeInput,
                            baseUrlInput.trim(),
                            apiKeyInput.trim(),
                            finalModels,
                            defModel,
                            true,
                            editingId == null
                        )
                        showEditor = false
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(colors.bgElevated)
                            .clickable { showEditor = false }
                            .padding(horizontal = 16.dp, vertical = 11.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(strings.cancel, fontFamily = appFont, fontSize = 13.sp, color = colors.textSecondary)
                    }
                }
            }
        }

        PageSectionLabel("Custom Endpoints (Hermes + OpenCode)")

        if (providers.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(colors.bgSurface)
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Outlined.Key, null, tint = colors.textTertiary, modifier = Modifier.size(24.dp))
                Text(
                    text = if (strings.isId) "Belum ada custom provider" else "No custom providers configured",
                    fontFamily = appFont,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = colors.textPrimary
                )
                Text(
                    text = if (strings.isId) "Tambahkan endpoint OpenAI/Anthropic compatible + fetch & ceklis modelnya."
                    else "Add any OpenAI or Anthropic compatible endpoint, fetch models & check the ones you want.",
                    fontFamily = appFont,
                    fontSize = 12.sp,
                    color = colors.textSecondary
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                providers.forEachIndexed { idx, p ->
                    val shape = m3SegmentedShape(idx, providers.size)
                    val tr = testResult?.takeIf { it.first == p.id }?.second
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(shape)
                            .background(if (p.active) colors.heroContainer else colors.bgSurface)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = p.name,
                                        fontFamily = appFont,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.5.sp,
                                        color = colors.textPrimary
                                    )
                                    Text(
                                        text = if (p.apiMode == ProviderApiMode.ANTHROPIC_COMPATIBLE) "Anthropic" else "OpenAI",
                                        fontFamily = appFont,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 10.sp,
                                        color = colors.accent,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(colors.accentSurface)
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                    if (p.active) {
                                        Icon(Icons.Outlined.CheckCircle, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                                    }
                                }
                                Text(
                                    text = p.baseUrl,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.5.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildString {
                                    if (p.hasApiKey) append(p.apiKeyPreview)
                                    else append("no key")
                                    if (p.defaultModel.isNotBlank()) append(" · ${p.defaultModel}")
                                    if (p.models.size > 1) append(" (+${p.models.size - 1})")
                                }
                                Text(
                                    text = sub,
                                    fontFamily = JetBrainsMonoFamily,
                                    fontSize = 11.sp,
                                    color = colors.textTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (tr != null) {
                            Text(
                                text = "${tr.message} (${tr.latencyMs}ms)",
                                fontFamily = appFont,
                                fontSize = 11.5.sp,
                                color = if (tr.ok) colors.success else colors.danger
                            )
                            if (tr.ok && tr.discoveredModels.isNotEmpty()) {
                                Text(
                                    text = if (strings.isId) "Pilih dari ${tr.discoveredModels.size} model yang ditemukan →"
                                    else "Pick from ${tr.discoveredModels.size} discovered model(s) →",
                                    fontFamily = appFont,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = colors.accent,
                                    modifier = Modifier.clickable {
                                        quickImportProvider = p to tr.discoveredModels
                                    }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (!p.active) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(colors.accent)
                                        .clickable { onActivateProvider(p.id) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = if (strings.isId) "Aktifkan" else "Activate",
                                        fontFamily = appFont,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.5.sp,
                                        color = colors.onAccent
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.bgElevated)
                                    .clickable(enabled = testingId == null) {
                                        testingId = p.id
                                        scope.launch {
                                            val res = onTestProvider(p.id)
                                            testResult = p.id to res
                                            testingId = null
                                        }
                                    }
                                    .padding(horizontal = 11.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (testingId == p.id) {
                                        CircularProgressIndicator(strokeWidth = 1.6.dp, color = colors.accent, modifier = Modifier.size(12.dp))
                                    } else {
                                        Icon(Icons.Outlined.Bolt, null, tint = colors.textPrimary, modifier = Modifier.size(13.dp))
                                    }
                                    Text("Test", fontFamily = appFont, fontSize = 11.5.sp, color = colors.textPrimary)
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.bgElevated)
                                    .clickable { openEdit(p) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Outlined.Edit, null, tint = colors.textPrimary, modifier = Modifier.size(14.dp))
                            }
                            Spacer(Modifier.weight(1f))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(colors.bgElevated)
                                    .clickable { confirmDeleteProvider = p }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Icon(Icons.Outlined.DeleteOutline, null, tint = colors.danger, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        PageSectionLabel("Antigravity (agy) OAuth Accounts")

        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            agyProfiles.forEachIndexed { idx, prof ->
                val shape = m3SegmentedShape(idx, agyProfiles.size)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(shape)
                        .background(if (prof.active) colors.heroContainer else colors.bgSurface)
                        .clickable(enabled = prof.signedIn && !prof.active) { onSwitchAgyAccount(prof.id) }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${strings.profileLabel} #${prof.id}" + if (prof.active) " · ${strings.active}" else "",
                            fontFamily = appFont,
                            fontWeight = FontWeight.Medium,
                            fontSize = 14.sp,
                            color = colors.textPrimary
                        )
                        Text(
                            text = when {
                                !prof.email.isNullOrBlank() -> prof.email
                                prof.signedIn -> if (strings.isId) "Tersimpan" else "Signed in"
                                else -> strings.notSignedIn
                            },
                            fontFamily = appFont,
                            fontSize = 12.sp,
                            color = colors.textSecondary
                        )
                    }
                    if (prof.signedIn) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.bgElevated)
                                .clickable { confirmLogoutProfile = prof }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Outlined.Logout, null, tint = colors.danger, modifier = Modifier.size(15.dp))
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.accent)
                                .clickable { onLoginAgyAccount(prof.id) }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Login, null, tint = colors.onAccent, modifier = Modifier.size(14.dp))
                                Text(strings.addAccount, fontFamily = appFont, fontSize = 12.sp, color = colors.onAccent)
                            }
                        }
                    }
                }
            }
        }

        val hasSignedInAgy = agyProfiles.any { it.signedIn }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            PagePillButton(
                icon = Icons.Outlined.Download,
                label = "Backup ZIP",
                containerColor = colors.bgSurface,
                contentColor = if (hasSignedInAgy) colors.textPrimary else colors.textTertiary,
                enabled = hasSignedInAgy,
                modifier = Modifier.weight(1f),
                onClick = onBackupAgyVault
            )
            PagePillButton(
                icon = Icons.Outlined.Upload,
                label = "Restore ZIP",
                containerColor = colors.bgSurface,
                contentColor = colors.textPrimary,
                modifier = Modifier.weight(1f),
                onClick = onRestoreAgyVault
            )
        }
    }
}
