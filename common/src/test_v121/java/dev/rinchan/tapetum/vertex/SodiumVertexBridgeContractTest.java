package dev.rinchan.tapetum.vertex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.rinchan.tapetum.mixin.TapetumMixinPlugin;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Contract tests for {@link SodiumVertexBridge} across all three Sodium 1.21.1 ABIs
 * ({@code 0.8.14+}, {@code 0.8.0-0.8.13}, {@code 0.6.x}), unknown ABI graceful fallback,
 * {@link TapetumMixinPlugin} ASM gating, packaged v121 bytecode hygiene, and optional real
 * Sodium {@code 0.8.15} JAR verification.
 */
final class SodiumVertexBridgeContractTest {
    private static final String SODIUM_WRITER_INTERNAL =
            "net/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter";
    private static final Set<String> FORBIDDEN_SODIUM_INTERNALS = Set.of(
            "net/caffeinemc/mods/sodium/api/vertex/format/common/EntityVertex",
            "net/caffeinemc/mods/sodium/client/render/vertex/buffer/BufferBuilderExtension",
            "net/caffeinemc/mods/sodium/api/memory/MemoryIntrinsics");
    private static final Set<String> EXPECTED_DUAL_WRITER_CLASSES = Set.of(
            "dev/rinchan/tapetum/geometry/BakedQuadMesh$SodiumCaptureBuilder.class",
            "dev/rinchan/tapetum/mixin/vertex/LightPassVertexRouterFastMixin.class",
            "dev/rinchan/tapetum/mixin/vertex/UnshadedVertexConsumerFastMixin.class",
            "dev/rinchan/tapetum/mixin/vanilla/VertexMultiConsumerFastMixin.class");

    // --- Synthetic Sodium 0.8.15 (sodium$push + sodium$canUseIntrinsics) ---
    public interface Writer0815 {
        static Writer0815 tryOf(VertexConsumer consumer) {
            if (consumer instanceof Writer0815 w && w.sodium$canUseIntrinsics()) {
                return w;
            }
            return null;
        }

        void sodium$push(MemoryStack stack, long ptr, int count, VertexFormat format);

        default boolean sodium$canUseIntrinsics() {
            return true;
        }

        default boolean sodium$canUseIntrinsics(VertexFormat format) {
            return sodium$canUseIntrinsics();
        }
    }

    public interface Writer0815PrefixedTryOf {
        static Writer0815PrefixedTryOf sodium$tryOf(VertexConsumer consumer) {
            if (consumer instanceof Writer0815PrefixedTryOf w && w.sodium$canUseIntrinsics()) {
                return w;
            }
            return null;
        }

        void sodium$push(MemoryStack stack, long ptr, int count, VertexFormat format);

        default boolean sodium$canUseIntrinsics() {
            return true;
        }
    }

    // --- Synthetic Sodium 0.8.0-0.8.13 (push(..., VertexFormat) + canUseIntrinsics) ---
    public interface Writer0813 {
        static Writer0813 tryOf(VertexConsumer consumer) {
            if (consumer instanceof Writer0813 w && w.canUseIntrinsics()) {
                return w;
            }
            return null;
        }

        void push(MemoryStack stack, long ptr, int count, VertexFormat format);

        default boolean canUseIntrinsics() {
            return true;
        }
    }

    // --- Synthetic Sodium 0.6.x (push(..., VertexFormatDescription) + VertexFormatRegistry) ---
    public static final class FormatDesc06x {
        final VertexFormat format;

        FormatDesc06x(VertexFormat format) {
            this.format = format;
        }
    }

    public static final class FormatRegistry06x {
        static final AtomicInteger LOOKUP_COUNT = new AtomicInteger();
        private static final FormatRegistry06x INSTANCE = new FormatRegistry06x();
        private final Map<VertexFormat, FormatDesc06x> map = new HashMap<>();

        public static FormatRegistry06x instance() {
            return INSTANCE;
        }

        public FormatDesc06x get(VertexFormat format) {
            LOOKUP_COUNT.incrementAndGet();
            return map.computeIfAbsent(format, FormatDesc06x::new);
        }
    }

    public interface Writer06x {
        static Writer06x tryOf(VertexConsumer consumer) {
            if (consumer instanceof Writer06x w && w.canUseIntrinsics()) {
                return w;
            }
            return null;
        }

        void push(MemoryStack stack, long ptr, int count, FormatDesc06x desc);

        default boolean canUseIntrinsics() {
            return true;
        }
    }

    // --- Synthetic Unknown / Future ABI ---
    public interface UnknownWriter {
        void futurePush(int opaqueHandle);
    }

    private static class NoopConsumer implements VertexConsumer {
        @Override
        public VertexConsumer addVertex(float x, float y, float z) {
            return this;
        }

        @Override
        public VertexConsumer setColor(int r, int g, int b, int a) {
            return this;
        }

        @Override
        public VertexConsumer setUv(float u, float v) {
            return this;
        }

        @Override
        public VertexConsumer setUv1(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setUv2(int u, int v) {
            return this;
        }

        @Override
        public VertexConsumer setNormal(float nx, float ny, float nz) {
            return this;
        }
    }

    @Test
    void probesSodium0815AbiAndDispatchesPush() {
        SodiumVertexBridge.Bridge bridge = SodiumVertexBridge.probe(Writer0815.class, null, null);
        assertEquals(SodiumVertexBridge.Abi.V0_8_14_PLUS, bridge.abi());
        assertTrue(bridge.isAvailable());
        assertTrue(bridge.supportsVertexFormatWriter());

        final long[] recordedPtr = new long[1];
        final int[] recordedCount = new int[1];
        final VertexFormat[] recordedFormat = new VertexFormat[1];
        final boolean[] intrinsicsEnabled = {true};

        class Impl extends NoopConsumer implements Writer0815 {
            @Override
            public boolean sodium$canUseIntrinsics() {
                return intrinsicsEnabled[0];
            }

            @Override
            public void sodium$push(MemoryStack stack, long ptr, int count, VertexFormat format) {
                recordedPtr[0] = ptr;
                recordedCount[0] = count;
                recordedFormat[0] = format;
            }
        }

        Impl consumer = new Impl();
        Object writer = bridge.tryOf(consumer);
        assertSame(consumer, writer);
        assertTrue(bridge.canUseIntrinsics(writer));
        assertNull(bridge.tryOf(new NoopConsumer()));

        try (MemoryStack stack = MemoryStack.stackPush()) {
            bridge.push(writer, stack, 0x1234_5678L, 12, DefaultVertexFormat.NEW_ENTITY);
        }
        assertEquals(0x1234_5678L, recordedPtr[0]);
        assertEquals(12, recordedCount[0]);
        assertSame(DefaultVertexFormat.NEW_ENTITY, recordedFormat[0]);

        intrinsicsEnabled[0] = false;
        assertNull(bridge.tryOf(consumer));
        assertFalse(bridge.canUseIntrinsics(consumer));

        // Also verify sodium$tryOf variant
        SodiumVertexBridge.Bridge prefixedBridge =
                SodiumVertexBridge.probe(Writer0815PrefixedTryOf.class, null, null);
        assertEquals(SodiumVertexBridge.Abi.V0_8_14_PLUS, prefixedBridge.abi());
        class PrefixedImpl extends NoopConsumer implements Writer0815PrefixedTryOf {
            int calls;

            @Override
            public void sodium$push(MemoryStack stack, long ptr, int count, VertexFormat format) {
                calls++;
            }
        }
        PrefixedImpl prefixed = new PrefixedImpl();
        assertSame(prefixed, prefixedBridge.tryOf(prefixed));
        try (MemoryStack stack = MemoryStack.stackPush()) {
            prefixedBridge.push(prefixed, stack, 64L, 4, DefaultVertexFormat.NEW_ENTITY);
        }
        assertEquals(1, prefixed.calls);
    }

    @Test
    void probesSodium0813AbiAndDispatchesPush() {
        SodiumVertexBridge.Bridge bridge = SodiumVertexBridge.probe(Writer0813.class, null, null);
        assertEquals(SodiumVertexBridge.Abi.V0_8_0_TO_0_8_13, bridge.abi());
        assertTrue(bridge.isAvailable());
        assertTrue(bridge.supportsVertexFormatWriter());

        final long[] recordedPtr = new long[1];
        final int[] recordedCount = new int[1];
        final VertexFormat[] recordedFormat = new VertexFormat[1];

        class Impl extends NoopConsumer implements Writer0813 {
            @Override
            public void push(MemoryStack stack, long ptr, int count, VertexFormat format) {
                recordedPtr[0] = ptr;
                recordedCount[0] = count;
                recordedFormat[0] = format;
            }
        }

        Impl consumer = new Impl();
        Object writer = bridge.tryOf(consumer);
        assertSame(consumer, writer);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            bridge.push(writer, stack, 0xCAFE_BABEL, 8, DefaultVertexFormat.NEW_ENTITY);
        }
        assertEquals(0xCAFE_BABEL, recordedPtr[0]);
        assertEquals(8, recordedCount[0]);
        assertSame(DefaultVertexFormat.NEW_ENTITY, recordedFormat[0]);
    }

    @Test
    void probesSodium06xAbiWithTwoSlotIdentityCache() {
        FormatRegistry06x.LOOKUP_COUNT.set(0);
        SodiumVertexBridge.Bridge bridge =
                SodiumVertexBridge.probe(Writer06x.class, FormatRegistry06x.class, FormatDesc06x.class);
        assertEquals(SodiumVertexBridge.Abi.V0_6_X, bridge.abi());
        assertTrue(bridge.isAvailable());
        assertFalse(bridge.supportsVertexFormatWriter());

        List<FormatDesc06x> received = new ArrayList<>();
        class Impl extends NoopConsumer implements Writer06x {
            @Override
            public void push(MemoryStack stack, long ptr, int count, FormatDesc06x desc) {
                received.add(desc);
            }
        }

        Impl consumer = new Impl();
        Object writer = bridge.tryOf(consumer);
        assertSame(consumer, writer);

        try (MemoryStack stack = MemoryStack.stackPush()) {
            bridge.push(writer, stack, 100L, 4, DefaultVertexFormat.NEW_ENTITY);
            bridge.push(writer, stack, 200L, 4, DefaultVertexFormat.NEW_ENTITY);
            bridge.push(writer, stack, 300L, 4, DefaultVertexFormat.POSITION_TEX);
            bridge.push(writer, stack, 400L, 4, DefaultVertexFormat.POSITION_TEX);
        }

        assertEquals(4, received.size());
        assertSame(DefaultVertexFormat.NEW_ENTITY, received.get(0).format);
        assertSame(received.get(0), received.get(1));
        assertSame(DefaultVertexFormat.POSITION_TEX, received.get(2).format);
        assertSame(received.get(2), received.get(3));
        assertEquals(2, FormatRegistry06x.LOOKUP_COUNT.get(), "Expected 2-slot identity cache to avoid repeat lookups");
    }

    @Test
    void unknownAbiGracefullyDegradesWithoutThrowing() {
        SodiumVertexBridge.Bridge bridge = SodiumVertexBridge.probe(UnknownWriter.class, null, null);
        assertEquals(SodiumVertexBridge.Abi.UNSUPPORTED, bridge.abi());
        assertFalse(bridge.isAvailable());
        assertFalse(bridge.supportsVertexFormatWriter());

        class Impl extends NoopConsumer implements UnknownWriter {
            @Override
            public void futurePush(int opaqueHandle) {}
        }

        Impl consumer = new Impl();
        assertNull(bridge.tryOf(consumer));
        assertFalse(bridge.canUseIntrinsics(consumer));
        try (MemoryStack stack = MemoryStack.stackPush()) {
            bridge.push(consumer, stack, 128L, 4, DefaultVertexFormat.NEW_ENTITY);
        }
    }

    @Test
    void mixinPluginGatesVertexFormatWriterAbiAcrossVersions() throws IOException {
        assertTrue(TapetumMixinPlugin.isVertexFormatWriterAbi(readClassNode(Writer0815.class)));
        assertTrue(TapetumMixinPlugin.isVertexFormatWriterAbi(readClassNode(Writer0813.class)));
        assertFalse(TapetumMixinPlugin.isVertexFormatWriterAbi(readClassNode(Writer06x.class)));
        assertFalse(TapetumMixinPlugin.isVertexFormatWriterAbi(readClassNode(UnknownWriter.class)));

        // Synthetic Fabric Intermediary (net/minecraft/class_293) 0.8.15 VertexBufferWriter
        ClassNode intermediary0815 = new ClassNode();
        intermediary0815.methods = List.of(new MethodNode(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT,
                "sodium$push",
                "(Lorg/lwjgl/system/MemoryStack;JILnet/minecraft/class_293;)V",
                null,
                null));
        assertTrue(TapetumMixinPlugin.isVertexFormatWriterAbi(intermediary0815));
    }

    @Test
    void packagedV121JarHasZeroDirectSodiumCallsAndImplementsDualAbiWriters() throws IOException {
        String jarPath = System.getProperty("tapetum.packagedJar");
        assertNotNull(jarPath, "tapetum.packagedJar system property must be set");

        List<String> violations = new ArrayList<>();
        Set<String> foundDualWriters = new HashSet<>();

        try (JarFile jar = new JarFile(jarPath)) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (!name.endsWith(".class")) {
                    continue;
                }
                byte[] bytes;
                try (InputStream is = jar.getInputStream(entry)) {
                    bytes = is.readAllBytes();
                }

                // Scan every instruction for forbidden direct Sodium calls/internals
                ClassReader cr = new ClassReader(bytes);
                cr.accept(
                        new ClassVisitor(Opcodes.ASM9) {
                            @Override
                            public MethodVisitor visitMethod(
                                    int access, String mName, String mDesc, String sig, String[] exceptions) {
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override
                                    public void visitMethodInsn(
                                            int opcode, String owner, String targetName, String desc, boolean isItf) {
                                        if (FORBIDDEN_SODIUM_INTERNALS.contains(owner)) {
                                            violations.add(name + "." + mName + " calls forbidden " + owner + "." + targetName);
                                        }
                                        if (SODIUM_WRITER_INTERNAL.equals(owner)) {
                                            violations.add(name + "." + mName + " directly invokes VertexBufferWriter."
                                                    + targetName + desc);
                                        }
                                    }

                                    @Override
                                    public void visitFieldInsn(int opcode, String owner, String fieldName, String desc) {
                                        if (FORBIDDEN_SODIUM_INTERNALS.contains(owner)) {
                                            violations.add(name + "." + mName + " accesses forbidden " + owner + "." + fieldName);
                                        }
                                    }

                                    @Override
                                    public void visitTypeInsn(int opcode, String type) {
                                        if (FORBIDDEN_SODIUM_INTERNALS.contains(type)) {
                                            violations.add(name + "." + mName + " references forbidden type " + type);
                                        }
                                    }
                                };
                            }
                        },
                        0);

                // Verify all 4 VertexBufferWriter implementors expose both 0.8.0-0.8.13 and 0.8.14+ signatures
                if (EXPECTED_DUAL_WRITER_CLASSES.contains(name)) {
                    foundDualWriters.add(name);
                    ClassNode cn = new ClassNode();
                    new ClassReader(bytes).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
                    Set<String> sigs = new HashSet<>();
                    for (MethodNode m : cn.methods) {
                        sigs.add(m.name + m.desc);
                    }
                    String pushDesc = "(Lorg/lwjgl/system/MemoryStack;JILcom/mojang/blaze3d/vertex/VertexFormat;)V";
                    if (!sigs.contains("push" + pushDesc)) {
                        violations.add(name + " missing legacy push" + pushDesc);
                    }
                    if (!sigs.contains("sodium$push" + pushDesc)) {
                        violations.add(name + " missing 0.8.14+ sodium$push" + pushDesc);
                    }
                    if (!sigs.contains("canUseIntrinsics()Z")) {
                        violations.add(name + " missing legacy canUseIntrinsics()Z");
                    }
                    if (!sigs.contains("sodium$canUseIntrinsics()Z")) {
                        violations.add(name + " missing 0.8.14+ sodium$canUseIntrinsics()Z");
                    }
                }
            }
        }

        assertEquals(EXPECTED_DUAL_WRITER_CLASSES, foundDualWriters, "Missing expected dual-ABI writer classes in JAR");
        assertTrue(violations.isEmpty(), "Sodium ABI hygiene violations:\n" + String.join("\n", violations));
    }

    @Test
    void realSodium0815JarMatchesBridgeAndMixinPluginWhenPresent() throws IOException {
        Path jarPath = resolveOptionalSodium0815Jar();
        Assumptions.assumeTrue(
                jarPath != null && Files.isRegularFile(jarPath),
                "Optional local Sodium 0.8.15 JAR not present; skipping real-JAR bytecode check");

        byte[] writerBytes = extractClassFromJarOrJarJar(jarPath, SODIUM_WRITER_INTERNAL + ".class");
        assertNotNull(writerBytes, "VertexBufferWriter.class not found in " + jarPath);

        ClassNode writerNode = new ClassNode();
        new ClassReader(writerBytes).accept(writerNode, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);

        assertTrue(
                TapetumMixinPlugin.isVertexFormatWriterAbi(writerNode),
                "TapetumMixinPlugin must accept real Sodium 0.8.15 VertexBufferWriter");

        Set<String> sigs = new HashSet<>();
        for (MethodNode m : writerNode.methods) {
            sigs.add(m.name + m.desc);
        }
        assertTrue(
                sigs.contains("sodium$push(Lorg/lwjgl/system/MemoryStack;JILcom/mojang/blaze3d/vertex/VertexFormat;)V"),
                "Expected sodium$push on real Sodium 0.8.15 VertexBufferWriter");
        assertTrue(sigs.contains("sodium$canUseIntrinsics()Z"));
        assertTrue(sigs.contains("sodium$canUseIntrinsics(Lcom/mojang/blaze3d/vertex/VertexFormat;)Z"));
        assertTrue(sigs.contains(
                "tryOf(Lcom/mojang/blaze3d/vertex/VertexConsumer;)Lnet/caffeinemc/mods/sodium/api/vertex/buffer/VertexBufferWriter;"));
        assertFalse(
                sigs.contains("push(Lorg/lwjgl/system/MemoryStack;JILcom/mojang/blaze3d/vertex/VertexFormat;)V"),
                "Real Sodium 0.8.15 must not have legacy unprefixed push");

        // Load real Sodium 0.8.15 VertexBufferWriter into an isolated child ClassLoader and probe with SodiumVertexBridge
        ClassLoader isolated = new ClassLoader(SodiumVertexBridgeContractTest.class.getClassLoader()) {
            @Override
            protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if ("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter".equals(name)) {
                    Class<?> existing = findLoadedClass(name);
                    if (existing == null) {
                        existing = defineClass(name, writerBytes, 0, writerBytes.length);
                    }
                    if (resolve) {
                        resolveClass(existing);
                    }
                    return existing;
                }
                return super.loadClass(name, resolve);
            }
        };
        try {
            Class<?> realWriter = isolated.loadClass("net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter");
            SodiumVertexBridge.Bridge bridge = SodiumVertexBridge.probe(realWriter, null, null);
            assertEquals(SodiumVertexBridge.Abi.V0_8_14_PLUS, bridge.abi());
            assertTrue(bridge.isAvailable());
            assertTrue(bridge.supportsVertexFormatWriter());
        } catch (ClassNotFoundException e) {
            throw new AssertionError("Failed to load real Sodium 0.8.15 VertexBufferWriter", e);
        }
    }

    private static Path resolveOptionalSodium0815Jar() {
        String env = System.getenv("TAPETUM_SODIUM_0815_JAR");
        if (env != null && !env.isBlank()) {
            return Path.of(env);
        }
        String home = System.getProperty("user.home");
        if (home != null && !home.isBlank()) {
            return Path.of(
                    home,
                    ".rin",
                    "work",
                    "wmf-reboot",
                    "jar-cache",
                    "1.21.1-neoforge",
                    "sodium-neoforge-0.8.15+mc1.21.1.jar");
        }
        return null;
    }

    private static byte[] extractClassFromJarOrJarJar(Path jarPath, String classEntry) throws IOException {
        try (JarFile jf = new JarFile(jarPath.toFile())) {
            JarEntry direct = jf.getJarEntry(classEntry);
            if (direct != null) {
                try (InputStream is = jf.getInputStream(direct)) {
                    return is.readAllBytes();
                }
            }
            var entries = jf.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (entry.getName().startsWith("META-INF/jarjar/") && entry.getName().endsWith(".jar")) {
                    byte[] nestedBytes;
                    try (InputStream is = jf.getInputStream(entry)) {
                        nestedBytes = is.readAllBytes();
                    }
                    try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(nestedBytes))) {
                        ZipEntry nested;
                        while ((nested = zis.getNextEntry()) != null) {
                            if (classEntry.equals(nested.getName())) {
                                return zis.readAllBytes();
                            }
                        }
                    }
                }
            }
        }
        return null;
    }

    private static ClassNode readClassNode(Class<?> cls) throws IOException {
        String res = cls.getName().replace('.', '/') + ".class";
        try (InputStream is = cls.getClassLoader().getResourceAsStream(res)) {
            assertNotNull(is, "Missing class resource: " + res);
            ClassNode cn = new ClassNode();
            new ClassReader(is).accept(cn, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG);
            return cn;
        }
    }
}
