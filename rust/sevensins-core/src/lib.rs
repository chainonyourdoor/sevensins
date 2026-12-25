mod http;
mod installer;
mod patcher;
mod shims;
mod vault;

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use http::HttpClient;
use installer::InstallerConfig;

uniffi::setup_scaffolding!();

#[derive(Debug, thiserror::Error, uniffi::Error)]
#[uniffi(flat_error)]
pub enum CoreError {
    #[error("{0}")]
    Message(String),
    #[error("Cancelled")]
    Cancelled,
}

impl CoreError {
    pub fn msg(message: impl Into<String>) -> Self {
        Self::Message(message.into())
    }
}

impl From<std::io::Error> for CoreError {
    fn from(err: std::io::Error) -> Self {
        Self::msg(err.to_string())
    }
}

#[derive(Debug, Clone)]
pub struct CorePaths {
    pub app_data_dir: PathBuf,
    pub files_dir: PathBuf,
    pub cache_dir: PathBuf,
    pub glibc_dir: PathBuf,
    pub usr_dir: PathBuf,
    pub home_dir: PathBuf,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct RuntimeStatus {
    pub core_ready: bool,
    pub bootstrap_ready: bool,
    pub env_ready: bool,
    pub agy_version: String,
    pub installed_packages: Vec<String>,
    pub tools_count: i32,
    pub glibc_bytes: i64,
    pub usr_bytes: i64,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct ToolPackInfo {
    pub id: String,
    pub title: String,
    pub description: String,
    pub packages: Vec<String>,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct VaultImportResult {
    pub imported_count: i32,
    pub active_profile: String,
    pub profile_emails: HashMap<String, String>,
}

#[uniffi::export(with_foreign)]
pub trait ProgressCallback: Send + Sync + std::fmt::Debug {
    fn on_progress(&self, progress: f32, message: String);
}

#[derive(uniffi::Object)]
pub struct SevensinsCore {
    paths: CorePaths,
    config: InstallerConfig,
    http: HttpClient,
    cancelled: AtomicBool,
}

impl std::fmt::Debug for SevensinsCore {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("SevensinsCore")
            .field("paths", &self.paths)
            .finish()
    }
}

#[uniffi::export]
impl SevensinsCore {
    #[uniffi::constructor]
    pub fn new(
        app_data_dir: String,
        files_dir: String,
        cache_dir: String,
        glibc_dir: String,
        usr_dir: String,
        home_dir: String,
    ) -> Arc<Self> {
        Arc::new(Self {
            paths: CorePaths {
                app_data_dir: PathBuf::from(app_data_dir),
                files_dir: PathBuf::from(files_dir),
                cache_dir: PathBuf::from(cache_dir),
                glibc_dir: PathBuf::from(glibc_dir),
                usr_dir: PathBuf::from(usr_dir),
                home_dir: PathBuf::from(home_dir),
            },
            config: InstallerConfig::default(),
            http: HttpClient::new(),
            cancelled: AtomicBool::new(false),
        })
    }

    pub fn cancel(&self) {
        self.cancelled.store(true, Ordering::Relaxed);
    }

    pub fn reset_cancel(&self) {
        self.cancelled.store(false, Ordering::Relaxed);
    }

    pub fn status(&self) -> RuntimeStatus {
        installer::inspect_status(&self.paths)
    }

    pub fn tool_packs(&self) -> Vec<ToolPackInfo> {
        installer::default_tool_packs()
    }

    pub fn sync_vpkg(&self, debs_py: Vec<u8>, pkg_py: Vec<u8>) -> Result<(), CoreError> {
        if self.paths.usr_dir.is_dir() {
            installer::sync_vpkg(&self.paths.usr_dir, &debs_py, &pkg_py)?;
        }
        Ok(())
    }

    pub fn sync_shims(&self, rebuild_all: bool) -> Result<(), CoreError> {
        shims::sync_runtime_shims(&self.paths, rebuild_all)?;
        Ok(())
    }

    pub fn install_antigravity_core(
        &self,
        cb: Arc<dyn ProgressCallback>,
    ) -> Result<String, CoreError> {
        self.reset_cancel();
        installer::install_antigravity_core(
            &self.config,
            &self.paths,
            &self.http,
            &self.cancelled,
            |progress, message| cb.on_progress(progress, message),
        )
    }

    pub fn install_linux_base(
        &self,
        reinstall: bool,
        debs_py: Vec<u8>,
        pkg_py: Vec<u8>,
        cb: Arc<dyn ProgressCallback>,
    ) -> Result<i32, CoreError> {
        self.reset_cancel();
        installer::install_linux_base(
            &self.config,
            &self.paths,
            &self.http,
            reinstall,
            &debs_py,
            &pkg_py,
            &self.cancelled,
            |progress, message| cb.on_progress(progress, message),
        )
    }

    pub fn install_packages(
        &self,
        names: Vec<String>,
        reinstall: bool,
        cb: Arc<dyn ProgressCallback>,
    ) -> Result<i32, CoreError> {
        self.reset_cancel();
        installer::install_packages(
            &self.config,
            &self.paths,
            &self.http,
            &names,
            reinstall,
            &self.cancelled,
            |progress, message| cb.on_progress(progress, message),
        )
    }

    pub fn upgrade_packages(&self, cb: Arc<dyn ProgressCallback>) -> Result<i32, CoreError> {
        self.reset_cancel();
        installer::upgrade_packages(
            &self.config,
            &self.paths,
            &self.http,
            &self.cancelled,
            |progress, message| cb.on_progress(progress, message),
        )
    }

    pub fn remove_antigravity_core(&self) -> Result<(), CoreError> {
        patcher::remove_tree(&self.paths.glibc_dir)?;
        Ok(())
    }

    pub fn remove_linux_base(&self) -> Result<(), CoreError> {
        patcher::remove_tree(&self.paths.usr_dir)?;
        Ok(())
    }

    pub fn export_vault_zip(
        &self,
        out_path: String,
        active_profile: String,
        profile_emails: HashMap<String, String>,
    ) -> Result<i32, CoreError> {
        vault::export_vault_zip(
            &self.paths,
            &PathBuf::from(out_path),
            &active_profile,
            &profile_emails,
        )
    }

    pub fn import_vault_zip(&self, zip_path: String) -> Result<VaultImportResult, CoreError> {
        vault::import_vault_zip(&self.paths, &PathBuf::from(zip_path))
    }

    pub fn format_bytes(&self, bytes: i64) -> String {
        patcher::format_bytes(bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::{self, File};
    use std::io::{Cursor, Read, Write};
    use std::net::TcpListener;
    use std::os::unix::fs::PermissionsExt;
    use std::sync::Mutex;
    use std::thread;

    use flate2::write::GzEncoder;
    use flate2::Compression;
    use lzma_rust2::{XzOptions, XzWriter};
    use sha2::{Digest, Sha256};
    use zip::write::SimpleFileOptions;
    use zip::ZipWriter;

    fn temp_dir(tag: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!(
            "sevensins-test-{tag}-{}",
            std::time::SystemTime::now()
                .duration_since(std::time::UNIX_EPOCH)
                .unwrap()
                .as_nanos()
        ));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn sha256_hex(data: &[u8]) -> String {
        Sha256::digest(data)
            .iter()
            .map(|b| format!("{b:02x}"))
            .collect()
    }

    fn gzip_bytes(data: &[u8]) -> Vec<u8> {
        let mut enc = GzEncoder::new(Vec::new(), Compression::fast());
        enc.write_all(data).unwrap();
        enc.finish().unwrap()
    }

    fn xz_bytes(data: &[u8]) -> Vec<u8> {
        let mut writer = XzWriter::new(Vec::new(), XzOptions::with_preset(1)).unwrap();
        writer.write_all(data).unwrap();
        writer.finish().unwrap()
    }

    enum TarItem<'a> {
        File(&'a str, &'a [u8], u32),
        Symlink(&'a str, &'a str),
        Hardlink(&'a str, &'a str),
    }

    fn build_tar(items: &[TarItem<'_>]) -> Vec<u8> {
        let mut builder = tar::Builder::new(Vec::new());
        for item in items {
            match item {
                TarItem::File(path, data, mode) => {
                    let mut hdr = tar::Header::new_gnu();
                    hdr.set_size(data.len() as u64);
                    hdr.set_mode(*mode);
                    hdr.set_entry_type(tar::EntryType::Regular);
                    hdr.set_cksum();
                    builder.append_data(&mut hdr, path, *data).unwrap();
                }
                TarItem::Symlink(path, target) => {
                    let mut hdr = tar::Header::new_gnu();
                    hdr.set_size(0);
                    hdr.set_mode(0o777);
                    hdr.set_entry_type(tar::EntryType::Symlink);
                    hdr.set_cksum();
                    builder.append_link(&mut hdr, path, target).unwrap();
                }
                TarItem::Hardlink(path, target) => {
                    let mut hdr = tar::Header::new_gnu();
                    hdr.set_size(0);
                    hdr.set_mode(0o755);
                    hdr.set_entry_type(tar::EntryType::Link);
                    hdr.set_cksum();
                    builder.append_link(&mut hdr, path, target).unwrap();
                }
            }
        }
        builder.into_inner().unwrap()
    }

    fn build_deb(tar_data: &[u8], member_name: &str) -> Vec<u8> {
        let body = if member_name.ends_with(".xz") {
            xz_bytes(tar_data)
        } else if member_name.ends_with(".gz") {
            gzip_bytes(tar_data)
        } else {
            tar_data.to_vec()
        };
        let mut out = Vec::new();
        out.extend_from_slice(b"!<arch>\n");
        let hdr = format!(
            "{:<16}{:<12}{:<6}{:<6}{:<8}{:<10}`\n",
            member_name,
            0,
            0,
            0,
            "100644",
            body.len()
        );
        out.extend_from_slice(hdr.as_bytes());
        out.extend_from_slice(&body);
        if body.len() % 2 == 1 {
            out.push(b'\n');
        }
        out
    }

    type RouteMap = HashMap<String, (u16, Vec<(String, String)>, Vec<u8>)>;

    struct MockServer {
        base_url: String,
        routes: Arc<Mutex<RouteMap>>,
        stop: Arc<AtomicBool>,
    }

    impl MockServer {
        fn start(routes: RouteMap) -> Self {
            let listener = TcpListener::bind("127.0.0.1:0").unwrap();
            let port = listener.local_addr().unwrap().port();
            listener.set_nonblocking(true).unwrap();
            let routes = Arc::new(Mutex::new(routes));
            let stop = Arc::new(AtomicBool::new(false));
            let r_clone = Arc::clone(&routes);
            let s_clone = Arc::clone(&stop);

            thread::spawn(move || {
                while !s_clone.load(Ordering::Relaxed) {
                    match listener.accept() {
                        Ok((mut stream, _)) => {
                            let _ = stream.set_nonblocking(false);
                            let _ = stream.set_read_timeout(Some(std::time::Duration::from_secs(2)));
                            let mut raw = Vec::new();
                            let mut chunk = [0u8; 1024];
                            while !raw.windows(4).any(|w| w == b"\r\n\r\n") && raw.len() < 8192 {
                                match stream.read(&mut chunk) {
                                    Ok(0) | Err(_) => break,
                                    Ok(n) => raw.extend_from_slice(&chunk[..n]),
                                }
                            }
                            let req = String::from_utf8_lossy(&raw);
                            let path = req
                                .lines()
                                .next()
                                .and_then(|l| l.split_whitespace().nth(1))
                                .unwrap_or("/")
                                .to_string();
                            let resp = r_clone
                                .lock()
                                .unwrap()
                                .get(&path)
                                .cloned()
                                .unwrap_or((404, vec![], b"not found".to_vec()));
                            let (code, headers, body) = resp;
                            let mut head = format!(
                                "HTTP/1.1 {code} OK\r\nContent-Length: {}\r\nConnection: close\r\n",
                                body.len()
                            );
                            for (k, v) in headers {
                                head.push_str(&format!("{k}: {v}\r\n"));
                            }
                            head.push_str("\r\n");
                            let _ = stream.write_all(head.as_bytes());
                            let _ = stream.write_all(&body);
                            let _ = stream.flush();
                        }
                        Err(e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                            thread::sleep(std::time::Duration::from_millis(5));
                        }
                        Err(_) => break,
                    }
                }
            });

            Self {
                base_url: format!("http://127.0.0.1:{port}"),
                routes,
                stop,
            }
        }
    }

    impl Drop for MockServer {
        fn drop(&mut self) {
            self.stop.store(true, Ordering::Relaxed);
        }
    }

    #[test]
    fn patcher_exact_lengths_and_streaming_boundaries() {
        for (old, new) in patcher::REPLACEMENTS {
            assert_eq!(old.len(), new.len());
        }

        let mut sample = Vec::new();
        sample.extend_from_slice(b"#!/usr/bin/env python\n");
        sample.extend_from_slice(&[b'A'; 35]);
        sample.extend_from_slice(b"/data/data/com.termux/files/usr/glibc/lib");
        sample.extend_from_slice(&[b'B'; 20]);
        sample.extend_from_slice(b"/data/data/com.termux/files/usr/bin");
        sample.extend_from_slice(&[b'C'; 20]);
        sample.extend_from_slice(b"/data/data/com.termux/files/home/work");

        let mut out = Vec::new();
        patcher::patch_userland_stream(Cursor::new(&sample), &mut out, true, 54).unwrap();
        let text = String::from_utf8(out).unwrap();
        assert!(text.starts_with("#!/data/data/com.seven.sins/app_u/bin/env python\n"));
        assert!(text.contains("/data/data/com.seven.sins/app_glibc00/lib"));
        assert!(text.contains("/data/data/com.seven.sins/app_u/bin"));
        assert!(text.contains("/data/data/com.seven.sins/app_hm/work"));
        assert!(!text.contains("com.termux"));

        let resolv = format!(
            "/etc/resolv.conf|x{}/etc/resolv.confx|//etc/resolv.conf|./etc/resolv.conf|/etc/resolv.conf/|/etc/resolv.conf.bak|/etc/resolv.conf",
            "Z".repeat(15)
        );
        let expected = format!(
            "etc//resolv.conf|x{}etc//resolv.confx|//etc/resolv.conf|./etc/resolv.conf|/etc/resolv.conf/|/etc/resolv.conf.bak|etc//resolv.conf",
            "Z".repeat(15)
        );
        let mut r_out = Vec::new();
        patcher::patch_resolv_stream(Cursor::new(resolv.as_bytes()), &mut r_out, 24).unwrap();
        assert_eq!(String::from_utf8(r_out).unwrap(), expected);
    }

    #[test]
    fn end_to_end_bootstrap_deb_xz_upgrade_and_antigravity() {
        let root_tmp = temp_dir("e2e");
        let paths = CorePaths {
            app_data_dir: root_tmp.clone(),
            files_dir: root_tmp.join("files"),
            cache_dir: root_tmp.join("cache"),
            glibc_dir: root_tmp.join("app_glibc00"),
            usr_dir: root_tmp.join("app_u"),
            home_dir: root_tmp.join("app_hm"),
        };
        fs::create_dir_all(&paths.files_dir).unwrap();
        fs::create_dir_all(&paths.cache_dir).unwrap();

        let mut elf_aarch64 = vec![0u8; 64];
        elf_aarch64[..4].copy_from_slice(b"\x7fELF");
        elf_aarch64[18] = 183;

        let bootstrap_zip = {
            let mut cur = Cursor::new(Vec::new());
            {
                let mut zw = ZipWriter::new(&mut cur);
                let exec_opts = SimpleFileOptions::default().unix_permissions(0o755);
                let file_opts = SimpleFileOptions::default().unix_permissions(0o644);
                zw.start_file("bin/bash", exec_opts).unwrap();
                zw.write_all(b"#!/data/data/com.termux/files/usr/bin/sh\n")
                    .unwrap();
                zw.start_file("share/man/man1/bash.1", file_opts).unwrap();
                zw.write_all(b"doc").unwrap();
                zw.start_file("var/lib/dpkg/status", file_opts).unwrap();
                zw.write_all(b"Package: bash\nVersion: 5.2\nStatus: install ok installed\n\n")
                    .unwrap();
                zw.start_file("SYMLINKS.txt", file_opts).unwrap();
                zw.write_all("bash\u{2190}./bin/sh\n".as_bytes()).unwrap();
                zw.finish().unwrap();
            }
            cur.into_inner()
        };

        let mut dep_elf = elf_aarch64.clone();
        dep_elf.extend_from_slice(b"/data/data/com.termux/files/usr/lib");
        let dep_deb = build_deb(
            &build_tar(&[TarItem::File(
                "data/data/com.termux/files/usr/lib/libdep.so",
                &dep_elf,
                0o755,
            )]),
            "data.tar.xz",
        );

        let tool_deb_v1 = build_deb(
            &build_tar(&[
                TarItem::File(
                    "data/data/com.termux/files/usr/bin/mytool",
                    b"#!/usr/bin/env bash\necho v1\n",
                    0o755,
                ),
                TarItem::Hardlink(
                    "data/data/com.termux/files/usr/bin/mytool-hard",
                    "data/data/com.termux/files/usr/bin/mytool",
                ),
                TarItem::Symlink("data/data/com.termux/files/usr/bin/mytool-sym", "mytool"),
                TarItem::File(
                    "data/data/com.termux/files/usr/share/doc/mytool/README",
                    b"prune",
                    0o644,
                ),
            ]),
            "data.tar.xz",
        );

        let tool_deb_v2 = build_deb(
            &build_tar(&[TarItem::File(
                "data/data/com.termux/files/usr/bin/mytool",
                b"#!/usr/bin/env bash\necho v2\n",
                0o755,
            )]),
            "data.tar.xz",
        );

        let mut agy_bin = elf_aarch64.clone();
        agy_bin.extend_from_slice(b"x/etc/resolv.confx");
        let agy_tgz = gzip_bytes(&build_tar(&[
            TarItem::File("readme.txt", b"ignore", 0o644),
            TarItem::File("pkg/agy.va39", &agy_bin, 0o755),
        ]));

        let server = MockServer::start(HashMap::new());
        let base = server.base_url.clone();

        {
            let mut r = server.routes.lock().unwrap();
            r.insert(
                "/bootstrap-redir".to_string(),
                (
                    302,
                    vec![("Location".to_string(), format!("{base}/bootstrap.zip"))],
                    vec![],
                ),
            );
            r.insert("/bootstrap.zip".to_string(), (200, vec![], bootstrap_zip));
            let pkg_index_v1 = format!(
                "Package: libdep\nVersion: 1.0\nFilename: pool/libdep.deb\nSize: {}\nSHA256: {}\n\n\
                 Package: mytool\nVersion: 1.0\nDepends: libdep (>= 1.0)\nFilename: pool/mytool.deb\nSize: {}\nSHA256: {}\n\n",
                dep_deb.len(),
                sha256_hex(&dep_deb),
                tool_deb_v1.len(),
                sha256_hex(&tool_deb_v1),
            );
            r.insert(
                "/apt/termux-main/dists/stable/main/binary-aarch64/Packages.gz".to_string(),
                (200, vec![], gzip_bytes(pkg_index_v1.as_bytes())),
            );
            r.insert(
                "/apt/termux-root/dists/root/stable/binary-aarch64/Packages.gz".to_string(),
                (200, vec![], gzip_bytes(b"")),
            );
            r.insert(
                "/apt/termux-main/pool/libdep.deb".to_string(),
                (200, vec![], dep_deb.clone()),
            );
            r.insert(
                "/apt/termux-main/pool/mytool.deb".to_string(),
                (200, vec![], tool_deb_v1.clone()),
            );

            let mut glibc_elf = elf_aarch64.clone();
            glibc_elf.extend_from_slice(b"/data/data/com.termux/files/usr/glibc/etc");
            for lib in installer::GLIBC_LIBS {
                r.insert(
                    format!("/core/glibc/{lib}"),
                    (200, vec![], glibc_elf.clone()),
                );
            }
            r.insert(
                "/core/certs/ca-certificates.crt".to_string(),
                (200, vec![], b"CERT".to_vec()),
            );
            r.insert(
                "/api/agy/latest".to_string(),
                (
                    200,
                    vec![],
                    format!(
                        r#"{{"tag_name":"v1.6.4","assets":[{{"name":"agy.tar.gz","browser_download_url":"{base}/releases/download/v1.6.4/agy.tar.gz"}}]}}"#
                    )
                    .into_bytes(),
                ),
            );
            r.insert(
                "/releases/download/v1.6.4/agy.tar.gz".to_string(),
                (200, vec![], agy_tgz.clone()),
            );
            r.insert(
                "/web/agy/latest".to_string(),
                (
                    302,
                    vec![("Location".to_string(), format!("{base}/web/agy/tag/v1.7.0"))],
                    vec![],
                ),
            );
            r.insert(
                "/web/agy/expanded/v1.7.0".to_string(),
                (
                    200,
                    vec![],
                    br#"<a href="/wallentx/antigravity-cli-termux/releases/download/v1.7.0/agy.tar.gz">dl</a>"#.to_vec(),
                ),
            );
            r.insert(
                "/wallentx/antigravity-cli-termux/releases/download/v1.7.0/agy.tar.gz".to_string(),
                (200, vec![], agy_tgz),
            );
        }

        let cfg = InstallerConfig {
            mirrors: vec![format!("{base}/apt")],
            repositories: InstallerConfig::default().repositories,
            bootstrap_url: format!("{base}/bootstrap-redir"),
            glibc_source: format!("{base}/core"),
            agy_release_api: format!("{base}/api/agy/latest"),
            agy_latest_web: format!("{base}/web/agy/latest"),
            agy_expanded_prefix: format!("{base}/web/agy/expanded/"),
            agy_host_prefix: base.clone(),
        };
        let http = HttpClient::new();
        let cancel = AtomicBool::new(false);

        installer::install_bootstrap(&cfg, &paths, &http, b"pass\n", b"pass\n", &cancel, |_, _| {})
            .unwrap();
        let bash = fs::read_to_string(paths.usr_dir.join("bin/bash")).unwrap();
        assert!(bash.contains("/data/data/com.seven.sins/app_u/bin/sh"));
        assert!(fs::symlink_metadata(paths.usr_dir.join("bin/sh"))
            .unwrap()
            .file_type()
            .is_symlink());
        assert!(!paths.usr_dir.join("share/man/man1/bash.1").exists());
        assert_eq!(
            installer::read_installed(&paths.usr_dir).get("bash").map(String::as_str),
            Some("5.2")
        );

        let count = installer::install_packages(
            &cfg,
            &paths,
            &http,
            &["mytool".to_string()],
            false,
            &cancel,
            |_, _| {},
        )
        .unwrap();
        assert_eq!(count, 2);
        let mytool = fs::read_to_string(paths.usr_dir.join("bin/mytool")).unwrap();
        assert!(mytool.starts_with("#!/data/data/com.seven.sins/app_u/bin/env bash"));
        assert!(mytool.contains("echo v1"));
        let hard = paths.usr_dir.join("bin/mytool-hard");
        assert!(hard.is_file());
        assert!(fs::metadata(&hard).unwrap().permissions().mode() & 0o111 != 0);
        assert!(fs::symlink_metadata(paths.usr_dir.join("bin/mytool-sym"))
            .unwrap()
            .file_type()
            .is_symlink());
        assert!(!paths.usr_dir.join("share/doc/mytool/README").exists());
        let libdep = fs::read(paths.usr_dir.join("lib/libdep.so")).unwrap();
        assert!(String::from_utf8_lossy(&libdep).contains("/data/data/com.seven.sins/app_u/lib"));

        {
            let mut r = server.routes.lock().unwrap();
            let pkg_index_v2 = format!(
                "Package: libdep\nVersion: 1.0\nFilename: pool/libdep.deb\nSize: {}\nSHA256: {}\n\n\
                 Package: mytool\nVersion: 2.0\nDepends: libdep (>= 1.0)\nFilename: pool/mytool.deb\nSize: {}\nSHA256: {}\n\n",
                dep_deb.len(),
                sha256_hex(&dep_deb),
                tool_deb_v2.len(),
                sha256_hex(&tool_deb_v2),
            );
            r.insert(
                "/apt/termux-main/dists/stable/main/binary-aarch64/Packages.gz".to_string(),
                (200, vec![], gzip_bytes(pkg_index_v2.as_bytes())),
            );
            r.insert(
                "/apt/termux-main/pool/mytool.deb".to_string(),
                (200, vec![], tool_deb_v2),
            );
        }
        let upgraded = installer::upgrade_packages(&cfg, &paths, &http, &cancel, |_, _| {}).unwrap();
        assert_eq!(upgraded, 1);
        assert!(fs::read_to_string(paths.usr_dir.join("bin/mytool"))
            .unwrap()
            .contains("echo v2"));

        let v1 = installer::install_antigravity_core(&cfg, &paths, &http, &cancel, |_, _| {}).unwrap();
        assert_eq!(v1, "v1.6.4");
        let agy_bytes = fs::read(paths.glibc_dir.join("bin/agy.va39")).unwrap();
        assert!(String::from_utf8_lossy(&agy_bytes).contains("xetc//resolv.confx"));
        let libc_bytes = fs::read(paths.glibc_dir.join("lib/libc.so.6")).unwrap();
        assert!(String::from_utf8_lossy(&libc_bytes).contains("/data/data/com.seven.sins/app_glibc00/etc"));
        assert!(paths.files_dir.join("runtime/bin/bash").exists());

        {
            let mut r = server.routes.lock().unwrap();
            r.insert("/api/agy/latest".to_string(), (403, vec![], b"rate limit".to_vec()));
        }
        let v2 = installer::install_antigravity_core(&cfg, &paths, &http, &cancel, |_, _| {}).unwrap();
        assert_eq!(v2, "v1.7.0");

        let _ = patcher::remove_tree(&root_tmp);
    }

    #[test]
    fn vault_backup_and_restore_roundtrip_and_zip_slip() {
        let root_tmp = temp_dir("vault");
        let make_paths = |sub: &str| {
            let base = root_tmp.join(sub);
            CorePaths {
                app_data_dir: base.clone(),
                files_dir: base.join("files"),
                cache_dir: base.join("cache"),
                glibc_dir: base.join("app_glibc00"),
                usr_dir: base.join("app_u"),
                home_dir: base.join("app_hm"),
            }
        };
        let src = make_paths("src");
        let dst = make_paths("dst");

        let p1 = src.home_dir.join(".agy-profiles/1/.gemini/antigravity-cli");
        let p2 = src.home_dir.join(".agy-profiles/2/.gemini/antigravity-cli");
        fs::create_dir_all(&p1).unwrap();
        fs::create_dir_all(&p2).unwrap();
        fs::write(p1.join("antigravity-oauth-token-unified"), b"tok-1").unwrap();
        fs::write(p2.join("antigravity-oauth-token-unified"), b"tok-2").unwrap();

        let mut emails = HashMap::new();
        emails.insert("2".to_string(), "user2@example.test".to_string());
        let backup = root_tmp.join("backup.zip");
        let exported = vault::export_vault_zip(&src, &backup, "2", &emails).unwrap();
        assert_eq!(exported, 2);

        let res = vault::import_vault_zip(&dst, &backup).unwrap();
        assert_eq!(res.imported_count, 2);
        assert_eq!(res.active_profile, "2");
        assert_eq!(
            res.profile_emails.get("2").map(String::as_str),
            Some("user2@example.test")
        );
        assert_eq!(
            fs::read(dst.home_dir.join(".gemini/antigravity-cli/antigravity-oauth-token-unified"))
                .unwrap(),
            b"tok-2"
        );

        let bad_zip = root_tmp.join("bad.zip");
        {
            let mut zw = ZipWriter::new(File::create(&bad_zip).unwrap());
            let opts = SimpleFileOptions::default();
            zw.start_file("profiles/1/../../evil", opts).unwrap();
            zw.write_all(b"evil").unwrap();
            zw.start_file("profiles/9/antigravity-oauth-token-unified", opts)
                .unwrap();
            zw.write_all(b"bad").unwrap();
            zw.finish().unwrap();
        }
        assert!(vault::import_vault_zip(&dst, &bad_zip).is_err());
        assert!(!root_tmp.join("evil").exists());

        let _ = patcher::remove_tree(&root_tmp);
    }
}
