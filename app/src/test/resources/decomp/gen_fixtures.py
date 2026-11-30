#!/usr/bin/env python3
"""Regenerate the decompiler test fixtures.

Requires gcc, binutils (readelf) and `pip install capstone`.
    python3 gen_fixtures.py
Produces sample_O0 / sample_O2 (ELF) and sample_O0.asm / sample_O2.asm (one section per
function: a `@@ name addr` header followed by `addr<TAB>hexbytes<TAB>mnemonic<TAB>operands`).
"""
import os, re, subprocess, capstone

here = os.path.dirname(os.path.abspath(__file__))
src = os.path.join(here, "sample.c")

def build(opt, out):
    subprocess.run(["gcc", opt, "-o", os.path.join(here, out), src], check=True)

def dump(elf, out):
    syms = subprocess.run(["readelf", "-sW", elf], capture_output=True, text=True).stdout
    secs = subprocess.run(["readelf", "-SW", elf], capture_output=True, text=True).stdout
    data = open(elf, "rb").read()
    for l in secs.splitlines():
        m = re.match(r"\s*\[\s*\d+\]\s+(\S+)\s+\S+\s+([0-9a-f]+)\s+([0-9a-f]+)\s+([0-9a-f]+)", l)
        if m and m.group(1) == ".text":
            sa, so, ss = int(m.group(2), 16), int(m.group(3), 16), int(m.group(4), 16)
    md = capstone.Cs(capstone.CS_ARCH_X86, capstone.CS_MODE_64)
    md.skipdata = True
    funcs = []
    for l in syms.splitlines():
        p = l.split()
        if len(p) >= 8 and p[3] == "FUNC" and int(p[2]) > 0 and p[6] != "UND":
            addr, size = int(p[1], 16), int(p[2])
            if sa <= addr < sa + ss:
                funcs.append((addr, size, p[7].split("@")[0]))
    with open(out, "w") as f:
        for addr, size, name in sorted(funcs):
            f.write("@@ %s 0x%x\n" % (name, addr))
            off = so + (addr - sa)
            for i in md.disasm(data[off:off + size], addr):
                f.write("%x\t%s\t%s\t%s\n" % (i.address, i.bytes.hex(), i.mnemonic, i.op_str))

for opt, name in (("-O0", "sample_O0"), ("-O2", "sample_O2")):
    build(opt, name)
    dump(os.path.join(here, name), os.path.join(here, name + ".asm"))
