package com.excudo.core.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Complete text body model for OOXML p:txBody generation.
 * Immutable after construction. Use builder or factory methods.
 */
public final class TextBody {

    private static final Pattern MARKDOWN_BULLET_PATTERN = Pattern.compile("^(\\s*)- (.+)$");
    private static final Pattern NUMBERED_PATTERN = Pattern.compile("^(\\s*)(\\d+)\\. (.+)$");

    /**
     * Inline markdown: ***bold italic***, **bold**, *italic*. A run of
     * asterisks counts only at exactly that length, up against the text it
     * marks, so asterisks that are the text stay: a masked password
     * (********), 2 * 3 * 4, a path like src/**. Adjacent spans don't merge.
     */
    private static final Pattern INLINE_MD_PATTERN = Pattern.compile(span(3) + "|" + span(2) + "|" + span(1));

    private static String span(int asterisks) {
        String mark = "\\*{" + asterisks + "}";
        return "(?<!\\*)" + mark + "(?=[^\\s*])(.+?)(?<=[^\\s*])" + mark + "(?!\\*)";
    }

    /** Text and how its markdown marks it. */
    public record Span(String text, boolean bold, boolean italic) {}

    /** The text split at its inline markdown, without the marks; one plain span when it has none. */
    public static List<Span> inlineSpans(String text) {
        List<Span> spans = new ArrayList<>();
        Matcher m = INLINE_MD_PATTERN.matcher(text);
        int end = 0;
        while (m.find()) {
            if (m.start() > end) spans.add(new Span(text.substring(end, m.start()), false, false));
            if (m.group(1) != null) spans.add(new Span(m.group(1), true, true));
            else if (m.group(2) != null) spans.add(new Span(m.group(2), true, false));
            else spans.add(new Span(m.group(3), false, true));
            end = m.end();
        }
        if (end < text.length() || spans.isEmpty()) spans.add(new Span(text.substring(end), false, false));
        return spans;
    }

    private static final int BULLET_MARGIN_EMU = 342900;
    private static final int BULLET_INDENT_EMU = -342900;

    private final List<TextParagraph> paragraphs;
    private final BodyProperties bodyProperties;
    private final boolean placeholder;

    private TextBody(Builder builder) {
        this.paragraphs = Collections.unmodifiableList(new ArrayList<>(builder.paragraphs));
        this.bodyProperties = builder.bodyProperties;
        this.placeholder = builder.placeholder;
    }

    public List<TextParagraph> getParagraphs() { return paragraphs; }
    /** Wrap, alignment, insets; null to leave a shape's own as they are when its text is replaced. */
    public BodyProperties getBodyProperties() { return bodyProperties; }
    public boolean isPlaceholder() { return placeholder; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TextBody that)) return false;
        return placeholder == that.placeholder
            && java.util.Objects.equals(paragraphs, that.paragraphs)
            && java.util.Objects.equals(bodyProperties, that.bodyProperties);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(paragraphs, bodyProperties, placeholder);
    }

    /**
     * Concatenate two TextBodies paragraph-by-paragraph. Used by
     * prepend/append content-edit modes to compose user-supplied
     * paragraphs onto a shape's existing paragraphs without touching
     * bullet markers, numbering, or run-level formatting.
     *
     * BodyProperties and placeholder flag are inherited from {@code base}
     * (the shape's existing text body) so the shape's own styling wins
     * over anything the caller's ad-hoc text might have implied.
     * Concatenates {@code base}'s paragraphs followed by {@code extra}'s
     * -- swap argument order for prepend vs append semantics.
     *
     * Null-safe: if either side is null, returns the other (or an empty
     * TextBody if both are null).
     */
    public static TextBody concat(TextBody base, TextBody extra) {
        if (base == null && extra == null) return builder().build();
        if (base == null) return extra;
        if (extra == null) return base;

        Builder b = builder()
            .bodyProperties(base.getBodyProperties())
            .placeholder(base.isPlaceholder());
        for (TextParagraph p : base.getParagraphs()) b.addParagraph(p);
        for (TextParagraph p : extra.getParagraphs()) b.addParagraph(p);
        return b.build();
    }

    /** The text alone: each paragraph's runs joined, paragraphs separated by a newline. */
    public String plainText() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < paragraphs.size(); i++) {
            if (i > 0) sb.append('\n');
            for (TextRun run : paragraphs.get(i).getRuns()) {
                if (run.getText() != null) sb.append(run.getText());
            }
        }
        return sb.toString();
    }

    /**
     * Factory method that splits text by newlines, detects markdown bullets,
     * numbered lists, and inline formatting (**bold**, *italic*, ***both***).
     */
    public static TextBody fromPlainText(String text, boolean isPlaceholder) {
        return fromPlainText(text, isPlaceholder, false);
    }

    /**
     * As {@link #fromPlainText(String, boolean)}; with {@code plainLinesUnbulleted}
     * every line without a list marker gets no bullet even when the text has
     * no list items. For a subtitle, whose layout may not switch off the
     * bullet it inherits from the master's body style (decks saved before
     * the bundled themes did).
     */
    public static TextBody fromPlainText(String text, boolean isPlaceholder, boolean plainLinesUnbulleted) {
        return parse(text, isPlaceholder, plainLinesUnbulleted, isPlaceholder);
    }

    /**
     * As {@link #fromPlainText(String, boolean)}, for speaker notes: font and size come from the
     * notes page, as a placeholder's do from its layout, but it has no bullets to give a list.
     */
    public static TextBody forNotes(String text) {
        return parse(text, true, false, false);
    }

    private static TextBody parse(String text, boolean isPlaceholder, boolean plainLinesUnbulleted, boolean inheritsBullets) {
        Builder builder = builder().placeholder(isPlaceholder);

        if (!isPlaceholder) {
            builder.bodyProperties(BodyProperties.builder()
                    .verticalAlignment("ctr")
                    .build());
        }

        if (text == null || text.trim().isEmpty()) {
            builder.addParagraph(createEmptyParagraph());
            return builder.build();
        }

        String[] lines = text.split("\\n");
        boolean hasBullets = false;
        for (String line : lines) {
            if (MARKDOWN_BULLET_PATTERN.matcher(line).matches() || NUMBERED_PATTERN.matcher(line).matches()) {
                hasBullets = true;
                break;
            }
        }

        for (String line : lines) {
            if (line.trim().isEmpty()) {
                builder.addParagraph(createEmptyParagraph());
                continue;
            }

            Matcher bulletMatcher = MARKDOWN_BULLET_PATTERN.matcher(line);
            if (bulletMatcher.matches()) {
                String leadingSpaces = bulletMatcher.group(1);
                int indentLevel = leadingSpaces.length() / 2;
                String content = bulletMatcher.group(2).trim();
                builder.addParagraph(createBulletParagraph(content, indentLevel, isPlaceholder, inheritsBullets));
                continue;
            }

            Matcher numberedMatcher = NUMBERED_PATTERN.matcher(line);
            if (numberedMatcher.matches()) {
                String leadingSpaces = numberedMatcher.group(1);
                int indentLevel = leadingSpaces.length() / 2;
                String content = numberedMatcher.group(3).trim();
                builder.addParagraph(createNumberedParagraph(content, indentLevel, isPlaceholder));
                continue;
            }

            if (isPlaceholder && (hasBullets || plainLinesUnbulleted)) {
                // A plain line among list items is a heading or a note, not a
                // bullet: switch off the bullet the placeholder would give it.
                // Without list items every line keeps the placeholder's bullets.
                builder.addParagraph(createUnbulletedParagraph(line.trim()));
            } else {
                builder.addParagraph(createPlainParagraph(line.trim(), isPlaceholder, !hasBullets));
            }
        }

        return builder.build();
    }

    private static TextParagraph createEmptyParagraph() {
        return TextParagraph.builder().build();
    }

    private static TextParagraph createPlainParagraph(String text, boolean isPlaceholder, boolean centerAlign) {
        TextParagraph.Builder paraBuilder = TextParagraph.builder();
        addInlineFormattedRuns(paraBuilder, text, isPlaceholder);
        if (!isPlaceholder && centerAlign) {
            paraBuilder.alignment("ctr");
        }
        return paraBuilder.build();
    }

    private static TextParagraph createUnbulletedParagraph(String text) {
        TextParagraph.Builder paraBuilder = TextParagraph.builder()
                .bulletType(BulletType.NONE)
                .marginLeft(0)
                .indent(0);
        addInlineFormattedRuns(paraBuilder, text, true);
        return paraBuilder.build();
    }

    private static TextParagraph createBulletParagraph(String text, int indentLevel, boolean isPlaceholder,
            boolean inheritsBullets) {
        TextParagraph.Builder paraBuilder = TextParagraph.builder()
                .level(indentLevel)
                .marginLeft((indentLevel + 1) * BULLET_MARGIN_EMU)
                .indent(BULLET_INDENT_EMU);

        addInlineFormattedRuns(paraBuilder, text, isPlaceholder);

        if (!inheritsBullets) {
            paraBuilder.characterBullet("\u2022", "Arial",
                    "020B0604020202020204", "34", "0");
        } else {
            paraBuilder.bulletType(BulletType.INHERITED);
        }

        return paraBuilder.build();
    }

    private static TextParagraph createNumberedParagraph(String text, int indentLevel, boolean isPlaceholder) {
        TextParagraph.Builder paraBuilder = TextParagraph.builder()
                .level(indentLevel)
                .marginLeft((indentLevel + 1) * BULLET_MARGIN_EMU)
                .indent(BULLET_INDENT_EMU)
                .autonumber("arabicPeriod");

        addInlineFormattedRuns(paraBuilder, text, isPlaceholder);

        return paraBuilder.build();
    }

    /** Add the text's runs, one per {@link #inlineSpans span}. */
    private static void addInlineFormattedRuns(TextParagraph.Builder paraBuilder,
                                                String text, boolean isPlaceholder) {
        for (Span s : inlineSpans(text)) paraBuilder.addRun(buildRun(s.text(), isPlaceholder, s.bold(), s.italic()));
    }

    private static TextRun buildRun(String text, boolean isPlaceholder, boolean bold, boolean italic) {
        TextRun.Builder runBuilder = TextRun.builder(text);
        if (!isPlaceholder) {
            // tx1 is the theme's text colour (the master's clrMap maps it to
            // dk1 or lt1). lt1 is the light colour itself: white text on a
            // light theme, invisible on its background
            runBuilder.fontSize(com.excudo.core.model.units.FontSize.points(18)).schemeColor("tx1");
        }
        if (bold) runBuilder.bold(true);
        if (italic) runBuilder.italic(true);
        return runBuilder.build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<TextParagraph> paragraphs = new ArrayList<>();
        private BodyProperties bodyProperties = BodyProperties.DEFAULT;
        private boolean placeholder = false;

        public Builder addParagraph(TextParagraph para) { this.paragraphs.add(para); return this; }
        public Builder bodyProperties(BodyProperties props) { this.bodyProperties = props; return this; }
        public Builder placeholder(boolean isPlaceholder) { this.placeholder = isPlaceholder; return this; }

        public TextBody build() {
            return new TextBody(this);
        }
    }
}
