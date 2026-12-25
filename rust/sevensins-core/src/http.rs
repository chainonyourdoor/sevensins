use std::fs::{self, File};
use std::io::{BufWriter, Read, Write};
use std::path::Path;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use sha2::{Digest, Sha256};
use ureq::tls::{RootCerts, TlsConfig, TlsProvider};
use ureq::Agent;

use crate::CoreError;

pub struct HttpClient {
    agent: Agent,
    no_redirect: Agent,
}

impl HttpClient {
    pub fn new() -> Self {
        #[allow(deprecated)]
        let crypto = Arc::new(rustls::crypto::ring::default_provider());
        let make_tls = || {
            TlsConfig::builder()
                .provider(TlsProvider::Rustls)
                .root_certs(RootCerts::WebPki)
                .unversioned_rustls_crypto_provider(Arc::clone(&crypto))
                .build()
        };
        let agent = Agent::config_builder()
            .tls_config(make_tls())
            .user_agent("sevensins/1.0")
            .max_redirects(10)
            .http_status_as_error(false)
            .timeout_connect(Some(Duration::from_secs(20)))
            .timeout_per_read(Some(Duration::from_secs(120)))
            .build()
            .new_agent();

        let no_redirect = Agent::config_builder()
            .tls_config(make_tls())
            .user_agent("sevensins/1.0")
            .max_redirects(0)
            .max_redirects_will_error(false)
            .http_status_as_error(false)
            .timeout_connect(Some(Duration::from_secs(20)))
            .timeout_per_read(Some(Duration::from_secs(30)))
            .build()
            .new_agent();

        Self { agent, no_redirect }
    }

    pub fn get_status_and_bytes(
        &self,
        url: &str,
        cancel: &AtomicBool,
    ) -> Result<(u16, Vec<u8>), CoreError> {
        check_cancel(cancel)?;
        let resp = self
            .agent
            .get(url)
            .header("Accept-Encoding", "identity")
            .call()
            .map_err(|e| CoreError::msg(format!("HTTP error for {url}: {e}")))?;
        let status = resp.status().as_u16();
        let mut reader = resp.into_body().into_reader();
        let mut out = Vec::new();
        let mut buf = [0u8; 16384];
        loop {
            check_cancel(cancel)?;
            let n = reader
                .read(&mut buf)
                .map_err(|e| CoreError::msg(format!("Read error for {url}: {e}")))?;
            if n == 0 {
                break;
            }
            out.extend_from_slice(&buf[..n]);
        }
        Ok((status, out))
    }

    pub fn get_bytes(&self, url: &str, cancel: &AtomicBool) -> Result<Vec<u8>, CoreError> {
        let (status, bytes) = self.get_status_and_bytes(url, cancel)?;
        if status >= 300 {
            let preview = String::from_utf8_lossy(&bytes);
            let short: String = preview.chars().take(300).collect();
            return Err(CoreError::msg(format!("HTTP {status} for {url}: {short}")));
        }
        Ok(bytes)
    }

    pub fn get_string(&self, url: &str, cancel: &AtomicBool) -> Result<String, CoreError> {
        let bytes = self.get_bytes(url, cancel)?;
        Ok(String::from_utf8_lossy(&bytes).into_owned())
    }

    pub fn redirect_location(
        &self,
        url: &str,
        cancel: &AtomicBool,
    ) -> Result<Option<String>, CoreError> {
        check_cancel(cancel)?;
        let resp = self
            .no_redirect
            .get(url)
            .call()
            .map_err(|e| CoreError::msg(format!("Redirect probe error for {url}: {e}")))?;
        let status = resp.status().as_u16();
        if matches!(status, 301 | 302 | 303 | 307 | 308) {
            Ok(resp
                .headers()
                .get("location")
                .and_then(|v| v.to_str().ok())
                .map(|s| s.to_string()))
        } else {
            Ok(None)
        }
    }

    pub fn download_file_sha256<F>(
        &self,
        url: &str,
        target: &Path,
        cancel: &AtomicBool,
        mut on_progress: F,
    ) -> Result<String, CoreError>
    where
        F: FnMut(u64, Option<u64>),
    {
        check_cancel(cancel)?;
        let resp = self
            .agent
            .get(url)
            .header("Accept-Encoding", "identity")
            .call()
            .map_err(|e| CoreError::msg(format!("Download failed for {url}: {e}")))?;
        let status = resp.status().as_u16();
        if status >= 300 {
            return Err(CoreError::msg(format!("HTTP {status} downloading {url}")));
        }
        let body = resp.into_body();
        let total = body.content_length();
        let mut reader = body.into_reader();

        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        let file = File::create(target)?;
        let mut writer = BufWriter::with_capacity(65536, file);
        let mut hasher = Sha256::new();
        let mut buf = [0u8; 65536];
        let mut done = 0u64;
        let mut last_report = Instant::now();
        on_progress(0, total);

        let result: Result<(), CoreError> = (|| {
            loop {
                check_cancel(cancel)?;
                let n = reader
                    .read(&mut buf)
                    .map_err(|e| CoreError::msg(format!("Stream read error: {e}")))?;
                if n == 0 {
                    break;
                }
                writer.write_all(&buf[..n])?;
                hasher.update(&buf[..n]);
                done += n as u64;
                if last_report.elapsed() >= Duration::from_millis(150) {
                    last_report = Instant::now();
                    on_progress(done, total);
                }
            }
            writer.flush()?;
            on_progress(done, total);
            Ok(())
        })();

        if let Err(err) = result {
            drop(writer);
            let _ = fs::remove_file(target);
            return Err(err);
        }

        let hex = hasher
            .finalize()
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect();
        Ok(hex)
    }
}

pub fn check_cancel(cancel: &AtomicBool) -> Result<(), CoreError> {
    if cancel.load(Ordering::Relaxed) {
        Err(CoreError::Cancelled)
    } else {
        Ok(())
    }
}
