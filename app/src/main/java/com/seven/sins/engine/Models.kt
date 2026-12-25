package com.seven.sins.engine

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
    val rpcIdIsNumeric: Boolean,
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

enum class ThemeMode { SYSTEM, DARK, LIGHT }
enum class AppLang { AUTO, ID, EN }
enum class FontChoice { SYSTEM, ANTHROPIC_SANS, ANTHROPIC_SERIF }
enum class ColorPalette { PERIWINKLE, SAGE, SAND, MAUVE, NEUTRAL }
enum class EngineMode { STANDALONE, LOCAL_BRIDGE }

data class UserPrefs(
    val model: String? = null,
    val thoughtLevel: String? = null,
    val mode: String? = null,
    val autoApprove: Boolean = false,
    val activeProfile: String = "1",
    val tokenOwner: String = "1",
    val profileEmails: Map<String, String> = emptyMap(),
    val themeMode: ThemeMode = ThemeMode.DARK,
    val dynamicColor: Boolean = false,
    val colorPalette: ColorPalette = ColorPalette.PERIWINKLE,
    val language: AppLang = AppLang.AUTO,
    val fontChoice: FontChoice = FontChoice.SYSTEM,
    val lastCwd: String? = null,
    val engineMode: EngineMode = EngineMode.STANDALONE,
    val localServerUrl: String = "http://127.0.0.1:8787"
)

data class OAuthState(
    val active: Boolean = false,
    val profileId: String = "1",
    val loginId: String? = null,
    val isBridgeMode: Boolean = false,
    val authUrl: String? = null,
    val statusMessage: String = "",
    val awaitingManualCode: Boolean = true,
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
    val ready: Boolean = false,
    val busy: Boolean = false,
    val starting: Boolean = false,
    val needsLogin: Boolean = false,
    val agentName: String = "Antigravity",
    val agentVersion: String = "",
    val tierName: String = "",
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
    val lastError: String? = null,
    val engineMode: EngineMode = EngineMode.STANDALONE,
    val bridgeConnected: Boolean = false,
    val bridgeUrl: String = "http://127.0.0.1:8787"
)
