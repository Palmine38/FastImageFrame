package fastimageframes.hd;

import com.mojang.blaze3d.platform.NativeImage;
import fastimageframes.FastImageFrames;
import fastimageframes.FifConfig;
import fastimageframes.atlas.MapAtlas;
import fastimageframes.render.MipmappedTexture;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import java.util.zip.CRC32;
import java.util.zip.CRC32C;

public final class HdMaps {

    public static final HdMaps INSTANCE = new HdMaps();

    private static final long DOWNGRADE_DELAY_TICKS = 5 * 20;
    private static final double DOWNGRADE_HYSTERESIS = 1.5;
    private static final long GUI_ATLAS_DELAY_TICKS = 20;
    private static final long UPLOAD_PIXEL_BUDGET_PER_TICK = 4L * 1024L * 1024L;
    private static final long MB = 1024L * 1024L;

    private static final class SharedTexture {
        final long content;
        final Identifier id;
        HdMapTexture texture;
        int size;
        int refs;

        SharedTexture(long content) {
            this.content = content;
            this.id = Identifier.fromNamespaceAndPath("fastimageframes", "hd_image/" + Long.toHexString(content));
        }
    }

    private static final class Entry {
        final int mapId;

        Supplier<byte[]> png;
        long version;
        boolean sourceMissing;
        long failedVersion = -1;

        SharedTexture texture;
        long content;
        int nativeSize;
        boolean needsRefresh = true;
        long downgradeSinceTick = -1;

        boolean inAtlas;
        int atlasSize;
        long atlasVersion;
        long guiUsedTick = Long.MIN_VALUE / 2;

        long generation;
        boolean decoding;

        long lastUsedTick = Long.MIN_VALUE / 2;
        int neededThisTick;
        double priorityThisTick = Double.MAX_VALUE;
        int needed = HdLod.UNBOUNDED;
        double priority;

        Entry(int mapId) {
            this.mapId = mapId;
        }
    }

    private record DecodeResult(Entry entry, long generation, long version, NativeImage image, NativeImage[] mipmaps, int nativeSize, int size,
                                boolean missing, Throwable error, long content, boolean shared) {

        void close() {
            if (image != null) {
                image.close();
            }
            MipmappedTexture.close(mipmaps);
        }
    }

    private final Int2ObjectOpenHashMap<Entry> entries = new Int2ObjectOpenHashMap<>();
    private final Long2ObjectOpenHashMap<SharedTexture> textures = new Long2ObjectOpenHashMap<>();
    private final ConcurrentHashMap<Long, Integer> textureSizes = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<DecodeResult> decoded = new ConcurrentLinkedQueue<>();
    private final List<Entry> decodeCandidates = new ArrayList<>();
    private final List<Entry> evictionCandidates = new ArrayList<>();
    private ExecutorService decoder;
    private int maxDecodeJobs;
    private int decodeJobs;
    private long tick;
    private long textureBytes;
    private FifConfig.LodQuality lastQuality = FifConfig.hdLodQuality;
    private FifConfig.MinResolution lastMinResolution = FifConfig.hdLodMinResolution;
    private int lastSmooth = FifConfig.smoothLevels();

    private HdMaps() {
    }

    public void setSource(int mapId, long version, Supplier<byte[]> png) {
        Entry entry = entries.get(mapId);
        if (entry == null) {
            entry = new Entry(mapId);
            entries.put(mapId, entry);
        }
        boolean changed = entry.png == null || entry.version != version;
        entry.png = png;
        entry.version = version;
        entry.sourceMissing = false;
        if (changed) {
            cancelDecode(entry);
            entry.needsRefresh = true;
            entry.content = 0;
        }
    }

    public void clearSource(int mapId) {
        Entry entry = entries.remove(mapId);
        if (entry != null) {
            cancelDecode(entry);
            releaseTexture(entry);
            releaseAtlas(entry);
        }
    }

    public Identifier onExtract(int mapId) {
        if (entries.isEmpty()) {
            return null;
        }
        Entry entry = entries.get(mapId);
        if (entry == null || !FifConfig.hdActive()) {
            return null;
        }
        if (entry.lastUsedTick != tick) {
            entry.lastUsedTick = tick;
            entry.neededThisTick = 0;
            entry.priorityThisTick = Double.MAX_VALUE;
        }
        int needed = HdLod.neededPixels();
        if (needed > entry.neededThisTick) {
            entry.neededThisTick = needed;
        }
        double priority = HdLod.priority();
        if (priority < entry.priorityThisTick) {
            entry.priorityThisTick = priority;
        }
        if (!HdLod.inWorld()) {
            entry.guiUsedTick = tick;
        }
        return entry.texture != null ? entry.texture.id : null;
    }

    public Identifier loadedTexture(int mapId) {
        Entry entry = entries.get(mapId);
        return entry != null && entry.texture != null && FifConfig.hdActive() ? entry.texture.id : null;
    }

    public int sharedTextureCount() {
        return textures.size();
    }

    public int getTextureSize(int mapId) {
        Entry entry = entries.get(mapId);
        if (entry == null) {
            return 0;
        }
        return entry.texture != null ? entry.texture.size : isAtlasCurrent(entry) ? entry.atlasSize : 0;
    }

    public boolean isInAtlas(int mapId) {
        Entry entry = entries.get(mapId);
        return entry != null && entry.texture == null && isAtlasCurrent(entry);
    }

    public String describe(int mapId) {
        Entry entry = entries.get(mapId);
        if (entry == null) {
            return "no source";
        }
        return "source v" + entry.version + (entry.sourceMissing ? " missing" : "") + ", texture " + (entry.texture == null ? 0 : entry.texture.size)
                + ", atlas " + (isAtlasCurrent(entry) ? entry.atlasSize : 0) + ", native " + entry.nativeSize + ", needed " + entry.needed;
    }

    public boolean hasSources() {
        return !entries.isEmpty();
    }

    public boolean hasSource(int mapId) {
        return entries.containsKey(mapId);
    }

    public long sourceVersion(int mapId) {
        Entry entry = entries.get(mapId);
        return entry == null || entry.sourceMissing || entry.failedVersion == entry.version ? 0 : entry.version;
    }

    public Supplier<byte[]> source(int mapId) {
        Entry entry = entries.get(mapId);
        return entry == null || entry.sourceMissing ? null : entry.png;
    }

    public long getTextureBytes() {
        return textureBytes;
    }

    public void tick() {
        try {
            if (!FifConfig.hdActive()) {
                if (!entries.isEmpty()) {
                    clearAll();
                }
                drainStale();
                return;
            }
            Minecraft minecraft = Minecraft.getInstance();
            HdLod.refreshProjection(minecraft);
            drainDecoded(minecraft);
            updateEntries();
            dispatchDecodes();
            enforceBudget();
        } finally {
            tick++;
        }
    }

    private void updateEntries() {
        int minRes = FifConfig.hdLodMinResolution.getPixels();
        decodeCandidates.clear();
        for (Entry entry : entries.values()) {
            if (entry.lastUsedTick == tick) {
                entry.needed = entry.neededThisTick;
                entry.priority = entry.priorityThisTick;
            }
            if (tick - entry.lastUsedTick <= 2) {
                planTexture(entry, minRes);
            } else if (entry.texture != null && tick - entry.lastUsedTick > FifConfig.hdUnloadUnusedAfterSeconds * 20L) {
                releaseTexture(entry);
            }
        }
    }

    private void planTexture(Entry entry, int minRes) {
        if (entry.decoding || entry.sourceMissing || entry.failedVersion == entry.version) {
            return;
        }
        boolean atlasCurrent = isAtlasCurrent(entry);
        if ((entry.texture == null && !atlasCurrent) || entry.needsRefresh) {
            decodeCandidates.add(entry);
            return;
        }
        int desired = HdLod.levelSize(entry.nativeSize, entry.needed, minRes);
        if (desired <= MapAtlas.TILE && atlasAllowed(entry)) {
            if (entry.texture == null) {
                if (desired > entry.atlasSize && !linkAtlas(entry, desired)) {
                    decodeCandidates.add(entry);
                }
                return;
            }
            if (entry.texture.size <= MapAtlas.TILE || shouldShrink(entry, minRes, entry.texture.size)) {
                if (atlasCurrent && entry.atlasSize >= desired || linkAtlas(entry, desired)) {
                    releaseTexture(entry);
                } else {
                    decodeCandidates.add(entry);
                }
            }
            return;
        }
        if (entry.texture == null) {
            if (!linkTexture(entry, desired)) {
                decodeCandidates.add(entry);
            }
            return;
        }
        int size = entry.texture.size;
        if (desired > size) {
            entry.downgradeSinceTick = -1;
            if (!linkTexture(entry, desired)) {
                decodeCandidates.add(entry);
            }
        } else if (desired < size) {
            if (entry.texture.refs == 1 && shouldShrink(entry, minRes, size)) {
                decodeCandidates.add(entry);
            }
        } else {
            entry.downgradeSinceTick = -1;
        }
    }

    private boolean shouldShrink(Entry entry, int minRes, int currentSize) {
        int keep = HdLod.levelSize(entry.nativeSize, (long) Math.ceil(entry.needed * DOWNGRADE_HYSTERESIS), minRes);
        if (keep >= currentSize) {
            entry.downgradeSinceTick = -1;
            return false;
        }
        if (entry.downgradeSinceTick < 0) {
            entry.downgradeSinceTick = tick;
            return false;
        }
        long delay = FifConfig.hdLodQuality == FifConfig.LodQuality.CUSTOM ? FifConfig.hdLodCustomDowngradeSeconds * 20L : DOWNGRADE_DELAY_TICKS;
        return tick - entry.downgradeSinceTick >= delay;
    }

    private boolean linkAtlas(Entry entry, int desired) {
        if (entry.content == 0 || entry.needsRefresh || !MapAtlas.INSTANCE.linkShared(entry.mapId, entry.content, desired)) {
            return false;
        }
        entry.inAtlas = true;
        entry.atlasSize = MapAtlas.INSTANCE.sharedSize(entry.content);
        entry.atlasVersion = entry.version;
        return true;
    }

    private boolean linkTexture(Entry entry, int desired) {
        if (entry.content == 0 || entry.needsRefresh) {
            return false;
        }
        SharedTexture shared = textures.get(entry.content);
        if (shared == null || shared.texture == null || shared.size < desired) {
            return false;
        }
        useTexture(entry, shared);
        return true;
    }

    private void useTexture(Entry entry, SharedTexture shared) {
        if (entry.texture == shared) {
            return;
        }
        releaseTexture(entry);
        shared.refs++;
        entry.texture = shared;
    }

    private boolean atlasAllowed(Entry entry) {
        return tick - entry.guiUsedTick > GUI_ATLAS_DELAY_TICKS && FifConfig.atlasActive();
    }

    private static boolean isAtlasCurrent(Entry entry) {
        return entry.inAtlas && entry.atlasVersion == entry.version && MapAtlas.INSTANCE.hasOverride(entry.mapId);
    }

    private void dispatchDecodes() {
        if (decodeCandidates.isEmpty()) {
            return;
        }
        if (decoder == null) {
            int threads = Math.max(1, Math.min(3, Runtime.getRuntime().availableProcessors() / 4));
            AtomicInteger counter = new AtomicInteger();
            decoder = Executors.newFixedThreadPool(threads, r -> {
                Thread thread = new Thread(r, "FastFrameRate-HD-Decoder-" + counter.incrementAndGet());
                thread.setDaemon(true);
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
            maxDecodeJobs = threads * 2;
        }
        decodeCandidates.sort(Comparator.comparingDouble(e -> e.priority));
        int minRes = FifConfig.hdLodMinResolution.getPixels();
        for (Entry entry : decodeCandidates) {
            if (decodeJobs >= maxDecodeJobs) {
                break;
            }
            Supplier<byte[]> png = entry.png;
            long generation = entry.generation;
            long version = entry.version;
            int needed = entry.needed;
            entry.decoding = true;
            decodeJobs++;
            int smooth = FifConfig.smoothLevels();
            boolean atlas = atlasAllowed(entry);
            decoder.execute(() -> decoded.add(decode(entry, generation, version, png, needed, minRes, smooth, atlas)));
        }
        decodeCandidates.clear();
    }

    private DecodeResult decode(Entry entry, long generation, long version, Supplier<byte[]> png, int needed, int minRes, int smooth, boolean atlas) {
        NativeImage image = null;
        try {
            byte[] bytes = png.get();
            if (bytes == null) {
                return new DecodeResult(entry, generation, version, null, null, 0, 0, true, null, 0, false);
            }
            long content = contentKey(bytes);
            int headerSize = pngSize(bytes);
            if (headerSize > 0) {
                int wanted = HdLod.levelSize(headerSize, needed, minRes);
                int resident = wanted <= MapAtlas.TILE && atlas ? MapAtlas.INSTANCE.sharedSize(content) : textureSizes.getOrDefault(content, 0);
                if (resident >= wanted) {
                    return new DecodeResult(entry, generation, version, null, null, headerSize, wanted, false, null, content, true);
                }
            }
            image = NativeImage.read(bytes);
            int width = image.getWidth();
            int height = image.getHeight();
            int nativeSize = Math.max(width, height);
            int size = HdLod.levelSize(nativeSize, needed, minRes);
            if (size < nativeSize) {
                double scale = size / (double) nativeSize;
                NativeImage resized = new NativeImage(Math.max(1, (int) Math.round(width * scale)), Math.max(1, (int) Math.round(height * scale)), false);
                image.resizeSubRectTo(0, 0, width, height, resized);
                image.close();
                image = resized;
            }
            NativeImage[] mipmaps = smooth > 0 && size > MapAtlas.TILE
                    ? MipmappedTexture.mipmaps(image, MipmappedTexture.levelsFor(image.getWidth(), image.getHeight(), MapAtlas.TILE >> smooth)) : null;
            return new DecodeResult(entry, generation, version, image, mipmaps, nativeSize, size, false, null, content, false);
        } catch (Throwable e) {
            if (image != null) {
                image.close();
            }
            return new DecodeResult(entry, generation, version, null, null, 0, 0, false, e, 0, false);
        }
    }

    private static long contentKey(byte[] bytes) {
        CRC32C castagnoli = new CRC32C();
        castagnoli.update(bytes, 0, bytes.length);
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length);
        long key = (castagnoli.getValue() << 32 | crc.getValue()) ^ (long) bytes.length * 0x9E3779B97F4A7C15L;
        return key == 0 ? 1 : key;
    }

    private static int pngSize(byte[] bytes) {
        if (bytes.length < 24 || (bytes[0] & 0xFF) != 0x89 || bytes[1] != 'P' || bytes[2] != 'N' || bytes[3] != 'G'
                || bytes[12] != 'I' || bytes[13] != 'H' || bytes[14] != 'D' || bytes[15] != 'R') {
            return 0;
        }
        int width = (bytes[16] & 0xFF) << 24 | (bytes[17] & 0xFF) << 16 | (bytes[18] & 0xFF) << 8 | bytes[19] & 0xFF;
        int height = (bytes[20] & 0xFF) << 24 | (bytes[21] & 0xFF) << 16 | (bytes[22] & 0xFF) << 8 | bytes[23] & 0xFF;
        return width > 0 && height > 0 ? Math.max(width, height) : 0;
    }

    private void drainDecoded(Minecraft minecraft) {
        long pixels = 0;
        DecodeResult result;
        while ((result = decoded.peek()) != null) {
            if (pixels >= UPLOAD_PIXEL_BUDGET_PER_TICK) {
                break;
            }
            decoded.poll();
            decodeJobs--;
            Entry entry = result.entry();
            if (entries.get(entry.mapId) != entry || result.generation() != entry.generation) {
                result.close();
                continue;
            }
            entry.decoding = false;
            if (result.missing()) {
                entry.sourceMissing = true;
                continue;
            }
            if (result.error() != null) {
                FastImageFrames.LOGGER.warn("Unable to decode the HD image of map {}", entry.mapId, result.error());
                entry.failedVersion = result.version();
                continue;
            }
            entry.nativeSize = result.nativeSize();
            entry.content = result.content();
            entry.downgradeSinceTick = -1;
            boolean toAtlas = result.size() <= MapAtlas.TILE && atlasAllowed(entry);
            if (result.shared()) {
                entry.needsRefresh = false;
                if (toAtlas ? !linkAtlas(entry, result.size()) : !linkTexture(entry, result.size())) {
                    entry.needsRefresh = true;
                    entry.content = 0;
                } else if (toAtlas) {
                    releaseTexture(entry);
                }
                continue;
            }
            entry.needsRefresh = false;
            pixels += (long) result.image().getWidth() * result.image().getHeight();
            if (toAtlas) {
                try {
                    MapAtlas.INSTANCE.setSharedOverride(entry.mapId, result.content(), result.image(), result.size());
                } finally {
                    result.close();
                }
                entry.inAtlas = true;
                entry.atlasSize = MapAtlas.INSTANCE.sharedSize(result.content());
                entry.atlasVersion = result.version();
                releaseTexture(entry);
                continue;
            }
            SharedTexture shared = textures.get(result.content());
            boolean shrinkOwn = shared != null && shared.refs == 1 && entry.texture == shared && result.size() < shared.size;
            if (shared != null && shared.texture != null && shared.size >= result.size() && !shrinkOwn) {
                result.close();
                useTexture(entry, shared);
                continue;
            }
            HdMapTexture texture;
            try {
                texture = new HdMapTexture(shared == null ? Long.toHexString(result.content()) : shared.id.toString(), result.image(), result.mipmaps());
                MipmappedTexture.close(result.mipmaps());
            } catch (Throwable e) {
                result.close();
                FastImageFrames.LOGGER.warn("Unable to upload the HD image of map {}", entry.mapId, e);
                entry.failedVersion = result.version();
                continue;
            }
            if (shared == null) {
                shared = new SharedTexture(result.content());
                textures.put(result.content(), shared);
            }
            long previousBytes = shared.texture == null ? 0 : shared.texture.getSizeBytes();
            MipmappedTexture.register(shared.id, texture);
            MipmappedTexture.replaced(shared.texture);
            textureBytes += texture.getSizeBytes() - previousBytes;
            shared.texture = texture;
            shared.size = result.size();
            textureSizes.put(shared.content, shared.size);
            useTexture(entry, shared);
        }
    }

    private void drainStale() {
        DecodeResult result;
        while ((result = decoded.poll()) != null) {
            decodeJobs--;
            result.close();
        }
    }

    private void cancelDecode(Entry entry) {
        entry.generation++;
        entry.decoding = false;
    }

    private void enforceBudget() {
        long budget = FifConfig.hdTextureMemoryMB * MB;
        if (textureBytes <= budget) {
            return;
        }
        evictionCandidates.clear();
        for (Entry entry : entries.values()) {
            if (entry.texture != null && tick - entry.lastUsedTick > 2) {
                evictionCandidates.add(entry);
            }
        }
        evictionCandidates.sort(Comparator.comparingLong(e -> e.lastUsedTick));
        for (Entry entry : evictionCandidates) {
            if (textureBytes <= budget) {
                break;
            }
            releaseTexture(entry);
        }
        evictionCandidates.clear();
    }

    public void onConfigChanged() {
        if (!FifConfig.hdActive()) {
            clearAll();
            return;
        }
        if (FifConfig.hdLodQuality != lastQuality || FifConfig.hdLodMinResolution != lastMinResolution || FifConfig.smoothLevels() != lastSmooth) {
            lastQuality = FifConfig.hdLodQuality;
            lastMinResolution = FifConfig.hdLodMinResolution;
            lastSmooth = FifConfig.smoothLevels();
            for (Entry entry : entries.values()) {
                cancelDecode(entry);
                entry.needsRefresh = true;
            }
        }
        enforceBudget();
    }

    private void clearAll() {
        for (Entry entry : entries.values()) {
            cancelDecode(entry);
            releaseTexture(entry);
            releaseAtlas(entry);
        }
        entries.clear();
    }

    private void releaseTexture(Entry entry) {
        SharedTexture shared = entry.texture;
        if (shared == null) {
            return;
        }
        entry.texture = null;
        entry.downgradeSinceTick = -1;
        if (--shared.refs > 0) {
            return;
        }
        textures.remove(shared.content);
        textureSizes.remove(shared.content);
        if (shared.texture != null) {
            textureBytes -= shared.texture.getSizeBytes();
            MipmappedTexture.release(shared.id, shared.texture);
            shared.texture = null;
        }
    }

    private void releaseAtlas(Entry entry) {
        if (entry.inAtlas) {
            entry.inAtlas = false;
            MapAtlas.INSTANCE.clearOverride(entry.mapId);
        }
    }

}
