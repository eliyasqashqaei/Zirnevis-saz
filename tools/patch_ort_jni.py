#!/usr/bin/env python3
"""Make the ONNX Runtime Java JNI bridge match sherpa-onnx's libonnxruntime.so.

sherpa-onnx's AAR bundles libonnxruntime.so 1.27.1, which exports symbols under
the version node VERS_1.27.1.  onnxruntime-android 1.27.0's JNI bridge
(libonnxruntime4j_jni.so) asks the linker for VERS_1.27.0, so Android refuses
to load it ("cannot locate symbol OrtGetApiBase").  A patch release keeps the
same ABI, so only the version name and its ELF hash in .gnu.version_r need to
change (both names have the same length).
"""
import os
import struct
import sys

OLD = b"VERS_1.27.0\x00"
NEW = b"VERS_1.27.1\x00"
TARGET = "libonnxruntime4j_jni.so"


def elf_hash(name: bytes) -> int:
    h = 0
    for c in name:
        h = ((h << 4) + c) & 0xFFFFFFFF
        g = h & 0xF0000000
        if g:
            h ^= g >> 24
        h &= ~g
    return h & 0xFFFFFFFF


def patch_file(path: str) -> bool:
    with open(path, "rb") as fh:
        data = bytearray(fh.read())
    if len(data) < 64 or data[:4] != b"\x7fELF" or data[4] != 2:
        return False
    endian = "<" if data[5] == 1 else ">"
    e_shoff = struct.unpack_from(endian + "Q", data, 0x28)[0]
    e_shentsize, e_shnum, e_shstrndx = struct.unpack_from(endian + "HHH", data, 0x3A)
    sections = []
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        fields = struct.unpack_from(endian + "IIQQQQIIQQ", data, off)
        sections.append({"name": fields[0], "offset": fields[4], "size": fields[5]})
    shstr = sections[e_shstrndx]
    names = {}
    for sec in sections:
        start = shstr["offset"] + sec["name"]
        end = data.index(b"\x00", start)
        names[data[start:end].decode("ascii", "replace")] = sec
    ver = names.get(".gnu.version_r")
    dyn = names.get(".dynstr")
    if ver is None or dyn is None:
        return False
    dyn_off = dyn["offset"]
    off = ver["offset"]
    end = off + ver["size"]
    changed = False
    while off + 16 <= end:
        _version, vn_cnt, _file, vn_aux, vn_next = struct.unpack_from(endian + "HHIII", data, off)
        aux = off + vn_aux
        for _ in range(vn_cnt):
            if aux + 16 > end:
                break
            _vna_hash, _flags, _other, vna_name, vna_next = struct.unpack_from(endian + "IHHII", data, aux)
            name_off = dyn_off + vna_name
            if data[name_off:name_off + len(OLD)] == OLD:
                data[name_off:name_off + len(NEW)] = NEW
                struct.pack_into(endian + "I", data, aux, elf_hash(NEW[:-1]))
                changed = True
            if vna_next == 0:
                break
            aux += vna_next
        if vn_next == 0:
            break
        off += vn_next
    if changed:
        with open(path, "wb") as fh:
            fh.write(data)
    return changed


def main(args):
    if not args:
        print("usage: patch_ort_jni.py <dir-or-file> ...", file=sys.stderr)
        return 2
    patched = 0
    for root in args:
        if os.path.isfile(root):
            files = [root]
        else:
            files = []
            for base, _dirs, names in os.walk(root):
                if TARGET in names:
                    files.append(os.path.join(base, TARGET))
        for path in files:
            try:
                if patch_file(path):
                    patched += 1
                    print("patched", path)
            except Exception as exc:  # noqa: BLE001
                print("failed to patch %s: %s" % (path, exc), file=sys.stderr)
                return 1
    if patched == 0:
        print("note: no %s with VERS_1.27.0 found (already patched or not present)" % TARGET)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
