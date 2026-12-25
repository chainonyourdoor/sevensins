import io
import lzma
import os
import sys
sys.dont_write_bytecode = True
import tarfile
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "assets", "vpkg"))
import debs


def make_deb(files, links=()):
    raw = io.BytesIO()
    with tarfile.open(fileobj=raw, mode="w") as tar:
        for name, data, mode in files:
            info = tarfile.TarInfo(name)
            info.size, info.mode = len(data), mode
            tar.addfile(info, io.BytesIO(data))
        for name, target in links:
            info = tarfile.TarInfo(name)
            info.type, info.linkname = tarfile.SYMTYPE, target
            tar.addfile(info)
    body = lzma.compress(raw.getvalue())
    header = f"{'data.tar.xz':<16}{0:<12}{0:<6}{0:<6}{'100644':<8}{len(body):<10}`\n".encode()
    return b"!<arch>\n" + header + body + b"\n" * (len(body) % 2)


class Userland(unittest.TestCase):
    def test_replacements_keep_length(self):
        for old, new in debs.REPLACEMENTS:
            self.assertEqual(len(old), len(new))

    def test_patch_binary_and_shebang(self):
        blob = b"\x7fELF\0/data/data/com.termux/files/usr/lib\0"
        self.assertEqual(len(debs.patch(blob)), len(blob))
        self.assertIn(b"com.seven.sins/app_u/lib\0", debs.patch(blob))
        self.assertTrue(debs.patch(b"#!/usr/bin/env python\n").startswith(b"#!/data/data/com.seven.sins/app_u/bin/env "))

    def test_extract(self):
        root = debs.DEB_ROOT
        deb = make_deb(
            [("./" + root + "bin/x", b"#!/data/data/com.termux/files/usr/bin/sh\n", 0o700), ("./" + root + "share/man/x", b"m", 0o644)],
            [("./" + root + "bin/y", "x")],
        )
        with tempfile.TemporaryDirectory() as out:
            debs.extract(deb, out)
            with open(os.path.join(out, "bin/x"), "rb") as handle:
                self.assertIn(b"com.seven.sins/app_u/bin/sh", handle.read())
            self.assertEqual(os.readlink(os.path.join(out, "bin/y")), "x")
            self.assertFalse(os.path.exists(os.path.join(out, "share/man/x")))
            self.assertTrue(os.access(os.path.join(out, "bin/x"), os.X_OK))

    def test_extract_rejects_escape(self):
        deb = make_deb([(debs.DEB_ROOT + "../../evil", b"x", 0o644)])
        with tempfile.TemporaryDirectory() as out, self.assertRaises(ValueError):
            debs.extract(deb, out)

    def test_resolve_order_virtual_and_installed(self):
        index = debs.parse_index(
            "Package: a\nVersion: 1\nDepends: b (>= 1), virt | c\n\nPackage: b\nVersion: 1\n\n"
            "Package: c\nVersion: 1\nProvides: virt\n\nPackage: d\nVersion: 1\nDepends: a\n"
        )
        self.assertEqual([r["Package"] for r in debs.resolve(["d"], index, {})], ["b", "c", "a", "d"])
        self.assertEqual([r["Package"] for r in debs.resolve(["a"], index, {"b": "1", "c": "1"})], ["a"])
        with self.assertRaises(KeyError):
            debs.resolve(["zzz"], index, {})


if __name__ == "__main__":
    unittest.main()
