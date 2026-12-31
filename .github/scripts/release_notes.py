"""Print the release section for the version declared in the Android project."""
import re
import sys
from pathlib import Path

gradle = Path("android/app/build.gradle.kts").read_text(encoding="utf-8")
version = re.search(r'versionName = .*?getOrElse\("([^"]+)"\)', gradle)
code = re.compile(r'versionCode = .*?getOrElse\(([1-9]\d*)\)')
current = code.search(gradle)
if not version or not current:
    raise SystemExit("Missing Android versionName or versionCode")
for source in sys.argv[2:]:
    previous = code.search(Path(source).read_text(encoding="utf-8"))
    if not previous or int(current[1]) <= int(previous[1]):
        raise SystemExit("Increase versionCode above the previous release, including previews")
name = version[1]
number = r"(?:0|[1-9][0-9]{0,8})"
identifier = r"(?:0|[1-9][0-9]*|[0-9]*[A-Za-z-][0-9A-Za-z-]*)"
if not re.fullmatch(rf"{number}\.{number}\.{number}(?:-{identifier}(?:\.{identifier})*)?", name):
    raise SystemExit("Use X.Y.Z or X.Y.Z-preview.N")
if len(sys.argv) > 1 and sys.argv[1] != f"v{name}":
    raise SystemExit(f"Tag must match Android version v{name}")

sections = re.split(r"^## ", Path("CHANGELOG.md").read_text(encoding="utf-8"), flags=re.M)
matches = [s for s in sections[1:] if s.startswith(f"[{name}](")]
if len(matches) != 1 or not (body := matches[0].partition("\n")[2].strip()):
    raise SystemExit(f"Add one nonempty CHANGELOG section for {name}")
print(body)
