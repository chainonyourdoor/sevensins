use std::collections::{BTreeMap, HashMap};
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::os::unix::fs::PermissionsExt;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

use crate::{CoreError, CorePaths, VaultImportResult};

pub const PROFILE_IDS: &[&str] = &["1", "2", "3"];
const TOKEN_FILE: &str = "antigravity-oauth-token-unified";
const ENTRY_LIMIT: usize = 4 * 1024 * 1024;

pub const AUTH_BUNDLE_FILES: &[&str] = &[
    "antigravity-oauth-token-unified",
    "antigravity-oauth-token-unified-session",
    "installation_id",
    "jetski_state.pbtxt",
    "cache/default_project_id.txt",
    "cache/onboarding.json",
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

fn live_dir(paths: &CorePaths) -> PathBuf {
    paths.home_dir.join(".gemini/antigravity-cli")
}

fn vault_dir(paths: &CorePaths, slot: &str) -> PathBuf {
    paths
        .home_dir
        .join(".agy-profiles")
        .join(slot)
        .join(".gemini/antigravity-cli")
}

fn has_token(dir: &Path) -> bool {
    fs::metadata(dir.join(TOKEN_FILE))
        .map(|m| m.is_file() && m.len() > 0)
        .unwrap_or(false)
}

fn write_owner_only(target: &Path, data: &[u8]) -> io::Result<()> {
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = target.with_extension("tmp");
    fs::write(&tmp, data)?;
    let _ = fs::set_permissions(&tmp, fs::Permissions::from_mode(0o600));
    if fs::rename(&tmp, target).is_err() {
        fs::write(target, data)?;
        let _ = fs::set_permissions(target, fs::Permissions::from_mode(0o600));
        let _ = fs::remove_file(&tmp);
    }
    Ok(())
}

fn copy_bundle(src: &Path, dst: &Path, remove_missing: bool) -> io::Result<()> {
    fs::create_dir_all(dst)?;
    for rel in AUTH_BUNDLE_FILES {
        let from = src.join(rel);
        let to = dst.join(rel);
        if from.is_file() {
            let bytes = fs::read(&from)?;
            write_owner_only(&to, &bytes)?;
        } else if remove_missing && to.exists() {
            let _ = fs::remove_file(&to);
        }
    }
    Ok(())
}

fn read_limited<R: Read>(mut reader: R) -> Result<Vec<u8>, CoreError> {
    let mut out = Vec::new();
    let mut buf = [0u8; 8192];
    loop {
        let n = reader.read(&mut buf)?;
        if n == 0 {
            return Ok(out);
        }
        if out.len() + n > ENTRY_LIMIT {
            return Err(CoreError::msg("Backup entry exceeds size limit"));
        }
        out.extend_from_slice(&buf[..n]);
    }
}

pub fn export_vault_zip(
    paths: &CorePaths,
    out_path: &Path,
    active_profile: &str,
    profile_emails: &HashMap<String, String>,
) -> Result<i32, CoreError> {
    let active = if PROFILE_IDS.contains(&active_profile) {
        active_profile
    } else {
        "1"
    };
    let live = live_dir(paths);
    if has_token(&live) {
        copy_bundle(&live, &vault_dir(paths, active), false)?;
    }

    let mut exported = Vec::new();
    let mut emails_out = HashMap::new();
    for slot in PROFILE_IDS {
        if has_token(&vault_dir(paths, slot)) {
            exported.push(*slot);
            if let Some(email) = profile_emails.get(*slot) {
                if !email.trim().is_empty() {
                    emails_out.insert((*slot).to_string(), email.clone());
                }
            }
        }
    }
    if exported.is_empty() {
        return Err(CoreError::msg("No signed-in account to export"));
    }

    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent)?;
    }
    let file = File::create(out_path)?;
    let mut zip = ZipWriter::new(file);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);

    for slot in &exported {
        let dir = vault_dir(paths, slot);
        for rel in AUTH_BUNDLE_FILES {
            let src = dir.join(rel);
            if !src.is_file() {
                continue;
            }
            let bytes = fs::read(&src)?;
            zip.start_file(format!("profiles/{slot}/{rel}"), opts)
                .map_err(|e| CoreError::msg(format!("ZIP write error: {e}")))?;
            zip.write_all(&bytes)?;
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
        .map_err(|e| CoreError::msg(format!("Manifest encode error: {e}")))?;
    zip.start_file("manifest.json", opts)
        .map_err(|e| CoreError::msg(format!("ZIP write error: {e}")))?;
    zip.write_all(&manifest_json)?;
    zip.finish()
        .map_err(|e| CoreError::msg(format!("ZIP finish error: {e}")))?;

    Ok(exported.len() as i32)
}

pub fn import_vault_zip(
    paths: &CorePaths,
    zip_path: &Path,
) -> Result<VaultImportResult, CoreError> {
    let file = File::open(zip_path)?;
    let mut archive = ZipArchive::new(file)
        .map_err(|e| CoreError::msg(format!("Invalid backup ZIP: {e}")))?;

    let mut staged: BTreeMap<String, BTreeMap<String, Vec<u8>>> = BTreeMap::new();
    let mut manifest = VaultManifest::default();

    for i in 0..archive.len() {
        let entry = archive
            .by_index(i)
            .map_err(|e| CoreError::msg(format!("ZIP entry error: {e}")))?;
        if entry.is_dir() {
            continue;
        }
        let raw_name = entry
            .name()
            .map_err(|e| CoreError::msg(format!("ZIP entry name error: {e}")))?
            .into_owned();
        let name = raw_name
            .trim_start_matches('/')
            .trim_start_matches("./")
            .to_string();
        if name.contains("..") {
            continue;
        }
        if name == "manifest.json" {
            let bytes = read_limited(entry)?;
            if let Ok(parsed) = serde_json::from_slice::<VaultManifest>(&bytes) {
                manifest = parsed;
            }
            continue;
        }
        if let Some(rest) = name.strip_prefix("profiles/") {
            if let Some((slot, rel)) = rest.split_once('/') {
                if PROFILE_IDS.contains(&slot) && AUTH_BUNDLE_FILES.contains(&rel) {
                    let bytes = read_limited(entry)?;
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
        .filter(|(_, files)| files.get(TOKEN_FILE).map(|b| !b.is_empty()).unwrap_or(false))
        .collect();

    if usable.is_empty() {
        return Err(CoreError::msg(
            "Invalid backup ZIP: no Antigravity account tokens found",
        ));
    }

    let mut emails = HashMap::new();
    for (slot, files) in &usable {
        let dir = vault_dir(paths, slot);
        for rel in AUTH_BUNDLE_FILES {
            let _ = fs::remove_file(dir.join(rel));
        }
        for (rel, data) in files {
            write_owner_only(&dir.join(rel), data)?;
        }
        if let Some(email) = manifest.profile_emails.get(slot) {
            if !email.trim().is_empty() {
                emails.insert(slot.clone(), email.clone());
            }
        }
    }

    let chosen = if usable.contains_key(&manifest.active_profile) {
        manifest.active_profile.clone()
    } else {
        usable.keys().next().cloned().unwrap_or_else(|| "1".to_string())
    };
    copy_bundle(&vault_dir(paths, &chosen), &live_dir(paths), true)?;

    Ok(VaultImportResult {
        imported_count: usable.len() as i32,
        active_profile: chosen,
        profile_emails: emails,
    })
}
