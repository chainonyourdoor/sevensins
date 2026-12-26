use crate::config::{atomic_write, AgentKind, DaemonPaths, DAEMON_VERSION};
use flate2::read::GzDecoder;
use futures_util::StreamExt;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::Write;
use std::os::unix::fs::{symlink, PermissionsExt};
use std::path::Path;
use std::time::Duration;
use tar::Archive;
use tokio::io::{AsyncBufReadExt, BufReader};
use tokio::process::Command;
use tokio::sync::broadcast;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ComponentStatus {
    pub id: String,
    pub name: String,
    pub kind: String,
    pub description: String,
    pub installed: bool,
    pub installed_version: Option<String>,
    pub latest_version: Option<String>,
    pub update_available: bool,
    pub source: String,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct RuntimeSnapshot {
    pub daemon_version: String,
    pub os_pretty: String,
    pub kernel: String,
    pub arch: String,
    pub storage_mounted: bool,
    pub checked_at: Option<i64>,
    pub busy: bool,
    pub active_task: Option<String>,
    pub progress: f32,
    pub status_message: String,
    pub components: Vec<ComponentStatus>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct UpstreamCache {
    checked_at: Option<i64>,
    latest: BTreeMap<String, String>,
}

struct ComponentSpec {
    id: &'static str,
    name: &'static str,
    kind: &'static str,
    description: &'static str,
    source: &'static str,
}

const COMPONENTS: &[ComponentSpec] = &[
    ComponentSpec {
        id: "hermes",
        name: "Hermes Agent",
        kind: "agent",
        description: "Autonomous orchestrator with memory, skills, cron, custom providers & ACP",
        source: "pypi:hermes-agent",
    },
    ComponentSpec {
        id: "opencode",
        name: "OpenCode",
        kind: "agent",
        description: "Dedicated coding agent with ACP & custom OpenAI/Anthropic providers",
        source: "github:anomalyco/opencode",
    },
    ComponentSpec {
        id: "agy",
        name: "Antigravity CLI",
        kind: "agent",
        description: "Google Antigravity coding agent (ACP + OAuth accounts)",
        source: "github:wallentx/antigravity-cli-termux",
    },
    ComponentSpec {
        id: "uv",
        name: "uv (Python)",
        kind: "tool",
        description: "Fast Python package & venv manager for Hermes and Python tooling",
        source: "github:astral-sh/uv",
    },
    ComponentSpec {
        id: "gh",
        name: "GitHub CLI (gh)",
        kind: "tool",
        description: "Official GitHub CLI for PRs, repos, issues, and CI",
        source: "github:cli/cli",
    },
    ComponentSpec {
        id: "git",
        name: "Git",
        kind: "tool",
        description: "Distributed version control system",
        source: "apt:git",
    },
    ComponentSpec {
        id: "nodejs",
        name: "Node.js & npm",
        kind: "tool",
        description: "JavaScript runtime & package manager for MCP servers & web tooling",
        source: "apt:nodejs",
    },
    ComponentSpec {
        id: "ripgrep",
        name: "ripgrep (rg)",
        kind: "tool",
        description: "Fast recursive code search used by coding agents",
        source: "apt:ripgrep",
    },
    ComponentSpec {
        id: "fd-find",
        name: "fd",
        kind: "tool",
        description: "Fast file finder for repository navigation",
        source: "apt:fd-find",
    },
    ComponentSpec {
        id: "jq",
        name: "jq",
        kind: "tool",
        description: "Command-line JSON processor",
        source: "apt:jq",
    },
    ComponentSpec {
        id: "tmux",
        name: "tmux",
        kind: "tool",
        description: "Terminal multiplexer for interactive subagent sessions",
        source: "apt:tmux",
    },
    ComponentSpec {
        id: "build-essential",
        name: "Build Tools",
        kind: "tool",
        description: "gcc, g++, make, and libc headers for compiling native tools",
        source: "apt:build-essential",
    },
];

fn load_cache(paths: &DaemonPaths) -> UpstreamCache {
    fs::read_to_string(&paths.runtime_cache_file)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_cache(paths: &DaemonPaths, cache: &UpstreamCache) {
    if let Ok(raw) = serde_json::to_string_pretty(cache) {
        let _ = atomic_write(&paths.runtime_cache_file, raw.as_bytes(), 0o644);
    }
}

pub fn normalize_version(raw: &str) -> String {
    let s = raw.trim().trim_start_matches('v').trim_start_matches('V');
    let without_epoch = s.split_once(':').map(|(_, r)| r).unwrap_or(s);
    without_epoch.trim().to_string()
}

pub fn is_update_available(installed: Option<&str>, latest: Option<&str>) -> bool {
    let (Some(inst), Some(lat)) = (installed, latest) else {
        return false;
    };
    let a = normalize_version(inst);
    let b = normalize_version(lat);
    if a.is_empty() || b.is_empty() || a == b {
        return false;
    }
    if let (Some(va), Some(vb)) = (parse_semver_tuple(&a), parse_semver_tuple(&b)) {
        return vb > va;
    }
    a != b
}

fn parse_semver_tuple(s: &str) -> Option<(u64, u64, u64)> {
    let core = s.split(['-', '+', '~', ' ']).next()?;
    let parts: Vec<&str> = core.split('.').collect();
    if parts.len() < 2 {
        return None;
    }
    let major = parts.first()?.parse::<u64>().ok()?;
    let minor = parts.get(1)?.parse::<u64>().ok()?;
    let patch = parts
        .get(2)
        .and_then(|p| p.parse::<u64>().ok())
        .unwrap_or(0);
    Some((major, minor, patch))
}

fn read_os_pretty() -> String {
    fs::read_to_string("/etc/os-release")
        .ok()
        .and_then(|text| {
            text.lines()
                .find_map(|l| l.strip_prefix("PRETTY_NAME="))
                .map(|v| v.trim_matches('"').to_string())
        })
        .unwrap_or_else(|| "Linux".to_string())
}

async fn cmd_output_trimmed(program: &str, args: &[&str]) -> Option<String> {
    let out = tokio::time::timeout(
        Duration::from_secs(5),
        Command::new(program).args(args).output(),
    )
    .await
    .ok()?
    .ok()?;
    if !out.status.success() {
        return None;
    }
    let text = String::from_utf8_lossy(&out.stdout).trim().to_string();
    if text.is_empty() {
        let err = String::from_utf8_lossy(&out.stderr).trim().to_string();
        if err.is_empty() { None } else { Some(err) }
    } else {
        Some(text)
    }
}

fn extract_first_semver(text: &str) -> Option<String> {
    for token in text.split(|c: char| c.is_whitespace() || c == ',' || c == '(' || c == ')') {
        let clean = token.trim_start_matches('v').trim_start_matches('V');
        if parse_semver_tuple(clean).is_some() {
            return Some(clean.to_string());
        }
    }
    None
}

async fn detect_installed_version(paths: &DaemonPaths, id: &str) -> Option<String> {
    match id {
        "hermes" => {
            let py = paths.hermes_venv_dir.join("bin/python");
            if py.is_file() {
                if let Some(v) = cmd_output_trimmed(
                    &py.to_string_lossy(),
                    &[
                        "-c",
                        "import importlib.metadata as m; print(m.version('hermes-agent'))",
                    ],
                )
                .await
                {
                    return Some(v);
                }
            }
            let bin = paths.agent_binary(AgentKind::Hermes)?;
            let out = cmd_output_trimmed(&bin.to_string_lossy(), &["--version"]).await?;
            extract_first_semver(&out).or(Some(out))
        }
        "opencode" => {
            let bin = paths.agent_binary(AgentKind::Opencode)?;
            let out = cmd_output_trimmed(&bin.to_string_lossy(), &["--version"]).await?;
            extract_first_semver(&out).or(Some(out))
        }
        "agy" => {
            let marker = paths.data_dir.join("agy.version");
            let bin = paths.agent_binary(AgentKind::Agy)?;
            if let Ok(v) = fs::read_to_string(&marker) {
                let t = v.trim().to_string();
                if !t.is_empty() {
                    return Some(t);
                }
            }
            let out = cmd_output_trimmed(&bin.to_string_lossy(), &["--version"]).await;
            out.and_then(|s| extract_first_semver(&s).or(Some(s)))
                .or_else(|| Some("installed".to_string()))
        }
        "uv" => {
            let local_uv = paths.bin_dir.join("uv");
            let prog = if local_uv.is_file() {
                local_uv.to_string_lossy().to_string()
            } else {
                "uv".to_string()
            };
            let out = cmd_output_trimmed(&prog, &["--version"]).await?;
            extract_first_semver(&out).or(Some(out))
        }
        "gh" => {
            let local_gh = paths.bin_dir.join("gh");
            let prog = if local_gh.is_file() {
                local_gh.to_string_lossy().to_string()
            } else {
                "gh".to_string()
            };
            let out = cmd_output_trimmed(&prog, &["--version"]).await?;
            extract_first_semver(&out).or(Some(out))
        }
        apt_pkg => {
            let out = cmd_output_trimmed("dpkg-query", &["-W", "-f=${Status}\t${Version}", apt_pkg])
                .await?;
            let (status, ver) = out.split_once('\t')?;
            if status.contains("install ok installed") && !ver.trim().is_empty() {
                Some(ver.trim().to_string())
            } else {
                None
            }
        }
    }
}

pub async fn build_runtime_snapshot(
    paths: &DaemonPaths,
    busy: bool,
    active_task: Option<String>,
    progress: f32,
    status_message: String,
) -> RuntimeSnapshot {
    let cache = load_cache(paths);
    let kernel = cmd_output_trimmed("uname", &["-r"])
        .await
        .unwrap_or_else(|| "unknown".to_string());
    let arch = cmd_output_trimmed("uname", &["-m"])
        .await
        .unwrap_or_else(|| "aarch64".to_string());

    let mut components = Vec::with_capacity(COMPONENTS.len());
    for spec in COMPONENTS {
        let installed_ver = detect_installed_version(paths, spec.id).await;
        let latest_ver = cache.latest.get(spec.id).cloned();
        let update_available = is_update_available(installed_ver.as_deref(), latest_ver.as_deref());
        components.push(ComponentStatus {
            id: spec.id.to_string(),
            name: spec.name.to_string(),
            kind: spec.kind.to_string(),
            description: spec.description.to_string(),
            installed: installed_ver.is_some(),
            installed_version: installed_ver,
            latest_version: latest_ver,
            update_available,
            source: spec.source.to_string(),
        });
    }

    let storage_mounted = detect_android_storage_mounted();
    RuntimeSnapshot {
        daemon_version: DAEMON_VERSION.to_string(),
        os_pretty: read_os_pretty(),
        kernel,
        arch,
        storage_mounted,
        checked_at: cache.checked_at,
        busy,
        active_task,
        progress,
        status_message,
        components,
    }
}

fn detect_android_storage_mounted() -> bool {
    if let Ok(mounts) = fs::read_to_string("/proc/mounts") {
        for line in mounts.lines() {
            let mut parts = line.split_whitespace();
            let _dev = parts.next();
            if let Some(target) = parts.next() {
                if matches!(target, "/mnt/android" | "/storage/emulated/0" | "/sdcard") {
                    return true;
                }
            }
        }
    }
    false
}

async fn fetch_github_latest_tag(http: &Client, repo: &str) -> Option<String> {
    let api_url = format!("https://api.github.com/repos/{repo}/releases/latest");
    if let Ok(resp) = http
        .get(&api_url)
        .header("User-Agent", "sevensinsd")
        .header("Accept", "application/vnd.github+json")
        .timeout(Duration::from_secs(12))
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(val) = resp.json::<Value>().await {
                if let Some(tag) = val.get("tag_name").and_then(|v| v.as_str()) {
                    if !tag.is_empty() {
                        return Some(tag.to_string());
                    }
                }
            }
        }
    }

    let no_redir = Client::builder()
        .redirect(reqwest::redirect::Policy::none())
        .timeout(Duration::from_secs(10))
        .build()
        .ok()?;
    let web_url = format!("https://github.com/{repo}/releases/latest");
    let resp = no_redir
        .get(&web_url)
        .header("User-Agent", "sevensinsd")
        .send()
        .await
        .ok()?;
    let loc = resp.headers().get("location")?.to_str().ok()?;
    let (_, after) = loc.rsplit_once("/tag/")?;
    let tag = after.split(['?', '#']).next()?.trim();
    if tag.is_empty() {
        None
    } else {
        Some(tag.to_string())
    }
}

async fn fetch_github_asset_url(
    http: &Client,
    repo: &str,
    matcher: impl Fn(&str) -> bool,
) -> Result<(String, String), String> {
    let api_url = format!("https://api.github.com/repos/{repo}/releases/latest");
    if let Ok(resp) = http
        .get(&api_url)
        .header("User-Agent", "sevensinsd")
        .header("Accept", "application/vnd.github+json")
        .timeout(Duration::from_secs(15))
        .send()
        .await
    {
        if resp.status().is_success() {
            if let Ok(val) = resp.json::<Value>().await {
                let tag = val
                    .get("tag_name")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                if let Some(assets) = val.get("assets").and_then(|v| v.as_array()) {
                    for asset in assets {
                        let name = asset.get("name").and_then(|v| v.as_str()).unwrap_or("");
                        let url = asset
                            .get("browser_download_url")
                            .and_then(|v| v.as_str())
                            .unwrap_or("");
                        if url.starts_with("https://") && matcher(name) {
                            return Ok((tag, url.to_string()));
                        }
                    }
                }
            }
        }
    }

    let tag = fetch_github_latest_tag(http, repo)
        .await
        .ok_or_else(|| format!("Failed to resolve latest release for {repo}"))?;
    let expanded_url = format!("https://github.com/{repo}/releases/expanded_assets/{tag}");
    let html = http
        .get(&expanded_url)
        .header("User-Agent", "sevensinsd")
        .timeout(Duration::from_secs(15))
        .send()
        .await
        .map_err(|e| format!("Failed to fetch release assets for {repo}: {e}"))?
        .text()
        .await
        .map_err(|e| format!("Failed to read release HTML: {e}"))?;

    for part in html.split("href=\"") {
        let Some(href) = part.split('"').next() else {
            continue;
        };
        if !href.contains("/releases/download/") {
            continue;
        }
        let name = href.rsplit('/').next().unwrap_or("");
        if matcher(name) {
            let full = if href.starts_with("https://") {
                href.to_string()
            } else {
                format!("https://github.com{href}")
            };
            return Ok((tag, full));
        }
    }

    Err(format!("No matching ARM64 asset found in {repo} ({tag})"))
}

async fn fetch_pypi_latest(http: &Client, package: &str) -> Option<String> {
    let url = format!("https://pypi.org/pypi/{package}/json");
    let resp = http
        .get(&url)
        .header("User-Agent", "sevensinsd")
        .timeout(Duration::from_secs(12))
        .send()
        .await
        .ok()?;
    if !resp.status().is_success() {
        return None;
    }
    let val = resp.json::<Value>().await.ok()?;
    val.get("info")?
        .get("version")?
        .as_str()
        .map(|s| s.to_string())
}

async fn fetch_apt_candidates(pkgs: &[&str]) -> BTreeMap<String, String> {
    let _ = tokio::time::timeout(
        Duration::from_secs(45),
        Command::new("apt-get")
            .args(["update", "-qq"])
            .env("DEBIAN_FRONTEND", "noninteractive")
            .output(),
    )
    .await;

    let mut out = BTreeMap::new();
    let mut cmd = Command::new("apt-cache");
    cmd.arg("policy");
    for p in pkgs {
        cmd.arg(p);
    }
    let Ok(Ok(res)) = tokio::time::timeout(Duration::from_secs(15), cmd.output()).await else {
        return out;
    };
    let text = String::from_utf8_lossy(&res.stdout);
    let mut current_pkg: Option<String> = None;
    for line in text.lines() {
        if !line.starts_with(' ') && line.ends_with(':') {
            current_pkg = Some(line.trim_end_matches(':').to_string());
        } else if let Some(cand) = line.trim().strip_prefix("Candidate:") {
            let v = cand.trim();
            if !v.is_empty() && v != "(none)" {
                if let Some(pkg) = current_pkg.as_ref() {
                    out.insert(pkg.clone(), v.to_string());
                }
            }
        }
    }
    out
}

pub async fn check_all_upstream_versions(paths: &DaemonPaths, http: &Client) -> UpstreamCache {
    let apt_pkgs: Vec<&str> = COMPONENTS
        .iter()
        .filter_map(|c| c.source.strip_prefix("apt:"))
        .collect();

    let (hermes_pypi, hermes_gh, opencode_gh, agy_gh, uv_gh, gh_cli, apt_map) = tokio::join!(
        fetch_pypi_latest(http, "hermes-agent"),
        fetch_github_latest_tag(http, "NousResearch/hermes-agent"),
        fetch_github_latest_tag(http, "anomalyco/opencode"),
        fetch_github_latest_tag(http, "wallentx/antigravity-cli-termux"),
        fetch_github_latest_tag(http, "astral-sh/uv"),
        fetch_github_latest_tag(http, "cli/cli"),
        fetch_apt_candidates(&apt_pkgs),
    );

    let mut latest = BTreeMap::new();
    if let Some(v) = hermes_pypi.or(hermes_gh) {
        latest.insert("hermes".to_string(), v);
    }
    if let Some(v) = opencode_gh {
        latest.insert("opencode".to_string(), v);
    }
    if let Some(v) = agy_gh {
        latest.insert("agy".to_string(), v);
    }
    if let Some(v) = uv_gh {
        latest.insert("uv".to_string(), v);
    }
    if let Some(v) = gh_cli {
        latest.insert("gh".to_string(), v);
    }
    for (pkg, ver) in apt_map {
        latest.insert(pkg, ver);
    }

    let cache = UpstreamCache {
        checked_at: Some(chrono::Utc::now().timestamp_millis()),
        latest,
    };
    save_cache(paths, &cache);
    cache
}

fn emit_progress(tx: &broadcast::Sender<Value>, target: &str, progress: f32, msg: impl Into<String>) {
    let _ = tx.send(json!({
        "type": "runtime_progress",
        "busy": true,
        "target": target,
        "progress": progress,
        "message": msg.into()
    }));
}

async fn download_to_file(
    http: &Client,
    url: &str,
    dest: &Path,
    tx: &broadcast::Sender<Value>,
    target: &str,
    start_p: f32,
    span_p: f32,
    label: &str,
) -> Result<(), String> {
    if !url.starts_with("https://") {
        return Err(format!("Refusing non-HTTPS download URL: {url}"));
    }
    let resp = http
        .get(url)
        .header("User-Agent", "sevensinsd")
        .timeout(Duration::from_secs(300))
        .send()
        .await
        .map_err(|e| format!("Download failed: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("Download HTTP {}", resp.status()));
    }
    let total = resp.content_length();
    if let Some(parent) = dest.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let mut file = File::create(dest).map_err(|e| e.to_string())?;
    let mut downloaded: u64 = 0;
    let mut stream = resp.bytes_stream();
    let mut last_pct: i32 = -1;

    while let Some(chunk) = stream.next().await {
        let bytes = chunk.map_err(|e| format!("Stream read failed: {e}"))?;
        file.write_all(&bytes).map_err(|e| e.to_string())?;
        downloaded += bytes.len() as u64;
        if let Some(t) = total.filter(|&t| t > 0) {
            let pct = ((downloaded as f64 / t as f64) * 100.0) as i32;
            if pct >= last_pct + 5 || pct == 100 {
                last_pct = pct;
                let p = start_p + span_p * (downloaded as f32 / t as f32).clamp(0.0, 1.0);
                emit_progress(tx, target, p, format!("{label} ({pct}%)"));
            }
        }
    }
    file.sync_all().map_err(|e| e.to_string())?;
    Ok(())
}

fn extract_binary_from_tgz(archive_path: &Path, match_name: &str, dest: &Path) -> Result<bool, String> {
    let file = File::open(archive_path).map_err(|e| e.to_string())?;
    let gz = GzDecoder::new(file);
    let mut archive = Archive::new(gz);
    let entries = archive.entries().map_err(|e| e.to_string())?;

    for entry in entries {
        let mut entry = entry.map_err(|e| e.to_string())?;
        if !entry.header().entry_type().is_file() {
            continue;
        }
        let path = entry.path().map_err(|e| e.to_string())?;
        let fname = path.file_name().and_then(|n| n.to_str()).unwrap_or("");
        if fname == match_name {
            if let Some(parent) = dest.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let tmp = dest.with_file_name(format!(".{match_name}.tmp.{}", uuid::Uuid::new_v4()));
            let mut out = File::create(&tmp).map_err(|e| e.to_string())?;
            std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
            out.sync_all().map_err(|e| e.to_string())?;
            drop(out);
            fs::set_permissions(&tmp, fs::Permissions::from_mode(0o755))
                .map_err(|e| e.to_string())?;
            fs::rename(&tmp, dest).map_err(|e| e.to_string())?;
            return Ok(true);
        }
    }
    Ok(false)
}

async fn run_logged_command(
    program: &str,
    args: &[&str],
    envs: &[(&str, &str)],
    tx: &broadcast::Sender<Value>,
    target: &str,
    progress: f32,
) -> Result<(), String> {
    let mut cmd = Command::new(program);
    cmd.args(args)
        .stdout(std::process::Stdio::piped())
        .stderr(std::process::Stdio::piped());
    for (k, v) in envs {
        cmd.env(k, v);
    }
    let mut child = cmd
        .spawn()
        .map_err(|e| format!("Failed to spawn {program}: {e}"))?;

    let stdout = child.stdout.take();
    let stderr = child.stderr.take();
    let tx_out = tx.clone();
    let target_out = target.to_string();
    let out_task = tokio::spawn(async move {
        if let Some(s) = stdout {
            let mut lines = BufReader::new(s).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                let t = line.trim();
                if !t.is_empty() {
                    emit_progress(&tx_out, &target_out, progress, t.chars().take(120).collect::<String>());
                }
            }
        }
    });

    let err_task = tokio::spawn(async move {
        let mut tail = Vec::new();
        if let Some(s) = stderr {
            let mut lines = BufReader::new(s).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                let t = line.trim().to_string();
                if !t.is_empty() {
                    if tail.len() >= 10 {
                        tail.remove(0);
                    }
                    tail.push(t);
                }
            }
        }
        tail.join("\n")
    });

    let status = child
        .wait()
        .await
        .map_err(|e| format!("Wait failed for {program}: {e}"))?;
    let _ = out_task.await;
    let err_tail = err_task.await.unwrap_or_default();
    if !status.success() {
        return Err(format!(
            "{program} exited with {}: {}",
            status.code().unwrap_or(-1),
            err_tail
        ));
    }
    Ok(())
}

fn force_symlink(target: &Path, link_path: &Path) -> Result<(), String> {
    if let Some(parent) = link_path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    if link_path.exists() || fs::symlink_metadata(link_path).is_ok() {
        let _ = fs::remove_file(link_path);
    }
    symlink(target, link_path).map_err(|e| format!("symlink failed: {e}"))
}

pub async fn install_or_update_component(
    paths: &DaemonPaths,
    http: &Client,
    id: &str,
    tx: &broadcast::Sender<Value>,
) -> Result<String, String> {
    fs::create_dir_all(&paths.bin_dir).map_err(|e| e.to_string())?;
    let tmp_dir = paths.data_dir.join("tmp");
    fs::create_dir_all(&tmp_dir).map_err(|e| e.to_string())?;

    let result = match id {
        "uv" => install_uv(paths, http, &tmp_dir, tx).await,
        "hermes" => install_hermes(paths, http, &tmp_dir, tx).await,
        "opencode" => install_opencode(paths, http, &tmp_dir, tx).await,
        "agy" => install_agy(paths, http, &tmp_dir, tx).await,
        "gh" => install_gh(paths, http, &tmp_dir, tx).await,
        apt_pkg if COMPONENTS.iter().any(|c| c.id == apt_pkg && c.source.starts_with("apt:")) => {
            install_apt_packages(&[apt_pkg], tx, apt_pkg).await?;
            if apt_pkg == "fd-find" && Path::new("/usr/bin/fdfind").is_file() {
                let _ = force_symlink(Path::new("/usr/bin/fdfind"), &paths.bin_dir.join("fd"));
            }
            if apt_pkg == "nodejs" {
                let _ = install_apt_packages(&["npm"], tx, apt_pkg).await;
            }
            Ok(detect_installed_version(paths, apt_pkg)
                .await
                .unwrap_or_else(|| "installed".to_string()))
        }
        other => Err(format!("Unknown component: {other}")),
    };

    if result.is_ok() && matches!(id, "hermes" | "opencode" | "agy") {
        let _ = sync_hermes_coding_skills(paths);
    }
    result
}

async fn install_uv(
    paths: &DaemonPaths,
    http: &Client,
    tmp_dir: &Path,
    tx: &broadcast::Sender<Value>,
) -> Result<String, String> {
    emit_progress(tx, "uv", 0.1, "Resolving latest uv release...");
    let (tag, url) = fetch_github_asset_url(http, "astral-sh/uv", |name| {
        name.contains("aarch64-unknown-linux-gnu") && name.ends_with(".tar.gz")
            || name.contains("aarch64-unknown-linux-musl") && name.ends_with(".tar.gz")
    })
    .await?;
    let archive = tmp_dir.join("uv.tar.gz");
    download_to_file(http, &url, &archive, tx, "uv", 0.15, 0.65, "Downloading uv").await?;
    emit_progress(tx, "uv", 0.85, "Extracting uv...");
    let ok = extract_binary_from_tgz(&archive, "uv", &paths.bin_dir.join("uv"))?;
    let _ = extract_binary_from_tgz(&archive, "uvx", &paths.bin_dir.join("uvx"));
    let _ = fs::remove_file(&archive);
    if !ok {
        return Err("uv binary not found in release archive".to_string());
    }
    Ok(tag)
}

async fn install_hermes(
    paths: &DaemonPaths,
    http: &Client,
    tmp_dir: &Path,
    tx: &broadcast::Sender<Value>,
) -> Result<String, String> {
    if detect_installed_version(paths, "uv").await.is_none() {
        emit_progress(tx, "hermes", 0.05, "Installing uv first...");
        let _ = install_uv(paths, http, tmp_dir, tx).await;
    }

    let uv_bin = paths.bin_dir.join("uv");
    let venv_str = paths.hermes_venv_dir.to_string_lossy().to_string();

    if uv_bin.is_file() {
        let uv_str = uv_bin.to_string_lossy().to_string();
        if !paths.hermes_venv_dir.join("bin/python").is_file() {
            emit_progress(tx, "hermes", 0.2, "Creating Hermes Python 3.12 venv...");
            run_logged_command(&uv_str, &["venv", "--python", "3.12", &venv_str], &[], tx, "hermes", 0.3).await?;
        }
        emit_progress(tx, "hermes", 0.45, "Installing/updating hermes-agent[acp]...");
        let py_str = paths.hermes_venv_dir.join("bin/python").to_string_lossy().to_string();
        run_logged_command(
            &uv_str,
            &["pip", "install", "--python", &py_str, "--upgrade", "hermes-agent[acp]"],
            &[],
            tx,
            "hermes",
            0.7,
        )
        .await?;
    } else {
        emit_progress(tx, "hermes", 0.15, "Ensuring python3-venv...");
        install_apt_packages(&["python3-venv", "python3-pip"], tx, "hermes").await?;
        if !paths.hermes_venv_dir.join("bin/python").is_file() {
            run_logged_command("python3", &["-m", "venv", &venv_str], &[], tx, "hermes", 0.3).await?;
        }
        let pip_str = paths.hermes_venv_dir.join("bin/pip").to_string_lossy().to_string();
        run_logged_command(
            &pip_str,
            &["install", "--upgrade", "pip", "hermes-agent[acp]"],
            &[],
            tx,
            "hermes",
            0.7,
        )
        .await?;
    }

    emit_progress(tx, "hermes", 0.92, "Linking hermes binaries...");
    let hermes_bin = paths.hermes_venv_dir.join("bin/hermes");
    if hermes_bin.is_file() {
        force_symlink(&hermes_bin, &paths.bin_dir.join("hermes"))?;
    }
    let hermes_acp = paths.hermes_venv_dir.join("bin/hermes-acp");
    if hermes_acp.is_file() {
        force_symlink(&hermes_acp, &paths.bin_dir.join("hermes-acp"))?;
    }
    Ok(detect_installed_version(paths, "hermes")
        .await
        .unwrap_or_else(|| "installed".to_string()))
}

async fn install_opencode(
    paths: &DaemonPaths,
    http: &Client,
    tmp_dir: &Path,
    tx: &broadcast::Sender<Value>,
) -> Result<String, String> {
    emit_progress(tx, "opencode", 0.1, "Resolving latest OpenCode ARM64 release...");
    let (tag, url) = fetch_github_asset_url(http, "anomalyco/opencode", |name| {
        let lower = name.to_ascii_lowercase();
        lower.contains("linux")
            && (lower.contains("arm64") || lower.contains("aarch64"))
            && !lower.contains("musl")
            && lower.ends_with(".tar.gz")
    })
    .await?;
    let archive = tmp_dir.join("opencode.tar.gz");
    download_to_file(http, &url, &archive, tx, "opencode", 0.15, 0.65, "Downloading OpenCode").await?;
    emit_progress(tx, "opencode", 0.85, "Extracting OpenCode...");
    let ok = extract_binary_from_tgz(&archive, "opencode", &paths.bin_dir.join("opencode"))?;
    let _ = fs::remove_file(&archive);
    if !ok {
        return Err("opencode binary not found in archive".to_string());
    }
    Ok(tag)
}

async fn install_agy(
    paths: &DaemonPaths,
    http: &Client,
    tmp_dir: &Path,
    tx: &broadcast::Sender<Value>,
) -> Result<String, String> {
    emit_progress(tx, "agy", 0.1, "Resolving latest Antigravity CLI release...");
    let (tag, url) = fetch_github_asset_url(http, "wallentx/antigravity-cli-termux", |name| {
        name.ends_with(".tar.gz")
    })
    .await?;
    let archive = tmp_dir.join("agy.tar.gz");
    download_to_file(http, &url, &archive, tx, "agy", 0.15, 0.65, "Downloading Antigravity").await?;
    emit_progress(tx, "agy", 0.85, "Extracting Antigravity...");
    let ok = extract_binary_from_tgz(&archive, "agy.va39", &paths.bin_dir.join("agy"))?
        || extract_binary_from_tgz(&archive, "agy", &paths.bin_dir.join("agy"))?;
    let _ = fs::remove_file(&archive);
    if !ok {
        return Err("agy binary not found in archive".to_string());
    }
    if !tag.is_empty() {
        let _ = atomic_write(&paths.data_dir.join("agy.version"), tag.as_bytes(), 0o644);
    }
    Ok(if tag.is_empty() { "installed".to_string() } else { tag })
}

async fn install_gh(
    paths: &DaemonPaths,
    http: &Client,
    tmp_dir: &Path,
    tx: &broadcast::Sender<Value>,
) -> Result<String, String> {
    emit_progress(tx, "gh", 0.1, "Resolving latest GitHub CLI release...");
    let (tag, url) = fetch_github_asset_url(http, "cli/cli", |name| {
        name.contains("linux_arm64") && name.ends_with(".tar.gz")
    })
    .await?;
    let archive = tmp_dir.join("gh.tar.gz");
    download_to_file(http, &url, &archive, tx, "gh", 0.15, 0.65, "Downloading gh").await?;
    emit_progress(tx, "gh", 0.85, "Extracting gh...");
    let ok = extract_binary_from_tgz(&archive, "gh", &paths.bin_dir.join("gh"))?;
    let _ = fs::remove_file(&archive);
    if !ok {
        return Err("gh binary not found in archive".to_string());
    }
    Ok(tag)
}

pub async fn install_apt_packages(
    pkgs: &[&str],
    tx: &broadcast::Sender<Value>,
    target: &str,
) -> Result<(), String> {
    if pkgs.is_empty() {
        return Ok(());
    }
    for p in pkgs {
        if !is_valid_apt_name(p) {
            return Err(format!("Invalid apt package name: {p}"));
        }
    }
    emit_progress(tx, target, 0.2, "Updating apt package index...");
    run_logged_command(
        "apt-get",
        &["update", "-qq"],
        &[("DEBIAN_FRONTEND", "noninteractive")],
        tx,
        target,
        0.35,
    )
    .await?;

    let mut args = vec!["install", "-y", "--no-install-recommends"];
    args.extend_from_slice(pkgs);
    emit_progress(tx, target, 0.5, format!("Installing {}...", pkgs.join(", ")));
    run_logged_command(
        "apt-get",
        &args,
        &[("DEBIAN_FRONTEND", "noninteractive")],
        tx,
        target,
        0.8,
    )
    .await
}

pub fn is_valid_apt_name(name: &str) -> bool {
    !name.is_empty()
        && name.len() <= 80
        && name
            .bytes()
            .all(|b| b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'+' | b'-' | b'.'))
        && name
            .as_bytes()
            .first()
            .map(|b| b.is_ascii_alphanumeric())
            .unwrap_or(false)
}

pub fn sync_hermes_coding_skills(paths: &DaemonPaths) -> std::io::Result<()> {
    let has_opencode = paths.agent_binary(AgentKind::Opencode).is_some();
    let has_agy = paths.agent_binary(AgentKind::Agy).is_some();
    if !has_opencode && !has_agy {
        return Ok(());
    }

    let skill_dir = paths.hermes_dir().join("skills/sevensins-coding-delegation");
    fs::create_dir_all(&skill_dir)?;

    let mut content = String::from(
        "---\nname: sevensins-coding-delegation\ndescription: Delegate multi-file software engineering, refactoring, debugging, and code review tasks to specialized local coding agents installed in this Linux container.\n---\n\n# Sevensins Coding Delegation\n\nWhen the user requests substantial code implementation, multi-file edits, deep repository refactoring, or test-driven debugging, delegate execution to an installed specialist coding agent in the current workspace while you retain overall planning and verification.\n\n## Available Specialist Agents\n",
    );

    if has_opencode {
        content.push_str(
            "\n### OpenCode (`/usr/local/bin/opencode`)\n- Configured with the user's custom OpenAI/Anthropic-compatible providers in `~/.config/opencode/opencode.json`.\n- Non-interactive run: `opencode run \"<clear task description and constraints>\"`\n- Always run inside the target repository working directory and inspect `git diff` afterward.\n",
        );
    }
    if has_agy {
        content.push_str(
            "\n### Antigravity CLI (`/usr/local/bin/agy`)\n- Authenticated with the user's Google Antigravity account in `~/.gemini/antigravity-cli/`.\n- Run inside the target repository directory when the user asks to use Antigravity / `agy`.\n",
        );
    }

    atomic_write(&skill_dir.join("SKILL.md"), content.as_bytes(), 0o644)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn semver_comparison_handles_prefixes() {
        assert!(is_update_available(Some("v0.1.0"), Some("0.2.0")));
        assert!(is_update_available(Some("1.2.3"), Some("v1.2.4")));
        assert!(!is_update_available(Some("v1.2.4"), Some("1.2.4")));
        assert!(!is_update_available(Some("1.3.0"), Some("1.2.9")));
        assert!(!is_update_available(None, Some("1.0.0")));
    }

    #[test]
    fn apt_name_validation_rejects_injection() {
        assert!(is_valid_apt_name("ripgrep"));
        assert!(is_valid_apt_name("g++"));
        assert!(is_valid_apt_name("fd-find"));
        assert!(!is_valid_apt_name("-rf"));
        assert!(!is_valid_apt_name("git;rm"));
        assert!(!is_valid_apt_name(""));
    }

    #[test]
    fn coding_delegation_skill_writes_available_agents() {
        let dir = std::env::temp_dir().join(format!("sevensins-skill-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        fs::create_dir_all(&paths.bin_dir).unwrap();
        fs::write(paths.bin_dir.join("opencode"), b"#!/bin/sh\n").unwrap();
        sync_hermes_coding_skills(&paths).unwrap();
        let text = fs::read_to_string(
            paths
                .hermes_dir()
                .join("skills/sevensins-coding-delegation/SKILL.md"),
        )
        .unwrap();
        assert!(text.contains("OpenCode"));
        assert!(!text.contains("Antigravity CLI"));
        let _ = fs::remove_dir_all(&dir);
    }
}
