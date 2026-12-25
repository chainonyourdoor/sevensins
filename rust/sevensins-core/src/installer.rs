use std::collections::{BTreeMap, HashMap, HashSet};
use std::fs::{self, File};
use std::io::{self, BufRead, BufReader, BufWriter, Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::AtomicBool;

use flate2::read::GzDecoder;
use lzma_rust2::XzReader;
use ruzstd::decoding::StreamingDecoder;
use serde::Deserialize;
use zip::ZipArchive;

use crate::http::{check_cancel, HttpClient};
use crate::patcher::{self, DEB_ROOT, PREFIX};
use crate::shims;
use crate::{CoreError, CorePaths, RuntimeStatus, ToolPackInfo};

pub const CORE_MARKER: &str = ".core_version";
pub const BOOTSTRAP_MARKER: &str = ".bootstrap_version";
pub const ENV_MARKER: &str = ".env_version";

pub const GLIBC_LIBS: &[&str] = &[
    "ld-linux-aarch64.so.1",
    "libc.so.6",
    "libdl.so.2",
    "libgcc_s.so.1",
    "liblse_compat.so",
    "libm.so.6",
    "libnss_dns.so.2",
    "libnss_files.so.2",
    "libpthread.so.0",
    "libresolv.so.2",
    "librt.so.1",
];

#[derive(Debug, Clone)]
pub struct InstallerConfig {
    pub mirrors: Vec<String>,
    pub repositories: Vec<(String, String)>,
    pub bootstrap_url: String,
    pub glibc_source: String,
    pub agy_release_api: String,
    pub agy_latest_web: String,
    pub agy_expanded_prefix: String,
    pub agy_host_prefix: String,
}

impl Default for InstallerConfig {
    fn default() -> Self {
        Self {
            mirrors: vec![
                "https://packages-cf.termux.dev/apt".to_string(),
                "https://packages.termux.dev/apt".to_string(),
                "https://mirrors.bfsu.edu.cn/termux/apt".to_string(),
                "https://mirrors.tuna.tsinghua.edu.cn/termux/apt".to_string(),
            ],
            repositories: vec![
                (
                    "termux-main".to_string(),
                    "dists/stable/main/binary-aarch64/Packages.gz".to_string(),
                ),
                (
                    "termux-root".to_string(),
                    "dists/root/stable/binary-aarch64/Packages.gz".to_string(),
                ),
            ],
            bootstrap_url: "https://github.com/termux/termux-packages/releases/latest/download/bootstrap-aarch64.zip".to_string(),
            glibc_source: "https://raw.githubusercontent.com/werdio325-png/antigravity-android/main/modules/core".to_string(),
            agy_release_api: "https://api.github.com/repos/wallentx/antigravity-cli-termux/releases/latest".to_string(),
            agy_latest_web: "https://github.com/wallentx/antigravity-cli-termux/releases/latest".to_string(),
            agy_expanded_prefix: "https://github.com/wallentx/antigravity-cli-termux/releases/expanded_assets/".to_string(),
            agy_host_prefix: "https://github.com".to_string(),
        }
    }
}

#[derive(Debug, Clone)]
pub struct DebPkg {
    pub name: String,
    pub version: String,
    pub filename: String,
    pub sha256: String,
    pub size: u64,
    pub depends: String,
    pub pre_depends: String,
    pub provides: String,
    pub mirror: String,
}

#[derive(Debug, Deserialize)]
struct GithubRelease {
    #[serde(default)]
    tag_name: String,
    #[serde(default)]
    assets: Vec<GithubAsset>,
}

#[derive(Debug, Deserialize)]
struct GithubAsset {
    #[serde(default)]
    name: String,
    #[serde(default)]
    browser_download_url: String,
}

pub fn default_tool_packs() -> Vec<ToolPackInfo> {
    vec![
        ToolPackInfo {
            id: "dev".to_string(),
            title: "Dev & Git".to_string(),
            description: "git, gh, openssh, rsync, curl, wget, jq, ripgrep, sqlite, nano, tree, file, which, openssl".to_string(),
            packages: vec![
                "git", "gh", "openssh", "rsync", "curl", "wget", "openssl-tool",
                "ca-certificates", "jq", "ripgrep", "sqlite", "file", "tree",
                "which", "patch", "diffutils", "nano",
            ]
            .into_iter()
            .map(String::from)
            .collect(),
        },
        ToolPackInfo {
            id: "js_py".to_string(),
            title: "Node.js, Bun & pip".to_string(),
            description: "nodejs-lts, bun, python-pip".to_string(),
            packages: vec!["nodejs-lts", "bun", "python-pip"]
                .into_iter()
                .map(String::from)
                .collect(),
        },
        ToolPackInfo {
            id: "archives".to_string(),
            title: "Archive tools".to_string(),
            description: "7zip, zip, unzip, zstd, lz4, pigz, libarchive, cpio, xz-utils, bzip2, xxhash".to_string(),
            packages: vec![
                "tar", "gzip", "xz-utils", "bzip2", "zstd", "lz4", "pigz",
                "libarchive", "unzip", "zip", "7zip", "cpio", "xxhash",
            ]
            .into_iter()
            .map(String::from)
            .collect(),
        },
        ToolPackInfo {
            id: "android".to_string(),
            title: "Android & ROM tools".to_string(),
            description: "erofs-utils, android-tools, e2fsprogs, binutils, patchelf, lsof, procps, net-tools".to_string(),
            packages: vec![
                "erofs-utils", "android-tools", "e2fsprogs", "binutils",
                "patchelf", "dos2unix", "procps", "psmisc", "lsof",
                "net-tools", "inetutils",
            ]
            .into_iter()
            .map(String::from)
            .collect(),
        },
    ]
}

fn installed_file(usr_dir: &Path) -> PathBuf {
    usr_dir.join("var/lib/vpkg/installed.json")
}

pub fn read_installed(usr_dir: &Path) -> BTreeMap<String, String> {
    let path = installed_file(usr_dir);
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str::<BTreeMap<String, String>>(&s).ok())
        .unwrap_or_default()
}

pub fn write_installed(usr_dir: &Path, installed: &BTreeMap<String, String>) -> io::Result<()> {
    let target = installed_file(usr_dir);
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = target.with_extension("json.tmp");
    let data = serde_json::to_vec_pretty(installed)
        .map_err(|e| io::Error::new(io::ErrorKind::Other, e))?;
    fs::write(&tmp, &data)?;
    if fs::rename(&tmp, &target).is_err() {
        fs::write(&target, &data)?;
        let _ = fs::remove_file(&tmp);
    }
    Ok(())
}

pub fn sync_vpkg(usr_dir: &Path, debs_py: &[u8], pkg_py: &[u8]) -> io::Result<()> {
    let lib_dir = usr_dir.join("libexec/vpkg");
    fs::create_dir_all(&lib_dir)?;
    for (name, bytes) in [("debs.py", debs_py), ("pkg.py", pkg_py)] {
        if bytes.is_empty() {
            continue;
        }
        let dst = lib_dir.join(name);
        let unchanged = fs::read(&dst).map(|cur| cur == bytes).unwrap_or(false);
        if !unchanged {
            fs::write(&dst, bytes)?;
        }
    }
    let launcher = usr_dir.join("bin/pkg");
    if let Some(parent) = launcher.parent() {
        fs::create_dir_all(parent)?;
    }
    if fs::symlink_metadata(&launcher).is_ok() {
        let _ = fs::remove_file(&launcher);
    }
    let content = format!(
        "#!{PREFIX}/bin/bash\nexec {PREFIX}/bin/python {PREFIX}/libexec/vpkg/pkg.py \"$@\"\n"
    );
    fs::write(&launcher, content)?;
    shims::chmod_mode(&launcher, 0o755)?;
    Ok(())
}

pub fn inspect_status(paths: &CorePaths) -> RuntimeStatus {
    let core_ready = paths.glibc_dir.join(CORE_MARKER).is_file()
        && paths.glibc_dir.join("bin/agy.va39").is_file()
        && paths.glibc_dir.join("lib/ld-linux-aarch64.so.1").is_file();

    let bootstrap_ready = paths.usr_dir.join(BOOTSTRAP_MARKER).is_file()
        && paths.usr_dir.join("bin/bash").is_file();

    let env_ready = paths.usr_dir.join(ENV_MARKER).is_file()
        && paths.usr_dir.join("bin/bash").is_file()
        && paths.usr_dir.join("bin/python").is_file();

    let agy_version = fs::read_to_string(paths.glibc_dir.join(CORE_MARKER))
        .ok()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty() && s != "1" && s != "installed")
        .unwrap_or_default();

    let installed = if paths.usr_dir.is_dir() {
        read_installed(&paths.usr_dir)
    } else {
        BTreeMap::new()
    };

    let tools_count = fs::read_dir(paths.usr_dir.join("bin"))
        .map(|rd| rd.count() as i32)
        .unwrap_or(0);

    let glibc_bytes = if paths.glibc_dir.is_dir() {
        patcher::dir_size(&paths.glibc_dir)
    } else {
        0
    };
    let usr_bytes = if paths.usr_dir.is_dir() {
        patcher::dir_size(&paths.usr_dir)
    } else {
        0
    };

    RuntimeStatus {
        core_ready,
        bootstrap_ready,
        env_ready,
        agy_version,
        installed_packages: installed.keys().cloned().collect(),
        tools_count,
        glibc_bytes,
        usr_bytes,
    }
}

pub fn install_antigravity_core<F>(
    config: &InstallerConfig,
    paths: &CorePaths,
    http: &HttpClient,
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<String, CoreError>
where
    F: FnMut(f32, String),
{
    let staging = paths.glibc_dir.with_file_name(".glibc-stage");
    let archive_path = paths.cache_dir.join("antigravity-core.tar.gz.part");
    let result: Result<String, CoreError> = (|| {
        patcher::remove_tree(&staging)?;
        fs::create_dir_all(staging.join("bin"))?;
        fs::create_dir_all(staging.join("lib"))?;
        fs::create_dir_all(staging.join("etc/tls"))?;

        for (idx, lib) in GLIBC_LIBS.iter().enumerate() {
            check_cancel(cancel)?;
            let frac = 0.02 + 0.16 * (idx as f32 / GLIBC_LIBS.len() as f32);
            on_progress(
                frac,
                format!("Downloading glibc ({}/{}): {lib}", idx + 1, GLIBC_LIBS.len()),
            );
            let url = format!("{}/glibc/{lib}", config.glibc_source);
            let raw = http.get_bytes(&url, cancel)?;
            let patched = patcher::patch_bytes(&raw, false)?;
            verify_elf(&patched, lib, false)?;
            let dst = staging.join("lib").join(lib);
            fs::write(&dst, &patched)?;
            shims::chmod_mode(&dst, 0o755)?;
        }

        check_cancel(cancel)?;
        on_progress(0.20, "Downloading TLS certificates…".to_string());
        let cert_url = format!("{}/certs/ca-certificates.crt", config.glibc_source);
        let cert = http.get_bytes(&cert_url, cancel)?;
        fs::write(staging.join("etc/tls/cert.pem"), cert)?;
        fs::write(staging.join("etc/nsswitch.conf"), "hosts: files dns\n")?;
        fs::write(
            staging.join("etc/hosts"),
            "127.0.0.1 localhost\n::1 localhost\n",
        )?;

        on_progress(0.24, "Finding latest Antigravity release…".to_string());
        let (tag, download_url) = resolve_agy_asset(config, http, cancel)?;
        let tag_label = if tag.is_empty() {
            String::new()
        } else {
            format!(" {tag}")
        };

        http.download_file_sha256(&download_url, &archive_path, cancel, |done, total| {
            let dl_frac = match total {
                Some(t) if t > 0 => (done as f32 / t as f32).clamp(0.0, 1.0),
                _ => 0.3,
            };
            on_progress(
                0.25 + dl_frac * 0.55,
                format!(
                    "Downloading Antigravity{tag_label} ({})",
                    patcher::format_progress(done, total)
                ),
            );
        })?;

        check_cancel(cancel)?;
        on_progress(0.84, "Extracting and patching Antigravity…".to_string());
        let agy_dst = staging.join("bin/agy.va39");
        let found = extract_single_from_tgz(&archive_path, "agy.va39", &agy_dst, cancel)?;
        if !found {
            return Err(CoreError::msg(
                "agy.va39 not found inside Antigravity archive",
            ));
        }

        let mut head = [0u8; 20];
        File::open(&agy_dst)?.read_exact(&mut head)?;
        verify_elf(&head, "agy.va39", true)?;
        shims::chmod_mode(&agy_dst, 0o755)?;

        let version = if tag.is_empty() {
            "installed".to_string()
        } else {
            tag
        };
        fs::write(staging.join(CORE_MARKER), &version)?;

        on_progress(0.95, "Finalizing Antigravity runtime…".to_string());
        patcher::remove_tree(&paths.glibc_dir)?;
        fs::rename(&staging, &paths.glibc_dir)?;
        fs::create_dir_all(&paths.home_dir)?;
        shims::sync_runtime_shims(paths, false)?;
        on_progress(1.0, format!("Antigravity ({version}) ready"));
        Ok(version)
    })();

    let _ = fs::remove_file(&archive_path);
    let _ = patcher::remove_tree(&staging);
    result
}

fn extract_single_from_tgz(
    archive_path: &Path,
    basename: &str,
    dst: &Path,
    cancel: &AtomicBool,
) -> Result<bool, CoreError> {
    let file = File::open(archive_path)?;
    let gz = GzDecoder::new(BufReader::with_capacity(65536, file));
    let mut tar = tar::Archive::new(gz);
    for item in tar.entries()? {
        check_cancel(cancel)?;
        let mut entry = item?;
        if !entry.header().entry_type().is_file() {
            continue;
        }
        let path = entry.path()?.into_owned();
        let name = path.file_name().and_then(|n| n.to_str()).unwrap_or("");
        if name == basename {
            let out_file = File::create(dst)?;
            let mut writer = BufWriter::with_capacity(65536, out_file);
            patcher::patch_resolv_stream(&mut entry, &mut writer, 65536)?;
            writer.flush()?;
            return Ok(true);
        }
    }
    Ok(false)
}

fn resolve_agy_asset(
    config: &InstallerConfig,
    http: &HttpClient,
    cancel: &AtomicBool,
) -> Result<(String, String), CoreError> {
    let (status, bytes) = http.get_status_and_bytes(&config.agy_release_api, cancel)?;
    if status < 300 {
        let rel: GithubRelease = serde_json::from_slice(&bytes)
            .map_err(|e| CoreError::msg(format!("Invalid GitHub release JSON: {e}")))?;
        if let Some(asset) = rel.assets.into_iter().find(|a| a.name.ends_with(".tar.gz")) {
            return Ok((rel.tag_name, asset.browser_download_url));
        }
        return Err(CoreError::msg("No .tar.gz asset in Antigravity release"));
    }
    if status != 403 && status != 429 {
        return Err(CoreError::msg(format!(
            "GitHub API returned HTTP {status} for Antigravity release"
        )));
    }

    let location = http
        .redirect_location(&config.agy_latest_web, cancel)?
        .ok_or_else(|| CoreError::msg("Could not resolve latest Antigravity release tag"))?;
    let tag = location
        .rsplit("/tag/")
        .next()
        .unwrap_or("")
        .split(['?', '#'])
        .next()
        .unwrap_or("")
        .to_string();
    if tag.is_empty() || tag == location {
        return Err(CoreError::msg(format!(
            "Could not parse release tag from {location}"
        )));
    }

    let expanded_url = format!("{}{tag}", config.agy_expanded_prefix);
    let html = http.get_string(&expanded_url, cancel)?;
    let href = find_tar_gz_href(&html)
        .ok_or_else(|| CoreError::msg(format!("No .tar.gz asset link found for {tag}")))?;
    let url = if href.starts_with("http://") || href.starts_with("https://") {
        href
    } else {
        format!("{}{href}", config.agy_host_prefix)
    };
    Ok((tag, url))
}

fn find_tar_gz_href(html: &str) -> Option<String> {
    let mut rest = html;
    while let Some(idx) = rest.find("href=\"") {
        let after = &rest[idx + 6..];
        let end = after.find('"')?;
        let candidate = &after[..end];
        if candidate.contains("/releases/download/") && candidate.ends_with(".tar.gz") {
            return Some(candidate.to_string());
        }
        rest = &after[end + 1..];
    }
    None
}

fn verify_elf(bytes: &[u8], name: &str, require_aarch64: bool) -> Result<(), CoreError> {
    if bytes.len() < 4 || &bytes[..4] != b"\x7fELF" {
        return Err(CoreError::msg(format!("{name} is not a valid ELF binary")));
    }
    if require_aarch64 && (bytes.len() < 20 || bytes[18] != 183) {
        return Err(CoreError::msg(format!(
            "{name} is not a valid AArch64 ELF binary"
        )));
    }
    Ok(())
}

pub fn install_linux_base<F>(
    config: &InstallerConfig,
    paths: &CorePaths,
    http: &HttpClient,
    reinstall: bool,
    debs_py: &[u8],
    pkg_py: &[u8],
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<i32, CoreError>
where
    F: FnMut(f32, String),
{
    fs::create_dir_all(&paths.home_dir)?;
    let bootstrap_ready = paths.usr_dir.join(BOOTSTRAP_MARKER).is_file()
        && paths.usr_dir.join("bin/bash").is_file();
    let env_ready = paths.usr_dir.join(ENV_MARKER).is_file()
        && paths.usr_dir.join("bin/bash").is_file()
        && paths.usr_dir.join("bin/python").is_file();

    if reinstall || (!bootstrap_ready && !env_ready) {
        install_bootstrap(config, paths, http, debs_py, pkg_py, cancel, |frac, msg| {
            on_progress(frac * 0.55, msg);
        })?;
    } else {
        sync_vpkg(&paths.usr_dir, debs_py, pkg_py)?;
    }

    fs::create_dir_all(paths.usr_dir.join("tmp"))?;

    let installed_count = if reinstall || !paths.usr_dir.join("bin/python").is_file() {
        install_packages(
            config,
            paths,
            http,
            &["python".to_string()],
            reinstall,
            cancel,
            |frac, msg| on_progress(0.55 + frac * 0.42, msg),
        )?
    } else {
        0
    };

    fs::write(paths.usr_dir.join(ENV_MARKER), "1")?;
    shims::sync_runtime_shims(paths, true)?;
    on_progress(1.0, "Linux base ready".to_string());
    Ok(installed_count)
}

pub fn install_bootstrap<F>(
    config: &InstallerConfig,
    paths: &CorePaths,
    http: &HttpClient,
    debs_py: &[u8],
    pkg_py: &[u8],
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<(), CoreError>
where
    F: FnMut(f32, String),
{
    let zip_path = paths.cache_dir.join("bootstrap-aarch64.zip.part");
    let staging = paths.usr_dir.with_file_name(".usr-stage");

    let result: Result<(), CoreError> = (|| {
        http.download_file_sha256(&config.bootstrap_url, &zip_path, cancel, |done, total| {
            let dl = match total {
                Some(t) if t > 0 => (done as f32 / t as f32).clamp(0.0, 1.0),
                _ => 0.3,
            };
            on_progress(
                dl * 0.55,
                format!(
                    "Downloading Linux base ({})",
                    patcher::format_progress(done, total)
                ),
            );
        })?;

        check_cancel(cancel)?;
        on_progress(0.58, "Extracting Linux base…".to_string());
        patcher::remove_tree(&staging)?;
        fs::create_dir_all(&staging)?;

        let file = File::open(&zip_path)?;
        let mut archive = ZipArchive::new(file)
            .map_err(|e| CoreError::msg(format!("Invalid bootstrap ZIP: {e}")))?;
        let total_entries = archive.len().max(1);
        let mut symlinks: Vec<(String, String)> = Vec::new();
        let mut extracted = 0usize;

        for i in 0..archive.len() {
            check_cancel(cancel)?;
            let mut entry = archive
                .by_index(i)
                .map_err(|e| CoreError::msg(format!("ZIP read error: {e}")))?;
            let raw_name = entry
                .name()
                .map_err(|e| CoreError::msg(format!("ZIP entry name error: {e}")))?
                .into_owned();
            let name = raw_name.trim_start_matches("./").to_string();
            if name == "SYMLINKS.txt" {
                let mut text = String::new();
                entry.read_to_string(&mut text)?;
                for line in text.lines() {
                    if let Some((src, dst)) = line.split_once('\u{2190}') {
                        symlinks.push((src.to_string(), dst.to_string()));
                    }
                }
                continue;
            }
            if entry.is_dir() || name.is_empty() || patcher::pruned(&name) {
                continue;
            }
            let target = patcher::safe_join(&staging, &name)?;
            if fs::symlink_metadata(&target).is_ok() {
                let _ = fs::remove_file(&target);
            }
            {
                let out_file = File::create(&target)?;
                let mut writer = BufWriter::with_capacity(65536, out_file);
                patcher::patch_userland_stream(&mut entry, &mut writer, true, 65536)?;
                writer.flush()?;
            }
            let unix_mode = entry.unix_mode().unwrap_or(0);
            let executable = name.starts_with("bin/")
                || name.starts_with("libexec/")
                || name.starts_with("lib/apt/")
                || (unix_mode & 0o111) != 0;
            shims::chmod_mode(&target, if executable { 0o755 } else { 0o644 })?;
            extracted += 1;
            if extracted % 250 == 0 {
                let frac = 0.58 + 0.34 * (i as f32 / total_entries as f32);
                on_progress(frac, format!("Extracting Linux base ({extracted} files)"));
            }
        }

        for (source, raw_target) in symlinks {
            check_cancel(cancel)?;
            let link_name = raw_target.trim_start_matches("./");
            if link_name.is_empty() || patcher::pruned(link_name) {
                continue;
            }
            let dest = patcher::safe_join(&staging, link_name)?;
            let patched_src = patcher::patch_string(&source);
            shims::create_symlink_force(&patched_src, &dest)?;
        }

        let dpkg_status = staging.join("var/lib/dpkg/status");
        let mut installed = BTreeMap::new();
        if dpkg_status.is_file() {
            let reader = BufReader::new(File::open(&dpkg_status)?);
            parse_stanzas(reader, |fields| {
                if let Some(pkg) = fields.get("Package") {
                    let ver = fields
                        .get("Version")
                        .cloned()
                        .unwrap_or_else(|| "0".to_string());
                    installed.insert(pkg.clone(), ver);
                }
            })?;
        }
        write_installed(&staging, &installed)?;
        sync_vpkg(&staging, debs_py, pkg_py)?;
        fs::create_dir_all(staging.join("tmp"))?;
        fs::write(staging.join(BOOTSTRAP_MARKER), "1")?;

        on_progress(0.96, "Moving Linux base into place…".to_string());
        patcher::remove_tree(&paths.usr_dir)?;
        fs::rename(&staging, &paths.usr_dir)?;
        Ok(())
    })();

    let _ = fs::remove_file(&zip_path);
    let _ = patcher::remove_tree(&staging);
    result
}

pub fn load_index<F>(
    config: &InstallerConfig,
    http: &HttpClient,
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<HashMap<String, DebPkg>, CoreError>
where
    F: FnMut(String),
{
    let mut combined: HashMap<String, DebPkg> = HashMap::new();
    for (repo, path) in &config.repositories {
        check_cancel(cancel)?;
        on_progress(format!("Loading {repo} package index…"));
        let mut last_err = String::new();
        let mut loaded = false;
        for mirror in &config.mirrors {
            check_cancel(cancel)?;
            let base = format!("{mirror}/{repo}");
            let url = format!("{base}/{path}");
            match http.get_bytes(&url, cancel) {
                Ok(raw_gz) => {
                    let gz = GzDecoder::new(io::Cursor::new(raw_gz));
                    let reader = BufReader::new(gz);
                    parse_stanzas(reader, |fields| {
                        let Some(name) = fields.get("Package") else {
                            return;
                        };
                        combined.entry(name.clone()).or_insert_with(|| DebPkg {
                            name: name.clone(),
                            version: fields
                                .get("Version")
                                .cloned()
                                .unwrap_or_else(|| "0".to_string()),
                            filename: fields.get("Filename").cloned().unwrap_or_default(),
                            sha256: fields.get("SHA256").cloned().unwrap_or_default(),
                            size: fields
                                .get("Size")
                                .and_then(|s| s.parse::<u64>().ok())
                                .unwrap_or(0),
                            depends: fields.get("Depends").cloned().unwrap_or_default(),
                            pre_depends: fields.get("Pre-Depends").cloned().unwrap_or_default(),
                            provides: fields.get("Provides").cloned().unwrap_or_default(),
                            mirror: base.clone(),
                        });
                    })?;
                    loaded = true;
                    break;
                }
                Err(CoreError::Cancelled) => return Err(CoreError::Cancelled),
                Err(err) => {
                    last_err = err.to_string();
                }
            }
        }
        if !loaded {
            return Err(CoreError::msg(format!(
                "No mirror reachable for {repo}: {last_err}"
            )));
        }
    }
    Ok(combined)
}

pub fn resolve_packages(
    wanted: &[String],
    index: &HashMap<String, DebPkg>,
    installed: &BTreeMap<String, String>,
) -> Result<Vec<DebPkg>, CoreError> {
    let mut provides: HashMap<String, Vec<String>> = HashMap::new();
    for (name, rec) in index {
        if rec.provides.is_empty() {
            continue;
        }
        for clause in rec.provides.split(',') {
            for v in clause_names(clause) {
                provides.entry(v).or_default().push(name.clone());
            }
        }
    }

    let real = |name: &str| -> Option<String> {
        if index.contains_key(name) {
            Some(name.to_string())
        } else {
            provides.get(name).and_then(|list| list.first()).cloned()
        }
    };

    let missing: Vec<&str> = wanted
        .iter()
        .map(|s| s.as_str())
        .filter(|item| real(item).is_none())
        .collect();
    if !missing.is_empty() {
        return Err(CoreError::msg(format!(
            "Unknown package(s): {}",
            missing.join(", ")
        )));
    }

    let mut ordered = Vec::new();
    let mut seen = HashSet::new();

    fn visit(
        name: &str,
        index: &HashMap<String, DebPkg>,
        provides: &HashMap<String, Vec<String>>,
        installed: &BTreeMap<String, String>,
        seen: &mut HashSet<String>,
        ordered: &mut Vec<DebPkg>,
    ) {
        if !seen.insert(name.to_string()) {
            return;
        }
        let Some(rec) = index.get(name) else {
            return;
        };
        for field in [&rec.pre_depends, &rec.depends] {
            if field.is_empty() {
                continue;
            }
            for clause in field.split(',') {
                let options: Vec<String> = clause_names(clause)
                    .into_iter()
                    .filter_map(|n| {
                        if index.contains_key(&n) {
                            Some(n)
                        } else {
                            provides.get(&n).and_then(|l| l.first()).cloned()
                        }
                    })
                    .collect();
                if options.is_empty()
                    || options
                        .iter()
                        .any(|o| installed.contains_key(o) || seen.contains(o))
                {
                    continue;
                }
                visit(&options[0], index, provides, installed, seen, ordered);
            }
        }
        ordered.push(rec.clone());
    }

    for item in wanted {
        if let Some(name) = real(item) {
            if !installed.contains_key(&name) {
                visit(&name, index, &provides, installed, &mut seen, &mut ordered);
            }
        }
    }
    Ok(ordered)
}

pub fn install_packages<F>(
    config: &InstallerConfig,
    paths: &CorePaths,
    http: &HttpClient,
    wanted: &[String],
    reinstall: bool,
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<i32, CoreError>
where
    F: FnMut(f32, String),
{
    let mut cleaned = Vec::new();
    let mut uniq = HashSet::new();
    for w in wanted {
        let trimmed = w.trim();
        if !trimmed.is_empty() && uniq.insert(trimmed.to_string()) {
            cleaned.push(trimmed.to_string());
        }
    }
    if cleaned.is_empty() {
        return Ok(0);
    }

    let mut installed = read_installed(&paths.usr_dir);
    let mut lookup = installed.clone();
    if reinstall {
        for name in &cleaned {
            lookup.remove(name);
        }
    }

    let index = load_index(config, http, cancel, |msg| on_progress(0.05, msg))?;
    let queue = resolve_packages(&cleaned, &index, &lookup)?;
    if queue.is_empty() {
        return Ok(0);
    }

    install_queue(
        &queue,
        paths,
        http,
        &mut installed,
        cancel,
        |frac, msg| on_progress(0.08 + frac * 0.90, msg),
    )?;
    shims::sync_runtime_shims(paths, false)?;
    on_progress(1.0, format!("Installed {} package(s)", queue.len()));
    Ok(queue.len() as i32)
}

pub fn upgrade_packages<F>(
    config: &InstallerConfig,
    paths: &CorePaths,
    http: &HttpClient,
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<i32, CoreError>
where
    F: FnMut(f32, String),
{
    let mut installed = read_installed(&paths.usr_dir);
    let index = load_index(config, http, cancel, |msg| on_progress(0.05, msg))?;
    let stale: Vec<String> = installed
        .iter()
        .filter(|(name, ver)| index.get(*name).map(|r| r.version != **ver).unwrap_or(false))
        .map(|(name, _)| name.clone())
        .collect();
    if stale.is_empty() {
        return Ok(0);
    }
    let mut lookup = installed.clone();
    for name in &stale {
        lookup.remove(name);
    }
    let queue = resolve_packages(&stale, &index, &lookup)?;
    install_queue(
        &queue,
        paths,
        http,
        &mut installed,
        cancel,
        |frac, msg| on_progress(0.08 + frac * 0.90, msg),
    )?;
    shims::sync_runtime_shims(paths, false)?;
    on_progress(1.0, format!("Upgraded {} package(s)", queue.len()));
    Ok(queue.len() as i32)
}

fn install_queue<F>(
    queue: &[DebPkg],
    paths: &CorePaths,
    http: &HttpClient,
    installed: &mut BTreeMap<String, String>,
    cancel: &AtomicBool,
    mut on_progress: F,
) -> Result<(), CoreError>
where
    F: FnMut(f32, String),
{
    let total_count = queue.len();
    for (idx, pkg) in queue.iter().enumerate() {
        check_cancel(cancel)?;
        let base_frac = idx as f32 / total_count as f32;
        let span = 1.0 / total_count as f32;
        let step = format!("{}/{}", idx + 1, total_count);
        let deb_path = paths.cache_dir.join(format!("pkg-{}.deb.part", pkg.name));

        let res: Result<(), CoreError> = (|| {
            let url = format!("{}/{}", pkg.mirror, pkg.filename);
            let sha = http.download_file_sha256(&url, &deb_path, cancel, |done, total| {
                let expected = total.filter(|&t| t > 0).or((pkg.size > 0).then_some(pkg.size));
                let dl = match expected {
                    Some(t) => (done as f32 / t as f32).clamp(0.0, 1.0),
                    None => 0.4,
                };
                on_progress(
                    base_frac + span * dl * 0.75,
                    format!(
                        "Downloading {} ({step} · {})",
                        pkg.name,
                        patcher::format_progress(done, expected)
                    ),
                );
            })?;
            if !pkg.sha256.is_empty() && !sha.eq_ignore_ascii_case(&pkg.sha256) {
                return Err(CoreError::msg(format!(
                    "Checksum mismatch for {}",
                    pkg.name
                )));
            }
            on_progress(
                base_frac + span * 0.80,
                format!("Installing {} ({step})…", pkg.name),
            );
            extract_deb(&deb_path, &paths.usr_dir, cancel)?;
            installed.insert(pkg.name.clone(), pkg.version.clone());
            write_installed(&paths.usr_dir, installed)?;
            Ok(())
        })();

        let _ = fs::remove_file(&deb_path);
        res?;
    }
    Ok(())
}

pub fn extract_deb(deb_path: &Path, usr_dir: &Path, cancel: &AtomicBool) -> Result<(), CoreError> {
    let mut reader = BufReader::with_capacity(65536, File::open(deb_path)?);
    let mut magic = [0u8; 8];
    reader.read_exact(&mut magic)?;
    if &magic != b"!<arch>\n" {
        return Err(CoreError::msg("Not a valid deb archive"));
    }

    let mut hdr = [0u8; 60];
    loop {
        check_cancel(cancel)?;
        let first = match reader.read(&mut hdr[..1])? {
            0 => return Err(CoreError::msg("deb archive has no data member")),
            _ => 1,
        };
        reader.read_exact(&mut hdr[first..])?;
        let name = String::from_utf8_lossy(&hdr[..16])
            .trim()
            .trim_end_matches('/')
            .to_string();
        let size: u64 = String::from_utf8_lossy(&hdr[48..58])
            .trim()
            .parse()
            .map_err(|_| CoreError::msg("Invalid ar entry size in deb"))?;

        if name.starts_with("data.tar") {
            let limited = reader.take(size);
            if name == "data.tar" {
                extract_deb_tar(limited, usr_dir, cancel)?;
            } else if name.ends_with(".gz") {
                extract_deb_tar(GzDecoder::new(limited), usr_dir, cancel)?;
            } else if name.ends_with(".xz") {
                extract_deb_tar(XzReader::new(limited, true), usr_dir, cancel)?;
            } else if name.ends_with(".zst") {
                let dec = StreamingDecoder::new(limited)
                    .map_err(|e| CoreError::msg(format!("zstd decode error: {e}")))?;
                extract_deb_tar(dec, usr_dir, cancel)?;
            } else {
                return Err(CoreError::msg(format!(
                    "Unsupported deb data archive: {name}"
                )));
            }
            return Ok(());
        }

        let skip = size + (size & 1);
        io::copy(&mut reader.by_ref().take(skip), &mut io::sink())?;
    }
}

fn extract_deb_tar<R: Read>(
    reader: R,
    usr_dir: &Path,
    cancel: &AtomicBool,
) -> Result<(), CoreError> {
    fs::create_dir_all(usr_dir)?;
    let mut tar = tar::Archive::new(reader);
    let mut hardlinks: Vec<(String, PathBuf)> = Vec::new();

    for item in tar.entries()? {
        check_cancel(cancel)?;
        let mut entry = item?;
        let entry_type = entry.header().entry_type();
        let mode = entry.header().mode().unwrap_or(0o644);
        let raw_name = entry.path()?.to_string_lossy().into_owned();
        let link_name = entry
            .link_name()?
            .map(|p| p.to_string_lossy().into_owned());

        let clean = strip_leading(&raw_name);
        let Some(rel) = clean.strip_prefix(DEB_ROOT) else {
            continue;
        };
        let rel = rel.trim_end_matches('/');
        if rel.is_empty() || patcher::pruned(rel) {
            continue;
        }
        let target = patcher::safe_join(usr_dir, rel)?;

        if entry_type.is_dir() {
            fs::create_dir_all(&target)?;
        } else if entry_type.is_symlink() {
            if let Some(link) = link_name {
                let patched = patcher::patch_string(&link);
                shims::create_symlink_force(&patched, &target)?;
            }
        } else if entry_type.is_hard_link() {
            if let Some(link) = link_name {
                hardlinks.push((link, target));
            }
        } else if entry_type.is_file() {
            if fs::symlink_metadata(&target).is_ok() {
                let _ = fs::remove_file(&target);
            }
            {
                let out = File::create(&target)?;
                let mut writer = BufWriter::with_capacity(65536, out);
                patcher::patch_userland_stream(&mut entry, &mut writer, true, 65536)?;
                writer.flush()?;
            }
            shims::chmod_mode(&target, if (mode & 0o111) != 0 { 0o755 } else { 0o644 })?;
        }
    }

    for (raw_link, dest) in hardlinks {
        let clean = strip_leading(&raw_link);
        let Some(rel) = clean.strip_prefix(DEB_ROOT) else {
            continue;
        };
        let rel = rel.trim_end_matches('/');
        if rel.is_empty() || patcher::pruned(rel) {
            continue;
        }
        let source = patcher::safe_join(usr_dir, rel)?;
        if !source.is_file() {
            continue;
        }
        if let Some(parent) = dest.parent() {
            fs::create_dir_all(parent)?;
        }
        if fs::symlink_metadata(&dest).is_ok() {
            let _ = fs::remove_file(&dest);
        }
        fs::copy(&source, &dest)?;
        if let Ok(meta) = fs::metadata(&source) {
            let _ = fs::set_permissions(&dest, meta.permissions());
        }
    }
    Ok(())
}

fn strip_leading(path: &str) -> &str {
    let mut s = path;
    loop {
        if let Some(rest) = s.strip_prefix("./") {
            s = rest;
        } else if let Some(rest) = s.strip_prefix('/') {
            s = rest;
        } else {
            break;
        }
    }
    s
}

pub fn parse_stanzas<R: BufRead, F>(mut reader: R, mut on_record: F) -> io::Result<()>
where
    F: FnMut(&HashMap<String, String>),
{
    let mut fields: HashMap<String, String> = HashMap::new();
    let mut line = String::new();
    loop {
        line.clear();
        let n = reader.read_line(&mut line)?;
        let trimmed = line.trim_end_matches(['\r', '\n']);
        if trimmed.is_empty() {
            if !fields.is_empty() {
                on_record(&fields);
                fields.clear();
            }
            if n == 0 {
                break;
            }
            continue;
        }
        if trimmed.starts_with(' ') || trimmed.starts_with('\t') {
            continue;
        }
        if let Some((k, v)) = trimmed.split_once(':') {
            fields.insert(k.to_string(), v.trim().to_string());
        }
    }
    Ok(())
}

pub fn clause_names(clause: &str) -> Vec<String> {
    clause
        .split('|')
        .filter_map(|part| {
            let token = part.split_whitespace().next()?.split(':').next()?.trim();
            if token.is_empty() {
                None
            } else {
                Some(token.to_string())
            }
        })
        .collect()
}
