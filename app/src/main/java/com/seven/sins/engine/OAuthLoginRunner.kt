package com.seven.sins.engine

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.browser.customtabs.CustomTabsIntent
import com.seven.sins.runtime.DnsCollector
import com.seven.sins.runtime.RuntimeEnv
import com.seven.sins.runtime.RuntimePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.Locale

class OAuthLoginRunner(
    private val context: Context,
    private val paths: RuntimePaths
) {
    companion object {
        private const val TAG = "OAuthLoginRunner"
        private val URL_REGEX = Regex("""https://[^\s"'<>]+""")
    }

    private val _state = MutableStateFlow(OAuthState())
    val state: StateFlow<OAuthState> = _state.asStateFlow()

    @Volatile
    private var activeProcess: Process? = null

    fun cancel() {
        try {
            activeProcess?.destroyForcibly()
        } catch (_: Throwable) {
        }
        activeProcess = null
        _state.value = OAuthState()
    }

    private fun isId(): Boolean =
        Locale.getDefault().language.lowercase(Locale.US) in setOf("id", "in", "ms")

    fun submitManualCode(code: String) {
        val clean = code.trim()
        if (clean.isEmpty()) return
        val proc = activeProcess ?: return
        try {
            val w = OutputStreamWriter(proc.outputStream, Charsets.UTF_8)
            w.write(clean + "\n")
            w.flush()
            _state.value = _state.value.copy(
                awaitingManualCode = false,
                verifying = true,
                error = null,
                statusMessage = if (isId()) "Memverifikasi kode otorisasi..." else "Verifying authorization code..."
            )
        } catch (t: Throwable) {
            Log.e(TAG, "submitManualCode failed", t)
            _state.value = _state.value.copy(
                awaitingManualCode = true,
                verifying = false,
                error = t.message
            )
        }
    }

    fun openUrlInBrowser(url: String) {
        try {
            val uri = Uri.parse(url)
            val customTabs = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabs.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            customTabs.launchUrl(context, uri)
        } catch (_: Throwable) {
            try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (t: Throwable) {
                Log.e(TAG, "openUrlInBrowser failed", t)
            }
        }
    }

    suspend fun runLogin(
        profileId: String
    ): Result<String> = withContext(Dispatchers.IO) {
        cancel()
        DnsCollector.writeNetworkConfigs(context, paths)

        val vaultHome = paths.profileVaultHome(profileId).apply { mkdirs() }
        // Always use Paste-Code OAuth (`agy login --no-browser`) — reliable on Android without broken localhost callbacks
        val args = arrayOf("login", "--no-browser")

        _state.value = OAuthState(
            active = true,
            profileId = profileId,
            isBridgeMode = false,
            statusMessage = if (isId()) "Menyiapkan link login Google..." else "Preparing Google sign-in link...",
            awaitingManualCode = false,
            verifying = false,
            error = null
        )

        val pb = ProcessBuilder(RuntimeEnv.buildAgyCommand(paths, *args))
        pb.directory(paths.filesDir)
        pb.redirectErrorStream(true)
        RuntimeEnv.applyAgyEnvironment(
            pb = pb,
            paths = paths,
            homeOverride = vaultHome,
            extraEnv = mapOf("BROWSER" to "/system/bin/true")
        )

        try {
            val proc = pb.start()
            activeProcess = proc
            var openedBrowser = false
            val fullLog = StringBuilder()

            BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String? = reader.readLine()
                while (line != null) {
                    val trimmed = line.trim()
                    if (trimmed.isNotEmpty()) {
                        fullLog.appendLine(trimmed)
                        Log.i(TAG, "[login] $trimmed")
                        val match = URL_REGEX.find(trimmed)
                        if (match != null) {
                            val url = match.value.trimEnd('.', ',', ')')
                            _state.value = _state.value.copy(
                                authUrl = url,
                                statusMessage = if (isId()) {
                                    "Login Google di browser, lalu tempel kode otorisasi atau URL callback di bawah."
                                } else {
                                    "Sign in with Google in browser, then paste the authorization code or callback URL below."
                                },
                                awaitingManualCode = true,
                                verifying = false
                            )
                            if (!openedBrowser) {
                                openedBrowser = true
                                openUrlInBrowser(url)
                            }
                        }
                    }
                    line = reader.readLine()
                }
            }

            val exitCode = proc.waitFor()
            activeProcess = null

            if (exitCode == 0) {
                val out = fullLog.toString()
                val emailRegex = Regex("""Signed in as\s+([^\s(]+)""", RegexOption.IGNORE_CASE)
                val email = emailRegex.find(out)?.groupValues?.getOrNull(1) ?: ""
                _state.value = OAuthState()
                Result.success(email)
            } else {
                val msg = fullLog.toString().lines().lastOrNull { it.isNotBlank() }
                    ?: if (isId()) "Login gagal (kode $exitCode)" else "Sign-in failed (exit $exitCode)"
                _state.value = _state.value.copy(
                    active = false,
                    verifying = false,
                    awaitingManualCode = false,
                    error = msg
                )
                Result.failure(RuntimeException(msg))
            }
        } catch (t: Throwable) {
            activeProcess = null
            val msg = t.message ?: if (isId()) "Login dibatalkan" else "Sign-in cancelled"
            _state.value = _state.value.copy(
                active = false,
                verifying = false,
                awaitingManualCode = false,
                error = msg
            )
            Result.failure(t)
        }
    }
}
