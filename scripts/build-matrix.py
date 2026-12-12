#!/usr/bin/env python3
"""Build all supported loader/version targets from profiles.json and audit every JAR."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import zipfile

ROOT = Path(__file__).resolve().parents[1]
MAX_JAR_BYTES = 256 * 1024
REQUIRED_ENTRIES = (
    "icon.png",
    "assets/tapetum/icon.png",
    "tapetum.mixins.json",
    "assets/tapetum/lang/en_us.json",
    "assets/tapetum/lang/zh_cn.json",
    "assets/tapetum/lang/zh_tw.json",
    "assets/tapetum/lang/ja_jp.json",
)
FORBIDDEN_PATTERNS = (
    "com/terraformersmc/modmenu/",
    "net/caffeinemc/mods/sodium/",
    "me/jellysquid/mods/sodium/",
    "net/irisshaders/iris/",
    "software/bernie/geckolib/",
    "mod/azure/azurelib/",
    "com/tacz/",
    "com/github/tartaricacid/",
    "com/github/ysbbbbbb/",
    "mods/flammpfeil/",
)


def discover_jdk(major: int) -> str:
    for env_key in (
        f"JAVA_{major}_HOME",
        f"JAVA_HOME_{major}_X64",
        f"JAVA_HOME_{major}_ARM64",
    ):
        val = os.environ.get(env_key, "").strip()
        if val and Path(val).is_dir():
            return val
    candidates = [
        Path(f"/opt/homebrew/opt/openjdk@{major}/libexec/openjdk.jdk/Contents/Home"),
        Path(f"/Users/rin/Library/Java/JavaVirtualMachines/temurin-{major}.jdk/Contents/Home"),
    ]
    for pattern in (
        f"/opt/homebrew/Cellar/openjdk@{major}/*/libexec/openjdk.jdk/Contents/Home",
        f"{Path.home()}/.gradle/jdks/*-{major}-*/Contents/Home",
    ):
        for p in sorted(Path("/").glob(pattern.lstrip("/")), reverse=True):
            candidates.append(p)
    for c in candidates:
        if (c / "bin/java").is_file():
            return str(c)
    raise RuntimeError(f"Could not find JDK {major}")


def parse_mc_version(version: str) -> tuple[int, ...]:
    parts = []
    for part in version.split("."):
        digits = "".join(ch for ch in part if ch.isdigit())
        parts.append(int(digits) if digits else 0)
    return tuple(parts)


def expects_refmap(minecraft: str, loader: str) -> bool:
    return parse_mc_version(minecraft) < (26, 0) and loader != "neoforge"


def verify_jar(jar_path: Path, minecraft: str, loader: str):
    size = jar_path.stat().st_size
    if size >= MAX_JAR_BYTES:
        raise RuntimeError(f"JAR exceeds size budget: {jar_path.name} ({size} bytes)")
    with zipfile.ZipFile(jar_path) as zf:
        names = set(zf.namelist())
        for req in REQUIRED_ENTRIES:
            if req not in names:
                raise RuntimeError(f"Missing required entry '{req}' in {jar_path.name}")
        for name in names:
            lower = name.lower()
            for forbidden in FORBIDDEN_PATTERNS:
                if forbidden in lower:
                    raise RuntimeError(f"Forbidden stub entry found in {jar_path.name}: {name}")
        if minecraft == "1.20.1" and loader == "forge":
            if "pack.mcmeta" not in names:
                raise RuntimeError(f"Missing pack.mcmeta in {jar_path.name}")
            pack_meta = json.loads(zf.read("pack.mcmeta").decode("utf-8"))
            pack_format = pack_meta.get("pack", {}).get("pack_format")
            if pack_format != 15:
                raise RuntimeError(
                    f"Expected pack.pack_format == 15 in {jar_path.name}, got {pack_format!r}"
                )
        elif "pack.mcmeta" in names:
            pack_meta = json.loads(zf.read("pack.mcmeta").decode("utf-8"))
            if pack_meta.get("pack", {}).get("pack_format") == 15:
                raise RuntimeError(
                    f"Unexpected pack_format == 15 pack.mcmeta in {jar_path.name}"
                )

        mixin_configs = sorted(n for n in names if n.endswith(".mixins.json"))
        refmaps = sorted(n for n in names if n.endswith(".refmap.json"))
        if not mixin_configs:
            raise RuntimeError(f"Missing *.mixins.json in {jar_path.name}")

        if expects_refmap(minecraft, loader):
            if not refmaps:
                raise RuntimeError(
                    f"Obfuscated target {minecraft}-{loader} is missing *.refmap.json in {jar_path.name}"
                )
            for refmap_name in refmaps:
                refmap_data = json.loads(zf.read(refmap_name).decode("utf-8"))
                if not isinstance(refmap_data, dict) or not refmap_data:
                    raise RuntimeError(f"Empty or invalid refmap '{refmap_name}' in {jar_path.name}")
            for cfg_name in mixin_configs:
                cfg = json.loads(zf.read(cfg_name).decode("utf-8"))
                declared = cfg.get("refmap")
                if not isinstance(declared, str) or not declared.strip() or declared not in refmaps:
                    raise RuntimeError(
                        f"Mixin config '{cfg_name}' in {jar_path.name} must declare a valid refmap from "
                        f"{refmaps}, got {declared!r}"
                    )
        else:
            if refmaps:
                raise RuntimeError(
                    f"Unobfuscated target {minecraft}-{loader} must not package refmap(s) {refmaps} in {jar_path.name}"
                )
            for cfg_name in mixin_configs:
                cfg = json.loads(zf.read(cfg_name).decode("utf-8"))
                if "refmap" in cfg:
                    raise RuntimeError(
                        f"Unobfuscated target {minecraft}-{loader} has dangling 'refmap' in "
                        f"'{cfg_name}' ({jar_path.name}): {cfg.get('refmap')!r}"
                    )


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--profile", help="Optional single MC version to build")
    args = parser.parse_args()

    profiles = json.loads((ROOT / "profiles.json").read_text())
    version = next(
        line.split("=", 1)[1].strip()
        for line in (ROOT / "gradle.properties").read_text().splitlines()
        if line.startswith("mod_version=")
    )
    output = ROOT / "build/releases"
    if not args.profile and output.exists():
        for stale_jar in output.glob("*.jar"):
            stale_jar.unlink()
    output.mkdir(parents=True, exist_ok=True)
    lock = (ROOT / "build/matrix.lock").open("w")
    fcntl.flock(lock, fcntl.LOCK_EX)

    all_jdks = {major: discover_jdk(major) for major in sorted({p["java"] for p in profiles.values()})}
    installations_paths = ",".join(all_jdks.values())

    manifest = []
    for minecraft, profile in profiles.items():
        if args.profile and minecraft != args.profile:
            continue
        loaders = profile["loaders"]
        env = os.environ.copy()
        # Gradle 9.9 + fabric-loom 1.20+ run the daemon on JDK 25; Java 17/21 targets use Gradle toolchains.
        daemon_java = all_jdks[max(all_jdks)]
        env["JAVA_HOME"] = daemon_java

        tasks = []
        for loader in loaders:
            tasks.append(f":{loader}:clean")
        for loader in loaders:
            tasks.append(f":{loader}:build")

        command = [
            str(ROOT / "gradlew"),
            *tasks,
            "-Pminecraft_version=" + minecraft,
            "-Ploader=all",
            "-Porg.gradle.java.installations.paths=" + installations_paths,
            "--no-configuration-cache",
            "--max-workers=2",
        ]
        subprocess.run(command, cwd=ROOT, env=env, check=True)

        for loader in loaders:
            source = (
                ROOT
                / f"build/profiles/{minecraft}/{loader}/libs/tapetum-{loader}-{version}+{minecraft}.jar"
            )
            target = output / f"tapetum-{version}+{minecraft}-{loader}.jar"
            shutil.copy2(source, target)
            verify_jar(target, minecraft, loader)
            binary = target.read_bytes()
            manifest.append(
                dict(
                    minecraft=minecraft,
                    loader=loader,
                    file=str(target),
                    bytes=len(binary),
                    sha256=hashlib.sha256(binary).hexdigest(),
                    sha512=hashlib.sha512(binary).hexdigest(),
                )
            )
            print(f"BUILT & VERIFIED {minecraft} {loader}: {target.name} ({len(binary):,} bytes)", flush=True)

    (output / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    if not args.profile:
        audit_env = os.environ.copy()
        audit_env["JAVA_HOME"] = all_jdks[max(all_jdks)]
        subprocess.run(
            [
                str(ROOT / "gradlew"),
                ":neoforge:test",
                "--rerun-tasks",
                "-Pminecraft_version=1.21.1",
                "-Ploader=neoforge",
                "-PrequireAllReleases=true",
                "-Porg.gradle.java.installations.paths=" + installations_paths,
                "--no-configuration-cache",
                "--max-workers=2",
            ],
            cwd=ROOT,
            env=audit_env,
            check=True,
        )
    print(f"ALL DONE ({len(manifest)} targets).", flush=True)


if __name__ == "__main__":
    main()
