use crate::config::atomic_write;
use axum::extract::Request;
use axum::http::{header, StatusCode};
use axum::middleware::Next;
use axum::response::Response;
use rand::RngCore;
use std::fs;
use std::path::Path;
use std::sync::Arc;

#[derive(Clone)]
pub struct AuthToken(pub Arc<String>);

impl AuthToken {
    pub fn load_or_create(path: &Path) -> std::io::Result<Self> {
        if let Ok(existing) = fs::read_to_string(path) {
            let trimmed = existing.trim().to_string();
            if trimmed.len() >= 32 {
                return Ok(Self(Arc::new(trimmed)));
            }
        }
        let mut bytes = [0u8; 32];
        rand::thread_rng().fill_bytes(&mut bytes);
        let token: String = bytes.iter().map(|b| format!("{b:02x}")).collect();
        atomic_write(path, format!("{token}\n").as_bytes(), 0o600)?;
        Ok(Self(Arc::new(token)))
    }

    pub fn verify(&self, candidate: &str) -> bool {
        constant_time_eq(self.0.as_bytes(), candidate.as_bytes())
    }
}

pub fn constant_time_eq(a: &[u8], b: &[u8]) -> bool {
    if a.len() != b.len() {
        return false;
    }
    let mut diff = 0u8;
    for (x, y) in a.iter().zip(b.iter()) {
        diff |= x ^ y;
    }
    diff == 0
}

pub async fn require_auth(
    axum::extract::State(token): axum::extract::State<AuthToken>,
    req: Request,
    next: Next,
) -> Result<Response, StatusCode> {
    if let Some(auth_val) = req
        .headers()
        .get(header::AUTHORIZATION)
        .and_then(|v| v.to_str().ok())
    {
        if let Some(bearer) = auth_val.strip_prefix("Bearer ") {
            if token.verify(bearer.trim()) {
                return Ok(next.run(req).await);
            }
        }
    }

    if let Some(query) = req.uri().query() {
        for pair in query.split('&') {
            if let Some((k, v)) = pair.split_once('=') {
                if k == "token" && token.verify(v) {
                    return Ok(next.run(req).await);
                }
            }
        }
    }

    Err(StatusCode::UNAUTHORIZED)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn token_roundtrip_and_constant_time() {
        let dir = std::env::temp_dir().join(format!("sevensins-auth-{}", uuid::Uuid::new_v4()));
        let token_path = dir.join("token");
        let t1 = AuthToken::load_or_create(&token_path).unwrap();
        assert_eq!(t1.0.len(), 64);
        assert!(t1.verify(&t1.0));
        assert!(!t1.verify("wrong"));
        let t2 = AuthToken::load_or_create(&token_path).unwrap();
        assert_eq!(t1.0, t2.0);
        let _ = fs::remove_dir_all(&dir);
    }
}
