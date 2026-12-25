mod acp;
mod api;
mod auth;
mod config;
mod providers;
mod runtime;
mod workspace;

use crate::acp::AcpHub;
use crate::api::{build_router, AppState, RuntimeTaskState};
use crate::auth::AuthToken;
use crate::config::{DaemonPaths, DAEMON_VERSION};
use crate::providers::{load_providers, save_and_sync_providers};
use crate::runtime::sync_hermes_coding_skills;
use reqwest::Client;
use std::net::SocketAddr;
use std::sync::Arc;
use tokio::net::TcpListener;
use tokio::sync::{broadcast, Mutex};
use tracing_subscriber::EnvFilter;

#[tokio::main]
async fn main() {
    let _ = rustls::crypto::ring::default_provider().install_default();

    tracing_subscriber::fmt()
        .with_env_filter(
            EnvFilter::try_from_default_env().unwrap_or_else(|_| EnvFilter::new("info")),
        )
        .init();

    let paths = DaemonPaths::resolve();
    if let Err(e) = paths.ensure_dirs() {
        tracing::error!("Failed to initialize daemon directories: {e}");
        std::process::exit(1);
    }

    let token = match AuthToken::load_or_create(&paths.token_file) {
        Ok(t) => t,
        Err(e) => {
            tracing::error!("Failed to initialize bearer token: {e}");
            std::process::exit(1);
        }
    };

    let providers = load_providers(&paths);
    if !providers.providers.is_empty() {
        let _ = save_and_sync_providers(&paths, &providers);
    }
    let _ = sync_hermes_coding_skills(&paths);

    let (events_tx, _) = broadcast::channel(512);
    let hub = AcpHub::new(paths.clone(), events_tx.clone());
    let http = Client::builder()
        .user_agent(format!("sevensinsd/{DAEMON_VERSION}"))
        .build()
        .unwrap_or_else(|_| Client::new());

    let state = AppState {
        paths,
        http,
        hub: Arc::clone(&hub),
        events: events_tx,
        runtime_lock: Arc::new(Mutex::new(RuntimeTaskState::default())),
    };

    let bind_addr = std::env::var("SEVENSINS_BIND").unwrap_or_else(|_| "0.0.0.0:8787".to_string());
    let addr: SocketAddr = bind_addr.parse().unwrap_or_else(|_| {
        tracing::warn!("Invalid SEVENSINS_BIND '{bind_addr}', falling back to 0.0.0.0:8787");
        SocketAddr::from(([0, 0, 0, 0], 8787))
    });

    let app = build_router(state, token);
    let listener = match TcpListener::bind(addr).await {
        Ok(l) => l,
        Err(e) => {
            tracing::error!("Failed to bind {addr}: {e}");
            std::process::exit(1);
        }
    };

    tracing::info!("sevensinsd v{DAEMON_VERSION} listening on http://{addr}");
    if let Err(e) = axum::serve(listener, app).await {
        tracing::error!("Server error: {e}");
    }
}
