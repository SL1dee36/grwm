package com.grwm.craft;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.zip.GZIPOutputStream;

/**
 * On-demand embedded HTTP server for /cc Web Craft Editor:
 * - Starts ONLY when an admin runs /cc.
 * - Issues a personal time-limited secret token per admin.
 * - Auto-shuts down after sessionTimeoutMinutes of inactivity (default 30 min).
 */
public final class CraftWebServer {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Map<String, AdminSession> TOKENS = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> ICON_CACHE = new ConcurrentHashMap<>();
    private static final byte[] ICON_MISSING = new byte[0];

    private static volatile byte[] cachedHtml;
    private static volatile List<Map<String, Object>> cachedVanillaItems;
    private static volatile List<String> cachedAttributes;

    private static HttpServer httpServer;
    private static MinecraftServer mcServer;
    private static volatile long lastActivityMs = 0L;
    private static int idleCheckTicks = 0;

    private record AdminSession(String playerName, long expiresAtMs) {
    }

    private CraftWebServer() {
    }

    public static void register() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            mcServer = server;
            if (httpServer == null) return;
            idleCheckTicks++;
            if (idleCheckTicks >= 600) { // check every 30s
                idleCheckTicks = 0;
                long now = System.currentTimeMillis();
                TOKENS.entrySet().removeIf(e -> e.getValue().expiresAtMs() < now);
                long timeoutMs = GrwmMod.getConfig().crafts.sessionTimeoutMinutes * 60_000L;
                if (TOKENS.isEmpty() || (now - lastActivityMs) > timeoutMs) {
                    stopServer("inactivity timeout");
                }
            }
        });

        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stopServer("server stopping"));
    }

    public static synchronized void openForAdmin(ServerPlayer admin) {
        mcServer = admin.level().getServer();
        GrwmConfig.CraftsConfig cfg = GrwmMod.getConfig().crafts;
        if (!cfg.enabled) {
            admin.sendSystemMessage(TextFormatter.format("&cСистема кастомных крафтов отключена в config/grwm/crafts.json."));
            return;
        }

        if (httpServer == null) {
            try {
                startServer(cfg.webPort);
            } catch (IOException e) {
                GrwmMod.LOGGER.error("Failed to start GRWM Craft Web Server on port {}", cfg.webPort, e);
                admin.sendSystemMessage(TextFormatter.format("&cНе удалось запустить веб-сервер на порту " + cfg.webPort + ": " + e.getMessage()));
                return;
            }
        }

        byte[] bytes = new byte[24];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        long now = System.currentTimeMillis();
        long expiresAt = now + (cfg.sessionTimeoutMinutes * 60_000L);

        TOKENS.put(token, new AdminSession(admin.getGameProfile().name(), expiresAt));
        lastActivityMs = now;

        String url = "http://" + cfg.webHost + ":" + cfg.webPort + "/?token=" + token;

        MutableComponent link = TextFormatter.format("&b&n" + url);
        link.withStyle(style -> style
                .withClickEvent(new ClickEvent.OpenUrl(URI.create(url)))
                .withHoverEvent(new HoverEvent.ShowText(TextFormatter.format("&aНажмите, чтобы открыть редактор крафтов в браузере")))
        );

        MutableComponent msg = TextFormatter.format("&8━━━━━━ &b&lGRWM Редактор крафтов &8━━━━━━\n&7Личная ссылка (активна " + cfg.sessionTimeoutMinutes + " мин):\n");
        msg.append(link);
        msg.append(TextFormatter.format("\n&8Сервер автоматически выключится при бездействии."));
        admin.sendSystemMessage(msg);
    }

    public static void reloadAllAndSync(MinecraftServer server) {
        CraftStorage.loadAll();
        if (server != null) {
            server.execute(() -> {
                var recipes = server.getRecipeManager();
                ClientboundUpdateRecipesPacket packet = new ClientboundUpdateRecipesPacket(
                        recipes.getSynchronizedItemProperties(),
                        recipes.getSynchronizedStonecutterRecipes()
                );
                server.getPlayerList().broadcastAll(packet);
            });
        }
    }

    private static void startServer(int port) throws IOException {
        HttpServer srv = HttpServer.create(new InetSocketAddress(port), 0);
        srv.createContext("/", CraftWebServer::handleRoot);
        srv.createContext("/favicon.ico", CraftWebServer::handleFavicon);
        srv.createContext("/icons/", CraftWebServer::handleLocalIcon);
        srv.createContext("/api/bootstrap", CraftWebServer::handleBootstrap);
        srv.createContext("/api/items", CraftWebServer::handleItems);
        srv.createContext("/api/workbenches", CraftWebServer::handleWorkbenches);
        srv.createContext("/api/recipes", CraftWebServer::handleRecipes);
        srv.createContext("/api/reload", CraftWebServer::handleReload);
        srv.setExecutor(Executors.newFixedThreadPool(8));
        srv.start();
        httpServer = srv;
        lastActivityMs = System.currentTimeMillis();
        GrwmMod.LOGGER.info("GRWM Craft Web Editor started on port {}", port);
    }

    public static synchronized void stopServer(String reason) {
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
            TOKENS.clear();
            GrwmMod.LOGGER.info("GRWM Craft Web Editor stopped ({})", reason);
        }
    }

    private static AdminSession authenticate(HttpExchange ex) {
        String token = ex.getRequestHeaders().getFirst("X-GRWM-Token");
        if (token == null || token.isBlank()) {
            token = queryParam(ex.getRequestURI().getRawQuery(), "token");
        }
        if (token == null) return null;
        AdminSession session = TOKENS.get(token);
        if (session == null) return null;
        long now = System.currentTimeMillis();
        if (session.expiresAtMs() < now) {
            TOKENS.remove(token);
            return null;
        }
        lastActivityMs = now;
        return session;
    }

    private static void handleRoot(HttpExchange ex) throws IOException {
        if (!"GET".equalsIgnoreCase(ex.getRequestMethod())) {
            sendText(ex, 405, "text/plain", "Method Not Allowed");
            return;
        }
        if (authenticate(ex) == null) {
            sendText(ex, 403, "text/html; charset=utf-8",
                    "<body style='background:#0f172a;color:#e2e8f0;font-family:sans-serif;padding:40px'><h2>403 — Доступ запрещён</h2><p>Запросите новую ссылку командой <code>/cc</code> в игре.</p></body>");
            return;
        }
        byte[] html = cachedHtml;
        if (html == null) {
            try (InputStream is = CraftWebServer.class.getResourceAsStream("/web/craft_editor.html")) {
                if (is == null) {
                    sendText(ex, 500, "text/plain", "craft_editor.html missing in jar");
                    return;
                }
                html = is.readAllBytes();
                cachedHtml = html;
            }
        }
        sendBytes(ex, 200, "text/html; charset=utf-8", html);
    }

    private static void handleFavicon(HttpExchange ex) throws IOException {
        byte[] icon = loadIconBytes("block/crafting_table_top.png");
        if (icon == ICON_MISSING || icon.length == 0) {
            ex.sendResponseHeaders(204, -1);
            ex.close();
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "image/png");
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=604800, immutable");
        ex.sendResponseHeaders(200, icon.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(icon);
        }
    }

    private static byte[] loadIconBytes(String path) throws IOException {
        byte[] cached = ICON_CACHE.get(path);
        if (cached != null) return cached;
        Path file = CraftStorage.WEB_ICONS_DIR.resolve(path).normalize();
        if (file.startsWith(CraftStorage.WEB_ICONS_DIR) && Files.isRegularFile(file)) {
            cached = Files.readAllBytes(file);
        } else {
            try (InputStream is = CraftWebServer.class.getResourceAsStream("/web/icons/" + path)) {
                cached = is != null ? is.readAllBytes() : ICON_MISSING;
            }
        }
        ICON_CACHE.put(path, cached);
        return cached;
    }

    private static boolean hasEmbeddedIcon(String relPath) {
        return CraftWebServer.class.getResource("/web/icons/" + relPath) != null;
    }

    private static String resolveIconUrl(String path, boolean isBlock) {
        List<String> candidates = new ArrayList<>();
        // Direct matches first
        if (!isBlock) {
            candidates.add("item/" + path + ".png");
        }
        candidates.add("block/" + path + ".png");
        candidates.add("item/" + path + ".png");
        candidates.add("block/" + path + "_top.png");
        candidates.add("block/" + path + "_front.png");
        candidates.add("block/" + path + "_side.png");

        // Strip common prefixes (waxed_, infested_, potted_)
        String base = path;
        if (base.startsWith("waxed_")) base = base.substring(6);
        if (base.startsWith("infested_")) base = base.substring(9);
        if (!base.equals(path)) {
            candidates.add("block/" + base + ".png");
            candidates.add("item/" + base + ".png");
        }

        // Map derived block shapes to their parent material texture
        String[][] suffixMaps = {
                {"_stairs", ""}, {"_stairs", "_planks"}, {"_stairs", "s"},
                {"_slab", ""}, {"_slab", "_planks"}, {"_slab", "s"},
                {"_wall", ""}, {"_wall", "s"},
                {"_fence_gate", "_planks"}, {"_fence_gate", ""},
                {"_fence", "_planks"}, {"_fence", ""},
                {"_button", "_planks"}, {"_button", ""},
                {"_pressure_plate", "_planks"}, {"_pressure_plate", ""},
                {"_wood", "_log"}, {"_hyphae", "_stem"},
                {"_carpet", "_wool"},
                {"_banner", "_wool"},
                {"_bed", "_wool"},
                {"_pane", ""},
                {"_hanging_sign", "_planks"}, {"_sign", "_planks"},
                {"_door", "_door_top"},
                {"_trapdoor", "_planks"}
        };
        for (String[] pair : suffixMaps) {
            if (base.endsWith(pair[0])) {
                String stem = base.substring(0, base.length() - pair[0].length()) + pair[1];
                candidates.add("block/" + stem + ".png");
                candidates.add("block/" + stem + "_top.png");
                candidates.add("item/" + stem + ".png");
            }
        }
        // Special cases: brick_* -> bricks, quartz_* -> quartz_block_side, stone_brick_* -> stone_bricks
        if (base.startsWith("brick_")) candidates.add("block/bricks.png");
        if (base.startsWith("stone_brick_")) candidates.add("block/stone_bricks.png");
        if (base.startsWith("deepslate_brick_")) candidates.add("block/deepslate_bricks.png");
        if (base.startsWith("deepslate_tile_")) candidates.add("block/deepslate_tiles.png");
        if (base.startsWith("nether_brick_")) candidates.add("block/nether_bricks.png");
        if (base.startsWith("red_nether_brick_")) candidates.add("block/red_nether_bricks.png");
        if (base.startsWith("mud_brick_")) candidates.add("block/mud_bricks.png");
        if (base.startsWith("end_stone_brick_")) candidates.add("block/end_stone_bricks.png");
        if (base.startsWith("prismarine_brick_")) candidates.add("block/prismarine_bricks.png");
        if (base.startsWith("polished_blackstone_brick_")) candidates.add("block/polished_blackstone_bricks.png");
        if (base.startsWith("tuff_brick_")) candidates.add("block/tuff_bricks.png");
        if (base.startsWith("resin_brick_")) candidates.add("block/resin_bricks.png");
        if (base.startsWith("quartz_")) candidates.add("block/quartz_block_side.png");
        if (base.startsWith("purpur_")) candidates.add("block/purpur_block.png");
        if (base.equals("bamboo")) candidates.add("item/bamboo.png");
        if (base.equals("barrier")) candidates.add("item/barrier.png");
        if (base.equals("bell")) candidates.add("item/bell.png");
        if (base.equals("big_dripleaf")) candidates.add("block/big_dripleaf_top.png");
        if (base.equals("azalea")) candidates.add("block/azalea_top.png");
        if (base.equals("flowering_azalea")) candidates.add("block/flowering_azalea_top.png");
        if (base.equals("beetroot_seeds")) candidates.add("item/beetroot_seeds.png");

        for (String rel : candidates) {
            if (hasEmbeddedIcon(rel)) {
                return "/icons/" + rel;
            }
        }
        return "";
    }

    private static void handleLocalIcon(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath().substring("/icons/".length());
        if (path.contains("..") || path.contains("\\")) {
            sendText(ex, 400, "text/plain", "Bad path");
            return;
        }
        byte[] cached = loadIconBytes(path);
        if (cached == ICON_MISSING || cached.length == 0) {
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
            sendText(ex, 404, "text/plain", "Not found");
            return;
        }
        ex.getResponseHeaders().set("Content-Type", "image/png");
        ex.getResponseHeaders().set("Cache-Control", "public, max-age=604800, immutable");
        ex.sendResponseHeaders(200, cached.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(cached);
        }
    }

    private static void handleBootstrap(HttpExchange ex) throws IOException {
        AdminSession session = authenticate(ex);
        if (session == null) {
            sendJson(ex, 403, Map.of("error", "Unauthorized"));
            return;
        }

        List<Map<String, Object>> vanillaItems = cachedVanillaItems;
        if (vanillaItems == null) {
            vanillaItems = new ArrayList<>();
            for (Item item : BuiltInRegistries.ITEM) {
                if (item == Items.AIR) continue;
                Identifier key = BuiltInRegistries.ITEM.getKey(item);
                boolean isBlock = item instanceof BlockItem;
                Map<String, Object> entry = new LinkedHashMap<>();
                entry.put("id", key.toString());
                entry.put("path", key.getPath());
                entry.put("block", isBlock);
                entry.put("icon", resolveIconUrl(key.getPath(), isBlock));
                vanillaItems.add(entry);
            }
            vanillaItems.sort(Comparator.comparing(m -> (String) m.get("id")));
            cachedVanillaItems = vanillaItems;
        }

        List<String> enchantments = new ArrayList<>();
        if (mcServer != null) {
            mcServer.registryAccess().lookup(Registries.ENCHANTMENT).ifPresent(reg ->
                    reg.listElementIds().forEach(rk -> enchantments.add(rk.identifier().toString()))
            );
        }
        enchantments.sort(String::compareTo);

        List<String> attributes = cachedAttributes;
        if (attributes == null) {
            attributes = new ArrayList<>();
            for (Identifier attrId : BuiltInRegistries.ATTRIBUTE.keySet()) {
                attributes.add(attrId.toString());
            }
            attributes.sort(String::compareTo);
            cachedAttributes = attributes;
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("adminName", session.playerName());
        data.put("iconCdnBase", GrwmMod.getConfig().crafts.iconCdnBase);
        data.put("vanillaItems", vanillaItems);
        data.put("enchantments", enchantments);
        data.put("attributes", attributes);
        data.put("customItems", CraftStorage.getItems());
        data.put("workbenches", CraftStorage.getWorkbenches());
        data.put("recipes", CraftStorage.getRecipes());

        sendJson(ex, 200, data);
    }

    private static void handleItems(HttpExchange ex) throws IOException {
        if (authenticate(ex) == null) {
            sendJson(ex, 403, Map.of("error", "Unauthorized"));
            return;
        }
        String method = ex.getRequestMethod().toUpperCase();
        if ("POST".equals(method)) {
            CraftModels.CustomItemDef def = GSON.fromJson(readBody(ex), CraftModels.CustomItemDef.class);
            if (def == null || def.id == null || def.id.isBlank()) {
                sendJson(ex, 400, Map.of("error", "ID is required"));
                return;
            }
            def.id = sanitizeId(def.id);
            CraftStorage.putItem(def);
            sendJson(ex, 200, Map.of("ok", true, "item", def));
        } else if ("DELETE".equals(method)) {
            String id = queryParam(ex.getRequestURI().getRawQuery(), "id");
            if (id != null && !id.isBlank()) {
                CraftStorage.deleteItem(id);
            }
            sendJson(ex, 200, Map.of("ok", true));
        } else {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed"));
        }
    }

    private static void handleWorkbenches(HttpExchange ex) throws IOException {
        if (authenticate(ex) == null) {
            sendJson(ex, 403, Map.of("error", "Unauthorized"));
            return;
        }
        String method = ex.getRequestMethod().toUpperCase();
        if ("POST".equals(method)) {
            CraftModels.WorkbenchDef def = GSON.fromJson(readBody(ex), CraftModels.WorkbenchDef.class);
            if (def == null || def.id == null || def.id.isBlank()) {
                sendJson(ex, 400, Map.of("error", "ID is required"));
                return;
            }
            def.id = sanitizeId(def.id);
            CraftStorage.putWorkbench(def);
            sendJson(ex, 200, Map.of("ok", true, "workbench", def));
        } else if ("DELETE".equals(method)) {
            String id = queryParam(ex.getRequestURI().getRawQuery(), "id");
            if (id != null && !id.isBlank()) {
                CraftStorage.deleteWorkbench(id);
            }
            sendJson(ex, 200, Map.of("ok", true));
        } else {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed"));
        }
    }

    private static void handleRecipes(HttpExchange ex) throws IOException {
        if (authenticate(ex) == null) {
            sendJson(ex, 403, Map.of("error", "Unauthorized"));
            return;
        }
        String method = ex.getRequestMethod().toUpperCase();
        if ("POST".equals(method)) {
            CraftModels.CustomRecipeDef def = GSON.fromJson(readBody(ex), CraftModels.CustomRecipeDef.class);
            if (def == null || def.id == null || def.id.isBlank()) {
                sendJson(ex, 400, Map.of("error", "ID is required"));
                return;
            }
            def.id = sanitizeId(def.id);
            CraftStorage.putRecipe(def);
            reloadAllAndSync(mcServer);
            sendJson(ex, 200, Map.of("ok", true, "recipe", def));
        } else if ("DELETE".equals(method)) {
            String id = queryParam(ex.getRequestURI().getRawQuery(), "id");
            if (id != null && !id.isBlank()) {
                CraftStorage.deleteRecipe(id);
                reloadAllAndSync(mcServer);
            }
            sendJson(ex, 200, Map.of("ok", true));
        } else {
            sendJson(ex, 405, Map.of("error", "Method Not Allowed"));
        }
    }

    private static void handleReload(HttpExchange ex) throws IOException {
        if (authenticate(ex) == null) {
            sendJson(ex, 403, Map.of("error", "Unauthorized"));
            return;
        }
        reloadAllAndSync(mcServer);
        sendJson(ex, 200, Map.of("ok", true, "recipesCount", CraftStorage.getRecipes().size()));
    }

    private static String sanitizeId(String raw) {
        return raw.trim().toLowerCase().replaceAll("[^a-z0-9_\\-]", "_");
    }

    private static String readBody(HttpExchange ex) throws IOException {
        try (InputStream is = ex.getRequestBody()) {
            return new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String queryParam(String rawQuery, String key) {
        if (rawQuery == null || rawQuery.isEmpty()) return null;
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && pair.substring(0, eq).equals(key)) {
                return URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
            }
        }
        return null;
    }

    private static void sendJson(HttpExchange ex, int status, Object obj) throws IOException {
        sendText(ex, status, "application/json; charset=utf-8", GSON.toJson(obj));
    }

    private static void sendText(HttpExchange ex, int status, String contentType, String body) throws IOException {
        sendBytes(ex, status, contentType, body.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange ex, int status, String contentType, byte[] raw) throws IOException {
        ex.getResponseHeaders().set("Content-Type", contentType);
        String ae = ex.getRequestHeaders().getFirst("Accept-Encoding");
        if (raw.length > 512 && ae != null && ae.contains("gzip")) {
            ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(gzOut)) {
                gzip.write(raw);
            }
            byte[] compressed = gzOut.toByteArray();
            ex.getResponseHeaders().set("Content-Encoding", "gzip");
            ex.sendResponseHeaders(status, compressed.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(compressed);
            }
            return;
        }
        ex.sendResponseHeaders(status, raw.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(raw);
        }
    }
}
