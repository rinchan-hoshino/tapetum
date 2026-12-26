# Changelog

## [1.1.4] - 2026-12-26

### Added
- Updated the Minecraft `26.4` release targets to `26.4.1` (Fabric `0.20.1` & NeoForge `26.4.1.5-beta`).

## [1.1.3] - 2026-12-17

### Fixed
- Fixed `NoSuchMethodError` / `AbstractMethodError` crash on Minecraft `1.21.1` with Sodium `0.8.14+` (including `0.8.15`, where `VertexBufferWriter.push` / `canUseIntrinsics` were renamed to `sodium$push` / `sodium$canUseIntrinsics`) by introducing `SodiumVertexBridge` with one-time `MethodHandle` ABI probing and zero-allocation `invokeExact` dispatch across Sodium `0.8.14+`, `0.8.0–0.8.13`, and `0.6.x` (plus graceful fallback with a single warning on unknown ABIs).
- Removed all `1.21.1` bindings to Sodium `0.8.x` internals (`BufferBuilderExtension` replaced by `BufferBuilderFormatAccessor`, `EntityVertex.FORMAT` replaced by `DefaultVertexFormat.NEW_ENTITY`, `MemoryIntrinsics.copyMemory` replaced by `MemoryUtil.memCopy`) and updated all four `VertexBufferWriter` implementations (`BakedQuadMesh$SodiumCaptureBuilder`, `LightPassVertexRouterFastMixin`, `UnshadedVertexConsumerFastMixin`, `VertexMultiConsumerFastMixin`) to expose dual `push`/`sodium$push` and `canUseIntrinsics`/`sodium$canUseIntrinsics` methods.
- Added ASM `VertexBufferWriter` ABI signature gating in `TapetumMixinPlugin` (supporting both Mojang and Fabric Intermediary descriptors) and `SodiumVertexBridge.supportsVertexFormatWriter()` gating in `BakedQuadMesh`, plus `SodiumVertexBridgeContractTest` covering all 4 ABI paths, packaged JAR bytecode hygiene, and optional real Sodium `0.8.15` JAR verification.

## [1.1.2] - 2026-12-12

### Added
- Full 12-target multi-version matrix support adding Minecraft `26.4` (Fabric & NeoForge), adapting to `VertexFormat` moving back to `com.mojang.blaze3d.vertex`, Iris `1.12.4` 56-byte extended entity vertex layout, and Sodium `0.9.4`.
- Bidirectional Mixin refmap guardrails in `scripts/build-matrix.py` and `MixinTargetBytecodeContractTest` (verifying `*.refmap.json` presence and matching `refmap` declarations on obfuscated targets, and rejecting dangling refmap files/declarations on unobfuscated `26.x` and NeoForge targets).
- Unified `./scripts/verify.sh` gate covering all 12 release targets, per-JAR & refmap audits, `1.21.1` and `26.4` NeoForge bytecode contract / 56B vertex parity tests, and release inventory checks.

### Fixed
- Fixed missing Mixin `refmap` declaration in Forge `1.20.1` (`common/src/v120/resources/tapetum.mixins.json`) and aligned Fabric `1.20.1`/`1.21.1` `tapetum.fabric.mixins.json` refmap declarations.

### Changed
- Upgraded build toolchain to Gradle `9.9.4`, `fabric-loom` `1.20.1`, NeoForge `moddev`/`legacyforge` `2.0.150`, and `fabric_loader` `0.20.1`.

## [1.1.1] - 2026-11-28

### Fixed
- Fixed dark/black vanilla `ModelPart.Cube` entities and armor under Iris/Oculus shaders when paired with Sodium 0.8.13+: first-time cube baking now uses `BakedQuadMesh.plainBuilder()` (full-precision vanilla face normals, avoiding Sodium's identity normal-matrix cache returning zero normals), and `SodiumCaptureBuilder` now falls back to cross-product face normal recovery whenever unpacked vertex normals are zero across all 5 API layers (`1.20.1`, `1.21.1`, `26.1.2`, `26.2`, `26.3`).
- Eliminated `VertexMultiConsumer$Double` mixin method-override warning with Sodium 0.8.13+ by splitting `FormatAwareWriter` into an always-on `VertexMultiConsumerFormatMixin` and only enabling `VertexMultiConsumerFastMixin` when Sodium does not ship its own `VertexMultiConsumerMixin$DoubleMixin`.

## [1.1.0] - 2026-11-25

### Added
- Full 10-target multi-version matrix support:
  - Minecraft `1.20.1` (Fabric & Forge, compatible with Sodium 0.5.x / Embeddium 0.3.x and Iris 1.7.x / Oculus 1.8.x)
  - Minecraft `1.21.1` (Fabric & NeoForge)
  - Minecraft `26.1.2`, `26.2`, and `26.3` (Fabric & NeoForge, compatible with Sodium 0.9.x, Iris 1.11.x, and RenderPearl `VertexFormat` on `26.3`)
- Native Forge `1.20.1` subproject with `pack.mcmeta` (`pack_format: 15`) and `ConfigScreenHandler` integration.
- Self-contained cleanroom compileOnly stubs (`compatStub_*`) removing all external local classpath dependencies.
- Redesigned 512x512 pixel-art Tapetum badge icon.

### Changed
- Added `DEVELOPMENT.md` for build instructions and streamlined `README.md` for store listings.

## [1.0.0] - 2026-11-24

### Added
- Initial release for Minecraft 1.21.1 (NeoForge & Fabric).
- Iris 54-byte direct vertex writer for shader-active entity rendering.
- Pre-baked mesh cache with live `Pre-baked Meshes` counter.
- Adapter support for GeckoLib, TaCZ, Touhou Little Maid, and SlashBlade Resharped.
- `TapetumConfigScreen` for runtime status inspection and configuration.
