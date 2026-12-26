use crate::config::{atomic_write, DaemonPaths};
use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Path, PathBuf};

const MAX_PREVIEW_BYTES: usize = 256 * 1024;
const MEMORY_START: &str = "<!-- SEVENSINS_MEMORY_START -->";
const MEMORY_END: &str = "<!-- SEVENSINS_MEMORY_END -->";

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DirEntryItem {
    pub name: String,
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct DirListing {
    pub current: String,
    pub parent: Option<String>,
    pub entries: Vec<DirEntryItem>,
    pub quick_paths: Vec<DirEntryItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct FilePreview {
    pub path: String,
    pub name: String,
    pub kind: String,
    pub mime_type: String,
    pub size: u64,
    pub content: String,
    pub truncated: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemoryItem {
    pub id: String,
    pub text: String,
    pub created_at: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct MemoryState {
    pub enabled: bool,
    pub items: Vec<MemoryItem>,
}

impl Default for MemoryState {
    fn default() -> Self {
        Self {
            enabled: true,
            items: Vec::new(),
        }
    }
}

pub fn list_directory(paths: &DaemonPaths, requested: Option<&str>) -> DirListing {
    let target = requested
        .map(str::trim)
        .filter(|s| !s.is_empty())
        .map(PathBuf::from)
        .filter(|p| p.is_dir())
        .unwrap_or_else(|| paths.default_workspace());

    let canonical = fs::canonicalize(&target).unwrap_or(target);
    let mut entries = Vec::new();
    if let Ok(rd) = fs::read_dir(&canonical) {
        for item in rd.flatten() {
            let path = item.path();
            let name = item.file_name().to_string_lossy().to_string();
            if name.starts_with('.') {
                continue;
            }
            let meta = match fs::metadata(&path) {
                Ok(m) => m,
                Err(_) => continue,
            };
            entries.push(DirEntryItem {
                name,
                path: path.to_string_lossy().to_string(),
                is_dir: meta.is_dir(),
                size: if meta.is_dir() { 0 } else { meta.len() },
            });
        }
    }

    entries.sort_by(|a, b| {
        b.is_dir
            .cmp(&a.is_dir)
            .then_with(|| a.name.to_ascii_lowercase().cmp(&b.name.to_ascii_lowercase()))
    });

    let parent = canonical
        .parent()
        .map(|p| p.to_string_lossy().to_string())
        .filter(|p| !p.is_empty() && p != &canonical.to_string_lossy());

    let mut quick_paths = Vec::new();
    let ws_dir = paths.home_dir.join("workspace");
    let _ = fs::create_dir_all(&ws_dir);
    let android_root = if Path::new("/mnt/android").is_dir() {
        Some(PathBuf::from("/mnt/android"))
    } else if Path::new("/storage/emulated/0").is_dir() {
        Some(PathBuf::from("/storage/emulated/0"))
    } else {
        None
    };

    let mut candidates: Vec<(&str, PathBuf)> = vec![
        ("Workspace", ws_dir),
        ("Linux Home", paths.home_dir.clone()),
    ];
    if let Some(ar) = android_root {
        let dl = ar.join("Download");
        candidates.push(("Android Storage", ar));
        if dl.is_dir() {
            candidates.push(("Downloads", dl));
        }
    }
    candidates.push(("Root", PathBuf::from("/")));

    for (label, p) in candidates {
        if p.is_dir() {
            quick_paths.push(DirEntryItem {
                name: label.to_string(),
                path: p.to_string_lossy().to_string(),
                is_dir: true,
                size: 0,
            });
        }
    }

    DirListing {
        current: canonical.to_string_lossy().to_string(),
        parent,
        entries,
        quick_paths,
    }
}

pub fn classify_extension(name: &str) -> (&'static str, &'static str) {
    let ext = Path::new(name)
        .extension()
        .and_then(|e| e.to_str())
        .unwrap_or("")
        .to_ascii_lowercase();
    match ext.as_str() {
        "png" => ("IMAGE", "image/png"),
        "jpg" | "jpeg" => ("IMAGE", "image/jpeg"),
        "webp" => ("IMAGE", "image/webp"),
        "gif" => ("IMAGE", "image/gif"),
        "mp4" => ("VIDEO", "video/mp4"),
        "webm" => ("VIDEO", "video/webm"),
        "mkv" => ("VIDEO", "video/x-matroska"),
        "mp3" => ("AUDIO", "audio/mpeg"),
        "wav" => ("AUDIO", "audio/wav"),
        "m4a" => ("AUDIO", "audio/mp4"),
        "ogg" => ("AUDIO", "audio/ogg"),
        "pdf" => ("PDF", "application/pdf"),
        "json" => ("FILE", "application/json"),
        "md" => ("FILE", "text/markdown"),
        "txt" | "log" | "sh" | "kt" | "java" | "py" | "rs" | "ts" | "tsx" | "js" | "jsx"
        | "c" | "h" | "cpp" | "toml" | "yaml" | "yml" | "xml" | "html" | "css" | "sql"
        | "conf" | "cfg" | "ini" => ("FILE", "text/plain"),
        _ => ("FILE", "application/octet-stream"),
    }
}

pub fn read_file_preview(raw_path: &str) -> FilePreview {
    let cleaned = raw_path.strip_prefix("file://").unwrap_or(raw_path).trim();
    let path = PathBuf::from(cleaned);
    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or(cleaned)
        .to_string();
    let (kind, mime_type) = classify_extension(&name);

    let meta = match fs::metadata(&path) {
        Ok(m) if m.is_file() => m,
        Ok(_) => {
            return FilePreview {
                path: cleaned.to_string(),
                name,
                kind: kind.to_string(),
                mime_type: mime_type.to_string(),
                size: 0,
                content: String::new(),
                truncated: false,
                error: Some("Path is a directory".to_string()),
            };
        }
        Err(e) => {
            return FilePreview {
                path: cleaned.to_string(),
                name,
                kind: kind.to_string(),
                mime_type: mime_type.to_string(),
                size: 0,
                content: String::new(),
                truncated: false,
                error: Some(format!("Cannot read file: {e}")),
            };
        }
    };

    let size = meta.len();
    if matches!(kind, "IMAGE" | "VIDEO" | "AUDIO" | "PDF") {
        return FilePreview {
            path: cleaned.to_string(),
            name,
            kind: kind.to_string(),
            mime_type: mime_type.to_string(),
            size,
            content: String::new(),
            truncated: false,
            error: None,
        };
    }

    let mut buf = Vec::new();
    match fs::File::open(&path) {
        Ok(mut f) => {
            use std::io::Read;
            let mut take = f.by_ref().take((MAX_PREVIEW_BYTES + 1) as u64);
            if let Err(e) = take.read_to_end(&mut buf) {
                return FilePreview {
                    path: cleaned.to_string(),
                    name,
                    kind: kind.to_string(),
                    mime_type: mime_type.to_string(),
                    size,
                    content: String::new(),
                    truncated: false,
                    error: Some(format!("Read error: {e}")),
                };
            }
        }
        Err(e) => {
            return FilePreview {
                path: cleaned.to_string(),
                name,
                kind: kind.to_string(),
                mime_type: mime_type.to_string(),
                size,
                content: String::new(),
                truncated: false,
                error: Some(format!("Open error: {e}")),
            };
        }
    }

    let truncated = buf.len() > MAX_PREVIEW_BYTES;
    if truncated {
        buf.truncate(MAX_PREVIEW_BYTES);
    }

    let is_binary = buf.iter().take(4096).any(|&b| b == 0);
    if is_binary {
        return FilePreview {
            path: cleaned.to_string(),
            name,
            kind: "FILE".to_string(),
            mime_type: "application/octet-stream".to_string(),
            size,
            content: String::new(),
            truncated: false,
            error: Some("Binary file preview is not supported".to_string()),
        };
    }

    FilePreview {
        path: cleaned.to_string(),
        name,
        kind: kind.to_string(),
        mime_type: mime_type.to_string(),
        size,
        content: String::from_utf8_lossy(&buf).to_string(),
        truncated,
        error: None,
    }
}

pub fn uploads_total_bytes(paths: &DaemonPaths) -> u64 {
    let mut total = 0u64;
    if let Ok(rd) = fs::read_dir(&paths.uploads_dir) {
        for entry in rd.flatten() {
            if let Ok(meta) = entry.metadata() {
                if meta.is_file() {
                    total = total.saturating_add(meta.len());
                }
            }
        }
    }
    total
}

pub fn clear_uploads(paths: &DaemonPaths) -> std::io::Result<usize> {
    let mut removed = 0usize;
    if let Ok(rd) = fs::read_dir(&paths.uploads_dir) {
        for entry in rd.flatten() {
            if entry.path().is_file() && fs::remove_file(entry.path()).is_ok() {
                removed += 1;
            }
        }
    }
    Ok(removed)
}

pub fn load_memories(paths: &DaemonPaths) -> MemoryState {
    fs::read_to_string(&paths.memories_file)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

pub fn save_and_sync_memories(paths: &DaemonPaths, state: &MemoryState) -> std::io::Result<()> {
    let raw = serde_json::to_string_pretty(state).unwrap_or_else(|_| "{}".to_string());
    atomic_write(&paths.memories_file, raw.as_bytes(), 0o644)?;

    let block = if state.enabled && !state.items.is_empty() {
        let mut lines = vec![
            MEMORY_START.to_string(),
            "# Persistent User Memories".to_string(),
        ];
        for item in &state.items {
            lines.push(format!("- {}", item.text.trim()));
        }
        lines.push(MEMORY_END.to_string());
        Some(lines.join("\n"))
    } else {
        None
    };

    let targets = [
        paths.gemini_dir().join("GEMINI.md"),
        paths.home_dir.join("AGENTS.md"),
        paths.hermes_dir().join("memories/sevensins.md"),
    ];
    for target in targets {
        let _ = sync_memory_block(&target, block.as_deref());
    }
    Ok(())
}

fn sync_memory_block(file: &Path, block: Option<&str>) -> std::io::Result<()> {
    let existing = fs::read_to_string(file).unwrap_or_default();
    let cleaned = strip_memory_block(&existing);
    let next = match block {
        Some(b) if cleaned.trim().is_empty() => format!("{b}\n"),
        Some(b) => format!("{}\n\n{b}\n", cleaned.trim_end()),
        None => {
            if cleaned.trim().is_empty() {
                String::new()
            } else {
                format!("{}\n", cleaned.trim_end())
            }
        }
    };
    if next.is_empty() && !file.exists() {
        return Ok(());
    }
    atomic_write(file, next.as_bytes(), 0o644)
}

fn strip_memory_block(input: &str) -> String {
    if let (Some(start), Some(end)) = (input.find(MEMORY_START), input.find(MEMORY_END)) {
        if end >= start {
            let mut out = String::with_capacity(input.len());
            out.push_str(&input[..start]);
            out.push_str(&input[end + MEMORY_END.len()..]);
            return out.trim().to_string();
        }
    }
    input.trim().to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn memory_sync_preserves_user_content() {
        let dir = std::env::temp_dir().join(format!("sevensins-mem-{}", uuid::Uuid::new_v4()));
        let paths = DaemonPaths::for_test(&dir);
        paths.ensure_dirs().unwrap();
        let gemini_md = paths.gemini_dir().join("GEMINI.md");
        atomic_write(&gemini_md, b"# Custom Rule\nAlways use Rust.\n", 0o644).unwrap();

        let state = MemoryState {
            enabled: true,
            items: vec![MemoryItem {
                id: "1".to_string(),
                text: "Prefer casual Indonesian".to_string(),
                created_at: 1,
            }],
        };
        save_and_sync_memories(&paths, &state).unwrap();
        let text = fs::read_to_string(&gemini_md).unwrap();
        assert!(text.contains("# Custom Rule"));
        assert!(text.contains("Prefer casual Indonesian"));

        save_and_sync_memories(&paths, &MemoryState { enabled: false, items: state.items }).unwrap();
        let cleared = fs::read_to_string(&gemini_md).unwrap();
        assert!(cleared.contains("# Custom Rule"));
        assert!(!cleared.contains("Prefer casual Indonesian"));

        let _ = fs::remove_dir_all(&dir);
    }
}
