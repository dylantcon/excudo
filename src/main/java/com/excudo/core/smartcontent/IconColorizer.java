package com.excudo.core.smartcontent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Recolours a single-colour SVG icon. Icons are drawn in black or in
 * {@code currentColor} (black unless set), which disappears on a dark theme.
 *
 * <p>Only black, {@code currentColor} and unfilled shapes take the new colour:
 * other colours (a brand logo's) are left alone. Unfilled shapes inherit the
 * root's fill, so it's set there unless the root says {@code fill="none"}
 * (outline icons, drawn with stroke).
 */
public final class IconColorizer {

    private static final Pattern CURRENT_COLOR = Pattern.compile("currentColor", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLACK_ATTR = Pattern.compile(
        "\\b(fill|stroke)\\s*=\\s*\"\\s*(#000|#000000|black)\\s*\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLACK_STYLE = Pattern.compile(
        "\\b(fill|stroke)\\s*:\\s*(#000|#000000|black)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SVG_ROOT = Pattern.compile("<svg\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROOT_FILL = Pattern.compile("\\sfill\\s*=", Pattern.CASE_INSENSITIVE);

    private IconColorizer() {}

    /** The SVG with its black / currentColor / unfilled parts in this colour (RRGGBB, # optional). */
    public static String recolor(String svg, String hex) {
        String color = "#" + (hex.startsWith("#") ? hex.substring(1) : hex).toUpperCase(Locale.ROOT);
        String out = CURRENT_COLOR.matcher(svg).replaceAll(Matcher.quoteReplacement(color));
        out = BLACK_ATTR.matcher(out).replaceAll("$1=\"" + Matcher.quoteReplacement(color) + "\"");
        out = BLACK_STYLE.matcher(out).replaceAll("$1:" + Matcher.quoteReplacement(color));
        Matcher root = SVG_ROOT.matcher(out);
        if (root.find() && !ROOT_FILL.matcher(root.group()).find()) {
            String tag = root.group();
            int insertAt = tag.endsWith("/>") ? tag.length() - 2 : tag.length() - 1;
            String recoloured = tag.substring(0, insertAt) + " fill=\"" + color + "\"" + tag.substring(insertAt);
            out = out.substring(0, root.start()) + recoloured + out.substring(root.end());
        }
        return out;
    }

    /**
     * A recoloured copy of a cached SVG, next to it and named after the colour
     * ({@code lock.E6EDF3.svg}), so each colour converts to its own PNG.
     */
    public static Path recoloredCopy(Path svg, String hex) throws IOException {
        String clean = (hex.startsWith("#") ? hex.substring(1) : hex).toUpperCase(Locale.ROOT);
        String name = svg.getFileName().toString().replaceAll("(?i)\\.svg$", "");
        Path copy = svg.resolveSibling(name + "." + clean + ".svg");
        if (!Files.exists(copy) || Files.getLastModifiedTime(copy).compareTo(Files.getLastModifiedTime(svg)) < 0) {
            String original = Files.readString(svg, StandardCharsets.UTF_8);
            Files.writeString(copy, recolor(original, clean), StandardCharsets.UTF_8);
        }
        return copy;
    }
}
