package com.excudo.core.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A paragraph containing one or more text runs with shared paragraph-level properties.
 * Nullable fields indicate "inherit from theme/layout".
 */
public final class TextParagraph {

    private final List<TextRun> runs;
    private final String alignment;
    private final int level;
    private final BulletType bulletType;
    private final boolean bulletSuppressed;
    private final String bulletChar;
    private final String bulletFont;
    private final String bulletFontPanose;
    private final String bulletFontPitchFamily;
    private final String bulletFontCharset;
    private final TextColor bulletColor;
    private final Integer bulletSizePercent;
    private final String bulletImageRelId;
    private final String autonumType;
    private final Integer marginLeft;
    private final Integer marginRight;
    private final Integer indent;
    private final Integer lineSpacing;
    private final Integer spaceBefore;
    private final Integer spaceAfter;
    private final Integer defaultTabSize;
    private final Boolean rightToLeft;
    private final Boolean hangingPunctuation;
    private final Boolean eastAsianLineBreak;
    private final Boolean latinLineBreak;
    private final List<TabStop> tabStops;

    /**
     * OOXML a:tab — an explicit tab stop under a:tabLst.
     *
     * @param positionEmu absolute tab-stop position in EMUs
     * @param alignment   one of "l" (left, default), "ctr" (center),
     *                    "r" (right), "dec" (decimal). Null is
     *                    permitted and round-trips as the OOXML default.
     */
    public static record TabStop(int positionEmu, String alignment) {}

    private TextParagraph(Builder builder) {
        this.runs = Collections.unmodifiableList(new ArrayList<>(builder.runs));
        this.alignment = builder.alignment;
        this.level = builder.level;
        this.bulletType = builder.bulletType;
        this.bulletSuppressed = builder.bulletSuppressed;
        this.bulletChar = builder.bulletChar;
        this.bulletFont = builder.bulletFont;
        this.bulletFontPanose = builder.bulletFontPanose;
        this.bulletFontPitchFamily = builder.bulletFontPitchFamily;
        this.bulletFontCharset = builder.bulletFontCharset;
        this.bulletColor = builder.bulletColor;
        this.bulletSizePercent = builder.bulletSizePercent;
        this.bulletImageRelId = builder.bulletImageRelId;
        this.autonumType = builder.autonumType;
        this.marginLeft = builder.marginLeft;
        this.marginRight = builder.marginRight;
        this.indent = builder.indent;
        this.lineSpacing = builder.lineSpacing;
        this.spaceBefore = builder.spaceBefore;
        this.spaceAfter = builder.spaceAfter;
        this.defaultTabSize = builder.defaultTabSize;
        this.rightToLeft = builder.rightToLeft;
        this.hangingPunctuation = builder.hangingPunctuation;
        this.eastAsianLineBreak = builder.eastAsianLineBreak;
        this.latinLineBreak = builder.latinLineBreak;
        this.tabStops = builder.tabStops.isEmpty()
            ? null
            : Collections.unmodifiableList(new ArrayList<>(builder.tabStops));
    }

    public List<TextRun> getRuns() { return runs; }
    public String getAlignment() { return alignment; }
    public int getLevel() { return level; }
    public BulletType getBulletType() { return bulletType; }
    /**
     * True when "no bullet" was asked for (a:buNone), as opposed to NONE by
     * default. Only an explicit none is written, since it switches off a
     * bullet the paragraph would otherwise inherit from its placeholder.
     */
    public boolean isBulletSuppressed() { return bulletSuppressed && bulletType == BulletType.NONE; }
    public String getBulletChar() { return bulletChar; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TextParagraph that)) return false;
        return level == that.level
            && java.util.Objects.equals(runs, that.runs)
            && java.util.Objects.equals(alignment, that.alignment)
            && bulletType == that.bulletType
            && java.util.Objects.equals(bulletChar, that.bulletChar);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(runs, alignment, level, bulletType, bulletChar);
    }

    public String getBulletFont() { return bulletFont; }
    public String getBulletFontPanose() { return bulletFontPanose; }
    public String getBulletFontPitchFamily() { return bulletFontPitchFamily; }
    public String getBulletFontCharset() { return bulletFontCharset; }
    /** OOXML a:buClr: explicit bullet color. Null = bullet follows the first run's text color. */
    public TextColor getBulletColor() { return bulletColor; }
    /**
     * OOXML a:buSzPct/@val: bullet size as a percentage of the first
     * run's font size, in thousandths of a percent (150000 = 150%).
     * Null = 100%.
     */
    public Integer getBulletSizePercent() { return bulletSizePercent; }
    /**
     * OOXML a:buBlip/a:blip/@r:embed: relationship id of the picture
     * bullet's image part. Non-null iff {@link #getBulletType()} is
     * {@link BulletType#PICTURE}.
     */
    public String getBulletImageRelId() { return bulletImageRelId; }
    public String getAutonumType() { return autonumType; }
    public Integer getMarginLeft() { return marginLeft; }
    public Integer getMarginRight() { return marginRight; }
    public Integer getIndent() { return indent; }
    public Integer getLineSpacing() { return lineSpacing; }
    public Integer getSpaceBefore() { return spaceBefore; }
    public Integer getSpaceAfter() { return spaceAfter; }
    /**
     * OOXML pPr/@defTabSz: default tab stop spacing in EMUs. Only
     * matters when the paragraph's text contains tab characters --
     * currently round-tripped but not consumed by the renderer
     * (tab-stop-driven layout is a separate work item).
     */
    public Integer getDefaultTabSize() { return defaultTabSize; }
    /** OOXML pPr/@rtl: right-to-left paragraph direction. Round-tripped but render-time wrap direction is still LTR. */
    public Boolean getRightToLeft() { return rightToLeft; }
    /** OOXML pPr/@hangingPunct: allow punctuation to hang outside text area. Round-trip only. */
    public Boolean getHangingPunctuation() { return hangingPunctuation; }
    /** OOXML pPr/@eaLnBrk: apply east-asian line-break rules. Round-trip only. */
    public Boolean getEastAsianLineBreak() { return eastAsianLineBreak; }
    /** OOXML pPr/@latinLnBrk: apply latin line-break rules. Round-trip only. */
    public Boolean getLatinLineBreak() { return latinLineBreak; }
    /** Explicit tab stops (a:tab children of a:tabLst), or null when the paragraph uses defTabSz only. */
    public List<TabStop> getTabStops() { return tabStops; }

    public boolean isEmpty() {
        return runs.isEmpty() || (runs.size() == 1 && runs.get(0).getText().isEmpty());
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final List<TextRun> runs = new ArrayList<>();
        private String alignment;
        private int level = 0;
        private BulletType bulletType = BulletType.NONE;
        private boolean bulletSuppressed;
        private String bulletChar;
        private String bulletFont;
        private String bulletFontPanose;
        private String bulletFontPitchFamily;
        private String bulletFontCharset;
        private TextColor bulletColor;
        private Integer bulletSizePercent;
        private String bulletImageRelId;
        private String autonumType;
        private Integer marginLeft;
        private Integer marginRight;
        private Integer indent;
        private Integer lineSpacing;
        private Integer spaceBefore;
        private Integer spaceAfter;
        private Integer defaultTabSize;
        private Boolean rightToLeft;
        private Boolean hangingPunctuation;
        private Boolean eastAsianLineBreak;
        private Boolean latinLineBreak;
        private final List<TabStop> tabStops = new ArrayList<>();

        public Builder addRun(TextRun run) { this.runs.add(run); return this; }
        public Builder addText(String text) { this.runs.add(TextRun.builder(text).build()); return this; }
        public Builder alignment(String align) { this.alignment = align; return this; }
        public Builder level(int lvl) { this.level = lvl; return this; }
        public Builder bulletType(BulletType type) {
            this.bulletType = type;
            this.bulletSuppressed = type == BulletType.NONE;
            return this;
        }
        public Builder bulletChar(String ch) { this.bulletChar = ch; return this; }
        public Builder bulletFont(String font) { this.bulletFont = font; return this; }
        public Builder bulletFontPanose(String panose) { this.bulletFontPanose = panose; return this; }
        public Builder bulletFontPitchFamily(String pf) { this.bulletFontPitchFamily = pf; return this; }
        public Builder bulletFontCharset(String cs) { this.bulletFontCharset = cs; return this; }
        /** Explicit bullet color (a:buClr). */
        public Builder bulletColor(TextColor color) { this.bulletColor = color; return this; }
        /** Bullet size in thousandths of a percent of the first run's size (a:buSzPct). */
        public Builder bulletSizePercent(int pct) { this.bulletSizePercent = pct; return this; }

        /** Picture bullet: sets type PICTURE and the image relationship id. */
        public Builder pictureBullet(String relId) {
            this.bulletType = BulletType.PICTURE;
            this.bulletImageRelId = relId;
            return this;
        }
        public Builder autonumType(String type) { this.autonumType = type; return this; }
        public Builder marginLeft(int emu) { this.marginLeft = emu; return this; }
        public Builder marginRight(int emu) { this.marginRight = emu; return this; }
        public Builder indent(int emu) { this.indent = emu; return this; }
        public Builder lineSpacing(int percentTimes1000) { this.lineSpacing = percentTimes1000; return this; }
        public Builder spaceBefore(int pointsTimes100) { this.spaceBefore = pointsTimes100; return this; }
        public Builder spaceAfter(int pointsTimes100) { this.spaceAfter = pointsTimes100; return this; }
        /** Default tab stop spacing in EMUs. */
        public Builder defaultTabSize(int emu) { this.defaultTabSize = emu; return this; }
        public Builder rightToLeft(boolean v) { this.rightToLeft = v; return this; }
        public Builder hangingPunctuation(boolean v) { this.hangingPunctuation = v; return this; }
        public Builder eastAsianLineBreak(boolean v) { this.eastAsianLineBreak = v; return this; }
        public Builder latinLineBreak(boolean v) { this.latinLineBreak = v; return this; }
        public Builder addTabStop(int positionEmu, String alignment) {
            this.tabStops.add(new TabStop(positionEmu, alignment));
            return this;
        }

        /** Convenience: set up character bullet with full font metadata */
        public Builder characterBullet(String ch, String font, String panose, String pitchFamily, String charset) {
            this.bulletType = BulletType.CHARACTER;
            this.bulletChar = ch;
            this.bulletFont = font;
            this.bulletFontPanose = panose;
            this.bulletFontPitchFamily = pitchFamily;
            this.bulletFontCharset = charset;
            return this;
        }

        /** Convenience: set up autonumber bullet */
        public Builder autonumber(String type) {
            this.bulletType = BulletType.AUTONUMBER;
            this.autonumType = type;
            return this;
        }

        public TextParagraph build() {
            return new TextParagraph(this);
        }
    }
}
