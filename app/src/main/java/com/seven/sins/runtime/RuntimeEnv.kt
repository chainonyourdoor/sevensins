package com.seven.sins.runtime

import java.io.File

object RuntimeEnv {

    private val cpuHasLseAtomics: Boolean by lazy {
        try {
            val info = File("/proc/cpuinfo").readText()
            info.contains("atomics")
        } catch (_: Throwable) {
            true
        }
    }

    fun buildAgyCommand(paths: RuntimePaths, vararg args: String): List<String> {
        val cmd = mutableListOf<String>()
        cmd.add(paths.loaderBin.absolutePath)
        cmd.add("--library-path")
        cmd.add(paths.glibcLibDir.absolutePath)
        if (!cpuHasLseAtomics && paths.lseCompatLib.isFile) {
            cmd.add("--preload")
            cmd.add(paths.lseCompatLib.absolutePath)
        }
        cmd.add(paths.agyBin.absolutePath)
        cmd.addAll(args)
        return cmd
    }

    fun applyAgyEnvironment(
        pb: ProcessBuilder,
        paths: RuntimePaths,
        homeOverride: File? = null,
        extraEnv: Map<String, String> = emptyMap()
    ) {
        val env = pb.environment()
        // Never leak Bionic LD_PRELOAD/LD_LIBRARY_PATH into glibc agy.va39
        env.remove("LD_PRELOAD")
        env.remove("LD_LIBRARY_PATH")

        val home = (homeOverride ?: paths.homeDir).absolutePath
        env["HOME"] = home
        env["USER"] = "sevensins"
        env["TMPDIR"] = paths.usrTmpDir.apply { mkdirs() }.absolutePath
        env["PREFIX"] = paths.usrDir.absolutePath
        env["SHELL"] = if (paths.shellWrapper.isFile) {
            paths.shellWrapper.absolutePath
        } else {
            "/system/bin/sh"
        }
        // CRITICAL: Never put Bionic usr/bin directly in glibc agy.va39's PATH.
        // agy.va39 spawns `bash -c ...` (and tools like git/rg) via PATH without Bionic
        // LD_LIBRARY_PATH; routing through runtime/bin shims guarantees agy-shell.sh sets
        // Bionic LD_LIBRARY_PATH + libtermux-exec.so + PYTHONHOME before exec'ing usr/bin/*.
        env["PATH"] = buildString {
            append(paths.runtimeBinDir.absolutePath).append(':')
            append(paths.glibcBinDir.absolutePath)
            append(":/system/bin:/system/xbin")
        }
        env["GODEBUG"] = "netdns=cgo"
        env["SSL_CERT_FILE"] = paths.certFile.absolutePath
        env["CURL_CA_BUNDLE"] = paths.certFile.absolutePath
        env["GIT_SSL_CAINFO"] = paths.certFile.absolutePath
        env["NODE_EXTRA_CA_CERTS"] = paths.certFile.absolutePath
        env["REQUESTS_CA_BUNDLE"] = paths.certFile.absolutePath
        env["PIP_CERT"] = paths.certFile.absolutePath
        env["XDG_CONFIG_HOME"] = "$home/.config"
        env["XDG_CACHE_HOME"] = "$home/.cache"
        env["LANG"] = "C.UTF-8"
        env["TERM"] = "xterm-256color"
        env["NO_COLOR"] = "1"
        env["AGY_AUTO_UPDATE"] = "0"
        env.putAll(extraEnv)
    }
}
