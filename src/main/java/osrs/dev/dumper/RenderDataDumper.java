package osrs.dev.dumper;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.runelite.cache.ConfigType;
import net.runelite.cache.IndexType;
import net.runelite.cache.ItemManager;
import net.runelite.cache.NpcManager;
import net.runelite.cache.ObjectManager;
import net.runelite.cache.OverlayManager;
import net.runelite.cache.TextureManager;
import net.runelite.cache.UnderlayManager;
import net.runelite.cache.definitions.FrameDefinition;
import net.runelite.cache.definitions.FramemapDefinition;
import net.runelite.cache.definitions.ItemDefinition;
import net.runelite.cache.definitions.KitDefinition;
import net.runelite.cache.definitions.LocationsDefinition;
import net.runelite.cache.definitions.MapDefinition;
import net.runelite.cache.definitions.ModelDefinition;
import net.runelite.cache.definitions.NpcDefinition;
import net.runelite.cache.definitions.ObjectDefinition;
import net.runelite.cache.definitions.OverlayDefinition;
import net.runelite.cache.definitions.SequenceDefinition;
import net.runelite.cache.definitions.SpotAnimDefinition;
import net.runelite.cache.definitions.TextureDefinition;
import net.runelite.cache.definitions.UnderlayDefinition;
import net.runelite.cache.definitions.loaders.FrameLoader;
import net.runelite.cache.definitions.loaders.FramemapLoader;
import net.runelite.cache.definitions.loaders.KitLoader;
import net.runelite.cache.definitions.loaders.ModelLoader;
import net.runelite.cache.definitions.loaders.SequenceLoader;
import net.runelite.cache.definitions.loaders.SpotAnimLoader;
import net.runelite.cache.fs.Archive;
import net.runelite.cache.fs.ArchiveFiles;
import net.runelite.cache.fs.FSFile;
import net.runelite.cache.fs.Index;
import net.runelite.cache.fs.Store;
import net.runelite.cache.region.Location;
import net.runelite.cache.region.Region;
import net.runelite.cache.region.RegionLoader;
import net.runelite.cache.util.KeyProvider;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.Writer;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * What a 3D viewer needs to draw a game scene, decoded from an existing cache by RuneLite's cache library: every
 * model's geometry, the classic animation frames sequences use and their skeletons, the sequence, spot animation,
 * kit and texture definitions, and for chosen regions the ground and the objects on it. The format is in
 * docs/render-data-format.md.
 * Skeletal ("maya") animations aren't exported: RuneLite's cache library doesn't decode them.
 */
public final class RenderDataDumper {
    // The Fortis Colosseum, the Fight Caves and the Inferno: where titan-plugin's game_sim scenarios start.
    private static final int[] DEFAULT_REGIONS = {7216, 9551, 9043};
    // Objects the game server spawns, which no region's map places: the Inferno's pillars, one per damage stage
    // (the OSRS Wiki's object ids).
    private static final int[] SPAWNED_OBJECTS = {30284, 30285, 30286, 30287};
    static final int FORMAT_VERSION = 1;
    // The client blends each tile's underlay colour with those around it, summing a sliding window that runs from
    // 4 tiles before the tile to 5 after it on each axis.
    private static final int BLEND_BEFORE = 4;
    private static final int BLEND_AFTER = 5;
    private static final int PLANES = 4;
    private static final int REGION_SIZE = 64;
    // An overlay of this colour isn't drawn, leaving the tile's underlay to show (or nothing).
    private static final int HIDDEN_OVERLAY_RGB = 0xFF00FF;
    // In terrain files: a tile without an underlay or overlay colour.
    private static final int NO_COLOUR = 0xFFFF;

    // The vertices of each animation label, which ModelLoader builds from the per-vertex labels and then drops.
    private static final Field VERTEX_GROUPS;

    static {
        try {
            VERTEX_GROUPS = ModelDefinition.class.getDeclaredField("vertexGroups");
            VERTEX_GROUPS.setAccessible(true);
        } catch (NoSuchFieldException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private RenderDataDumper() {}

    public static void main(String[] args) throws Exception {
        Path cache = Path.of(Dumper.CACHE_DIR);
        Path keys = Path.of(Dumper.XTEA_DIR, "keys.json");
        Path output = Path.of("build", "render");
        Set<Integer> regions = new TreeSet<>();
        for (int region : DEFAULT_REGIONS) regions.add(region);
        for (int i = 0; i < args.length; i++) {
            if ("--help".equals(args[i])) {
                System.out.println("RenderDataDumper [--cache directory] [--keys keys.json] [--output new-directory]"
                        + " [--regions id,id,...]");
                System.out.println("Defaults: cache=" + cache + ", keys=" + keys + ", output=" + output
                        + ", regions=" + regions);
                return;
            }
            String option = args[i];
            if (!(option.equals("--cache") || option.equals("--keys") || option.equals("--output")
                    || option.equals("--regions")) || i + 1 == args.length || args[i + 1].startsWith("--")) {
                throw new IllegalArgumentException("Unknown option or missing value: " + option);
            }
            String value = args[++i];
            switch (option) {
                case "--cache": cache = Path.of(value); break;
                case "--keys": keys = Path.of(value); break;
                case "--output": output = Path.of(value); break;
                case "--regions":
                    regions.clear();
                    for (String id : value.split(",")) regions.add(Integer.parseInt(id.trim()));
                    break;
                default: throw new AssertionError(option);
            }
        }
        export(cache, keys, output, regions);
    }

    static void export(Path cache, Path keys, Path output, Set<Integer> regions) throws Exception {
        if (!Files.isRegularFile(cache.resolve("main_file_cache.dat2"))
                || !Files.isRegularFile(cache.resolve("main_file_cache.idx255")) || !Files.isRegularFile(keys)) {
            throw new IOException("An existing disk cache and OpenRS2 keys.json are required: " + cache + ", " + keys);
        }
        output = output.toAbsolutePath();
        if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Output already exists; choose a new --output directory: " + output);
        }
        Files.createDirectories(output.getParent());
        Path staging = Files.createTempDirectory(output.getParent(), ".render-dump-");
        try {
            Map<String, Object> manifest = new LinkedHashMap<>();
            manifest.put("schemaVersion", FORMAT_VERSION);
            manifest.put("generatedAt", Instant.now().toString());
            // Keep this coordinate in sync with the pinned dependency in build.gradle.kts.
            manifest.put("cacheDecoder", "net.runelite:cache:1.13.1");
            manifest.put("cachePath", cache.toAbsolutePath().toString());
            try (Store store = new Store(cache.toFile())) {
                store.load();
                manifest.put("modelsIndexRevision", store.getIndex(IndexType.MODELS).getRevision());
                manifest.put("configsIndexRevision", store.getIndex(IndexType.CONFIGS).getRevision());
                manifest.put("mapsIndexRevision", store.getIndex(IndexType.MAPS).getRevision());

                Map<Integer, SequenceDefinition> sequences = loadSequences(store);
                manifest.put("modelCount", writeModels(store, staging.resolve("models.bin")));
                int[] frameCounts = writeFrames(store, sequences, staging.resolve("frames.bin"));
                manifest.put("skeletonCount", frameCounts[0]);
                manifest.put("frameCount", frameCounts[1]);
                writeJson(staging.resolve("sequences.json"), sequenceJson(sequences));
                writeJson(staging.resolve("spotanims.json"), spotAnimJson(store));
                writeJson(staging.resolve("kits.json"), kitJson(store));
                writeJson(staging.resolve("textures.json"), textureJson(store));
                writeJson(staging.resolve("npcs.json"), npcJson(store));
                writeJson(staging.resolve("items.json"), itemJson(store));

                Map<Integer, String> unavailable = new TreeMap<>();
                Set<Integer> objectIds = writeTerrain(store, FullCollisionDumper.readKeys(keys), regions,
                        staging.resolve("terrain"), unavailable);
                manifest.put("regions", regions);
                manifest.put("unavailableRegions", unavailable);
                for (int id : SPAWNED_OBJECTS) objectIds.add(id);
                ObjectManager objects = new ObjectManager(store);
                objects.load();
                Map<String, Object> objectJson = new LinkedHashMap<>();
                objectJson.put("schemaVersion", FORMAT_VERSION);
                Map<String, ObjectDefinition> byId = new LinkedHashMap<>();
                for (int id : objectIds) {
                    ObjectDefinition object = objects.getObject(id);
                    if (object != null) byId.put(Integer.toString(id), object);
                }
                objectJson.put("objects", byId);
                writeJson(staging.resolve("objects.json"), objectJson);
                manifest.put("objectCount", byId.size());
            }
            writeJson(staging.resolve("manifest.json"), manifest);
            // Publish only a complete export; never replace an existing one.
            Files.move(staging, output);
            System.out.printf("Exported render data to %s%n", output);
        } finally {
            if (Files.exists(staging)) {
                try (Stream<Path> files = Files.walk(staging)) {
                    for (Path file : (Iterable<Path>) files.sorted(Comparator.reverseOrder())::iterator) {
                        Files.delete(file);
                    }
                }
            }
        }
    }

    // ---- models ----

    private static int writeModels(Store store, Path file) throws Exception {
        Index index = store.getIndex(IndexType.MODELS);
        List<Archive> archives = new ArrayList<>(index.getArchives());
        archives.sort(Comparator.comparingInt(Archive::getArchiveId));
        int written = 0;
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file), 1 << 20)) {
            LittleEndian header = new LittleEndian();
            header.bytes("GSMD");
            header.i32(FORMAT_VERSION);
            header.i32(archives.size());
            header.writeTo(out);
            for (Archive archive : archives) {
                int id = archive.getArchiveId();
                LittleEndian record = new LittleEndian();
                try {
                    byte[] data = archive.decompress(store.getStorage().loadArchive(archive));
                    model(new ModelLoader().load(id, data), record);
                } catch (Exception e) {
                    // An empty record: the reader treats the model as missing.
                    System.err.printf("Model %d: %s%n", id, e);
                    record = new LittleEndian();
                }
                LittleEndian prefix = new LittleEndian();
                prefix.i32(id);
                prefix.i32(record.size());
                prefix.writeTo(out);
                record.writeTo(out);
                if (record.size() > 0) ++written;
            }
        }
        return written;
    }

    private static void model(ModelDefinition model, LittleEndian out) throws IllegalAccessException {
        int[][] groups = (int[][]) VERTEX_GROUPS.get(model);
        int flags = (groups != null ? 1 : 0)
                | (model.faceRenderTypes != null ? 2 : 0)
                | (model.faceRenderPriorities != null ? 4 : 0)
                | (model.faceTransparencies != null ? 8 : 0)
                | (model.faceTextures != null ? 16 : 0)
                | (model.packedTransparencyVertexGroups != null ? 32 : 0)
                | (fitsShort(model.vertexX, model.vertexY, model.vertexZ, model.vertexCount) ? 0 : 64);
        out.i32(model.vertexCount);
        out.i32(model.faceCount);
        out.u8(flags);
        out.u8(model.priority);
        out.i16(0);
        for (int[] axis : new int[][]{model.vertexX, model.vertexY, model.vertexZ}) {
            for (int v = 0; v < model.vertexCount; ++v) {
                if ((flags & 64) != 0) out.i32(axis[v]);
                else out.i16(axis[v]);
            }
        }
        if (groups != null) {
            int[] labels = new int[model.vertexCount];
            for (int label = 0; label < groups.length; ++label) {
                for (int vertex : groups[label]) labels[vertex] = label;
            }
            for (int label : labels) out.u8(label);
        }
        for (int f = 0; f < model.faceCount; ++f) out.i16(model.faceIndices1[f]);
        for (int f = 0; f < model.faceCount; ++f) out.i16(model.faceIndices2[f]);
        for (int f = 0; f < model.faceCount; ++f) out.i16(model.faceIndices3[f]);
        for (int f = 0; f < model.faceCount; ++f) out.i16(model.faceColors[f]);
        if (model.faceRenderTypes != null) for (byte b : model.faceRenderTypes) out.u8(b);
        if (model.faceRenderPriorities != null) for (byte b : model.faceRenderPriorities) out.u8(b);
        if (model.faceTransparencies != null) for (byte b : model.faceTransparencies) out.u8(b);
        if (model.faceTextures != null) for (short s : model.faceTextures) out.i16(s);
        if (model.packedTransparencyVertexGroups != null) {
            for (int label : model.packedTransparencyVertexGroups) out.u8(label);
        }
    }

    private static boolean fitsShort(int[] x, int[] y, int[] z, int count) {
        for (int v = 0; v < count; ++v) {
            if (x[v] != (short) x[v] || y[v] != (short) y[v] || z[v] != (short) z[v]) return false;
        }
        return true;
    }

    // ---- animations ----

    private static Map<Integer, SequenceDefinition> loadSequences(Store store) throws IOException {
        Archive archive = store.getIndex(IndexType.CONFIGS).getArchive(ConfigType.SEQUENCE.getId());
        SequenceLoader loader = new SequenceLoader().configureForRevision(archive.getRevision());
        Map<Integer, SequenceDefinition> sequences = new TreeMap<>();
        for (FSFile file : archive.getFiles(store.getStorage().loadArchive(archive)).getFiles()) {
            sequences.put(file.getFileId(), loader.load(file.getFileId(), file.getContents()));
        }
        return sequences;
    }

    /**
     * The frames classic sequences name and the skeletons they move. Only those: the frame archives also hold
     * skeletal keyframes, which FrameLoader would misread.
     */
    private static int[] writeFrames(Store store, Map<Integer, SequenceDefinition> sequences, Path file)
            throws IOException {
        Set<Integer> frameIds = new TreeSet<>();
        for (SequenceDefinition sequence : sequences.values()) {
            if (sequence.animMayaID >= 0 || sequence.frameIDs == null) continue;
            for (int frame : sequence.frameIDs) frameIds.add(frame);
        }
        Index frameIndex = store.getIndex(IndexType.ANIMATIONS);
        Index skeletonIndex = store.getIndex(IndexType.SKELETONS);
        Map<Integer, ArchiveFiles> archives = new HashMap<>();
        Map<Integer, FramemapDefinition> skeletons = new TreeMap<>();
        List<FrameDefinition> frames = new ArrayList<>();
        for (int frameId : frameIds) {
            int group = frameId >>> 16;
            ArchiveFiles files = archives.get(group);
            if (files == null && !archives.containsKey(group)) {
                Archive archive = frameIndex.getArchive(group);
                files = archive == null ? null : archive.getFiles(store.getStorage().loadArchive(archive));
                archives.put(group, files);
            }
            if (files == null) continue;
            FSFile frame = files.findFile(frameId & 0xFFFF);
            if (frame == null) continue;
            byte[] contents = frame.getContents();
            // A frame starts with the id of its skeleton.
            int skeletonId = (contents[0] & 0xFF) << 8 | contents[1] & 0xFF;
            FramemapDefinition skeleton = skeletons.get(skeletonId);
            if (skeleton == null) {
                Archive archive = skeletonIndex.getArchive(skeletonId);
                if (archive == null) continue;
                skeleton = new FramemapLoader().load(skeletonId,
                        archive.decompress(store.getStorage().loadArchive(archive)));
                skeletons.put(skeletonId, skeleton);
            }
            try {
                frames.add(new FrameLoader().load(skeleton, frameId, contents));
            } catch (RuntimeException e) {
                System.err.printf("Frame %d: %s%n", frameId, e);
            }
        }
        LittleEndian out = new LittleEndian();
        out.bytes("GSFR");
        out.i32(FORMAT_VERSION);
        out.i32(skeletons.size());
        for (FramemapDefinition skeleton : skeletons.values()) {
            out.i32(skeleton.id);
            // The cache stores a skeleton's group count, a group's label count and each label in a byte.
            out.u8(skeleton.length);
            for (int g = 0; g < skeleton.length; ++g) {
                out.u8(skeleton.types[g]);
                out.u8(skeleton.frameMaps[g].length);
                for (int label : skeleton.frameMaps[g]) out.u8(label);
            }
        }
        out.i32(frames.size());
        for (FrameDefinition frame : frames) {
            out.i32(frame.id);
            out.i32(frame.framemap.id);
            out.u8(frame.showing ? 1 : 0);
            // Groups index a skeleton's (at most 255) groups; the cache stores each offset in at most 16 bits.
            out.u8(frame.translatorCount);
            for (int t = 0; t < frame.translatorCount; ++t) {
                out.u8(frame.indexFrameIds[t]);
                out.i16(frame.translator_x[t]);
                out.i16(frame.translator_y[t]);
                out.i16(frame.translator_z[t]);
            }
        }
        try (OutputStream stream = new BufferedOutputStream(Files.newOutputStream(file))) {
            out.writeTo(stream);
        }
        return new int[]{skeletons.size(), frames.size()};
    }

    private static Map<String, Object> sequenceJson(Map<Integer, SequenceDefinition> sequences) {
        Map<String, Object> byId = new LinkedHashMap<>();
        for (SequenceDefinition s : sequences.values()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("frameIds", s.frameIDs);
            o.put("frameLengths", s.frameLengths);
            o.put("frameStep", s.frameStep);
            o.put("interleaveLeave", s.interleaveLeave);
            o.put("stretches", s.stretches);
            o.put("forcedPriority", s.forcedPriority);
            o.put("leftHandItem", s.leftHandItem);
            o.put("rightHandItem", s.rightHandItem);
            o.put("maxLoops", s.maxLoops);
            o.put("precedenceAnimating", s.precedenceAnimating);
            o.put("priority", s.priority);
            o.put("replyMode", s.replyMode);
            o.put("animMayaId", s.animMayaID);
            byId.put(Integer.toString(s.getId()), o);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schemaVersion", FORMAT_VERSION);
        json.put("sequences", byId);
        return json;
    }

    private static Map<String, Object> spotAnimJson(Store store) throws IOException {
        Archive archive = store.getIndex(IndexType.CONFIGS).getArchive(ConfigType.SPOTANIM.getId());
        Map<String, Object> byId = new LinkedHashMap<>();
        List<FSFile> files = new ArrayList<>(archive.getFiles(store.getStorage().loadArchive(archive)).getFiles());
        files.sort(Comparator.comparingInt(FSFile::getFileId));
        for (FSFile file : files) {
            SpotAnimDefinition s = new SpotAnimLoader().load(file.getFileId(), file.getContents());
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("model", s.modelId);
            o.put("animation", s.animationId);
            o.put("resizeX", s.resizeX);
            o.put("resizeY", s.resizeY);
            o.put("rotation", s.rotaton);
            o.put("ambient", s.ambient);
            o.put("contrast", s.contrast);
            o.put("recolorToFind", s.recolorToFind);
            o.put("recolorToReplace", s.recolorToReplace);
            o.put("textureToFind", s.textureToFind);
            o.put("textureToReplace", s.textureToReplace);
            byId.put(Integer.toString(file.getFileId()), o);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schemaVersion", FORMAT_VERSION);
        json.put("spotanims", byId);
        return json;
    }

    private static Map<String, Object> kitJson(Store store) throws IOException {
        Archive archive = store.getIndex(IndexType.CONFIGS).getArchive(ConfigType.IDENTKIT.getId());
        Map<String, Object> byId = new LinkedHashMap<>();
        List<FSFile> files = new ArrayList<>(archive.getFiles(store.getStorage().loadArchive(archive)).getFiles());
        files.sort(Comparator.comparingInt(FSFile::getFileId));
        for (FSFile file : files) {
            KitDefinition kit = new KitLoader().load(file.getFileId(), file.getContents());
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("bodyPart", kit.bodyPartId);
            o.put("models", kit.models);
            o.put("nonSelectable", kit.nonSelectable);
            o.put("recolorToFind", kit.recolorToFind);
            o.put("recolorToReplace", kit.recolorToReplace);
            o.put("retextureToFind", kit.retextureToFind);
            o.put("retextureToReplace", kit.retextureToReplace);
            byId.put(Integer.toString(file.getFileId()), o);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schemaVersion", FORMAT_VERSION);
        json.put("kits", byId);
        return json;
    }

    /** How every NPC looks: its models, recolours, scale, and stand and walk animations. */
    private static Map<String, Object> npcJson(Store store) throws IOException {
        NpcManager npcs = new NpcManager(store);
        npcs.load();
        List<NpcDefinition> sorted = new ArrayList<>(npcs.getNpcs());
        sorted.sort(Comparator.comparingInt(npc -> npc.id));
        Map<String, Object> byId = new LinkedHashMap<>();
        for (NpcDefinition npc : sorted) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", npc.name);
            o.put("size", npc.size);
            o.put("models", npc.models);
            o.put("recolorToFind", npc.recolorToFind);
            o.put("recolorToReplace", npc.recolorToReplace);
            o.put("retextureToFind", npc.retextureToFind);
            o.put("retextureToReplace", npc.retextureToReplace);
            o.put("widthScale", npc.widthScale);
            o.put("heightScale", npc.heightScale);
            o.put("standingAnimation", npc.standingAnimation);
            o.put("walkingAnimation", npc.walkingAnimation);
            o.put("runAnimation", npc.runAnimation);
            o.put("ambient", npc.ambient);
            o.put("contrast", npc.contrast);
            byId.put(Integer.toString(npc.id), o);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schemaVersion", FORMAT_VERSION);
        json.put("npcs", byId);
        return json;
    }

    /** How every item with a worn model looks on a player: its models, recolours and the slots it covers. */
    private static Map<String, Object> itemJson(Store store) throws IOException {
        ItemManager items = new ItemManager(store);
        items.load();
        List<ItemDefinition> sorted = new ArrayList<>(items.getItems());
        sorted.sort(Comparator.comparingInt(ItemDefinition::getId));
        Map<String, Object> byId = new LinkedHashMap<>();
        for (ItemDefinition item : sorted) {
            if (item.maleModel0 < 0 && item.femaleModel0 < 0) continue;
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("name", item.name);
            o.put("maleModels", new int[]{item.maleModel0, item.maleModel1, item.maleModel2});
            o.put("maleOffset", item.maleOffset);
            o.put("femaleModels", new int[]{item.femaleModel0, item.femaleModel1, item.femaleModel2});
            o.put("femaleOffset", item.femaleOffset);
            o.put("recolorToFind", item.colorFind);
            o.put("recolorToReplace", item.colorReplace);
            o.put("retextureToFind", item.textureFind);
            o.put("retextureToReplace", item.textureReplace);
            o.put("wearPos1", item.wearPos1);
            o.put("wearPos2", item.wearPos2);
            o.put("wearPos3", item.wearPos3);
            byId.put(Integer.toString(item.getId()), o);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schemaVersion", FORMAT_VERSION);
        json.put("items", byId);
        return json;
    }

    /** Each texture's average colour, a packed HSL value the client keeps for drawing it untextured. */
    private static Map<String, Object> textureJson(Store store) throws IOException {
        TextureManager textures = new TextureManager(store);
        textures.load();
        Map<String, Object> byId = new TreeMap<>(Comparator.comparingInt(Integer::parseInt));
        for (TextureDefinition texture : textures.getTextures()) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("averageHsl", texture.missingColor);
            byId.put(Integer.toString(texture.getId()), o);
        }
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("schemaVersion", FORMAT_VERSION);
        json.put("textures", byId);
        return json;
    }

    // ---- terrain ----

    /** Writes each region's terrain file; returns the ids of the objects placed in them. */
    private static Set<Integer> writeTerrain(Store store, KeyProvider keys, Set<Integer> regionIds, Path directory,
                                             Map<Integer, String> unavailable) throws IOException {
        Files.createDirectories(directory);
        UnderlayManager underlays = new UnderlayManager(store);
        underlays.load();
        OverlayManager overlays = new OverlayManager(store);
        overlays.load();
        for (UnderlayDefinition underlay : underlays.getUnderlays()) underlay.calculateHsl();
        for (OverlayDefinition overlay : overlays.getOverlays()) overlay.calculateHsl();
        RegionLoader loader = new RegionLoader(store, keys);
        Map<Integer, Region> loaded = new HashMap<>();
        Set<Integer> objectIds = new TreeSet<>();
        for (int id : regionIds) {
            Region region = region(loader, loaded, id);
            if (region == null) {
                unavailable.put(id, "missing or undecodable terrain or locations");
                continue;
            }
            Terrain terrain = new Terrain(loader, loaded, underlays, overlays, region);
            LittleEndian out = new LittleEndian();
            out.bytes("GSTR");
            out.i32(FORMAT_VERSION);
            out.i32(id);
            for (int plane = 0; plane < PLANES; ++plane) {
                // Corner heights, one corner more than tiles per side: the far edge is the next region's.
                for (int x = 0; x <= REGION_SIZE; ++x) {
                    for (int y = 0; y <= REGION_SIZE; ++y) out.i32(terrain.height(plane, x, y));
                }
                for (int x = 0; x < REGION_SIZE; ++x) {
                    for (int y = 0; y < REGION_SIZE; ++y) {
                        out.i16(terrain.underlayHsl(plane, x, y));
                        out.i16(terrain.overlayHsl(plane, x, y));
                        out.i16(terrain.overlayTexture(plane, x, y));
                        out.u8(region.getOverlayPath(plane, x, y));
                        out.u8(region.getOverlayRotation(plane, x, y));
                        out.u8(region.getTileSetting(plane, x, y));
                    }
                }
            }
            List<Location> locations = region.getLocations();
            out.i32(locations.size());
            for (Location location : locations) {
                out.i32(location.getId());
                out.u8(location.getType());
                out.u8(location.getOrientation());
                out.u8(location.getPosition().getZ());
                out.u8(location.getPosition().getX() - region.getBaseX());
                out.u8(location.getPosition().getY() - region.getBaseY());
                objectIds.add(location.getId());
            }
            try (OutputStream stream = new BufferedOutputStream(Files.newOutputStream(directory.resolve(id + ".bin")))) {
                out.writeTo(stream);
            }
        }
        return objectIds;
    }

    /** The region with its terrain and locations, cached; nothing when either is missing or can't be decoded. */
    private static Region region(RegionLoader loader, Map<Integer, Region> loaded, int id) {
        if (loaded.containsKey(id)) return loaded.get(id);
        Region region = null;
        try {
            MapDefinition terrain = loader.loadMapDef(id);
            LocationsDefinition locations = loader.loadLocDef(id);
            if (terrain != null && locations != null) {
                region = new Region(id);
                region.loadTerrain(terrain);
                region.loadLocations(locations);
            }
        } catch (IOException | RuntimeException e) {
            System.err.printf("Region %d: %s%n", id, e);
        }
        loaded.put(id, region);
        return region;
    }

    /** A region's ground as the client colours it, reading across into its neighbours at the edges. */
    private static final class Terrain {
        private final RegionLoader loader;
        private final Map<Integer, Region> loaded;
        private final UnderlayManager underlays;
        private final OverlayManager overlays;
        private final Region region;

        Terrain(RegionLoader loader, Map<Integer, Region> loaded, UnderlayManager underlays, OverlayManager overlays,
                Region region) {
            this.loader = loader;
            this.loaded = loaded;
            this.underlays = underlays;
            this.overlays = overlays;
            this.region = region;
        }

        /** The region holding a tile given relative to this region's south-west corner, or nothing. */
        private Region at(int x, int y) {
            int worldX = region.getBaseX() + x;
            int worldY = region.getBaseY() + y;
            if (x >= 0 && x < REGION_SIZE && y >= 0 && y < REGION_SIZE) return region;
            return region(loader, loaded, (worldX >> 6) << 8 | (worldY >> 6));
        }

        int height(int plane, int x, int y) {
            Region r = at(x, y);
            // Without the neighbour the far edge repeats this region's last row.
            if (r == null) return region.getTileHeight(plane, Math.min(x, REGION_SIZE - 1), Math.min(y, REGION_SIZE - 1));
            return r.getTileHeight(plane, Math.floorMod(x, REGION_SIZE), Math.floorMod(y, REGION_SIZE));
        }

        private UnderlayDefinition underlay(int plane, int x, int y) {
            Region r = at(x, y);
            if (r == null) return null;
            int id = r.getUnderlayId(plane, Math.floorMod(x, REGION_SIZE), Math.floorMod(y, REGION_SIZE));
            if (id <= 0) return null;
            return underlays.provide(id - 1);
        }

        /**
         * The tile's underlay colour blended with the underlays around it, as the client blends them, packed as
         * the client's 16-bit HSL; NO_COLOUR without an underlay.
         */
        int underlayHsl(int plane, int x, int y) {
            if (region.getUnderlayId(plane, x, y) <= 0) return NO_COLOUR;
            int hue = 0, saturation = 0, lightness = 0, multiplier = 0, count = 0;
            for (int dx = -BLEND_BEFORE; dx <= BLEND_AFTER; ++dx) {
                for (int dy = -BLEND_BEFORE; dy <= BLEND_AFTER; ++dy) {
                    UnderlayDefinition u = underlay(plane, x + dx, y + dy);
                    if (u == null) continue;
                    hue += u.getHue();
                    saturation += u.getSaturation();
                    lightness += u.getLightness();
                    multiplier += u.getHueMultiplier();
                    ++count;
                }
            }
            if (count == 0 || multiplier == 0) return NO_COLOUR;
            return packHsl(hue * 256 / multiplier, saturation / count, lightness / count);
        }

        private OverlayDefinition overlay(int plane, int x, int y) {
            int id = region.getOverlayId(plane, x, y);
            if (id <= 0) return null;
            return overlays.provide(id - 1);
        }

        /** NO_COLOUR without an overlay, a hidden one, or a textured one. */
        int overlayHsl(int plane, int x, int y) {
            OverlayDefinition overlay = overlay(plane, x, y);
            if (overlay == null || overlay.getTexture() >= 0 || overlay.getRgbColor() == HIDDEN_OVERLAY_RGB) {
                return NO_COLOUR;
            }
            return packHsl(overlay.getHue(), overlay.getSaturation(), overlay.getLightness());
        }

        /** -1 without a textured overlay. */
        int overlayTexture(int plane, int x, int y) {
            OverlayDefinition overlay = overlay(plane, x, y);
            return overlay == null ? -1 : overlay.getTexture();
        }

        /** The client's packing of hue, saturation and lightness (0 to 255 each) into 16 bits. */
        private static int packHsl(int hue, int saturation, int lightness) {
            if (lightness > 179) saturation /= 2;
            if (lightness > 192) saturation /= 2;
            if (lightness > 217) saturation /= 2;
            if (lightness > 243) saturation /= 2;
            return (hue / 4 << 10) + (saturation / 32 << 7) + lightness / 2;
        }
    }

    // ---- output ----

    private static void writeJson(Path file, Object json) throws IOException {
        Gson gson = new GsonBuilder().disableHtmlEscaping().create();
        try (Writer writer = Files.newBufferedWriter(file)) {
            gson.toJson(json, writer);
        }
    }

    /** Little-endian binary output, so a reader on x86 can copy arrays straight out of the file. */
    private static final class LittleEndian {
        private byte[] buffer = new byte[256];
        private int size;

        int size() { return size; }

        private void ensure(int more) {
            if (size + more > buffer.length) buffer = java.util.Arrays.copyOf(buffer, Math.max(buffer.length * 2, size + more));
        }

        void u8(int value) {
            ensure(1);
            buffer[size++] = (byte) value;
        }

        void i16(int value) {
            ensure(2);
            buffer[size++] = (byte) value;
            buffer[size++] = (byte) (value >> 8);
        }

        void i32(int value) {
            i16(value);
            i16(value >> 16);
        }

        void bytes(String ascii) {
            for (char c : ascii.toCharArray()) u8(c);
        }

        void writeTo(OutputStream out) throws IOException {
            out.write(buffer, 0, size);
        }
    }
}
