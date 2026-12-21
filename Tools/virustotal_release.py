#!/usr/bin/env python3
"""Automate VirusTotal scanning and GitHub release notes generation for MirrlyGram APKs.

Supports APKs > 32 MiB via VirusTotal API v3 /files/upload_url using streaming
HTTP uploads (no extra third-party Python packages required).
"""

from __future__ import annotations

import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

OFFICIAL_CERT_SHA256 = (
    "003269CB7012DF3761E7D392795CC355024339A4B21B3FB575A4C92BCCDD2516"
)
OFFICIAL_CERT_COLON = ":".join(
    OFFICIAL_CERT_SHA256[i : i + 2] for i in range(0, len(OFFICIAL_CERT_SHA256), 2)
)
GITHUB_REPO = "joycecurcirt539-dot/MirrlyGram"
VT_API_BASE = "https://www.virustotal.com/api/v3"
VT_DIRECT_UPLOAD_LIMIT = 32 * 1024 * 1024  # 32 MiB
CHUNK_SIZE = 256 * 1024
HTTP_TIMEOUT_SECONDS = 300


def log(msg: str) -> None:
    print(f"[MirrlyVT]: {msg}", flush=True)


def fail(msg: str) -> None:
    raise SystemExit(f"[MirrlyVT ERROR]: {msg}")


def read_local_property(repo_root: Path, key: str) -> str:
    local_props = repo_root / "local.properties"
    if not local_props.is_file():
        return ""
    pattern = re.compile(r"^\s*" + re.escape(key) + r"\s*[=:]\s*(.*?)\s*$")
    for line in local_props.read_text(encoding="utf-8", errors="replace").splitlines():
        m = pattern.match(line)
        if m and m.group(1):
            return re.sub(r"\\(.)", r"\1", m.group(1)).strip()
    return ""


def resolve_vt_api_key(repo_root: Path) -> str:
    env_key = os.environ.get("VT_API_KEY", "").strip()
    if env_key:
        return env_key
    return read_local_property(repo_root, "VT_API_KEY")


def find_apksigner(repo_root: Path) -> Path | None:
    sdk_dir = (
        read_local_property(repo_root, "sdk.dir")
        or os.environ.get("ANDROID_HOME", "").strip()
        or os.environ.get("ANDROID_SDK_ROOT", "").strip()
    )
    if not sdk_dir:
        return None
    build_tools = Path(sdk_dir) / "build-tools"
    if not build_tools.is_dir():
        return None
    candidates: list[Path] = []
    exe_names = ["apksigner.bat", "apksigner"] if os.name == "nt" else ["apksigner"]
    for ver_dir in sorted(build_tools.iterdir(), reverse=True):
        if not ver_dir.is_dir():
            continue
        for exe_name in exe_names:
            candidate = ver_dir / exe_name
            if candidate.is_file():
                candidates.append(candidate)
    return candidates[0] if candidates else None


def verify_apk_certificate(apksigner: Path | None, apk_path: Path) -> tuple[bool, str]:
    if apksigner is None:
        return False, "apksigner not found in Android SDK build-tools"
    proc = subprocess.run(
        [str(apksigner), "verify", "--print-certs", str(apk_path)],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    output = (proc.stdout or "") + "\n" + (proc.stderr or "")
    if proc.returncode != 0:
        return False, f"apksigner failed ({proc.returncode}): {output.strip()}"
    match = re.search(r"SHA-256 digest:\s*([0-9a-fA-F]{64})", output)
    if not match:
        return False, "Could not extract certificate SHA-256 from apksigner output"
    cert_sha = match.group(1).upper()
    return cert_sha == OFFICIAL_CERT_SHA256, cert_sha


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(1024 * 1024)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest().upper()


def format_size(size_bytes: int) -> str:
    mb = size_bytes / (1024 * 1024)
    return f"{mb:.1f} MB"


def detect_arch_label(name: str) -> tuple[int, str, str]:
    lower = name.lower()
    if "universal" in lower:
        return (0, "universal", "Универсальная сборка (ARM64 + ARMv7), подходит для любого устройства.")
    if "arm64" in lower:
        return (1, "arm64-v8a", "Сборка для современных 64-битных устройств ARM (меньший размер файла).")
    if "armeabi-v7a" in lower or "armv7" in lower:
        return (2, "armeabi-v7a", "Сборка для 32-битных устройств ARM.")
    if "x86_64" in lower:
        return (3, "x86_64", "Сборка для 64-битных эмуляторов и устройств x86_64.")
    if "x86" in lower:
        return (4, "x86", "Сборка для 32-битных эмуляторов x86.")
    return (9, "apk", "Установочный пакет Android.")


def vt_request_json(
    method: str,
    url: str,
    api_key: str,
    retries: int = 3,
) -> tuple[int, dict]:
    headers = {
        "x-apikey": api_key,
        "Accept": "application/json",
        "User-Agent": "MirrlyGram-Release-Scanner/1.0",
    }
    for attempt in range(1, retries + 1):
        req = urllib.request.Request(url, method=method, headers=headers)
        try:
            with urllib.request.urlopen(req, timeout=60) as resp:
                raw = resp.read().decode("utf-8", errors="replace")
                return resp.status, (json.loads(raw) if raw.strip() else {})
        except urllib.error.HTTPError as e:
            raw = e.read().decode("utf-8", errors="replace") if e.fp else ""
            if e.code == 404:
                return 404, {}
            if e.code in (429, 500, 502, 503, 504) and attempt < retries:
                sleep_sec = 5 * attempt
                log(f"VirusTotal HTTP {e.code}, retrying in {sleep_sec}s...")
                time.sleep(sleep_sec)
                continue
            try:
                err_json = json.loads(raw) if raw.strip() else {}
            except ValueError:
                err_json = {"raw": raw[:300]}
            return e.code, err_json
        except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
            if attempt < retries:
                sleep_sec = 3 * attempt
                log(f"Network error ({e}), retrying in {sleep_sec}s...")
                time.sleep(sleep_sec)
                continue
            raise
    return 0, {}


def stream_multipart_upload(upload_url: str, file_path: Path, api_key: str) -> dict:
    parsed = urllib.parse.urlsplit(upload_url)
    if parsed.scheme != "https" or not parsed.netloc:
        fail(f"Invalid VirusTotal upload URL: {upload_url}")

    boundary = f"----MirrlyVTBoundary{uuid.uuid4().hex}"
    filename = file_path.name
    preamble = (
        f"--{boundary}\r\n"
        f'Content-Disposition: form-data; name="file"; filename="{filename}"\r\n'
        f"Content-Type: application/vnd.android.package-archive\r\n\r\n"
    ).encode("utf-8")
    epilogue = f"\r\n--{boundary}--\r\n".encode("utf-8")
    file_size = file_path.stat().st_size
    total_length = len(preamble) + file_size + len(epilogue)

    path_with_query = parsed.path or "/"
    if parsed.query:
        path_with_query += f"?{parsed.query}"

    conn = http.client.HTTPSConnection(parsed.netloc, timeout=HTTP_TIMEOUT_SECONDS)
    try:
        conn.putrequest("POST", path_with_query)
        conn.putheader("x-apikey", api_key)
        conn.putheader("Accept", "application/json")
        conn.putheader("User-Agent", "MirrlyGram-Release-Scanner/1.0")
        conn.putheader("Content-Type", f"multipart/form-data; boundary={boundary}")
        conn.putheader("Content-Length", str(total_length))
        conn.endheaders()

        conn.send(preamble)
        sent = 0
        last_pct = -1
        with file_path.open("rb") as f:
            while True:
                chunk = f.read(CHUNK_SIZE)
                if not chunk:
                    break
                conn.send(chunk)
                sent += len(chunk)
                pct = int((sent * 100) / max(1, file_size))
                if pct >= last_pct + 20 or sent == file_size:
                    last_pct = pct
                    log(f"  Upload {filename}: {pct}% ({format_size(sent)} / {format_size(file_size)})")
        conn.send(epilogue)

        resp = conn.getresponse()
        body = resp.read().decode("utf-8", errors="replace")
        if resp.status < 200 or resp.status >= 300:
            fail(f"VirusTotal upload failed for {filename} (HTTP {resp.status}): {body[:400]}")
        return json.loads(body) if body.strip() else {}
    finally:
        conn.close()


def extract_stats_summary(stats: dict | None) -> str:
    if not stats:
        return ""
    malicious = int(stats.get("malicious", 0) or 0)
    suspicious = int(stats.get("suspicious", 0) or 0)
    undetected = int(stats.get("undetected", 0) or 0)
    harmless = int(stats.get("harmless", 0) or 0)
    flagged = malicious + suspicious
    total = flagged + undetected + harmless
    if total <= 0:
        return ""
    return f"{flagged}/{total}"


def scan_or_lookup_apk(
    apk_path: Path,
    sha256_upper: str,
    api_key: str,
    wait_analysis: bool,
    wait_timeout: int,
    rescan: bool,
) -> dict:
    sha_lower = sha256_upper.lower()
    gui_url = f"https://www.virustotal.com/gui/file/{sha_lower}"

    status, payload = vt_request_json("GET", f"{VT_API_BASE}/files/{sha_lower}", api_key)
    stats_summary = ""
    analysis_id = ""

    if status == 200:
        attrs = payload.get("data", {}).get("attributes", {})
        stats_summary = extract_stats_summary(attrs.get("last_analysis_stats"))
        if rescan:
            log(f"Requesting rescan for {apk_path.name}...")
            r_status, r_payload = vt_request_json(
                "POST", f"{VT_API_BASE}/files/{sha_lower}/analyse", api_key
            )
            if r_status in (200, 201, 202):
                analysis_id = r_payload.get("data", {}).get("id", "")
        else:
            log(f"Found existing VirusTotal report for {apk_path.name}: {stats_summary or 'cached'}")
    elif status == 404:
        size = apk_path.stat().st_size
        if size > VT_DIRECT_UPLOAD_LIMIT:
            log(f"Requesting large-file upload URL for {apk_path.name} ({format_size(size)})...")
            u_status, u_payload = vt_request_json("GET", f"{VT_API_BASE}/files/upload_url", api_key)
            if u_status != 200 or not u_payload.get("data"):
                fail(f"Failed to obtain VirusTotal upload_url (HTTP {u_status})")
            upload_url = u_payload["data"]
        else:
            upload_url = f"{VT_API_BASE}/files"

        log(f"Uploading {apk_path.name} to VirusTotal...")
        up_payload = stream_multipart_upload(upload_url, apk_path, api_key)
        analysis_id = up_payload.get("data", {}).get("id", "")
    else:
        fail(f"VirusTotal lookup failed for {apk_path.name} (HTTP {status})")

    if wait_analysis and analysis_id:
        deadline = time.monotonic() + wait_timeout
        log(f"Waiting for VirusTotal analysis of {apk_path.name}...")
        while time.monotonic() < deadline:
            a_status, a_payload = vt_request_json(
                "GET", f"{VT_API_BASE}/analyses/{urllib.parse.quote(analysis_id, safe='')}", api_key
            )
            if a_status == 200:
                a_attrs = a_payload.get("data", {}).get("attributes", {})
                a_state = a_attrs.get("status", "")
                if a_state == "completed":
                    stats_summary = extract_stats_summary(a_attrs.get("stats"))
                    log(f"Analysis completed for {apk_path.name}: {stats_summary or 'done'}")
                    break
            time.sleep(10)
        else:
            log(f"Analysis still queued for {apk_path.name}; permanent VT link is already active.")

    return {
        "name": apk_path.name,
        "path": str(apk_path),
        "size_bytes": apk_path.stat().st_size,
        "sha256": sha256_upper,
        "vt_url": gui_url,
        "vt_stats": stats_summary,
    }


def build_verification_sections(entries: list[dict], cert_sha256_colon: str) -> list[str]:
    lines: list[str] = []
    lines.append("## 1. Контрольные отпечатки SHA-256 и VirusTotal")
    for item in entries:
        stats_note = f" ({item['vt_stats']})" if item.get("vt_stats") else ""
        lines.append(f"* **{item['name']}** ({format_size(item['size_bytes'])})")
        lines.append(f"  * **SHA-256**: `{item['sha256']}`")
        lines.append(f"  * **VirusTotal**: {item['vt_url']}{stats_note}")
    lines.append(f"* **SHA-256 подписи (Release)**: `{cert_sha256_colon}`")
    lines.append("")
    lines.append("---")
    lines.append("## 2. Назначение установочных пакетов (APK)")
    for item in entries:
        _, _, desc = detect_arch_label(item["name"])
        lines.append(f"* **{item['name']}**: {desc}")
    return lines


def build_release_notes(
    summary: str,
    entries: list[dict],
    extra_notes: str,
    cert_sha256_colon: str,
) -> str:
    lines: list[str] = []
    lines.append(summary.strip() or "Обновление клиента MirrlyGram с проверкой контрольных сумм.")
    lines.append("")
    lines.append("---")
    lines.extend(build_verification_sections(entries, cert_sha256_colon))
    if extra_notes.strip():
        lines.append("")
        lines.append("---")
        lines.append("## 3. Ключевые изменения")
        lines.append(extra_notes.strip())
    lines.append("")
    return "\n".join(lines)


def merge_with_existing_notes(existing_body: str, entries: list[dict], cert_sha256_colon: str) -> str:
    body = existing_body.strip()
    if not body:
        return build_release_notes("", entries, "", cert_sha256_colon)
    sec_lines = build_verification_sections(entries, cert_sha256_colon)
    return body + "\n\n---\n" + "\n".join(sec_lines) + "\n"


def collect_apks(release_dir: Path, explicit_apks: list[str] | None) -> list[Path]:
    if explicit_apks:
        files = [Path(p).resolve() for p in explicit_apks]
        for f in files:
            if not f.is_file():
                fail(f"APK file not found: {f}")
    else:
        if not release_dir.is_dir():
            fail(f"Release directory not found: {release_dir}")
        files = [
            p
            for p in release_dir.iterdir()
            if p.is_file()
            and p.name.lower().endswith(".apk")
            and "-debug" not in p.name.lower()
        ]
    if not files:
        fail("No release APK files found.")
    files.sort(key=lambda p: (detect_arch_label(p.name)[0], p.name.lower()))
    return files


def publish_to_github(
    repo: str,
    tag: str,
    notes_file: Path,
    apks: list[Path],
    title: str | None,
) -> None:
    gh = shutil.which("gh")
    if not gh:
        fail("GitHub CLI ('gh') is not installed or not in PATH.")
    view = subprocess.run(
        [gh, "release", "view", tag, "--repo", repo],
        capture_output=True,
        text=True,
        check=False,
    )
    if view.returncode == 0:
        log(f"Updating existing GitHub release {tag}...")
        upload_cmd = [gh, "release", "upload", tag, "--repo", repo, "--clobber", *[str(a) for a in apks]]
        subprocess.run(upload_cmd, check=True)
        edit_cmd = [gh, "release", "edit", tag, "--repo", repo, "--notes-file", str(notes_file)]
        if title:
            edit_cmd.extend(["--title", title])
        subprocess.run(edit_cmd, check=True)
    else:
        log(f"Creating GitHub release {tag}...")
        create_cmd = [
            gh,
            "release",
            "create",
            tag,
            "--repo",
            repo,
            "--title",
            title or f"MirrlyGram {tag}",
            "--notes-file",
            str(notes_file),
            *[str(a) for a in apks],
        ]
        subprocess.run(create_cmd, check=True)
    log(f"GitHub release {tag} updated successfully.")


def main() -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(
        description="Verify APK signatures, scan APKs on VirusTotal, and generate/publish release notes."
    )
    parser.add_argument("--release-dir", default=str(repo_root / "release"))
    parser.add_argument("--apk", action="append", help="Specific APK file(s) to process")
    parser.add_argument("--tag", default="", help="Release tag (e.g. v13.4.0)")
    parser.add_argument("--title", default="", help="Optional GitHub release title")
    parser.add_argument("--summary", default="", help="Short 5-10 word release summary")
    parser.add_argument("--notes-file", default="", help="Optional file with changelog body")
    parser.add_argument("--merge-existing", default="", help="Existing GitHub release body file to append VT/SHA sections into")
    parser.add_argument("--out-notes", default="", help="Output markdown path for release notes")
    parser.add_argument("--repo", default=GITHUB_REPO)
    parser.add_argument("--wait", action="store_true", help="Wait for queued VirusTotal analyses")
    parser.add_argument("--wait-timeout", type=int, default=180)
    parser.add_argument("--rescan", action="store_true", help="Force VirusTotal rescan for existing files")
    parser.add_argument("--publish", action="store_true", help="Publish/update GitHub release via gh CLI")
    parser.add_argument("--dry-run", action="store_true", help="Compute hashes and check certs without network calls")
    parser.add_argument("--allow-any-cert", action="store_true", help="Skip strict official certificate check")
    args = parser.parse_args()

    apks = collect_apks(Path(args.release_dir), args.apk)
    apksigner = find_apksigner(repo_root)

    api_key = "" if args.dry_run else resolve_vt_api_key(repo_root)
    if not args.dry_run and not api_key:
        fail(
            "VT_API_KEY is not configured. Set VT_API_KEY environment variable "
            "or add VT_API_KEY=... to local.properties."
        )

    entries: list[dict] = []
    cert_display = OFFICIAL_CERT_COLON

    for apk in apks:
        cert_ok, cert_info = verify_apk_certificate(apksigner, apk)
        if apksigner is not None:
            if not cert_ok and not args.allow_any_cert:
                fail(
                    f"{apk.name} is NOT signed with the official release certificate!\n"
                    f"  Expected: {OFFICIAL_CERT_SHA256}\n"
                    f"  Actual:   {cert_info}"
                )
            if len(cert_info) == 64 and all(c in "0123456789ABCDEFabcdef" for c in cert_info):
                cert_display = ":".join(cert_info[i : i + 2].upper() for i in range(0, 64, 2))
            log(f"Verified signing cert for {apk.name}: {cert_display}")
        else:
            log(f"Warning: {cert_info}; proceeding without apksigner check.")

        file_sha = sha256_file(apk)
        log(f"SHA-256 {apk.name}: {file_sha}")

        if args.dry_run:
            entries.append(
                {
                    "name": apk.name,
                    "path": str(apk),
                    "size_bytes": apk.stat().st_size,
                    "sha256": file_sha,
                    "vt_url": f"https://www.virustotal.com/gui/file/{file_sha.lower()}",
                    "vt_stats": "dry-run",
                }
            )
        else:
            entries.append(
                scan_or_lookup_apk(
                    apk_path=apk,
                    sha256_upper=file_sha,
                    api_key=api_key,
                    wait_analysis=args.wait,
                    wait_timeout=args.wait_timeout,
                    rescan=args.rescan,
                )
            )

    extra_notes = ""
    if args.notes_file:
        nf = Path(args.notes_file)
        if not nf.is_file():
            fail(f"Notes file not found: {nf}")
        extra_notes = nf.read_text(encoding="utf-8")

    if args.merge_existing:
        existing_file = Path(args.merge_existing)
        if not existing_file.is_file():
            fail(f"Existing notes file not found: {existing_file}")
        markdown = merge_with_existing_notes(
            existing_body=existing_file.read_text(encoding="utf-8", errors="replace"),
            entries=entries,
            cert_sha256_colon=cert_display,
        )
    else:
        markdown = build_release_notes(
            summary=args.summary,
            entries=entries,
            extra_notes=extra_notes,
            cert_sha256_colon=cert_display,
        )

    out_path = (
        Path(args.out_notes)
        if args.out_notes
        else repo_root / "Tools" / "temp" / f"release_notes_{args.tag or 'latest'}.md"
    )
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(markdown, encoding="utf-8")
    log(f"Release notes written to: {out_path}")

    print("\n" + markdown)

    if args.publish:
        if not args.tag:
            fail("--tag is required when --publish is set.")
        if args.dry_run:
            log("Dry-run enabled; skipping GitHub release publish.")
        else:
            publish_to_github(
                repo=args.repo,
                tag=args.tag,
                notes_file=out_path,
                apks=apks,
                title=args.title or None,
            )

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
