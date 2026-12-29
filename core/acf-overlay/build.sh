#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
here=$PWD
mkdir -p build
tmp=$(mktemp -d "$here/build/overlay.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
cd -P ../../external/free6gc/ec/acn/acf
python3 - "$here" "$tmp" <<'PY'
import json, sys
from pathlib import Path
here, tmp = map(Path, sys.argv[1:])
main = Path.cwd() / 'cmd/service/main.go'
needle = 'acfv1.RegisterAgentCoordinationServiceServer(registrar, acf)'
s = main.read_text()
if s.count(needle) != 1 or 'acfservice.RegisterLabDissolve(' in s:
    raise SystemExit("unexpected ACF registration code")
stub = tmp / 'main.go'
stub.write_text(s.replace(needle, needle+'\n\tacfservice.RegisterLabDissolve(registrar, acf)'))
mapping = {str(main): str(stub)}
for src in here.glob('*.go.src'):
    target = Path.cwd() / 'internal/service' / src.stem
    if target.exists():
        raise SystemExit(f"overlay conflict: {target.name}")
    mapping[str(target)] = str(src)
(tmp / 'overlay.json').write_text(json.dumps({'Replace': mapping}))
PY
go build -mod=readonly -overlay="$tmp/overlay.json" -o "$here/build/acf" ./cmd/service
