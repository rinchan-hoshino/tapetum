package dev.rinchan.tapetum.vertex;

import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.rinchan.tapetum.Tapetum;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.lwjgl.system.MemoryStack;

/**
 * ABI-agnostic {@link MethodHandle} bridge to Sodium's {@code VertexBufferWriter}.
 *
 * <p>Probes once at startup across all three Sodium 1.21.1 ABIs in priority order:
 * <ol>
 *   <li>{@code 0.8.14+}: {@code sodium$push(MemoryStack, long, int, VertexFormat)} + {@code sodium$canUseIntrinsics()}</li>
 *   <li>{@code 0.8.0-0.8.13}: {@code push(MemoryStack, long, int, VertexFormat)} + {@code canUseIntrinsics()}</li>
 *   <li>{@code 0.6.x}: {@code push(MemoryStack, long, int, VertexFormatDescription)} + {@code VertexFormatRegistry}</li>
 * </ol>
 * Hot-path calls use {@link MethodHandle#invokeExact} with zero reflection allocation. Unknown ABIs
 * log one warning and gracefully disable the Sodium direct-write fast path.
 */
public final class SodiumVertexBridge {
    public enum Abi {
        NONE,
        V0_8_14_PLUS,
        V0_8_0_TO_0_8_13,
        V0_6_X,
        UNSUPPORTED
    }

    private static final String WRITER_CLASS = "net.caffeinemc.mods.sodium.api.vertex.buffer.VertexBufferWriter";
    private static final String FORMAT_REGISTRY_CLASS =
            "net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatRegistry";
    private static final String FORMAT_DESC_CLASS =
            "net.caffeinemc.mods.sodium.api.vertex.format.VertexFormatDescription";

    private static final MethodType TRY_OF_ERASED = MethodType.methodType(Object.class, VertexConsumer.class);
    private static final MethodType CAN_USE_ERASED = MethodType.methodType(boolean.class, Object.class);
    private static final MethodType PUSH_FORMAT_ERASED =
            MethodType.methodType(void.class, Object.class, MemoryStack.class, long.class, int.class, VertexFormat.class);
    private static final MethodType PUSH_DESC_ERASED =
            MethodType.methodType(void.class, Object.class, MemoryStack.class, long.class, int.class, Object.class);
    private static final MethodType REGISTRY_INSTANCE_ERASED = MethodType.methodType(Object.class);
    private static final MethodType REGISTRY_GET_ERASED =
            MethodType.methodType(Object.class, Object.class, VertexFormat.class);

    private static final Bridge ACTIVE = probeDefault();

    private SodiumVertexBridge() {}

    public static Abi abi() {
        return ACTIVE.abi();
    }

    public static boolean isAvailable() {
        return ACTIVE.isAvailable();
    }

    /**
     * Returns {@code true} only when the active Sodium ABI accepts {@link VertexFormat} directly
     * ({@code 0.8.0+}), which is required for classes implementing {@code VertexBufferWriter}.
     */
    public static boolean supportsVertexFormatWriter() {
        return ACTIVE.supportsVertexFormatWriter();
    }

    public static Object tryOf(VertexConsumer consumer) {
        return ACTIVE.tryOf(consumer);
    }

    public static boolean canUseIntrinsics(Object writer) {
        return ACTIVE.canUseIntrinsics(writer);
    }

    public static void push(Object writer, MemoryStack stack, long ptr, int count, VertexFormat format) {
        ACTIVE.push(writer, stack, ptr, count, format);
    }

    private static Bridge probeDefault() {
        ClassLoader loader = SodiumVertexBridge.class.getClassLoader();
        Class<?> writerClass;
        try {
            writerClass = Class.forName(WRITER_CLASS, false, loader);
        } catch (ClassNotFoundException notInstalled) {
            return Bridge.NONE;
        } catch (LinkageError e) {
            Tapetum.LOGGER.warn(
                    "Failed to load Sodium VertexBufferWriter; disabling Sodium direct-write fast path", e);
            return Bridge.UNSUPPORTED;
        }
        return probe(writerClass, loader);
    }

    static Bridge probe(Class<?> writerClass, ClassLoader loader) {
        Class<?> formatRegistryClass = tryLoadClass(FORMAT_REGISTRY_CLASS, loader);
        Class<?> formatDescClass = tryLoadClass(FORMAT_DESC_CLASS, loader);
        return probe(writerClass, formatRegistryClass, formatDescClass);
    }

    static Bridge probe(Class<?> writerClass, Class<?> formatRegistryClass, Class<?> formatDescClass) {
        if (writerClass == null) {
            return Bridge.NONE;
        }
        MethodHandles.Lookup lookup = MethodHandles.lookup();
        MethodHandle tryOfHandle = findTryOfHandle(lookup, writerClass);

        // 1. Sodium 0.8.14+ (sodium$push + sodium$canUseIntrinsics)
        MethodHandle pushV0814 = findVirtual(
                lookup,
                writerClass,
                "sodium$push",
                MethodType.methodType(void.class, MemoryStack.class, long.class, int.class, VertexFormat.class));
        MethodHandle canUseV0814 = findVirtual(
                lookup, writerClass, "sodium$canUseIntrinsics", MethodType.methodType(boolean.class));
        if (pushV0814 != null && canUseV0814 != null) {
            return new Bridge(
                    Abi.V0_8_14_PLUS,
                    writerClass,
                    tryOfHandle,
                    canUseV0814.asType(CAN_USE_ERASED),
                    pushV0814.asType(PUSH_FORMAT_ERASED),
                    null,
                    null);
        }

        // 2. Sodium 0.8.0-0.8.13 (push(..., VertexFormat) + canUseIntrinsics)
        MethodHandle pushV08 = findVirtual(
                lookup,
                writerClass,
                "push",
                MethodType.methodType(void.class, MemoryStack.class, long.class, int.class, VertexFormat.class));
        MethodHandle canUseV08 =
                findVirtual(lookup, writerClass, "canUseIntrinsics", MethodType.methodType(boolean.class));
        if (pushV08 != null && canUseV08 != null) {
            return new Bridge(
                    Abi.V0_8_0_TO_0_8_13,
                    writerClass,
                    tryOfHandle,
                    canUseV08.asType(CAN_USE_ERASED),
                    pushV08.asType(PUSH_FORMAT_ERASED),
                    null,
                    null);
        }

        // 3. Sodium 0.6.x (push(..., VertexFormatDescription) + VertexFormatRegistry)
        if (formatRegistryClass != null && formatDescClass != null && canUseV08 != null) {
            MethodHandle pushV06 = findVirtual(
                    lookup,
                    writerClass,
                    "push",
                    MethodType.methodType(void.class, MemoryStack.class, long.class, int.class, formatDescClass));
            MethodHandle regInstance = findStatic(
                    lookup, formatRegistryClass, "instance", MethodType.methodType(formatRegistryClass));
            MethodHandle regGet = findVirtual(
                    lookup,
                    formatRegistryClass,
                    "get",
                    MethodType.methodType(formatDescClass, VertexFormat.class));
            if (pushV06 != null && regInstance != null && regGet != null) {
                FormatDescCache cache = new FormatDescCache(
                        regInstance.asType(REGISTRY_INSTANCE_ERASED), regGet.asType(REGISTRY_GET_ERASED));
                return new Bridge(
                        Abi.V0_6_X,
                        writerClass,
                        tryOfHandle,
                        canUseV08.asType(CAN_USE_ERASED),
                        null,
                        pushV06.asType(PUSH_DESC_ERASED),
                        cache);
            }
        }

        Tapetum.LOGGER.warn(
                "Unrecognized Sodium VertexBufferWriter ABI on {}; disabling Sodium direct-write fast path and falling back to standard VertexConsumer",
                writerClass.getName());
        return Bridge.UNSUPPORTED;
    }

    private static MethodHandle findTryOfHandle(MethodHandles.Lookup lookup, Class<?> writerClass) {
        MethodType exact = MethodType.methodType(writerClass, VertexConsumer.class);
        MethodHandle handle = findStatic(lookup, writerClass, "tryOf", exact);
        if (handle == null) {
            handle = findStatic(lookup, writerClass, "sodium$tryOf", exact);
        }
        return handle != null ? handle.asType(TRY_OF_ERASED) : null;
    }

    private static MethodHandle findVirtual(
            MethodHandles.Lookup lookup, Class<?> owner, String name, MethodType type) {
        try {
            return lookup.findVirtual(owner, name, type);
        } catch (NoSuchMethodException | IllegalAccessException ignored) {
            return null;
        }
    }

    private static MethodHandle findStatic(
            MethodHandles.Lookup lookup, Class<?> owner, String name, MethodType type) {
        try {
            return lookup.findStatic(owner, name, type);
        } catch (NoSuchMethodException | IllegalAccessException ignored) {
            return null;
        }
    }

    private static Class<?> tryLoadClass(String name, ClassLoader loader) {
        try {
            return Class.forName(name, false, loader);
        } catch (ClassNotFoundException | LinkageError ignored) {
            return null;
        }
    }

    static final class Bridge {
        static final Bridge NONE = new Bridge(Abi.NONE, null, null, null, null, null, null);
        static final Bridge UNSUPPORTED = new Bridge(Abi.UNSUPPORTED, null, null, null, null, null, null);

        private final Abi abi;
        private final Class<?> writerClass;
        private final MethodHandle tryOfHandle;
        private final MethodHandle canUseIntrinsicsHandle;
        private final MethodHandle pushFormatHandle;
        private final MethodHandle pushDescHandle;
        private final FormatDescCache formatDescCache;

        Bridge(
                Abi abi,
                Class<?> writerClass,
                MethodHandle tryOfHandle,
                MethodHandle canUseIntrinsicsHandle,
                MethodHandle pushFormatHandle,
                MethodHandle pushDescHandle,
                FormatDescCache formatDescCache) {
            this.abi = abi;
            this.writerClass = writerClass;
            this.tryOfHandle = tryOfHandle;
            this.canUseIntrinsicsHandle = canUseIntrinsicsHandle;
            this.pushFormatHandle = pushFormatHandle;
            this.pushDescHandle = pushDescHandle;
            this.formatDescCache = formatDescCache;
        }

        Abi abi() {
            return abi;
        }

        boolean isAvailable() {
            return abi == Abi.V0_8_14_PLUS || abi == Abi.V0_8_0_TO_0_8_13 || abi == Abi.V0_6_X;
        }

        boolean supportsVertexFormatWriter() {
            return abi == Abi.V0_8_14_PLUS || abi == Abi.V0_8_0_TO_0_8_13;
        }

        Object tryOf(VertexConsumer consumer) {
            if (consumer == null || !isAvailable()) {
                return null;
            }
            try {
                if (tryOfHandle != null) {
                    return (Object) tryOfHandle.invokeExact(consumer);
                }
                if (writerClass.isInstance(consumer)
                        && (boolean) canUseIntrinsicsHandle.invokeExact((Object) consumer)) {
                    return consumer;
                }
                return null;
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new RuntimeException("Sodium VertexBufferWriter.tryOf failed", t);
            }
        }

        boolean canUseIntrinsics(Object writer) {
            if (writer == null || !isAvailable() || !writerClass.isInstance(writer)) {
                return false;
            }
            try {
                return (boolean) canUseIntrinsicsHandle.invokeExact(writer);
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new RuntimeException("Sodium VertexBufferWriter.canUseIntrinsics failed", t);
            }
        }

        void push(Object writer, MemoryStack stack, long ptr, int count, VertexFormat format) {
            if (writer == null || count <= 0 || !isAvailable()) {
                return;
            }
            try {
                if (pushFormatHandle != null) {
                    pushFormatHandle.invokeExact(writer, stack, ptr, count, format);
                    return;
                }
                if (pushDescHandle != null && formatDescCache != null) {
                    Object desc = formatDescCache.resolve(format);
                    if (desc != null) {
                        pushDescHandle.invokeExact(writer, stack, ptr, count, desc);
                    }
                }
            } catch (RuntimeException | Error e) {
                throw e;
            } catch (Throwable t) {
                throw new RuntimeException("Sodium VertexBufferWriter.push failed", t);
            }
        }
    }

    private static final class FormatDescCache {
        private final MethodHandle registryInstanceHandle;
        private final MethodHandle registryGetHandle;

        private volatile Object registryInstance;
        private volatile VertexFormat fmt0;
        private volatile Object desc0;
        private volatile VertexFormat fmt1;
        private volatile Object desc1;

        FormatDescCache(MethodHandle registryInstanceHandle, MethodHandle registryGetHandle) {
            this.registryInstanceHandle = registryInstanceHandle;
            this.registryGetHandle = registryGetHandle;
        }

        Object resolve(VertexFormat format) throws Throwable {
            if (format == null) {
                return null;
            }
            if (format == fmt0) {
                return desc0;
            }
            if (format == fmt1) {
                return desc1;
            }
            Object reg = registryInstance;
            if (reg == null) {
                reg = (Object) registryInstanceHandle.invokeExact();
                if (reg == null) {
                    return null;
                }
                registryInstance = reg;
            }
            Object desc = (Object) registryGetHandle.invokeExact(reg, format);
            if (desc != null) {
                if (fmt0 == null) {
                    desc0 = desc;
                    fmt0 = format;
                } else if (fmt1 == null) {
                    desc1 = desc;
                    fmt1 = format;
                }
            }
            return desc;
        }
    }
}
