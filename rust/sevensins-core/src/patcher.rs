use std::fs;
use std::io::{self, Read, Write};
use std::path::{Component, Path, PathBuf};

pub const APP_DATA: &str = "/data/data/com.seven.sins";
pub const TERMUX_FILES: &str = "/data/data/com.termux/files";
pub const PREFIX: &str = "/data/data/com.seven.sins/app_u";
pub const HOME: &str = "/data/data/com.seven.sins/app_hm";
pub const GLIBC: &str = "/data/data/com.seven.sins/app_glibc00";
pub const DEB_ROOT: &str = "data/data/com.termux/files/usr/";

pub const REPLACEMENTS: [(&[u8], &[u8]); 3] = [
    (b"/data/data/com.termux/files/usr/glibc", b"/data/data/com.seven.sins/app_glibc00"),
    (b"/data/data/com.termux/files/usr", b"/data/data/com.seven.sins/app_u"),
    (b"/data/data/com.termux/files/home", b"/data/data/com.seven.sins/app_hm"),
];

const MAX_OLD_LEN: usize = 37;
const SHEBANG_OLD: &[u8] = b"#!/usr/bin/env ";
const SHEBANG_NEW: &[u8] = b"#!/data/data/com.seven.sins/app_u/bin/env ";
const RESOLV_OLD: &[u8] = b"/etc/resolv.conf";
const RESOLV_NEW: &[u8] = b"etc//resolv.conf";

const PRUNE_PREFIXES: &[&str] = &[
    "share/doc/",
    "share/man/",
    "share/locale/",
    "share/info/",
    "share/gtk-doc/",
    "share/bash-completion/",
    "share/zsh/",
    "share/fish/",
    "include/",
];

const PYTHON_PRUNE_SUBDIRS: &[&str] = &[
    "test",
    "idlelib",
    "turtledemo",
    "tkinter",
    "ensurepip",
    "pydoc_data",
];

pub fn pruned(rel: &str) -> bool {
    let clean = rel.trim_start_matches("./").trim_start_matches('/');
    if clean.is_empty() {
        return true;
    }
    if PRUNE_PREFIXES
        .iter()
        .any(|p| clean == p.trim_end_matches('/') || clean.starts_with(p))
    {
        return true;
    }
    if clean.starts_with("lib/") && clean.ends_with(".a") {
        return true;
    }
    let parts: Vec<&str> = clean.split('/').collect();
    if parts.contains(&"__pycache__") {
        return true;
    }
    if parts.len() >= 3
        && parts[0] == "lib"
        && parts[1].starts_with("python3.")
        && PYTHON_PRUNE_SUBDIRS.contains(&parts[2])
    {
        return true;
    }
    false
}

pub fn safe_join(root: &Path, rel: &str) -> io::Result<PathBuf> {
    if rel.starts_with('/') {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            format!("Path escapes prefix: {rel}"),
        ));
    }
    let rel_path = Path::new(rel);
    for comp in rel_path.components() {
        match comp {
            Component::ParentDir | Component::RootDir | Component::Prefix(_) => {
                return Err(io::Error::new(
                    io::ErrorKind::InvalidInput,
                    format!("Path escapes prefix: {rel}"),
                ));
            }
            Component::CurDir | Component::Normal(_) => {}
        }
    }
    let target = root.join(rel_path);
    if let Some(parent) = target.parent() {
        fs::create_dir_all(parent)?;
        let base = fs::canonicalize(root)?;
        let canon_parent = fs::canonicalize(parent)?;
        if canon_parent != base && !canon_parent.starts_with(&base) {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                format!("Path escapes prefix: {rel}"),
            ));
        }
    }
    Ok(target)
}

pub fn patch_bytes(data: &[u8], shebang: bool) -> io::Result<Vec<u8>> {
    let mut out = Vec::with_capacity(data.len() + 32);
    patch_userland_stream(io::Cursor::new(data), &mut out, shebang, 65536)?;
    Ok(out)
}

pub fn patch_string(value: &str) -> String {
    match patch_bytes(value.as_bytes(), false) {
        Ok(b) => String::from_utf8_lossy(&b).into_owned(),
        Err(_) => value.to_string(),
    }
}

pub fn patch_userland_stream<R: Read, W: Write>(
    mut input: R,
    mut output: W,
    shebang: bool,
    buffer_size: usize,
) -> io::Result<()> {
    let cap = buffer_size.max(MAX_OLD_LEN + 16);
    let mut buf = vec![0u8; cap];
    let mut valid = 0usize;
    let mut eof = false;

    fill_buffer(&mut input, &mut buf, &mut valid, &mut eof)?;

    if shebang && valid >= SHEBANG_OLD.len() && &buf[..SHEBANG_OLD.len()] == SHEBANG_OLD {
        output.write_all(SHEBANG_NEW)?;
        let left = valid - SHEBANG_OLD.len();
        buf.copy_within(SHEBANG_OLD.len()..valid, 0);
        valid = left;
    }

    loop {
        fill_buffer(&mut input, &mut buf, &mut valid, &mut eof)?;
        if valid == 0 {
            break;
        }
        let mut i = 0usize;
        while i < valid {
            if !eof && valid - i <= MAX_OLD_LEN {
                break;
            }
            let mut replaced = false;
            for (old, new) in REPLACEMENTS {
                if i + old.len() <= valid && &buf[i..i + old.len()] == old {
                    buf[i..i + new.len()].copy_from_slice(new);
                    i += old.len();
                    replaced = true;
                    break;
                }
            }
            if !replaced {
                i += 1;
            }
        }
        if i > 0 {
            output.write_all(&buf[..i])?;
            let left = valid - i;
            buf.copy_within(i..valid, 0);
            valid = left;
        }
        if eof {
            break;
        }
    }
    Ok(())
}

pub fn patch_resolv_stream<R: Read, W: Write>(
    mut input: R,
    mut output: W,
    buffer_size: usize,
) -> io::Result<()> {
    let cap = buffer_size.max(RESOLV_OLD.len() + 8);
    let mut buf = vec![0u8; cap];
    let mut valid = 0usize;
    let mut eof = false;
    let mut prev_byte: Option<u8> = None;

    loop {
        fill_buffer(&mut input, &mut buf, &mut valid, &mut eof)?;
        if valid == 0 {
            break;
        }
        let mut i = 0usize;
        while i < valid {
            if !eof && valid - i <= RESOLV_OLD.len() {
                break;
            }
            if i + RESOLV_OLD.len() <= valid && &buf[i..i + RESOLV_OLD.len()] == RESOLV_OLD {
                let before = if i > 0 { Some(buf[i - 1]) } else { prev_byte };
                let after = if i + RESOLV_OLD.len() < valid {
                    Some(buf[i + RESOLV_OLD.len()])
                } else {
                    None
                };
                let ok_before = !matches!(before, Some(b'/' | b'.'));
                let ok_after = !matches!(after, Some(b'/' | b'.'));
                if ok_before && ok_after {
                    buf[i..i + RESOLV_NEW.len()].copy_from_slice(RESOLV_NEW);
                    i += RESOLV_OLD.len();
                    continue;
                }
            }
            i += 1;
        }
        if i > 0 {
            prev_byte = Some(buf[i - 1]);
            output.write_all(&buf[..i])?;
            let left = valid - i;
            buf.copy_within(i..valid, 0);
            valid = left;
        }
        if eof {
            break;
        }
    }
    Ok(())
}

fn fill_buffer<R: Read>(
    input: &mut R,
    buf: &mut [u8],
    valid: &mut usize,
    eof: &mut bool,
) -> io::Result<()> {
    while !*eof && *valid < buf.len() {
        let n = input.read(&mut buf[*valid..])?;
        if n == 0 {
            *eof = true;
        } else {
            *valid += n;
        }
    }
    Ok(())
}

pub fn remove_tree(path: &Path) -> io::Result<()> {
    let meta = match fs::symlink_metadata(path) {
        Ok(m) => m,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(()),
        Err(e) => return Err(e),
    };
    if meta.file_type().is_symlink() || meta.is_file() {
        fs::remove_file(path)
    } else {
        for entry in fs::read_dir(path)? {
            let entry = entry?;
            remove_tree(&entry.path())?;
        }
        fs::remove_dir(path)
    }
}

pub fn dir_size(path: &Path) -> i64 {
    let meta = match fs::symlink_metadata(path) {
        Ok(m) => m,
        Err(_) => return 0,
    };
    if meta.file_type().is_symlink() {
        return 0;
    }
    if meta.is_file() {
        return meta.len() as i64;
    }
    let mut total = 0i64;
    if let Ok(entries) = fs::read_dir(path) {
        for entry in entries.flatten() {
            total = total.saturating_add(dir_size(&entry.path()));
        }
    }
    total
}

pub fn format_bytes(bytes: i64) -> String {
    let b = bytes.max(0) as f64;
    if bytes < 1024 {
        format!("{bytes} B")
    } else if bytes < 1024 * 1024 {
        format!("{:.1} KB", b / 1024.0)
    } else {
        format!("{:.1} MB", b / (1024.0 * 1024.0))
    }
}

pub fn format_progress(done: u64, total: Option<u64>) -> String {
    match total {
        Some(t) if t > 0 => format!("{} / {}", format_bytes(done as i64), format_bytes(t as i64)),
        _ => format_bytes(done as i64),
    }
}
