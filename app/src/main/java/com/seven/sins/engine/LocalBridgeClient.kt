package com.seven.sins.engine

import android.content.Context
import android.util.Log
import com.seven.sins.runtime.CoreForegroundService
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.resolveStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Native Kotlin WebSocket + REST bridge client that connects directly to a local
 * Termux `agy-web` server (default http://127.0.0.1:8787) for live 2-way history,
 * session, workspace, account, and tool synchronization.
 */
class LocalBridgeClient(
    private val context: Context
) {
    companion object {
        private const val TAG = "LocalBridgeClient"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val fastHttpClient = httpClient.newBuilder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(3500, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var active = false
    @Volatile private var baseUrl = "http://127.0.0.1:8787"
    @Volatile private var languageProvider: () -> AppLang = { AppLang.AUTO }
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var reconnectAttempt = 0

    private val workingMessages = mutableListOf<ChatMessage>()
    private val pendingPermMap = LinkedHashMap<String, PermissionRequest>()
    private val lastEmitMs = AtomicLong(0L)
    @Volatile private var pendingThrottleEmit = false

    private val _uiState = MutableStateFlow(
        EngineUiState(
            engineMode = EngineMode.LOCAL_BRIDGE,
            bridgeConnected = false,
            bridgeUrl = baseUrl
        )
    )
    val uiState: StateFlow<EngineUiState> = _uiState.asStateFlow()

    private val _quotaState = MutableStateFlow(QuotaState())
    val quotaState: StateFlow<QuotaState> = _quotaState.asStateFlow()

    private val _oauthState = MutableStateFlow(OAuthState(isBridgeMode = true))
    val oauthState: StateFlow<OAuthState> = _oauthState.asStateFlow()

    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private fun currentStrings(): UiStrings = resolveStrings(languageProvider())

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return "http://127.0.0.1:8787"
        return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    private fun wsUrlFor(httpBase: String): String {
        val wsBase = when {
            httpBase.startsWith("https://") -> "wss://" + httpBase.removePrefix("https://")
            httpBase.startsWith("http://") -> "ws://" + httpBase.removePrefix("http://")
            else -> "ws://$httpBase"
        }
        return "$wsBase/ws"
    }

    suspend fun checkHealth(url: String = baseUrl): Boolean = withContext(Dispatchers.IO) {
        val norm = normalizeUrl(url)
        runCatching {
            val req = Request.Builder().url("$norm/api/health").get().build()
            fastHttpClient.newCall(req).execute().use { resp ->
                resp.isSuccessful
            }
        }.getOrDefault(false)
    }

    fun connect(url: String, langProvider: () -> AppLang) {
        val norm = normalizeUrl(url)
        baseUrl = norm
        languageProvider = langProvider
        active = true
        reconnectAttempt = 0
        reconnectJob?.cancel()
        closeWebSocketOnly()

        _uiState.value = _uiState.value.copy(
            engineMode = EngineMode.LOCAL_BRIDGE,
            bridgeUrl = norm,
            starting = true,
            needsLogin = false,
            lastError = null
        )
        openWebSocket(norm)
    }

    fun disconnect() {
        active = false
        reconnectJob?.cancel()
        reconnectJob = null
        closeWebSocketOnly()
        CoreForegroundService.stop(context)
        _uiState.value = _uiState.value.copy(
            engineMode = EngineMode.LOCAL_BRIDGE,
            ready = false,
            busy = false,
            starting = false,
            bridgeConnected = false,
            pendingPermissions = emptyList()
        )
    }

    suspend fun reconnectNow(): Result<Unit> = withContext(Dispatchers.IO) {
        val norm = baseUrl
        val ok = checkHealth(norm)
        if (!ok) {
            _uiState.value = _uiState.value.copy(
                ready = false,
                starting = false,
                bridgeConnected = false,
                lastError = currentStrings().toastBridgeUnavailable
            )
            return@withContext Result.failure(IllegalStateException(currentStrings().toastBridgeUnavailable))
        }
        connect(norm, languageProvider)
        Result.success(Unit)
    }

    private fun closeWebSocketOnly() {
        try {
            webSocket?.close(1000, "switch")
        } catch (_: Throwable) {
        }
        webSocket = null
    }

    private fun openWebSocket(url: String) {
        if (!active) return
        val req = Request.Builder().url(wsUrlFor(url)).build()
        val ws = httpClient.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(ws: WebSocket, response: Response) {
                if (!active || webSocket !== ws) {
                    ws.close(1000, "stale")
                    return
                }
                reconnectAttempt = 0
                Log.i(TAG, "Connected to Local Bridge: $url")
                _uiState.value = _uiState.value.copy(
                    engineMode = EngineMode.LOCAL_BRIDGE,
                    bridgeConnected = true,
                    bridgeUrl = url,
                    starting = false,
                    needsLogin = false,
                    lastError = null
                )
                scope.launch {
                    refreshSessions(manual = false)
                    refreshProfiles(fresh = false)
                }
            }

            override fun onMessage(ws: WebSocket, text: String) {
                if (!active || webSocket !== ws) return
                handleWsMessage(text)
            }

            override fun onClosed(ws: WebSocket, code: Int, reason: String) {
                if (webSocket === ws) {
                    webSocket = null
                    onDisconnected(null)
                }
            }

            override fun onFailure(ws: WebSocket, t: Throwable, response: Response?) {
                if (webSocket === ws) {
                    webSocket = null
                    onDisconnected(t.message)
                }
            }
        })
        webSocket = ws
    }

    private fun onDisconnected(reason: String?) {
        CoreForegroundService.stop(context)
        if (!active) return
        _uiState.value = _uiState.value.copy(
            engineMode = EngineMode.LOCAL_BRIDGE,
            ready = false,
            busy = false,
            starting = false,
            bridgeConnected = false,
            lastError = reason ?: currentStrings().bridgeOfflineStatus
        )
        scheduleReconnect()
    }

    private fun scheduleReconnect() {
        if (!active) return
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val delayMs = when (reconnectAttempt) {
                0 -> 1500L
                1 -> 3000L
                else -> 5000L
            }
            reconnectAttempt++
            delay(delayMs)
            if (active && webSocket == null) {
                openWebSocket(baseUrl)
            }
        }
    }

    private fun sendWs(obj: JSONObject): Boolean {
        val ws = webSocket ?: return false
        return ws.send(obj.toString())
    }

    private fun handleWsMessage(raw: String) {
        val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (msg.optString("type")) {
            "state" -> {
                msg.optJSONObject("state")?.let { applyStateSnapshot(it) }
            }
            "turn_start" -> {
                val uObj = msg.optJSONObject("userMessage")
                val uMsg = uObj?.let { parseChatMessage(it) }
                synchronized(stateLock) {
                    if (uMsg != null && workingMessages.none { it.id == uMsg.id }) {
                        workingMessages.add(uMsg)
                    }
                }
                _uiState.value = _uiState.value.copy(busy = true, lastError = null)
                emitMessagesNow()
                val st = currentStrings()
                val bodyPreview = uMsg?.text?.trim()?.take(60)?.ifBlank { st.notifProcessingAttachments }
                    ?: st.notifProcessingAttachments
                CoreForegroundService.startOrUpdate(
                    context,
                    title = st.notifWorkingTitle,
                    body = bodyPreview,
                    busy = true,
                    channelDesc = st.notifChannelDesc
                )
            }
            "update" -> {
                val sid = msg.optString("sessionId", "")
                val upd = msg.optJSONObject("update") ?: return
                if (sid.isNotBlank() && _uiState.value.sessionId != null && sid != _uiState.value.sessionId) {
                    return
                }
                handleSessionUpdate(upd)
            }
            "turn_end" -> {
                val errText = msg.optString("error", "").ifBlank { null }
                val newTitle = msg.optString("title", "").takeIf { it.isNotBlank() && it != "New Chat" }
                synchronized(stateLock) {
                    val lastIdx = workingMessages.lastIndex
                    if (lastIdx >= 0 && workingMessages[lastIdx].role == MessageRole.ASSISTANT) {
                        workingMessages[lastIdx] = workingMessages[lastIdx].copy(
                            streaming = false,
                            error = errText ?: workingMessages[lastIdx].error
                        )
                    } else if (!errText.isNullOrBlank()) {
                        workingMessages.add(
                            ChatMessage(
                                id = "err-${UUID.randomUUID()}",
                                role = MessageRole.SYSTEM,
                                text = errText,
                                error = errText
                            )
                        )
                    }
                    pendingPermMap.clear()
                }
                _uiState.value = _uiState.value.copy(
                    busy = false,
                    title = newTitle ?: _uiState.value.title,
                    lastError = errText
                )
                emitMessagesNow()
                CoreForegroundService.stop(context)
                scope.launch { refreshSessions(manual = false) }
            }
            "permission_request" -> {
                val r = msg.optJSONObject("request") ?: return
                val perm = parsePermissionRequest(r) ?: return
                synchronized(stateLock) { pendingPermMap[perm.rpcId] = perm }
                emitMessagesNow()
            }
            "permission_resolved" -> {
                val rpcId = msg.opt("rpcId")?.toString() ?: return
                synchronized(stateLock) { pendingPermMap.remove(rpcId) }
                emitMessagesNow()
            }
            "auto_approve" -> {
                _uiState.value = _uiState.value.copy(autoApprove = msg.optBoolean("enabled", false))
            }
            "config_updated" -> {
                msg.optJSONArray("configOptions")?.let { arr ->
                    _uiState.value = _uiState.value.copy(configOptions = parseConfigOptions(arr))
                }
            }
            "status" -> {
                val ready = msg.optBoolean("ready", _uiState.value.ready)
                val busy = msg.optBoolean("busy", false)
                val err = msg.optString("error", "").ifBlank { null }
                _uiState.value = _uiState.value.copy(ready = ready, busy = busy, lastError = err)
                if (!busy) CoreForegroundService.stop(context)
            }
            "error" -> {
                val err = msg.optString("message", "").ifBlank { null }
                if (err != null) {
                    _uiState.value = _uiState.value.copy(lastError = err)
                    _errors.tryEmit(err)
                }
            }
        }
    }

    private fun handleSessionUpdate(update: JSONObject) {
        val kind = update.optString("sessionUpdate", "")
        when (kind) {
            "config_option_update" -> {
                update.optJSONArray("configOptions")?.let {
                    _uiState.value = _uiState.value.copy(configOptions = parseConfigOptions(it))
                }
                return
            }
            "available_commands_update" -> {
                update.optJSONArray("availableCommands")?.let {
                    _uiState.value = _uiState.value.copy(availableCommands = parseCommands(it))
                }
                return
            }
            "session_info_update" -> {
                val t = update.optString("title", "")
                if (t.isNotBlank()) {
                    _uiState.value = _uiState.value.copy(title = t)
                }
                return
            }
            "usage_update" -> {
                val used = update.optLong("used", 0L)
                val size = update.optLong("size", 0L)
                if (size > 0L || used > 0L) {
                    _uiState.value = _uiState.value.copy(contextUsage = ContextUsage(used, size))
                }
                return
            }
        }

        val changed = synchronized(stateLock) {
            applyMessageUpdate(workingMessages, update)
        }
        if (changed) emitMessagesThrottled()
    }

    private fun getOrCreateAssistant(target: MutableList<ChatMessage>): Int {
        val lastIdx = target.lastIndex
        if (lastIdx >= 0 && target[lastIdx].role == MessageRole.ASSISTANT) return lastIdx
        target.add(
            ChatMessage(
                id = "asst-${UUID.randomUUID()}",
                role = MessageRole.ASSISTANT,
                streaming = true
            )
        )
        return target.lastIndex
    }

    private fun applyMessageUpdate(target: MutableList<ChatMessage>, update: JSONObject): Boolean {
        when (update.optString("sessionUpdate", "")) {
            "agent_message_chunk" -> {
                val content = update.optJSONObject("content") ?: return false
                if (content.optString("type") != "text") return false
                val delta = content.optString("text", "")
                if (delta.isEmpty()) return false
                val idx = getOrCreateAssistant(target)
                val cur = target[idx]
                target[idx] = cur.copy(text = cur.text + delta, streaming = true)
                return true
            }
            "agent_thought_chunk" -> {
                val content = update.optJSONObject("content") ?: return false
                if (content.optString("type") != "text") return false
                val delta = content.optString("text", "")
                if (delta.isEmpty()) return false
                val idx = getOrCreateAssistant(target)
                val cur = target[idx]
                target[idx] = cur.copy(thought = cur.thought + delta, streaming = true)
                return true
            }
            "tool_call", "tool_call_update" -> {
                val idx = getOrCreateAssistant(target)
                val cur = target[idx]
                val tid = update.optString("toolCallId", "tool-${cur.tools.size}")
                val existingIdx = cur.tools.indexOfFirst { it.toolCallId == tid }
                val existing = if (existingIdx >= 0) cur.tools[existingIdx] else null
                val rawIn = update.opt("rawInput")?.toString()?.takeIf { it != "null" }
                    ?: existing?.rawInput ?: ""
                val rawOut = extractToolOutput(update) ?: existing?.rawOutput ?: ""
                val updatedTool = ToolCallState(
                    toolCallId = tid,
                    name = update.optString("name", "").ifBlank { existing?.name ?: "tool" },
                    title = update.optString("title", "").ifBlank {
                        existing?.title ?: update.optString("name", "Tool")
                    },
                    status = update.optString("status", "").ifBlank { existing?.status ?: "in_progress" },
                    kind = update.optString("kind", "").ifBlank { existing?.kind ?: "" },
                    rawInput = formatToolDetail(rawIn),
                    rawOutput = rawOut
                )
                val newTools = cur.tools.toMutableList()
                if (existingIdx >= 0) newTools[existingIdx] = updatedTool else newTools.add(updatedTool)
                target[idx] = cur.copy(tools = newTools)
                return true
            }
            "plan" -> {
                val arr = update.optJSONArray("entries") ?: return false
                val entries = mutableListOf<PlanEntry>()
                for (i in 0 until arr.length()) {
                    val e = arr.optJSONObject(i) ?: continue
                    entries.add(
                        PlanEntry(
                            content = e.optString("content", ""),
                            status = e.optString("status", "pending"),
                            priority = e.optString("priority", "")
                        )
                    )
                }
                val idx = getOrCreateAssistant(target)
                target[idx] = target[idx].copy(plan = entries)
                return true
            }
        }
        return false
    }

    private fun applyStateSnapshot(st: JSONObject) {
        val msgsArr = st.optJSONArray("messages") ?: JSONArray()
        val parsedMsgs = mutableListOf<ChatMessage>()
        for (i in 0 until msgsArr.length()) {
            msgsArr.optJSONObject(i)?.let { parsedMsgs.add(parseChatMessage(it)) }
        }

        val permsArr = st.optJSONArray("pendingPermissions") ?: JSONArray()
        val parsedPerms = LinkedHashMap<String, PermissionRequest>()
        for (i in 0 until permsArr.length()) {
            permsArr.optJSONObject(i)?.let { obj ->
                parsePermissionRequest(obj)?.let { parsedPerms[it.rpcId] = it }
            }
        }

        synchronized(stateLock) {
            workingMessages.clear()
            workingMessages.addAll(parsedMsgs)
            pendingPermMap.clear()
            pendingPermMap.putAll(parsedPerms)
        }

        val agentInfo = st.optJSONObject("agentInfo")
        val tierObj = st.optJSONObject("tier")
        val accObj = st.optJSONObject("account")
        val profArr = st.optJSONArray("profiles")
        val profiles = if (profArr != null) parseProfiles(profArr) else _uiState.value.profiles
        val rawTitle = st.optString("title", "")
        val cleanTitle = if (parsedMsgs.isEmpty() && rawTitle == "New Chat") "" else rawTitle
        val ctxObj = st.optJSONObject("contextUsage")
        val ctxUsage = if (ctxObj != null) {
            ContextUsage(ctxObj.optLong("used", 0L), ctxObj.optLong("size", 0L))
        } else null
        val busy = st.optBoolean("busy", false)

        _uiState.value = _uiState.value.copy(
            engineMode = EngineMode.LOCAL_BRIDGE,
            bridgeConnected = true,
            bridgeUrl = baseUrl,
            ready = st.optBoolean("ready", true),
            busy = busy,
            starting = false,
            needsLogin = false,
            agentName = agentInfo?.optString("name", "Antigravity") ?: "Antigravity",
            agentVersion = agentInfo?.optString("version", "") ?: "",
            tierName = tierObj?.optString("name", "") ?: "",
            activeProfile = st.optString("activeProfile", "1").ifBlank { "1" },
            activeEmail = accObj?.optString("email", "")?.ifBlank { null } ?: _uiState.value.activeEmail,
            profiles = profiles,
            sessionId = st.optString("sessionId", "").ifBlank { null },
            cwd = st.optString("cwd", "").ifBlank { _uiState.value.cwd },
            title = cleanTitle,
            messages = parsedMsgs,
            configOptions = st.optJSONArray("configOptions")?.let { parseConfigOptions(it) }
                ?: _uiState.value.configOptions,
            availableCommands = st.optJSONArray("availableCommands")?.let { parseCommands(it) }
                ?: _uiState.value.availableCommands,
            contextUsage = ctxUsage,
            autoApprove = st.optBoolean("autoApprove", _uiState.value.autoApprove),
            pendingPermissions = parsedPerms.values.toList(),
            lastError = null
        )

        if (!busy) {
            CoreForegroundService.stop(context)
        }
    }

    private fun emitMessagesNow() {
        val (msgsCopy, permsCopy) = synchronized(stateLock) {
            workingMessages.toList() to pendingPermMap.values.toList()
        }
        lastEmitMs.set(System.currentTimeMillis())
        _uiState.value = _uiState.value.copy(
            messages = msgsCopy,
            pendingPermissions = permsCopy
        )
    }

    private fun emitMessagesThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastEmitMs.get() >= 32L) {
            emitMessagesNow()
        } else if (!pendingThrottleEmit) {
            pendingThrottleEmit = true
            scope.launch {
                delay(32L)
                pendingThrottleEmit = false
                emitMessagesNow()
            }
        }
    }

    // ---- Actions (REST + WS) ----

    suspend fun sendPrompt(text: String, localAttachments: List<AttachmentMeta> = emptyList()) =
        withContext(Dispatchers.IO) {
            if (!_uiState.value.bridgeConnected || webSocket == null) {
                throw IllegalStateException(currentStrings().toastBridgeUnavailable)
            }
            if (_uiState.value.busy) {
                throw IllegalStateException(currentStrings().errAgentBusy)
            }

            val uploadedJson = JSONArray()
            if (localAttachments.isNotEmpty()) {
                val mp = MultipartBody.Builder().setType(MultipartBody.FORM)
                var count = 0
                for (att in localAttachments) {
                    val file = File(att.path)
                    if (!file.isFile) continue
                    val mime = att.mimeType.ifBlank { "application/octet-stream" }
                    mp.addFormDataPart(
                        "files",
                        att.name,
                        file.asRequestBody(mime.toMediaTypeOrNull())
                    )
                    count++
                }
                if (count > 0) {
                    val req = Request.Builder()
                        .url("$baseUrl/api/upload")
                        .post(mp.build())
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            throw RuntimeException("Upload failed (${resp.code}): $body")
                        }
                        val j = JSONObject(body)
                        val arr = j.optJSONArray("attachments") ?: JSONArray()
                        for (i in 0 until arr.length()) {
                            uploadedJson.put(arr.get(i))
                        }
                    }
                }
            }

            val sent = sendWs(JSONObject().apply {
                put("type", "prompt")
                put("text", text)
                put("attachments", uploadedJson)
            })
            if (!sent) {
                throw IllegalStateException(currentStrings().toastBridgeUnavailable)
            }
        }

    fun cancelTurn() {
        sendWs(JSONObject().put("type", "cancel"))
    }

    fun resolvePermission(rpcId: String, optionId: String, enableAutoApprove: Boolean) {
        val perm = synchronized(stateLock) { pendingPermMap.remove(rpcId) }
        val idVal: Any = if (perm?.rpcIdIsNumeric == true) rpcId.toLongOrNull() ?: rpcId else rpcId
        sendWs(JSONObject().apply {
            put("type", "permission_response")
            put("rpcId", idVal)
            put("optionId", optionId)
            put("enableAutoApprove", enableAutoApprove)
        })
        emitMessagesNow()
    }

    fun setAutoApprove(enabled: Boolean) {
        _uiState.value = _uiState.value.copy(autoApprove = enabled)
        sendWs(JSONObject().apply {
            put("type", "set_auto_approve")
            put("enabled", enabled)
        })
    }

    suspend fun setConfigOption(configId: String, value: String) = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            put("configId", configId)
            put("value", value)
        }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder().url("$baseUrl/api/config").post(body).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException(parseErrorMsg(raw, "Config update failed"))
            val j = JSONObject(raw)
            j.optJSONArray("configOptions")?.let {
                _uiState.value = _uiState.value.copy(configOptions = parseConfigOptions(it))
            }
        }
    }

    suspend fun newSession(cwd: String? = null) = withContext(Dispatchers.IO) {
        val payload = JSONObject().apply {
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        }.toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder().url("$baseUrl/api/sessions/new").post(payload).build()
        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw RuntimeException(parseErrorMsg(raw, "Failed to create chat"))
            val j = JSONObject(raw)
            j.optJSONObject("state")?.let { applyStateSnapshot(it) }
        }
    }

    suspend fun loadSession(sessionId: String, cwd: String? = null, title: String? = null) =
        withContext(Dispatchers.IO) {
            val payload = JSONObject().apply {
                put("sessionId", sessionId)
                if (!cwd.isNullOrBlank()) put("cwd", cwd)
                if (!title.isNullOrBlank()) put("title", title)
            }.toString().toRequestBody(JSON_MEDIA)
            val req = Request.Builder().url("$baseUrl/api/sessions/load").post(payload).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw RuntimeException(parseErrorMsg(raw, "Failed to load conversation"))
                val j = JSONObject(raw)
                j.optJSONObject("state")?.let { applyStateSnapshot(it) }
            }
        }

    suspend fun deleteSession(sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("$baseUrl/api/sessions/$sessionId").delete().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw RuntimeException(parseErrorMsg(raw, currentStrings().errDeleteFailed))
                }
            }
            _uiState.value = _uiState.value.copy(
                sessions = _uiState.value.sessions.filterNot { it.sessionId == sessionId }
            )
            Unit
        }
    }

    suspend fun refreshSessions(manual: Boolean = false) = withContext(Dispatchers.IO) {
        val startedAt = System.currentTimeMillis()
        _uiState.value = _uiState.value.copy(sessionsLoading = true)
        try {
            val req = Request.Builder().url("$baseUrl/api/sessions").get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) throw RuntimeException(parseErrorMsg(raw, "Sessions fetch failed"))
                val arr = JSONObject(raw).optJSONArray("sessions") ?: JSONArray()
                val list = mutableListOf<SessionSummary>()
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val sid = s.optString("sessionId", "")
                    if (sid.isBlank()) continue
                    list.add(
                        SessionSummary(
                            sessionId = sid,
                            title = s.optString("title", "").ifBlank { currentStrings().defaultConversationTitle },
                            cwd = s.optString("cwd", ""),
                            updatedAt = parseTimestamp(s.optString("updatedAt", ""))
                        )
                    )
                }
                if (manual) {
                    val elapsed = System.currentTimeMillis() - startedAt
                    if (elapsed < 450L) delay(450L - elapsed)
                }
                _uiState.value = _uiState.value.copy(sessions = list, sessionsLoading = false)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "refreshSessions failed", t)
            if (manual) {
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed < 450L) delay(450L - elapsed)
            }
            _uiState.value = _uiState.value.copy(sessionsLoading = false)
        }
    }

    suspend fun refreshProfiles(fresh: Boolean = false) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("$baseUrl/api/profiles?fresh=${if (fresh) 1 else 0}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val j = JSONObject(resp.body?.string().orEmpty())
                val arr = j.optJSONArray("profiles") ?: return@use
                val list = parseProfiles(arr)
                val activeId = j.optString("active", _uiState.value.activeProfile)
                val activeEmail = list.firstOrNull { it.id == activeId }?.email ?: _uiState.value.activeEmail
                _uiState.value = _uiState.value.copy(
                    activeProfile = activeId,
                    activeEmail = activeEmail,
                    profiles = list
                )
            }
        }
    }

    suspend fun switchProfile(targetId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().put("id", targetId).toString().toRequestBody(JSON_MEDIA)
            val req = Request.Builder().url("$baseUrl/api/profiles/switch").post(payload).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val j = runCatching { JSONObject(raw) }.getOrNull()
                if (resp.code == 409 || j?.optBoolean("needLogin") == true) {
                    throw IllegalStateException("NEED_LOGIN:$targetId")
                }
                if (!resp.isSuccessful) {
                    throw RuntimeException(parseErrorMsg(raw, "Account switch failed"))
                }
                j?.optJSONObject("state")?.let { applyStateSnapshot(it) }
                refreshProfiles(fresh = false)
            }
            Unit
        }
    }

    suspend fun startOAuthLogin(
        profileId: String,
        onOpenUrl: (String) -> Unit
    ): Result<String> = withContext(Dispatchers.IO) {
        val st = currentStrings()
        _oauthState.value = OAuthState(
            active = true,
            profileId = profileId,
            isBridgeMode = true,
            statusMessage = if (st.isId) "Menyiapkan link login di Termux server..." else "Preparing sign-in link on Termux server...",
            awaitingManualCode = false,
            verifying = false,
            error = null
        )
        runCatching {
            val payload = JSONObject().put("profileId", profileId).toString().toRequestBody(JSON_MEDIA)
            val req = Request.Builder().url("$baseUrl/api/auth/login/start").post(payload).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 404) {
                    throw IllegalStateException(
                        if (st.isId) "Jalankan `agy-web restart` di Termux dulu untuk aktifkan login di aplikasi."
                        else "Run `agy-web restart` in Termux first to enable in-app sign-in."
                    )
                }
                val j = runCatching { JSONObject(raw) }.getOrNull()
                if (!resp.isSuccessful || j == null || !j.optBoolean("ok")) {
                    throw RuntimeException(parseErrorMsg(raw, "Failed to start Termux login"))
                }
                val loginId = j.optString("loginId", "").ifBlank { null }
                val authUrl = j.optString("authUrl", "").ifBlank {
                    throw RuntimeException("Termux server did not return OAuth URL")
                }
                _oauthState.value = OAuthState(
                    active = true,
                    profileId = profileId,
                    loginId = loginId,
                    isBridgeMode = true,
                    authUrl = authUrl,
                    statusMessage = if (st.isId) {
                        "Login Google di browser, lalu tempel kode otorisasi atau URL callback di bawah."
                    } else {
                        "Sign in with Google in browser, then paste the authorization code or callback URL below."
                    },
                    awaitingManualCode = true,
                    verifying = false,
                    error = null
                )
                onOpenUrl(authUrl)
                authUrl
            }
        }.onFailure { err ->
            _oauthState.value = OAuthState(
                active = false,
                profileId = profileId,
                isBridgeMode = true,
                error = err.message ?: "Login failed"
            )
        }
    }

    suspend fun submitOAuthCode(code: String): Result<String> = withContext(Dispatchers.IO) {
        val clean = code.trim()
        val cur = _oauthState.value
        val st = currentStrings()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException(if (st.isId) "Kode kosong" else "Empty code"))
        }
        _oauthState.value = cur.copy(
            awaitingManualCode = false,
            verifying = true,
            error = null,
            statusMessage = if (st.isId) "Memverifikasi kode di Termux server..." else "Verifying code on Termux server..."
        )
        runCatching {
            val payload = JSONObject().apply {
                put("code", clean)
                if (!cur.loginId.isNullOrBlank()) put("loginId", cur.loginId)
            }.toString().toRequestBody(JSON_MEDIA)
            val req = Request.Builder().url("$baseUrl/api/auth/login/submit").post(payload).build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val j = runCatching { JSONObject(raw) }.getOrNull()
                if (!resp.isSuccessful || j == null || !j.optBoolean("ok")) {
                    throw RuntimeException(parseErrorMsg(raw, if (st.isId) "Verifikasi kode gagal" else "Code verification failed"))
                }
                j.optJSONObject("state")?.let { applyStateSnapshot(it) }
                refreshProfiles(fresh = false)
                _oauthState.value = OAuthState(isBridgeMode = true)
                j.optString("email", "")
            }
        }.onFailure { err ->
            _oauthState.value = OAuthState(
                active = false,
                profileId = cur.profileId,
                isBridgeMode = true,
                error = err.message ?: "Verification failed"
            )
        }
    }

    fun cancelOAuthLogin() {
        val lid = _oauthState.value.loginId
        _oauthState.value = OAuthState(isBridgeMode = true)
        scope.launch {
            runCatching {
                val payload = JSONObject().apply {
                    if (!lid.isNullOrBlank()) put("loginId", lid)
                }.toString().toRequestBody(JSON_MEDIA)
                val req = Request.Builder().url("$baseUrl/api/auth/login/cancel").post(payload).build()
                fastHttpClient.newCall(req).execute().close()
            }
        }
    }

    suspend fun refreshQuota(force: Boolean = false) = withContext(Dispatchers.IO) {
        _quotaState.value = _quotaState.value.copy(loading = true, error = null)
        try {
            val req = Request.Builder()
                .url("$baseUrl/api/usage?fresh=${if (force) 1 else 0}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw RuntimeException(parseErrorMsg(raw, currentStrings().errQuotaFailed))
                }
                val j = JSONObject(raw)
                val rowsArr = j.optJSONArray("rows") ?: JSONArray()
                val rows = mutableListOf<QuotaRow>()
                for (i in 0 until rowsArr.length()) {
                    val r = rowsArr.optJSONObject(i) ?: continue
                    val pct = if (r.has("percent") && !r.isNull("percent")) r.optInt("percent") else null
                    rows.add(
                        QuotaRow(
                            group = r.optString("group", "Models"),
                            label = r.optString("label", "Limit"),
                            remaining = r.optString("remaining", "?"),
                            percent = pct,
                            disabled = r.optBoolean("disabled", false),
                            resetAt = r.optString("resetAt", "").ifBlank { null },
                            description = r.optString("description", "").ifBlank { null }
                        )
                    )
                }
                val email = j.optJSONObject("account")?.optString("email", "")?.ifBlank { null }
                    ?: _uiState.value.activeEmail
                val tier = j.optJSONObject("tier")?.optString("name", "")?.ifBlank { null }
                    ?: _uiState.value.tierName
                _quotaState.value = QuotaState(
                    loading = false,
                    rows = rows,
                    email = email,
                    tier = tier,
                    updatedAt = System.currentTimeMillis()
                )
            }
        } catch (t: Throwable) {
            _quotaState.value = _quotaState.value.copy(
                loading = false,
                error = t.message ?: currentStrings().errQuotaFailed
            )
        }
    }

    suspend fun listDirectory(path: String?): Triple<List<DirEntry>, String?, List<DirEntry>> =
        withContext(Dispatchers.IO) {
            val emptyResult: Triple<List<DirEntry>, String?, List<DirEntry>> =
                Triple(emptyList(), null, emptyList())
            runCatching<Triple<List<DirEntry>, String?, List<DirEntry>>> {
                val q = if (!path.isNullOrBlank()) {
                    "?path=" + URLEncoder.encode(path, "UTF-8")
                } else ""
                val req = Request.Builder().url("$baseUrl/api/dirs$q").get().build()
                httpClient.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) return@use emptyResult
                    val j = JSONObject(raw)
                    val dirs = mutableListOf<DirEntry>()
                    j.optJSONArray("dirs")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val d = arr.optJSONObject(i) ?: continue
                            dirs.add(DirEntry(d.optString("name"), d.optString("path"), true))
                        }
                    }
                    val presets = mutableListOf<DirEntry>()
                    j.optJSONArray("presets")?.let { arr ->
                        for (i in 0 until arr.length()) {
                            val p = arr.optJSONObject(i) ?: continue
                            presets.add(DirEntry(p.optString("name"), p.optString("path"), true))
                        }
                    }
                    val parent = j.optString("parent", "").ifBlank { null }
                    Triple(dirs.toList(), parent, presets.toList())
                }
            }.getOrDefault(emptyResult)
        }

    suspend fun readFilePreview(path: String): FilePreviewData = withContext(Dispatchers.IO) {
        val cleanPath = path.removePrefix("file://").substringBefore('#')
        runCatching {
            val encoded = URLEncoder.encode(cleanPath, "UTF-8")
            val req = Request.Builder().url("$baseUrl/api/file?path=$encoded").get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use FilePreviewData(
                        path = cleanPath,
                        name = cleanPath.substringAfterLast('/'),
                        kind = AttachmentKind.FILE,
                        size = 0L,
                        error = parseErrorMsg(raw, "Failed to read file")
                    )
                }
                val j = JSONObject(raw)
                val kindStr = j.optString("kind", "text").lowercase(Locale.US)
                val kind = when (kindStr) {
                    "image" -> AttachmentKind.IMAGE
                    "video" -> AttachmentKind.VIDEO
                    "audio" -> AttachmentKind.AUDIO
                    "pdf" -> AttachmentKind.PDF
                    else -> AttachmentKind.FILE
                }
                val rawUrl = j.optString("rawUrl", "")
                val resolvedPath = if (rawUrl.startsWith("/")) "$baseUrl$rawUrl" else j.optString("path", cleanPath)
                FilePreviewData(
                    path = resolvedPath,
                    name = j.optString("name", cleanPath.substringAfterLast('/')),
                    kind = kind,
                    size = j.optLong("size", 0L),
                    content = j.optString("content", ""),
                    truncated = j.optBoolean("truncated", false)
                )
            }
        }.getOrElse { t ->
            FilePreviewData(
                path = cleanPath,
                name = cleanPath.substringAfterLast('/'),
                kind = AttachmentKind.FILE,
                size = 0L,
                error = t.message ?: "Failed to read file"
            )
        }
    }

    // ---- JSON Parsers ----

    private fun parseChatMessage(o: JSONObject): ChatMessage {
        val role = when (o.optString("role", "assistant").lowercase(Locale.US)) {
            "user" -> MessageRole.USER
            "system" -> MessageRole.SYSTEM
            else -> MessageRole.ASSISTANT
        }

        val atts = mutableListOf<AttachmentMeta>()
        o.optJSONArray("attachments")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val url = a.optString("url", "")
                val preview = when {
                    url.startsWith("http://") || url.startsWith("https://") || url.startsWith("data:") -> url
                    url.startsWith("/") -> "$baseUrl$url"
                    else -> null
                }
                val kind = when (a.optString("kind", "file").lowercase(Locale.US)) {
                    "image" -> AttachmentKind.IMAGE
                    "video" -> AttachmentKind.VIDEO
                    "audio" -> AttachmentKind.AUDIO
                    "pdf" -> AttachmentKind.PDF
                    else -> AttachmentKind.FILE
                }
                atts.add(
                    AttachmentMeta(
                        id = a.optString("id").ifBlank { "att-${UUID.randomUUID()}" },
                        name = a.optString("name", "attachment"),
                        savedName = a.optString("savedName", ""),
                        path = a.optString("path", ""),
                        mimeType = a.optString("mimeType", ""),
                        size = a.optLong("size", 0L),
                        kind = kind,
                        sentNative = a.optBoolean("sentNative", false),
                        previewUrl = preview
                    )
                )
            }
        }

        val toolsList = mutableListOf<ToolCallState>()
        val toolsObj = o.optJSONObject("tools")
        val orderArr = o.optJSONArray("toolOrder")
        if (toolsObj != null) {
            val keys = mutableListOf<String>()
            if (orderArr != null) {
                for (i in 0 until orderArr.length()) {
                    val k = orderArr.optString(i, "")
                    if (k.isNotBlank()) keys.add(k)
                }
            } else {
                toolsObj.keys().forEach { keys.add(it) }
            }
            for (k in keys) {
                val t = toolsObj.optJSONObject(k) ?: continue
                val rawIn = t.opt("rawInput")?.toString()?.takeIf { it != "null" } ?: ""
                val rawOut = extractToolOutput(t) ?: ""
                toolsList.add(
                    ToolCallState(
                        toolCallId = t.optString("toolCallId", k),
                        name = t.optString("name", "tool"),
                        title = t.optString("title", "").ifBlank { t.optString("name", "Tool") },
                        status = t.optString("status", "completed"),
                        kind = t.optString("kind", ""),
                        rawInput = formatToolDetail(rawIn),
                        rawOutput = rawOut
                    )
                )
            }
        }

        val planList = mutableListOf<PlanEntry>()
        o.optJSONArray("plan")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                planList.add(
                    PlanEntry(
                        content = p.optString("content", ""),
                        status = p.optString("status", "pending"),
                        priority = p.optString("priority", "")
                    )
                )
            }
        }

        return ChatMessage(
            id = o.optString("id").ifBlank { "msg-${UUID.randomUUID()}" },
            role = role,
            text = o.optString("text", ""),
            thought = o.optString("thought", ""),
            attachments = atts,
            tools = toolsList,
            plan = planList,
            streaming = o.optBoolean("streaming", false),
            timestamp = o.optLong("ts", System.currentTimeMillis()),
            error = o.optString("error", "").ifBlank { null }
        )
    }

    private fun parsePermissionRequest(o: JSONObject): PermissionRequest? {
        val rawId = o.opt("rpcId") ?: return null
        val isNum = rawId is Number
        val tc = o.optJSONObject("toolCall")
        val optsArr = o.optJSONArray("options") ?: JSONArray()
        val opts = mutableListOf<PermissionOption>()
        for (i in 0 until optsArr.length()) {
            val op = optsArr.optJSONObject(i) ?: continue
            opts.add(
                PermissionOption(
                    optionId = op.optString("optionId"),
                    name = op.optString("name", op.optString("optionId")),
                    kind = op.optString("kind", "")
                )
            )
        }
        val rawIn = tc?.opt("rawInput")?.toString()?.takeIf { it != "null" } ?: ""
        return PermissionRequest(
            rpcId = rawId.toString(),
            rpcIdIsNumeric = isNum,
            sessionId = o.optString("sessionId", ""),
            toolTitle = tc?.optString("title", "")?.ifBlank { tc.optString("name", "Tool") } ?: "Tool",
            toolName = tc?.optString("name", "tool") ?: "tool",
            toolDetail = formatToolDetail(rawIn),
            options = opts,
            createdAt = o.optLong("createdAt", System.currentTimeMillis())
        )
    }

    private fun parseProfiles(arr: JSONArray): List<AccountProfile> {
        val out = mutableListOf<AccountProfile>()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val email = p.optString("email", "").ifBlank { null }
            val signedIn = if (p.has("signedIn")) p.optBoolean("signedIn", false) else !email.isNullOrBlank()
            out.add(
                AccountProfile(
                    id = p.optString("id", "1"),
                    email = email,
                    signedIn = signedIn,
                    active = p.optBoolean("active", false)
                )
            )
        }
        return out
    }

    private fun parseConfigOptions(arr: JSONArray): List<ConfigOptionGroup> {
        val out = mutableListOf<ConfigOptionGroup>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val itemsArr = o.optJSONArray("options") ?: JSONArray()
            val items = mutableListOf<ConfigOptionItem>()
            for (j in 0 until itemsArr.length()) {
                val it = itemsArr.optJSONObject(j) ?: continue
                items.add(
                    ConfigOptionItem(
                        value = it.optString("value"),
                        name = it.optString("name", it.optString("value")),
                        description = it.optString("description", "")
                    )
                )
            }
            out.add(
                ConfigOptionGroup(
                    id = o.optString("id"),
                    name = o.optString("name", o.optString("id")),
                    category = o.optString("category", ""),
                    currentValue = o.optString("currentValue", ""),
                    options = items
                )
            )
        }
        return out
    }

    private fun parseCommands(arr: JSONArray): List<SlashCommandItem> {
        val out = mutableListOf<SlashCommandItem>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            val name = c.optString("name", "").trimStart('/')
            if (name.isNotBlank()) {
                out.add(SlashCommandItem(name = name, description = c.optString("description", "")))
            }
        }
        return out
    }

    private fun extractToolOutput(update: JSONObject): String? {
        val raw = update.opt("rawOutput")?.toString()?.takeIf { it != "null" && it.isNotBlank() }
        if (raw != null) return raw.take(4000)
        val contentArr = update.optJSONArray("content") ?: return null
        val sb = StringBuilder()
        for (i in 0 until contentArr.length()) {
            val item = contentArr.optJSONObject(i) ?: continue
            val inner = item.optJSONObject("content")
            val text = inner?.optString("text", "") ?: item.optString("text", "")
            if (text.isNotBlank()) sb.appendLine(text)
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }?.take(4000)
    }

    private fun formatToolDetail(raw: String): String {
        val t = raw.trim()
        if (t.isEmpty() || t == "{}") return ""
        return runCatching {
            val j = JSONObject(t)
            j.optString("CommandLine").takeIf { it.isNotBlank() }
                ?: j.optString("command").takeIf { it.isNotBlank() }
                ?: j.optString("Path").takeIf { it.isNotBlank() }
                ?: j.optString("path").takeIf { it.isNotBlank() }
                ?: j.optString("query").takeIf { it.isNotBlank() }
                ?: j.toString(2).take(1200)
        }.getOrElse { t.take(1200) }
    }

    private fun parseTimestamp(raw: String): Long {
        if (raw.isBlank()) return 0L
        raw.toLongOrNull()?.let { return if (it < 10_000_000_000L) it * 1000L else it }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX"
        )
        for (p in patterns) {
            runCatching {
                val fmt = SimpleDateFormat(p, Locale.US)
                fmt.timeZone = TimeZone.getTimeZone("UTC")
                return fmt.parse(raw)?.time ?: 0L
            }
        }
        return 0L
    }

    private fun parseErrorMsg(raw: String, fallback: String): String {
        return runCatching {
            JSONObject(raw).optString("error", "").ifBlank { null }
        }.getOrNull() ?: raw.take(180).ifBlank { fallback }
    }
}
