#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

PROFILE_ARG=()
while [[ $# -gt 0 ]]; do
    case "$1" in
        --profile)
            PROFILE_ARG=("--profile" "$2")
            shift 2
            ;;
        -h|--help)
            echo "Usage: $0 [--profile <mc_version>]"
            exit 0
            ;;
        *)
            echo "Unknown argument: $1" >&2
            exit 2
            ;;
    esac
done

discover_jdk() {
    local major="$1"
    local env_var="JAVA_${major}_HOME"
    if [[ -n "${!env_var:-}" && -x "${!env_var}/bin/java" ]]; then
        echo "${!env_var}"
        return 0
    fi
    local candidates=(
        "/opt/java-${major}"
        "/opt/homebrew/opt/openjdk@${major}/libexec/openjdk.jdk/Contents/Home"
        "/Users/rin/Library/Java/JavaVirtualMachines/temurin-${major}.jdk/Contents/Home"
    )
    for c in "${candidates[@]}"; do
        if [[ -x "${c}/bin/java" ]]; then
            echo "${c}"
            return 0
        fi
    done
    local glob_match
    for glob_match in \
        /usr/lib/jvm/temurin-"${major}"-jdk-* \
        /opt/homebrew/Cellar/openjdk@"${major}"/*/libexec/openjdk.jdk/Contents/Home \
        "${HOME}"/.gradle/jdks/*-"${major}"-*/Contents/Home; do
        if [[ -x "${glob_match}/bin/java" ]]; then
            echo "${glob_match}"
            return 0
        fi
    done
    return 1
}

export JAVA_17_HOME="$(discover_jdk 17)"
export JAVA_21_HOME="$(discover_jdk 21)"
export JAVA_25_HOME="$(discover_jdk 25)"
# Gradle 9.9 + fabric-loom 1.20+ run the daemon on JDK 25; Java 17/21 targets use Gradle toolchains.
export JAVA_HOME="$JAVA_25_HOME"
INSTALLATIONS_PATHS="${JAVA_17_HOME},${JAVA_21_HOME},${JAVA_25_HOME}"

echo "=== [1/3] Build full release matrix + per-JAR audits + 1.21.1 contract & parity tests ==="
python3 scripts/build-matrix.py ${PROFILE_ARG[@]+"${PROFILE_ARG[@]}"}

if [[ ${#PROFILE_ARG[@]} -eq 0 ]]; then
    echo ""
    echo "=== [2/3] Running MC 26.4.1 NeoForge bytecode contract, side-isolation & 56B vertex parity tests ==="
    ./gradlew :neoforge:test \
        --rerun-tasks \
        -Pminecraft_version=26.4.1 \
        -Ploader=neoforge \
        "-Porg.gradle.java.installations.paths=${INSTALLATIONS_PATHS}" \
        --no-configuration-cache \
        --max-workers=2

    echo ""
    echo "=== [3/3] Verifying release directory inventory matches profiles.json ==="
    python3 - <<'PY'
import json
from pathlib import Path

root = Path(".")
profiles = json.loads((root / "profiles.json").read_text())
version = next(
    line.split("=", 1)[1].strip()
    for line in (root / "gradle.properties").read_text().splitlines()
    if line.startswith("mod_version=")
)
expected = {
    f"tapetum-{version}+{mc}-{loader}.jar"
    for mc, prof in profiles.items()
    for loader in prof["loaders"]
}
releases_dir = root / "build/releases"
actual = {p.name for p in releases_dir.glob("*.jar")}
if actual != expected:
    missing = sorted(expected - actual)
    extra = sorted(actual - expected)
    raise SystemExit(f"Release inventory mismatch! missing={missing}, extra={extra}")
print(f"OK: {len(actual)} clean release JARs verified in {releases_dir}:")
for name in sorted(actual):
    size = (releases_dir / name).stat().st_size
    print(f"  - {name} ({size:,} bytes)")
PY
fi

echo ""
echo "ALL TAPETUM VERIFICATION GATES PASSED."
