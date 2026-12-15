package com.grwm.util;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Formats strings supporting:
 * - Legacy &-codes (&0-&9, &a-&f, &k, &l, &m, &n, &o, &r)
 * - Hex colors (&#RRGGBB)
 * - Gradients (<gradient:#RRGGBB:#RRGGBB[:#RRGGBB...]>text</gradient>)
 * - Inline Component tokens (e.g. %head%)
 */
public final class TextFormatter {
    private static final Pattern GRADIENT_PATTERN = Pattern.compile(
            "<gradient:((?:#[0-9a-fA-F]{6})(?::#[0-9a-fA-F]{6})+)>([\\s\\S]*?)</gradient>",
            Pattern.CASE_INSENSITIVE
    );

    private TextFormatter() {
    }

    public static MutableComponent format(String input) {
        return format(input, Map.of());
    }

    /**
     * Formats text with italic explicitly disabled by default (for item names & lore in GUIs
     * so vanilla Minecraft doesn't force italic styling). Explicit &o still works.
     */
    public static MutableComponent formatNoItalic(String input) {
        MutableComponent comp = format(input, Map.of());
        return Component.empty().withStyle(Style.EMPTY.withItalic(false)).append(comp);
    }

    public static MutableComponent format(String input, Map<String, Component> componentTokens) {
        if (input == null || input.isEmpty()) {
            return Component.empty();
        }
        String expanded = expandGradients(input);
        return parseStyledText(expanded, componentTokens);
    }

    public static MutableComponent joinLines(List<String> lines) {
        MutableComponent result = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                result.append(Component.literal("\n"));
            }
            result.append(format(lines.get(i)));
        }
        return result;
    }

    private static String expandGradients(String input) {
        Matcher matcher = GRADIENT_PATTERN.matcher(input);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            String[] hexStops = matcher.group(1).split(":");
            String content = matcher.group(2);
            int[] colors = new int[hexStops.length];
            for (int i = 0; i < hexStops.length; i++) {
                colors[i] = Integer.parseInt(hexStops[i].substring(1), 16);
            }
            String replacement = applyGradient(content, colors);
            matcher.appendReplacement(sb, Matcher.quoteReplacement(replacement));
        }
        matcher.appendTail(sb);
        return sb.toString();
    }

    private static String applyGradient(String text, int[] colors) {
        // Count visible characters (skipping &x formatting codes)
        List<Integer> visibleIndices = new ArrayList<>();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length()) {
                char next = Character.toLowerCase(text.charAt(i + 1));
                if ("klmnor0123456789abcdef".indexOf(next) >= 0) {
                    i++;
                    continue;
                }
            }
            visibleIndices.add(i);
        }

        if (visibleIndices.isEmpty()) {
            return text;
        }

        StringBuilder out = new StringBuilder();
        int visibleCount = visibleIndices.size();
        int visiblePos = 0;
        StringBuilder activeDecorations = new StringBuilder();

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length()) {
                char next = Character.toLowerCase(text.charAt(i + 1));
                if ("klmno".indexOf(next) >= 0) {
                    activeDecorations.append('&').append(next);
                    i++;
                    continue;
                } else if (next == 'r') {
                    activeDecorations.setLength(0);
                    i++;
                    continue;
                } else if ("0123456789abcdef".indexOf(next) >= 0) {
                    i++;
                    continue;
                }
            }

            float ratio = visibleCount <= 1 ? 0.0f : (float) visiblePos / (visibleCount - 1);
            int rgb = interpolateColor(colors, ratio);
            out.append(String.format("&#%06X", rgb));
            if (!activeDecorations.isEmpty()) {
                out.append(activeDecorations);
            }
            out.append(c);
            visiblePos++;
        }

        return out.toString();
    }

    private static int interpolateColor(int[] colors, float ratio) {
        if (colors.length == 1) {
            return colors[0];
        }
        float scaled = ratio * (colors.length - 1);
        int idx = Math.min((int) Math.floor(scaled), colors.length - 2);
        float localT = scaled - idx;

        int c1 = colors[idx];
        int c2 = colors[idx + 1];

        int r1 = (c1 >> 16) & 0xFF, g1 = (c1 >> 8) & 0xFF, b1 = c1 & 0xFF;
        int r2 = (c2 >> 16) & 0xFF, g2 = (c2 >> 8) & 0xFF, b2 = c2 & 0xFF;

        int r = Math.round(r1 + (r2 - r1) * localT);
        int g = Math.round(g1 + (g2 - g1) * localT);
        int b = Math.round(b1 + (b2 - b1) * localT);

        return (r << 16) | (g << 8) | b;
    }

    private static MutableComponent parseStyledText(String text, Map<String, Component> tokens) {
        MutableComponent root = Component.empty();
        Style currentStyle = Style.EMPTY;
        StringBuilder buffer = new StringBuilder();

        int i = 0;
        while (i < text.length()) {
            // Check inline component tokens first (e.g. %head%)
            String matchedToken = null;
            if (!tokens.isEmpty() && text.charAt(i) == '%') {
                for (String key : tokens.keySet()) {
                    if (text.startsWith(key, i)) {
                        matchedToken = key;
                        break;
                    }
                }
            }
            if (matchedToken != null) {
                flushBuffer(root, buffer, currentStyle);
                root.append(tokens.get(matchedToken).copy());
                i += matchedToken.length();
                continue;
            }

            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length()) {
                char next = text.charAt(i + 1);
                // Hex color &#RRGGBB
                if (next == '#' && i + 7 < text.length()) {
                    String hex = text.substring(i + 2, i + 8);
                    if (isHex(hex)) {
                        flushBuffer(root, buffer, currentStyle);
                        int rgb = Integer.parseInt(hex, 16);
                        currentStyle = Style.EMPTY.withColor(TextColor.fromRgb(rgb));
                        i += 8;
                        continue;
                    }
                }
                ChatFormatting fmt = ChatFormatting.getByCode(Character.toLowerCase(next));
                if (fmt != null) {
                    flushBuffer(root, buffer, currentStyle);
                    if (fmt == ChatFormatting.RESET) {
                        currentStyle = Style.EMPTY;
                    } else if (fmt.ordinal() <= ChatFormatting.WHITE.ordinal()) {
                        currentStyle = Style.EMPTY.withColor(fmt);
                    } else {
                        currentStyle = currentStyle.applyFormat(fmt);
                    }
                    i += 2;
                    continue;
                }
            }

            buffer.append(c);
            i++;
        }

        flushBuffer(root, buffer, currentStyle);
        return root;
    }

    private static void flushBuffer(MutableComponent root, StringBuilder buffer, Style style) {
        if (!buffer.isEmpty()) {
            root.append(Component.literal(buffer.toString()).withStyle(style));
            buffer.setLength(0);
        }
    }

    private static boolean isHex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean valid = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!valid) return false;
        }
        return true;
    }
}
