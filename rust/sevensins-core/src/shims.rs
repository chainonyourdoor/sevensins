use std::fs;
use std::io;
use std::os::unix::fs::{symlink, PermissionsExt};
use std::path::Path;

use crate::CorePaths;

pub fn chmod_mode(path: &Path, mode: u32) -> io::Result<()> {
    fs::set_permissions(path, fs::Permissions::from_mode(mode))
}

pub fn create_symlink_force(target: &str, link_path: &Path) -> io::Result<()> {
    if let Some(parent) = link_path.parent() {
        fs::create_dir_all(parent)?;
    }
    if fs::symlink_metadata(link_path).is_ok() {
        let _ = fs::remove_file(link_path);
    }
    symlink(target, link_path)
}

pub fn write_agy_cli_wrapper(paths: &CorePaths) -> io::Result<()> {
    let loader = paths.glibc_dir.join("lib/ld-linux-aarch64.so.1");
    let glibc_lib = paths.glibc_dir.join("lib");
    let agy_bin = paths.glibc_dir.join("bin/agy.va39");
    let cert = paths.glibc_dir.join("etc/tls/cert.pem");
    let lse = paths.glibc_dir.join("lib/liblse_compat.so");

    let script = format!(
        "#!/system/bin/sh\n\
unset LD_PRELOAD\n\
unset LD_LIBRARY_PATH\n\
export GODEBUG=\"netdns=cgo\"\n\
export SSL_CERT_FILE=\"{cert}\"\n\
export CURL_CA_BUNDLE=\"{cert}\"\n\
export AGY_AUTO_UPDATE=\"0\"\n\
if [ -f \"{lse}\" ] && ! /system/bin/grep -q atomics /proc/cpuinfo 2>/dev/null; then\n\
    exec /system/bin/sh -c 'exec \"$@\"' _ \"{loader}\" --library-path \"{glibc_lib}\" --preload \"{lse}\" \"{agy_bin}\" \"$@\"\n\
else\n\
    exec /system/bin/sh -c 'exec \"$@\"' _ \"{loader}\" --library-path \"{glibc_lib}\" \"{agy_bin}\" \"$@\"\n\
fi\n",
        cert = cert.display(),
        lse = lse.display(),
        loader = loader.display(),
        glibc_lib = glibc_lib.display(),
        agy_bin = agy_bin.display(),
    );

    let wrapper = paths.glibc_dir.join("bin/agy");
    if let Some(parent) = wrapper.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(&wrapper, &script)?;
    chmod_mode(&wrapper, 0o755)?;

    let usr_bin = paths.usr_dir.join("bin");
    if usr_bin.is_dir() {
        let usr_agy = usr_bin.join("agy");
        fs::write(&usr_agy, &script)?;
        chmod_mode(&usr_agy, 0o755)?;
    }
    Ok(())
}

pub fn write_shell_wrapper(paths: &CorePaths) -> io::Result<()> {
    let usr = paths.usr_dir.display();
    let app = paths.app_data_dir.display();
    let home = paths.home_dir.display();
    let fallback_cert = paths.glibc_dir.join("etc/tls/cert.pem");

    let script = format!(
        "#!/system/bin/sh\n\
_usr=\"{usr}\"\n\
_app=\"{app}\"\n\
_home=\"{home}\"\n\
_cert=\"$_usr/etc/tls/cert.pem\"\n\
[ -f \"$_cert\" ] || _cert=\"{fallback_cert}\"\n\
\n\
export PATH=\"$_usr/bin:/system/bin:/system/xbin:/sbin:/debug_ramdisk\"\n\
export PREFIX=\"$_usr\"\n\
export TMPDIR=\"$_usr/tmp\"\n\
[ -d \"$TMPDIR\" ] || /system/bin/mkdir -p \"$TMPDIR\" 2>/dev/null || true\n\
\n\
export SHELL=\"$_usr/bin/bash\"\n\
export SSL_CERT_FILE=\"$_cert\"\n\
export CURL_CA_BUNDLE=\"$_cert\"\n\
export GIT_SSL_CAINFO=\"$_cert\"\n\
export NODE_EXTRA_CA_CERTS=\"$_cert\"\n\
export REQUESTS_CA_BUNDLE=\"$_cert\"\n\
export PIP_CERT=\"$_cert\"\n\
export OPENSSL_CONF=\"$_usr/etc/tls/openssl.cnf\"\n\
export GIT_CONFIG_NOSYSTEM=1\n\
export GIT_ATTR_NOSYSTEM=1\n\
export GIT_EXEC_PATH=\"$_usr/libexec/git-core\"\n\
export GIT_TEMPLATE_DIR=\"$_usr/share/git-core/templates\"\n\
export PYTHONHOME=\"$_usr\"\n\
export TERMINFO=\"$_usr/share/terminfo\"\n\
export MAGIC=\"$_usr/share/misc/magic.mgc\"\n\
export NPM_CONFIG_CACHE=\"$TMPDIR/npm-cache\"\n\
export BUN_INSTALL_CACHE_DIR=\"$TMPDIR/bun-cache\"\n\
export PIP_CACHE_DIR=\"$TMPDIR/pip-cache\"\n\
export XDG_CONFIG_HOME=\"${{HOME:-$_home}}/.config\"\n\
export XDG_CACHE_HOME=\"${{HOME:-$_home}}/.cache\"\n\
export TERMUX__PREFIX=\"$_usr\"\n\
export TERMUX__ROOTFS=\"/\"\n\
export TERMUX_APP__DATA_DIR=\"$_app\"\n\
export TERMUX_APP__LEGACY_DATA_DIR=\"$_app\"\n\
export AGY_APPLICATION_ID=\"com.seven.sins\"\n\
\n\
_cmd=\"${{0##*/}}\"\n\
if [ -x \"$_usr/bin/bash\" ]; then\n\
    export LD_LIBRARY_PATH=\"$_usr/lib\"\n\
    if [ -f \"$_usr/lib/libtermux-exec.so\" ]; then\n\
        export LD_PRELOAD=\"$_usr/lib/libtermux-exec.so\"\n\
    else\n\
        unset LD_PRELOAD\n\
    fi\n\
    case \"$_cmd\" in\n\
        agy-shell.sh|bash|sh)\n\
            exec \"$_usr/bin/bash\" \"$@\"\n\
            ;;\n\
        *)\n\
            if [ -x \"$_usr/bin/$_cmd\" ]; then\n\
                exec \"$_usr/bin/$_cmd\" \"$@\"\n\
            else\n\
                exec \"$_usr/bin/bash\" \"$@\"\n\
            fi\n\
            ;;\n\
    esac\n\
else\n\
    exec /system/bin/sh \"$@\"\n\
fi\n",
        fallback_cert = fallback_cert.display(),
    );

    let wrapper = paths.glibc_dir.join("bin/agy-shell.sh");
    if let Some(parent) = wrapper.parent() {
        fs::create_dir_all(parent)?;
    }
    fs::write(&wrapper, script)?;
    chmod_mode(&wrapper, 0o755)?;
    Ok(())
}

pub fn ensure_usr_certs(paths: &CorePaths) -> io::Result<()> {
    let usr_cert = paths.usr_dir.join("etc/tls/cert.pem");
    let glibc_cert = paths.glibc_dir.join("etc/tls/cert.pem");
    if !usr_cert.is_file() && glibc_cert.is_file() {
        if let Some(parent) = usr_cert.parent() {
            fs::create_dir_all(parent)?;
        }
        fs::copy(&glibc_cert, &usr_cert)?;
    }
    Ok(())
}

pub fn sync_runtime_shims(paths: &CorePaths, rebuild_all: bool) -> io::Result<()> {
    write_shell_wrapper(paths)?;
    if paths.glibc_dir.join("bin/agy.va39").is_file() {
        write_agy_cli_wrapper(paths)?;
    }
    let _ = ensure_usr_certs(paths);

    let shell_wrapper = paths.glibc_dir.join("bin/agy-shell.sh");
    if !shell_wrapper.is_file() {
        return Ok(());
    }
    let wrapper_str = shell_wrapper.to_string_lossy().into_owned();
    let runtime_bin = paths.files_dir.join("runtime/bin");
    let glibc_bin = paths.glibc_dir.join("bin");
    fs::create_dir_all(&runtime_bin)?;
    fs::create_dir_all(&glibc_bin)?;

    if rebuild_all {
        if let Ok(entries) = fs::read_dir(&runtime_bin) {
            for entry in entries.flatten() {
                let _ = fs::remove_file(entry.path());
            }
        }
    }

    for name in ["bash", "sh"] {
        let _ = create_symlink_force(&wrapper_str, &runtime_bin.join(name));
        let _ = create_symlink_force(&wrapper_str, &glibc_bin.join(name));
    }

    let agy_wrapper = glibc_bin.join("agy");
    if agy_wrapper.is_file() {
        let agy_str = agy_wrapper.to_string_lossy().into_owned();
        let _ = create_symlink_force(&agy_str, &runtime_bin.join("agy"));
    }

    let usr_bin = paths.usr_dir.join("bin");
    if let Ok(entries) = fs::read_dir(&usr_bin) {
        for entry in entries.flatten() {
            let name = entry.file_name().to_string_lossy().into_owned();
            if matches!(name.as_str(), "agy" | "agy.va39" | "bash" | "sh") {
                continue;
            }
            let shim = runtime_bin.join(&name);
            if rebuild_all || fs::symlink_metadata(&shim).is_err() {
                let _ = create_symlink_force(&wrapper_str, &shim);
            }
        }
    }
    Ok(())
}
