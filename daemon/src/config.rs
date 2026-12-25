use serde::{Deserialize, Serialize};
use std::fs;
use std::os::unix::fs::OpenOptionsExt;
use std::path::{Path, PathBuf};

pub const DAEMON_VERSION: &str = env!("CARGO_PKG_VERSION");

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum AgentKind {
    Hermes,
    Opencode,
    Agy,
}

impl AgentKind {
    pub fn as_str(self) -> &'static str {
        match self {
            AgentKind::Hermes => "hermes",
            AgentKind::Opencode => "opencode",
            AgentKind::Agy => "agy",
        }
    }

    pub fn display_name(self) -> &'static str {
        match self {
            AgentKind::Hermes => "Hermes",
            AgentKind::Opencode => "OpenCode",
            AgentKind::Agy => "Antigravity",
        }
    }

    pub fn from_str_opt(s: &str) -> Option<Self> {
        match s.trim().to_ascii_lowercase().as_str() {
            "hermes" | "hermes-agent" => Some(AgentKind::Hermes),
            "opencode" => Some(AgentKind::Opencode),
            "agy" | "antigravity" => Some(AgentKind::Agy),
            _ => None,
        }
    }
}

#[derive(Debug, Clone)]
pub struct DaemonPaths {
    pub data_dir: PathBuf,
    pub home_dir: PathBuf,
    pub token_file: PathBuf,
    pub uploads_dir: PathBuf,
    pub providers_file: PathBuf,
    pub memories_file: PathBuf,
    pub runtime_cache_file: PathBuf,
    pub prefs_file: PathBuf,
    pub bin_dir: PathBuf,
    pub hermes_venv_dir: PathBuf,
}

impl DaemonPaths {
    pub fn resolve() -> Self {
        let data_dir = std::env::var("SEVENSINS_DATA_DIR")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/var/lib/sevensins"));
        let home_dir = std::env::var("SEVENSINS_HOME")
            .or_else(|_| std::env::var("HOME"))
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/root"));
        let token_file = std::env::var("SEVENSINS_TOKEN_FILE")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/etc/sevensins/token"));
        let bin_dir = std::env::var("SEVENSINS_BIN_DIR")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/usr/local/bin"));
        let hermes_venv_dir = std::env::var("SEVENSINS_HERMES_VENV")
            .map(PathBuf::from)
            .unwrap_or_else(|_| PathBuf::from("/opt/hermes"));

        Self {
            uploads_dir: data_dir.join("uploads"),
            providers_file: data_dir.join("providers.json"),
            memories_file: data_dir.join("memories.json"),
            runtime_cache_file: data_dir.join("runtime-cache.json"),
            prefs_file: data_dir.join("daemon-prefs.json"),
            data_dir,
            home_dir,
            token_file,
            bin_dir,
            hermes_venv_dir,
        }
    }

    #[cfg(test)]
    pub fn for_test(base: &Path) -> Self {
        let data_dir = base.join("data");
        let home_dir = base.join("home");
        let token_file = base.join("etc/token");
        let bin_dir = base.join("bin");
        let hermes_venv_dir = base.join("opt/hermes");
        Self {
            uploads_dir: data_dir.join("uploads"),
            providers_file: data_dir.join("providers.json"),
            memories_file: data_dir.join("memories.json"),
            runtime_cache_file: data_dir.join("runtime-cache.json"),
            prefs_file: data_dir.join("daemon-prefs.json"),
            data_dir,
            home_dir,
            token_file,
            bin_dir,
            hermes_venv_dir,
        }
    }

    pub fn ensure_dirs(&self) -> std::io::Result<()> {
        fs::create_dir_all(&self.data_dir)?;
        fs::create_dir_all(&self.uploads_dir)?;
        fs::create_dir_all(&self.home_dir)?;
        if let Some(parent) = self.token_file.parent() {
            fs::create_dir_all(parent)?;
        }
        Ok(())
    }

    pub fn default_workspace(&self) -> PathBuf {
        let sdcard = PathBuf::from("/storage/emulated/0");
        if sdcard.is_dir() {
            return sdcard;
        }
        let sdcard_link = PathBuf::from("/sdcard");
        if sdcard_link.is_dir() {
            return sdcard_link;
        }
        self.home_dir.clone()
    }

    pub fn hermes_dir(&self) -> PathBuf {
        self.home_dir.join(".hermes")
    }

    pub fn opencode_config_dir(&self) -> PathBuf {
        self.home_dir.join(".config/opencode")
    }

    pub fn gemini_dir(&self) -> PathBuf {
        self.home_dir.join(".gemini")
    }

    pub fn agy_live_auth_dir(&self) -> PathBuf {
        self.gemini_dir().join("antigravity-cli")
    }

    pub fn agy_profile_home(&self, profile_id: &str) -> PathBuf {
        self.home_dir.join(".agy-profiles").join(profile_id)
    }

    pub fn agy_profile_auth_dir(&self, profile_id: &str) -> PathBuf {
        self.agy_profile_home(profile_id)
            .join(".gemini/antigravity-cli")
    }

    pub fn agent_binary(&self, agent: AgentKind) -> Option<PathBuf> {
        let candidates: Vec<PathBuf> = match agent {
            AgentKind::Hermes => vec![
                self.bin_dir.join("hermes"),
                self.hermes_venv_dir.join("bin/hermes"),
                self.home_dir.join(".local/bin/hermes"),
                PathBuf::from("/usr/bin/hermes"),
            ],
            AgentKind::Opencode => vec![
                self.bin_dir.join("opencode"),
                self.home_dir.join(".opencode/bin/opencode"),
                self.home_dir.join(".local/bin/opencode"),
                PathBuf::from("/usr/bin/opencode"),
            ],
            AgentKind::Agy => vec![
                self.bin_dir.join("agy"),
                self.home_dir.join(".local/bin/agy"),
                PathBuf::from("/usr/bin/agy"),
            ],
        };
        candidates.into_iter().find(|p| p.is_file())
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DaemonPrefs {
    pub active_agent: AgentKind,
    pub auto_approve: bool,
    pub active_agy_profile: String,
    pub agy_profile_emails: std::collections::BTreeMap<String, String>,
    pub last_cwd: Option<String>,
}

impl Default for DaemonPrefs {
    fn default() -> Self {
        Self {
            active_agent: AgentKind::Hermes,
            auto_approve: false,
            active_agy_profile: "1".to_string(),
            agy_profile_emails: std::collections::BTreeMap::new(),
            last_cwd: None,
        }
    }
}

pub fn load_daemon_prefs(paths: &DaemonPaths) -> DaemonPrefs {
    fs::read_to_string(&paths.prefs_file)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub fn save_daemon_prefs(paths: &DaemonPaths, prefs: &DaemonPrefs) -> std::io::Result<()> {
    let raw = serde_json::to_string_pretty(prefs).unwrap_or_else(|_| "{}".to_string());
    atomic_write(&paths.prefs_file, raw.as_bytes(), 0o644)
}

pub fn atomic_write(path: &Path, data: &[u8], mode: u32) -> std::io::Result<()> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent)?;
    }
    let tmp = path.with_file_name(format!(
        ".{}.tmp.{}",
        path.file_name().and_then(|n| n.to_str()).unwrap_or("file"),
        uuid::Uuid::new_v4()
    ));
    let mut file = fs::OpenOptions::new()
        .write(true)
        .create_new(true)
        .mode(mode)
        .open(&tmp)?;
    use std::io::Write;
    file.write_all(data)?;
    file.sync_all()?;
    drop(file);
    fs::rename(&tmp, path)?;
    Ok(())
}
