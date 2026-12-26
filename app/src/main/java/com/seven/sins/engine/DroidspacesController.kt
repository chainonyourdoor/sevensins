package com.seven.sins.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class DaemonConnectionInfo(
    val containerName: String,
    val baseUrl: String,
    val token: String,
    val deployedSha: String = ""
)

class DroidspacesController(private val context: Context) {
    companion object {
        private const val DS_BIN = "/data/local/Droidspaces/bin/droidspaces"
        private const val DS_CONTAINERS_DIR = "/data/local/Droidspaces/Containers"
        private const val DAEMON_PORT = 8787
        private const val ANDROID_STORAGE_SRC = "/storage/emulated/0"
        private const val ANDROID_STORAGE_DEST = "/mnt/android"
        private const val ASSET_DAEMON = "daemon/sevensinsd"
        private const val ASSET_DAEMON_SHA = "daemon/sevensinsd.sha256"
        private val VALID_NAME = Regex("^[A-Za-z0-9._-]+$")

        private const val SYSTEMD_UNIT = """[Unit]
Description=sevensins Multi-Agent ACP Daemon
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=/usr/local/bin/sevensinsd
Environment=SEVENSINS_BIND=0.0.0.0:8787
Environment=SEVENSINS_HOME=/root
Environment=HOME=/root
Environment=GODEBUG=netdns=cgo
Environment=AGY_AUTO_UPDATE=0
Environment=PATH=/usr/local/bin:/opt/hermes/bin:/usr/local/sbin:/usr/sbin:/usr/bin:/sbin:/bin
Restart=always
RestartSec=2

[Install]
WantedBy=multi-user.target
"""
    }

    private val opMutex = Mutex()
    private val _status = MutableStateFlow(DroidspacesStatus())
    val status: StateFlow<DroidspacesStatus> = _status.asStateFlow()

    private data class ExecOut(val code: Int, val stdout: String, val stderr: String)

    private fun runSu(command: String, timeoutSec: Long = 30L): ExecOut {
        return try {
            val pb = ProcessBuilder("su", "-c", command)
            val proc = pb.start()
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val tOut = Thread {
                runCatching {
                    proc.inputStream.bufferedReader().forEachLine {
                        outBuf.append(it).append('\n')
                    }
                }
            }.apply { start() }
            val tErr = Thread {
                runCatching {
                    proc.errorStream.bufferedReader().forEachLine {
                        errBuf.append(it).append('\n')
                    }
                }
            }.apply { start() }

            val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                tOut.join(500)
                tErr.join(500)
                return ExecOut(-1, outBuf.toString(), "Command timed out")
            }
            tOut.join(1000)
            tErr.join(1000)
            ExecOut(proc.exitValue(), outBuf.toString(), errBuf.toString())
        } catch (t: Throwable) {
            ExecOut(-1, "", t.message ?: "su failed")
        }
    }

    private fun isValidName(name: String): Boolean =
        name.isNotBlank() && name != "." && name != ".." && VALID_NAME.matches(name)

    fun bundledDaemonSha(): String = runCatching {
        context.assets.open(ASSET_DAEMON_SHA).bufferedReader().use { it.readText().trim() }
    }.getOrDefault("")

    fun markFastConnected(containerName: String, url: String) {
        _status.update {
            it.copy(
                scanned = true,
                rootAvailable = true,
                binaryInstalled = true,
                selectedContainer = containerName,
                daemonReady = true,
                daemonUrl = url,
                busy = false,
                statusMessage = "Connected to $containerName",
                error = null
            )
        }
    }

    private fun parseStorageMode(cfg: Map<String, String>, legacyAndroidStorage: Boolean): AndroidStorageMode {
        val rawBinds = (cfg["bind_mounts"] ?: "").trim()
        val binds = rawBinds.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val androidBind = binds.firstOrNull { spec ->
            val parts = spec.split(':')
            parts.size >= 2 && parts[1] == ANDROID_STORAGE_DEST
        }
        if (androidBind != null) {
            val flags = androidBind.split(':').drop(2).map { it.lowercase() }
            return if ("ro" in flags) AndroidStorageMode.READ_ONLY else AndroidStorageMode.READ_WRITE
        }
        return if (legacyAndroidStorage) AndroidStorageMode.READ_WRITE else AndroidStorageMode.OFF
    }

    private fun parseKeyValueConfig(text: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val idx = line.indexOf('=')
            if (idx > 0) {
                map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            }
        }
        return map
    }

    suspend fun refreshStatus(preferredContainer: String): DroidspacesStatus = withContext(Dispatchers.IO) {
        val rootCheck = runSu("id -u", 8)
        if (rootCheck.code != 0 || rootCheck.stdout.trim() != "0") {
            val st = DroidspacesStatus(
                scanned = true,
                rootAvailable = false,
                binaryInstalled = false,
                selectedContainer = preferredContainer,
                error = "Root access (KernelSU/Magisk) is required for Droidspaces control"
            )
            _status.value = st
            return@withContext st
        }

        val binCheck = runSu("[ -x $DS_BIN ] && echo OK", 8)
        if (!binCheck.stdout.contains("OK")) {
            val st = DroidspacesStatus(
                scanned = true,
                rootAvailable = true,
                binaryInstalled = false,
                selectedContainer = preferredContainer,
                error = "Droidspaces backend not found at $DS_BIN"
            )
            _status.value = st
            return@withContext st
        }

        val showOut = runSu("$DS_BIN --json show", 12)
        val runningMap = mutableMapOf<String, JSONObject>()
        runCatching {
            val idx = showOut.stdout.indexOf('{')
            if (idx >= 0) {
                val root = JSONObject(showOut.stdout.substring(idx))
                val arr = root.optJSONArray("running")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val name = obj.optString("name", "")
                        if (name.isNotBlank()) runningMap[name] = obj
                    }
                }
            }
        }

        val dirsOut = runSu("ls -1 $DS_CONTAINERS_DIR 2>/dev/null || true", 10)
        val names = dirsOut.stdout.lineSequence()
            .map { it.trim() }
            .filter { isValidName(it) }
            .toMutableSet()
        names.addAll(runningMap.keys)

        val containers = names.sorted().map { name ->
            val cfgOut = runSu("cat $DS_CONTAINERS_DIR/$name/container.config 2>/dev/null || true", 8)
            val cfg = parseKeyValueConfig(cfgOut.stdout)
            val runObj = runningMap[name]
            var os = runObj?.optString("os", "") ?: ""
            var netMode = cfg["net_mode"] ?: "nat"
            var natIp = cfg["static_nat_ip"] ?: ""
            var portForwards = cfg["port_forwards"] ?: ""
            var androidStorage = (cfg["enable_android_storage"] ?: "").lowercase() in setOf("1", "true", "yes", "on")
            var ramUsedKb = runObj?.optLong("ram_used_kb", 0L) ?: 0L
            var uptime = runObj?.optString("uptime", "") ?: ""
            var pid = runObj?.optInt("pid", 0) ?: 0

            if (runObj != null) {
                val infoOut = runSu("$DS_BIN --name=$name --json info 2>/dev/null || true", 10)
                runCatching {
                    val iIdx = infoOut.stdout.indexOf('{')
                    if (iIdx >= 0) {
                        val info = JSONObject(infoOut.stdout.substring(iIdx))
                        os = info.optString("os", os)
                        netMode = info.optString("networking_mode", netMode).lowercase()
                        natIp = info.optString("nat_ip", natIp)
                        portForwards = info.optString("port_forwards", portForwards)
                        androidStorage = info.optInt("android_storage", if (androidStorage) 1 else 0) == 1
                        ramUsedKb = info.optLong("ram_used_kb", ramUsedKb)
                        uptime = info.optString("uptime", uptime)
                        pid = info.optInt("pid", pid)
                    }
                }
            }

            val storageMode = parseStorageMode(cfg, androidStorage)
            DroidspacesContainer(
                name = name,
                hostname = cfg["hostname"] ?: runObj?.optString("hostname", name) ?: name,
                os = os.ifBlank { "Linux" },
                running = runObj != null,
                pid = pid,
                netMode = netMode,
                natIp = natIp,
                portForwards = portForwards,
                androidStorage = storageMode != AndroidStorageMode.OFF,
                storageMode = storageMode,
                ramUsedKb = ramUsedKb,
                uptime = uptime
            )
        }

        val next = _status.value.copy(
            scanned = true,
            rootAvailable = true,
            binaryInstalled = true,
            selectedContainer = preferredContainer,
            containers = containers,
            error = null
        )
        _status.value = next
        next
    }

    suspend fun startContainer(name: String): Result<Unit> = opMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isValidName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
            _status.update { it.copy(busy = true, statusMessage = "Starting container $name...", error = null) }
            try {
                val cfg = "$DS_CONTAINERS_DIR/$name/container.config"
                val out = runSu("$DS_BIN --conf='$cfg' start", 45)
                if (out.code != 0) {
                    val msg = (out.stderr + "\n" + out.stdout).trim().ifBlank { "Failed to start $name" }
                    _status.update { it.copy(busy = false, error = msg) }
                    return@withContext Result.failure(RuntimeException(msg))
                }
                delay(1500)
                refreshStatus(name)
                _status.update { it.copy(busy = false, statusMessage = "Container $name started") }
                Result.success(Unit)
            } catch (t: Throwable) {
                _status.update { it.copy(busy = false, error = t.message) }
                Result.failure(t)
            }
        }
    }

    suspend fun stopContainer(name: String): Result<Unit> = opMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isValidName(name)) return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
            _status.update { it.copy(busy = true, statusMessage = "Stopping container $name...", error = null) }
            val out = runSu("$DS_BIN --name=$name stop", 30)
            refreshStatus(name)
            _status.update { it.copy(busy = false, daemonReady = false, statusMessage = "Container $name stopped") }
            if (out.code == 0) Result.success(Unit)
            else Result.failure(RuntimeException(out.stderr.ifBlank { "Failed to stop $name" }))
        }
    }

    private fun extractBundledDaemon(): Pair<File, String>? {
        return try {
            val expectedSha = context.assets.open(ASSET_DAEMON_SHA).bufferedReader().use { it.readText().trim() }
            val cacheFile = File(context.cacheDir, "sevensinsd")
            context.assets.open(ASSET_DAEMON).use { input ->
                FileOutputStream(cacheFile).use { output ->
                    input.copyTo(output, 65536)
                }
            }
            cacheFile.setReadable(true, false)
            cacheFile to expectedSha
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureContainerConfig(name: String, storageMode: AndroidStorageMode): Boolean {
        val cfgPath = "$DS_CONTAINERS_DIR/$name/container.config"
        val raw = runSu("cat '$cfgPath' 2>/dev/null || true", 8).stdout
        if (raw.isBlank()) return false

        val lines = raw.lines().toMutableList()
        val map = parseKeyValueConfig(raw)
        var changed = false

        val netMode = (map["net_mode"] ?: "nat").lowercase()
        if (netMode != "host") {
            val existingPorts = (map["port_forwards"] ?: "").trim()
            val portList = existingPorts.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableList()
            val hasPort = portList.any {
                it.startsWith("$DAEMON_PORT:") || it == "$DAEMON_PORT" || it.startsWith("$DAEMON_PORT/")
            }
            if (!hasPort) {
                portList.add("$DAEMON_PORT:$DAEMON_PORT")
                val newVal = portList.joinToString(",")
                val idx = lines.indexOfFirst { it.trim().startsWith("port_forwards=") }
                if (idx >= 0) lines[idx] = "port_forwards=$newVal"
                else lines.add("port_forwards=$newVal")
                changed = true
            }
        }

        // Keep legacy unrestricted enable_android_storage disabled; control /mnt/android via explicit ro/rw bind mount
        val legacyStorageVal = (map["enable_android_storage"] ?: "").lowercase()
        if (legacyStorageVal in setOf("1", "true", "yes", "on")) {
            for (i in lines.indices) {
                if (lines[i].trim().startsWith("enable_android_storage=")) {
                    lines[i] = "enable_android_storage=0"
                }
            }
            changed = true
        }

        val existingBinds = (map["bind_mounts"] ?: "").trim()
        val bindList = existingBinds
            .split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filterNot { spec ->
                val parts = spec.split(':')
                parts.size >= 2 && parts[1] == ANDROID_STORAGE_DEST
            }
            .toMutableList()

        when (storageMode) {
            AndroidStorageMode.OFF -> Unit
            AndroidStorageMode.READ_ONLY -> bindList.add("$ANDROID_STORAGE_SRC:$ANDROID_STORAGE_DEST:ro")
            AndroidStorageMode.READ_WRITE -> bindList.add("$ANDROID_STORAGE_SRC:$ANDROID_STORAGE_DEST:rw")
        }

        val newBindsVal = bindList.joinToString(",")
        if (newBindsVal != existingBinds) {
            val idx = lines.indexOfFirst { it.trim().startsWith("bind_mounts=") }
            if (newBindsVal.isEmpty()) {
                if (idx >= 0) lines.removeAt(idx)
            } else if (idx >= 0) {
                lines[idx] = "bind_mounts=$newBindsVal"
            } else {
                lines.add("bind_mounts=$newBindsVal")
            }
            changed = true
        }

        if (changed) {
            val tmpLocal = File(context.cacheDir, "container.config.tmp")
            tmpLocal.writeText(lines.joinToString("\n").trimEnd() + "\n")
            tmpLocal.setReadable(true, false)
            runSu("cp '${tmpLocal.absolutePath}' '$cfgPath' && chmod 644 '$cfgPath'", 10)
            tmpLocal.delete()
        }
        return changed
    }

    suspend fun ensureDaemonReady(
        containerName: String,
        urlOverride: String = "",
        autoConfigureContainer: Boolean = true,
        storageMode: AndroidStorageMode = AndroidStorageMode.READ_ONLY
    ): Result<DaemonConnectionInfo> = opMutex.withLock {
        withContext(Dispatchers.IO) {
            if (!isValidName(containerName)) {
                return@withContext Result.failure(IllegalArgumentException("Invalid container name"))
            }
            _status.update {
                it.copy(
                    busy = true,
                    selectedContainer = containerName,
                    statusMessage = "Checking container $containerName...",
                    error = null
                )
            }
            try {
                val st = refreshStatus(containerName)
                if (!st.rootAvailable || !st.binaryInstalled) {
                    val err = st.error ?: "Droidspaces unavailable"
                    _status.update { it.copy(error = err) }
                    return@withContext Result.failure(RuntimeException(err))
                }

                val target = st.containers.find { it.name == containerName }
                if (target == null) {
                    val err = "Container '$containerName' not found in Droidspaces"
                    _status.update { it.copy(error = err) }
                    return@withContext Result.failure(RuntimeException(err))
                }

                val configChanged = if (autoConfigureContainer) {
                    ensureContainerConfig(containerName, storageMode = storageMode)
                } else {
                    false
                }

                val cfgPath = "$DS_CONTAINERS_DIR/$containerName/container.config"
                if (configChanged && target.running) {
                    _status.update { it.copy(statusMessage = "Restarting $containerName to apply port forward & storage...") }
                    runSu("$DS_BIN --name=$containerName stop", 25)
                    delay(1000)
                    val startOut = runSu("$DS_BIN --conf='$cfgPath' start", 45)
                    if (startOut.code != 0) {
                        val msg = (startOut.stderr + "\n" + startOut.stdout).trim().ifBlank { "Container restart failed" }
                        _status.update { it.copy(error = msg) }
                        return@withContext Result.failure(RuntimeException(msg))
                    }
                    delay(2000)
                } else if (!target.running) {
                    _status.update { it.copy(statusMessage = "Starting container $containerName...") }
                    val startOut = runSu("$DS_BIN --conf='$cfgPath' start", 45)
                    if (startOut.code != 0) {
                        val msg = (startOut.stderr + "\n" + startOut.stdout).trim().ifBlank { "Container start failed" }
                        _status.update { it.copy(error = msg) }
                        return@withContext Result.failure(RuntimeException(msg))
                    }
                    delay(2000)
                }

                var containerReady = false
                for (attempt in 0 until 12) {
                    val probeCmd = if (attempt < 8) {
                        "$DS_BIN --name=$containerName run -- sh -c 'test -S /run/systemd/private'"
                    } else {
                        "$DS_BIN --name=$containerName run -- true"
                    }
                    val probe = runSu(probeCmd, 6)
                    if (probe.code == 0) {
                        containerReady = true
                        break
                    }
                    delay(800)
                }
                if (!containerReady) {
                    val msg = "Container $containerName did not become ready in time"
                    _status.update { it.copy(error = msg) }
                    return@withContext Result.failure(RuntimeException(msg))
                }

                val bundled = extractBundledDaemon()
                if (bundled != null) {
                    val (localBin, expectedSha) = bundled
                    try {
                        val remoteShaOut = runSu(
                            "$DS_BIN --name=$containerName run -- sh -c 'sha256sum /usr/local/bin/sevensinsd 2>/dev/null | cut -d\" \" -f1'",
                            10
                        )
                        val remoteSha = remoteShaOut.stdout.trim()
                        val unitExists = runSu(
                            "$DS_BIN --name=$containerName run -- test -f /etc/systemd/system/sevensinsd.service && echo YES",
                            8
                        ).stdout.contains("YES")

                        if (remoteSha != expectedSha || !unitExists) {
                            _status.update { it.copy(statusMessage = "Deploying sevensinsd into $containerName...") }
                            val deployCmd =
                                "cat '${localBin.absolutePath}' | $DS_BIN --name=$containerName --stdin run -- sh -c 'cat > /usr/local/bin/sevensinsd.tmp && test -s /usr/local/bin/sevensinsd.tmp && chmod 755 /usr/local/bin/sevensinsd.tmp && mv /usr/local/bin/sevensinsd.tmp /usr/local/bin/sevensinsd'"
                            val depOut = runSu(deployCmd, 30)
                            if (depOut.code != 0) {
                                val msg = "Failed to deploy sevensinsd: ${(depOut.stderr + "\n" + depOut.stdout).trim()}"
                                _status.update { it.copy(error = msg) }
                                return@withContext Result.failure(RuntimeException(msg))
                            }

                            val unitFile = File(context.cacheDir, "sevensinsd.service")
                            try {
                                unitFile.writeText(SYSTEMD_UNIT)
                                unitFile.setReadable(true, false)
                                val unitOut = runSu(
                                    "cat '${unitFile.absolutePath}' | $DS_BIN --name=$containerName --stdin run -- sh -c 'cat > /etc/systemd/system/sevensinsd.service && test -s /etc/systemd/system/sevensinsd.service && systemctl daemon-reload && systemctl enable sevensinsd && systemctl restart sevensinsd'",
                                    25
                                )
                                if (unitOut.code != 0) {
                                    val msg = "Failed to start sevensinsd service: ${(unitOut.stderr + "\n" + unitOut.stdout).trim()}"
                                    _status.update { it.copy(error = msg) }
                                    return@withContext Result.failure(RuntimeException(msg))
                                }
                            } finally {
                                unitFile.delete()
                            }
                        } else {
                            val activeOut = runSu(
                                "$DS_BIN --name=$containerName run -- systemctl is-active sevensinsd 2>/dev/null || true",
                                8
                            )
                            if (activeOut.stdout.trim() != "active") {
                                _status.update { it.copy(statusMessage = "Starting sevensinsd service...") }
                                val startSvc = runSu("$DS_BIN --name=$containerName run -- systemctl restart sevensinsd", 20)
                                if (startSvc.code != 0) {
                                    val msg = "Failed to restart sevensinsd: ${(startSvc.stderr + "\n" + startSvc.stdout).trim()}"
                                    _status.update { it.copy(error = msg) }
                                    return@withContext Result.failure(RuntimeException(msg))
                                }
                            }
                        }
                    } finally {
                        localBin.delete()
                    }
                } else {
                    runSu("$DS_BIN --name=$containerName run -- systemctl start sevensinsd 2>/dev/null || true", 15)
                }

                _status.update { it.copy(statusMessage = "Reading daemon auth token...") }
                var token = ""
                for (attempt in 0 until 12) {
                    val tokOut = runSu(
                        "$DS_BIN --name=$containerName run -- cat /etc/sevensins/token 2>/dev/null || true",
                        8
                    )
                    val t = tokOut.stdout.trim()
                    if (t.length >= 32) {
                        token = t
                        break
                    }
                    delay(500)
                }

                if (token.isBlank()) {
                    val msg = "sevensinsd token not found inside $containerName"
                    _status.update { it.copy(error = msg) }
                    return@withContext Result.failure(RuntimeException(msg))
                }

                refreshStatus(containerName)
                val resolvedUrl = urlOverride.trim().trimEnd('/').ifBlank {
                    "http://127.0.0.1:$DAEMON_PORT"
                }
                val bundledSha = bundledDaemonSha()

                _status.update {
                    it.copy(
                        daemonReady = true,
                        daemonUrl = resolvedUrl,
                        statusMessage = "Connected to $containerName",
                        error = null
                    )
                }
                Result.success(DaemonConnectionInfo(containerName, resolvedUrl, token, bundledSha))
            } catch (t: Throwable) {
                val msg = t.message ?: "Droidspaces setup failed"
                _status.update { it.copy(daemonReady = false, error = msg) }
                Result.failure(t)
            } finally {
                _status.update { it.copy(busy = false) }
            }
        }
    }
}
