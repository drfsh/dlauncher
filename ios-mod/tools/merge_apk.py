#!/usr/bin/env python3
"""Copy the original APK entry by entry (same order, same compression) while swapping in the
patched classes.dex / classes2.dex from the apktool rebuild and adding the ios.anim helper as the
next free classesN.dex. Old signature files are dropped; apksigner signs the result.

The versionCode in the binary AndroidManifest.xml is raised by one. On boot, Android then prefers
the modded system copy over a Play Store / GetApps update of the launcher sitting in /data, and
drops that update while keeping the launcher's data (home screen layout).

Usage: merge_apk.py original.apk rebuilt.apk helper.dex out.apk
"""
import re
import struct
import sys
import zipfile

SIG = re.compile(r"^META-INF/([^/]+\.(SF|RSA|DSA|EC)|MANIFEST\.MF)$", re.I)
DEX = re.compile(r"^classes(\d*)\.dex$")
VERSION_CODE_ATTR = 0x0101021B  # android:versionCode
TYPE_INT_DEC = 0x10


def bump_version_code(manifest):
    """Find the android:versionCode attribute of <manifest> in binary XML and add 1."""
    data = bytearray(manifest)
    # Resource map chunk (type 0x0180) lists the attribute resource ids by string index.
    pos = 8
    res_ids = []
    while pos < len(data):
        ctype, hsize, csize = struct.unpack_from("<HHI", data, pos)
        if ctype == 0x0180:
            n = (csize - hsize) // 4
            res_ids = list(struct.unpack_from("<%dI" % n, data, pos + hsize))
            break
        pos += csize
    if VERSION_CODE_ATTR not in res_ids:
        raise SystemExit("versionCode attribute id not in manifest resource map")
    name_idx = res_ids.index(VERSION_CODE_ATTR)
    # Walk XML start-element chunks (0x0102) until <manifest> attributes reveal versionCode.
    pos = 8
    while pos < len(data):
        ctype, hsize, csize = struct.unpack_from("<HHI", data, pos)
        if ctype == 0x0102:
            ext = pos + hsize
            attr_start, attr_size, attr_count = struct.unpack_from("<HHH", data, ext + 8)
            for i in range(attr_count):
                a = ext + attr_start + i * attr_size
                ns, name, raw, vsize, res0, vtype, vdata = struct.unpack_from("<IIIHBBI", data, a)
                if name == name_idx:
                    if vtype != TYPE_INT_DEC:
                        raise SystemExit(f"versionCode has unexpected type {vtype:#x}")
                    struct.pack_into("<I", data, a + 16, vdata + 1)
                    return bytes(data), vdata, vdata + 1
        pos += csize
    raise SystemExit("versionCode attribute not found")


def main():
    if len(sys.argv) != 5:
        print(__doc__)
        sys.exit(2)
    orig_path, rebuilt_path, helper_path, out_path = sys.argv[1:]
    with zipfile.ZipFile(rebuilt_path) as rb:
        rebuilt = {n: rb.read(n) for n in rb.namelist() if DEX.match(n)}
    with open(helper_path, "rb") as f:
        helper = f.read()

    with zipfile.ZipFile(orig_path) as src, zipfile.ZipFile(out_path, "w") as dst:
        orig_dex = [n for n in src.namelist() if DEX.match(n)]
        if sorted(orig_dex) != sorted(rebuilt):
            sys.exit(f"dex set changed: original {orig_dex} rebuilt {sorted(rebuilt)}")
        nums = [int(DEX.match(n).group(1) or 1) for n in orig_dex]
        helper_name = f"classes{max(nums) + 1}.dex"
        for info in src.infolist():
            name = info.filename
            if SIG.match(name):
                continue
            if name in rebuilt:
                data = rebuilt[name]
            elif name == "AndroidManifest.xml":
                data, old, new = bump_version_code(src.read(name))
                print(f"versionCode {old} -> {new}")
            else:
                data = src.read(name)
            zi = zipfile.ZipInfo(name, date_time=info.date_time)
            zi.compress_type = info.compress_type
            zi.external_attr = info.external_attr
            zi.create_system = info.create_system
            dst.writestr(zi, data)
        zi = zipfile.ZipInfo(helper_name, date_time=(2009, 1, 1, 0, 0, 0))
        zi.compress_type = zipfile.ZIP_DEFLATED
        dst.writestr(zi, helper)
    print(f"merged: replaced {sorted(rebuilt)}, added {helper_name}")


if __name__ == "__main__":
    main()
