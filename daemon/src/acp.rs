use crate::config::{load_daemon_prefs, save_daemon_prefs, AgentKind, DaemonPaths, DaemonPrefs};
use crate::providers::{
    collect_provider_env, copy_agy_auth_bundle, export_agy_vault_zip, has_agy_token,
    import_agy_vault_zip, list_agy_profiles, load_providers, logout_agy_profile,
    opencode_provider_id, switch_agy_profile, AgyProfileView, ProvidersStore,
};
use base64::Engine;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap};
use std::fs;
use std::path::Path;
use std::process::Stdio;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, Command};
use tokio::sync::{broadcast, oneshot, Mutex};

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ToolCallState {
    pub tool_call_id: String,
    pub name: String,
    pub title: String,
    pub status: String,
    pub kind: String,
    pub raw_input: String,
    pub raw_output: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PlanEntry {
    pub content: String,
    pub status: String,
    pub priority: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct AttachmentRef {
    pub id: String,
    pub name: String,
    pub saved_name: String,
    pub path: String,
    pub mime_type: String,
    pub size: u64,
    pub kind: String,
    #[serde(default)]
    pub preview_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ChatMessage {
    pub id: String,
    pub role: String,
    pub text: String,
    pub thought: String,
    pub attachments: Vec<AttachmentRef>,
    pub tools: Vec<ToolCallState>,
    pub plan: Vec<PlanEntry>,
    pub streaming: bool,
    pub timestamp: i64,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PermissionOption {
    pub option_id: String,
    pub name: String,
    pub kind: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PendingPermission {
    pub rpc_id: Value,
    pub rpc_id_str: String,
    pub session_id: String,
    pub tool_title: String,
    pub tool_name: String,
    pub tool_detail: String,
    pub options: Vec<PermissionOption>,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct SessionSummary {
    pub session_id: String,
    pub title: String,
    pub cwd: String,
    pub updated_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct ContextUsage {
    pub used: u64,
    pub size: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct OAuthLoginState {
    pub active: bool,
    pub profile_id: String,
    pub auth_url: Option<String>,
    pub status_message: String,
    pub verifying: bool,
    pub error: Option<String>,
}

impl Default for OAuthLoginState {
    fn default() -> Self {
        Self {
            active: false,
            profile_id: "1".to_string(),
            auth_url: None,
            status_message: String::new(),
            verifying: false,
            error: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct HubStateSnapshot {
    pub active_agent: AgentKind,
    pub agent_installed: bool,
    pub installed_agents: Vec<AgentKind>,
    pub ready: bool,
    pub busy: bool,
    pub starting: bool,
    pub needs_login: bool,
    pub agent_name: String,
    pub agent_version: String,
    pub active_profile: String,
    pub active_email: Option<String>,
    pub profiles: Vec<AgyProfileView>,
    pub session_id: Option<String>,
    pub cwd: String,
    pub title: String,
    pub messages: Vec<ChatMessage>,
    pub sessions: Vec<SessionSummary>,
    pub config_options: Vec<Value>,
    pub available_commands: Vec<Value>,
    pub context_usage: Option<ContextUsage>,
    pub auto_approve: bool,
    pub pending_permissions: Vec<PendingPermission>,
    pub last_error: Option<String>,
}

struct RunningProcess {
    gen: u64,
    agent: AgentKind,
    child: Child,
    stdin: Arc<Mutex<ChildStdin>>,
}

struct OAuthRunner {
    child: Option<Child>,
    stdin: Option<ChildStdin>,
    state: OAuthLoginState,
}

struct HubInner {
    prefs: DaemonPrefs,
    proc: Option<RunningProcess>,
    proc_gen: u64,
    ready: bool,
    busy: bool,
    starting: bool,
    needs_login: bool,
    agent_name: String,
    agent_version: String,
    session_id: Option<String>,
    session_draft: bool,
    cwd: String,
    title: String,
    messages: Vec<ChatMessage>,
    sessions: Vec<SessionSummary>,
    config_options: Vec<Value>,
    available_commands: Vec<Value>,
    context_usage: Option<ContextUsage>,
    pending_permissions: BTreeMap<String, PendingPermission>,
    last_error: Option<String>,
    replaying: bool,
}

pub struct AcpHub {
    pub paths: DaemonPaths,
    pub events: broadcast::Sender<Value>,
    inner: Arc<Mutex<HubInner>>,
    pending_rpc: Arc<Mutex<HashMap<u64, oneshot::Sender<Result<Value, String>>>>>,
    rpc_seq: AtomicU64,
    op_lock: Arc<Mutex<()>>,
    oauth: Arc<Mutex<OAuthRunner>>,
}

impl AcpHub {
    pub fn new(paths: DaemonPaths, events: broadcast::Sender<Value>) -> Arc<Self> {
        let mut prefs = load_daemon_prefs(&paths);
        if paths.agent_binary(prefs.active_agent).is_none() {
            for candidate in [AgentKind::Hermes, AgentKind::Opencode, AgentKind::Agy] {
                if paths.agent_binary(candidate).is_some() {
                    prefs.active_agent = candidate;
                    break;
                }
            }
        }
        let default_cwd = prefs
            .last_cwd
            .clone()
            .filter(|p| Path::new(p).is_dir())
            .unwrap_or_else(|| paths.default_workspace().to_string_lossy().to_string());

        let inner = HubInner {
            agent_name: prefs.active_agent.display_name().to_string(),
            prefs,
            proc: None,
            proc_gen: 0,
            ready: false,
            busy: false,
            starting: false,
            needs_login: false,
            agent_version: String::new(),
            session_id: None,
            session_draft: false,
            cwd: default_cwd,
            title: String::new(),
            messages: Vec::new(),
            sessions: Vec::new(),
            config_options: Vec::new(),
            available_commands: Vec::new(),
            context_usage: None,
            pending_permissions: BTreeMap::new(),
            last_error: None,
            replaying: false,
        };

        Arc::new(Self {
            paths,
            events,
            inner: Arc::new(Mutex::new(inner)),
            pending_rpc: Arc::new(Mutex::new(HashMap::new())),
            rpc_seq: AtomicU64::new(1),
            op_lock: Arc::new(Mutex::new(())),
            oauth: Arc::new(Mutex::new(OAuthRunner {
                child: None,
                stdin: None,
                state: OAuthLoginState::default(),
            })),
        })
    }

    pub async fn snapshot(&self) -> HubStateSnapshot {
        let inner = self.inner.lock().await;
        self.build_snapshot(&inner)
    }

    fn build_snapshot(&self, inner: &HubInner) -> HubStateSnapshot {
        let installed_agents: Vec<AgentKind> = [AgentKind::Hermes, AgentKind::Opencode, AgentKind::Agy]
            .into_iter()
            .filter(|a| self.paths.agent_binary(*a).is_some())
            .collect();
        let active_agent = inner.prefs.active_agent;
        let profiles = list_agy_profiles(&self.paths, &inner.prefs);
        let active_email = inner
            .prefs
            .agy_profile_emails
            .get(&inner.prefs.active_agy_profile)
            .cloned();

        HubStateSnapshot {
            active_agent,
            agent_installed: self.paths.agent_binary(active_agent).is_some(),
            installed_agents,
            ready: inner.ready,
            busy: inner.busy,
            starting: inner.starting,
            needs_login: inner.needs_login,
            agent_name: inner.agent_name.clone(),
            agent_version: inner.agent_version.clone(),
            active_profile: inner.prefs.active_agy_profile.clone(),
            active_email,
            profiles,
            session_id: inner.session_id.clone(),
            cwd: inner.cwd.clone(),
            title: inner.title.clone(),
            messages: inner.messages.clone(),
            sessions: inner.sessions.clone(),
            config_options: inner.config_options.clone(),
            available_commands: inner.available_commands.clone(),
            context_usage: inner.context_usage.clone(),
            auto_approve: inner.prefs.auto_approve,
            pending_permissions: inner.pending_permissions.values().cloned().collect(),
            last_error: inner.last_error.clone(),
        }
    }

    pub async fn broadcast_state(&self) {
        let snap = self.snapshot().await;
        let _ = self.events.send(json!({
            "type": "state",
            "state": snap
        }));
    }

    fn build_agent_env(&self, cwd: &str) -> BTreeMap<String, String> {
        let mut env = BTreeMap::new();
        let path_val = format!(
            "{}:{}:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            self.paths.bin_dir.to_string_lossy(),
            self.paths.hermes_venv_dir.join("bin").to_string_lossy(),
        );
        env.insert("PATH".to_string(), path_val);
        env.insert("HOME".to_string(), self.paths.home_dir.to_string_lossy().to_string());
        env.insert("PWD".to_string(), cwd.to_string());
        env.insert("TERM".to_string(), "xterm-256color".to_string());
        env.insert("LANG".to_string(), "C.UTF-8".to_string());
        env.insert("NO_COLOR".to_string(), "1".to_string());
        env.insert("GODEBUG".to_string(), "netdns=cgo".to_string());
        env.insert("AGY_AUTO_UPDATE".to_string(), "0".to_string());

        let store = load_providers(&self.paths);
        for (k, v) in collect_provider_env(&store) {
            env.insert(k, v);
        }
        env
    }

    pub async fn stop_process(&self) {
        let old = {
            let mut inner = self.inner.lock().await;
            inner.ready = false;
            inner.starting = false;
            inner.busy = false;
            inner.pending_permissions.clear();
            inner.proc.take()
        };
        if let Some(mut rp) = old {
            let _ = rp.child.kill().await;
            let _ = rp.child.wait().await;
        }
        let mut pending = self.pending_rpc.lock().await;
        for (_, tx) in pending.drain() {
            let _ = tx.send(Err("ACP process stopped".to_string()));
        }
    }

    pub async fn ensure_started(self: &Arc<Self>) -> Result<(), String> {
        let _guard = self.op_lock.lock().await;
        self.ensure_started_locked().await
    }

    async fn ensure_started_locked(self: &Arc<Self>) -> Result<(), String> {
        let mut needs_login_broadcast = false;
        let start_info: Result<(AgentKind, String), String> = {
            let mut guard = self.inner.lock().await;
            let inner = &mut *guard;
            let active_agent = inner.prefs.active_agent;
            let is_ready = inner.ready;
            if let Some(rp) = inner.proc.as_mut() {
                if rp.agent == active_agent
                    && rp.child.try_wait().ok().flatten().is_none()
                    && is_ready
                {
                    return Ok(());
                }
            }
            if active_agent == AgentKind::Agy && !has_agy_token(&self.paths.agy_live_auth_dir()) {
                let slot = self.paths.agy_profile_auth_dir(&inner.prefs.active_agy_profile);
                if has_agy_token(&slot) {
                    let _ = copy_agy_auth_bundle(&slot, &self.paths.agy_live_auth_dir());
                    inner.needs_login = false;
                    inner.starting = true;
                    inner.last_error = None;
                    Ok((active_agent, inner.cwd.clone()))
                } else {
                    inner.needs_login = true;
                    inner.ready = false;
                    inner.starting = false;
                    needs_login_broadcast = true;
                    Err("Antigravity account sign-in required".to_string())
                }
            } else {
                inner.needs_login = false;
                inner.starting = true;
                inner.last_error = None;
                Ok((active_agent, inner.cwd.clone()))
            }
        };
        if needs_login_broadcast {
            self.broadcast_state().await;
        }
        let (agent, cwd) = start_info?;
        self.broadcast_state().await;

        self.stop_process().await;
        {
            let mut inner = self.inner.lock().await;
            inner.starting = true;
        }

        let Some(bin) = self.paths.agent_binary(agent) else {
            let msg = format!("{} is not installed yet. Install it in Settings -> Container & Tools.", agent.display_name());
            {
                let mut inner = self.inner.lock().await;
                inner.starting = false;
                inner.ready = false;
                inner.last_error = Some(msg.clone());
            }
            self.broadcast_state().await;
            return Err(msg);
        };

        let effective_cwd = if Path::new(&cwd).is_dir() {
            cwd
        } else {
            self.paths.default_workspace().to_string_lossy().to_string()
        };

        let mut cmd = Command::new(&bin);
        cmd.arg("acp")
            .current_dir(&effective_cwd)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true);
        for (k, v) in self.build_agent_env(&effective_cwd) {
            cmd.env(k, v);
        }

        let mut child = match cmd.spawn() {
            Ok(c) => c,
            Err(e) => {
                let msg = format!("Failed to launch {} acp: {e}", agent.as_str());
                let mut inner = self.inner.lock().await;
                inner.starting = false;
                inner.ready = false;
                inner.last_error = Some(msg.clone());
                drop(inner);
                self.broadcast_state().await;
                return Err(msg);
            }
        };

        let Some(stdin) = child.stdin.take() else {
            let _ = child.kill().await;
            return Err("Missing child stdin".to_string());
        };
        let Some(stdout) = child.stdout.take() else {
            let _ = child.kill().await;
            return Err("Missing child stdout".to_string());
        };
        let stderr = child.stderr.take();

        let stdin_arc = Arc::new(Mutex::new(stdin));
        let my_gen = {
            let mut inner = self.inner.lock().await;
            inner.proc_gen = inner.proc_gen.wrapping_add(1);
            let gen = inner.proc_gen;
            inner.proc = Some(RunningProcess {
                gen,
                agent,
                child,
                stdin: stdin_arc.clone(),
            });
            inner.cwd = effective_cwd;
            gen
        };

        let hub_out = Arc::clone(self);
        tokio::spawn(async move {
            let mut lines = BufReader::new(stdout).lines();
            while let Ok(Some(line)) = lines.next_line().await {
                let trimmed = line.trim();
                if !trimmed.starts_with('{') {
                    continue;
                }
                if let Ok(val) = serde_json::from_str::<Value>(trimmed) {
                    hub_out.handle_incoming_json(val).await;
                }
            }
            let still_current = {
                let mut inner = hub_out.inner.lock().await;
                if inner.proc.as_ref().map(|p| p.gen) == Some(my_gen) {
                    inner.ready = false;
                    inner.busy = false;
                    inner.starting = false;
                    inner.proc = None;
                    true
                } else {
                    false
                }
            };
            if still_current {
                let mut pending = hub_out.pending_rpc.lock().await;
                for (_, tx) in pending.drain() {
                    let _ = tx.send(Err("ACP process exited".to_string()));
                }
                drop(pending);
                hub_out.broadcast_state().await;
            }
        });

        if let Some(err_stream) = stderr {
            let hub_err = Arc::clone(self);
            tokio::spawn(async move {
                let mut lines = BufReader::new(err_stream).lines();
                while let Ok(Some(line)) = lines.next_line().await {
                    let t = line.trim();
                    if !t.is_empty() {
                        tracing::debug!("[{} stderr] {}", agent.as_str(), t);
                        if t.contains("Error") || t.contains("panic") || t.contains("Traceback") {
                            let mut inner = hub_err.inner.lock().await;
                            if !inner.ready {
                                inner.last_error = Some(t.chars().take(240).collect());
                            }
                        }
                    }
                }
            });
        }

        let init_res = self
            .send_rpc(
                "initialize",
                json!({
                    "protocolVersion": 1,
                    "clientCapabilities": {},
                    "clientInfo": {
                        "name": "sevensins",
                        "version": crate::config::DAEMON_VERSION
                    }
                }),
                Duration::from_secs(30),
            )
            .await;

        match init_res {
            Ok(res) => {
                let agent_info = res.get("agentInfo");
                let name = agent_info
                    .and_then(|i| i.get("title").or_else(|| i.get("name")))
                    .and_then(|v| v.as_str())
                    .unwrap_or_else(|| agent.display_name())
                    .to_string();
                let ver = agent_info
                    .and_then(|i| i.get("version"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                let need_email = {
                    let mut inner = self.inner.lock().await;
                    inner.ready = true;
                    inner.starting = false;
                    inner.agent_name = name;
                    inner.agent_version = ver;
                    inner.last_error = None;
                    agent == AgentKind::Agy
                        && !inner
                            .prefs
                            .agy_profile_emails
                            .contains_key(&inner.prefs.active_agy_profile)
                };
                self.broadcast_state().await;
                if need_email {
                    let hub_bg = Arc::clone(self);
                    tokio::spawn(async move {
                        let _ = hub_bg.refresh_agy_email().await;
                    });
                }
                Ok(())
            }
            Err(e) => {
                self.stop_process().await;
                {
                    let mut inner = self.inner.lock().await;
                    inner.starting = false;
                    inner.ready = false;
                    inner.last_error = Some(e.clone());
                }
                self.broadcast_state().await;
                Err(e)
            }
        }
    }

    async fn write_json_line(&self, payload: &Value) -> Result<(), String> {
        let stdin_arc = {
            let inner = self.inner.lock().await;
            inner
                .proc
                .as_ref()
                .map(|p| Arc::clone(&p.stdin))
                .ok_or_else(|| "ACP process is not running".to_string())?
        };
        let mut line = serde_json::to_string(payload).map_err(|e| e.to_string())?;
        line.push('\n');
        let mut stdin = stdin_arc.lock().await;
        stdin
            .write_all(line.as_bytes())
            .await
            .map_err(|e| format!("ACP write failed: {e}"))?;
        stdin
            .flush()
            .await
            .map_err(|e| format!("ACP flush failed: {e}"))?;
        Ok(())
    }

    async fn send_rpc(&self, method: &str, params: Value, timeout: Duration) -> Result<Value, String> {
        let id = self.rpc_seq.fetch_add(1, Ordering::Relaxed);
        let (tx, rx) = oneshot::channel();
        {
            self.pending_rpc.lock().await.insert(id, tx);
        }
        let payload = json!({
            "jsonrpc": "2.0",
            "id": id,
            "method": method,
            "params": params
        });
        if let Err(e) = self.write_json_line(&payload).await {
            self.pending_rpc.lock().await.remove(&id);
            return Err(e);
        }
        match tokio::time::timeout(timeout, rx).await {
            Ok(Ok(res)) => res,
            Ok(Err(_)) => {
                self.pending_rpc.lock().await.remove(&id);
                Err(format!("RPC {method} channel closed"))
            }
            Err(_) => {
                self.pending_rpc.lock().await.remove(&id);
                Err(format!("RPC {method} timed out"))
            }
        }
    }

    async fn handle_incoming_json(&self, val: Value) {
        let has_id = val.get("id").is_some() && !val.get("id").map(|v| v.is_null()).unwrap_or(true);
        let method = val.get("method").and_then(|v| v.as_str()).map(|s| s.to_string());

        if has_id && method.is_none() {
            if let Some(id) = val.get("id").and_then(|v| v.as_u64()) {
                if let Some(tx) = self.pending_rpc.lock().await.remove(&id) {
                    if let Some(err) = val.get("error").filter(|e| !e.is_null()) {
                        let msg = err
                            .get("message")
                            .and_then(|v| v.as_str())
                            .unwrap_or("ACP error")
                            .to_string();
                        let _ = tx.send(Err(msg));
                    } else {
                        let _ = tx.send(Ok(val.get("result").cloned().unwrap_or(Value::Null)));
                    }
                }
            }
            return;
        }

        if has_id {
            let rpc_id = val.get("id").cloned().unwrap_or(Value::Null);
            if method.as_deref() == Some("session/request_permission") {
                self.handle_permission_request(rpc_id, val.get("params").cloned().unwrap_or(Value::Null))
                    .await;
            } else {
                let _ = self
                    .write_json_line(&json!({
                        "jsonrpc": "2.0",
                        "id": rpc_id,
                        "error": { "code": -32601, "message": "Method not supported" }
                    }))
                    .await;
            }
            return;
        }

        if method.as_deref() == Some("session/update") {
            if let Some(params) = val.get("params") {
                if let Some(update) = params.get("update") {
                    self.apply_session_update(update).await;
                }
            }
        }
    }

    async fn handle_permission_request(&self, rpc_id: Value, params: Value) {
        let session_id = params
            .get("sessionId")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let tool_call = params.get("toolCall");
        let tool_title = tool_call
            .and_then(|t| t.get("title"))
            .and_then(|v| v.as_str())
            .unwrap_or("Tool permission")
            .to_string();
        let tool_name = tool_call
            .and_then(|t| t.get("kind").or_else(|| t.get("name")))
            .and_then(|v| v.as_str())
            .unwrap_or("tool")
            .to_string();
        let tool_detail = tool_call
            .and_then(|t| t.get("rawInput"))
            .map(|v| {
                if let Some(s) = v.as_str() {
                    s.to_string()
                } else {
                    serde_json::to_string_pretty(v).unwrap_or_default()
                }
            })
            .unwrap_or_default();

        let mut options = Vec::new();
        if let Some(arr) = params.get("options").and_then(|v| v.as_array()) {
            for item in arr {
                let option_id = item
                    .get("optionId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                let name = item
                    .get("name")
                    .and_then(|v| v.as_str())
                    .unwrap_or(&option_id)
                    .to_string();
                let kind = item
                    .get("kind")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                if !option_id.is_empty() {
                    options.push(PermissionOption {
                        option_id,
                        name,
                        kind,
                    });
                }
            }
        }

        let auto_approve = self.inner.lock().await.prefs.auto_approve;
        if auto_approve {
            if let Some(allow) = options
                .iter()
                .find(|o| o.kind.starts_with("allow") || o.option_id.contains("allow"))
                .or_else(|| options.first())
            {
                let _ = self
                    .write_json_line(&json!({
                        "jsonrpc": "2.0",
                        "id": rpc_id,
                        "result": {
                            "outcome": {
                                "outcome": "selected",
                                "optionId": allow.option_id
                            }
                        }
                    }))
                    .await;
                return;
            }
        }

        let rpc_id_str = match &rpc_id {
            Value::String(s) => s.clone(),
            other => other.to_string(),
        };
        let req = PendingPermission {
            rpc_id,
            rpc_id_str: rpc_id_str.clone(),
            session_id,
            tool_title,
            tool_name,
            tool_detail,
            options,
            created_at: chrono::Utc::now().timestamp_millis(),
        };
        {
            self.inner
                .lock()
                .await
                .pending_permissions
                .insert(rpc_id_str, req.clone());
        }
        let _ = self.events.send(json!({
            "type": "permission_request",
            "request": req
        }));
    }

    pub async fn resolve_permission(
        &self,
        rpc_id_str: &str,
        option_id: &str,
        enable_auto_approve: bool,
    ) -> Result<(), String> {
        let req = {
            let mut inner = self.inner.lock().await;
            if enable_auto_approve {
                inner.prefs.auto_approve = true;
                let _ = save_daemon_prefs(&self.paths, &inner.prefs);
            }
            inner.pending_permissions.remove(rpc_id_str)
        };
        let Some(req) = req else {
            return Err("Permission request not found".to_string());
        };
        self.write_json_line(&json!({
            "jsonrpc": "2.0",
            "id": req.rpc_id,
            "result": {
                "outcome": {
                    "outcome": "selected",
                    "optionId": option_id
                }
            }
        }))
        .await?;
        let _ = self.events.send(json!({
            "type": "permission_resolved",
            "rpc_id": rpc_id_str
        }));
        Ok(())
    }

    async fn apply_session_update(&self, update: &Value) {
        let kind = update
            .get("sessionUpdate")
            .and_then(|v| v.as_str())
            .unwrap_or("");
        let mut inner = self.inner.lock().await;
        let replaying = inner.replaying;

        match kind {
            "config_option_update" => {
                if let Some(opts) = self.extract_config_options_filtered(update) {
                    inner.config_options = opts;
                }
            }
            "current_mode_update" => {
                if let Some(mode_id) = update
                    .get("currentModeId")
                    .or_else(|| update.get("modeId"))
                    .and_then(|v| v.as_str())
                {
                    update_config_option_value(&mut inner.config_options, "mode", mode_id);
                }
            }
            "available_commands_update" => {
                if let Some(cmds) = update.get("availableCommands").and_then(|v| v.as_array()) {
                    inner.available_commands = cmds.clone();
                }
            }
            "session_info_update" => {
                if let Some(title) = update.get("title").and_then(|v| v.as_str()) {
                    if !title.is_empty() {
                        inner.title = title.to_string();
                    }
                }
            }
            "usage_update" => {
                let used = update.get("used").and_then(|v| v.as_u64()).unwrap_or(0);
                let size = update.get("size").and_then(|v| v.as_u64()).unwrap_or(0);
                if size > 0 {
                    inner.context_usage = Some(ContextUsage { used, size });
                }
            }
            "user_message_chunk" => {
                if replaying {
                    let chunk_text = update
                        .get("content")
                        .and_then(|c| c.get("text"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    if !chunk_text.is_empty() {
                        let append_existing = inner
                            .messages
                            .last()
                            .map(|m| m.role == "USER")
                            .unwrap_or(false);
                        if append_existing {
                            if let Some(last) = inner.messages.last_mut() {
                                last.text.push_str(chunk_text);
                            }
                        } else {
                            inner.messages.push(ChatMessage {
                                id: format!("u-{}", uuid::Uuid::new_v4()),
                                role: "USER".to_string(),
                                text: chunk_text.to_string(),
                                thought: String::new(),
                                attachments: Vec::new(),
                                tools: Vec::new(),
                                plan: Vec::new(),
                                streaming: false,
                                timestamp: chrono::Utc::now().timestamp_millis(),
                                error: None,
                            });
                        }
                    }
                }
            }
            "agent_message_chunk" => {
                let chunk = update
                    .get("content")
                    .and_then(|c| c.get("text"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                if !chunk.is_empty() {
                    let msg = get_or_create_assistant(&mut inner.messages, !replaying);
                    msg.text.push_str(chunk);
                }
            }
            "agent_thought_chunk" => {
                let chunk = update
                    .get("content")
                    .and_then(|c| c.get("text"))
                    .and_then(|v| v.as_str())
                    .unwrap_or("");
                if !chunk.is_empty() {
                    let msg = get_or_create_assistant(&mut inner.messages, !replaying);
                    msg.thought.push_str(chunk);
                }
            }
            "tool_call" | "tool_call_update" => {
                let tid = update
                    .get("toolCallId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                if !tid.is_empty() {
                    let msg = get_or_create_assistant(&mut inner.messages, !replaying);
                    let title = update
                        .get("title")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string();
                    let status = update
                        .get("status")
                        .and_then(|v| v.as_str())
                        .unwrap_or("in_progress")
                        .to_string();
                    let tkind = update
                        .get("kind")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string();
                    let raw_input = update
                        .get("rawInput")
                        .map(|v| {
                            if let Some(s) = v.as_str() {
                                s.to_string()
                            } else {
                                serde_json::to_string_pretty(v).unwrap_or_default()
                            }
                        })
                        .unwrap_or_default();
                    let raw_output = extract_tool_output(update);

                    if let Some(existing) = msg.tools.iter_mut().find(|t| t.tool_call_id == tid) {
                        if !title.is_empty() {
                            existing.title = title;
                        }
                        if !status.is_empty() {
                            existing.status = status;
                        }
                        if !tkind.is_empty() {
                            existing.kind = tkind;
                        }
                        if !raw_input.is_empty() {
                            existing.raw_input = raw_input;
                        }
                        if !raw_output.is_empty() {
                            existing.raw_output = raw_output;
                        }
                    } else {
                        msg.tools.push(ToolCallState {
                            tool_call_id: tid,
                            name: if tkind.is_empty() { "tool".to_string() } else { tkind.clone() },
                            title: if title.is_empty() { "Running tool".to_string() } else { title },
                            status,
                            kind: tkind,
                            raw_input,
                            raw_output,
                        });
                    }
                }
            }
            "plan" => {
                if let Some(entries) = update.get("entries").and_then(|v| v.as_array()) {
                    let msg = get_or_create_assistant(&mut inner.messages, !replaying);
                    msg.plan = entries
                        .iter()
                        .map(|e| PlanEntry {
                            content: e
                                .get("content")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string(),
                            status: e
                                .get("status")
                                .and_then(|v| v.as_str())
                                .unwrap_or("pending")
                                .to_string(),
                            priority: e
                                .get("priority")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string(),
                        })
                        .collect();
                }
            }
            _ => {}
        }

        drop(inner);
        if !replaying {
            let _ = self.events.send(json!({
                "type": "update",
                "update": update
            }));
        }
    }

    fn extract_config_options_filtered(&self, res: &Value) -> Option<Vec<Value>> {
        let opts = extract_config_options(res)?;
        let store = load_providers(&self.paths);
        let allowed = configured_model_names(&store);
        Some(filter_model_options(opts, &allowed))
    }

    async fn delete_draft_session(&self, session_id: &str) {
        let _ = self
            .send_rpc(
                "session/delete",
                json!({ "sessionId": session_id }),
                Duration::from_secs(15),
            )
            .await;
    }

    async fn prepare_opencode_preview(self: &Arc<Self>) -> Result<(), String> {
        self.ensure_started().await?;
        let cwd = self.inner.lock().await.cwd.clone();
        let res = self
            .send_rpc(
                "session/new",
                json!({
                    "cwd": cwd,
                    "mcpServers": []
                }),
                Duration::from_secs(30),
            )
            .await?;
        let sid = res
            .get("sessionId")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let opts = self.extract_config_options_filtered(&res);
        if !sid.is_empty() {
            self.delete_draft_session(&sid).await;
        }
        {
            let mut inner = self.inner.lock().await;
            inner.session_id = None;
            inner.session_draft = false;
            inner.title.clear();
            inner.messages.clear();
            inner.context_usage = None;
            inner.pending_permissions.clear();
            inner.config_options = opts.unwrap_or_default();
        }
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn prepare_default_session(self: &Arc<Self>) -> Result<(), String> {
        let active_agent = self.inner.lock().await.prefs.active_agent;
        if active_agent == AgentKind::Opencode {
            self.prepare_opencode_preview().await
        } else {
            self.new_session(None).await.map(|_| ())
        }
    }

    pub async fn restart_agent_process(self: &Arc<Self>) -> Result<(), String> {
        let draft_id = {
            let inner = self.inner.lock().await;
            if inner.prefs.active_agent == AgentKind::Opencode && inner.session_draft {
                inner.session_id.clone()
            } else {
                None
            }
        };
        if let Some(sid) = draft_id {
            self.delete_draft_session(&sid).await;
        }
        self.stop_process().await;
        self.ensure_started().await?;
        self.prepare_default_session().await
    }

    pub async fn switch_agent(self: &Arc<Self>, target: AgentKind) -> Result<HubStateSnapshot, String> {
        let draft_id = {
            let inner = self.inner.lock().await;
            if inner.prefs.active_agent == AgentKind::Opencode && inner.session_draft {
                inner.session_id.clone()
            } else {
                None
            }
        };
        if let Some(sid) = draft_id {
            self.delete_draft_session(&sid).await;
        }
        {
            let mut inner = self.inner.lock().await;
            inner.prefs.active_agent = target;
            inner.agent_name = target.display_name().to_string();
            inner.agent_version.clear();
            inner.session_id = None;
            inner.session_draft = false;
            inner.title.clear();
            inner.messages.clear();
            inner.sessions.clear();
            inner.config_options.clear();
            inner.available_commands.clear();
            inner.context_usage = None;
            inner.last_error = None;
            let _ = save_daemon_prefs(&self.paths, &inner.prefs);
        }
        self.stop_process().await;
        if self.paths.agent_binary(target).is_some() {
            let _ = self.ensure_started().await;
            let _ = self.refresh_sessions().await;
            let _ = self.prepare_default_session().await;
        }
        self.broadcast_state().await;
        Ok(self.snapshot().await)
    }

    pub async fn new_session(self: &Arc<Self>, cwd_override: Option<String>) -> Result<String, String> {
        self.ensure_started().await?;
        let stale_draft = {
            let inner = self.inner.lock().await;
            if inner.prefs.active_agent == AgentKind::Opencode && inner.session_draft {
                inner.session_id.clone()
            } else {
                None
            }
        };
        if let Some(sid) = stale_draft {
            self.delete_draft_session(&sid).await;
            let mut inner = self.inner.lock().await;
            if inner.session_id.as_deref() == Some(sid.as_str()) {
                inner.session_id = None;
                inner.session_draft = false;
            }
        }
        let cwd = {
            let mut inner = self.inner.lock().await;
            if let Some(c) = cwd_override.filter(|s| Path::new(s).is_dir()) {
                inner.cwd = c.clone();
                inner.prefs.last_cwd = Some(c);
                let _ = save_daemon_prefs(&self.paths, &inner.prefs);
            }
            inner.cwd.clone()
        };

        let res = self
            .send_rpc(
                "session/new",
                json!({
                    "cwd": cwd,
                    "mcpServers": []
                }),
                Duration::from_secs(30),
            )
            .await?;

        let sid = res
            .get("sessionId")
            .and_then(|v| v.as_str())
            .ok_or_else(|| "Missing sessionId in session/new response".to_string())?
            .to_string();

        {
            let mut inner = self.inner.lock().await;
            inner.session_id = Some(sid.clone());
            inner.session_draft = true;
            inner.title.clear();
            inner.messages.clear();
            inner.context_usage = None;
            inner.pending_permissions.clear();
            if let Some(opts) = self.extract_config_options_filtered(&res) {
                inner.config_options = opts;
            }
        }
        self.broadcast_state().await;
        Ok(sid)
    }

    pub async fn refresh_sessions(self: &Arc<Self>) -> Result<Vec<SessionSummary>, String> {
        self.ensure_started().await?;
        let res = self
            .send_rpc("session/list", json!({}), Duration::from_secs(20))
            .await?;
        let (active_agent, current_session, current_draft, current_title) = {
            let inner = self.inner.lock().await;
            (
                inner.prefs.active_agent,
                inner.session_id.clone(),
                inner.session_draft,
                inner.title.clone(),
            )
        };
        let mut out = Vec::new();
        if let Some(arr) = res.get("sessions").and_then(|v| v.as_array()) {
            for item in arr {
                let sid = item
                    .get("sessionId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                if sid.is_empty() {
                    continue;
                }
                let mut title = item
                    .get("title")
                    .and_then(|v| v.as_str())
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or("Untitled")
                    .to_string();
                if active_agent == AgentKind::Opencode && is_draft_session_title(&title) {
                    let is_live_current = !current_draft
                        && current_session.as_deref() == Some(sid.as_str());
                    if !is_live_current {
                        continue;
                    }
                    title = if current_title.trim().is_empty() {
                        "Untitled".to_string()
                    } else {
                        current_title.clone()
                    };
                }
                let cwd = item
                    .get("cwd")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                let updated_at = parse_ts(item.get("updatedAt"));
                out.push(SessionSummary {
                    session_id: sid,
                    title,
                    cwd,
                    updated_at,
                });
            }
        }
        out.sort_by(|a, b| b.updated_at.cmp(&a.updated_at));
        {
            self.inner.lock().await.sessions = out.clone();
        }
        self.broadcast_state().await;
        Ok(out)
    }

    pub async fn load_session(
        self: &Arc<Self>,
        session_id: &str,
        cwd_opt: Option<String>,
    ) -> Result<(), String> {
        self.ensure_started().await?;
        let stale_draft = {
            let inner = self.inner.lock().await;
            if inner.prefs.active_agent == AgentKind::Opencode && inner.session_draft {
                inner
                    .session_id
                    .as_deref()
                    .filter(|sid| *sid != session_id)
                    .map(str::to_string)
            } else {
                None
            }
        };
        if let Some(sid) = stale_draft {
            self.delete_draft_session(&sid).await;
        }
        let cwd = {
            let mut inner = self.inner.lock().await;
            inner.replaying = true;
            inner.messages.clear();
            inner.pending_permissions.clear();
            inner.context_usage = None;
            let chosen = cwd_opt
                .filter(|c| Path::new(c).is_dir())
                .unwrap_or_else(|| inner.cwd.clone());
            inner.cwd = chosen.clone();
            chosen
        };

        let res = self
            .send_rpc(
                "session/load",
                json!({
                    "sessionId": session_id,
                    "cwd": cwd,
                    "mcpServers": []
                }),
                Duration::from_secs(45),
            )
            .await;

        {
            let mut inner = self.inner.lock().await;
            inner.replaying = false;
            if let Ok(ref ok_val) = res {
                inner.session_id = Some(session_id.to_string());
                inner.session_draft = false;
                if let Some(opts) = self.extract_config_options_filtered(ok_val) {
                    inner.config_options = opts;
                }
                if let Some(found) = inner.sessions.iter().find(|s| s.session_id == session_id) {
                    inner.title = found.title.clone();
                }
            }
        }
        self.broadcast_state().await;
        res.map(|_| ())
    }

    pub async fn delete_session(self: &Arc<Self>, session_id: &str) -> Result<(), String> {
        let active_agent = self.inner.lock().await.prefs.active_agent;
        let close_method = if active_agent == AgentKind::Opencode {
            "session/delete"
        } else {
            "session/close"
        };
        let _ = self
            .send_rpc(
                close_method,
                json!({ "sessionId": session_id }),
                Duration::from_secs(10),
            )
            .await;

        if active_agent == AgentKind::Agy {
            if let Some(bin) = self.paths.agent_binary(AgentKind::Agy) {
                let _ = Command::new(bin)
                    .args(["conversations", "clean", "-y", "--", session_id])
                    .envs(self.build_agent_env(&self.paths.home_dir.to_string_lossy()))
                    .output()
                    .await;
            }
        }

        let was_current = {
            let mut inner = self.inner.lock().await;
            inner.sessions.retain(|s| s.session_id != session_id);
            let was = inner.session_id.as_deref() == Some(session_id);
            if was {
                inner.session_id = None;
                inner.session_draft = false;
            }
            was
        };
        if was_current {
            let _ = self.prepare_default_session().await;
        } else {
            self.broadcast_state().await;
        }
        Ok(())
    }

    pub async fn set_config_option(
        self: &Arc<Self>,
        config_id: &str,
        value: &str,
    ) -> Result<(), String> {
        self.ensure_started().await?;
        let existing_sid = self.inner.lock().await.session_id.clone();
        let sid = match existing_sid {
            Some(s) => s,
            None => self.new_session(None).await?,
        };
        let primary = self
            .send_rpc(
                "session/set_config_option",
                json!({
                    "sessionId": sid,
                    "configId": config_id,
                    "value": value
                }),
                Duration::from_secs(20),
            )
            .await;

        match primary {
            Ok(res) => {
                let mut inner = self.inner.lock().await;
                if let Some(opts) = self.extract_config_options_filtered(&res) {
                    inner.config_options = opts;
                } else {
                    update_config_option_value(&mut inner.config_options, config_id, value);
                }
            }
            Err(primary_err) => {
                let fallback = match config_id {
                    "model" => Some(
                        self.send_rpc(
                            "session/set_model",
                            json!({
                                "sessionId": sid,
                                "modelId": value
                            }),
                            Duration::from_secs(20),
                        )
                        .await,
                    ),
                    "mode" => Some(
                        self.send_rpc(
                            "session/set_mode",
                            json!({
                                "sessionId": sid,
                                "modeId": value
                            }),
                            Duration::from_secs(20),
                        )
                        .await,
                    ),
                    _ => None,
                };
                match fallback {
                    Some(Ok(res)) => {
                        let mut inner = self.inner.lock().await;
                        if let Some(opts) = self.extract_config_options_filtered(&res) {
                            inner.config_options = opts;
                        } else {
                            update_config_option_value(&mut inner.config_options, config_id, value);
                        }
                    }
                    _ => return Err(primary_err),
                }
            }
        }
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn set_auto_approve(&self, enabled: bool) {
        let mut inner = self.inner.lock().await;
        inner.prefs.auto_approve = enabled;
        let _ = save_daemon_prefs(&self.paths, &inner.prefs);
        drop(inner);
        self.broadcast_state().await;
    }

    pub async fn send_prompt(
        self: &Arc<Self>,
        text: String,
        attachments: Vec<AttachmentRef>,
    ) -> Result<(), String> {
        self.ensure_started().await?;
        let existing_sid = self.inner.lock().await.session_id.clone();
        let sid = match existing_sid {
            Some(s) => s,
            None => self.new_session(None).await?,
        };

        {
            let mut inner = self.inner.lock().await;
            if inner.busy {
                return Err("Agent is already busy".to_string());
            }
            inner.busy = true;
            inner.session_draft = false;
            inner.last_error = None;
            inner.messages.push(ChatMessage {
                id: format!("u-{}", uuid::Uuid::new_v4()),
                role: "USER".to_string(),
                text: text.clone(),
                thought: String::new(),
                attachments: attachments.clone(),
                tools: Vec::new(),
                plan: Vec::new(),
                streaming: false,
                timestamp: chrono::Utc::now().timestamp_millis(),
                error: None,
            });
            if inner.title.is_empty() {
                inner.title = text.chars().take(48).collect();
            }
        }
        let _ = self.events.send(json!({ "type": "turn_start" }));
        self.broadcast_state().await;

        let prompt_blocks = build_prompt_blocks(&text, &attachments);
        let hub = Arc::clone(self);
        tokio::spawn(async move {
            let res = hub
                .send_rpc(
                    "session/prompt",
                    json!({
                        "sessionId": sid,
                        "prompt": prompt_blocks
                    }),
                    Duration::from_secs(30 * 60),
                )
                .await;
            {
                let mut inner = hub.inner.lock().await;
                inner.busy = false;
                if let Some(last) = inner.messages.last_mut() {
                    if last.role == "ASSISTANT" {
                        last.streaming = false;
                        if let Err(ref e) = res {
                            last.error = Some(e.clone());
                        }
                    } else if let Err(ref e) = res {
                        inner.last_error = Some(e.clone());
                    }
                }
            }
            let _ = hub.events.send(json!({
                "type": "turn_end",
                "error": res.err()
            }));
            hub.broadcast_state().await;
        });

        Ok(())
    }

    pub async fn cancel_turn(&self) -> Result<(), String> {
        let sid = self.inner.lock().await.session_id.clone();
        if let Some(sid) = sid {
            let _ = self
                .write_json_line(&json!({
                    "jsonrpc": "2.0",
                    "method": "session/cancel",
                    "params": { "sessionId": sid }
                }))
                .await;
        }
        Ok(())
    }

    pub async fn switch_agy_profile(self: &Arc<Self>, profile_id: &str) -> Result<(), String> {
        let is_agy = {
            let mut inner = self.inner.lock().await;
            switch_agy_profile(&self.paths, &mut inner.prefs, profile_id)
                .map_err(|e| e.to_string())?;
            let _ = save_daemon_prefs(&self.paths, &inner.prefs);
            inner.prefs.active_agent == AgentKind::Agy
        };
        if is_agy {
            self.stop_process().await;
            let _ = self.ensure_started().await;
            let _ = self.refresh_sessions().await;
            let _ = self.new_session(None).await;
        }
        let missing_email = {
            let inner = self.inner.lock().await;
            !inner
                .prefs
                .agy_profile_emails
                .contains_key(&inner.prefs.active_agy_profile)
        };
        if missing_email {
            let _ = self.refresh_agy_email().await;
        }
        self.broadcast_state().await;
        Ok(())
    }

    pub async fn logout_agy_profile(self: &Arc<Self>, profile_id: &str) {
        let is_agy = {
            let mut inner = self.inner.lock().await;
            logout_agy_profile(&self.paths, &mut inner.prefs, profile_id);
            let _ = save_daemon_prefs(&self.paths, &inner.prefs);
            inner.prefs.active_agent == AgentKind::Agy
        };
        if is_agy {
            self.stop_process().await;
        }
        self.broadcast_state().await;
    }

    pub async fn refresh_agy_email(self: &Arc<Self>) -> Option<String> {
        let bin = self.paths.agent_binary(AgentKind::Agy)?;
        let out = tokio::time::timeout(
            Duration::from_secs(15),
            Command::new(bin)
                .args(["login", "--status"])
                .envs(self.build_agent_env(&self.paths.home_dir.to_string_lossy()))
                .output(),
        )
        .await
        .ok()?
        .ok()?;
        let combined = format!(
            "{}\n{}",
            String::from_utf8_lossy(&out.stdout),
            String::from_utf8_lossy(&out.stderr)
        );
        let email = parse_signed_in_email(&combined)?;
        {
            let mut inner = self.inner.lock().await;
            let active = inner.prefs.active_agy_profile.clone();
            inner.prefs.agy_profile_emails.insert(active, email.clone());
            let _ = save_daemon_prefs(&self.paths, &inner.prefs);
        }
        self.broadcast_state().await;
        Some(email)
    }

    pub async fn export_agy_vault_zip(self: &Arc<Self>) -> Result<(Vec<u8>, usize), String> {
        let missing_email = {
            let inner = self.inner.lock().await;
            !inner
                .prefs
                .agy_profile_emails
                .contains_key(&inner.prefs.active_agy_profile)
        };
        if missing_email {
            let _ = self.refresh_agy_email().await;
        }
        let prefs = self.inner.lock().await.prefs.clone();
        export_agy_vault_zip(&self.paths, &prefs)
    }

    pub async fn import_agy_vault_zip(self: &Arc<Self>, zip_bytes: &[u8]) -> Result<usize, String> {
        let (count, is_agy) = {
            let mut inner = self.inner.lock().await;
            let count = import_agy_vault_zip(&self.paths, &mut inner.prefs, zip_bytes)?;
            let _ = save_daemon_prefs(&self.paths, &inner.prefs);
            (count, inner.prefs.active_agent == AgentKind::Agy)
        };
        if is_agy {
            self.stop_process().await;
            let _ = self.ensure_started().await;
            let _ = self.refresh_sessions().await;
        }
        let _ = self.refresh_agy_email().await;
        self.broadcast_state().await;
        Ok(count)
    }

    pub async fn agy_quota(self: &Arc<Self>) -> Value {
        let Some(bin) = self.paths.agent_binary(AgentKind::Agy) else {
            return json!({ "error": "Antigravity CLI is not installed" });
        };
        let mut active_email = {
            let inner = self.inner.lock().await;
            inner
                .prefs
                .agy_profile_emails
                .get(&inner.prefs.active_agy_profile)
                .cloned()
        };
        if active_email.is_none() {
            active_email = self.refresh_agy_email().await;
        }
        let out = tokio::time::timeout(
            Duration::from_secs(20),
            Command::new(bin)
                .args(["usage", "--json"])
                .envs(self.build_agent_env(&self.paths.home_dir.to_string_lossy()))
                .output(),
        )
        .await;
        match out {
            Ok(Ok(o)) => {
                let raw = String::from_utf8_lossy(&o.stdout);
                if let Some(idx) = raw.find('{') {
                    if let Ok(mut parsed) = serde_json::from_str::<Value>(&raw[idx..]) {
                        if let (Some(email), Some(obj)) = (active_email, parsed.as_object_mut()) {
                            obj.entry("email".to_string()).or_insert(Value::String(email));
                        }
                        return parsed;
                    }
                }
                let err = String::from_utf8_lossy(&o.stderr).trim().to_string();
                json!({ "error": if err.is_empty() { "Failed to parse agy usage".to_string() } else { err } })
            }
            _ => json!({ "error": "agy usage timed out" }),
        }
    }

    pub async fn oauth_state(&self) -> OAuthLoginState {
        self.oauth.lock().await.state.clone()
    }

    pub async fn start_agy_oauth(self: &Arc<Self>, profile_id: String) -> Result<OAuthLoginState, String> {
        if !crate::providers::AGY_PROFILE_IDS.contains(&profile_id.as_str()) {
            return Err(format!("Invalid profile id: {profile_id}"));
        }
        self.cancel_agy_oauth().await;
        let bin = self
            .paths
            .agent_binary(AgentKind::Agy)
            .ok_or_else(|| "Antigravity CLI is not installed".to_string())?;
        let profile_home = self.paths.agy_profile_home(&profile_id);
        fs::create_dir_all(&profile_home).map_err(|e| e.to_string())?;

        let mut env = self.build_agent_env(&profile_home.to_string_lossy());
        env.insert("HOME".to_string(), profile_home.to_string_lossy().to_string());

        let mut child = Command::new(bin)
            .args(["login", "--no-browser"])
            .current_dir(&profile_home)
            .envs(env)
            .stdin(Stdio::piped())
            .stdout(Stdio::piped())
            .stderr(Stdio::piped())
            .kill_on_drop(true)
            .spawn()
            .map_err(|e| format!("Failed to launch agy login: {e}"))?;

        let stdin = child.stdin.take();
        let stdout = child.stdout.take();
        let stderr = child.stderr.take();

        {
            let mut oa = self.oauth.lock().await;
            oa.child = Some(child);
            oa.stdin = stdin;
            oa.state = OAuthLoginState {
                active: true,
                profile_id: profile_id.clone(),
                auth_url: None,
                status_message: "Generating Google OAuth login link...".to_string(),
                verifying: false,
                error: None,
            };
        }

        let hub = Arc::clone(self);
        let pid_clone = profile_id.clone();
        tokio::spawn(async move {
            let hub_out = Arc::clone(&hub);
            let out_task = tokio::spawn(async move {
                let mut lines_out = Vec::new();
                if let Some(out) = stdout {
                    let mut lines = BufReader::new(out).lines();
                    while let Ok(Some(line)) = lines.next_line().await {
                        let trimmed = line.trim().to_string();
                        if let Some(url) = extract_https_url(&trimmed) {
                            let mut oa = hub_out.oauth.lock().await;
                            if oa.state.auth_url.is_none() {
                                oa.state.auth_url = Some(url);
                                oa.state.status_message =
                                    "Open the link in browser, sign in, then paste the code below.".to_string();
                            }
                        }
                        lines_out.push(trimmed);
                    }
                }
                lines_out
            });

            let hub_err = Arc::clone(&hub);
            let err_task = tokio::spawn(async move {
                let mut lines_err = Vec::new();
                if let Some(err) = stderr {
                    let mut lines = BufReader::new(err).lines();
                    while let Ok(Some(line)) = lines.next_line().await {
                        let trimmed = line.trim().to_string();
                        if let Some(url) = extract_https_url(&trimmed) {
                            let mut oa = hub_err.oauth.lock().await;
                            if oa.state.auth_url.is_none() {
                                oa.state.auth_url = Some(url);
                                oa.state.status_message =
                                    "Open the link in browser, sign in, then paste the code below.".to_string();
                            }
                        }
                        lines_err.push(trimmed);
                    }
                }
                lines_err
            });

            let mut combined = out_task.await.unwrap_or_default();
            combined.extend(err_task.await.unwrap_or_default());

            let child_opt = hub.oauth.lock().await.child.take();
            let exit_ok = if let Some(mut c) = child_opt {
                c.wait().await.map(|s| s.success()).unwrap_or(false)
            } else {
                false
            };

            let slot_dir = hub.paths.agy_profile_auth_dir(&pid_clone);
            if exit_ok && has_agy_token(&slot_dir) {
                let _ = copy_agy_auth_bundle(&slot_dir, &hub.paths.agy_live_auth_dir());
                let email = combined.iter().find_map(|l| extract_signed_in_email(l));
                {
                    let mut inner = hub.inner.lock().await;
                    inner.prefs.active_agy_profile = pid_clone.clone();
                    if let Some(em) = email {
                        inner.prefs.agy_profile_emails.insert(pid_clone.clone(), em);
                    }
                    let _ = save_daemon_prefs(&hub.paths, &inner.prefs);
                }
                {
                    let mut oa = hub.oauth.lock().await;
                    oa.state = OAuthLoginState::default();
                }
                if hub.inner.lock().await.prefs.active_agent == AgentKind::Agy {
                    let _ = hub.ensure_started().await;
                    let _ = hub.new_session(None).await;
                }
                hub.broadcast_state().await;
            } else {
                let mut oa = hub.oauth.lock().await;
                if oa.state.active {
                    oa.state.verifying = false;
                    oa.state.error = Some(
                        combined
                            .into_iter()
                            .rev()
                            .find(|s| !s.is_empty())
                            .unwrap_or_else(|| "OAuth sign-in failed".to_string()),
                    );
                }
            }
        });

        Ok(self.oauth_state().await)
    }

    pub async fn submit_agy_oauth_code(&self, code: &str) -> Result<(), String> {
        let clean = code.replace(['\r', '\n'], "").trim().to_string();
        if clean.is_empty() {
            return Err("Code is empty".to_string());
        }
        let mut oa = self.oauth.lock().await;
        let Some(stdin) = oa.stdin.as_mut() else {
            return Err("No active OAuth login session".to_string());
        };
        stdin
            .write_all(format!("{clean}\n").as_bytes())
            .await
            .map_err(|e| format!("Write failed: {e}"))?;
        stdin.flush().await.map_err(|e| e.to_string())?;
        oa.state.verifying = true;
        oa.state.status_message = "Verifying authorization code...".to_string();
        oa.state.error = None;
        Ok(())
    }

    pub async fn cancel_agy_oauth(&self) {
        let mut oa = self.oauth.lock().await;
        oa.stdin = None;
        if let Some(mut c) = oa.child.take() {
            let _ = c.kill().await;
            let _ = c.wait().await;
        }
        oa.state = OAuthLoginState::default();
    }
}

fn extract_config_options(res: &Value) -> Option<Vec<Value>> {
    let mut out: Vec<Value> = res
        .get("configOptions")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();

    let has_id = |list: &[Value], target: &str| {
        list.iter()
            .any(|item| item.get("id").and_then(|v| v.as_str()) == Some(target))
    };

    if !has_id(&out, "model") {
        if let Some(models_obj) = res.get("models").and_then(|v| v.as_object()) {
            let current = models_obj
                .get("currentModelId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let mut items = Vec::new();
            if let Some(arr) = models_obj.get("availableModels").and_then(|v| v.as_array()) {
                for m in arr {
                    let mid = m
                        .get("modelId")
                        .or_else(|| m.get("id"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    if mid.is_empty() {
                        continue;
                    }
                    let name = m
                        .get("name")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.is_empty())
                        .unwrap_or(mid);
                    let desc = m
                        .get("description")
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    items.push(json!({
                        "value": mid,
                        "name": name,
                        "description": desc
                    }));
                }
            }
            if !items.is_empty() {
                let effective = if current.is_empty() {
                    items[0]
                        .get("value")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string()
                } else {
                    current
                };
                out.insert(
                    0,
                    json!({
                        "id": "model",
                        "name": "Model",
                        "category": "model",
                        "currentValue": effective,
                        "options": items
                    }),
                );
            }
        }
    }

    if !has_id(&out, "mode") {
        if let Some(modes_obj) = res.get("modes").and_then(|v| v.as_object()) {
            let current = modes_obj
                .get("currentModeId")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let mut items = Vec::new();
            if let Some(arr) = modes_obj.get("availableModes").and_then(|v| v.as_array()) {
                for m in arr {
                    let mid = m
                        .get("id")
                        .or_else(|| m.get("modeId"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    if mid.is_empty() {
                        continue;
                    }
                    let name = m
                        .get("name")
                        .and_then(|v| v.as_str())
                        .filter(|s| !s.is_empty())
                        .unwrap_or(mid);
                    let desc = m
                        .get("description")
                        .and_then(|v| v.as_str())
                        .unwrap_or("");
                    items.push(json!({
                        "value": mid,
                        "name": name,
                        "description": desc
                    }));
                }
            }
            if !items.is_empty() {
                let effective = if current.is_empty() {
                    items[0]
                        .get("value")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string()
                } else {
                    current
                };
                out.push(json!({
                    "id": "mode",
                    "name": "Mode",
                    "category": "mode",
                    "currentValue": effective,
                    "options": items
                }));
            }
        }
    }

    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

fn update_config_option_value(options: &mut [Value], config_id: &str, value: &str) {
    for item in options.iter_mut() {
        if item.get("id").and_then(|v| v.as_str()) == Some(config_id) {
            if let Some(obj) = item.as_object_mut() {
                obj.insert("currentValue".to_string(), Value::String(value.to_string()));
            }
        }
    }
}

fn is_draft_session_title(title: &str) -> bool {
    title.trim_start().starts_with("New session - ")
}

fn insert_model_name(out: &mut HashMap<String, String>, prefix: &str, raw: &str) {
    let model = raw.trim();
    if !model.is_empty() {
        out.insert(format!("{prefix}/{model}"), model.to_string());
    }
}

fn configured_model_names(store: &ProvidersStore) -> HashMap<String, String> {
    let mut out = HashMap::new();
    for provider in store.providers.iter().filter(|p| p.enabled) {
        let prefix = opencode_provider_id(&provider.id);
        for model in &provider.models {
            insert_model_name(&mut out, &prefix, model);
        }
        insert_model_name(&mut out, &prefix, &provider.default_model);
    }
    out
}

fn filter_model_options(mut options: Vec<Value>, allowed: &HashMap<String, String>) -> Vec<Value> {
    if allowed.is_empty() {
        return options;
    }
    for item in options.iter_mut() {
        if item.get("id").and_then(|v| v.as_str()) != Some("model") {
            continue;
        }
        let (current, source) = {
            let Some(obj) = item.as_object() else {
                continue;
            };
            let current = obj
                .get("currentValue")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_string();
            let source = obj
                .get("options")
                .and_then(|v| v.as_array())
                .cloned()
                .unwrap_or_default();
            (current, source)
        };
        let mut filtered: Vec<Value> = Vec::new();
        for opt in &source {
            let val = opt.get("value").and_then(|v| v.as_str()).unwrap_or("");
            if let Some(label) = allowed.get(val) {
                let mut kept = opt.clone();
                if let Some(obj) = kept.as_object_mut() {
                    obj.insert("name".to_string(), Value::String(label.clone()));
                }
                filtered.push(kept);
            }
        }
        if filtered.is_empty() {
            continue;
        }
        let current_present = !current.is_empty()
            && filtered
                .iter()
                .any(|o| o.get("value").and_then(|v| v.as_str()) == Some(current.as_str()));
        if !current_present && !current.is_empty() {
            if let Some(cur_opt) = source
                .iter()
                .find(|o| o.get("value").and_then(|v| v.as_str()) == Some(current.as_str()))
            {
                filtered.insert(0, cur_opt.clone());
            }
        }
        let fallback_current = if current_present
            || filtered
                .iter()
                .any(|o| o.get("value").and_then(|v| v.as_str()) == Some(current.as_str()))
        {
            None
        } else {
            filtered
                .first()
                .and_then(|o| o.get("value"))
                .and_then(|v| v.as_str())
                .map(|s| s.to_string())
        };
        if let Some(obj) = item.as_object_mut() {
            obj.insert("options".to_string(), Value::Array(filtered));
            if let Some(next) = fallback_current {
                obj.insert("currentValue".to_string(), Value::String(next));
            }
        }
    }
    options
}

fn parse_signed_in_email(raw: &str) -> Option<String> {
    for line in raw.lines() {
        let lower = line.to_ascii_lowercase();
        if let Some(pos) = lower.find("signed in as") {
            let rest = lower[pos + "signed in as".len()..].trim();
            let token = rest
                .split(|c: char| c.is_whitespace() || c == '(' || c == ')')
                .next()
                .unwrap_or("")
                .trim_matches(|c: char| c == '.' || c == ',' || c == ';');
            if token.contains('@') && token.len() >= 5 {
                return Some(token.to_string());
            }
        }
    }
    None
}

fn get_or_create_assistant(messages: &mut Vec<ChatMessage>, streaming: bool) -> &mut ChatMessage {
    let needs_new = messages
        .last()
        .map(|m| m.role != "ASSISTANT")
        .unwrap_or(true);
    if needs_new {
        messages.push(ChatMessage {
            id: format!("a-{}", uuid::Uuid::new_v4()),
            role: "ASSISTANT".to_string(),
            text: String::new(),
            thought: String::new(),
            attachments: Vec::new(),
            tools: Vec::new(),
            plan: Vec::new(),
            streaming,
            timestamp: chrono::Utc::now().timestamp_millis(),
            error: None,
        });
    }
    messages.last_mut().expect("assistant message just pushed")
}

fn extract_tool_output(update: &Value) -> String {
    if let Some(raw) = update.get("rawOutput") {
        if let Some(s) = raw.as_str() {
            return s.to_string();
        }
        if !raw.is_null() {
            return serde_json::to_string_pretty(raw).unwrap_or_default();
        }
    }
    if let Some(arr) = update.get("content").and_then(|v| v.as_array()) {
        let parts: Vec<String> = arr
            .iter()
            .filter_map(|item| {
                item.get("content")
                    .and_then(|c| c.get("text"))
                    .or_else(|| item.get("text"))
                    .and_then(|v| v.as_str())
                    .map(|s| s.to_string())
            })
            .collect();
        if !parts.is_empty() {
            return parts.join("\n");
        }
    }
    String::new()
}

fn build_prompt_blocks(text: &str, attachments: &[AttachmentRef]) -> Vec<Value> {
    let mut blocks = Vec::new();
    let mut file_notes = Vec::new();

    for att in attachments {
        let path = Path::new(&att.path);
        let actual_size = fs::metadata(path).map(|m| m.len()).unwrap_or(u64::MAX);
        if att.kind == "IMAGE" && actual_size <= 8 * 1024 * 1024 {
            if let Ok(bytes) = fs::read(path) {
                let encoded = base64::engine::general_purpose::STANDARD.encode(bytes);
                blocks.push(json!({
                    "type": "image",
                    "mimeType": att.mime_type,
                    "data": encoded
                }));
                file_notes.push(format!("- [image] {} -> {}", att.name, att.path));
                continue;
            }
        } else if att.kind == "AUDIO" && actual_size <= 10 * 1024 * 1024 {
            if let Ok(bytes) = fs::read(path) {
                let encoded = base64::engine::general_purpose::STANDARD.encode(bytes);
                blocks.push(json!({
                    "type": "audio",
                    "mimeType": att.mime_type,
                    "data": encoded
                }));
                file_notes.push(format!("- [audio] {} -> {}", att.name, att.path));
                continue;
            }
        }
        file_notes.push(format!("- [file] {} -> {}", att.name, att.path));
    }

    let full_text = if file_notes.is_empty() {
        text.to_string()
    } else if text.trim().is_empty() {
        format!("Attached files:\n{}", file_notes.join("\n"))
    } else {
        format!("{text}\n\n[Attached files]\n{}", file_notes.join("\n"))
    };

    blocks.push(json!({
        "type": "text",
        "text": full_text
    }));
    blocks
}

fn parse_ts(v: Option<&Value>) -> i64 {
    let Some(v) = v else { return 0 };
    if let Some(n) = v.as_i64() {
        return if n < 10_000_000_000 { n * 1000 } else { n };
    }
    if let Some(s) = v.as_str() {
        if let Ok(dt) = chrono::DateTime::parse_from_rfc3339(s) {
            return dt.timestamp_millis();
        }
    }
    0
}

fn extract_https_url(line: &str) -> Option<String> {
    let idx = line.find("https://")?;
    let rest = &line[idx..];
    let end = rest
        .find(|c: char| c.is_whitespace() || matches!(c, '"' | '\'' | '>' | ')'))
        .unwrap_or(rest.len());
    let url = &rest[..end];
    if url.len() > 12 {
        Some(url.to_string())
    } else {
        None
    }
}

fn extract_signed_in_email(line: &str) -> Option<String> {
    for token in line.split_whitespace() {
        let clean = token.trim_matches(|c: char| matches!(c, '"' | '\'' | ',' | '.' | '(' | ')' | '<' | '>'));
        if clean.contains('@') && clean.contains('.') && clean.len() >= 5 {
            return Some(clean.to_string());
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalizes_legacy_acp_models_and_modes() {
        let payload = json!({
            "models": {
                "currentModelId": "opencode/qwen3-coder",
                "availableModels": [
                    { "modelId": "opencode/qwen3-coder", "name": "Qwen3 Coder (Free)", "description": "Free tier" },
                    { "modelId": "custom/gpt-5", "name": "GPT-5" }
                ]
            },
            "modes": {
                "currentModeId": "code",
                "availableModes": [
                    { "id": "code", "name": "Code" },
                    { "id": "plan", "name": "Plan" }
                ]
            }
        });

        let mut opts = extract_config_options(&payload).expect("expected normalized options");
        assert_eq!(opts.len(), 2);
        assert_eq!(opts[0]["id"], "model");
        assert_eq!(opts[0]["currentValue"], "opencode/qwen3-coder");
        assert_eq!(opts[0]["options"].as_array().unwrap().len(), 2);
        assert_eq!(opts[1]["id"], "mode");
        assert_eq!(opts[1]["currentValue"], "code");

        update_config_option_value(&mut opts, "model", "custom/gpt-5");
        assert_eq!(opts[0]["currentValue"], "custom/gpt-5");
    }

    #[test]
    fn filters_model_options_to_configured_models() {
        let mut allowed = HashMap::new();
        allowed.insert(
            "sevensins-opencode/deepseek-v4.1-flash-free".to_string(),
            "deepseek-v4.1-flash-free".to_string(),
        );
        allowed.insert(
            "sevensins-opencode/jev-1.13-free".to_string(),
            "jev-1.13-free".to_string(),
        );
        let opts = vec![json!({
            "id": "model",
            "name": "Model",
            "currentValue": "sevensins-opencode/deepseek-v4.1-flash-free",
            "options": [
                { "value": "opencode/claude-fable-5", "name": "opencode / Claude Fable 5" },
                { "value": "sevensins-opencode/deepseek-v4.1-flash-free", "name": "opencode / deepseek-v4.1-flash-free" },
                { "value": "sevensins-opencode/jev-1.13-free", "name": "opencode / jev-1.13-free" }
            ]
        })];

        let filtered = filter_model_options(opts, &allowed);
        let options = filtered[0]["options"].as_array().unwrap();
        assert_eq!(options.len(), 2);
        assert_eq!(options[0]["value"], "sevensins-opencode/deepseek-v4.1-flash-free");
        assert_eq!(options[0]["name"], "deepseek-v4.1-flash-free");
        assert_eq!(options[1]["value"], "sevensins-opencode/jev-1.13-free");
        assert_eq!(filtered[0]["currentValue"], "sevensins-opencode/deepseek-v4.1-flash-free");
    }

    #[test]
    fn keeps_current_model_when_not_in_whitelist() {
        let mut allowed = HashMap::new();
        allowed.insert(
            "sevensins-opencode/deepseek-v4.1-flash-free".to_string(),
            "deepseek-v4.1-flash-free".to_string(),
        );
        let opts = vec![json!({
            "id": "model",
            "currentValue": "opencode/old-model",
            "options": [
                { "value": "opencode/old-model", "name": "opencode / Old" },
                { "value": "sevensins-opencode/deepseek-v4.1-flash-free", "name": "opencode / DeepSeek" }
            ]
        })];

        let filtered = filter_model_options(opts, &allowed);
        let options = filtered[0]["options"].as_array().unwrap();
        assert_eq!(options.len(), 2);
        assert_eq!(options[0]["value"], "opencode/old-model");
        assert_eq!(filtered[0]["currentValue"], "opencode/old-model");
    }
}
