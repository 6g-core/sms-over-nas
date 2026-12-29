#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
sdk=${ANDROID_HOME:-"$HOME/android-sdk"}
bt="$sdk/build-tools/35.0.0"
jar="$sdk/platforms/android-35/android.jar"
mkdir -p build
work=$(mktemp -d "$PWD/build/work.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/gen" "$work/dex"
python3 - "$work/gen/Lab.java" <<'PY'
import base64, ipaddress, os, pathlib, sys
nci=int(os.environ['SMS_NCI'])
if not 0 <= nci < 2**36:
    raise ValueError('invalid SMS_NCI')
key=os.environ['ACN_CORE_SPKI']
if not base64.b64decode(key, validate=True):
    raise ValueError('empty ACN_CORE_SPKI')
ping=os.getenv('SMS_PING_IP','')
if ping:
    ping=str(ipaddress.IPv4Address(ping))
pathlib.Path(sys.argv[1]).write_text(f'''package lab.smsnas;
final class Lab {{
    static final long NCI = {nci}L;
    static final String CORE = "{key}";
    static final String PING_IP = "{ping}";
}}
''')
PY
"$bt/aapt" package -f -m -M AndroidManifest.xml -S res -I "$jar" -J "$work/gen" -F "$work/raw.apk"
javac --release 11 -encoding UTF-8 -classpath "$jar" -d "$work/classes" *.java "$work/gen/Lab.java" "$work/gen/lab/smsnas/R.java"
"$bt/d8" --min-api 29 --lib "$jar" --output "$work/dex" "$work/classes/lab/smsnas/"*.class
(cd "$work/dex" && "$bt/aapt" add ../raw.apk classes.dex)
"$bt/zipalign" -f 4 "$work/raw.apk" build/sms-over-nas-unsigned.apk
