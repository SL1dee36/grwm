package com.grwm.resourcepack;

import com.grwm.GrwmMod;
import com.grwm.config.GrwmConfig;
import com.grwm.util.TextFormatter;
import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Generates an embedded Minecraft 26.4 resource pack (with custom pixel-art textures & models
 * for the Cavern Portal Frame, Cavern Tablet, Cavern Portal, and Sky Islands Portal)
 * and serves it to vanilla clients automatically upon join via a lightweight HTTP server.
 */
public final class GrwmResourcePackServer {
    private static final UUID PACK_UUID = UUID.nameUUIDFromBytes("grwm-embedded-resource-pack-v1".getBytes(StandardCharsets.UTF_8));

    private static volatile byte[] packZipBytes;
    private static volatile String packSha1;
    private static HttpServer httpServer;

    private GrwmResourcePackServer() {
    }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> startIfEnabled());
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> stopServer());

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            GrwmConfig config = GrwmMod.getConfig();
            if (!GrwmConfig.ModulesConfig.isOn(config.modules.resourcePack)) return;
            GrwmConfig.ResourcePackConfig cfg = config.resourcePack;
            if (!cfg.enabled || packZipBytes == null || packSha1 == null || httpServer == null) return;

            String url = "http://" + cfg.host + ":" + cfg.port + "/grwm-rp.zip?h=" + packSha1.substring(0, 8);
            handler.send(new ClientboundResourcePackPushPacket(
                    PACK_UUID,
                    url,
                    packSha1,
                    cfg.required,
                    Optional.of(TextFormatter.format(cfg.prompt))
            ));
        });
    }

    public static synchronized void startIfEnabled() {
        stopServer();
        GrwmConfig config = GrwmMod.getConfig();
        if (!GrwmConfig.ModulesConfig.isOn(config.modules.resourcePack)) return;
        GrwmConfig.ResourcePackConfig cfg = config.resourcePack;
        if (!cfg.enabled) return;

        try {
            packZipBytes = buildResourcePackZip();
            packSha1 = sha1Hex(packZipBytes);

            Path cachePath = FabricLoader.getInstance().getConfigDir().resolve("grwm").resolve("grwm-resourcepack.zip");
            Files.createDirectories(cachePath.getParent());
            Files.write(cachePath, packZipBytes);

            httpServer = HttpServer.create(new InetSocketAddress(cfg.port), 0);
            httpServer.createContext("/grwm-rp.zip", exchange -> {
                byte[] data = packZipBytes;
                if (data == null) {
                    exchange.sendResponseHeaders(404, -1);
                    exchange.close();
                    return;
                }
                exchange.getResponseHeaders().set("Content-Type", "application/zip");
                exchange.getResponseHeaders().set("Cache-Control", "no-cache");
                exchange.sendResponseHeaders(200, data.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(data);
                }
            });
            httpServer.setExecutor(Executors.newSingleThreadExecutor(r -> {
                Thread t = new Thread(r, "GRWM-RP-HTTP");
                t.setDaemon(true);
                return t;
            }));
            httpServer.start();
            GrwmMod.LOGGER.info("GRWM embedded resource pack ready at http://{}:{}/grwm-rp.zip ({} bytes, sha1={})",
                    cfg.host, cfg.port, packZipBytes.length, packSha1.substring(0, 10));
        } catch (Exception e) {
            GrwmMod.LOGGER.error("Failed to start embedded resource pack HTTP server on port {}", cfg.port, e);
        }
    }

    public static synchronized void stopServer() {
        if (httpServer != null) {
            httpServer.stop(0);
            httpServer = null;
        }
    }

    private static byte[] buildResourcePackZip() throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos)) {
            int major = SharedConstants.RESOURCE_PACK_FORMAT_MAJOR;
            int minor = SharedConstants.RESOURCE_PACK_FORMAT_MINOR;
            String mcmeta = """
                    {
                      "pack": {
                        "description": "GRWM Custom Dimensions & Portals Pack",
                        "pack_format": %d,
                        "min_format": [%d, 0],
                        "max_format": [%d, %d]
                      }
                    }
                    """.formatted(major, Math.max(1, major - 5), major + 5, minor);
            putText(zos, "pack.mcmeta", mcmeta);

            // Embedded user-provided custom textures (Grimoire & Custom Swords)
            putResource(zos, "/grwm_rp/grimoire.png", "assets/grwm/textures/item/grimoire.png");
            putResource(zos, "/grwm_rp/crimson_blade.png", "assets/grwm/textures/item/crimson_blade.png");
            putResource(zos, "/grwm_rp/abyss_blade.png", "assets/grwm/textures/item/abyss_blade.png");

            // Cavern Portal Frame & Tablet: exact color-inverted vanilla End Portal Frame & Eye of Ender
            putPng(zos, "assets/grwm/textures/item/cavern_portal_frame_side.png", invertVanillaTexture("/web/icons/block/end_portal_frame_side.png"));
            putPng(zos, "assets/grwm/textures/item/cavern_portal_frame_top.png", invertVanillaTexture("/web/icons/block/end_portal_frame_top.png"));
            putPng(zos, "assets/grwm/textures/item/cavern_portal_frame_eye.png", invertVanillaTexture("/web/icons/block/end_portal_frame_eye.png"));
            putPng(zos, "assets/grwm/textures/item/cavern_tablet.png", invertVanillaTexture("/web/icons/item/ender_eye.png"));

            // High-quality Custom Workbench side/front textures + dynamic on-the-fly WxH matrix tops (1x1..5x5)
            putPng(zos, "assets/grwm/textures/item/custom_workbench_top.png", drawDynamicWorkbenchTop(3, 3));
            putPng(zos, "assets/grwm/textures/item/custom_workbench_side.png", styleCustomWorkbench("/web/icons/block/crafting_table_side.png", false));
            putPng(zos, "assets/grwm/textures/item/custom_workbench_front.png", styleCustomWorkbench("/web/icons/block/crafting_table_front.png", false));
            for (int w = 1; w <= 5; w++) {
                for (int h = 1; h <= 5; h++) {
                    String dim = w + "x" + h;
                    putPng(zos, "assets/grwm/textures/item/custom_workbench_" + dim + "_top.png", drawDynamicWorkbenchTop(w, h));
                    putText(zos, "assets/grwm/models/item/custom_workbench_" + dim + ".json", """
                            {
                              "parent": "minecraft:block/cube",
                              "textures": {
                                "up": "grwm:item/custom_workbench_%s_top",
                                "down": "grwm:item/custom_workbench_side",
                                "north": "grwm:item/custom_workbench_front",
                                "south": "grwm:item/custom_workbench_side",
                                "east": "grwm:item/custom_workbench_side",
                                "west": "grwm:item/custom_workbench_front"
                              }
                            }
                            """.formatted(dim));
                    putText(zos, "assets/grwm/items/custom_workbench_" + dim + ".json", """
                            {
                              "model": {
                                "type": "minecraft:model",
                                "model": "grwm:item/custom_workbench_%s"
                              }
                            }
                            """.formatted(dim));
                }
            }

            putPng(zos, "assets/grwm/textures/item/cavern_portal.png", drawAnimatedPortal(false));
            putText(zos, "assets/grwm/textures/item/cavern_portal.png.mcmeta", """
                    {
                      "animation": {
                        "frametime": 2,
                        "interpolate": true
                      }
                    }
                    """);
            putPng(zos, "assets/grwm/textures/item/sky_portal.png", drawAnimatedPortal(true));
            putText(zos, "assets/grwm/textures/item/sky_portal.png.mcmeta", """
                    {
                      "animation": {
                        "frametime": 2,
                        "interpolate": true
                      }
                    }
                    """);

            // Item models
            putText(zos, "assets/grwm/models/item/grimoire.json", """
                    {
                      "parent": "minecraft:item/generated",
                      "textures": {
                        "layer0": "grwm:item/grimoire"
                      }
                    }
                    """);
            putText(zos, "assets/grwm/models/item/crimson_blade.json", """
                    {
                      "parent": "minecraft:item/handheld",
                      "textures": {
                        "layer0": "grwm:item/crimson_blade"
                      }
                    }
                    """);
            putText(zos, "assets/grwm/models/item/abyss_blade.json", """
                    {
                      "parent": "minecraft:item/handheld",
                      "textures": {
                        "layer0": "grwm:item/abyss_blade"
                      }
                    }
                    """);
            putText(zos, "assets/grwm/models/item/cavern_portal_frame.json", """
                    {
                      "textures": {
                        "top": "grwm:item/cavern_portal_frame_top",
                        "bottom": "grwm:item/cavern_portal_frame_side",
                        "side": "grwm:item/cavern_portal_frame_side"
                      },
                      "elements": [
                        {
                          "from": [0, 0, 0],
                          "to": [16, 13, 16],
                          "faces": {
                            "down":  { "uv": [0, 0, 16, 16], "texture": "#bottom" },
                            "up":    { "uv": [0, 0, 16, 16], "texture": "#top" },
                            "north": { "uv": [0, 3, 16, 16], "texture": "#side" },
                            "south": { "uv": [0, 3, 16, 16], "texture": "#side" },
                            "west":  { "uv": [0, 3, 16, 16], "texture": "#side" },
                            "east":  { "uv": [0, 3, 16, 16], "texture": "#side" }
                          }
                        }
                      ]
                    }
                    """);
            putText(zos, "assets/grwm/models/item/cavern_portal_frame_filled.json", """
                    {
                      "textures": {
                        "top": "grwm:item/cavern_portal_frame_top",
                        "bottom": "grwm:item/cavern_portal_frame_side",
                        "side": "grwm:item/cavern_portal_frame_side",
                        "eye": "grwm:item/cavern_portal_frame_eye"
                      },
                      "elements": [
                        {
                          "from": [0, 0, 0],
                          "to": [16, 13, 16],
                          "faces": {
                            "down":  { "uv": [0, 0, 16, 16], "texture": "#bottom" },
                            "up":    { "uv": [0, 0, 16, 16], "texture": "#top" },
                            "north": { "uv": [0, 3, 16, 16], "texture": "#side" },
                            "south": { "uv": [0, 3, 16, 16], "texture": "#side" },
                            "west":  { "uv": [0, 3, 16, 16], "texture": "#side" },
                            "east":  { "uv": [0, 3, 16, 16], "texture": "#side" }
                          }
                        },
                        {
                          "from": [4, 13, 4],
                          "to": [12, 16, 12],
                          "faces": {
                            "up":    { "uv": [4, 4, 12, 12], "texture": "#eye" },
                            "north": { "uv": [4, 4, 12, 8],  "texture": "#eye" },
                            "south": { "uv": [4, 4, 12, 8],  "texture": "#eye" },
                            "west":  { "uv": [4, 4, 12, 8],  "texture": "#eye" },
                            "east":  { "uv": [4, 4, 12, 8],  "texture": "#eye" }
                          }
                        }
                      ]
                    }
                    """);
            putText(zos, "assets/grwm/models/item/custom_workbench.json", """
                    {
                      "parent": "minecraft:block/cube",
                      "textures": {
                        "up": "grwm:item/custom_workbench_top",
                        "down": "grwm:item/custom_workbench_side",
                        "north": "grwm:item/custom_workbench_front",
                        "south": "grwm:item/custom_workbench_side",
                        "east": "grwm:item/custom_workbench_side",
                        "west": "grwm:item/custom_workbench_front"
                      }
                    }
                    """);
            putText(zos, "assets/grwm/models/item/cavern_tablet.json", """
                    {
                      "parent": "minecraft:item/generated",
                      "textures": {
                        "layer0": "grwm:item/cavern_tablet"
                      }
                    }
                    """);
            putText(zos, "assets/grwm/models/item/cavern_portal.json", """
                    {
                      "textures": {
                        "portal": "grwm:item/cavern_portal"
                      },
                      "elements": [
                        {
                          "from": [0, 7, 0],
                          "to": [16, 9, 16],
                          "faces": {
                            "up": { "texture": "#portal" },
                            "down": { "texture": "#portal" }
                          }
                        }
                      ]
                    }
                    """);
            putText(zos, "assets/grwm/models/item/sky_portal.json", """
                    {
                      "textures": {
                        "portal": "grwm:item/sky_portal"
                      },
                      "elements": [
                        {
                          "from": [0, 0, 7],
                          "to": [16, 16, 9],
                          "faces": {
                            "north": { "texture": "#portal" },
                            "south": { "texture": "#portal" }
                          }
                        }
                      ]
                    }
                    """);

            // 1.21.4+ / 26.4 items definitions
            for (String name : new String[]{
                    "grimoire", "crimson_blade", "abyss_blade", "custom_workbench",
                    "cavern_portal_frame", "cavern_portal_frame_filled",
                    "cavern_tablet", "cavern_portal", "sky_portal"
            }) {
                putText(zos, "assets/grwm/items/" + name + ".json", """
                        {
                          "model": {
                            "type": "minecraft:model",
                            "model": "grwm:item/%s"
                          }
                        }
                        """.formatted(name));
            }

            // GRWM custom tooltip sprites & badge fonts
            putResource(zos, "/grwm_rp/grwm_tooltip_background.png", "assets/grwm/textures/gui/sprites/tooltip/grwm_background.png");
            putText(zos, "assets/grwm/textures/gui/sprites/tooltip/grwm_background.png.mcmeta", """
                    {
                      "gui": {
                        "scaling": {
                          "type": "nine_slice",
                          "width": 100,
                          "height": 100,
                          "border": 9
                        }
                      }
                    }
                    """);
            putResource(zos, "/grwm_rp/grwm_tooltip_frame.png", "assets/grwm/textures/gui/sprites/tooltip/grwm_frame.png");
            putText(zos, "assets/grwm/textures/gui/sprites/tooltip/grwm_frame.png.mcmeta", """
                    {
                      "gui": {
                        "scaling": {
                          "type": "nine_slice",
                          "width": 100,
                          "height": 100,
                          "border": 10,
                          "stretch_inner": true
                        }
                      }
                    }
                    """);
            putText(zos, "assets/grwm/font/tooltip.json", """
                    {
                      "providers": [
                        { "type": "reference", "id": "minecraft:include/space" },
                        { "type": "reference", "id": "minecraft:include/default" }
                      ]
                    }
                    """);
            putText(zos, "assets/grwm/font/icon.json", """
                    {
                      "providers": [
                        { "type": "bitmap", "file": "grwm:item/crimson_blade.png", "ascent": 8, "height": 9, "chars": ["0"] },
                        { "type": "bitmap", "file": "grwm:item/cavern_tablet.png", "ascent": 8, "height": 9, "chars": ["1"] },
                        { "type": "bitmap", "file": "grwm:item/abyss_blade.png", "ascent": 8, "height": 9, "chars": ["2"] },
                        { "type": "bitmap", "file": "grwm:item/custom_workbench_top.png", "ascent": 8, "height": 9, "chars": ["3"] },
                        { "type": "bitmap", "file": "grwm:item/grimoire.png", "ascent": 8, "height": 9, "chars": ["4"] },
                        { "type": "space", "advances": { " ": 2 } }
                      ]
                    }
                    """);

            // Custom biome translations for Biome HUD
            putText(zos, "assets/grwm/lang/ru_ru.json", """
                    {
                      "biome.grwm.sky_paradise": "Райские острова",
                      "biome.grwm.sky_golden_grove": "Золотая роща"
                    }
                    """);
            putText(zos, "assets/grwm/lang/en_us.json", """
                    {
                      "biome.grwm.sky_paradise": "Paradise Islands",
                      "biome.grwm.sky_golden_grove": "Golden Grove"
                    }
                    """);
        }
        return baos.toByteArray();
    }

    private static void mergeEmbeddedZip(ZipOutputStream zos, String resourcePath) throws IOException {
        try (var is = GrwmResourcePackServer.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                GrwmMod.LOGGER.warn("Missing embedded RP zip: {}", resourcePath);
                return;
            }
            Set<String> seen = new HashSet<>();
            try (ZipInputStream zis = new ZipInputStream(is)) {
                ZipEntry entry;
                while ((entry = zis.getNextEntry()) != null) {
                    String name = entry.getName();
                    if (entry.isDirectory()
                            || name.equals("pack.mcmeta")
                            || name.equals("pack.png")
                            || name.startsWith("assets/grwm/")
                            || !seen.add(name)) {
                        zis.closeEntry();
                        continue;
                    }
                    zos.putNextEntry(new ZipEntry(name));
                    zis.transferTo(zos);
                    zos.closeEntry();
                    zis.closeEntry();
                }
            }
        }
    }

    private static BufferedImage drawCavernFrameSide() {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                boolean border = x == 0 || x == 15 || y == 0 || y == 15;
                boolean topBand = y <= 3;
                int shade = ((x * 7 + y * 13) % 15) - 7;
                if (border) {
                    img.setRGB(x, y, rgb(22, 34, 42));
                } else if (topBand) {
                    img.setRGB(x, y, rgb(26 + shade, 118 + shade, 128 + shade));
                } else if ((y == 7 || y == 8) && (x >= 5 && x <= 10)) {
                    img.setRGB(x, y, rgb(212, 175, 55)); // golden rune inlay
                } else if ((x == 7 || x == 8) && (y >= 5 && y <= 11)) {
                    img.setRGB(x, y, rgb(56, 189, 248)); // aqua rune core
                } else {
                    img.setRGB(x, y, rgb(42 + shade, 46 + shade, 54 + shade));
                }
            }
        }
        return img;
    }

    private static BufferedImage drawCavernFrameTop(boolean filled) {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                boolean outer = x <= 1 || x >= 14 || y <= 1 || y >= 14;
                boolean socket = x >= 5 && x <= 10 && y >= 5 && y <= 10;
                int shade = ((x * 11 + y * 5) % 13) - 6;
                if (outer) {
                    img.setRGB(x, y, rgb(20 + shade, 105 + shade, 115 + shade));
                } else if (socket) {
                    if (filled) {
                        boolean center = x >= 7 && x <= 8 && y >= 7 && y <= 8;
                        img.setRGB(x, y, center ? rgb(125, 249, 255) : rgb(245, 197, 66));
                    } else {
                        img.setRGB(x, y, rgb(12, 16, 22));
                    }
                } else {
                    img.setRGB(x, y, rgb(48 + shade, 54 + shade, 64 + shade));
                }
            }
        }
        return img;
    }

    private static BufferedImage drawCavernTablet() {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        for (int y = 2; y <= 13; y++) {
            for (int x = 3; x <= 12; x++) {
                boolean edge = x == 3 || x == 12 || y == 2 || y == 13;
                boolean corner = (x == 3 || x == 12) && (y == 2 || y == 13);
                if (corner) continue;
                if (edge) {
                    img.setRGB(x, y, rgb(212, 175, 55));
                } else if (x >= 6 && x <= 9 && y >= 6 && y <= 9) {
                    boolean core = x >= 7 && x <= 8 && y >= 7 && y <= 8;
                    img.setRGB(x, y, core ? rgb(165, 243, 252) : rgb(16, 185, 129));
                } else if (y == 4 || y == 11) {
                    img.setRGB(x, y, rgb(56, 189, 248));
                } else {
                    img.setRGB(x, y, rgb(30, 41, 59));
                }
            }
        }
        return img;
    }

    /**
     * Generates a 32-frame seamless 16x512 animated nether-portal-style vortex texture.
     * skyMode = true -> bright sky-blue portal (Sky Islands)
     * skyMode = false -> deep teal/aqua portal (Caverns)
     */
    private static BufferedImage drawAnimatedPortal(boolean skyMode) {
        int frames = 32;
        BufferedImage img = new BufferedImage(16, 16 * frames, BufferedImage.TYPE_INT_ARGB);
        for (int f = 0; f < frames; f++) {
            double phase = (f / (double) frames) * Math.PI * 2.0;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    double nx = (x - 7.5) / 8.0;
                    double ny = (y - 7.5) / 8.0;
                    double dist = Math.sqrt(nx * nx + ny * ny);
                    double angle = Math.atan2(ny, nx);

                    // Seamless swirling vortex + shimmer similar to vanilla nether_portal.png
                    double swirl = Math.sin(angle * 2.0 + dist * 5.0 - phase) * 0.5 + 0.5;
                    double ripple = Math.sin(nx * Math.PI * 2.0 + phase) * Math.cos(ny * Math.PI * 2.0 - phase) * 0.5 + 0.5;
                    double intensity = swirl * 0.65 + ripple * 0.35;

                    int r, g, b, a;
                    if (skyMode) {
                        // Light-blue Aether/Nether-style glowing vortex
                        r = clamp((int) (65 + intensity * 145));
                        g = clamp((int) (175 + intensity * 75));
                        b = clamp((int) (235 + intensity * 20));
                        a = clamp((int) (165 + intensity * 65));
                    } else {
                        // Deep cavern cyan-teal vortex
                        r = clamp((int) (12 + intensity * 45));
                        g = clamp((int) (95 + intensity * 115));
                        b = clamp((int) (135 + intensity * 105));
                        a = clamp((int) (195 + intensity * 50));
                    }
                    img.setRGB(x, f * 16 + y, new Color(r, g, b, a).getRGB());
                }
            }
        }
        return img;
    }

    private static int rgb(int r, int g, int b) {
        return new Color(clamp(r), clamp(g), clamp(b), 255).getRGB();
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static void putText(ZipOutputStream zos, String path, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(path));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    /**
     * Loads a vanilla Mojang texture from embedded resources and performs an exact RGB color inversion
     * while preserving alpha transparency (used for Cavern Portal Frame and Cavern Tablet).
     */
    private static BufferedImage invertVanillaTexture(String resourcePath) {
        try (var is = GrwmResourcePackServer.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                GrwmMod.LOGGER.warn("Missing vanilla source texture: {}", resourcePath);
                return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            }
            BufferedImage src = ImageIO.read(is);
            BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < src.getHeight(); y++) {
                for (int x = 0; x < src.getWidth(); x++) {
                    int argb = src.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    if (a == 0) continue;
                    int r = 255 - ((argb >>> 16) & 0xFF);
                    int g = 255 - ((argb >>> 8) & 0xFF);
                    int b = 255 - (argb & 0xFF);
                    out.setRGB(x, y, (a << 24) | (r << 16) | (g << 8) | b);
                }
            }
            return out;
        } catch (Exception e) {
            GrwmMod.LOGGER.warn("Failed to invert texture {}", resourcePath, e);
            return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        }
    }

    /**
     * Creates a refined dark-wood & gilded brass Custom Workbench texture based on Mojang's
     * crafting table textures, adding a crisp 5x5 golden grid on top and gold corner brackets on sides.
     */
    private static BufferedImage styleCustomWorkbench(String resourcePath, boolean isTop) {
        try (var is = GrwmResourcePackServer.class.getResourceAsStream(resourcePath)) {
            if (is == null) return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
            BufferedImage src = ImageIO.read(is);
            int w = src.getWidth();
            int h = src.getHeight();
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);

            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = src.getRGB(x, y);
                    int a = (argb >>> 24) & 0xFF;
                    if (a == 0) continue;
                    int r = (argb >>> 16) & 0xFF;
                    int g = (argb >>> 8) & 0xFF;
                    int b = argb & 0xFF;

                    // Preserve metallic grey tool pixels on the sides, darken warm oak wood into rich dark walnut
                    boolean isMetalTool = !isTop && Math.abs(r - g) < 14 && Math.abs(g - b) < 14 && r > 70;
                    if (isMetalTool) {
                        // Subtle bright steel/aqua tint on tools
                        int nr = clamp((int) (r * 0.92));
                        int ng = clamp((int) (g * 1.02));
                        int nb = clamp((int) (b * 1.08));
                        out.setRGB(x, y, (a << 24) | (nr << 16) | (ng << 8) | nb);
                    } else {
                        int nr = clamp((int) (r * 0.42));
                        int ng = clamp((int) (g * 0.36));
                        int nb = clamp((int) (b * 0.38));
                        out.setRGB(x, y, (a << 24) | (nr << 16) | (ng << 8) | nb);
                    }
                }
            }

            // Gold/brass trim & 5x5 grid accents
            int goldBright = rgb(235, 194, 82);
            int goldMid = rgb(196, 152, 54);
            int goldDark = rgb(138, 102, 34);
            int aquaGem = rgb(86, 212, 232);

            if (isTop) {
                for (int i = 0; i < 16; i++) {
                    out.setRGB(i, 0, goldDark);
                    out.setRGB(i, 15, goldDark);
                    out.setRGB(0, i, goldDark);
                    out.setRGB(15, i, goldDark);
                }
                for (int i = 1; i <= 14; i++) {
                    out.setRGB(i, 1, goldMid);
                    out.setRGB(i, 14, goldMid);
                    out.setRGB(1, i, goldMid);
                    out.setRGB(14, i, goldMid);
                }
                // Crisp 5x5 crafting grid lines inside [2..13]
                int[] lines = {4, 7, 10};
                for (int l : lines) {
                    for (int i = 2; i <= 13; i++) {
                        out.setRGB(l, i, goldDark);
                        out.setRGB(i, l, goldDark);
                    }
                }
                // Corner brass rivets
                out.setRGB(1, 1, goldBright);
                out.setRGB(14, 1, goldBright);
                out.setRGB(1, 14, goldBright);
                out.setRGB(14, 14, goldBright);
            } else {
                // Top gilded rim + bottom corner brackets + subtle aqua center stud
                for (int x = 0; x < 16; x++) {
                    out.setRGB(x, 0, goldBright);
                    out.setRGB(x, 1, goldDark);
                    out.setRGB(x, 15, goldDark);
                }
                out.setRGB(0, 14, goldMid);
                out.setRGB(1, 14, goldMid);
                out.setRGB(14, 14, goldMid);
                out.setRGB(15, 14, goldMid);
                out.setRGB(7, 1, aquaGem);
                out.setRGB(8, 1, aquaGem);
            }
            return out;
        } catch (Exception e) {
            GrwmMod.LOGGER.warn("Failed to style workbench texture {}", resourcePath, e);
            return new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        }
    }

    /**
     * Procedurally generates a crisp 32x32 top texture for a custom workbench with an exact
     * cols x rows crafting matrix (1..5 x 1..5), dark carved oak/walnut wood grain, and brass/gold trim.
     */
    private static BufferedImage drawDynamicWorkbenchTop(int cols, int rows) {
        int size = 32;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        int woodDark = rgb(62, 41, 26);
        int woodMid = rgb(86, 58, 37);
        int woodLight = rgb(104, 71, 46);
        int cellDark = rgb(52, 34, 21);
        int cellBg = rgb(74, 49, 31);
        int goldDark = rgb(150, 108, 36);
        int goldMid = rgb(206, 158, 58);
        int goldBright = rgb(242, 206, 102);

        // Fill base carved wood with subtle horizontal grain
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                int hash = ((x * 37 + y * 17) ^ (x * 13)) & 7;
                int col = (hash == 0) ? woodDark : (hash >= 6 ? woodLight : woodMid);
                img.setRGB(x, y, col);
            }
        }

        // Outer gilded frame (2px rim + corner brass rivets)
        for (int i = 0; i < size; i++) {
            img.setRGB(i, 0, goldDark);
            img.setRGB(i, size - 1, goldDark);
            img.setRGB(0, i, goldDark);
            img.setRGB(size - 1, i, goldDark);
        }
        for (int i = 1; i < size - 1; i++) {
            img.setRGB(i, 1, goldMid);
            img.setRGB(i, size - 2, goldMid);
            img.setRGB(1, i, goldMid);
            img.setRGB(size - 2, i, goldMid);
        }
        // Corner rivets
        int[][] corners = {{1, 1}, {2, 2}, {size - 2, 1}, {size - 3, 2}, {1, size - 2}, {2, size - 3}, {size - 2, size - 2}, {size - 3, size - 3}};
        for (int[] c : corners) {
            img.setRGB(c[0], c[1], goldBright);
        }

        // Dynamic matrix area: [4..27] (24x24 inner board)
        int pad = 4;
        int inner = size - pad * 2; // 24
        for (int y = pad; y < size - pad; y++) {
            for (int x = pad; x < size - pad; x++) {
                img.setRGB(x, y, cellBg);
            }
        }

        // Draw exact cols x rows cells with recessed top/left bevel and golden dividers
        for (int c = 0; c < cols; c++) {
            int x0 = pad + (c * inner) / cols;
            int x1 = pad + ((c + 1) * inner) / cols;
            for (int r = 0; r < rows; r++) {
                int y0 = pad + (r * inner) / rows;
                int y1 = pad + ((r + 1) * inner) / rows;
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        boolean isGridEdge = (x == x0 || y == y0);
                        boolean isInnerShadow = (x == x0 + 1 || y == y0 + 1);
                        if (isGridEdge) {
                            img.setRGB(x, y, goldDark);
                        } else if (isInnerShadow) {
                            img.setRGB(x, y, cellDark);
                        }
                    }
                }
            }
        }
        // Close right & bottom border of matrix
        for (int i = pad; i <= size - pad; i++) {
            if (i < size) {
                img.setRGB(size - pad, Math.min(size - 1, i), goldDark);
                img.setRGB(Math.min(size - 1, i), size - pad, goldDark);
            }
        }
        return img;
    }

    private static void putResource(ZipOutputStream zos, String resourcePath, String zipPath) throws IOException {
        try (var is = GrwmResourcePackServer.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                GrwmMod.LOGGER.warn("Missing embedded RP resource: {}", resourcePath);
                return;
            }
            zos.putNextEntry(new ZipEntry(zipPath));
            is.transferTo(zos);
            zos.closeEntry();
        }
    }

    private static void putPng(ZipOutputStream zos, String path, BufferedImage img) throws IOException {
        zos.putNextEntry(new ZipEntry(path));
        ImageIO.write(img, "PNG", zos);
        zos.closeEntry();
    }

    private static String sha1Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-1");
        byte[] digest = md.digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}
