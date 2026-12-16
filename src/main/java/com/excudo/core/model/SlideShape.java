package com.excudo.core.model;

import org.w3c.dom.Element;

/**
 * Represents a shape or object on a PowerPoint slide
 */
public class SlideShape {
  public enum ShapeType {
    // Meta categories
    PLACEHOLDER, PICTURE, GROUP, CONNECTION, CUSTOM_GEOMETRY,
    // p:graphicFrame carrying an a:tbl payload (no OOXML preset geometry;
    // the parsed structure lives in SlideShape.tableModel)
    TABLE,
    
    // Basic Shapes
    RECTANGLE("rect"), ELLIPSE("ellipse"), TRIANGLE("triangle"), DIAMOND("diamond"),
    PARALLELOGRAM("parallelogram"), TRAPEZOID("trapezoid"), PENTAGON("pentagon"), 
    HEXAGON("hexagon"), HEPTAGON("heptagon"), OCTAGON("octagon"), DECAGON("decagon"), 
    DODECAGON("dodecagon"),
    
    // Rectangle Variants
    ROUNDED_RECTANGLE("roundRect"), SNIP_SINGLE_CORNER_RECTANGLE("snip1Rect"),
    SNIP_SAME_SIDE_CORNER_RECTANGLE("snip2SameRect"), SNIP_DIAGONAL_CORNER_RECTANGLE("snip2DiagRect"),
    ROUND_SINGLE_CORNER_RECTANGLE("round1Rect"), ROUND_SAME_SIDE_CORNER_RECTANGLE("round2SameRect"),
    ROUND_DIAGONAL_CORNER_RECTANGLE("round2DiagRect"), SNIP_ROUND_RECTANGLE("snipRoundRect"),
    
    // Arrows - Basic
    RIGHT_ARROW("rightArrow"), LEFT_ARROW("leftArrow"), UP_ARROW("upArrow"), DOWN_ARROW("downArrow"),
    LEFT_RIGHT_ARROW("leftRightArrow"), UP_DOWN_ARROW("upDownArrow"), QUAD_ARROW("quadArrow"),
    LEFT_RIGHT_UP_ARROW("leftRightUpArrow"), BENT_ARROW("bentArrow"), UTURN_ARROW("uturnArrow"),
    LEFT_UP_ARROW("leftUpArrow"), BENT_UP_ARROW("bentUpArrow"), CURVED_RIGHT_ARROW("curvedRightArrow"),
    CURVED_LEFT_ARROW("curvedLeftArrow"), CURVED_UP_ARROW("curvedUpArrow"), CURVED_DOWN_ARROW("curvedDownArrow"),
    STRIPED_RIGHT_ARROW("stripedRightArrow"), NOTCHED_RIGHT_ARROW("notchedRightArrow"),
    CIRCULAR_ARROW("circularArrow"),
    
    // Arrow Callouts
    RIGHT_ARROW_CALLOUT("rightArrowCallout"), LEFT_ARROW_CALLOUT("leftArrowCallout"),
    UP_ARROW_CALLOUT("upArrowCallout"), DOWN_ARROW_CALLOUT("downArrowCallout"),
    LEFT_RIGHT_ARROW_CALLOUT("leftRightArrowCallout"), QUAD_ARROW_CALLOUT("quadArrowCallout"),
    
    // Flowchart Shapes
    FLOWCHART_PROCESS("flowChartProcess"), FLOWCHART_DECISION("flowChartDecision"),
    FLOWCHART_INPUT_OUTPUT("flowChartInputOutput"), FLOWCHART_PREDEFINED_PROCESS("flowChartPredefinedProcess"),
    FLOWCHART_INTERNAL_STORAGE("flowChartInternalStorage"), FLOWCHART_DOCUMENT("flowChartDocument"),
    FLOWCHART_MULTIDOCUMENT("flowChartMultidocument"), FLOWCHART_TERMINATOR("flowChartTerminator"),
    FLOWCHART_PREPARATION("flowChartPreparation"), FLOWCHART_MANUAL_INPUT("flowChartManualInput"),
    FLOWCHART_MANUAL_OPERATION("flowChartManualOperation"), FLOWCHART_CONNECTOR("flowChartConnector"),
    FLOWCHART_PUNCHED_CARD("flowChartPunchedCard"), FLOWCHART_PUNCHED_TAPE("flowChartPunchedTape"),
    FLOWCHART_SUMMING_JUNCTION("flowChartSummingJunction"), FLOWCHART_OR("flowChartOr"),
    FLOWCHART_COLLATE("flowChartCollate"), FLOWCHART_SORT("flowChartSort"),
    FLOWCHART_EXTRACT("flowChartExtract"), FLOWCHART_MERGE("flowChartMerge"),
    FLOWCHART_OFFLINE_STORAGE("flowChartOfflineStorage"), FLOWCHART_ONLINE_STORAGE("flowChartOnlineStorage"),
    FLOWCHART_MAGNETIC_TAPE("flowChartMagneticTape"), FLOWCHART_MAGNETIC_DISK("flowChartMagneticDisk"),
    FLOWCHART_MAGNETIC_DRUM("flowChartMagneticDrum"), FLOWCHART_DISPLAY("flowChartDisplay"),
    FLOWCHART_DELAY("flowChartDelay"), FLOWCHART_ALTERNATE_PROCESS("flowChartAlternateProcess"),
    FLOWCHART_OFFPAGE_CONNECTOR("flowChartOffpageConnector"),
    
    // Stars and Explosions  
    STAR_4_POINTS("star4"), STAR_5_POINTS("star5"), STAR_6_POINTS("star6"), STAR_7_POINTS("star7"),
    STAR_8_POINTS("star8"), STAR_10_POINTS("star10"), STAR_12_POINTS("star12"), STAR_16_POINTS("star16"),
    STAR_24_POINTS("star24"), STAR_32_POINTS("star32"),
    // Explosions are IRREGULAR_SEAL_1 and _2 (irregularSeal1/2): OOXML has no
    // explosion1/2, which two constants here once wrote
    
    // Banners and Ribbons
    RIBBON("ribbon"), RIBBON_2("ribbon2"), ELLIPSE_RIBBON("ellipseRibbon"), 
    ELLIPSE_RIBBON_2("ellipseRibbon2"), VERTICAL_SCROLL("verticalScroll"), 
    HORIZONTAL_SCROLL("horizontalScroll"),
    
    // Callouts
    RECTANGULAR_CALLOUT("borderCallout1"), ROUNDED_RECTANGULAR_CALLOUT("borderCallout2"),
    OVAL_CALLOUT("borderCallout3"), LINE_CALLOUT_1("callout1"), LINE_CALLOUT_2("callout2"),
    LINE_CALLOUT_3("callout3"), ACCENT_CALLOUT_1("accentCallout1"), ACCENT_CALLOUT_2("accentCallout2"),
    ACCENT_CALLOUT_3("accentCallout3"),
    ACCENT_BORDER_CALLOUT_1("accentBorderCallout1"), ACCENT_BORDER_CALLOUT_2("accentBorderCallout2"),
    ACCENT_BORDER_CALLOUT_3("accentBorderCallout3"), WEDGE_RECT_CALLOUT("wedgeRectCallout"),
    WEDGE_ROUND_RECT_CALLOUT("wedgeRoundRectCallout"), WEDGE_ELLIPSE_CALLOUT("wedgeEllipseCallout"),
    CLOUD_CALLOUT("cloudCallout"),
    
    // Action Buttons (Basic set)
    ACTION_BUTTON_BLANK("actionButtonBlank"), ACTION_BUTTON_HOME("actionButtonHome"),
    ACTION_BUTTON_HELP("actionButtonHelp"), ACTION_BUTTON_INFORMATION("actionButtonInformation"),
    ACTION_BUTTON_BACK_OR_PREVIOUS("actionButtonBackPrevious"), ACTION_BUTTON_FORWARD_OR_NEXT("actionButtonForwardNext"),
    ACTION_BUTTON_BEGINNING("actionButtonBeginning"), ACTION_BUTTON_END("actionButtonEnd"),
    ACTION_BUTTON_RETURN("actionButtonReturn"), ACTION_BUTTON_DOCUMENT("actionButtonDocument"),
    ACTION_BUTTON_SOUND("actionButtonSound"), ACTION_BUTTON_MOVIE("actionButtonMovie"),
    
    // Special Shapes
    LINE("line"), ARC("arc"), PIE("pie"), CHORD("chord"), FRAME("frame"), HALF_FRAME("halfFrame"),
    L_SHAPE("corner"), DIAGONAL_STRIPE("diagStripe"), CROSS("plus"), PLAQUE("plaque"),
    DONUT("donut"), BLOCK_ARC("blockArc"), FOLDED_CORNER("foldedCorner"), BEVEL("bevel"),
    
    // Math Symbols
    PLUS("mathPlus"), MINUS("mathMinus"), MULTIPLY("mathMultiply"), DIVIDE("mathDivide"),
    EQUAL("mathEqual"), NOT_EQUAL("mathNotEqual"),
    
    // Symbols
    HEART("heart"), LIGHTNING_BOLT("lightningBolt"), SUN("sun"), MOON("moon"), CLOUD("cloud"),
    SMILEY_FACE("smileyFace"), IRREGULAR_SEAL_1("irregularSeal1"), IRREGULAR_SEAL_2("irregularSeal2"),
    NO_SMOKING("noSmoking"), RIGHT_TRIANGLE("rtTriangle"), 
    TEARDROP("teardrop"), HOME_PLATE("homePlate"), CHEVRON("chevron"), CAN("can"), CUBE("cube"),
    // The rest of OOXML's presets (ST_ShapeType), so add-shape takes every one the
    // renderer can draw; connectors are add-connector's
    GEAR_6("gear6"), GEAR_9("gear9"), FUNNEL("funnel"), PIE_WEDGE("pieWedge"), SWOOSH_ARROW("swooshArrow"),
    LEFT_CIRCULAR_ARROW("leftCircularArrow"), LEFT_RIGHT_CIRCULAR_ARROW("leftRightCircularArrow"),
    LEFT_RIGHT_RIBBON("leftRightRibbon"), NON_ISOSCELES_TRAPEZOID("nonIsoscelesTrapezoid"),
    UP_DOWN_ARROW_CALLOUT("upDownArrowCallout"), PLAQUE_TABS("plaqueTabs"), SQUARE_TABS("squareTabs"),
    CORNER_TABS("cornerTabs"), CHART_PLUS("chartPlus"), CHART_STAR("chartStar"), CHART_X("chartX"),
    LINE_INV("lineInv"),
    
    // Connectors  
    STRAIGHT_CONNECTOR("straightConnector1"), ELBOW_CONNECTOR("bentConnector3"),
    CURVED_CONNECTOR("curvedConnector3"),
    
    // Brackets and Braces
    LEFT_BRACKET("leftBracket"), RIGHT_BRACKET("rightBracket"), LEFT_BRACE("leftBrace"),
    RIGHT_BRACE("rightBrace"), BRACKET_PAIR("bracketPair"), BRACE_PAIR("bracePair"),
    
    // Wave
    WAVE("wave"), DOUBLE_WAVE("doubleWave");
    
    private final String ooxmlPreset;
    
    ShapeType() {
      this.ooxmlPreset = null;
    }
    
    ShapeType(String ooxmlPreset) {
      this.ooxmlPreset = ooxmlPreset;
    }
    
    public String getOoxmlPreset() {
      return ooxmlPreset;
    }
    
    public boolean hasOoxmlPreset() {
      return ooxmlPreset != null;
    }
    
    /**
     * The shape a person or agent named: an enum name (ROUNDED_RECTANGLE),
     * OOXML's own preset name (roundRect, gear6, can), either with spaces or
     * hyphens (rounded-rectangle), case ignored. Only shapes add-shape can
     * draw (those with a preset). Null for a name that isn't one.
     */
    public static ShapeType parse(String name) {
      String raw = name == null ? "" : name.trim();
      String key = raw.replaceAll("[\\s-]+", "_").toUpperCase(java.util.Locale.ROOT);
      String flat = key.replace("_", "");
      for (ShapeType t : values()) {
        if (!t.hasOoxmlPreset()) continue;
        if (t.name().equals(key) || t.name().replace("_", "").equals(flat)
            || t.ooxmlPreset.equalsIgnoreCase(raw) || t.ooxmlPreset.equalsIgnoreCase(flat)) {
          return t;
        }
      }
      return null;
    }

    /**
     * Get ShapeType from OOXML preset string
     */
    public static ShapeType fromOoxmlPreset(String preset) {
      if (preset == null) return CUSTOM_GEOMETRY;
      
      for (ShapeType type : values()) {
        if (preset.equals(type.ooxmlPreset)) {
          return type;
        }
      }
      return CUSTOM_GEOMETRY;
    }
    
    /**
     * Determine if this shape type supports text content
     */
    public boolean supportsText() {
      // Most shapes support text except connectors and some special shapes
      return this != CONNECTION && 
             !name().contains("CONNECTOR") && 
             this != LINE &&
             this != ARC;
    }
    
    /**
     * Determine if this shape type requires SAT collision detection
     */
    public boolean requiresSATCollision() {
      // Complex shapes that aren't simple rectangles/ellipses
      return this == CUSTOM_GEOMETRY ||
             name().contains("STAR") ||
             name().contains("ARROW") ||
             name().contains("TRIANGLE") ||
             name().contains("LIGHTNING") ||
             name().contains("HEART") ||
             name().contains("WAVE") ||
             name().contains("SEAL");
    }
  }

  private final int spid;
  private final String name;
  private final ShapeType type;
  private final String textContent;
  private final ShapeGeometry geometry;
  private final Element xmlElement;
  private final ParagraphMetadata paragraphMetadata;
  // OOXML cNvSpPr/@txBox="1" marker. Set by the parser when the
  // attribute is present on the shape's non-visual properties; remains
  // false otherwise. Distinct from the structural ShapeType (a text box
  // is structurally still a RECTANGLE preset); this field carries the
  // authorial intent the spec encodes via that attribute.
  private final boolean isTextBox;
  // Parsed a:tbl payload for TABLE-typed graphicFrames; null for every
  // other shape type. Set eagerly by the parser (malformed table XML
  // throws there) so consumers never re-walk the DOM for structure.
  private final TableModel tableModel;

  public SlideShape(int spid, String name, ShapeType type, String textContent,
      ShapeGeometry geometry, Element xmlElement) {
    this(spid, name, type, textContent, geometry, xmlElement, null, false);
  }

  public SlideShape(int spid, String name, ShapeType type, String textContent,
      ShapeGeometry geometry, Element xmlElement, ParagraphMetadata paragraphMetadata) {
    this(spid, name, type, textContent, geometry, xmlElement, paragraphMetadata, false);
  }

  public SlideShape(int spid, String name, ShapeType type, String textContent,
      ShapeGeometry geometry, Element xmlElement, ParagraphMetadata paragraphMetadata,
      boolean isTextBox) {
    this(spid, name, type, textContent, geometry, xmlElement, paragraphMetadata,
        isTextBox, null);
  }

  public SlideShape(int spid, String name, ShapeType type, String textContent,
      ShapeGeometry geometry, Element xmlElement, ParagraphMetadata paragraphMetadata,
      boolean isTextBox, TableModel tableModel) {
    this.spid = spid;
    this.name = name;
    this.type = type;
    this.textContent = textContent;
    this.geometry = geometry;
    this.xmlElement = xmlElement;
    this.paragraphMetadata = paragraphMetadata;
    this.isTextBox = isTextBox;
    this.tableModel = tableModel;
  }

  // Getters
  public int getSpid() { return spid; }
  public String getName() { return name; }
  public ShapeType getType() { return type; }

  /**
   * Full concatenated text of this shape, paragraphs separated by '\n'.
   *
   * <p>The {@code textContent} field is populated from an XPath that
   * matches only the FIRST {@code <a:t>} text node under the shape
   * (JAXP STRING-mode evaluation). For shapes with multiple runs or
   * paragraphs (e.g. bulleted lists), that captures only the first
   * bullet / first run. When paragraph metadata was parsed for this
   * shape, join its per-paragraph content with newlines so callers
   * get the complete text.
   */
  public String getTextContent() {
    if (paragraphMetadata != null && paragraphMetadata.getParagraphCount() > 0) {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < paragraphMetadata.getParagraphCount(); i++) {
        if (i > 0) sb.append('\n');
        String c = paragraphMetadata.getParagraphContent(i);
        if (c != null) sb.append(c);
      }
      return sb.toString();
    }
    return textContent;
  }

  public String getText() { return getTextContent(); }  // Alias for Commands
  /** True iff the parsed cNvSpPr carried the OOXML txBox="1" marker. */
  public boolean isTextBox() { return isTextBox; }
  /** Parsed a:tbl payload for TABLE shapes; null otherwise. */
  public TableModel getTableModel() { return tableModel; }
  public ShapeGeometry getGeometry() { return geometry; }
  public Element getXmlElement() { return xmlElement; }
  public ParagraphMetadata getParagraphMetadata() { return paragraphMetadata; }

  public boolean hasText() { return textContent != null && !textContent.trim().isEmpty(); }
  
  public boolean hasParagraphMetadata() { return paragraphMetadata != null; }
  
  public boolean hasBulletPoints() { 
    return hasParagraphMetadata() && !paragraphMetadata.getBulletPointsOnly().isEmpty(); 
  }
  
  public int getBulletPointCount() {
    return hasParagraphMetadata() ? paragraphMetadata.getBulletPointsOnly().size() : 0;
  }
  
  public int getParagraphCount() {
    return hasParagraphMetadata() ? paragraphMetadata.getParagraphCount() : 0;
  }

  /**
   * Text of every {@code <a:p>} in the shape's own txBody, in document order,
   * empty paragraphs included. This is the indexing animation paragraph
   * targets ({@code p:pRg st/end}) use; {@link ParagraphMetadata} skips empty
   * paragraphs, so its indices drift after a blank line. Empty when the shape
   * has no XML or no text body.
   */
  public java.util.List<String> getOoxmlParagraphs() {
    java.util.List<String> out = new java.util.ArrayList<>();
    if (xmlElement == null) return out;
    for (org.w3c.dom.Node n = xmlElement.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (!"txBody".equals(localName(n))) continue;
      for (org.w3c.dom.Node p = n.getFirstChild(); p != null; p = p.getNextSibling()) {
        if (!"p".equals(localName(p))) continue;
        StringBuilder text = new StringBuilder();
        appendRunText(p, text);
        out.add(text.toString());
      }
    }
    return out;
  }

  /** Concatenated text of every a:t under the node. */
  private static void appendRunText(org.w3c.dom.Node node, StringBuilder text) {
    for (org.w3c.dom.Node c = node.getFirstChild(); c != null; c = c.getNextSibling()) {
      if ("t".equals(localName(c))) text.append(c.getTextContent());
      else if (c.getNodeType() == org.w3c.dom.Node.ELEMENT_NODE) appendRunText(c, text);
    }
  }

  /** Element local name whether or not the DOM was parsed namespace-aware; null for non-elements. */
  private static String localName(org.w3c.dom.Node n) {
    if (n.getNodeType() != org.w3c.dom.Node.ELEMENT_NODE) return null;
    if (n.getLocalName() != null) return n.getLocalName();
    String name = n.getNodeName();
    int colon = name.indexOf(':');
    return colon >= 0 ? name.substring(colon + 1) : name;
  }
  
  /**
   * Get bullet point content by bullet index (not paragraph index)
   */
  public String getBulletPointContent(int bulletIndex) {
    if (!hasParagraphMetadata()) {
      throw new IllegalStateException("Shape has no paragraph metadata");
    }
    var bulletPoints = paragraphMetadata.getBulletPointsOnly();
    if (bulletIndex < 0 || bulletIndex >= bulletPoints.size()) {
      throw new IndexOutOfBoundsException("Bullet index out of range: " + bulletIndex);
    }
    return bulletPoints.get(bulletIndex);
  }
  
  /**
   * Get paragraph content by paragraph index (includes both bullets and non-bullets)
   */
  public String getParagraphContent(int paragraphIndex) {
    if (!hasParagraphMetadata()) {
      throw new IllegalStateException("Shape has no paragraph metadata");
    }
    return paragraphMetadata.getParagraphContent(paragraphIndex);
  }

  @Override
  public String toString() {
    if (hasParagraphMetadata()) {
      return String.format("SlideShape{spid=%d, name='%s', type=%s, hasText=%s, paragraphs=%d, bullets=%d}",
          spid, name, type, hasText(), getParagraphCount(), getBulletPointCount());
    } else {
      return String.format("SlideShape{spid=%d, name='%s', type=%s, hasText=%s}",
          spid, name, type, hasText());
    }
  }
}
