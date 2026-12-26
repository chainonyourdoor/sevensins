package com.seven.sins.engine

enum class AgentKind(val wireName: String, val displayName: String) {
    HERMES("hermes", "Hermes"),
    OPENCODE("opencode", "OpenCode"),
    AGY("agy", "Antigravity");

    companion object {
        fun fromWire(raw: String?): AgentKind = when (raw?.trim()?.lowercase()) {
            "opencode" -> OPENCODE
            "agy", "antigravity" -> AGY
            else -> HERMES
        }
    }
}

enum class ProviderApiMode(val wireName: String, val label: String) {
    OPENAI_COMPATIBLE("openai_compatible", "OpenAI-Compatible"),
    ANTHROPIC_COMPATIBLE("anthropic_compatible", "Anthropic-Compatible");

    companion object {
        fun fromWire(raw: String?): ProviderApiMode = when (raw?.trim()?.lowercase()) {
            "anthropic_compatible", "anthropic_messages" -> ANTHROPIC_COMPATIBLE
            else -> OPENAI_COMPATIBLE
        }
    }
}

data class CustomProvider(
    val id: String = "",
    val name: String = "",
    val apiMode: ProviderApiMode = ProviderApiMode.OPENAI_COMPATIBLE,
    val baseUrl: String = "",
    val hasApiKey: Boolean = false,
    val apiKeyPreview: String = "",
    val models: List<String> = emptyList(),
    val defaultModel: String = "",
    val enabled: Boolean = true,
    val active: Boolean = false
)

data class ProviderTestResult(
    val ok: Boolean,
    val statusCode: Int,
    val latencyMs: Long,
    val discoveredModels: List<String> = emptyList(),
    val message: String = ""
)

data class RuntimeComponentStatus(
    val id: String,
    val name: String,
    val kind: String,
    val description: String,
    val installed: Boolean,
    val installedVersion: String? = null,
    val latestVersion: String? = null,
    val updateAvailable: Boolean = false,
    val source: String = ""
)

data class ContainerRuntimeState(
    val daemonVersion: String = "",
    val osPretty: String = "",
    val kernel: String = "",
    val arch: String = "aarch64",
    val storageMounted: Boolean = false,
    val checkedAt: Long? = null,
    val busy: Boolean = false,
    val checkingUpdates: Boolean = false,
    val activeTask: String? = null,
    val progress: Float = 0f,
    val statusMessage: String = "",
    val components: List<RuntimeComponentStatus> = emptyList()
)

enum class AndroidStorageMode { OFF, READ_ONLY, READ_WRITE }

data class DroidspacesContainer(
    val name: String,
    val hostname: String = "",
    val os: String = "",
    val running: Boolean = false,
    val pid: Int = 0,
    val netMode: String = "nat",
    val natIp: String = "",
    val portForwards: String = "",
    val androidStorage: Boolean = false,
    val storageMode: AndroidStorageMode = AndroidStorageMode.OFF,
    val ramUsedKb: Long = 0L,
    val uptime: String = ""
)

data class DroidspacesStatus(
    val scanned: Boolean = false,
    val rootAvailable: Boolean = false,
    val binaryInstalled: Boolean = false,
    val selectedContainer: String = "",
    val containers: List<DroidspacesContainer> = emptyList(),
    val daemonReady: Boolean = false,
    val daemonUrl: String = "http://127.0.0.1:8787",
    val busy: Boolean = false,
    val statusMessage: String = "",
    val error: String? = null
)

enum class AttachmentKind { IMAGE, VIDEO, AUDIO, PDF, FILE }

data class AttachmentMeta(
    val id: String,
    val name: String,
    val savedName: String,
    val path: String,
    val mimeType: String,
    val size: Long,
    val kind: AttachmentKind,
    val sentNative: Boolean = false,
    val previewUrl: String? = null
)

data class ToolCallState(
    val toolCallId: String,
    val name: String,
    val title: String,
    val status: String = "in_progress",
    val kind: String = "",
    val rawInput: String = "",
    val rawOutput: String = ""
)

data class PlanEntry(
    val content: String,
    val status: String = "pending",
    val priority: String = ""
)

enum class MessageRole { USER, ASSISTANT, SYSTEM }

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val text: String = "",
    val thought: String = "",
    val attachments: List<AttachmentMeta> = emptyList(),
    val tools: List<ToolCallState> = emptyList(),
    val plan: List<PlanEntry> = emptyList(),
    val streaming: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    val error: String? = null
)

data class ConfigOptionItem(
    val value: String,
    val name: String,
    val description: String = ""
)

data class ConfigOptionGroup(
    val id: String,
    val name: String,
    val category: String = "",
    val currentValue: String = "",
    val options: List<ConfigOptionItem> = emptyList()
)

data class SlashCommandItem(
    val name: String,
    val description: String = ""
)

data class PermissionOption(
    val optionId: String,
    val name: String,
    val kind: String = ""
)

data class PermissionRequest(
    val rpcId: String,
    val sessionId: String,
    val toolTitle: String,
    val toolName: String,
    val toolDetail: String,
    val options: List<PermissionOption>,
    val createdAt: Long = System.currentTimeMillis()
)

data class SessionSummary(
    val sessionId: String,
    val title: String,
    val cwd: String = "",
    val updatedAt: Long = 0L
)

data class ContextUsage(
    val used: Long = 0L,
    val size: Long = 0L
)

data class QuotaRow(
    val group: String,
    val label: String,
    val remaining: String,
    val percent: Int? = null,
    val disabled: Boolean = false,
    val resetAt: String? = null,
    val description: String? = null
)

data class QuotaState(
    val loading: Boolean = false,
    val rows: List<QuotaRow> = emptyList(),
    val email: String? = null,
    val tier: String? = null,
    val error: String? = null,
    val updatedAt: Long = 0L
)

data class AccountProfile(
    val id: String,
    val email: String?,
    val signedIn: Boolean,
    val active: Boolean
)

data class MemoryItem(
    val id: String,
    val text: String,
    val createdAt: Long = System.currentTimeMillis()
)

data class MemoryState(
    val enabled: Boolean = true,
    val items: List<MemoryItem> = emptyList()
)

enum class ThemeMode { SYSTEM, DARK, LIGHT }
enum class AppLang { AUTO, ID, EN }
enum class FontChoice { SYSTEM, SANS, SERIF }
enum class ColorPalette { PERIWINKLE, SAGE, SAND, MAUVE, NEUTRAL }

data class UserPrefs(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = false,
    val colorPalette: ColorPalette = ColorPalette.PERIWINKLE,
    val language: AppLang = AppLang.AUTO,
    val fontChoice: FontChoice = FontChoice.SYSTEM,
    val selectedContainer: String = "",
    val androidStorageMode: AndroidStorageMode = AndroidStorageMode.READ_ONLY,
    val daemonUrlOverride: String = ""
)

data class CachedDaemonSession(
    val containerName: String = "",
    val baseUrl: String = "",
    val token: String = "",
    val deployedSha: String = ""
)

data class OAuthState(
    val active: Boolean = false,
    val profileId: String = "1",
    val authUrl: String? = null,
    val statusMessage: String = "",
    val verifying: Boolean = false,
    val error: String? = null
)

data class DirEntry(
    val name: String,
    val path: String,
    val isDir: Boolean = true,
    val size: Long = 0L
)

data class FilePreviewData(
    val path: String,
    val name: String,
    val kind: AttachmentKind,
    val size: Long,
    val content: String = "",
    val truncated: Boolean = false,
    val error: String? = null
)

data class EngineUiState(
    val connected: Boolean = false,
    val connecting: Boolean = true,
    val daemonUrl: String = "http://127.0.0.1:8787",
    val activeAgent: AgentKind = AgentKind.HERMES,
    val agentInstalled: Boolean = false,
    val installedAgents: List<AgentKind> = emptyList(),
    val ready: Boolean = false,
    val busy: Boolean = false,
    val starting: Boolean = false,
    val needsLogin: Boolean = false,
    val agentName: String = "Hermes",
    val agentVersion: String = "",
    val activeProfile: String = "1",
    val activeEmail: String? = null,
    val profiles: List<AccountProfile> = emptyList(),
    val sessionId: String? = null,
    val cwd: String = "",
    val title: String = "",
    val messages: List<ChatMessage> = emptyList(),
    val sessions: List<SessionSummary> = emptyList(),
    val sessionsLoading: Boolean = false,
    val configOptions: List<ConfigOptionGroup> = emptyList(),
    val availableCommands: List<SlashCommandItem> = emptyList(),
    val contextUsage: ContextUsage? = null,
    val autoApprove: Boolean = false,
    val pendingPermissions: List<PermissionRequest> = emptyList(),
    val lastError: String? = null
)
