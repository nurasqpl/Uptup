#!/usr/bin/env python3
"""Lists the undefined symbols of a link log (GNU ld or lld) and prints them as GitHub annotations.

usage: undefined_symbols.py <link.log> <out.txt>
Writes the distinct names to out.txt, one per line, and prints at most 9 notices of 3500 bytes each (GitHub shows at most
10 annotations per check run, and cuts each at about 4 KB). The names are the whole text after "undefined symbol:" (lld)
or inside the quotes after "undefined reference to" (GNU ld), so C++ names with spaces stay whole.
"""
import re
import sys

log_path, out_path = sys.argv[1], sys.argv[2]
names = []
pat_lld = re.compile(r"undefined symbol: (.+)$")
pat_ld = re.compile(r"undefined reference to `(.+)'$")
with open(log_path, encoding="utf-8", errors="replace") as f:
    for line in f:
        line = line.rstrip("\n")
        m = pat_lld.search(line) or pat_ld.search(line)
        if m:
            names.append(m.group(1).strip())
names = sorted(set(names))
with open(out_path, "w", encoding="utf-8") as f:
    f.write("\n".join(names) + ("\n" if names else ""))
print(f"distinct undefined symbols: {len(names)}")

text = " | ".join(names)
parts = []
while text:
    cut = min(len(text), 3500)
    if cut < len(text):
        sp = text.rfind(" | ", 0, cut)
        if sp > 0:
            cut = sp + 3
    parts.append(text[:cut])
    text = text[cut:]
for i, part in enumerate(parts[:9], 1):
    print(f"::notice::undefined ({i}/{len(parts)}): {part}")
