import gzip
import hashlib
import io
import json
import lzma
import os
import shutil
import tarfile
import urllib.request

APP_DATA = b"/data/data/com.seven.sins"
TERMUX_FILES = b"/data/data/com.termux/files"
PREFIX = (APP_DATA + b"/app_u").decode()
HOME = (APP_DATA + b"/app_hm").decode()
GLIBC = (APP_DATA + b"/app_glibc00").decode()

REPLACEMENTS = [
    (TERMUX_FILES + b"/usr/glibc", APP_DATA + b"/app_glibc00"),
    (TERMUX_FILES + b"/usr", APP_DATA + b"/app_u"),
    (TERMUX_FILES + b"/home", APP_DATA + b"/app_hm"),
]

MIRRORS = [
    "https://packages-cf.termux.dev/apt",
    "https://packages.termux.dev/apt",
]

REPOSITORIES = {
    "termux-main": "dists/stable/main/binary-aarch64/Packages.gz",
    "termux-root": "dists/root/stable/binary-aarch64/Packages.gz",
}
DEB_ROOT = "data/data/com.termux/files/usr/"
PRUNE = ("share/doc/", "share/man/", "share/info/", "share/locale/", "share/gtk-doc/", "include/")


def patch(data):
    for old, new in REPLACEMENTS:
        if len(old) != len(new):
            raise ValueError(f"length mismatch for {old!r}")
        data = data.replace(old, new)
    if data.startswith(b"#!/usr/bin/env "):
        data = b"#!" + PREFIX.encode() + b"/bin/env " + data[len(b"#!/usr/bin/env "):]
    return data


def pruned(rel):
    return rel.startswith(PRUNE) or (rel.startswith("lib/") and rel.endswith(".a")) or "__pycache__" in rel.split("/")


def inside(root, rel):
    target = os.path.join(root, rel)
    parent = os.path.realpath(os.path.dirname(target))
    base = os.path.realpath(root)
    if parent != base and not parent.startswith(base + os.sep):
        raise ValueError(f"path escapes prefix: {rel}")
    return target


def fetch(url, timeout=120):
    request = urllib.request.Request(url, headers={"User-Agent": "sevensins"})
    token = os.environ.get("GITHUB_TOKEN")
    if token and url.startswith("https://api.github.com/"):
        request.add_header("Authorization", f"Bearer {token}")
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read()


def parse_index(text):
    packages = {}
    for stanza in text.split("\n\n"):
        record = {}
        for line in stanza.splitlines():
            if line[:1] not in ("", " ") and ":" in line:
                key, value = line.split(":", 1)
                record[key] = value.strip()
        if "Package" in record:
            packages[record["Package"]] = record
    return packages


def load_repository(repository, path):
    error = None
    for mirror in MIRRORS:
        base = f"{mirror}/{repository}"
        try:
            index = parse_index(gzip.decompress(fetch(f"{base}/{path}")).decode("utf-8", "replace"))
        except OSError as caught:
            error = caught
            continue
        for record in index.values():
            record["_mirror"] = base
        return index
    raise RuntimeError(f"no mirror reachable for {repository}: {error}")


def load_index():
    combined = {}
    for repository, path in REPOSITORIES.items():
        for name, record in load_repository(repository, path).items():
            combined.setdefault(name, record)
    return combined


def clause_names(clause):
    return [part.split()[0].split(":")[0] for part in clause.split("|") if part.strip()]


def resolve(wanted, index, installed):
    provides = {}
    for name, record in index.items():
        for clause in record.get("Provides", "").split(","):
            for virtual in clause_names(clause):
                provides.setdefault(virtual, []).append(name)

    def real(name):
        if name in index:
            return name
        return next(iter(provides.get(name, [])), None)

    missing = [item for item in wanted if real(item) is None]
    if missing:
        raise KeyError(", ".join(missing))

    ordered, seen = [], set()

    def visit(name):
        if name in seen:
            return
        seen.add(name)
        record = index[name]
        for field in ("Pre-Depends", "Depends"):
            for clause in record.get(field, "").split(","):
                options = [real(n) for n in clause_names(clause)]
                options = [o for o in options if o]
                if not options or any(o in installed or o in seen for o in options):
                    continue
                visit(options[0])
        ordered.append(record)

    for item in wanted:
        name = real(item)
        if name not in installed:
            visit(name)
    return ordered


def download(record):
    data = fetch(f"{record['_mirror']}/{record['Filename']}", 300)
    if hashlib.sha256(data).hexdigest() != record["SHA256"]:
        raise RuntimeError(f"checksum mismatch: {record['Package']}")
    return data


def data_member(deb):
    stream = io.BytesIO(deb)
    if stream.read(8) != b"!<arch>\n":
        raise ValueError("not a deb archive")
    while True:
        header = stream.read(60)
        if len(header) < 60:
            raise ValueError("deb has no data member")
        name = header[:16].decode().strip().rstrip("/")
        size = int(header[48:58])
        body = stream.read(size + size % 2)[:size]
        if name.startswith("data.tar"):
            if name.endswith(".xz"):
                return lzma.decompress(body)
            return body


def replace_path(target):
    if os.path.islink(target) or os.path.isfile(target):
        os.unlink(target)


def extract(deb, root):
    hardlinks = []
    with tarfile.open(fileobj=io.BytesIO(data_member(deb)), mode="r:*") as tar:
        for member in tar.getmembers():
            name = member.name
            while name.startswith(("./", "/")):
                name = name[1:] if name.startswith("/") else name[2:]
            if not name.startswith(DEB_ROOT):
                continue
            rel = name[len(DEB_ROOT):].rstrip("/")
            if not rel or pruned(rel):
                continue
            target = inside(root, rel)
            if member.isdir():
                os.makedirs(target, exist_ok=True)
                continue
            os.makedirs(os.path.dirname(target), exist_ok=True)
            if member.issym():
                replace_path(target)
                os.symlink(patch(member.linkname.encode()).decode(), target)
            elif member.islnk():
                hardlinks.append((member.linkname.lstrip("./"), target))
            elif member.isfile():
                replace_path(target)
                with open(target, "wb") as out:
                    out.write(patch(tar.extractfile(member).read()))
                os.chmod(target, 0o755 if member.mode & 0o111 else 0o644)
    for source, target in hardlinks:
        if source.startswith(DEB_ROOT):
            replace_path(target)
            shutil.copy2(inside(root, source[len(DEB_ROOT):]), target)


def installed_path(root):
    return os.path.join(root, "var", "lib", "vpkg", "installed.json")


def read_installed(root):
    try:
        with open(installed_path(root)) as handle:
            return json.load(handle)
    except FileNotFoundError:
        return {}


def write_installed(root, installed):
    os.makedirs(os.path.dirname(installed_path(root)), exist_ok=True)
    with open(installed_path(root) + ".tmp", "w") as handle:
        json.dump(installed, handle, indent=1, sort_keys=True)
    os.replace(installed_path(root) + ".tmp", installed_path(root))


def install(wanted, root, index, log=print):
    installed = read_installed(root)
    for record in resolve(wanted, index, installed):
        log(f"installing {record['Package']} {record['Version']}")
        extract(download(record), root)
        installed[record["Package"]] = record["Version"]
        write_installed(root, installed)
