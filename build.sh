#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
ide=${IDE_HOME:-"$HOME/Applications/PyCharm.app/Contents"}
if [[ ! -d "$ide" && -z "${IDE_HOME:-}" ]]; then ide=/Applications/PyCharm.app/Contents; fi
jdk=${JDK_HOME:-"$ide/jbr/Contents/Home"}
db="$ide/plugins/DatabaseTools/lib"
if [[ ! -x "$jdk/bin/javac" || ! -f "$db/database-plugin.jar" ]]; then
  echo 'Set IDE_HOME to PyCharm Contents and JDK_HOME to a JDK 25 home.' >&2
  exit 1
fi
cp="$ide/lib/*:$db/*:$db/modules/*"
mkdir -p build
out=$(mktemp -d build/classes.XXXXXX)
trap 'rm -rf "$out"' EXIT
"$jdk/bin/javac" -proc:none -encoding UTF-8 --release 21 -cp "$cp" -d "$out" src/main/java/dev/srikur/db/*.java
python3 - "$out" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
with ZipFile("build/PasswordFromCommand.jar", "w", ZIP_DEFLATED) as jar:
    for root in (Path(sys.argv[1]), Path("src/main/resources")):
        for entry in sorted(root.rglob("*")):
            if entry.is_file():
                jar.write(entry, entry.relative_to(root))
PY
"$jdk/bin/javac" -proc:none --release 21 -cp "build/PasswordFromCommand.jar:$cp" -d "$out" src/test/java/dev/srikur/db/*.java
"$jdk/bin/java" -ea -cp "build/PasswordFromCommand.jar:$out:$cp" dev.srikur.db.PluginTest
echo 'Built build/PasswordFromCommand.jar'
