import struct, sys
b = open(sys.argv[1], "rb").read(); p = 0
def i32():
    global p; v = struct.unpack_from("<i", b, p)[0]; p += 4; return v
def i64():
    global p; v = struct.unpack_from("<q", b, p)[0]; p += 8; return v
def s():
    global p; n = i32(); v = b[p:p + n].decode("utf-8"); p += n; return v
def symtab():
    assert i32() == 2125658996; s(); i64(); n = i64()
    return [(s(), i64()) for _ in range(n)]
assert i32() == 2125659606; s(); s(); i32(); flags = i32(); p += 8 + 8 + 8 + 8
isy = symtab() if flags & 1 else None
osy = symtab() if flags & 2 else None
tab = osy or isy
with open(sys.argv[2], "w") as f:
    for w, k in tab: f.write(f"{w} {k}\n")
print(len(tab), "words", tab[:3])
