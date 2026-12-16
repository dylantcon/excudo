package com.excudo.core.smartcontent;

import org.apache.batik.transcoder.TranscoderInput;
import org.apache.batik.transcoder.TranscoderOutput;
import org.apache.batik.transcoder.image.PNGTranscoder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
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
 *
 * <p>The colour applied is recorded on the root ({@code data-excudo-color}),
 * so an icon already recoloured can be recoloured again: that colour is what
 * gets replaced.
 */
public final class IconColorizer {

    private static final String APPLIED = "data-excudo-color";
    private static final Pattern CURRENT_COLOR = Pattern.compile("currentColor", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLACK_ATTR = Pattern.compile(
        "\\b(fill|stroke)\\s*=\\s*\"\\s*(#000|#000000|black)\\s*\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLACK_STYLE = Pattern.compile(
        "\\b(fill|stroke)\\s*:\\s*(#000|#000000|black)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SVG_ROOT = Pattern.compile("<svg\\b[^>]*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern ROOT_FILL = Pattern.compile("\\sfill\\s*=", Pattern.CASE_INSENSITIVE);
    private static final Pattern APPLIED_ATTR = Pattern.compile("\\s" + APPLIED + "\\s*=\\s*\"(#[0-9A-Fa-f]{6})\"");

    private IconColorizer() {}

    /** The SVG with its black / currentColor / unfilled parts, or its previous colour, in this one (RRGGBB, # optional). */
    public static String recolor(String svg, String hex) {
        String color = "#" + (hex.startsWith("#") ? hex.substring(1) : hex).toUpperCase(Locale.ROOT);
        String out = svg;
        String previous = appliedColor(svg);
        if (previous != null) {
            out = Pattern.compile(Pattern.quote(previous), Pattern.CASE_INSENSITIVE).matcher(out)
                .replaceAll(Matcher.quoteReplacement(color));
        }
        out = CURRENT_COLOR.matcher(out).replaceAll(Matcher.quoteReplacement(color));
        out = BLACK_ATTR.matcher(out).replaceAll("$1=\"" + Matcher.quoteReplacement(color) + "\"");
        out = BLACK_STYLE.matcher(out).replaceAll("$1:" + Matcher.quoteReplacement(color));

        Matcher root = SVG_ROOT.matcher(out);
        if (root.find()) {
            String tag = root.group();
            String extra = "";
            if (!ROOT_FILL.matcher(tag).find()) extra += " fill=\"" + color + "\"";
            if (!APPLIED_ATTR.matcher(tag).find()) extra += " " + APPLIED + "=\"" + color + "\"";
            if (!extra.isEmpty()) {
                int insertAt = tag.endsWith("/>") ? tag.length() - 2 : tag.length() - 1;
                tag = tag.substring(0, insertAt) + extra + tag.substring(insertAt);
                out = out.substring(0, root.start()) + tag + out.substring(root.end());
            }
        }
        return out;
    }

    /** The colour recolor() last applied ("#RRGGBB"), or null for an icon never recoloured. */
    public static String appliedColor(String svg) {
        Matcher root = SVG_ROOT.matcher(svg);
        if (!root.find()) return null;
        Matcher m = APPLIED_ATTR.matcher(root.group());
        return m.find() ? m.group(1).toUpperCase(Locale.ROOT) : null;
    }

    /**
     * A recoloured copy of a cached SVG, next to it and named after the colour
     * ({@code lock.E6EDF3.svg}), so each colour converts to its own PNG.
     */
    public static Path recoloredCopy(Path svg, String hex) throws IOException {
        String clean = (hex.startsWith("#") ? hex.substring(1) : hex).toUpperCase(Locale.ROOT);
        String name = svg.getFileName().toString().replaceAll("(?i)\\.svg$", "");
        Path copy = svg.resolveSibling(name + "." + clean + ".svg");
        // Rewritten every time: it's small, and a stale copy could lack the colour marker
        String original = Files.readString(svg, StandardCharsets.UTF_8);
        Files.writeString(copy, recolor(original, clean), StandardCharsets.UTF_8);
        return copy;
    }

    /** Rasterise an SVG to PNG bytes at this pixel size. */
    public static byte[] toPng(String svg, int widthPx, int heightPx) throws Exception {
        PNGTranscoder transcoder = new PNGTranscoder();
        transcoder.addTranscodingHint(PNGTranscoder.KEY_WIDTH, (float) widthPx);
        transcoder.addTranscodingHint(PNGTranscoder.KEY_HEIGHT, (float) heightPx);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        transcoder.transcode(new TranscoderInput(new StringReader(svg)), new TranscoderOutput(png));
        return png.toByteArray();
    }

    /** Pixel size for a picture of this many EMUs, at 96 dpi as icons are rasterised. */
    public static int pixels(long emu) {
        return (int) Math.max(32, Math.round(new com.excudo.core.model.units.Emu(emu).pixels()));
    }
}
