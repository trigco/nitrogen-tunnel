#!/usr/bin/env python3
"""API-27 compat guard: flag Java/Android symbols newer than
minSdk 26 in app sources, unless an SDK_INT guard covers
them. Curated list of the symbols that actually bite this
codebase (BigInteger.TWO shipped and crashed Md's API 27
phone in v0.8.65). Kotlin-stdlib lookalikes (String.repeat,
Collection.toList, isBlank) are NOT flagged: they ship in
the stdlib, not the platform.

Exit 1 on any unguarded hit. This is a tripwire, not a
replacement for Android lint NewApi.
"""
import re
import sys
from pathlib import Path

# (regex, min API, note)
RULES = [
    (r"BigInteger\.TWO\b", 33, "use BigInteger.valueOf(2)"),
    (r"\.applicationProtocols?\b", 29, "ALPN; guard SDK_INT>=29, reflect below"),
    (r"\breadAllBytes\s*\(", 33, "InputStream.readAllBytes"),
    (r"\btransferTo\s*\(", 33, "InputStream.transferTo"),
    (r"\bList\.of\s*\(", 30, "java.util.List.of"),
    (r"\bSet\.of\s*\(", 30, "java.util.Set.of"),
    (r"\bMap\.of\s*\(", 30, "java.util.Map.of"),
    (r"\bHexFormat\b", 34, "java.util.HexFormat"),
    (r"\bFiles\.readString\s*\(", 34, "java.nio.file.Files.readString"),
    (r"\bFiles\.writeString\s*\(", 34, "java.nio.file.Files.writeString"),
    (r"(?<![\w.])(?![A-Z])\w+\.formatted\s*\(", 34, "String.formatted"),
    (r"\bMath\.clamp\s*\(", 35, "Math.clamp"),
    (r"\bObjects\.requireNonNullElse\b", 33, "Objects.requireNonNullElse"),
    (r"\bString\.join\s*\(", 26, "ok at 26, listed to prove scan runs"),
    (r"\bsetAlpnProtocols\s*\(", 29, "direct call; must stay reflective"),
    (r"\bgetAlpnSelectedProtocol\s*\(", 29, "direct call; must stay reflective"),
]

MIN_SDK = 26
GUARD = re.compile(r"SDK_INT\s*>=\s*(\d+)")


def main(root: Path) -> int:
    bad = []
    checked = 0
    for path in sorted(root.rglob("*.kt")):
        lines = path.read_text(errors="replace").splitlines()
        for i, line in enumerate(lines):
            code = line.split("//")[0]
            for pattern, api, note in RULES:
                if api <= MIN_SDK:
                    continue
                if not re.search(pattern, code):
                    continue
                checked += 1
                window = "\n".join(lines[max(0, i - 4): i + 1])
                guards = [int(g) for g in GUARD.findall(window)]
                if any(g >= api for g in guards):
                    print(f"OK guarded  {path}:{i+1} API{api} {line.strip()}")
                else:
                    bad.append((path, i + 1, api, note, line.strip()))
                    print(f"FAIL        {path}:{i+1} API{api} {note}: {line.strip()}")
    print(f"api27-guard: {checked} newer-API call sites, {len(bad)} unguarded")
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(Path(sys.argv[1] if len(sys.argv) > 1 else "app/src/main/java")))
