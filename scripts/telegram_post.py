#!/usr/bin/env python3
from __future__ import annotations

import hashlib
import json
import os
import random
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Any

RICH_LIMIT = 32768
BANNER_PATTERNS = ("*.png", "*.jpg", "*.jpeg")

WHATS_INSIDE: dict[str, list[str]] = {
    "Multi-Agent ACP Hub": [
        "Hermes Agent (orchestrator, memory, skills, cron & coding delegation)",
        "OpenCode (dedicated coding agent via ACP)",
        "Antigravity CLI (ACP + 3-slot OAuth accounts, quota & ZIP backup/restore)",
    ],
    "Providers & Config Sync": [
        "Custom OpenAI-compatible & Anthropic-compatible endpoints + API keys",
        "Auto-sync to Hermes (~/.hermes/config.yaml + .env) & OpenCode (opencode.json)",
        "Built-in endpoint test & model discovery",
    ],
    "Droidspaces Linux Runtime": [
        "Unified static ARM64 Rust daemon (sevensinsd) managed via systemd",
        "Auto port-forwarding, /sdcard storage mount & Bearer token auth",
        "Upstream version tracker (PyPI, GitHub Releases, apt) with one-tap update",
    ],
    "Android Client": [
        "Material 3 Expressive Compose UI with dynamic palettes & fonts",
        "Voice notes, image/video/file attachments & workspace browser",
        "Live streaming markdown, thought accordions & tool approval dock",
    ],
}


def html_escape(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")


def html_escape_attr(text: str) -> str:
    return html_escape(text).replace('"', "&quot;")


def html_cell(text: str) -> str:
    return html_escape(str(text)).replace("\n", " ").strip()


def chip(text: str, style: str = "") -> str:
    style_attr = f' style="{style}"' if style else ""
    return f'<tg-button type="disabled"{style_attr}>{html_cell(text)}</tg-button>'


def link_chip(text: str, url: str, style: str = "") -> str:
    text = text.strip()
    if not (text and url):
        return chip(text or "N/A", style)
    style_attr = f' style="{style}"' if style else ""
    return f'<tg-button type="url"{style_attr} url="{html_escape_attr(url)}">{html_cell(text)}</tg-button>'


def code_block(content: str) -> str:
    fence = "```"
    while fence in content:
        fence += "`"
    return f"{fence}\n{content}\n{fence}"


def format_size(size_bytes: int) -> str:
    if size_bytes >= 1024 * 1024:
        return f"{size_bytes / (1024 * 1024):.1f} MB"
    if size_bytes >= 1024:
        return f"{size_bytes / 1024:.1f} KB"
    return f"{size_bytes} B"


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def find_banners(root_dir: Path) -> list[Path]:
    banner_dir = root_dir / "release" / "telegram" / "banner"
    if not banner_dir.is_dir():
        return []
    banners = sorted({p for pat in BANNER_PATTERNS for p in banner_dir.glob(pat) if p.is_file()})
    random.shuffle(banners)
    return banners


def build_info_table(env: dict[str, str], apk_size: str) -> str:
    app_ver = env.get("APP_VERSION", "0.2.0").strip() or "0.2.0"
    build_num = env.get("BUILD_NUMBER", "").strip()
    ver_label = f"v{app_ver} (#{build_num})" if build_num else f"v{app_ver}"
    daemon_ver = env.get("DAEMON_VERSION", app_ver).strip() or app_ver
    git_sha = env.get("GIT_SHA", "").strip()[:7] or "N/A"
    signed = env.get("SIGNED_RELEASE", "0").strip() == "1"

    rows = [
        ("Version", chip(ver_label, "primary")),
        ("Daemon", chip(f"sevensinsd v{daemon_ver}", "primary")),
        ("Commit", chip(git_sha)),
        ("Target", chip("arm64-v8a · Android 8+")),
        ("Signing", chip("Release Keystore", "success") if signed else chip("Debug Keystore", "danger")),
        ("APK Size", chip(apk_size)),
    ]
    body = "".join(f"<tr><td>{html_cell(k)}</td><td>{v}</td></tr>" for k, v in rows)
    return f"<table bordered>{body}</table>"


def stack_table() -> str:
    rows = [
        ("Agents", f'{chip("Hermes", "primary")} {chip("OpenCode", "primary")} {chip("Antigravity", "primary")}'),
        ("Providers", chip("OpenAI · Anthropic", "success")),
        ("Runtime", chip("Droidspaces Linux", "success")),
        ("Protocol", chip("ACP JSON-RPC + WS")),
    ]
    body = "".join(f"<tr><td>{html_cell(k)}</td><td>{v}</td></tr>" for k, v in rows)
    return f"<table bordered>{body}</table>"


def compose_markdown(
    env: dict[str, str],
    apk_name: str,
    apk_size: str,
    apk_sha256: str,
    *,
    banner_ids: list[str] = (),
) -> str:
    app_ver = env.get("APP_VERSION", "0.2.0").strip() or "0.2.0"
    run_mode = env.get("RUN_MODE", "Build").strip().upper()
    release_mode = run_mode == "RELEASE"

    apk_header = f'<table bordered><tr><th>{chip(f"sevensins v{app_ver} (arm64-v8a)", "primary")}</th></tr></table>'
    download_lines = [
        "<details>",
        '<summary><tg-button type="disabled" style="primary">Download</tg-button></summary>',
        "",
        apk_header,
        "",
        "![](tg://document?id=apk1)",
        "",
        code_block(f"File: {apk_name}\nSHA-256: {apk_sha256}"),
        "</details>",
    ]
    downloads = "\n".join(download_lines)

    parts: list[str] = []
    if banner_ids:
        slides = "\n".join(f'<img src="tg://photo?id={bid}" tg-spoiler/>' for bid in banner_ids)
        parts.append(f"<tg-slideshow>\n{slides}\n</tg-slideshow>")

    parts.append(f"# sevensins | v{app_ver}")
    parts.append("> Multi-Agent Android Client · Droidspaces Linux · ARM64")

    if release_mode:
        inside_lines = [
            "<details>",
            '<summary><tg-button type="disabled" style="primary">What\'s Inside?</tg-button></summary>',
            "",
        ]
        for category, items in WHATS_INSIDE.items():
            inside_lines.extend(["<details>", f"<summary>{html_cell(category)}</summary>", ""])
            for item in items:
                inside_lines.append(f"- {item}")
            inside_lines.append("</details>")
        inside_lines.append("</details>")
        parts.append("\n".join(inside_lines))

    parts.append(build_info_table(env, apk_size))
    parts.append(stack_table())
    parts.append(downloads)

    raw_cl = env.get("CHANGELOG", "").strip()
    if raw_cl:
        entries = [e.strip() for e in raw_cl.split(";") if e.strip()]
        if entries:
            parts.append(code_block("Changelog\n" + "\n".join(f"\u2022 {e}" for e in entries)))

    if release_mode:
        parts.append("\\#sevensins \\#Android \\#Droidspaces")

    return "\n\n".join(p for p in parts if p) + "\n"


def build_post_payload(
    apk_path: Path,
    apk_name: str,
    env: dict[str, str],
    banners: list[Path],
) -> tuple[dict[str, Any], list[str], str]:
    apk_size = format_size(apk_path.stat().st_size)
    apk_sha = sha256_file(apk_path)
    banner_ids = [f"banner{i}" for i in range(1, len(banners) + 1)]
    markdown = compose_markdown(env, apk_name, apk_size, apk_sha, banner_ids=banner_ids)
    if len(markdown) > RICH_LIMIT:
        raise RuntimeError(f"post_card: {len(markdown)} chars exceeds {RICH_LIMIT}")

    media: list[dict[str, Any]] = [
        {"id": f"banner{i}", "media": {"type": "photo", "media": f"attach://banner_file{i}"}}
        for i in range(1, len(banners) + 1)
    ]
    media.append({"id": "apk1", "media": {"type": "document", "media": "attach://apk_file"}})

    specs = [f"banner_file{i}=@{path}" for i, path in enumerate(banners, 1)]
    specs.append(f"apk_file=@{apk_path};filename={apk_name}")

    print(f"[ok] post_card ready: {apk_name} ({apk_size}), banners={len(banners)}, {len(markdown)} chars")
    return {"markdown": markdown, "media": media}, specs, apk_sha


def telegram_api_call(
    api_base: str,
    bot_token: str,
    method: str,
    label: str,
    form_args: list[str],
    *,
    timeout: int = 600,
    max_retries: int = 3,
) -> dict[str, Any]:
    with tempfile.NamedTemporaryFile(delete=False) as tmp:
        resp_path = Path(tmp.name)
    try:
        for attempt in range(1, max_retries + 1):
            proc = subprocess.run(
                [
                    "curl", "-s", "-o", str(resp_path), "-w", "%{http_code}",
                    "--max-time", str(timeout), "--retry", "0",
                    "-X", "POST", f"{api_base}/bot{bot_token}/{method}",
                    *form_args,
                ],
                capture_output=True,
                text=True,
                check=False,
            )
            http_code = proc.stdout.strip() if proc.returncode == 0 else "000"
            body = resp_path.read_text(encoding="utf-8", errors="replace") if resp_path.is_file() else ""
            parsed: dict[str, Any] = {}
            try:
                parsed = json.loads(body) if body.strip() else {}
            except ValueError:
                pass

            if http_code == "200" and parsed.get("ok") is True:
                return parsed

            if http_code not in ("000", "429", "500", "502", "503", "504"):
                raise RuntimeError(f"{label} FAILED: HTTP {http_code} (non-retryable). Response: {body}")

            print(f"[warn] {label} failed: HTTP {http_code} — retrying ({attempt}/{max_retries}). {proc.stderr.strip()}")
            if attempt < max_retries:
                retry_after = parsed.get("parameters", {}).get("retry_after")
                sleep_secs = int(retry_after) if isinstance(retry_after, (int, float)) and retry_after > 0 else (2 ** attempt)
                time.sleep(sleep_secs)

        raise RuntimeError(f"{label} failed after {max_retries} attempts")
    finally:
        resp_path.unlink(missing_ok=True)


def write_github_summary(content: str) -> None:
    summary_path = os.environ.get("GITHUB_STEP_SUMMARY", "").strip()
    if not summary_path:
        return
    with open(summary_path, "a", encoding="utf-8") as f:
        f.write(content.rstrip() + "\n\n")


def main() -> int:
    dry_run = "--dry-run" in sys.argv[1:]
    env = dict(os.environ)

    delivery = env.get("DELIVERY_TARGET", "Private").strip()
    if delivery.lower() == "skip":
        print("[skip] DELIVERY_TARGET=Skip — skipping Telegram delivery")
        return 0

    apk_path_raw = env.get("APK_PATH", "").strip()
    if not apk_path_raw:
        print("[fail] APK_PATH is not set", file=sys.stderr)
        return 1
    apk_path = Path(apk_path_raw)
    if not apk_path.is_file():
        print(f"[fail] APK not found at {apk_path}", file=sys.stderr)
        return 1

    apk_name = env.get("APK_NAME", "").strip() or apk_path.name
    run_mode = env.get("RUN_MODE", "Build").strip().upper()
    if run_mode not in ("BUILD", "RELEASE"):
        print(f"[fail] Unknown RUN_MODE '{run_mode}' — expected Build or Release", file=sys.stderr)
        return 1

    root_dir = Path(env.get("ROOT_DIR", os.getcwd()))
    banners = find_banners(root_dir) if run_mode == "RELEASE" else []
    payload, specs, apk_sha = build_post_payload(apk_path, apk_name, env, banners)

    if dry_run:
        print("=== MARKDOWN ===")
        print(payload["markdown"])
        print("=== MEDIA ===")
        print(json.dumps(payload["media"], indent=2))
        print("=== SPECS ===")
        for s in specs:
            print(" ", s)
        return 0

    bot_token = env.get("TELEGRAM_BOT_TOKEN", "").strip()
    if not bot_token:
        print("[warn] Skipping Telegram post: TELEGRAM_BOT_TOKEN secret not set")
        return 0

    api_base = env.get("TELEGRAM_API_BASE", "https://api.telegram.org").rstrip("/")
    upload_timeout = int(env.get("TELEGRAM_UPLOAD_TIMEOUT", "600"))
    max_retries = int(env.get("TELEGRAM_MAX_RETRIES", "3"))

    thread_id = ""
    if delivery == "Private":
        chat_id = env.get("TELEGRAM_PERSONAL_CHAT_ID", "").strip()
        if not chat_id:
            print("[fail] DELIVERY_TARGET=Private but TELEGRAM_PERSONAL_CHAT_ID secret not set", file=sys.stderr)
            return 1
        label = "Private post"
    elif delivery == "Community":
        if run_mode == "RELEASE":
            chat_id = env.get("TELEGRAM_CHANNEL_ID", "").strip() or env.get("TELEGRAM_CHAT_ID", "").strip()
            if not chat_id:
                print("[fail] DELIVERY_TARGET=Community (Release) but neither TELEGRAM_CHANNEL_ID nor TELEGRAM_CHAT_ID is set", file=sys.stderr)
                return 1
            if not env.get("TELEGRAM_CHANNEL_ID", "").strip():
                thread_id = env.get("THREAD_ID_INPUT", "").strip() or env.get("TELEGRAM_THREAD_ID", "").strip()
            label = "Channel post" if env.get("TELEGRAM_CHANNEL_ID", "").strip() else "Community post"
        else:
            chat_id = env.get("TELEGRAM_CHAT_ID", "").strip()
            thread_id = env.get("THREAD_ID_INPUT", "").strip() or env.get("TELEGRAM_THREAD_ID", "").strip()
            if not chat_id:
                print("[fail] DELIVERY_TARGET=Community but TELEGRAM_CHAT_ID secret not set", file=sys.stderr)
                return 1
            label = "Community post"
    else:
        print(f"[fail] Unknown DELIVERY_TARGET '{delivery}' — expected Private, Community, or Skip", file=sys.stderr)
        return 1

    with tempfile.NamedTemporaryFile(mode="w", suffix=".json", delete=False, encoding="utf-8") as tmp:
        json.dump(payload, tmp, ensure_ascii=False)
        payload_path = Path(tmp.name)

    try:
        form_args = ["-F", f"chat_id={chat_id}", "-F", f"rich_message=<{payload_path}"]
        for spec in specs:
            form_args.extend(["-F", spec])
        if thread_id:
            form_args.extend(["-F", f"message_thread_id={thread_id}"])

        print(f"[info] Sending {label} ({run_mode}) via {api_base} ({len(specs)} attachment(s))...")
        resp = telegram_api_call(
            api_base,
            bot_token,
            "sendRichMessage",
            label,
            form_args,
            timeout=upload_timeout,
            max_retries=max_retries,
        )
        msg_id = resp.get("result", {}).get("message_id", "")
        print(f"[ok] Sent {label} (message_id={msg_id})")
        write_github_summary(
            "\n".join([
                f"### Telegram Delivery — {label}",
                "",
                f"- **Mode**: `{run_mode}` · **Target**: `{delivery}` · **Message ID**: `{msg_id}`",
                f"- **APK**: `{apk_name}` · **SHA-256**: `{apk_sha[:16]}...`",
            ])
        )
    finally:
        payload_path.unlink(missing_ok=True)

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
