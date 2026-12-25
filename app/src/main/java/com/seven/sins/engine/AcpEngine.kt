package com.seven.sins.engine

import android.content.Context
import android.util.Base64
import android.util.Log
import com.seven.sins.media.AttachmentManager
import com.seven.sins.runtime.CoreForegroundService
import com.seven.sins.runtime.DnsCollector
import com.seven.sins.runtime.RuntimeEnv
import com.seven.sins.runtime.RuntimePaths
import com.seven.sins.ui.theme.UiStrings
import com.seven.sins.ui.theme.resolveStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AcpEngine(
    private val context: Context,
    val paths: RuntimePaths,
    val prefsStore: PrefsStore,
    val vaultManager: AccountVaultManager
) {
    companion object {
        private const val TAG = "AcpEngine"
        private const val MAX_INLINE_IMAGE_BYTES = 8L * 1024 * 1024
        private const val MAX_INLINE_AUDIO_BYTES = 10L * 1024 * 1024
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()
    private val cliMutex = Mutex()
    private val writeLock = Any()
    private val stateLock = Any()

    private val rpcCounter = AtomicInteger(1)
    private val pendingRpc = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()

    @Volatile private var proc: Process? = null
    @Volatile private var stdinWriter: BufferedWriter? = null
    @Volatile private var isReplaying = false

    private var userPrefs: UserPrefs = prefsStore.loadPrefs()
    private val attachmentStore = prefsStore.loadSessionAttachments()
    private val deletedSessions = ConcurrentHashMap.newKeySet<String>()

    // Mutable active chat working buffer (copied immutably into _uiState at throttled intervals)
    private val workingMessages = mutableListOf<ChatMessage>()
    private val replayMessages = mutableListOf<ChatMessage>()
    private val pendingPermMap = LinkedHashMap<String, PermissionRequest>()
    private val lastEmitMs = AtomicLong(0L)
    @Volatile private var pendingThrottleEmit = false

    private val _prefs = MutableStateFlow(userPrefs)
    val prefs: StateFlow<UserPrefs> = _prefs.asStateFlow()

    private val _uiState = MutableStateFlow(
        EngineUiState(
            activeProfile = userPrefs.activeProfile,
            activeEmail = userPrefs.profileEmails[userPrefs.activeProfile],
            cwd = userPrefs.lastCwd?.takeIf { File(it).isDirectory } ?: paths.homeDir.absolutePath,
            autoApprove = userPrefs.autoApprove,
            profiles = buildProfilesList(userPrefs)
        )
    )
    val uiState: StateFlow<EngineUiState> = _uiState.asStateFlow()

    private val _quotaState = MutableStateFlow(QuotaState())
    val quotaState: StateFlow<QuotaState> = _quotaState.asStateFlow()

    private var lastUsageFetchMs = 0L

    private fun currentStrings(): UiStrings = resolveStrings(userPrefs.language)

    fun updateEngineMode(mode: EngineMode, serverUrl: String = userPrefs.localServerUrl) {
        val cleanUrl = serverUrl.trim().trimEnd('/').ifBlank { "http://127.0.0.1:8787" }
        userPrefs = userPrefs.copy(engineMode = mode, localServerUrl = cleanUrl)
        prefsStore.savePrefs(userPrefs)
        _prefs.value = userPrefs
    }

    suspend fun stopIdleProcess() {
        startMutex.withLock {
            cleanupProcessLocked()
        }
        CoreForegroundService.stop(context)
    }

    private fun buildProfilesList(p: UserPrefs): List<AccountProfile> =
        AccountVaultManager.PROFILE_IDS.map { id ->
            val email = p.profileEmails[id]
            val hasTok = vaultManager.hasAuthToken(paths.profileVaultAppDir(id)) ||
                (p.tokenOwner == id && vaultManager.hasAuthToken(paths.mainAppDataDir))
            AccountProfile(
                id = id,
                email = email,
                signedIn = !email.isNullOrBlank() || hasTok,
                active = id == p.activeProfile
            )
        }

    fun updateDisplayPrefs(
        themeMode: ThemeMode = userPrefs.themeMode,
        language: AppLang = userPrefs.language,
        fontChoice: FontChoice = userPrefs.fontChoice,
        dynamicColor: Boolean = userPrefs.dynamicColor,
        colorPalette: ColorPalette = userPrefs.colorPalette
    ) {
        userPrefs = userPrefs.copy(
            themeMode = themeMode,
            language = language,
            fontChoice = fontChoice,
            dynamicColor = dynamicColor,
            colorPalette = colorPalette
        )
        prefsStore.savePrefs(userPrefs)
        _prefs.value = userPrefs
    }

    fun setAutoApprove(enabled: Boolean) {
        userPrefs = userPrefs.copy(autoApprove = enabled)
        prefsStore.savePrefs(userPrefs)
        _prefs.value = userPrefs
        _uiState.value = _uiState.value.copy(autoApprove = enabled)
    }

    suspend fun bootAfterCoreInstalled() {
        DnsCollector.writeNetworkConfigs(context, paths)
        val hasAccount = vaultManager.hasAnyAccountSignedIn()
        if (!hasAccount) {
            _uiState.value = _uiState.value.copy(
                needsLogin = true,
                starting = false,
                ready = false,
                profiles = buildProfilesList(userPrefs)
            )
            return
        }

        _uiState.value = _uiState.value.copy(needsLogin = false, starting = true, lastError = null)
        // Refresh account email asynchronously if missing
        scope.launch {
            runCatching { refreshAccountStatus(userPrefs.activeProfile) }
        }
        try {
            ensureStarted()
            if (_uiState.value.sessionId == null) {
                newSession(_uiState.value.cwd)
            }
            scope.launch { refreshSessions() }
        } catch (t: Throwable) {
            Log.e(TAG, "Initial ACP boot failed", t)
            _uiState.value = _uiState.value.copy(
                starting = false,
                ready = false,
                lastError = t.message ?: currentStrings().errEngineStartFailed
            )
        }
    }

    suspend fun ensureStarted(): Unit = startMutex.withLock {
        val current = proc
        if (_uiState.value.ready && current != null && current.isAlive) return

        cleanupProcessLocked()
        DnsCollector.writeNetworkConfigs(context, paths)
        AccountVaultManager.PROFILE_IDS.forEach { vaultManager.ensureProfileReady(it, userPrefs) }
        val (activated, updatedPrefs) = vaultManager.activateProfileAuth(userPrefs.activeProfile, userPrefs)
        userPrefs = updatedPrefs
        _prefs.value = userPrefs

        if (!activated && !vaultManager.hasAuthToken(paths.mainAppDataDir)) {
            _uiState.value = _uiState.value.copy(needsLogin = true, starting = false, ready = false)
            throw IllegalStateException(currentStrings().errNotSignedIn)
        }

        _uiState.value = _uiState.value.copy(starting = true, lastError = null)
        val cwdFile = File(_uiState.value.cwd).takeIf { it.isDirectory } ?: paths.homeDir
        val pb = ProcessBuilder(RuntimeEnv.buildAgyCommand(paths, "acp"))
        pb.directory(cwdFile)
        RuntimeEnv.applyAgyEnvironment(pb, paths)

        val p = pb.start()
        proc = p
        stdinWriter = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))

        startReaders(p)

        val initRes = rpc(
            "initialize",
            JSONObject().apply {
                put("protocolVersion", 1)
                put("clientCapabilities", JSONObject())
                put("clientInfo", JSONObject().apply {
                    put("name", "sevensins")
                    put("version", "0.1.0")
                })
            },
            timeoutMs = 35_000L
        )
        val agentInfo = initRes.optJSONObject("agentInfo")
        _uiState.value = _uiState.value.copy(
            ready = true,
            starting = false,
            needsLogin = false,
            agentName = agentInfo?.optString("name", "Antigravity") ?: "Antigravity",
            agentVersion = agentInfo?.optString("version", "") ?: "",
            profiles = buildProfilesList(userPrefs),
            lastError = null
        )
        Log.i(TAG, "ACP ready: ${_uiState.value.agentName} ${_uiState.value.agentVersion}")
    }

    private fun startReaders(p: Process) {
        scope.launch {
            try {
                BufferedReader(InputStreamReader(p.inputStream, Charsets.UTF_8), 65536).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        val trimmed = line.trim()
                        if (trimmed.isNotEmpty()) {
                            handleRawLine(trimmed)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ACP stdout reader ended: ${t.message}")
            } finally {
                val exitCode = runCatching { p.waitFor() }.getOrDefault(-1)
                if (proc === p) {
                    Log.w(TAG, "ACP process exited ($exitCode)")
                    proc = null
                    stdinWriter = null
                    val err = RuntimeException("Engine stopped (exit $exitCode)")
                    pendingRpc.values.forEach { it.completeExceptionally(err) }
                    pendingRpc.clear()
                    synchronized(stateLock) { pendingPermMap.clear() }
                    _uiState.value = _uiState.value.copy(
                        ready = false,
                        busy = false,
                        starting = false,
                        pendingPermissions = emptyList()
                    )
                    CoreForegroundService.stop(context)
                }
            }
        }

        scope.launch {
            try {
                BufferedReader(InputStreamReader(p.errorStream, Charsets.UTF_8)).use { br ->
                    while (true) {
                        val line = br.readLine() ?: break
                        if (line.isNotBlank()) {
                            Log.d(TAG, "[acp stderr] $line")
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    private fun cleanupProcessLocked() {
        try {
            stdinWriter?.close()
        } catch (_: Throwable) {
        }
        stdinWriter = null
        try {
            proc?.destroyForcibly()
        } catch (_: Throwable) {
        }
        proc = null
        pendingRpc.values.forEach { it.completeExceptionally(RuntimeException("Engine restarted")) }
        pendingRpc.clear()
        _uiState.value = _uiState.value.copy(ready = false, busy = false)
    }

    private fun sendJson(obj: JSONObject) {
        synchronized(writeLock) {
            val w = stdinWriter ?: throw IllegalStateException(currentStrings().errEngineNotRunning)
            w.write(obj.toString())
            w.newLine()
            w.flush()
        }
    }

    suspend fun rpc(
        method: String,
        params: JSONObject? = null,
        timeoutMs: Long = 0L
    ): JSONObject {
        val id = rpcCounter.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject>()
        pendingRpc[id] = deferred
        try {
            val req = JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                if (params != null) put("params", params)
            }
            sendJson(req)
        } catch (t: Throwable) {
            pendingRpc.remove(id)
            throw t
        }
        return if (timeoutMs > 0L) {
            withTimeout(timeoutMs) { deferred.await() }
        } else {
            deferred.await()
        }
    }

    private fun notify(method: String, params: JSONObject) {
        sendJson(JSONObject().apply {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", params)
        })
    }

    private fun handleRawLine(line: String) {
        val msg = try {
            JSONObject(line)
        } catch (_: Throwable) {
            Log.d(TAG, "Non-JSON stdout: ${line.take(180)}")
            return
        }

        val hasMethod = msg.has("method") && !msg.isNull("method")
        val hasId = msg.has("id") && !msg.isNull("id")

        if (hasMethod && hasId) {
            handleServerRequest(msg)
            return
        }

        if (hasId) {
            val idInt = msg.optInt("id", -1)
            val deferred = pendingRpc.remove(idInt)
            if (deferred != null) {
                val errObj = msg.optJSONObject("error")
                if (errObj != null) {
                    deferred.completeExceptionally(
                        RuntimeException(errObj.optString("message", errObj.toString()))
                    )
                } else {
                    deferred.complete(msg.optJSONObject("result") ?: JSONObject())
                }
            }
            return
        }

        if (hasMethod && msg.optString("method") == "session/update") {
            msg.optJSONObject("params")?.let { handleSessionUpdate(it) }
        }
    }

    private fun handleServerRequest(msg: JSONObject) {
        val method = msg.optString("method")
        val rawId = msg.get("id")

        if (method == "session/request_permission") {
            val params = msg.optJSONObject("params") ?: JSONObject()
            val optsArr = params.optJSONArray("options") ?: JSONArray()
            val options = mutableListOf<PermissionOption>()
            for (i in 0 until optsArr.length()) {
                val o = optsArr.optJSONObject(i) ?: continue
                options.add(
                    PermissionOption(
                        optionId = o.optString("optionId"),
                        name = o.optString("name", o.optString("optionId")),
                        kind = o.optString("kind", "")
                    )
                )
            }

            if (_uiState.value.autoApprove && options.isNotEmpty()) {
                val allow = options.firstOrNull { it.kind == "allow_once" || it.optionId == "allow" }
                    ?: options.first()
                sendPermissionReply(rawId, allow.optionId)
                return
            }

            val tc = params.optJSONObject("toolCall") ?: JSONObject()
            val toolName = tc.optString("name", tc.optString("kind", "tool"))
            val toolTitle = tc.optString("title", toolName)
            val rawInput = tc.opt("rawInput")?.toString() ?: ""

            val req = PermissionRequest(
                rpcId = rawId.toString(),
                rpcIdIsNumeric = rawId is Number,
                sessionId = params.optString("sessionId", ""),
                toolTitle = toolTitle,
                toolName = toolName,
                toolDetail = formatToolDetail(rawInput),
                options = options
            )
            synchronized(stateLock) {
                pendingPermMap[req.rpcId] = req
            }
            emitStateNow()
            return
        }

        // Unsupported client method
        runCatching {
            sendJson(JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", rawId)
                put("error", JSONObject().apply {
                    put("code", -32601)
                    put("message", "Unsupported client method: $method")
                })
            })
        }
    }

    private fun sendPermissionReply(rawId: Any, optionId: String) {
        runCatching {
            sendJson(JSONObject().apply {
                put("jsonrpc", "2.0")
                put("id", rawId)
                put("result", JSONObject().apply {
                    put("outcome", JSONObject().apply {
                        put("outcome", "selected")
                        put("optionId", optionId)
                    })
                })
            })
        }
    }

    fun resolvePermission(rpcId: String, optionId: String, enableAutoApprove: Boolean = false) {
        val req = synchronized(stateLock) { pendingPermMap.remove(rpcId) } ?: return
        if (enableAutoApprove) {
            setAutoApprove(true)
        }
        val idVal: Any = if (req.rpcIdIsNumeric) {
            req.rpcId.toLongOrNull() ?: req.rpcId
        } else {
            req.rpcId
        }
        sendPermissionReply(idVal, optionId)
        emitStateNow()
    }

    private fun handleSessionUpdate(params: JSONObject) {
        val sessionId = params.optString("sessionId", "")
        val update = params.optJSONObject("update") ?: return
        val kind = update.optString("sessionUpdate", "")

        var metaChanged = false
        var newConfigOptions: List<ConfigOptionGroup>? = null
        var newCommands: List<SlashCommandItem>? = null
        var newTitle: String? = null
        var newContext: ContextUsage? = null

        when (kind) {
            "config_option_update" -> {
                val arr = update.optJSONArray("configOptions")
                if (arr != null && sessionId == _uiState.value.sessionId) {
                    newConfigOptions = parseConfigOptions(arr)
                    metaChanged = true
                }
            }
            "available_commands_update" -> {
                val arr = update.optJSONArray("availableCommands")
                if (arr != null) {
                    newCommands = parseCommands(arr)
                    metaChanged = true
                }
            }
            "session_info_update" -> {
                val t = update.optString("title", "")
                if (sessionId == _uiState.value.sessionId && t.isNotBlank()) {
                    newTitle = t
                    metaChanged = true
                }
            }
            "usage_update" -> {
                if (sessionId == _uiState.value.sessionId) {
                    newContext = ContextUsage(
                        used = update.optLong("used", 0L),
                        size = update.optLong("size", 0L)
                    )
                    metaChanged = true
                }
            }
        }

        if (isReplaying) {
            synchronized(stateLock) {
                applyUpdateToList(replayMessages, update, replaying = true)
            }
            return
        }

        if (sessionId == _uiState.value.sessionId || sessionId.isEmpty()) {
            val contentChanged = synchronized(stateLock) {
                applyUpdateToList(workingMessages, update, replaying = false)
            }
            if (metaChanged) {
                _uiState.value = _uiState.value.copy(
                    configOptions = newConfigOptions ?: _uiState.value.configOptions,
                    availableCommands = newCommands ?: _uiState.value.availableCommands,
                    title = newTitle ?: _uiState.value.title,
                    contextUsage = newContext ?: _uiState.value.contextUsage
                )
            }
            if (contentChanged) {
                emitStateThrottled()
            }
        }
    }

    private fun getOrCreateAssistant(target: MutableList<ChatMessage>, replaying: Boolean): Int {
        val lastIdx = target.lastIndex
        if (lastIdx >= 0 && target[lastIdx].role == MessageRole.ASSISTANT) return lastIdx
        target.add(
            ChatMessage(
                id = "asst-${UUID.randomUUID()}",
                role = MessageRole.ASSISTANT,
                streaming = !replaying
            )
        )
        return target.lastIndex
    }

    private fun applyUpdateToList(
        target: MutableList<ChatMessage>,
        update: JSONObject,
        replaying: Boolean
    ): Boolean {
        val kind = update.optString("sessionUpdate", "")
        when (kind) {
            "user_message_chunk" -> {
                val content = update.optJSONObject("content") ?: return false
                val cType = content.optString("type", "")
                val text = if (cType == "text") content.optString("text", "") else ""
                val inlineAtt = if (cType == "image" && content.has("data")) {
                    val mime = content.optString("mimeType", "image/png")
                    val data = content.optString("data", "")
                    AttachmentMeta(
                        id = "inline-${UUID.randomUUID()}",
                        name = "image",
                        savedName = "",
                        path = "data:$mime;base64,$data",
                        mimeType = mime,
                        size = (data.length * 3L) / 4L,
                        kind = AttachmentKind.IMAGE,
                        sentNative = true
                    )
                } else null

                val lastIdx = target.lastIndex
                if (replaying && lastIdx >= 0 && target[lastIdx].role == MessageRole.USER) {
                    val cur = target[lastIdx]
                    target[lastIdx] = cur.copy(
                        text = cur.text + text,
                        attachments = if (inlineAtt != null) cur.attachments + inlineAtt else cur.attachments
                    )
                } else if (replaying) {
                    target.add(
                        ChatMessage(
                            id = "usr-${UUID.randomUUID()}",
                            role = MessageRole.USER,
                            text = text,
                            attachments = listOfNotNull(inlineAtt)
                        )
                    )
                }
                return true
            }
            "agent_message_chunk" -> {
                val content = update.optJSONObject("content") ?: return false
                if (content.optString("type") == "text") {
                    val chunk = content.optString("text", "")
                    if (chunk.isNotEmpty()) {
                        val idx = getOrCreateAssistant(target, replaying)
                        val cur = target[idx]
                        target[idx] = cur.copy(text = cur.text + chunk)
                        return true
                    }
                }
            }
            "agent_thought_chunk" -> {
                val content = update.optJSONObject("content") ?: return false
                if (content.optString("type") == "text") {
                    val chunk = content.optString("text", "")
                    if (chunk.isNotEmpty()) {
                        val idx = getOrCreateAssistant(target, replaying)
                        val cur = target[idx]
                        target[idx] = cur.copy(thought = cur.thought + chunk)
                        return true
                    }
                }
            }
            "tool_call", "tool_call_update" -> {
                val idx = getOrCreateAssistant(target, replaying)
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
                val idx = getOrCreateAssistant(target, replaying)
                target[idx] = target[idx].copy(plan = entries)
                return true
            }
        }
        return false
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

    private fun emitStateNow() {
        val (msgsCopy, permsCopy) = synchronized(stateLock) {
            workingMessages.toList() to pendingPermMap.values.toList()
        }
        lastEmitMs.set(System.currentTimeMillis())
        _uiState.value = _uiState.value.copy(
            messages = msgsCopy,
            pendingPermissions = permsCopy
        )
    }

    private fun emitStateThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastEmitMs.get() >= 32L) {
            emitStateNow()
        } else if (!pendingThrottleEmit) {
            pendingThrottleEmit = true
            scope.launch {
                delay(32L)
                pendingThrottleEmit = false
                emitStateNow()
            }
        }
    }

    private suspend fun applySavedPrefs(sessionId: String, currentOptions: List<ConfigOptionGroup>): List<ConfigOptionGroup> {
        var opts = currentOptions
        val pairs = listOf(
            "model" to userPrefs.model,
            "thought_level" to userPrefs.thoughtLevel,
            "mode" to userPrefs.mode
        )
        for ((cfgId, saved) in pairs) {
            if (saved.isNullOrBlank()) continue
            val group = opts.firstOrNull { it.id == cfgId } ?: continue
            if (group.currentValue == saved) continue
            if (group.options.none { it.value == saved }) continue
            runCatching {
                val res = rpc(
                    "session/set_config_option",
                    JSONObject().apply {
                        put("sessionId", sessionId)
                        put("configId", cfgId)
                        put("value", saved)
                    },
                    timeoutMs = 15_000L
                )
                res.optJSONArray("configOptions")?.let { opts = parseConfigOptions(it) }
            }
        }
        return opts
    }

    suspend fun newSession(cwd: String? = null) {
        ensureStarted()
        val targetCwd = cwd?.takeIf { File(it).isDirectory } ?: _uiState.value.cwd
        val res = rpc(
            "session/new",
            JSONObject().apply {
                put("cwd", targetCwd)
                put("mcpServers", JSONArray())
            },
            timeoutMs = 25_000L
        )
        val sid = res.optString("sessionId")
        var opts = res.optJSONArray("configOptions")?.let { parseConfigOptions(it) } ?: emptyList()
        val tierName = res.optJSONObject("_meta")
            ?.optJSONObject("antigravity")
            ?.optJSONObject("tier")
            ?.optString("name", "") ?: _uiState.value.tierName

        opts = applySavedPrefs(sid, opts)

        synchronized(stateLock) {
            workingMessages.clear()
            pendingPermMap.clear()
        }
        userPrefs = userPrefs.copy(lastCwd = targetCwd)
        prefsStore.savePrefs(userPrefs)

        _uiState.value = _uiState.value.copy(
            sessionId = sid,
            cwd = targetCwd,
            title = "",
            tierName = tierName,
            configOptions = opts,
            contextUsage = null,
            messages = emptyList(),
            busy = false,
            pendingPermissions = emptyList(),
            lastError = null
        )
    }

    suspend fun loadSession(sessionId: String, cwd: String? = null, title: String? = null) {
        ensureStarted()
        val targetCwd = cwd?.takeIf { File(it).isDirectory } ?: _uiState.value.cwd
        synchronized(stateLock) { replayMessages.clear() }
        isReplaying = true
        val res = try {
            rpc(
                "session/load",
                JSONObject().apply {
                    put("sessionId", sessionId)
                    put("cwd", targetCwd)
                    put("mcpServers", JSONArray())
                },
                timeoutMs = 60_000L
            )
        } finally {
            isReplaying = false
        }

        // Restore locally cached attachment previews & strip injected file path footer
        val cached = attachmentStore[sessionId].orEmpty()
        val replayed = synchronized(stateLock) { replayMessages.toMutableList() }
        if (cached.isNotEmpty()) {
            val used = mutableSetOf<Int>()
            val footerRegex = Regex("""\n*\[Attached media/files saved locally[\s\S]*$""")
            for (i in replayed.indices) {
                val m = replayed[i]
                if (m.role != MessageRole.USER) continue
                for (ci in cached.indices) {
                    if (ci in used) continue
                    val entry = cached[ci]
                    val byName = entry.attachments.any { it.savedName.isNotEmpty() && m.text.contains(it.savedName) }
                    val byPrev = entry.promptPreview.isNotEmpty() && m.text.contains(entry.promptPreview)
                    if (byName || byPrev) {
                        replayed[i] = m.copy(
                            attachments = entry.attachments,
                            text = footerRegex.replace(m.text, "").trim()
                        )
                        used.add(ci)
                        break
                    }
                }
            }
        }

        var opts = res.optJSONArray("configOptions")?.let { parseConfigOptions(it) }
            ?: _uiState.value.configOptions
        opts = applySavedPrefs(sessionId, opts)
        val tierName = res.optJSONObject("_meta")
            ?.optJSONObject("antigravity")
            ?.optJSONObject("tier")
            ?.optString("name", "")
            ?.takeIf { it.isNotBlank() } ?: _uiState.value.tierName

        synchronized(stateLock) {
            workingMessages.clear()
            workingMessages.addAll(replayed)
            pendingPermMap.clear()
        }

        _uiState.value = _uiState.value.copy(
            sessionId = sessionId,
            cwd = targetCwd,
            title = title ?: currentStrings().defaultConversationTitle,
            tierName = tierName,
            configOptions = opts,
            contextUsage = null,
            messages = replayed,
            busy = false,
            pendingPermissions = emptyList(),
            lastError = null
        )
    }

    suspend fun forceRestart(): Result<Unit> = runCatching {
        if (_uiState.value.busy) cancelTurn()
        val prevSid = _uiState.value.sessionId
        val prevCwd = _uiState.value.cwd
        val prevTitle = _uiState.value.title
        val hadMessages = _uiState.value.messages.isNotEmpty()

        startMutex.withLock { cleanupProcessLocked() }
        DnsCollector.writeNetworkConfigs(context, paths)
        ensureStarted()
        if (prevSid != null && hadMessages) {
            runCatching { loadSession(prevSid, prevCwd, prevTitle) }
                .onFailure { newSession(prevCwd) }
        } else {
            newSession(prevCwd)
        }
        scope.launch { refreshSessions() }
    }

    suspend fun refreshSessions(manual: Boolean = false) {
        val startedAt = System.currentTimeMillis()
        _uiState.value = _uiState.value.copy(sessionsLoading = true)
        try {
            if (!_uiState.value.ready) {
                if (!manual) {
                    _uiState.value = _uiState.value.copy(sessionsLoading = false)
                    return
                }
                ensureStarted()
            }
            val res = rpc("session/list", JSONObject(), timeoutMs = 20_000L)
            val arr = res.optJSONArray("sessions") ?: JSONArray()
            val list = mutableListOf<SessionSummary>()
            for (i in 0 until arr.length()) {
                val s = arr.optJSONObject(i) ?: continue
                val sid = s.optString("sessionId", "")
                if (sid.isBlank() || sid in deletedSessions) continue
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
        } catch (t: Throwable) {
            Log.w(TAG, "refreshSessions failed", t)
            if (manual) {
                val elapsed = System.currentTimeMillis() - startedAt
                if (elapsed < 450L) delay(450L - elapsed)
            }
            _uiState.value = _uiState.value.copy(sessionsLoading = false)
        }
    }

    suspend fun deleteSession(sessionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            runCatching {
                rpc("session/close", JSONObject().put("sessionId", sessionId), timeoutMs = 5_000L)
            }
            // Always run clean against paths.homeDir where brain/ and conversation_summaries.db live!
            val res = runAgyCli(
                args = listOf("conversations", "clean", "-y", sessionId),
                timeoutMs = 20_000L,
                forceMainHome = true
            )
            val combined = (res.stderr + "\n" + res.stdout).trim()
            val isAlreadyGone = combined.contains("not found", ignoreCase = true)
            if (res.code != 0 && !isAlreadyGone) {
                throw RuntimeException(combined.ifBlank { currentStrings().errDeleteFailed })
            }
            deletedSessions.add(sessionId)
            attachmentStore.remove(sessionId)
            prefsStore.saveSessionAttachments(attachmentStore)
            _uiState.value = _uiState.value.copy(
                sessions = _uiState.value.sessions.filterNot { it.sessionId == sessionId }
            )
            if (_uiState.value.sessionId == sessionId) {
                newSession(_uiState.value.cwd)
            }
            Result.success(Unit)
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun setConfigOption(configId: String, value: String) {
        ensureStarted()
        val sid = _uiState.value.sessionId ?: run {
            newSession(_uiState.value.cwd)
            _uiState.value.sessionId!!
        }
        val res = rpc(
            "session/set_config_option",
            JSONObject().apply {
                put("sessionId", sid)
                put("configId", configId)
                put("value", value)
            },
            timeoutMs = 15_000L
        )
        val opts = res.optJSONArray("configOptions")?.let { parseConfigOptions(it) }
            ?: _uiState.value.configOptions
        userPrefs = when (configId) {
            "model" -> userPrefs.copy(model = value)
            "thought_level" -> userPrefs.copy(thoughtLevel = value)
            "mode" -> userPrefs.copy(mode = value)
            else -> userPrefs
        }
        prefsStore.savePrefs(userPrefs)
        _prefs.value = userPrefs
        _uiState.value = _uiState.value.copy(configOptions = opts)
    }

    suspend fun sendPrompt(text: String, attachments: List<AttachmentMeta> = emptyList()) {
        ensureStarted()
        if (_uiState.value.sessionId == null) {
            newSession(_uiState.value.cwd)
        }
        if (_uiState.value.busy) {
            throw IllegalStateException(currentStrings().errAgentBusy)
        }

        val sid = _uiState.value.sessionId!!
        val promptBlocks = JSONArray()
        val fileNotes = mutableListOf<String>()
        val finalAtts = mutableListOf<AttachmentMeta>()

        for (att in attachments) {
            val file = File(att.path)
            if (!file.isFile) continue
            val size = file.length()
            if (att.kind == AttachmentKind.IMAGE && size <= MAX_INLINE_IMAGE_BYTES && att.mimeType != "image/svg+xml") {
                val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                promptBlocks.put(JSONObject().apply {
                    put("type", "image")
                    put("data", b64)
                    put("mimeType", att.mimeType.ifBlank { "image/png" })
                })
                finalAtts.add(att.copy(sentNative = true))
                fileNotes.add("- [image, attached inline] ${att.name} (${AttachmentManager.formatBytes(size)}) -> ${att.path}")
            } else if (att.kind == AttachmentKind.AUDIO && size <= MAX_INLINE_AUDIO_BYTES) {
                val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                promptBlocks.put(JSONObject().apply {
                    put("type", "audio")
                    put("data", b64)
                    put("mimeType", att.mimeType.ifBlank { "audio/wav" })
                })
                finalAtts.add(att.copy(sentNative = true))
                fileNotes.add("- [audio, attached inline] ${att.name} (${AttachmentManager.formatBytes(size)}) -> ${att.path}")
            } else {
                finalAtts.add(att.copy(sentNative = false))
                fileNotes.add("- [${att.kind.name.lowercase()}, read via read_file] ${att.name} (${att.mimeType}, ${AttachmentManager.formatBytes(size)}) -> ${att.path}")
            }
        }

        var finalText = text.trim()
        if (fileNotes.isNotEmpty()) {
            val hasExternal = finalAtts.any { !it.sentNative }
            val hint = if (hasExternal) {
                "Use `read_file` on the attached video/PDF/file path(s) above to inspect their content."
            } else {
                "Saved local path(s) provided above if you need to process or inspect the file on disk."
            }
            val block = "\n\n[Attached media/files saved locally]\n${fileNotes.joinToString("\n")}\n$hint"
            finalText = (finalText.ifBlank { currentStrings().defaultAttachmentPrompt }) + block
        }
        promptBlocks.put(JSONObject().apply {
            put("type", "text")
            put("text", finalText)
        })

        val userMsg = ChatMessage(
            id = "usr-${UUID.randomUUID()}",
            role = MessageRole.USER,
            text = text.trim(),
            attachments = finalAtts
        )
        synchronized(stateLock) {
            workingMessages.add(userMsg)
        }
        if (finalAtts.isNotEmpty()) {
            val list = attachmentStore.getOrPut(sid) { mutableListOf() }
            list.add(
                SavedTurnAttachments(
                    ts = System.currentTimeMillis(),
                    promptPreview = text.trim().take(80),
                    attachments = finalAtts
                )
            )
            prefsStore.saveSessionAttachments(attachmentStore)
        }

        _uiState.value = _uiState.value.copy(busy = true, lastError = null)
        emitStateNow()
        val st = currentStrings()
        CoreForegroundService.startOrUpdate(
            context,
            title = st.notifWorkingTitle,
            body = text.trim().take(60).ifBlank { st.notifProcessingAttachments },
            busy = true,
            channelDesc = st.notifChannelDesc
        )

        try {
            rpc(
                "session/prompt",
                JSONObject().apply {
                    put("sessionId", sid)
                    put("prompt", promptBlocks)
                }
            )
            synchronized(stateLock) {
                val lastIdx = workingMessages.lastIndex
                if (lastIdx >= 0 && workingMessages[lastIdx].role == MessageRole.ASSISTANT) {
                    workingMessages[lastIdx] = workingMessages[lastIdx].copy(streaming = false)
                }
                pendingPermMap.clear()
            }
            _uiState.value = _uiState.value.copy(busy = false)
            emitStateNow()
            scope.launch { refreshSessions() }
        } catch (t: Throwable) {
            synchronized(stateLock) {
                val lastIdx = workingMessages.lastIndex
                if (lastIdx >= 0 && workingMessages[lastIdx].role == MessageRole.ASSISTANT) {
                    workingMessages[lastIdx] = workingMessages[lastIdx].copy(
                        streaming = false,
                        error = t.message
                    )
                } else {
                    workingMessages.add(
                        ChatMessage(
                            id = "err-${UUID.randomUUID()}",
                            role = MessageRole.SYSTEM,
                            text = t.message ?: currentStrings().errProcessRequestFailed,
                            error = t.message
                        )
                    )
                }
                pendingPermMap.clear()
            }
            _uiState.value = _uiState.value.copy(busy = false, lastError = t.message)
            emitStateNow()
        } finally {
            CoreForegroundService.stop(context)
        }
    }

    fun cancelTurn() {
        val sid = _uiState.value.sessionId ?: return
        val perms = synchronized(stateLock) {
            val list = pendingPermMap.values.toList()
            pendingPermMap.clear()
            list
        }
        for (req in perms) {
            val deny = req.options.firstOrNull { it.kind == "reject_once" || it.optionId == "deny" }
                ?: req.options.lastOrNull()
            if (deny != null) {
                val idVal: Any = if (req.rpcIdIsNumeric) req.rpcId.toLongOrNull() ?: req.rpcId else req.rpcId
                sendPermissionReply(idVal, deny.optionId)
            }
        }
        runCatching {
            notify("session/cancel", JSONObject().put("sessionId", sid))
        }
        emitStateNow()
    }

    suspend fun onLoginCompleted(profileId: String, emailHint: String?) {
        val statusEmail = emailHint?.takeIf { it.isNotBlank() }
            ?: runCatching { refreshAccountStatus(profileId) }.getOrNull()
        userPrefs = vaultManager.commitFreshLoginToProfile(profileId, statusEmail, userPrefs)
        _prefs.value = userPrefs
        lastUsageFetchMs = 0L

        startMutex.withLock { cleanupProcessLocked() }
        _uiState.value = _uiState.value.copy(
            activeProfile = userPrefs.activeProfile,
            activeEmail = userPrefs.profileEmails[userPrefs.activeProfile],
            profiles = buildProfilesList(userPrefs),
            needsLogin = false,
            lastError = null
        )
        ensureStarted()
        newSession(_uiState.value.cwd)
        scope.launch { refreshSessions() }
    }

    suspend fun switchProfile(targetId: String): Result<Unit> {
        if (_uiState.value.busy) {
            return Result.failure(IllegalStateException(currentStrings().errStopBeforeSwitch))
        }
        val target = vaultManager.normalizeProfileId(targetId)
        val hasVault = vaultManager.hasAuthToken(paths.profileVaultAppDir(target)) ||
            (userPrefs.tokenOwner == target && vaultManager.hasAuthToken(paths.mainAppDataDir))
        if (!hasVault) {
            return Result.failure(IllegalStateException("NEED_LOGIN:$target"))
        }

        val prevSid = _uiState.value.sessionId
        val prevCwd = _uiState.value.cwd
        val prevTitle = _uiState.value.title
        val hadMessages = _uiState.value.messages.isNotEmpty()

        startMutex.withLock { cleanupProcessLocked() }
        val (ok, updated) = vaultManager.activateProfileAuth(target, userPrefs)
        if (!ok) return Result.failure(IllegalStateException("NEED_LOGIN:$target"))
        userPrefs = updated
        _prefs.value = userPrefs
        lastUsageFetchMs = 0L

        _uiState.value = _uiState.value.copy(
            activeProfile = target,
            activeEmail = userPrefs.profileEmails[target],
            profiles = buildProfilesList(userPrefs),
            sessionId = null,
            contextUsage = null
        )

        ensureStarted()
        scope.launch { runCatching { refreshAccountStatus(target) } }

        if (prevSid != null && hadMessages) {
            runCatching { loadSession(prevSid, prevCwd, prevTitle) }
                .onFailure { newSession(prevCwd) }
        } else {
            newSession(prevCwd)
        }
        scope.launch { refreshSessions() }
        return Result.success(Unit)
    }

    suspend fun logoutProfile(profileId: String) {
        if (_uiState.value.busy) cancelTurn()
        val id = vaultManager.normalizeProfileId(profileId)
        if (id == userPrefs.activeProfile) {
            startMutex.withLock { cleanupProcessLocked() }
        }
        userPrefs = vaultManager.clearProfile(id, userPrefs)
        _prefs.value = userPrefs
        val anyLeft = vaultManager.hasAnyAccountSignedIn()
        _uiState.value = _uiState.value.copy(
            activeEmail = userPrefs.profileEmails[userPrefs.activeProfile],
            profiles = buildProfilesList(userPrefs),
            needsLogin = !anyLeft
        )
    }

    suspend fun importVaultBackup(inputStream: InputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (_uiState.value.busy) cancelTurn()
            startMutex.withLock { cleanupProcessLocked() }
            val (count, updated) = vaultManager.importVaultZip(inputStream, userPrefs)
            userPrefs = updated
            _prefs.value = userPrefs
            lastUsageFetchMs = 0L

            _uiState.value = _uiState.value.copy(
                activeProfile = userPrefs.activeProfile,
                activeEmail = userPrefs.profileEmails[userPrefs.activeProfile],
                profiles = buildProfilesList(userPrefs),
                needsLogin = false,
                lastError = null
            )
            ensureStarted()
            newSession(_uiState.value.cwd)
            scope.launch { runCatching { refreshAccountStatus(userPrefs.activeProfile) } }
            scope.launch { refreshSessions() }
            count
        }
    }

    suspend fun exportVaultBackup(outputStream: OutputStream): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            vaultManager.exportVaultZip(outputStream, userPrefs)
        }
    }

    data class CliResult(val code: Int, val stdout: String, val stderr: String)

    suspend fun runAgyCli(
        args: List<String>,
        timeoutMs: Long = 20_000L,
        profileId: String? = null,
        forceMainHome: Boolean = false
    ): CliResult = cliMutex.withLock {
        withContext(Dispatchers.IO) {
            DnsCollector.writeNetworkConfigs(context, paths)
            val pid = vaultManager.normalizeProfileId(profileId ?: userPrefs.activeProfile)
            vaultManager.ensureProfileReady(pid, userPrefs)
            val useLive = forceMainHome || (
                pid == userPrefs.activeProfile &&
                    userPrefs.tokenOwner == pid &&
                    vaultManager.tokenMtimeMs(paths.profileVaultAppDir(pid)) <= vaultManager.tokenMtimeMs(paths.mainAppDataDir)
                )

            val homeOverride = if (useLive) paths.homeDir else paths.profileVaultHome(pid)
            val pb = ProcessBuilder(RuntimeEnv.buildAgyCommand(paths, *args.toTypedArray()))
            pb.directory(paths.filesDir)
            RuntimeEnv.applyAgyEnvironment(pb, paths, homeOverride = homeOverride)

            val p = pb.start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val tOut = Thread {
                p.inputStream.bufferedReader().use { r -> outBuf.append(r.readText()) }
            }.apply { start() }
            val tErr = Thread {
                p.errorStream.bufferedReader().use { r -> errBuf.append(r.readText()) }
            }.apply { start() }

            val finished = withTimeout(timeoutMs) {
                while (p.isAlive) delay(40L)
                true
            }
            if (!finished) {
                p.destroyForcibly()
                throw RuntimeException("Command timeout")
            }
            tOut.join(2000)
            tErr.join(2000)
            val code = p.exitValue()
            if (useLive && code == 0) {
                vaultManager.syncLiveAuthToVault(pid, userPrefs)
            }
            CliResult(code, outBuf.toString(), errBuf.toString())
        }
    }

    suspend fun refreshAccountStatus(profileId: String = userPrefs.activeProfile): String? {
        val pid = vaultManager.normalizeProfileId(profileId)
        val res = runAgyCli(listOf("login", "--status"), timeoutMs = 15_000L, profileId = pid)
        val raw = (res.stdout + "\n" + res.stderr).trim()
        val m = Regex("""Signed in as\s+([^\s(]+)""", RegexOption.IGNORE_CASE).find(raw)
        val email = m?.groupValues?.getOrNull(1)
        if (!email.isNullOrBlank()) {
            val emails = userPrefs.profileEmails.toMutableMap().apply { put(pid, email) }
            userPrefs = userPrefs.copy(profileEmails = emails)
            prefsStore.savePrefs(userPrefs)
            _prefs.value = userPrefs
            _uiState.value = _uiState.value.copy(
                activeEmail = if (pid == userPrefs.activeProfile) email else _uiState.value.activeEmail,
                profiles = buildProfilesList(userPrefs)
            )
            return email
        }
        return null
    }

    suspend fun refreshQuota(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastUsageFetchMs < 20_000L && _quotaState.value.rows.isNotEmpty()) {
            return
        }
        _quotaState.value = _quotaState.value.copy(loading = true, error = null)
        try {
            val res = runAgyCli(listOf("usage", "--json"), timeoutMs = 25_000L)
            if (_uiState.value.activeEmail.isNullOrBlank() || force) {
                runCatching { refreshAccountStatus(userPrefs.activeProfile) }
            }
            val rawOut = res.stdout.trim()
            val rows = mutableListOf<QuotaRow>()
            val jsonStart = rawOut.indexOf('{')
            val parsed = if (jsonStart >= 0) {
                runCatching { JSONObject(rawOut.substring(jsonStart)) }.getOrNull()
            } else null

            val groups = parsed?.optJSONObject("command")
                ?.optJSONObject("data")
                ?.optJSONArray("groups")

            if (groups != null) {
                for (i in 0 until groups.length()) {
                    val g = groups.optJSONObject(i) ?: continue
                    val gName = g.optString("name", "Models")
                    val buckets = g.optJSONArray("buckets") ?: continue
                    for (j in 0 until buckets.length()) {
                        val b = buckets.optJSONObject(j) ?: continue
                        val disabled = b.optBoolean("disabled", false)
                        val frac = if (!disabled && b.has("remaining_fraction") && !b.isNull("remaining_fraction")) {
                            (b.optDouble("remaining_fraction") * 100.0).toInt().coerceIn(0, 100)
                        } else null
                        rows.add(
                            QuotaRow(
                                group = gName,
                                label = b.optString("name", b.optString("window", "Limit")),
                                remaining = if (disabled) "Disabled" else if (frac != null) "$frac%" else "?",
                                percent = frac,
                                disabled = disabled,
                                resetAt = b.optString("reset_time", "").ifBlank { null },
                                description = b.optString("description", "").ifBlank { null }
                            )
                        )
                    }
                }
            } else {
                val fallback = parsed?.optString("response", rawOut) ?: rawOut
                for (line in fallback.lines()) {
                    val parts = line.trim().split('\t').map { it.trim() }
                    if (parts.size >= 3) {
                        val disabled = parts[2].equals("disabled", ignoreCase = true)
                        val pct = parts[2].filter { it.isDigit() }.toIntOrNull()
                        rows.add(
                            QuotaRow(
                                group = parts[0],
                                label = parts[1],
                                remaining = if (disabled) "Disabled" else parts[2],
                                percent = if (disabled) null else pct,
                                disabled = disabled,
                                resetAt = parts.getOrNull(3)?.ifBlank { null }
                            )
                        )
                    }
                }
            }

            if (rows.isEmpty() && res.code != 0) {
                throw RuntimeException(
                    parsed?.optString("error")?.ifBlank { null }
                        ?: res.stderr.ifBlank { rawOut }.ifBlank { "agy usage gagal (${res.code})" }
                )
            }
            lastUsageFetchMs = System.currentTimeMillis()
            _quotaState.value = QuotaState(
                loading = false,
                rows = rows,
                email = _uiState.value.activeEmail,
                tier = _uiState.value.tierName,
                updatedAt = lastUsageFetchMs
            )
        } catch (t: Throwable) {
            _quotaState.value = _quotaState.value.copy(
                loading = false,
                error = t.message ?: currentStrings().errQuotaFailed
            )
        }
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
            val name = c.optString("name", "")
            if (name.isNotBlank()) {
                out.add(SlashCommandItem(name = name, description = c.optString("description", "")))
            }
        }
        return out
    }

    private fun parseTimestamp(iso: String): Long {
        if (iso.isBlank()) return 0L
        return runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrDefault(0L)
    }
}
