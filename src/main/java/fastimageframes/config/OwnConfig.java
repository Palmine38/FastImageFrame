package fastimageframes.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import fastimageframes.FastImageFrames;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public abstract class OwnConfig {

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface Entry {
        double min() default Double.NEGATIVE_INFINITY;

        double max() default Double.POSITIVE_INFINITY;
    }

    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.FIELD)
    public @interface Comment {
        boolean centered() default false;
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Map<String, Class<?>> CONFIGS = new HashMap<>();

    public static void init(String modid, Class<?> config) {
        CONFIGS.put(modid, config);
        Path path = path(modid);
        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                JsonElement root = JsonParser.parseReader(reader);
                if (root.isJsonObject()) {
                    read(config, root.getAsJsonObject());
                }
            } catch (IOException | RuntimeException e) {
                FastImageFrames.LOGGER.warn("Unable to read {}, using the defaults", path, e);
            }
        }
        write(modid);
    }

    public static void write(String modid) {
        Class<?> config = CONFIGS.get(modid);
        if (config == null) {
            return;
        }
        JsonObject root = new JsonObject();
        for (Field field : entries(config)) {
            try {
                root.add(field.getName(), GSON.toJsonTree(field.get(null), field.getType()));
            } catch (IllegalAccessException e) {
                throw new IllegalStateException(e);
            }
        }
        Path path = path(modid);
        try {
            Files.createDirectories(path.getParent());
            try (Writer writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
            }
        } catch (IOException e) {
            FastImageFrames.LOGGER.warn("Unable to write {}", path, e);
        }
    }

    public void writeChanges(String modid) {
        write(modid);
    }

    private static void read(Class<?> config, JsonObject root) {
        for (Field field : entries(config)) {
            JsonElement element = root.get(field.getName());
            if (element == null || element.isJsonNull()) {
                continue;
            }
            try {
                Object value = GSON.fromJson(element, field.getType());
                if (value == null) {
                    continue;
                }
                Entry entry = field.getAnnotation(Entry.class);
                if (value instanceof Integer i) {
                    value = (int) Math.max(entry.min(), Math.min(entry.max(), i));
                } else if (value instanceof Double d) {
                    value = Math.max(entry.min(), Math.min(entry.max(), d));
                }
                field.set(null, value);
            } catch (RuntimeException | IllegalAccessException e) {
                FastImageFrames.LOGGER.warn("Ignoring the bad value of {} in the config", field.getName());
            }
        }
    }

    private static Field[] entries(Class<?> config) {
        return Arrays.stream(config.getFields())
                .filter(field -> Modifier.isStatic(field.getModifiers()) && field.isAnnotationPresent(Entry.class))
                .toArray(Field[]::new);
    }

    private static Path path(String modid) {
        return FabricLoader.getInstance().getConfigDir().resolve(modid + ".json");
    }

}
