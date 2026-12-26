use crate::config::{atomic_write, save_daemon_prefs, DaemonPaths, DaemonPrefs};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap};
use std::fs;
use std::io::{Cursor, Read, Write};
use std::path::Path;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

pub const AGY_PROFILE_IDS: [&str; 3] = ["1", "2", "3"];
const AGY_TOKEN_FILE: &str = "antigravity-oauth-token-unified";
const VAULT_ENTRY_LIMIT: usize = 4 * 1024 * 1024;
pub const AGY_AUTH_FILES: [&str; 8] = [
    "antigravity-oauth-token-unified",
    "antigravity-oauth-token-unified-session",
    "installation_id",
    "jetski_state.pbtxt",
    "cache/default_project_id.txt",
    "cache/onboarding.json",
    "google_accounts.json",
    "oauth_creds.json",
];

#[derive(Debug, Default, Serialize, Deserialize)]
struct VaultManifest {
    #[serde(default)]
    version: i32,
    #[serde(rename = "activeProfile", default)]
    active_profile: String,
    #[serde(rename = "profileEmails", default)]
    profile_emails: HashMap<String, String>,
    #[serde(rename = "exportedAt", default)]
    exported_at: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum ApiMode {
    OpenaiCompatible,
    AnthropicCompatible,
}

impl ApiMode {
    pub fn hermes_api_mode(&self) -> &'static str {
        match self {
            ApiMode::OpenaiCompatible => "chat_completions",
            ApiMode::AnthropicCompatible => "anthropic_messages",
        }
    }

    pub fn opencode_npm(&self) -> &'static str {
        match self {
            ApiMode::OpenaiCompatible => "@ai-sdk/openai-compatible",
            ApiMode::AnthropicCompatible => "@ai-sdk/anthropic",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomProvider {
    pub id: String,
    pub name: String,
    pub api_mode: ApiMode,
    pub base_url: String,
    #[serde(default)]
    pub api_key: String,
    #[serde(default)]
    pub models: Vec<String>,
    #[serde(default)]
    pub default_model: String,
    #[serde(default = "default_true")]
    pub enabled: bool,
}

fn default_true() -> bool {
    true
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CustomProviderView {
    pub id: String,
    pub name: String,
    pub api_mode: ApiMode,
    pub base_url: String,
    pub has_api_key: bool,
    pub api_key_preview: String,
    pub models: Vec<String>,
    pub default_model: String,
    pub enabled: bool,
    pub active: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
pub struct ProvidersStore {
    pub active_provider_id: Option<String>,
    pub providers: Vec<CustomProvider>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ProviderTestResult {
    pub ok: bool,
    pub status_code: u16,
    pub latency_ms: u64,
    pub discovered_models: Vec<String>,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AgyProfileView {
    pub id: String,
    pub email: Option<String>,
    pub signed_in: bool,
    pub active: bool,
}

pub fn mask_key(key: &str) -> String {
    let trimmed = key.trim();
    if trimmed.is_empty() {
        return String::new();
    }
    let chars: Vec<char> = trimmed.chars().collect();
    if chars.len() <= 8 {
        return "••••••••".to_string();
    }
    let head: String = chars.iter().take(4).collect();
    let tail: String = chars.iter().skip(chars.len() - 4).collect();
    format!("{head}••••{tail}")
}

pub fn opencode_provider_id(id: &str) -> String {
    let trimmed = id.trim();
    if trimmed == "opencode" {
        "sevensins-opencode".to_string()
    } else {
        trimmed.to_string()
    }
}

pub fn slugify_id(raw: &str) -> String {
    let mut out = String::new();
    let mut prev_dash = false;
    for ch in raw.trim().to_ascii_lowercase().chars() {
        if ch.is_ascii_alphanumeric() {
            out.push(ch);
            prev_dash = false;
        } else if !prev_dash && !out.is_empty() {
            out.push('-');
            prev_dash = true;
        }
    }
    let trimmed = out.trim_matches('-').to_string();
    if trimmed.is_empty() {
        format!("provider-{}", &uuid::Uuid::new_v4().to_string()[..6])
    } else {
        trimmed
    }
}

pub fn env_var_name_for_provider(id: &str) -> String {
    let upper: String = id
        .chars()
        .map(|c| {
            if c.is_ascii_alphanumeric() {
                c.to_ascii_uppercase()
            } else {
                '_'
            }
        })
        .collect();
    format!("SEVENSINS_PROVIDER_{upper}_KEY")
}

pub fn load_providers(paths: &DaemonPaths) -> ProvidersStore {
    fs::read_to_string(&paths.providers_file)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub fn to_provider_views(store: &ProvidersStore) -> Vec<CustomProviderView> {
    store
        .providers
        .iter()
        .map(|p| CustomProviderView {
            id: p.id.clone(),
            name: p.name.clone(),
            api_mode: p.api_mode.clone(),
            base_url: p.base_url.clone(),
            has_api_key: !p.api_key.trim().is_empty(),
            api_key_preview: mask_key(&p.api_key),
            models: p.models.clone(),
            default_model: p.default_model.clone(),
            enabled: p.enabled,
            active: store.active_provider_id.as_deref() == Some(p.id.as_str()),
        })
        .collect()
}

pub fn save_and_sync_providers(paths: &DaemonPaths, store: &ProvidersStore) -> std::io::Result<()> {
    let raw = serde_json::to_string_pretty(store).unwrap_or_else(|_| "{}".to_string());
    atomic_write(&paths.providers_file, raw.as_bytes(), 0o600)?;
    sync_hermes_config(paths, store)?;
    sync_opencode_config(paths, store)?;
    Ok(())
}

fn yaml_quote(s: &str) -> String {
    let escaped = s
        .replace('\\', "\\\\")
        .replace('"', "\\\"")
        .replace('\n', "\\n")
        .replace('\r', "");
    format!("\"{escaped}\"")
}

pub fn sync_hermes_config(paths: &DaemonPaths, store: &ProvidersStore) -> std::io::Result<()> {
    let hermes_dir = paths.hermes_dir();
    fs::create_dir_all(&hermes_dir)?;

    let env_path = hermes_dir.join(".env");
    let mut env_lines: Vec<String> = fs::read_to_string(&env_path)
        .unwrap_or_default()
        .lines()
        .filter(|line| {
            let trimmed = line.trim();
            !trimmed.starts_with("SEVENSINS_PROVIDER_")
                && !trimmed.starts_with("# sevensins managed")
        })
        .map(|s| s.to_string())
        .collect();

    let enabled: Vec<&CustomProvider> = store.providers.iter().filter(|p| p.enabled).collect();
    if !enabled.is_empty() {
        env_lines.push("# sevensins managed provider keys".to_string());
        for p in &enabled {
            let var = env_var_name_for_provider(&p.id);
            let sanitized_key = p.api_key.replace(['\r', '\n'], "");
            env_lines.push(format!("{var}={sanitized_key}"));
        }
    }
    let env_body = if env_lines.is_empty() {
        String::new()
    } else {
        format!("{}\n", env_lines.join("\n"))
    };
    atomic_write(&env_path, env_body.as_bytes(), 0o600)?;

    let active = store
        .active_provider_id
        .as_deref()
        .and_then(|id| enabled.iter().copied().find(|p| p.id == id))
        .or_else(|| enabled.first().copied());

    let mut yaml = String::from("# Managed by sevensinsd\n");
    if let Some(act) = active {
        let model_id = if !act.default_model.trim().is_empty() {
            act.default_model.trim()
        } else {
            act.models
                .first()
                .map(|s| s.as_str())
                .unwrap_or("default")
        };
        yaml.push_str("model:\n");
        yaml.push_str(&format!("  default: {}\n", yaml_quote(model_id)));
        yaml.push_str(&format!(
            "  provider: {}\n",
            yaml_quote(&format!("custom:{}", act.id))
        ));
        yaml.push_str(&format!("  base_url: {}\n", yaml_quote(act.base_url.trim())));
        yaml.push_str(&format!(
            "  key_env: {}\n",
            yaml_quote(&env_var_name_for_provider(&act.id))
        ));
    }

    if !enabled.is_empty() {
        yaml.push_str("\nproviders:\n");
        for p in &enabled {
            yaml.push_str(&format!("  {}:\n", yaml_quote(&p.id)));
            yaml.push_str(&format!("    base_url: {}\n", yaml_quote(p.base_url.trim())));
            yaml.push_str(&format!(
                "    key_env: {}\n",
                yaml_quote(&env_var_name_for_provider(&p.id))
            ));
            yaml.push_str(&format!(
                "    api_mode: {}\n",
                yaml_quote(p.api_mode.hermes_api_mode())
            ));
            let mut model_list: Vec<&str> = p
                .models
                .iter()
                .map(|m| m.trim())
                .filter(|m| !m.is_empty())
                .collect();
            if model_list.is_empty() && !p.default_model.trim().is_empty() {
                model_list.push(p.default_model.trim());
            }
            if !model_list.is_empty() {
                yaml.push_str("    models:\n");
                for m in model_list {
                    yaml.push_str(&format!("      {}: {{}}\n", yaml_quote(m)));
                }
            }
        }
    }

    atomic_write(&hermes_dir.join("config.yaml"), yaml.as_bytes(), 0o644)
}

pub fn sync_opencode_config(paths: &DaemonPaths, store: &ProvidersStore) -> std::io::Result<()> {
    let dir = paths.opencode_config_dir();
    fs::create_dir_all(&dir)?;
    let cfg_path = dir.join("opencode.json");

    let mut root: Value = fs::read_to_string(&cfg_path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .filter(|v: &Value| v.is_object())
        .unwrap_or_else(|| json!({ "$schema": "https://opencode.ai/config.json" }));

    let enabled: Vec<&CustomProvider> = store.providers.iter().filter(|p| p.enabled).collect();
    let mut providers_obj = serde_json::Map::new();
    for p in &enabled {
        let mut models_map = serde_json::Map::new();
        for m in &p.models {
            let m = m.trim();
            if !m.is_empty() {
                models_map.insert(m.to_string(), json!({ "name": m }));
            }
        }
        if models_map.is_empty() && !p.default_model.trim().is_empty() {
            let dm = p.default_model.trim();
            models_map.insert(dm.to_string(), json!({ "name": dm }));
        }
        providers_obj.insert(
            opencode_provider_id(&p.id),
            json!({
                "npm": p.api_mode.opencode_npm(),
                "name": p.name,
                "options": {
                    "baseURL": p.base_url.trim(),
                    "apiKey": p.api_key
                },
                "models": models_map
            }),
        );
    }

    if let Some(obj) = root.as_object_mut() {
        obj.entry("$schema".to_string())
            .or_insert_with(|| json!("https://opencode.ai/config.json"));
        obj.insert("provider".to_string(), Value::Object(providers_obj));

        let active = store
            .active_provider_id
            .as_deref()
            .and_then(|id| enabled.iter().copied().find(|p| p.id == id))
            .or_else(|| enabled.first().copied());
        if let Some(act) = active {
            let model_id = if !act.default_model.trim().is_empty() {
                act.default_model.trim()
            } else {
                act.models.first().map(|s| s.as_str()).unwrap_or("")
            };
            if !model_id.is_empty() {
                obj.insert(
                    "model".to_string(),
                    json!(format!("{}/{}", opencode_provider_id(&act.id), model_id)),
                );
            } else {
                obj.remove("model");
            }
        } else {
            obj.remove("model");
        }
    }

    let formatted = serde_json::to_string_pretty(&root).unwrap_or_else(|_| "{}".to_string());
    atomic_write(&cfg_path, formatted.as_bytes(), 0o600)
}

pub async fn test_provider(http: &Client, provider: &CustomProvider) -> ProviderTestResult {
    let base = provider.base_url.trim().trim_end_matches('/');
    let url = format!("{base}/models");
    let start = Instant::now();

    let mut req = http
        .get(&url)
        .timeout(Duration::from_secs(12))
        .header("Accept", "application/json");
    match provider.api_mode {
        ApiMode::OpenaiCompatible => {
            if !provider.api_key.trim().is_empty() {
                req = req.bearer_auth(provider.api_key.trim());
            }
        }
        ApiMode::AnthropicCompatible => {
            if !provider.api_key.trim().is_empty() {
                req = req.header("x-api-key", provider.api_key.trim());
            }
            req = req.header("anthropic-version", "2023-06-01");
        }
    }

    match req.send().await {
        Ok(resp) => {
            let status = resp.status().as_u16();
            let latency_ms = start.elapsed().as_millis() as u64;
            let body = resp.text().await.unwrap_or_default();
            let discovered = parse_discovered_models(&body);
            let ok = (200..300).contains(&status);
            let message = if ok {
                if discovered.is_empty() {
                    format!("Connected ({status} OK)")
                } else {
                    format!("Connected ({} models found)", discovered.len())
                }
            } else {
                let snippet: String = body.chars().take(160).collect();
                format!("HTTP {status}: {snippet}")
            };
            ProviderTestResult {
                ok,
                status_code: status,
                latency_ms,
                discovered_models: discovered,
                message,
            }
        }
        Err(e) => ProviderTestResult {
            ok: false,
            status_code: 0,
            latency_ms: start.elapsed().as_millis() as u64,
            discovered_models: Vec::new(),
            message: format!("Connection failed: {e}"),
        },
    }
}

fn parse_discovered_models(body: &str) -> Vec<String> {
    let Ok(val) = serde_json::from_str::<Value>(body) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    if let Some(arr) = val.get("data").and_then(|v| v.as_array()) {
        for item in arr {
            if let Some(id) = item.get("id").and_then(|v| v.as_str()) {
                if !id.is_empty() {
                    out.push(id.to_string());
                }
            }
        }
    } else if let Some(arr) = val.get("models").and_then(|v| v.as_array()) {
        for item in arr {
            if let Some(id) = item
                .get("id")
                .or_else(|| item.get("name"))
                .and_then(|v| v.as_str())
            {
                if !id.is_empty() {
                    out.push(id.to_string());
                }
            }
        }
    }
    out.sort();
    out.dedup();
    out
}

pub fn has_agy_token(dir: &Path) -> bool {
    let f = dir.join("antigravity-oauth-token-unified");
    fs::metadata(&f).map(|m| m.is_file() && m.len() > 0).unwrap_or(false)
}

pub fn copy_agy_auth_bundle(src_dir: &Path, dst_dir: &Path) -> std::io::Result<()> {
    fs::create_dir_all(dst_dir)?;
    for name in AGY_AUTH_FILES {
        let src = src_dir.join(name);
        let dst = dst_dir.join(name);
        if src.is_file() {
            let bytes = fs::read(&src)?;
            atomic_write(&dst, &bytes, 0o600)?;
        } else if dst.exists() {
            let _ = fs::remove_file(&dst);
        }
    }
    Ok(())
}

pub fn clear_agy_auth_dir(dir: &Path) {
    for name in AGY_AUTH_FILES {
        let _ = fs::remove_file(dir.join(name));
    }
}

pub fn list_agy_profiles(paths: &DaemonPaths, prefs: &DaemonPrefs) -> Vec<AgyProfileView> {
    let live = paths.agy_live_auth_dir();
    AGY_PROFILE_IDS
        .iter()
        .map(|pid| {
            let slot = paths.agy_profile_auth_dir(pid);
            let is_active = prefs.active_agy_profile == *pid;
            let signed_in = has_agy_token(&slot) || (is_active && has_agy_token(&live));
            AgyProfileView {
                id: (*pid).to_string(),
                email: prefs.agy_profile_emails.get(*pid).cloned(),
                signed_in,
                active: is_active,
            }
        })
        .collect()
}

pub fn switch_agy_profile(
    paths: &DaemonPaths,
    prefs: &mut DaemonPrefs,
    target_id: &str,
) -> std::io::Result<()> {
    if !AGY_PROFILE_IDS.contains(&target_id) {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidInput,
            format!("Invalid profile id: {target_id}"),
        ));
    }
    let live = paths.agy_live_auth_dir();
    let current = prefs.active_agy_profile.clone();
    if has_agy_token(&live) && AGY_PROFILE_IDS.contains(&current.as_str()) {
        let _ = copy_agy_auth_bundle(&live, &paths.agy_profile_auth_dir(&current));
    }
    let target_slot = paths.agy_profile_auth_dir(target_id);
    if has_agy_token(&target_slot) {
        copy_agy_auth_bundle(&target_slot, &live)?;
    } else {
        clear_agy_auth_dir(&live);
    }
    prefs.active_agy_profile = target_id.to_string();
    Ok(())
}

pub fn logout_agy_profile(paths: &DaemonPaths, prefs: &mut DaemonPrefs, target_id: &str) {
    if !AGY_PROFILE_IDS.contains(&target_id) {
        return;
    }
    clear_agy_auth_dir(&paths.agy_profile_auth_dir(target_id));
    prefs.agy_profile_emails.remove(target_id);
    if prefs.active_agy_profile == target_id {
        clear_agy_auth_dir(&paths.agy_live_auth_dir());
        if let Some(next_id) = AGY_PROFILE_IDS
            .iter()
            .find(|pid| **pid != target_id && has_agy_token(&paths.agy_profile_auth_dir(pid)))
        {
            let _ = copy_agy_auth_bundle(&paths.agy_profile_auth_dir(next_id), &paths.agy_live_auth_dir());
            prefs.active_agy_profile = (*next_id).to_string();
        }
    }
}

pub fn collect_provider_env(store: &ProvidersStore) -> BTreeMap<String, String> {
    let mut env = BTreeMap::new();
    for p in store.providers.iter().filter(|p| p.enabled) {
        if !p.api_key.trim().is_empty() {
            env.insert(env_var_name_for_provider(&p.id), p.api_key.trim().to_string());
        }
    }
    env
}

fn read_zip_limited<R: Read>(mut reader: R) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    let mut buf = [0u8; 8192];
    loop {
        let n = reader.read(&mut buf).map_err(|e| format!("ZIP read error: {e}"))?;
        if n == 0 {
            return Ok(out);
        }
        if out.len() + n > VAULT_ENTRY_LIMIT {
            return Err("Backup entry exceeds size limit".to_string());
        }
        out.extend_from_slice(&buf[..n]);
    }
}

pub fn export_agy_vault_zip(
    paths: &DaemonPaths,
    prefs: &DaemonPrefs,
) -> Result<(Vec<u8>, usize), String> {
    let active = if AGY_PROFILE_IDS.contains(&prefs.active_agy_profile.as_str()) {
        prefs.active_agy_profile.as_str()
    } else {
        "1"
    };
    let live = paths.agy_live_auth_dir();
    if has_agy_token(&live) {
        let _ = copy_agy_auth_bundle(&live, &paths.agy_profile_auth_dir(active));
    }

    let mut exported = Vec::new();
    let mut emails_out = HashMap::new();
    for slot in AGY_PROFILE_IDS {
        if has_agy_token(&paths.agy_profile_auth_dir(slot)) {
            exported.push(slot);
            if let Some(email) = prefs.agy_profile_emails.get(slot) {
                if !email.trim().is_empty() {
                    emails_out.insert(slot.to_string(), email.clone());
                }
            }
        }
    }
    if exported.is_empty() {
        return Err("No signed-in Antigravity account to backup".to_string());
    }

    let mut zip = ZipWriter::new(Cursor::new(Vec::new()));
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

    for slot in &exported {
        let dir = paths.agy_profile_auth_dir(slot);
        for rel in AGY_AUTH_FILES {
            let src = dir.join(rel);
            if !src.is_file() {
                continue;
            }
            let bytes = fs::read(&src).map_err(|e| format!("Read auth file failed: {e}"))?;
            zip.start_file(format!("profiles/{slot}/{rel}"), opts)
                .map_err(|e| format!("ZIP write error: {e}"))?;
            zip.write_all(&bytes)
                .map_err(|e| format!("ZIP write error: {e}"))?;
        }
    }

    let now_ms = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0);
    let manifest = VaultManifest {
        version: 1,
        active_profile: active.to_string(),
        profile_emails: emails_out,
        exported_at: now_ms,
    };
    let manifest_json = serde_json::to_vec_pretty(&manifest)
        .map_err(|e| format!("Manifest encode error: {e}"))?;
    zip.start_file("manifest.json", opts)
        .map_err(|e| format!("ZIP write error: {e}"))?;
    zip.write_all(&manifest_json)
        .map_err(|e| format!("ZIP write error: {e}"))?;
    let cursor = zip.finish().map_err(|e| format!("ZIP finish error: {e}"))?;

    Ok((cursor.into_inner(), exported.len()))
}

pub fn import_agy_vault_zip(
    paths: &DaemonPaths,
    prefs: &mut DaemonPrefs,
    zip_bytes: &[u8],
) -> Result<usize, String> {
    let mut archive = ZipArchive::new(Cursor::new(zip_bytes))
        .map_err(|e| format!("Invalid backup ZIP: {e}"))?;

    let mut staged: BTreeMap<String, BTreeMap<String, Vec<u8>>> = BTreeMap::new();
    let mut manifest = VaultManifest::default();

    for i in 0..archive.len() {
        let entry = archive
            .by_index(i)
            .map_err(|e| format!("ZIP entry error: {e}"))?;
        if entry.is_dir() {
            continue;
        }
        let raw_name = entry
            .name()
            .map_err(|e| format!("ZIP entry name error: {e}"))?
            .into_owned();
        let name = raw_name
            .trim_start_matches('/')
            .trim_start_matches("./")
            .to_string();
        if name.contains("..") {
            continue;
        }
        if name == "manifest.json" {
            let bytes = read_zip_limited(entry)?;
            if let Ok(parsed) = serde_json::from_slice::<VaultManifest>(&bytes) {
                manifest = parsed;
            }
            continue;
        }
        if let Some(rest) = name.strip_prefix("profiles/") {
            if let Some((slot, rel)) = rest.split_once('/') {
                if AGY_PROFILE_IDS.contains(&slot) && AGY_AUTH_FILES.contains(&rel) {
                    let bytes = read_zip_limited(entry)?;
                    staged
                        .entry(slot.to_string())
                        .or_default()
                        .insert(rel.to_string(), bytes);
                }
            }
        }
    }

    let usable: BTreeMap<String, BTreeMap<String, Vec<u8>>> = staged
        .into_iter()
        .filter(|(_, files)| {
            files
                .get(AGY_TOKEN_FILE)
                .map(|b| !b.is_empty())
                .unwrap_or(false)
        })
        .collect();

    if usable.is_empty() {
        return Err("Invalid backup ZIP: no Antigravity account tokens found".to_string());
    }

    for (slot, files) in &usable {
        let dir = paths.agy_profile_auth_dir(slot);
        clear_agy_auth_dir(&dir);
        for (rel, data) in files {
            atomic_write(&dir.join(rel), data, 0o600)
                .map_err(|e| format!("Failed writing restored file: {e}"))?;
        }
        if let Some(email) = manifest.profile_emails.get(slot) {
            if !email.trim().is_empty() {
                prefs.agy_profile_emails.insert(slot.clone(), email.clone());
            }
        }
    }

    let chosen = if usable.contains_key(&manifest.active_profile) {
        manifest.active_profile
    } else {
        usable
            .keys()
            .next()
            .cloned()
            .unwrap_or_else(|| "1".to_string())
    };
    copy_agy_auth_bundle(&paths.agy_profile_auth_dir(&chosen), &paths.agy_live_auth_dir())
        .map_err(|e| format!("Failed activating restored profile: {e}"))?;
    prefs.active_agy_profile = chosen;
    let _ = save_daemon_prefs(paths, prefs);

    Ok(usable.len())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn syncs_hermes_and_opencode_configs() {
        let dir = std::env::temp_dir().join(format!("sevensins-prov-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();

        let store = ProvidersStore {
            active_provider_id: Some("my-anthropic".to_string()),
            providers: vec![
                CustomProvider {
                    id: "my-openai".to_string(),
                    name: "My OpenAI".to_string(),
                    api_mode: ApiMode::OpenaiCompatible,
                    base_url: "https://api.example.com/v1".to_string(),
                    api_key: "sk-test-12345678".to_string(),
                    models: vec!["gpt-5".to_string()],
                    default_model: "gpt-5".to_string(),
                    enabled: true,
                },
                CustomProvider {
                    id: "my-anthropic".to_string(),
                    name: "My Anthropic".to_string(),
                    api_mode: ApiMode::AnthropicCompatible,
                    base_url: "https://claude.example.com/v1".to_string(),
                    api_key: "sk-ant-98765432".to_string(),
                    models: vec!["claude-sonnet-4-6".to_string()],
                    default_model: "claude-sonnet-4-6".to_string(),
                    enabled: true,
                },
            ],
        };

        save_and_sync_providers(&paths, &store).unwrap();

        let hermes_yaml = fs::read_to_string(paths.hermes_dir().join("config.yaml")).unwrap();
        assert!(hermes_yaml.contains("custom:my-anthropic"));
        assert!(hermes_yaml.contains("anthropic_messages"));
        assert!(hermes_yaml.contains("chat_completions"));

        let hermes_env = fs::read_to_string(paths.hermes_dir().join(".env")).unwrap();
        assert!(hermes_env.contains("SEVENSINS_PROVIDER_MY_OPENAI_KEY=sk-test-12345678"));
        assert!(hermes_env.contains("SEVENSINS_PROVIDER_MY_ANTHROPIC_KEY=sk-ant-98765432"));

        let oc_raw = fs::read_to_string(paths.opencode_config_dir().join("opencode.json")).unwrap();
        let oc: Value = serde_json::from_str(&oc_raw).unwrap();
        assert_eq!(oc["model"], "my-anthropic/claude-sonnet-4-6");
        assert_eq!(oc["provider"]["my-openai"]["npm"], "@ai-sdk/openai-compatible");
        assert_eq!(oc["provider"]["my-anthropic"]["npm"], "@ai-sdk/anthropic");

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn aliases_builtin_opencode_provider_id() {
        assert_eq!(opencode_provider_id("opencode"), "sevensins-opencode");
        assert_eq!(opencode_provider_id("my-anthropic"), "my-anthropic");
    }

    #[test]
    fn vault_export_and_import_roundtrip() {
        let dir1 = std::env::temp_dir().join(format!("sevensins-vault1-{}", uuid::Uuid::new_v4()));
        let dir2 = std::env::temp_dir().join(format!("sevensins-vault2-{}", uuid::Uuid::new_v4()));
        let p1 = DaemonPaths::for_test(&dir1);
        let p2 = DaemonPaths::for_test(&dir2);
        p1.ensure_dirs().unwrap();
        p2.ensure_dirs().unwrap();

        atomic_write(
            &p1.agy_live_auth_dir().join(AGY_TOKEN_FILE),
            b"tok-slot-1",
            0o600,
        )
        .unwrap();
        atomic_write(
            &p1.agy_profile_auth_dir("2").join(AGY_TOKEN_FILE),
            b"tok-slot-2",
            0o600,
        )
        .unwrap();

        let mut prefs1 = DaemonPrefs::default();
        prefs1.active_agy_profile = "1".to_string();
        prefs1
            .agy_profile_emails
            .insert("1".to_string(), "one@example.com".to_string());
        prefs1
            .agy_profile_emails
            .insert("2".to_string(), "two@example.com".to_string());

        let (zip_bytes, count) = export_agy_vault_zip(&p1, &prefs1).unwrap();
        assert_eq!(count, 2);

        let mut prefs2 = DaemonPrefs::default();
        let imported = import_agy_vault_zip(&p2, &mut prefs2, &zip_bytes).unwrap();
        assert_eq!(imported, 2);
        assert_eq!(prefs2.active_agy_profile, "1");
        assert_eq!(
            prefs2.agy_profile_emails.get("2").map(String::as_str),
            Some("two@example.com")
        );
        assert_eq!(
            fs::read(p2.agy_live_auth_dir().join(AGY_TOKEN_FILE)).unwrap(),
            b"tok-slot-1"
        );
        assert_eq!(
            fs::read(p2.agy_profile_auth_dir("2").join(AGY_TOKEN_FILE)).unwrap(),
            b"tok-slot-2"
        );

        let _ = fs::remove_dir_all(&dir1);
        let _ = fs::remove_dir_all(&dir2);
    }
}
