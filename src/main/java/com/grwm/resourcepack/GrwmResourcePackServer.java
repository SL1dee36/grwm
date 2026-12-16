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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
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

            // Pixel-art PNG textures
            putPng(zos, "assets/grwm/textures/item/cavern_portal_frame_side.png", drawCavernFrameSide());
            putPng(zos, "assets/grwm/textures/item/cavern_portal_frame_top.png", drawCavernFrameTop(false));
            putPng(zos, "assets/grwm/textures/item/cavern_portal_frame_filled_top.png", drawCavernFrameTop(true));
            putPng(zos, "assets/grwm/textures/item/cavern_tablet.png", drawCavernTablet());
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
                      "parent": "minecraft:block/cube_bottom_top",
                      "textures": {
                        "top": "grwm:item/cavern_portal_frame_top",
                        "bottom": "grwm:item/cavern_portal_frame_side",
                        "side": "grwm:item/cavern_portal_frame_side"
                      }
                    }
                    """);
            putText(zos, "assets/grwm/models/item/cavern_portal_frame_filled.json", """
                    {
                      "parent": "minecraft:block/cube_bottom_top",
                      "textures": {
                        "top": "grwm:item/cavern_portal_frame_filled_top",
                        "bottom": "grwm:item/cavern_portal_frame_side",
                        "side": "grwm:item/cavern_portal_frame_side"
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
                    "grimoire", "crimson_blade", "abyss_blade",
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
