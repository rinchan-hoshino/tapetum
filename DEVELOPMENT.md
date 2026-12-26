# Development

## Full Verification

Run the full 12-target release matrix (`1.20.1` Fabric/Forge, `1.21.1` Fabric/NeoForge, `26.1.2` Fabric/NeoForge, `26.2` Fabric/NeoForge, `26.3` Fabric/NeoForge, `26.4.1` Fabric/NeoForge), bidirectional Mixin refmap & JAR audits, `1.21.1` + `26.4.1` NeoForge bytecode contract & 54B/56B parity tests, and release inventory check:

```bash
./scripts/verify.sh
```

## Build Matrix

Build and audit all 12 targets defined in `profiles.json`:

```bash
python3 scripts/build-matrix.py
```

Build a single Minecraft version profile:

```bash
python3 scripts/build-matrix.py --profile 26.4.1
```

## Unit Tests

Run unit tests, bytecode contract checks, and 54B/56B parity tests on NeoForge:

```bash
./gradlew :neoforge:test -Pminecraft_version=1.21.1 -Ploader=neoforge --no-configuration-cache
./gradlew :neoforge:test -Pminecraft_version=26.4.1 -Ploader=neoforge --no-configuration-cache
```

## Project Icon

Geometric vector artwork is stored at `docs/icon.svg`, with 512×512 PNG exports at `common/src/main/resources/icon.png`, `common/src/main/resources/assets/tapetum/icon.png`, and `docs/icon.png`.

## License

`GPL-3.0-or-later` — see [LICENSE](LICENSE).
