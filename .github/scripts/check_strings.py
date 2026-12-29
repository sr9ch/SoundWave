"""Check English coverage and Android format arguments without an SDK."""
import re
from collections import Counter
from pathlib import Path
from xml.etree import ElementTree

RES = Path("android/app/src/main/res")
ARG = re.compile(r"%(?!%)(?:(\d+)\$)?[-#+ 0,(]*\d*(?:\.\d+)?([a-zA-Z])")


def read(folder):
    entries = {}
    for entry in ElementTree.parse(RES / folder / "strings.xml").getroot():
        if entry.get("translatable") == "false":
            continue
        key = (entry.tag, entry.attrib["name"])
        if key in entries:
            raise SystemExit(f"{folder}: duplicate {key}")
        variants = list(entry) if entry.tag == "plurals" else [entry]
        if entry.tag == "plurals":
            required = {"one", "other"} if folder == "values-en" else {"one", "few", "many", "other"}
            missing = required - {v.get("quantity") for v in variants}
            if missing:
                raise SystemExit(f"{folder}: missing plural forms {sorted(missing)} in {key}")
        signatures = []
        for variant in variants:
            text = "".join(variant.itertext()).strip()
            if not text or (folder == "values-en" and re.search("[А-Яа-яЁё]", text)):
                raise SystemExit(f"{folder}: check translation of {key}")
            signatures.append(Counter((position or str(i), kind)
                                      for i, (position, kind) in enumerate(
                                          ARG.findall(text.replace("%%", "")), start=1)))
        if not signatures or any(sig != signatures[0] for sig in signatures):
            raise SystemExit(f"{folder}: inconsistent arguments in {key}")
        entries[key] = signatures[0]
    return entries


ru, en = read("values"), read("values-en")
mismatch = sorted(k for k in ru.keys() | en.keys() if ru.get(k) != en.get(k))
if mismatch:
    raise SystemExit(f"Check RU/EN keys and format arguments: {mismatch}")
print(f"RU/EN: {len(ru)} matching resources")
