package com.grwm.craft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import com.grwm.GrwmMod;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads and saves:
 * - config/grwm/custom_items.json
 * - config/grwm/workbenches.json
 * - config/grwm/recipes.json
 * - config/grwm/placed_workbenches.json
 */
public final class CraftStorage {
    private static final Gson GSON = new GsonBuilder()
            .setPrettyPrinting()
            .disableHtmlEscaping()
            .create();

    private static final Path CONFIG_DIR = FabricLoader.getInstance().getConfigDir().resolve("grwm");
    private static final Path ITEMS_PATH = CONFIG_DIR.resolve("custom_items.json");
    private static final Path WORKBENCHES_PATH = CONFIG_DIR.resolve("workbenches.json");
    private static final Path RECIPES_PATH = CONFIG_DIR.resolve("recipes.json");
    private static final Path PLACED_PATH = CONFIG_DIR.resolve("placed_workbenches.json");
    public static final Path WEB_ICONS_DIR = CONFIG_DIR.resolve("web-icons");

    private static final Map<String, CraftModels.CustomItemDef> CUSTOM_ITEMS = new LinkedHashMap<>();
    private static final Map<String, CraftModels.WorkbenchDef> WORKBENCHES = new LinkedHashMap<>();
    private static final Map<String, CraftModels.CustomRecipeDef> RECIPES = new LinkedHashMap<>();
    private static final Map<String, String> PLACED_WORKBENCHES = new ConcurrentHashMap<>();

    private CraftStorage() {
    }

    public static synchronized void loadAll() {
        try {
            Files.createDirectories(CONFIG_DIR);
            Files.createDirectories(WEB_ICONS_DIR);
        } catch (IOException e) {
            GrwmMod.LOGGER.error("Failed to create craft config directories", e);
        }

        loadItems();
        loadWorkbenches();
        loadRecipes();
        loadPlacedWorkbenches();
    }

    private static void loadItems() {
        CUSTOM_ITEMS.clear();
        if (Files.exists(ITEMS_PATH)) {
            try (Reader r = Files.newBufferedReader(ITEMS_PATH, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<List<CraftModels.CustomItemDef>>() {}.getType();
                List<CraftModels.CustomItemDef> list = GSON.fromJson(r, type);
                if (list != null) {
                    for (CraftModels.CustomItemDef def : list) {
                        if (def != null && def.id != null && !def.id.isBlank()) {
                            CUSTOM_ITEMS.put(def.id, def);
                        }
                    }
                    return;
                }
            } catch (Exception e) {
                GrwmMod.LOGGER.error("Failed to read {}", ITEMS_PATH, e);
            }
        }
        saveItems();
    }

    private static void loadWorkbenches() {
        WORKBENCHES.clear();
        if (Files.exists(WORKBENCHES_PATH)) {
            try (Reader r = Files.newBufferedReader(WORKBENCHES_PATH, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<List<CraftModels.WorkbenchDef>>() {}.getType();
                List<CraftModels.WorkbenchDef> list = GSON.fromJson(r, type);
                if (list != null) {
                    for (CraftModels.WorkbenchDef def : list) {
                        if (def != null && def.id != null && !def.id.isBlank()) {
                            def.width = Math.max(2, Math.min(5, def.width));
                            def.height = Math.max(2, Math.min(5, def.height));
                            WORKBENCHES.put(def.id, def);
                        }
                    }
                    return;
                }
            } catch (Exception e) {
                GrwmMod.LOGGER.error("Failed to read {}", WORKBENCHES_PATH, e);
            }
        }
        // Provide a ready-to-use default 5x5 workbench example
        CraftModels.WorkbenchDef defaultBench = new CraftModels.WorkbenchDef();
        defaultBench.id = "mega_bench_5x5";
        defaultBench.name = "<gradient:#38BDF8:#818CF8>&lМега-верстак 5x5</gradient>";
        defaultBench.lore = List.of("&7Поставьте в мир и нажмите ПКМ,", "&7чтобы открыть сетку крафта &b5x5&7.");
        defaultBench.block = "minecraft:crafting_table";
        defaultBench.width = 5;
        defaultBench.height = 5;
        defaultBench.glint = true;
        WORKBENCHES.put(defaultBench.id, defaultBench);
        saveWorkbenches();
    }

    private static void loadRecipes() {
        RECIPES.clear();
        if (Files.exists(RECIPES_PATH)) {
            try (Reader r = Files.newBufferedReader(RECIPES_PATH, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<List<CraftModels.CustomRecipeDef>>() {}.getType();
                List<CraftModels.CustomRecipeDef> list = GSON.fromJson(r, type);
                if (list != null) {
                    for (CraftModels.CustomRecipeDef def : list) {
                        if (def != null && def.id != null && !def.id.isBlank()) {
                            RECIPES.put(def.id, def);
                        }
                    }
                    return;
                }
            } catch (Exception e) {
                GrwmMod.LOGGER.error("Failed to read {}", RECIPES_PATH, e);
            }
        }
        saveRecipes();
    }

    private static void loadPlacedWorkbenches() {
        PLACED_WORKBENCHES.clear();
        if (Files.exists(PLACED_PATH)) {
            try (Reader r = Files.newBufferedReader(PLACED_PATH, StandardCharsets.UTF_8)) {
                Type type = new TypeToken<Map<String, String>>() {}.getType();
                Map<String, String> map = GSON.fromJson(r, type);
                if (map != null) {
                    PLACED_WORKBENCHES.putAll(map);
                }
            } catch (Exception e) {
                GrwmMod.LOGGER.error("Failed to read {}", PLACED_PATH, e);
            }
        }
    }

    public static synchronized void saveItems() {
        writeJson(ITEMS_PATH, new ArrayList<>(CUSTOM_ITEMS.values()));
    }

    public static synchronized void saveWorkbenches() {
        writeJson(WORKBENCHES_PATH, new ArrayList<>(WORKBENCHES.values()));
    }

    public static synchronized void saveRecipes() {
        writeJson(RECIPES_PATH, new ArrayList<>(RECIPES.values()));
    }

    public static synchronized void savePlacedWorkbenches() {
        writeJson(PLACED_PATH, new LinkedHashMap<>(PLACED_WORKBENCHES));
    }

    private static void writeJson(Path path, Object data) {
        try {
            Files.createDirectories(path.getParent());
            try (Writer w = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
                GSON.toJson(data, w);
            }
        } catch (IOException e) {
            GrwmMod.LOGGER.error("Failed to write {}", path, e);
        }
    }

    public static synchronized Collection<CraftModels.CustomItemDef> getItems() {
        return new ArrayList<>(CUSTOM_ITEMS.values());
    }

    public static synchronized CraftModels.CustomItemDef getItem(String id) {
        return CUSTOM_ITEMS.get(id);
    }

    public static synchronized void putItem(CraftModels.CustomItemDef def) {
        CUSTOM_ITEMS.put(def.id, def);
        saveItems();
    }

    public static synchronized void deleteItem(String id) {
        CUSTOM_ITEMS.remove(id);
        saveItems();
    }

    public static synchronized Collection<CraftModels.WorkbenchDef> getWorkbenches() {
        return new ArrayList<>(WORKBENCHES.values());
    }

    public static synchronized CraftModels.WorkbenchDef getWorkbench(String id) {
        return WORKBENCHES.get(id);
    }

    public static synchronized void putWorkbench(CraftModels.WorkbenchDef def) {
        def.width = Math.max(2, Math.min(5, def.width));
        def.height = Math.max(2, Math.min(5, def.height));
        WORKBENCHES.put(def.id, def);
        saveWorkbenches();
    }

    public static synchronized void deleteWorkbench(String id) {
        WORKBENCHES.remove(id);
        saveWorkbenches();
    }

    public static synchronized Collection<CraftModels.CustomRecipeDef> getRecipes() {
        return new ArrayList<>(RECIPES.values());
    }

    public static synchronized CraftModels.CustomRecipeDef getRecipe(String id) {
        return RECIPES.get(id);
    }

    public static synchronized void putRecipe(CraftModels.CustomRecipeDef def) {
        RECIPES.put(def.id, def);
        saveRecipes();
    }

    public static synchronized void deleteRecipe(String id) {
        RECIPES.remove(id);
        saveRecipes();
    }

    public static String posKey(String dimId, int x, int y, int z) {
        return dimId + "|" + x + "|" + y + "|" + z;
    }

    public static String getPlacedWorkbench(String key) {
        return PLACED_WORKBENCHES.get(key);
    }

    public static void setPlacedWorkbench(String key, String workbenchId) {
        PLACED_WORKBENCHES.put(key, workbenchId);
        savePlacedWorkbenches();
    }

    public static String removePlacedWorkbench(String key) {
        String removed = PLACED_WORKBENCHES.remove(key);
        if (removed != null) {
            savePlacedWorkbenches();
        }
        return removed;
    }
}
