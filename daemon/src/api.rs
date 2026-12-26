use crate::acp::{AcpHub, AttachmentRef};
use crate::auth::{require_auth, AuthToken};
use crate::config::{AgentKind, DaemonPaths, DAEMON_VERSION};
use crate::providers::{
    load_providers, save_and_sync_providers, slugify_id, test_provider, to_provider_views,
    ApiMode, CustomProvider,
};
use crate::runtime::{
    build_runtime_snapshot, check_all_upstream_versions, install_apt_packages,
    install_or_update_component,
};
use crate::workspace::{
    classify_extension, clear_uploads, list_directory, load_memories, read_file_preview,
    save_and_sync_memories, uploads_total_bytes, MemoryItem,
};
use axum::extract::ws::{Message, WebSocket, WebSocketUpgrade};
use axum::extract::{DefaultBodyLimit, Multipart, Path as AxumPath, Query, State};
use axum::http::{header, StatusCode};
use axum::middleware;
use axum::response::IntoResponse;
use axum::routing::{delete, get, post, put};
use axum::{Json, Router};
use futures_util::{SinkExt, StreamExt};
use reqwest::Client;
use serde::Deserialize;
use serde_json::{json, Value};
use std::fs;
use std::sync::Arc;
use tokio::sync::{broadcast, Mutex};

#[derive(Clone)]
pub struct AppState {
    pub paths: DaemonPaths,
    pub http: Client,
    pub hub: Arc<AcpHub>,
    pub events: broadcast::Sender<Value>,
    pub runtime_lock: Arc<Mutex<RuntimeTaskState>>,
}

#[derive(Default)]
pub struct RuntimeTaskState {
    pub busy: bool,
    pub active_task: Option<String>,
    pub progress: f32,
    pub status_message: String,
}

pub fn build_router(state: AppState, token: AuthToken) -> Router {
    let protected = Router::new()
        .route("/ws", get(ws_handler))
        .route("/api/state", get(get_state))
        .route("/api/agent/select", post(select_agent))
        .route("/api/agent/restart", post(restart_agent))
        .route("/api/auto-approve", post(set_auto_approve))
        .route("/api/sessions", get(list_sessions))
        .route("/api/sessions/new", post(create_session))
        .route("/api/sessions/load", post(load_session))
        .route("/api/sessions/{id}", delete(delete_session))
        .route("/api/config", post(set_config_option))
        .route("/api/prompt", post(send_prompt))
        .route("/api/cancel", post(cancel_turn))
        .route("/api/permission", post(resolve_permission))
        .route("/api/providers", get(get_providers).post(upsert_provider))
        .route("/api/providers/discover", post(discover_provider_models))
        .route("/api/providers/{id}", delete(delete_provider))
        .route("/api/providers/{id}/activate", post(activate_provider))
        .route("/api/providers/{id}/test", post(test_provider_route))
        .route("/api/agy/profiles/switch", post(switch_agy_profile))
        .route("/api/agy/profiles/{id}/logout", post(logout_agy_profile))
        .route("/api/agy/vault/export", get(export_agy_vault))
        .route("/api/agy/vault/import", post(import_agy_vault))
        .route("/api/agy/usage", get(get_agy_usage))
        .route("/api/agy/oauth/state", get(get_agy_oauth_state))
        .route("/api/agy/oauth/start", post(start_agy_oauth))
        .route("/api/agy/oauth/submit", post(submit_agy_oauth))
        .route("/api/agy/oauth/cancel", post(cancel_agy_oauth))
        .route("/api/runtime/status", get(get_runtime_status))
        .route("/api/runtime/check-updates", post(check_runtime_updates))
        .route("/api/runtime/install", post(install_runtime_component))
        .route("/api/runtime/update-all", post(update_all_runtime))
        .route("/api/runtime/apt-install", post(install_custom_apt))
        .route("/api/dirs", get(get_dirs))
        .route("/api/file", get(get_file_preview))
        .route("/api/upload", post(upload_file))
        .route("/api/uploads/{name}", get(serve_upload))
        .route("/api/uploads/stats", get(get_upload_stats).delete(delete_uploads))
        .route("/api/memories", get(get_memories).post(add_memory).delete(clear_memories))
        .route("/api/memories/toggle", put(toggle_memories))
        .route("/api/memories/{id}", delete(delete_memory))
        .layer(DefaultBodyLimit::max(32 * 1024 * 1024))
        .route_layer(middleware::from_fn_with_state(token, require_auth));

    Router::new()
        .route("/health", get(health))
        .merge(protected)
        .with_state(state)
}

async fn health() -> impl IntoResponse {
    Json(json!({
        "ok": true,
        "service": "sevensinsd",
        "version": DAEMON_VERSION
    }))
}

async fn ws_handler(ws: WebSocketUpgrade, State(state): State<AppState>) -> impl IntoResponse {
    ws.on_upgrade(move |socket| handle_ws(socket, state))
}

async fn handle_ws(socket: WebSocket, state: AppState) {
    let (mut ws_tx, mut ws_rx) = socket.split();
    let mut rx = state.events.subscribe();

    let initial = json!({
        "type": "state",
        "state": state.hub.snapshot().await
    });
    if let Ok(txt) = serde_json::to_string(&initial) {
        let _ = ws_tx.send(Message::Text(txt.into())).await;
    }

    let send_hub = Arc::clone(&state.hub);
    let send_task = tokio::spawn(async move {
        loop {
            match rx.recv().await {
                Ok(evt) => {
                    if let Ok(txt) = serde_json::to_string(&evt) {
                        if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                            break;
                        }
                    }
                }
                Err(broadcast::error::RecvError::Lagged(_)) => {
                    let resync = json!({
                        "type": "state",
                        "state": send_hub.snapshot().await
                    });
                    if let Ok(txt) = serde_json::to_string(&resync) {
                        if ws_tx.send(Message::Text(txt.into())).await.is_err() {
                            break;
                        }
                    }
                }
                Err(broadcast::error::RecvError::Closed) => break,
            }
        }
    });

    while let Some(Ok(msg)) = ws_rx.next().await {
        if let Message::Text(text) = msg {
            if let Ok(val) = serde_json::from_str::<Value>(text.as_str()) {
                let kind = val.get("type").and_then(|v| v.as_str()).unwrap_or("");
                match kind {
                    "prompt" => {
                        let prompt_text = val
                            .get("text")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string();
                        let atts: Vec<AttachmentRef> = val
                            .get("attachments")
                            .and_then(|v| serde_json::from_value(v.clone()).ok())
                            .unwrap_or_default();
                        if let Err(e) = state.hub.send_prompt(prompt_text, atts).await {
                            let _ = state.events.send(json!({ "type": "error", "message": e }));
                        }
                    }
                    "cancel" => {
                        let _ = state.hub.cancel_turn().await;
                    }
                    "permission_response" => {
                        let rpc_id = val.get("rpc_id").and_then(|v| v.as_str()).unwrap_or("");
                        let opt_id = val.get("option_id").and_then(|v| v.as_str()).unwrap_or("");
                        let auto = val.get("auto_approve").and_then(|v| v.as_bool()).unwrap_or(false);
                        let _ = state.hub.resolve_permission(rpc_id, opt_id, auto).await;
                    }
                    "set_auto_approve" => {
                        let en = val.get("enabled").and_then(|v| v.as_bool()).unwrap_or(false);
                        state.hub.set_auto_approve(en).await;
                    }
                    "ping" => {
                        let _ = state.events.send(json!({ "type": "pong" }));
                    }
                    _ => {}
                }
            }
        }
    }

    send_task.abort();
}

async fn get_state(State(state): State<AppState>) -> impl IntoResponse {
    Json(state.hub.snapshot().await)
}

#[derive(Deserialize)]
struct SelectAgentBody {
    agent: String,
}

async fn select_agent(
    State(state): State<AppState>,
    Json(body): Json<SelectAgentBody>,
) -> impl IntoResponse {
    let Some(agent) = AgentKind::from_str_opt(&body.agent) else {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Unknown agent" }))).into_response();
    };
    match state.hub.switch_agent(agent).await {
        Ok(snap) => Json(json!({ "ok": true, "state": snap })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

async fn restart_agent(State(state): State<AppState>) -> impl IntoResponse {
    state.hub.stop_process().await;
    match state.hub.ensure_started().await {
        Ok(()) => {
            let _ = state.hub.new_session(None).await;
            Json(json!({ "ok": true, "state": state.hub.snapshot().await })).into_response()
        }
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
struct AutoApproveBody {
    enabled: bool,
}

async fn set_auto_approve(
    State(state): State<AppState>,
    Json(body): Json<AutoApproveBody>,
) -> impl IntoResponse {
    state.hub.set_auto_approve(body.enabled).await;
    Json(json!({ "ok": true }))
}

async fn list_sessions(State(state): State<AppState>) -> impl IntoResponse {
    match state.hub.refresh_sessions().await {
        Ok(sessions) => Json(json!({ "sessions": sessions })).into_response(),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
struct NewSessionBody {
    cwd: Option<String>,
}

async fn create_session(
    State(state): State<AppState>,
    Json(body): Json<NewSessionBody>,
) -> impl IntoResponse {
    match state.hub.new_session(body.cwd).await {
        Ok(sid) => Json(json!({ "ok": true, "session_id": sid })).into_response(),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
struct LoadSessionBody {
    session_id: String,
    cwd: Option<String>,
}

async fn load_session(
    State(state): State<AppState>,
    Json(body): Json<LoadSessionBody>,
) -> impl IntoResponse {
    match state.hub.load_session(&body.session_id, body.cwd).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
    }
}

async fn delete_session(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    match state.hub.delete_session(&id).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::INTERNAL_SERVER_ERROR, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
struct ConfigOptionBody {
    config_id: String,
    value: String,
}

async fn set_config_option(
    State(state): State<AppState>,
    Json(body): Json<ConfigOptionBody>,
) -> impl IntoResponse {
    match state.hub.set_config_option(&body.config_id, &body.value).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_GATEWAY, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
struct PromptBody {
    text: String,
    #[serde(default)]
    attachments: Vec<AttachmentRef>,
}

async fn send_prompt(
    State(state): State<AppState>,
    Json(body): Json<PromptBody>,
) -> impl IntoResponse {
    match state.hub.send_prompt(body.text, body.attachments).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

async fn cancel_turn(State(state): State<AppState>) -> impl IntoResponse {
    let _ = state.hub.cancel_turn().await;
    Json(json!({ "ok": true }))
}

#[derive(Deserialize)]
struct PermissionBody {
    rpc_id: String,
    option_id: String,
    #[serde(default)]
    auto_approve: bool,
}

async fn resolve_permission(
    State(state): State<AppState>,
    Json(body): Json<PermissionBody>,
) -> impl IntoResponse {
    match state
        .hub
        .resolve_permission(&body.rpc_id, &body.option_id, body.auto_approve)
        .await
    {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

async fn get_providers(State(state): State<AppState>) -> impl IntoResponse {
    let store = load_providers(&state.paths);
    Json(json!({
        "active_provider_id": store.active_provider_id,
        "providers": to_provider_views(&store)
    }))
}

#[derive(Deserialize)]
struct UpsertProviderBody {
    id: Option<String>,
    name: String,
    api_mode: ApiMode,
    base_url: String,
    #[serde(default)]
    api_key: String,
    #[serde(default)]
    models: Vec<String>,
    #[serde(default)]
    default_model: String,
    #[serde(default = "default_true_val")]
    enabled: bool,
    #[serde(default)]
    set_active: bool,
}

fn default_true_val() -> bool {
    true
}

async fn upsert_provider(
    State(state): State<AppState>,
    Json(body): Json<UpsertProviderBody>,
) -> impl IntoResponse {
    if body.name.trim().is_empty() || body.base_url.trim().is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Name and Base URL are required" })),
        )
            .into_response();
    }
    let mut store = load_providers(&state.paths);
    let id = body
        .id
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(slugify_id)
        .unwrap_or_else(|| slugify_id(&body.name));

    let clean_models: Vec<String> = body
        .models
        .into_iter()
        .map(|m| m.trim().to_string())
        .filter(|m| !m.is_empty())
        .collect();
    let default_model = if !body.default_model.trim().is_empty() {
        body.default_model.trim().to_string()
    } else {
        clean_models.first().cloned().unwrap_or_default()
    };

    if let Some(existing) = store.providers.iter_mut().find(|p| p.id == id) {
        existing.name = body.name.trim().to_string();
        existing.api_mode = body.api_mode;
        existing.base_url = body.base_url.trim().to_string();
        if !body.api_key.trim().is_empty() {
            existing.api_key = body.api_key.trim().to_string();
        }
        existing.models = clean_models;
        existing.default_model = default_model;
        existing.enabled = body.enabled;
    } else {
        store.providers.push(CustomProvider {
            id: id.clone(),
            name: body.name.trim().to_string(),
            api_mode: body.api_mode,
            base_url: body.base_url.trim().to_string(),
            api_key: body.api_key.trim().to_string(),
            models: clean_models,
            default_model,
            enabled: body.enabled,
        });
    }

    if body.set_active || store.active_provider_id.is_none() {
        store.active_provider_id = Some(id.clone());
    }

    if let Err(e) = save_and_sync_providers(&state.paths, &store) {
        return (
            StatusCode::INTERNAL_SERVER_ERROR,
            Json(json!({ "error": format!("Failed to save providers: {e}") })),
        )
            .into_response();
    }

    Json(json!({
        "ok": true,
        "id": id,
        "active_provider_id": store.active_provider_id,
        "providers": to_provider_views(&store)
    }))
    .into_response()
}

async fn delete_provider(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let mut store = load_providers(&state.paths);
    store.providers.retain(|p| p.id != id);
    if store.active_provider_id.as_deref() == Some(id.as_str()) {
        store.active_provider_id = store.providers.first().map(|p| p.id.clone());
    }
    let _ = save_and_sync_providers(&state.paths, &store);
    Json(json!({
        "ok": true,
        "active_provider_id": store.active_provider_id,
        "providers": to_provider_views(&store)
    }))
}

async fn activate_provider(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let mut store = load_providers(&state.paths);
    if !store.providers.iter().any(|p| p.id == id) {
        return (StatusCode::NOT_FOUND, Json(json!({ "error": "Provider not found" }))).into_response();
    }
    store.active_provider_id = Some(id);
    let _ = save_and_sync_providers(&state.paths, &store);
    Json(json!({
        "ok": true,
        "active_provider_id": store.active_provider_id,
        "providers": to_provider_views(&store)
    }))
    .into_response()
}

async fn test_provider_route(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let store = load_providers(&state.paths);
    let Some(p) = store.providers.iter().find(|p| p.id == id) else {
        return (StatusCode::NOT_FOUND, Json(json!({ "error": "Provider not found" }))).into_response();
    };
    let result = test_provider(&state.http, p).await;
    Json(result).into_response()
}

#[derive(Deserialize)]
struct DiscoverProviderBody {
    id: Option<String>,
    api_mode: ApiMode,
    base_url: String,
    #[serde(default)]
    api_key: String,
}

async fn discover_provider_models(
    State(state): State<AppState>,
    Json(body): Json<DiscoverProviderBody>,
) -> impl IntoResponse {
    let base_url = body.base_url.trim().to_string();
    if !(base_url.starts_with("http://") || base_url.starts_with("https://")) {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Base URL must start with http:// or https://" })),
        )
            .into_response();
    }
    let resolved_key = if !body.api_key.trim().is_empty() {
        body.api_key.trim().to_string()
    } else if let Some(ref existing_id) = body.id {
        let store = load_providers(&state.paths);
        store
            .providers
            .iter()
            .find(|p| p.id == *existing_id)
            .map(|p| p.api_key.clone())
            .unwrap_or_default()
    } else {
        String::new()
    };

    let probe = CustomProvider {
        id: body.id.unwrap_or_else(|| "probe".to_string()),
        name: "Probe".to_string(),
        api_mode: body.api_mode,
        base_url,
        api_key: resolved_key,
        models: Vec::new(),
        default_model: String::new(),
        enabled: true,
    };
    let result = test_provider(&state.http, &probe).await;
    Json(result).into_response()
}

#[derive(Deserialize)]
struct SwitchProfileBody {
    profile_id: String,
}

async fn switch_agy_profile(
    State(state): State<AppState>,
    Json(body): Json<SwitchProfileBody>,
) -> impl IntoResponse {
    match state.hub.switch_agy_profile(&body.profile_id).await {
        Ok(()) => Json(json!({ "ok": true, "state": state.hub.snapshot().await })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

async fn logout_agy_profile(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    state.hub.logout_agy_profile(&id).await;
    Json(json!({ "ok": true, "state": state.hub.snapshot().await }))
}

async fn export_agy_vault(State(state): State<AppState>) -> impl IntoResponse {
    match state.hub.export_agy_vault_zip().await {
        Ok((bytes, count)) => (
            StatusCode::OK,
            [
                (header::CONTENT_TYPE, "application/zip".to_string()),
                (
                    header::CONTENT_DISPOSITION,
                    "attachment; filename=\"sevensins-agy-accounts.zip\"".to_string(),
                ),
                (
                    header::HeaderName::from_static("x-exported-count"),
                    count.to_string(),
                ),
            ],
            bytes,
        )
            .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

async fn import_agy_vault(
    State(state): State<AppState>,
    body: axum::body::Bytes,
) -> impl IntoResponse {
    if body.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(json!({ "error": "Empty backup file" })),
        )
            .into_response();
    }
    match state.hub.import_agy_vault_zip(&body).await {
        Ok(count) => Json(json!({
            "ok": true,
            "imported_count": count,
            "state": state.hub.snapshot().await
        }))
        .into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

async fn get_agy_usage(State(state): State<AppState>) -> impl IntoResponse {
    Json(state.hub.agy_quota().await)
}

async fn get_agy_oauth_state(State(state): State<AppState>) -> impl IntoResponse {
    Json(state.hub.oauth_state().await)
}

#[derive(Deserialize)]
struct StartOAuthBody {
    profile_id: String,
}

async fn start_agy_oauth(
    State(state): State<AppState>,
    Json(body): Json<StartOAuthBody>,
) -> impl IntoResponse {
    match state.hub.start_agy_oauth(body.profile_id).await {
        Ok(st) => Json(st).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

#[derive(Deserialize)]
struct SubmitOAuthBody {
    code: String,
}

async fn submit_agy_oauth(
    State(state): State<AppState>,
    Json(body): Json<SubmitOAuthBody>,
) -> impl IntoResponse {
    match state.hub.submit_agy_oauth_code(&body.code).await {
        Ok(()) => Json(json!({ "ok": true })).into_response(),
        Err(e) => (StatusCode::BAD_REQUEST, Json(json!({ "error": e }))).into_response(),
    }
}

async fn cancel_agy_oauth(State(state): State<AppState>) -> impl IntoResponse {
    state.hub.cancel_agy_oauth().await;
    Json(json!({ "ok": true }))
}

async fn get_runtime_status(State(state): State<AppState>) -> impl IntoResponse {
    let (busy, active_task, progress, status_message) = {
        let rt = state.runtime_lock.lock().await;
        (
            rt.busy,
            rt.active_task.clone(),
            rt.progress,
            rt.status_message.clone(),
        )
    };
    let snap = build_runtime_snapshot(&state.paths, busy, active_task, progress, status_message).await;
    Json(snap)
}

async fn check_runtime_updates(State(state): State<AppState>) -> impl IntoResponse {
    let _ = check_all_upstream_versions(&state.paths, &state.http).await;
    let (busy, active_task, progress, status_message) = {
        let rt = state.runtime_lock.lock().await;
        (
            rt.busy,
            rt.active_task.clone(),
            rt.progress,
            rt.status_message.clone(),
        )
    };
    let snap = build_runtime_snapshot(&state.paths, busy, active_task, progress, status_message).await;
    let _ = state.events.send(json!({ "type": "runtime_status", "runtime": &snap }));
    Json(snap)
}

#[derive(Deserialize)]
struct InstallComponentBody {
    id: String,
}

async fn install_runtime_component(
    State(state): State<AppState>,
    Json(body): Json<InstallComponentBody>,
) -> impl IntoResponse {
    {
        let mut rt = state.runtime_lock.lock().await;
        if rt.busy {
            return (
                StatusCode::CONFLICT,
                Json(json!({ "error": "Another runtime task is already in progress" })),
            )
                .into_response();
        }
        rt.busy = true;
        rt.active_task = Some(body.id.clone());
        rt.progress = 0.05;
        rt.status_message = format!("Starting {}...", body.id);
    }

    let st = state.clone();
    let target = body.id.clone();
    tokio::spawn(async move {
        let res = install_or_update_component(&st.paths, &st.http, &target, &st.events).await;
        let msg = match &res {
            Ok(ver) => format!("{target} ({ver}) ready"),
            Err(e) => format!("{target} failed: {e}"),
        };
        let final_progress = if res.is_ok() { 1.0 } else { 0.0 };
        {
            let mut rt = st.runtime_lock.lock().await;
            rt.busy = false;
            rt.active_task = None;
            rt.progress = final_progress;
            rt.status_message = msg.clone();
        }
        let snap = build_runtime_snapshot(&st.paths, false, None, final_progress, msg.clone()).await;
        let _ = st.events.send(json!({
            "type": "runtime_done",
            "target": target,
            "ok": res.is_ok(),
            "message": msg,
            "runtime": snap
        }));
        st.hub.broadcast_state().await;
    });

    Json(json!({ "ok": true, "started": body.id })).into_response()
}

async fn update_all_runtime(State(state): State<AppState>) -> impl IntoResponse {
    {
        let mut rt = state.runtime_lock.lock().await;
        if rt.busy {
            return (
                StatusCode::CONFLICT,
                Json(json!({ "error": "Another runtime task is already in progress" })),
            )
                .into_response();
        }
        rt.busy = true;
        rt.active_task = Some("update_all".to_string());
        rt.progress = 0.05;
        rt.status_message = "Checking latest upstream versions...".to_string();
    }

    let st = state.clone();
    tokio::spawn(async move {
        let _ = check_all_upstream_versions(&st.paths, &st.http).await;
        let pre = build_runtime_snapshot(&st.paths, true, Some("update_all".to_string()), 0.1, String::new()).await;
        let to_update: Vec<String> = pre
            .components
            .into_iter()
            .filter(|c| c.installed && c.update_available)
            .map(|c| c.id)
            .collect();

        let mut errors = Vec::new();
        let total = to_update.len().max(1);
        for (idx, id) in to_update.iter().enumerate() {
            let p = (idx as f32) / (total as f32);
            let _ = st.events.send(json!({
                "type": "runtime_progress",
                "busy": true,
                "target": id,
                "progress": p,
                "message": format!("Updating {id} ({}/{})...", idx + 1, to_update.len())
            }));
            if let Err(e) = install_or_update_component(&st.paths, &st.http, id, &st.events).await {
                errors.push(format!("{id}: {e}"));
            }
        }

        let summary = if to_update.is_empty() {
            "All installed agents & tools are already up to date".to_string()
        } else if errors.is_empty() {
            format!("Updated {} component(s)", to_update.len())
        } else {
            format!("Completed with errors: {}", errors.join("; "))
        };

        {
            let mut rt = st.runtime_lock.lock().await;
            rt.busy = false;
            rt.active_task = None;
            rt.progress = 1.0;
            rt.status_message = summary.clone();
        }
        let snap = build_runtime_snapshot(&st.paths, false, None, 1.0, summary.clone()).await;
        let _ = st.events.send(json!({
            "type": "runtime_done",
            "target": "update_all",
            "ok": errors.is_empty(),
            "message": summary,
            "runtime": snap
        }));
        st.hub.broadcast_state().await;
    });

    Json(json!({ "ok": true, "started": "update_all" })).into_response()
}

#[derive(Deserialize)]
struct CustomAptBody {
    packages: Vec<String>,
}

async fn install_custom_apt(
    State(state): State<AppState>,
    Json(body): Json<CustomAptBody>,
) -> impl IntoResponse {
    let pkgs: Vec<String> = body
        .packages
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();
    if pkgs.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "No packages specified" }))).into_response();
    }
    {
        let mut rt = state.runtime_lock.lock().await;
        if rt.busy {
            return (StatusCode::CONFLICT, Json(json!({ "error": "Another runtime task is busy" }))).into_response();
        }
        rt.busy = true;
        rt.active_task = Some("apt".to_string());
        rt.progress = 0.1;
        rt.status_message = format!("Installing {}...", pkgs.join(", "));
    }

    let st = state.clone();
    tokio::spawn(async move {
        let refs: Vec<&str> = pkgs.iter().map(|s| s.as_str()).collect();
        let res = install_apt_packages(&refs, &st.events, "apt").await;
        let msg = match &res {
            Ok(()) => format!("Installed {}", pkgs.join(", ")),
            Err(e) => format!("apt failed: {e}"),
        };
        {
            let mut rt = st.runtime_lock.lock().await;
            rt.busy = false;
            rt.active_task = None;
            rt.progress = 1.0;
            rt.status_message = msg.clone();
        }
        let snap = build_runtime_snapshot(&st.paths, false, None, 1.0, msg.clone()).await;
        let _ = st.events.send(json!({
            "type": "runtime_done",
            "target": "apt",
            "ok": res.is_ok(),
            "message": msg,
            "runtime": snap
        }));
    });

    Json(json!({ "ok": true })).into_response()
}

#[derive(Deserialize)]
struct PathQuery {
    path: Option<String>,
}

async fn get_dirs(
    State(state): State<AppState>,
    Query(q): Query<PathQuery>,
) -> impl IntoResponse {
    Json(list_directory(&state.paths, q.path.as_deref()))
}

async fn get_file_preview(Query(q): Query<PathQuery>) -> impl IntoResponse {
    let p = q.path.unwrap_or_default();
    Json(read_file_preview(&p))
}

async fn upload_file(
    State(state): State<AppState>,
    mut multipart: Multipart,
) -> impl IntoResponse {
    while let Ok(Some(field)) = multipart.next_field().await {
        let orig_name = field
            .file_name()
            .map(|s| s.to_string())
            .unwrap_or_else(|| "attachment.bin".to_string());
        let safe_name: String = orig_name
            .chars()
            .map(|c| {
                if c.is_ascii_alphanumeric() || matches!(c, '.' | '-' | '_') {
                    c
                } else {
                    '_'
                }
            })
            .collect::<String>()
            .replace("..", "_");
        let bytes = match field.bytes().await {
            Ok(b) => b,
            Err(e) => {
                return (
                    StatusCode::BAD_REQUEST,
                    Json(json!({ "error": format!("Upload read failed: {e}") })),
                )
                    .into_response();
            }
        };
        let id = uuid::Uuid::new_v4().to_string()[..8].to_string();
        let saved_name = format!("{}-{}-{}", chrono::Utc::now().timestamp_millis(), id, safe_name);
        let dest = state.paths.uploads_dir.join(&saved_name);
        if let Err(e) = fs::write(&dest, &bytes) {
            return (
                StatusCode::INTERNAL_SERVER_ERROR,
                Json(json!({ "error": format!("Upload save failed: {e}") })),
            )
                .into_response();
        }
        let (kind, mime) = classify_extension(&orig_name);
        return Json(json!({
            "id": id,
            "name": orig_name,
            "saved_name": saved_name,
            "path": dest.to_string_lossy(),
            "mime_type": mime,
            "size": bytes.len() as u64,
            "kind": kind,
            "preview_url": format!("/api/uploads/{saved_name}")
        }))
        .into_response();
    }
    (StatusCode::BAD_REQUEST, Json(json!({ "error": "No file part" }))).into_response()
}

async fn serve_upload(
    State(state): State<AppState>,
    AxumPath(name): AxumPath<String>,
) -> impl IntoResponse {
    if name.contains('/') || name.contains('\\') || name.contains("..") {
        return StatusCode::BAD_REQUEST.into_response();
    }
    let path = state.paths.uploads_dir.join(&name);
    let Ok(bytes) = fs::read(&path) else {
        return StatusCode::NOT_FOUND.into_response();
    };
    let (_, mime) = classify_extension(&name);
    ([(header::CONTENT_TYPE, mime)], bytes).into_response()
}

async fn get_upload_stats(State(state): State<AppState>) -> impl IntoResponse {
    Json(json!({ "bytes": uploads_total_bytes(&state.paths) }))
}

async fn delete_uploads(State(state): State<AppState>) -> impl IntoResponse {
    let removed = clear_uploads(&state.paths).unwrap_or(0);
    Json(json!({ "ok": true, "removed": removed, "bytes": 0 }))
}

async fn get_memories(State(state): State<AppState>) -> impl IntoResponse {
    Json(load_memories(&state.paths))
}

#[derive(Deserialize)]
struct AddMemoryBody {
    text: String,
}

async fn add_memory(
    State(state): State<AppState>,
    Json(body): Json<AddMemoryBody>,
) -> impl IntoResponse {
    let text = body.text.trim().to_string();
    if text.is_empty() {
        return (StatusCode::BAD_REQUEST, Json(json!({ "error": "Empty memory" }))).into_response();
    }
    let mut mem = load_memories(&state.paths);
    mem.items.insert(
        0,
        MemoryItem {
            id: uuid::Uuid::new_v4().to_string()[..8].to_string(),
            text,
            created_at: chrono::Utc::now().timestamp_millis(),
        },
    );
    let _ = save_and_sync_memories(&state.paths, &mem);
    Json(mem).into_response()
}

#[derive(Deserialize)]
struct ToggleMemoryBody {
    enabled: bool,
}

async fn toggle_memories(
    State(state): State<AppState>,
    Json(body): Json<ToggleMemoryBody>,
) -> impl IntoResponse {
    let mut mem = load_memories(&state.paths);
    mem.enabled = body.enabled;
    let _ = save_and_sync_memories(&state.paths, &mem);
    Json(mem)
}

async fn delete_memory(
    State(state): State<AppState>,
    AxumPath(id): AxumPath<String>,
) -> impl IntoResponse {
    let mut mem = load_memories(&state.paths);
    mem.items.retain(|i| i.id != id);
    let _ = save_and_sync_memories(&state.paths, &mem);
    Json(mem)
}

async fn clear_memories(State(state): State<AppState>) -> impl IntoResponse {
    let mut mem = load_memories(&state.paths);
    mem.items.clear();
    let _ = save_and_sync_memories(&state.paths, &mem);
    Json(mem)
}
