package com.seven.sins.engine

import android.content.Context
import com.seven.sins.runtime.CoreForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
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
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

private fun JSONObject.optNullableString(key: String): String? =
    if (isNull(key)) null else optString(key, "").ifBlank { null }

class DaemonClient(private val context: Context) {
    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val longHttp by lazy {
        http.newBuilder()
            .readTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private val probeHttp by lazy {
        http.newBuilder()
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .writeTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    private val _uiState = MutableStateFlow(EngineUiState())
    val uiState: StateFlow<EngineUiState> = _uiState.asStateFlow()

    private val _runtimeState = MutableStateFlow(ContainerRuntimeState())
    val runtimeState: StateFlow<ContainerRuntimeState> = _runtimeState.asStateFlow()

    private val _providers = MutableStateFlow<List<CustomProvider>>(emptyList())
    val providers: StateFlow<List<CustomProvider>> = _providers.asStateFlow()

    private val _memories = MutableStateFlow(MemoryState())
    val memories: StateFlow<MemoryState> = _memories.asStateFlow()

    private val _quota = MutableStateFlow(QuotaState())
    val quota: StateFlow<QuotaState> = _quota.asStateFlow()

    private val _oauth = MutableStateFlow(OAuthState())
    val oauth: StateFlow<OAuthState> = _oauth.asStateFlow()

    private val _uploadsBytes = MutableStateFlow(0L)
    val uploadsBytes: StateFlow<Long> = _uploadsBytes.asStateFlow()

    @Volatile private var baseUrl: String = "http://127.0.0.1:8787"
    @Volatile private var authToken: String = ""
    @Volatile private var wantConnected: Boolean = false
    @Volatile private var activeSocket: WebSocket? = null
    private val wsGeneration = AtomicLong(0L)
    private val reconnectAttempts = AtomicInteger(0)
    private var reconnectJob: Job? = null
    private var oauthPollJob: Job? = null

    fun hasCredentials(): Boolean = authToken.isNotBlank()

    fun setConnecting(connecting: Boolean) {
        _uiState.update { it.copy(connecting = connecting) }
    }

    fun authorizedMediaUrl(relativeOrAbsolute: String?): String? {
        if (relativeOrAbsolute.isNullOrBlank()) return null
        val full = if (relativeOrAbsolute.startsWith("http://") || relativeOrAbsolute.startsWith("https://")) {
            relativeOrAbsolute
        } else {
            "${baseUrl.trimEnd('/')}/${relativeOrAbsolute.trimStart('/')}"
        }
        if (authToken.isBlank() || full.contains("token=")) return full
        val sep = if (full.contains('?')) '&' else '?'
        return "$full${sep}token=$authToken"
    }

    suspend fun fastConnect(url: String, token: String): Boolean {
        val cleanUrl = url.trim().trimEnd('/')
        val cleanTok = token.trim()
        if (cleanUrl.isBlank() || cleanTok.isBlank()) return false
        baseUrl = cleanUrl
        authToken = cleanTok
        wantConnected = true
        reconnectAttempts.set(0)
        _uiState.update { it.copy(connecting = true, daemonUrl = cleanUrl, lastError = null) }

        val stateRes = withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$cleanUrl/api/state")
                    .header("Authorization", "Bearer $cleanTok")
                    .get()
                    .build()
                probeHttp.newCall(req).execute().use { resp ->
                    val body = resp.body.string()
                    if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                    JSONObject(body)
                }
            }
        }
        val stateJson = stateRes.getOrNull()
        if (stateJson == null) {
            wantConnected = false
            return false
        }
        applyHubState(stateJson)
        openWebSocket()
        scope.launch {
            refreshRuntimeStatus()
            refreshProviders()
            refreshMemories()
            refreshUploadsBytes()
        }
        return true
    }

    fun connect(url: String, token: String) {
        baseUrl = url.trim().trimEnd('/')
        authToken = token.trim()
        wantConnected = true
        reconnectAttempts.set(0)
        _uiState.update { it.copy(connecting = true, daemonUrl = baseUrl, lastError = null) }
        openWebSocket()
        scope.launch {
            refreshAllMetadata()
        }
    }

    fun reconnectNow() {
        if (!wantConnected || authToken.isBlank()) return
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempts.set(0)
        if (!_uiState.value.connected || activeSocket == null) {
            _uiState.update { it.copy(connecting = true, lastError = null) }
            openWebSocket()
        }
        scope.launch {
            val res = getJson("/api/state")
            res.onSuccess { applyHubState(it) }
                .onFailure {
                    if (wantConnected) {
                        _uiState.update { st -> st.copy(connected = false, connecting = true) }
                        openWebSocket()
                    }
                }
        }
    }

    fun disconnect() {
        wantConnected = false
        wsGeneration.incrementAndGet()
        reconnectAttempts.set(0)
        reconnectJob?.cancel()
        reconnectJob = null
        oauthPollJob?.cancel()
        oauthPollJob = null
        runCatching { activeSocket?.close(1000, "disconnect") }
        activeSocket = null
        CoreForegroundService.release(context, "turn")
        CoreForegroundService.release(context, "runtime")
        _uiState.update { it.copy(connected = false, connecting = false, busy = false) }
    }

    fun close() {
        disconnect()
        scope.cancel()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun openWebSocket() {
        if (!wantConnected || authToken.isBlank()) return
        val gen = wsGeneration.incrementAndGet()
        runCatching { activeSocket?.close(1000, "reconnect") }
        activeSocket = null

        val wsUrl = baseUrl
            .replaceFirst("https://", "wss://")
            .replaceFirst("http://", "ws://") + "/ws"

        val req = Request.Builder()
            .url(wsUrl)
            .header("Authorization", "Bearer $authToken")
            .build()

        val ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (wsGeneration.get() != gen) {
                    webSocket.close(1000, "stale")
                    return
                }
                reconnectAttempts.set(0)
                _uiState.update { it.copy(connected = true, connecting = false, lastError = null) }
                scope.launch { refreshAllMetadata() }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (wsGeneration.get() != gen) return
                handleWsEvent(text)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (wsGeneration.get() != gen) return
                onDisconnected("Disconnected")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (wsGeneration.get() != gen) return
                onDisconnected(t.message ?: "Daemon unreachable")
            }
        })
        if (wsGeneration.get() == gen) {
            activeSocket = ws
        } else {
            ws.close(1000, "superseded")
        }
    }

    private fun onDisconnected(reason: String) {
        activeSocket = null
        CoreForegroundService.release(context, "turn")
        if (!wantConnected) {
            _uiState.update { it.copy(connected = false, connecting = false, busy = false, lastError = reason) }
            return
        }
        val attempt = reconnectAttempts.incrementAndGet()
        val quickRetry = attempt <= 2
        val backoffMs = when (attempt) {
            1 -> 350L
            2 -> 1000L
            else -> 2500L
        }
        _uiState.update {
            it.copy(
                connected = false,
                connecting = quickRetry,
                busy = false,
                lastError = if (quickRetry) null else reason
            )
        }
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(backoffMs)
            if (isActive && wantConnected) {
                openWebSocket()
            }
        }
    }

    private fun handleWsEvent(raw: String) {
        val j = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (j.optString("type")) {
            "state" -> {
                j.optJSONObject("state")?.let { applyHubState(it) }
            }
            "turn_start" -> {
                CoreForegroundService.acquire(context, "turn", "sevensins", "Agent working...", busy = true)
                _uiState.update { it.copy(busy = true, lastError = null) }
            }
            "turn_end" -> {
                CoreForegroundService.release(context, "turn")
                val err = j.optNullableString("error")
                _uiState.update { st ->
                    val msgs = st.messages.map { m -> if (m.streaming) m.copy(streaming = false) else m }
                    st.copy(busy = false, messages = msgs, lastError = err ?: st.lastError)
                }
            }
            "update" -> {
                j.optJSONObject("update")?.let { applyIncrementalUpdate(it) }
            }
            "permission_request" -> {
                j.optJSONObject("request")?.let { reqObj ->
                    val req = parsePermissionRequest(reqObj)
                    _uiState.update { st ->
                        val next = st.pendingPermissions.filterNot { it.rpcId == req.rpcId } + req
                        st.copy(pendingPermissions = next)
                    }
                }
            }
            "permission_resolved" -> {
                val rpcId = j.optString("rpc_id", "")
                if (rpcId.isNotBlank()) {
                    _uiState.update { st ->
                        st.copy(pendingPermissions = st.pendingPermissions.filterNot { it.rpcId == rpcId })
                    }
                }
            }
            "runtime_progress" -> {
                val target = j.optNullableString("target")
                val progress = j.optDouble("progress", 0.0).toFloat()
                val msg = j.optString("message", "")
                CoreForegroundService.acquire(context, "runtime", "sevensins", msg.ifBlank { "Installing..." }, busy = true)
                _runtimeState.update {
                    it.copy(busy = true, activeTask = target, progress = progress, statusMessage = msg)
                }
            }
            "runtime_status" -> {
                j.optJSONObject("runtime")?.let { rt ->
                    _runtimeState.value = parseRuntimeSnapshot(rt)
                }
            }
            "runtime_done" -> {
                CoreForegroundService.release(context, "runtime")
                j.optJSONObject("runtime")?.let { rt ->
                    _runtimeState.value = parseRuntimeSnapshot(rt)
                } ?: _runtimeState.update { it.copy(busy = false, activeTask = null) }
            }
            "error" -> {
                val msg = j.optString("message", "")
                if (msg.isNotBlank()) {
                    _uiState.update { it.copy(lastError = msg) }
                }
            }
        }
    }

    private fun applyHubState(s: JSONObject) {
        val activeAgent = AgentKind.fromWire(s.optString("active_agent", "hermes"))
        val installedAgents = mutableListOf<AgentKind>()
        s.optJSONArray("installed_agents")?.let { arr ->
            for (i in 0 until arr.length()) {
                installedAgents.add(AgentKind.fromWire(arr.optString(i)))
            }
        }
        val profiles = mutableListOf<AccountProfile>()
        s.optJSONArray("profiles")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                profiles.add(
                    AccountProfile(
                        id = o.optString("id"),
                        email = o.optNullableString("email"),
                        signedIn = o.optBoolean("signed_in", false),
                        active = o.optBoolean("active", false)
                    )
                )
            }
        }
        val messages = mutableListOf<ChatMessage>()
        s.optJSONArray("messages")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                messages.add(parseChatMessage(o))
            }
        }
        val sessions = mutableListOf<SessionSummary>()
        s.optJSONArray("sessions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                sessions.add(
                    SessionSummary(
                        sessionId = o.optString("session_id"),
                        title = o.optString("title", "Untitled"),
                        cwd = o.optString("cwd", ""),
                        updatedAt = o.optLong("updated_at", 0L)
                    )
                )
            }
        }
        val configOptions = parseConfigOptions(s.optJSONArray("config_options"))
        val commands = parseCommands(s.optJSONArray("available_commands"))
        val usage = s.optJSONObject("context_usage")?.let { u ->
            val size = u.optLong("size", 0L)
            if (size > 0L) ContextUsage(u.optLong("used", 0L), size) else null
        }
        val perms = mutableListOf<PermissionRequest>()
        s.optJSONArray("pending_permissions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                perms.add(parsePermissionRequest(o))
            }
        }
        val busy = s.optBoolean("busy", false)
        if (busy) {
            CoreForegroundService.acquire(context, "turn", "sevensins", "${activeAgent.displayName} working...", busy = true)
        } else {
            CoreForegroundService.release(context, "turn")
        }

        reconnectAttempts.set(0)
        _uiState.update { prev ->
            prev.copy(
                connected = true,
                connecting = false,
                daemonUrl = baseUrl,
                activeAgent = activeAgent,
                agentInstalled = s.optBoolean("agent_installed", false),
                installedAgents = installedAgents,
                ready = s.optBoolean("ready", false),
                busy = busy,
                starting = s.optBoolean("starting", false),
                needsLogin = s.optBoolean("needs_login", false),
                agentName = s.optString("agent_name", activeAgent.displayName),
                agentVersion = s.optString("agent_version", ""),
                activeProfile = s.optString("active_profile", "1"),
                activeEmail = s.optNullableString("active_email"),
                profiles = profiles,
                sessionId = s.optNullableString("session_id"),
                cwd = s.optString("cwd", ""),
                title = s.optString("title", ""),
                messages = messages,
                sessions = sessions,
                sessionsLoading = false,
                configOptions = configOptions,
                availableCommands = commands,
                contextUsage = usage,
                autoApprove = s.optBoolean("auto_approve", false),
                pendingPermissions = perms,
                lastError = s.optNullableString("last_error")
            )
        }
    }

    private fun applyIncrementalUpdate(u: JSONObject) {
        val kind = u.optString("sessionUpdate", "")
        _uiState.update { st ->
            when (kind) {
                "config_option_update" -> st.copy(configOptions = parseConfigOptions(u.optJSONArray("configOptions")))
                "available_commands_update" -> st.copy(availableCommands = parseCommands(u.optJSONArray("availableCommands")))
                "session_info_update" -> {
                    val t = u.optString("title", "")
                    if (t.isNotBlank()) st.copy(title = t) else st
                }
                "usage_update" -> {
                    val size = u.optLong("size", 0L)
                    if (size > 0L) st.copy(contextUsage = ContextUsage(u.optLong("used", 0L), size)) else st
                }
                "agent_message_chunk" -> {
                    val chunk = u.optJSONObject("content")?.optString("text", "") ?: ""
                    if (chunk.isEmpty()) st
                    else st.copy(messages = appendToAssistant(st.messages) { it.copy(text = it.text + chunk, streaming = true) })
                }
                "agent_thought_chunk" -> {
                    val chunk = u.optJSONObject("content")?.optString("text", "") ?: ""
                    if (chunk.isEmpty()) st
                    else st.copy(messages = appendToAssistant(st.messages) { it.copy(thought = it.thought + chunk, streaming = true) })
                }
                "tool_call", "tool_call_update" -> {
                    val tid = u.optNullableString("toolCallId").orEmpty()
                    if (tid.isBlank()) st
                    else {
                        val title = u.optNullableString("title").orEmpty()
                        val status = u.optNullableString("status").orEmpty()
                        val tk = u.optNullableString("kind").orEmpty()
                        val rawInput = u.opt("rawInput")?.takeIf { it != JSONObject.NULL }?.toString() ?: ""
                        var rawOutput = u.opt("rawOutput")?.takeIf { it != JSONObject.NULL }?.toString() ?: ""
                        if (rawOutput.isBlank()) {
                            val parts = mutableListOf<String>()
                            u.optJSONArray("content")?.let { arr ->
                                for (i in 0 until arr.length()) {
                                    val item = arr.optJSONObject(i) ?: continue
                                    val txt = item.optJSONObject("content")?.optNullableString("text")
                                        ?: item.optNullableString("text")
                                    if (!txt.isNullOrBlank()) parts.add(txt)
                                }
                            }
                            if (parts.isNotEmpty()) rawOutput = parts.joinToString("\n")
                        }
                        st.copy(messages = appendToAssistant(st.messages) { msg ->
                            val existingIdx = msg.tools.indexOfFirst { it.toolCallId == tid }
                            val updatedTools = msg.tools.toMutableList()
                            if (existingIdx >= 0) {
                                val old = updatedTools[existingIdx]
                                updatedTools[existingIdx] = old.copy(
                                    title = title.ifBlank { old.title },
                                    status = status.ifBlank { old.status },
                                    kind = tk.ifBlank { old.kind },
                                    rawInput = rawInput.ifBlank { old.rawInput },
                                    rawOutput = rawOutput.ifBlank { old.rawOutput }
                                )
                            } else {
                                updatedTools.add(
                                    ToolCallState(
                                        toolCallId = tid,
                                        name = tk.ifBlank { "tool" },
                                        title = title.ifBlank { "Running tool" },
                                        status = status.ifBlank { "in_progress" },
                                        kind = tk,
                                        rawInput = rawInput,
                                        rawOutput = rawOutput
                                    )
                                )
                            }
                            msg.copy(tools = updatedTools, streaming = true)
                        })
                    }
                }
                "plan" -> {
                    val entries = u.optJSONArray("entries")
                    if (entries == null) st
                    else {
                        val plan = mutableListOf<PlanEntry>()
                        for (i in 0 until entries.length()) {
                            val e = entries.optJSONObject(i) ?: continue
                            plan.add(
                                PlanEntry(
                                    content = e.optString("content", ""),
                                    status = e.optString("status", "pending"),
                                    priority = e.optString("priority", "")
                                )
                            )
                        }
                        st.copy(messages = appendToAssistant(st.messages) { it.copy(plan = plan, streaming = true) })
                    }
                }
                else -> st
            }
        }
    }

    private fun appendToAssistant(
        list: List<ChatMessage>,
        transform: (ChatMessage) -> ChatMessage
    ): List<ChatMessage> {
        val out = list.toMutableList()
        if (out.isEmpty() || out.last().role != MessageRole.ASSISTANT) {
            out.add(
                ChatMessage(
                    id = "a-${System.nanoTime()}",
                    role = MessageRole.ASSISTANT,
                    streaming = true
                )
            )
        }
        out[out.lastIndex] = transform(out.last())
        return out
    }

    private fun authedRequest(path: String): Request.Builder {
        return Request.Builder()
            .url("${baseUrl.trimEnd('/')}$path")
            .header("Authorization", "Bearer $authToken")
    }

    private suspend fun getJson(path: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authedRequest(path).get().build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(body).optNullableString("error") }.getOrNull().orEmpty()
                    throw RuntimeException(err.ifBlank { "HTTP ${resp.code}" })
                }
                if (body.isBlank()) JSONObject() else JSONObject(body)
            }
        }
    }

    private suspend fun postJson(
        path: String,
        payload: JSONObject = JSONObject(),
        client: OkHttpClient = http
    ): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = authedRequest(path)
                    .post(payload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val body = resp.body.string()
                    if (!resp.isSuccessful) {
                        val err = runCatching { JSONObject(body).optNullableString("error") }.getOrNull().orEmpty()
                        throw RuntimeException(err.ifBlank { "HTTP ${resp.code}" })
                    }
                    if (body.isBlank()) JSONObject() else JSONObject(body)
                }
            }
        }

    private suspend fun putJson(path: String, payload: JSONObject): Result<JSONObject> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = authedRequest(path)
                    .put(payload.toString().toRequestBody(JSON_MEDIA))
                    .build()
                http.newCall(req).execute().use { resp ->
                    val body = resp.body.string()
                    if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                    if (body.isBlank()) JSONObject() else JSONObject(body)
                }
            }
        }

    private suspend fun deleteJson(path: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authedRequest(path).delete().build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                if (body.isBlank()) JSONObject() else JSONObject(body)
            }
        }
    }

    suspend fun refreshAllMetadata() {
        refreshState()
        refreshRuntimeStatus()
        refreshProviders()
        refreshMemories()
        refreshUploadsBytes()
    }

    suspend fun refreshState() {
        getJson("/api/state").onSuccess { applyHubState(it) }
    }

    suspend fun selectAgent(agent: AgentKind): Result<Unit> {
        return postJson("/api/agent/select", JSONObject().put("agent", agent.wireName)).map { res ->
            res.optJSONObject("state")?.let { applyHubState(it) }
        }
    }

    suspend fun restartAgent(): Result<Unit> {
        return postJson("/api/agent/restart").map { res ->
            res.optJSONObject("state")?.let { applyHubState(it) }
        }
    }

    suspend fun setAutoApprove(enabled: Boolean) {
        postJson("/api/auto-approve", JSONObject().put("enabled", enabled))
        _uiState.update { it.copy(autoApprove = enabled) }
    }

    suspend fun refreshSessions(): Result<Unit> {
        _uiState.update { it.copy(sessionsLoading = true) }
        return getJson("/api/sessions").map { res ->
            val arr = res.optJSONArray("sessions")
            val list = mutableListOf<SessionSummary>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    list.add(
                        SessionSummary(
                            sessionId = o.optString("session_id"),
                            title = o.optString("title", "Untitled"),
                            cwd = o.optString("cwd", ""),
                            updatedAt = o.optLong("updated_at", 0L)
                        )
                    )
                }
            }
            _uiState.update { it.copy(sessions = list, sessionsLoading = false) }
        }.onFailure {
            _uiState.update { it.copy(sessionsLoading = false) }
        }
    }

    suspend fun newSession(cwd: String? = null): Result<Unit> {
        val body = JSONObject().apply {
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        }
        return postJson("/api/sessions/new", body).map { }
    }

    suspend fun loadSession(sessionId: String, cwd: String? = null): Result<Unit> {
        val body = JSONObject().put("session_id", sessionId).apply {
            if (!cwd.isNullOrBlank()) put("cwd", cwd)
        }
        return postJson("/api/sessions/load", body).map { }
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> {
        val enc = URLEncoder.encode(sessionId, "UTF-8")
        return deleteJson("/api/sessions/$enc").map { }
    }

    suspend fun setConfigOption(configId: String, value: String): Result<Unit> {
        return postJson(
            "/api/config",
            JSONObject().put("config_id", configId).put("value", value)
        ).map { }
    }

    suspend fun sendPrompt(text: String, attachments: List<AttachmentMeta>): Result<Unit> {
        val attArr = JSONArray()
        for (a in attachments) {
            attArr.put(JSONObject().apply {
                put("id", a.id)
                put("name", a.name)
                put("saved_name", a.savedName)
                put("path", a.path)
                put("mime_type", a.mimeType)
                put("size", a.size)
                put("kind", a.kind.name)
                a.previewUrl?.let { raw ->
                    val clean = raw
                        .replace(Regex("([?&])token=[^&]*&?"), "$1")
                        .trimEnd('?', '&')
                    if (clean.isNotBlank()) put("preview_url", clean)
                }
            })
        }
        return postJson(
            "/api/prompt",
            JSONObject().put("text", text).put("attachments", attArr)
        ).map { }
    }

    suspend fun cancelTurn() {
        postJson("/api/cancel")
    }

    suspend fun resolvePermission(rpcId: String, optionId: String, autoApprove: Boolean) {
        postJson(
            "/api/permission",
            JSONObject()
                .put("rpc_id", rpcId)
                .put("option_id", optionId)
                .put("auto_approve", autoApprove)
        )
    }

    suspend fun refreshProviders() {
        getJson("/api/providers").onSuccess { res ->
            _providers.value = parseProviders(res.optJSONArray("providers"))
        }
    }

    suspend fun upsertProvider(
        id: String?,
        name: String,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String,
        models: List<String>,
        defaultModel: String,
        enabled: Boolean,
        setActive: Boolean
    ): Result<Unit> {
        val body = JSONObject().apply {
            if (!id.isNullOrBlank()) put("id", id)
            put("name", name)
            put("api_mode", apiMode.wireName)
            put("base_url", baseUrl)
            put("api_key", apiKey)
            put("models", JSONArray(models))
            put("default_model", defaultModel)
            put("enabled", enabled)
            put("set_active", setActive)
        }
        return postJson("/api/providers", body).map { res ->
            _providers.value = parseProviders(res.optJSONArray("providers"))
        }
    }

    suspend fun deleteProvider(id: String): Result<Unit> {
        val enc = URLEncoder.encode(id, "UTF-8")
        return deleteJson("/api/providers/$enc").map { res ->
            _providers.value = parseProviders(res.optJSONArray("providers"))
        }
    }

    suspend fun activateProvider(id: String): Result<Unit> {
        val enc = URLEncoder.encode(id, "UTF-8")
        return postJson("/api/providers/$enc/activate").map { res ->
            _providers.value = parseProviders(res.optJSONArray("providers"))
        }
    }

    suspend fun testProvider(id: String): Result<ProviderTestResult> {
        val enc = URLEncoder.encode(id, "UTF-8")
        return postJson("/api/providers/$enc/test").map { res ->
            parseProviderTestResult(res)
        }
    }

    suspend fun discoverProviderModels(
        id: String?,
        apiMode: ProviderApiMode,
        baseUrl: String,
        apiKey: String
    ): Result<ProviderTestResult> {
        val body = JSONObject().apply {
            if (!id.isNullOrBlank()) put("id", id)
            put("api_mode", apiMode.wireName)
            put("base_url", baseUrl)
            put("api_key", apiKey)
        }
        return postJson("/api/providers/discover", body).map { res ->
            parseProviderTestResult(res)
        }
    }

    private fun parseProviderTestResult(res: JSONObject): ProviderTestResult {
        val models = mutableListOf<String>()
        res.optJSONArray("discovered_models")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optString(i, "")
                if (m.isNotBlank()) models.add(m)
            }
        }
        return ProviderTestResult(
            ok = res.optBoolean("ok", false),
            statusCode = res.optInt("status_code", 0),
            latencyMs = res.optLong("latency_ms", 0L),
            discoveredModels = models,
            message = res.optString("message", "")
        )
    }

    suspend fun refreshRuntimeStatus() {
        getJson("/api/runtime/status").onSuccess { res ->
            _runtimeState.value = parseRuntimeSnapshot(res)
        }
    }

    suspend fun checkRuntimeUpdates(): Result<ContainerRuntimeState> {
        _runtimeState.update { it.copy(checkingUpdates = true) }
        return postJson("/api/runtime/check-updates", client = longHttp).map { res ->
            val snap = parseRuntimeSnapshot(res)
            _runtimeState.value = snap
            snap
        }.onFailure {
            _runtimeState.update { it.copy(checkingUpdates = false) }
        }
    }

    suspend fun installRuntimeComponent(id: String): Result<Unit> {
        return postJson("/api/runtime/install", JSONObject().put("id", id)).map { }
    }

    suspend fun updateAllRuntime(): Result<Unit> {
        return postJson("/api/runtime/update-all").map { }
    }

    suspend fun installAptPackages(packages: List<String>): Result<Unit> {
        return postJson("/api/runtime/apt-install", JSONObject().put("packages", JSONArray(packages))).map { }
    }

    suspend fun switchAgyProfile(profileId: String): Result<Unit> {
        return postJson("/api/agy/profiles/switch", JSONObject().put("profile_id", profileId)).map { res ->
            res.optJSONObject("state")?.let { applyHubState(it) }
        }
    }

    suspend fun logoutAgyProfile(profileId: String): Result<Unit> {
        val enc = URLEncoder.encode(profileId, "UTF-8")
        return postJson("/api/agy/profiles/$enc/logout").map { res ->
            res.optJSONObject("state")?.let { applyHubState(it) }
        }
    }

    suspend fun exportAgyVaultZip(): Result<Pair<ByteArray, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authedRequest("/api/agy/vault/export").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val body = resp.body.string()
                    val err = runCatching { JSONObject(body).optNullableString("error") }.getOrNull().orEmpty()
                    throw RuntimeException(err.ifBlank { "Backup HTTP ${resp.code}" })
                }
                val bytes = resp.body.bytes()
                val count = resp.header("X-Exported-Count")?.toIntOrNull() ?: 1
                bytes to count
            }
        }
    }

    suspend fun importAgyVaultZip(zipBytes: ByteArray): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val req = authedRequest("/api/agy/vault/import")
                .post(zipBytes.toRequestBody("application/zip".toMediaType()))
                .build()
            http.newCall(req).execute().use { resp ->
                val body = resp.body.string()
                if (!resp.isSuccessful) {
                    val err = runCatching { JSONObject(body).optNullableString("error") }.getOrNull().orEmpty()
                    throw RuntimeException(err.ifBlank { "Restore HTTP ${resp.code}" })
                }
                val j = if (body.isBlank()) JSONObject() else JSONObject(body)
                j.optJSONObject("state")?.let { applyHubState(it) }
                j.optInt("imported_count", 1)
            }
        }
    }

    suspend fun refreshAgyQuota() {
        _quota.update { it.copy(loading = true, error = null) }
        getJson("/api/agy/usage").onSuccess { j ->
            val err = j.optNullableString("error")
            if (err != null) {
                _quota.value = QuotaState(loading = false, error = err, updatedAt = System.currentTimeMillis())
                return@onSuccess
            }
            val data = j.optJSONObject("command")?.optJSONObject("data") ?: j
            val email = j.optNullableString("email")
                ?: data.optNullableString("email")
                ?: _uiState.value.activeEmail
            val tier = data.optNullableString("plan") ?: data.optNullableString("tier")
            val rows = mutableListOf<QuotaRow>()
            data.optJSONArray("groups")?.let { groups ->
                for (g in 0 until groups.length()) {
                    val grp = groups.optJSONObject(g) ?: continue
                    val gName = grp.optString("name", "Models")
                    val buckets = grp.optJSONArray("buckets") ?: continue
                    for (b in 0 until buckets.length()) {
                        val bk = buckets.optJSONObject(b) ?: continue
                        val disabled = bk.optBoolean("disabled", false)
                        val pct: Int? = when {
                            disabled -> null
                            bk.has("remaining_fraction") && !bk.isNull("remaining_fraction") ->
                                (bk.optDouble("remaining_fraction") * 100.0).roundToInt().coerceIn(0, 100)
                            bk.has("remainingPercent") && !bk.isNull("remainingPercent") ->
                                bk.optInt("remainingPercent").coerceIn(0, 100)
                            else -> null
                        }
                        val remainingText = when {
                            disabled -> "Disabled"
                            !bk.optNullableString("remaining").isNullOrBlank() -> bk.optString("remaining")
                            pct != null -> "$pct%"
                            else -> "?"
                        }
                        rows.add(
                            QuotaRow(
                                group = gName,
                                label = bk.optNullableString("label")
                                    ?: bk.optNullableString("name")
                                    ?: bk.optString("window", "Limit"),
                                remaining = remainingText,
                                percent = pct,
                                disabled = disabled,
                                resetAt = bk.optNullableString("reset_time") ?: bk.optNullableString("resetAt"),
                                description = bk.optNullableString("description")
                            )
                        )
                    }
                }
            }
            if (rows.isEmpty()) {
                val fallback = j.optNullableString("response")
                if (!fallback.isNullOrBlank()) {
                    for (line in fallback.lines()) {
                        val parts = line.trim().split('\t').map { it.trim() }
                        if (parts.size >= 3) {
                            val disabled = parts[2].equals("disabled", ignoreCase = true)
                            val pct = if (disabled) null else parts[2].filter { it.isDigit() }.toIntOrNull()
                            rows.add(
                                QuotaRow(
                                    group = parts[0],
                                    label = parts[1],
                                    remaining = if (disabled) "Disabled" else parts[2],
                                    percent = pct,
                                    disabled = disabled,
                                    resetAt = parts.getOrNull(3)?.ifBlank { null }
                                )
                            )
                        }
                    }
                }
            }
            _quota.value = QuotaState(
                loading = false,
                rows = rows,
                email = email,
                tier = tier,
                error = null,
                updatedAt = System.currentTimeMillis()
            )
        }.onFailure { e ->
            _quota.value = QuotaState(loading = false, error = e.message, updatedAt = System.currentTimeMillis())
        }
    }

    suspend fun startAgyOAuth(profileId: String): Result<Unit> {
        return postJson("/api/agy/oauth/start", JSONObject().put("profile_id", profileId)).map { res ->
            _oauth.value = parseOAuthState(res)
            startOAuthPolling()
        }
    }

    suspend fun submitAgyOAuthCode(code: String): Result<Unit> {
        return postJson("/api/agy/oauth/submit", JSONObject().put("code", code)).map {
            _oauth.update { it.copy(verifying = true, error = null) }
        }
    }

    suspend fun cancelAgyOAuth() {
        oauthPollJob?.cancel()
        oauthPollJob = null
        postJson("/api/agy/oauth/cancel")
        _oauth.value = OAuthState()
    }

    private fun startOAuthPolling() {
        oauthPollJob?.cancel()
        oauthPollJob = scope.launch {
            while (isActive) {
                delay(800L)
                val res = getJson("/api/agy/oauth/state").getOrNull() ?: continue
                val st = parseOAuthState(res)
                _oauth.value = st
                if (!st.active) {
                    refreshState()
                    break
                }
            }
        }
    }

    suspend fun listDirectory(path: String?): Triple<List<DirEntry>, String?, List<DirEntry>> {
        val q = if (path.isNullOrBlank()) "" else "?path=${URLEncoder.encode(path, "UTF-8")}"
        val res = getJson("/api/dirs$q").getOrNull()
            ?: return Triple(emptyList(), null, emptyList())
        val entries = parseDirList(res.optJSONArray("entries"))
        val parent = res.optNullableString("parent")
        val quick = parseDirList(res.optJSONArray("quick_paths"))
        return Triple(entries, parent, quick)
    }

    suspend fun readFilePreview(path: String): FilePreviewData {
        val enc = URLEncoder.encode(path, "UTF-8")
        val res = getJson("/api/file?path=$enc").getOrNull()
            ?: return FilePreviewData(path = path, name = path.substringAfterLast('/'), kind = AttachmentKind.FILE, size = 0L, error = "Failed to load preview")
        return FilePreviewData(
            path = res.optString("path", path),
            name = res.optString("name", ""),
            kind = runCatching { AttachmentKind.valueOf(res.optString("kind", "FILE")) }.getOrDefault(AttachmentKind.FILE),
            size = res.optLong("size", 0L),
            content = res.optString("content", ""),
            truncated = res.optBoolean("truncated", false),
            error = res.optNullableString("error")
        )
    }

    suspend fun uploadFile(file: File, displayName: String, mimeType: String): Result<AttachmentMeta> =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeFilename = displayName
                    .replace(Regex("[^\\x20-\\x7E]"), "_")
                    .replace("\"", "_")
                    .replace("\\", "_")
                    .trim()
                    .ifBlank { "upload.bin" }
                val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        "file",
                        safeFilename,
                        file.asRequestBody(mediaType)
                    )
                    .build()
                val req = authedRequest("/api/upload").post(body).build()
                http.newCall(req).execute().use { resp ->
                    val raw = resp.body.string()
                    if (!resp.isSuccessful) throw RuntimeException("Upload HTTP ${resp.code}")
                    val j = JSONObject(raw)
                    AttachmentMeta(
                        id = j.optString("id"),
                        name = j.optString("name", displayName),
                        savedName = j.optString("saved_name"),
                        path = j.optString("path"),
                        mimeType = j.optString("mime_type", mimeType),
                        size = j.optLong("size", file.length()),
                        kind = runCatching { AttachmentKind.valueOf(j.optString("kind", "FILE")) }.getOrDefault(AttachmentKind.FILE),
                        previewUrl = authorizedMediaUrl(j.optNullableString("preview_url"))
                    )
                }
            }.onSuccess {
                refreshUploadsBytes()
            }
        }

    suspend fun refreshUploadsBytes() {
        getJson("/api/uploads/stats").onSuccess {
            _uploadsBytes.value = it.optLong("bytes", 0L)
        }
    }

    suspend fun clearUploads(): Result<Unit> {
        return deleteJson("/api/uploads/stats").map {
            _uploadsBytes.value = 0L
        }
    }

    suspend fun refreshMemories() {
        getJson("/api/memories").onSuccess { _memories.value = parseMemoryState(it) }
    }

    suspend fun addMemory(text: String) {
        postJson("/api/memories", JSONObject().put("text", text)).onSuccess {
            _memories.value = parseMemoryState(it)
        }
    }

    suspend fun toggleMemoryEnabled(enabled: Boolean) {
        putJson("/api/memories/toggle", JSONObject().put("enabled", enabled)).onSuccess {
            _memories.value = parseMemoryState(it)
        }
    }

    suspend fun deleteMemory(id: String) {
        val enc = URLEncoder.encode(id, "UTF-8")
        deleteJson("/api/memories/$enc").onSuccess {
            _memories.value = parseMemoryState(it)
        }
    }

    suspend fun clearMemories() {
        deleteJson("/api/memories").onSuccess {
            _memories.value = parseMemoryState(it)
        }
    }

    private fun parseChatMessage(o: JSONObject): ChatMessage {
        val role = when (o.optString("role").uppercase()) {
            "USER" -> MessageRole.USER
            "SYSTEM" -> MessageRole.SYSTEM
            else -> MessageRole.ASSISTANT
        }
        val atts = mutableListOf<AttachmentMeta>()
        o.optJSONArray("attachments")?.let { arr ->
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                atts.add(
                    AttachmentMeta(
                        id = a.optString("id"),
                        name = a.optString("name"),
                        savedName = a.optString("saved_name"),
                        path = a.optString("path"),
                        mimeType = a.optString("mime_type"),
                        size = a.optLong("size", 0L),
                        kind = runCatching { AttachmentKind.valueOf(a.optString("kind", "FILE")) }.getOrDefault(AttachmentKind.FILE),
                        previewUrl = authorizedMediaUrl(a.optNullableString("preview_url"))
                    )
                )
            }
        }
        val tools = mutableListOf<ToolCallState>()
        o.optJSONArray("tools")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                tools.add(
                    ToolCallState(
                        toolCallId = t.optString("tool_call_id"),
                        name = t.optString("name"),
                        title = t.optString("title"),
                        status = t.optString("status", "completed"),
                        kind = t.optString("kind"),
                        rawInput = t.optString("raw_input"),
                        rawOutput = t.optString("raw_output")
                    )
                )
            }
        }
        val plan = mutableListOf<PlanEntry>()
        o.optJSONArray("plan")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                plan.add(
                    PlanEntry(
                        content = p.optString("content"),
                        status = p.optString("status", "pending"),
                        priority = p.optString("priority")
                    )
                )
            }
        }
        return ChatMessage(
            id = o.optString("id"),
            role = role,
            text = o.optString("text"),
            thought = o.optString("thought"),
            attachments = atts,
            tools = tools,
            plan = plan,
            streaming = o.optBoolean("streaming", false),
            timestamp = o.optLong("timestamp", System.currentTimeMillis()),
            error = o.optNullableString("error")
        )
    }

    private fun parsePermissionRequest(o: JSONObject): PermissionRequest {
        val opts = mutableListOf<PermissionOption>()
        o.optJSONArray("options")?.let { arr ->
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                opts.add(
                    PermissionOption(
                        optionId = item.optString("option_id"),
                        name = item.optString("name"),
                        kind = item.optString("kind")
                    )
                )
            }
        }
        return PermissionRequest(
            rpcId = o.optString("rpc_id_str", o.optString("rpc_id")),
            sessionId = o.optString("session_id"),
            toolTitle = o.optString("tool_title", "Permission"),
            toolName = o.optString("tool_name", "tool"),
            toolDetail = o.optString("tool_detail", ""),
            options = opts,
            createdAt = o.optLong("created_at", System.currentTimeMillis())
        )
    }

    private fun parseConfigOptions(arr: JSONArray?): List<ConfigOptionGroup> {
        if (arr == null) return emptyList()
        val out = mutableListOf<ConfigOptionGroup>()
        for (i in 0 until arr.length()) {
            val g = arr.optJSONObject(i) ?: continue
            val items = mutableListOf<ConfigOptionItem>()
            g.optJSONArray("options")?.let { opts ->
                for (k in 0 until opts.length()) {
                    val o = opts.optJSONObject(k) ?: continue
                    val value = o.optString("value", "")
                    if (value.isNotBlank()) {
                        items.add(
                            ConfigOptionItem(
                                value = value,
                                name = o.optString("name", value),
                                description = o.optString("description", "")
                            )
                        )
                    }
                }
            }
            out.add(
                ConfigOptionGroup(
                    id = g.optString("id"),
                    name = g.optString("name", g.optString("id")),
                    category = g.optString("category", ""),
                    currentValue = g.optString("currentValue", ""),
                    options = items
                )
            )
        }
        return out
    }

    private fun parseCommands(arr: JSONArray?): List<SlashCommandItem> {
        if (arr == null) return emptyList()
        val out = mutableListOf<SlashCommandItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name", "")
            if (name.isNotBlank()) {
                out.add(SlashCommandItem(name = name, description = o.optString("description", "")))
            }
        }
        return out
    }

    private fun parseProviders(arr: JSONArray?): List<CustomProvider> {
        if (arr == null) return emptyList()
        val out = mutableListOf<CustomProvider>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val models = mutableListOf<String>()
            o.optJSONArray("models")?.let { ma ->
                for (k in 0 until ma.length()) {
                    val m = ma.optString(k, "")
                    if (m.isNotBlank()) models.add(m)
                }
            }
            out.add(
                CustomProvider(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    apiMode = ProviderApiMode.fromWire(o.optString("api_mode")),
                    baseUrl = o.optString("base_url"),
                    hasApiKey = o.optBoolean("has_api_key", false),
                    apiKeyPreview = o.optString("api_key_preview", ""),
                    models = models,
                    defaultModel = o.optString("default_model", ""),
                    enabled = o.optBoolean("enabled", true),
                    active = o.optBoolean("active", false)
                )
            )
        }
        return out
    }

    private fun parseRuntimeSnapshot(o: JSONObject): ContainerRuntimeState {
        val comps = mutableListOf<RuntimeComponentStatus>()
        o.optJSONArray("components")?.let { arr ->
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                comps.add(
                    RuntimeComponentStatus(
                        id = c.optString("id"),
                        name = c.optString("name"),
                        kind = c.optString("kind", "tool"),
                        description = c.optString("description", ""),
                        installed = c.optBoolean("installed", false),
                        installedVersion = c.optNullableString("installed_version"),
                        latestVersion = c.optNullableString("latest_version"),
                        updateAvailable = c.optBoolean("update_available", false),
                        source = c.optString("source", "")
                    )
                )
            }
        }
        val checkedAt = if (o.isNull("checked_at")) null else o.optLong("checked_at", 0L).takeIf { it > 0L }
        return ContainerRuntimeState(
            daemonVersion = o.optString("daemon_version", ""),
            osPretty = o.optString("os_pretty", ""),
            kernel = o.optString("kernel", ""),
            arch = o.optString("arch", "aarch64"),
            storageMounted = o.optBoolean("storage_mounted", false),
            checkedAt = checkedAt,
            busy = o.optBoolean("busy", false),
            checkingUpdates = false,
            activeTask = o.optNullableString("active_task"),
            progress = o.optDouble("progress", 0.0).toFloat(),
            statusMessage = o.optString("status_message", ""),
            components = comps
        )
    }

    private fun parseOAuthState(o: JSONObject): OAuthState {
        return OAuthState(
            active = o.optBoolean("active", false),
            profileId = o.optString("profile_id", "1"),
            authUrl = o.optNullableString("auth_url"),
            statusMessage = o.optString("status_message", ""),
            verifying = o.optBoolean("verifying", false),
            error = o.optNullableString("error")
        )
    }

    private fun parseMemoryState(o: JSONObject): MemoryState {
        val items = mutableListOf<MemoryItem>()
        o.optJSONArray("items")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                items.add(
                    MemoryItem(
                        id = m.optString("id"),
                        text = m.optString("text"),
                        createdAt = m.optLong("created_at", 0L)
                    )
                )
            }
        }
        return MemoryState(enabled = o.optBoolean("enabled", true), items = items)
    }

    private fun parseDirList(arr: JSONArray?): List<DirEntry> {
        if (arr == null) return emptyList()
        val out = mutableListOf<DirEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                DirEntry(
                    name = o.optString("name"),
                    path = o.optString("path"),
                    isDir = o.optBoolean("is_dir", true),
                    size = o.optLong("size", 0L)
                )
            )
        }
        return out
    }
}
