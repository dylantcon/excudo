package com.excudo.xml.writers;

import org.w3c.dom.*;
import javax.xml.xpath.*;
import com.excudo.core.model.*;
import com.excudo.core.utils.XMLConstants;
import com.excudo.core.model.BodyProperties;
import com.excudo.core.model.TextBody;
import com.excudo.xml.builders.TextBodyXMLWriter;
import com.excudo.core.utils.TextFormatUtils;
import com.excudo.core.utils.XMLFactoryProvider;
import com.excudo.exceptions.*;
import com.excudo.xml.builders.ShapeStyleXMLWriter;
import com.excudo.xml.shapes.ShapeFactoryRegistry;
import com.excudo.xml.shapes.ShapeFactory;
import com.excudo.core.utils.Logger;
import com.excudo.core.utils.ComponentLogger;
import java.util.List;
import java.util.Map;

/**
 * Handles shape CRUD operations on PowerPoint slide DOM structures.
 * Manages shape injection, text updates, geometry updates, removal, and picture shapes.
 */
public class ShapeWriter {

  private final Document document;
  private final XPath xpath;
  private final Element shapeTree;
  private final SPIDManager spidManager;
  private final ShapeFactoryRegistry shapeFactoryRegistry;
  private int nextAvailableSpid;
  private static final ComponentLogger logger = Logger.xml();

  public ShapeWriter(Document document, XPath xpath, Element shapeTree,
                     SPIDManager spidManager, ShapeFactoryRegistry shapeFactoryRegistry) throws XMLParsingException {
    this.document = document;
    this.xpath = xpath;
    this.shapeTree = shapeTree;
    this.spidManager = spidManager;
    this.shapeFactoryRegistry = shapeFactoryRegistry;

    // Calculate next available SPID - use SPIDManager if available
    if (this.spidManager != null) {
      this.nextAvailableSpid = -1; // Will be allocated on demand
    } else {
      try {
        this.nextAvailableSpid = calculateNextSpid();
      } catch (XPathExpressionException e) {
        throw new XMLParsingException("Failed to calculate next SPID", e);
      }
    }
  }

  /**
   * Injects a shape with Microsoft-compatible SPID allocation using ShapeFactory pattern.
   */
  public int injectBasicShapeWithSlideContext(SlideShape.ShapeType shapeType, ShapeGeometry geometry,
      String text, String name, int slideNumber) throws XMLParsingException {
    return injectBasicShapeWithSlideContext(shapeType, geometry, text, name, slideNumber, null);
  }

  /**
   * Injects a shape with styling and Microsoft-compatible SPID allocation.
   *
   * @param style shape styling (fill, line, theme ref). Null = default theme style.
   */
  public int injectBasicShapeWithSlideContext(SlideShape.ShapeType shapeType, ShapeGeometry geometry,
      String text, String name, int slideNumber, ShapeStyle style) throws XMLParsingException {
    try {
      int spid;

      spid = allocateSpid(slideNumber, "custom_shape");

      ShapeFactory factory = shapeFactoryRegistry.getFactory(shapeType);
      if (factory == null) {
        factory = shapeFactoryRegistry.getDefaultFactory();
        logger.warn("Shape type " + shapeType + " not supported, falling back to " +
                   shapeFactoryRegistry.getDefaultShapeType());
      }

      Element shapeElement = factory.createShape(document, shapeType, spid, name, geometry, text);

      // Apply fill/line/theme style -- default theme style when null
      boolean hasText = text != null && !text.trim().isEmpty();
      ShapeStyleXMLWriter.applyStyle(document, shapeElement, style, hasText);

      shapeTree.appendChild(shapeElement);

      return spid;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to inject basic shape with Microsoft SPID allocation", e);
    }
  }

  /**
   * Update text content of an existing shape
   */
  public void updateShapeText(int spid, String newText) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      // Strip trailing backslashes the LLM sometimes emits
      String cleanText = newText.replaceAll("\\\\+$", "");

      if (TextFormatUtils.containsBulletMarkers(cleanText)) {
        Element existingTxBody = (Element) xpath.evaluate(".//p:txBody", shape, XPathConstants.NODE);
        if (existingTxBody != null) {
          existingTxBody.getParentNode().removeChild(existingTxBody);
        }
        addTextToShape(shape, cleanText);
      } else if (cleanText.contains("\n")) {
        // Multi-line text: use addTextToShape to create proper paragraphs
        // rather than jamming everything into a single <a:t>
        Element existingTxBody = (Element) xpath.evaluate(".//p:txBody", shape, XPathConstants.NODE);
        if (existingTxBody != null) {
          existingTxBody.getParentNode().removeChild(existingTxBody);
        }
        addTextToShape(shape, cleanText);
      } else {
        Element textElement = (Element) xpath.evaluate(".//a:t", shape, XPathConstants.NODE);
        if (textElement != null) {
          textElement.setTextContent(cleanText);
          dropRestOfOldText(textElement);
          if (isSubtitle(shape)) {
            switchOffBullet((Element) textElement.getParentNode().getParentNode());
          }
        } else {
          // No <a:t> element (e.g. empty placeholder with only endParaRPr).
          // Remove existing txBody before appending new one to avoid duplicates.
          Element existingTxBody = (Element) xpath.evaluate(".//p:txBody", shape, XPathConstants.NODE);
          if (existingTxBody != null) {
            existingTxBody.getParentNode().removeChild(existingTxBody);
          }
          addTextToShape(shape, cleanText);
        }
      }

    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to update shape text", e);
    }
  }

  /**
   * After a single-line replace wrote into the first run, remove what still
   * held the old text: the paragraph's other runs, fields and line breaks, and
   * every other paragraph. Only the first a:t used to be replaced, so text
   * PowerPoint had split into several runs (spell-check, partial formatting)
   * kept its tail -- "new text" followed by the rest of the old sentence.
   * The kept run keeps its formatting.
   */
  private static void dropRestOfOldText(Element firstText) {
    Element firstRun = (Element) firstText.getParentNode();
    Element paragraph = firstRun != null ? (Element) firstRun.getParentNode() : null;
    if (paragraph == null) return;
    for (org.w3c.dom.Node n = paragraph.getFirstChild(); n != null; ) {
      org.w3c.dom.Node next = n.getNextSibling();
      if (n != firstRun && n instanceof Element e) {
        String local = e.getLocalName() != null ? e.getLocalName() : e.getNodeName().replaceFirst("^.*:", "");
        if ("r".equals(local) || "fld".equals(local) || "br".equals(local)) paragraph.removeChild(e);
      }
      n = next;
    }
    org.w3c.dom.Node txBody = paragraph.getParentNode();
    if (txBody == null) return;
    for (org.w3c.dom.Node n = txBody.getFirstChild(); n != null; ) {
      org.w3c.dom.Node next = n.getNextSibling();
      if (n != paragraph && n instanceof Element e) {
        String local = e.getLocalName() != null ? e.getLocalName() : e.getNodeName().replaceFirst("^.*:", "");
        if ("p".equals(local)) txBody.removeChild(e);
      }
      n = next;
    }
  }

  /**
   * Replace a shape's entire text body with a richly-formatted TextBody model.
   * Removes the existing p:txBody and appends a new one built from the model.
   * A model without body properties (null) keeps the shape's own a:bodyPr and
   * a:lstStyle.
   */
  public void replaceTextBody(int spid, TextBody textBody) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      // Remove existing txBody
      Element existingTxBody = (Element) xpath.evaluate(".//p:txBody", shape, XPathConstants.NODE);
      if (existingTxBody != null) {
        existingTxBody.getParentNode().removeChild(existingTxBody);
      }

      // Create new txBody from model
      Element newTxBody = TextBodyXMLWriter.write(document, textBody);
      if (textBody.getBodyProperties() == null && existingTxBody != null) {
        for (String kept : List.of("a:bodyPr", "a:lstStyle")) {
          Element own = (Element) xpath.evaluate("./" + kept, existingTxBody, XPathConstants.NODE);
          Element blank = (Element) xpath.evaluate("./" + kept, newTxBody, XPathConstants.NODE);
          if (own != null) newTxBody.replaceChild(own, blank);
        }
      }
      shape.appendChild(newTxBody);
    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to replace text body", e);
    }
  }

  /**
   * Update geometry (position/size) of an existing shape
   */
  public void updateShapeGeometry(int spid, ShapeGeometry newGeometry) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      updateShapeTransform(shape, inItsGroup(shape, newGeometry));

    } catch (Exception e) {
      throw new XMLParsingException("Failed to update shape geometry", e);
    }
  }

  /**
   * A geometry given in slide coordinates, as the shape's own xfrm must say
   * it. A shape in a group is stored in the group's child coordinates (chOff
   * and chExt), which stop matching the slide's once the group is moved or
   * resized; the registry reports such a shape in slide coordinates, so what
   * comes back from it has to be turned round. Written straight in, a child
   * of a moved group landed far outside it. The inverse of what
   * SlideXMLParser does when it reads the group's children.
   */
  private ShapeGeometry inItsGroup(Element shape, ShapeGeometry onSlide) throws XPathExpressionException {
    if (!(shape.getParentNode() instanceof Element group) || !"grpSp".equals(group.getLocalName())) return onSlide;
    GroupXfrm gx = readGroupXfrm(group);
    if (gx == null) return onSlide;
    double sx = (double) gx.chExtCx / gx.gcx, sy = (double) gx.chExtCy / gx.gcy;
    return onSlide.withBounds(
        gx.chOffX + Math.round((onSlide.getX() - gx.gx) * sx), gx.chOffY + Math.round((onSlide.getY() - gx.gy) * sy),
        Math.round(onSlide.getWidth() * sx), Math.round(onSlide.getHeight() * sy));
  }

  /**
   * Replace the run element at {@code (paragraphIdx, runIdx)} inside
   * the shape's txBody with a freshly-rendered {@code <a:r>} from the
   * supplied {@link com.excudo.core.model.TextRun}. Preserves every
   * other paragraph and run on the shape -- a minimum-DAG update path
   * the synthesizer emits as {@code SetRunFormatSpec} instead of a
   * full {@code SetTextSpec} rewrite when only one run's formatting
   * differs.
   */
  public void updateRunFormat(int spid, int paragraphIdx, int runIdx,
                              com.excudo.core.model.TextRun newRun) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }
      Element txBody = (Element) xpath.evaluate(".//p:txBody", shape, XPathConstants.NODE);
      if (txBody == null) {
        throw new XMLParsingException("Shape SPID " + spid + " has no txBody");
      }
      // a:p indices are 1-based in XPath.
      Element para = (Element) xpath.evaluate(
          "./a:p[" + (paragraphIdx + 1) + "]", txBody, XPathConstants.NODE);
      if (para == null) {
        throw new XMLParsingException("Paragraph index " + paragraphIdx
            + " out of range on SPID " + spid);
      }
      Element run = (Element) xpath.evaluate(
          "./a:r[" + (runIdx + 1) + "]", para, XPathConstants.NODE);
      if (run == null) {
        throw new XMLParsingException("Run index " + runIdx
            + " out of range on paragraph " + paragraphIdx);
      }
      Element replacement = com.excudo.xml.builders.TextBodyXMLWriter.writeRunElement(
          document, newRun);
      para.replaceChild(replacement, run);
    } catch (Exception e) {
      throw new XMLParsingException("Failed to update run format", e);
    }
  }

  /**
   * Move a top-level shape into an existing group. Computes the group's
   * inverse coordinate transform ({@code chExt/ext} ratio + {@code chOff/off}
   * shift) and rewrites the child's {@code xfrm/off} and {@code xfrm/ext}
   * so its visual position on the slide is preserved. Rotation and
   * nested-group cases are out of scope for v1 -- the command throws
   * rather than silently producing a wrong transform.
   *
   * <p>Structural move: the child's DOM element is detached from
   * {@code spTree} and appended to {@code grpSp}'s child list, so
   * subsequent parses report the new parent-group membership.
   */
  public void addToGroup(int groupSpid, int childSpid) throws XMLParsingException {
    try {
      Element group = findShapeBySpid(groupSpid);
      Element child = findShapeBySpid(childSpid);
      if (group == null) throw new XMLParsingException("Group SPID " + groupSpid + " not found");
      if (child == null) throw new XMLParsingException("Child SPID " + childSpid + " not found");
      if (!"p:grpSp".equals(group.getTagName())) {
        throw new XMLParsingException("SPID " + groupSpid + " is not a group");
      }
      if (child == group || child.getParentNode() == group) return; // no-op

      GroupXfrm gx = readGroupXfrm(group);
      if (gx == null) {
        throw new XMLParsingException("Group SPID " + groupSpid + " has no a:xfrm");
      }
      // Forward transform uses (ext/chExt); inverse for move-in is (chExt/ext).
      Element childXfrm = (Element) xpath.evaluate(".//a:xfrm", child, XPathConstants.NODE);
      if (childXfrm == null) {
        throw new XMLParsingException("Child SPID " + childSpid + " has no a:xfrm");
      }
      Element childOff = (Element) xpath.evaluate("./a:off", childXfrm, XPathConstants.NODE);
      Element childExt = (Element) xpath.evaluate("./a:ext", childXfrm, XPathConstants.NODE);
      if (childOff == null || childExt == null) {
        throw new XMLParsingException("Child SPID " + childSpid + " xfrm missing off/ext");
      }
      long cx = Long.parseLong(childOff.getAttribute("x"));
      long cy = Long.parseLong(childOff.getAttribute("y"));
      long cw = Long.parseLong(childExt.getAttribute("cx"));
      long ch = Long.parseLong(childExt.getAttribute("cy"));

      // slide-space -> child-space inverse transform.
      long newX = gx.chOffX + (cx - gx.gx) * gx.chExtCx / gx.gcx;
      long newY = gx.chOffY + (cy - gx.gy) * gx.chExtCy / gx.gcy;
      long newW = cw * gx.chExtCx / gx.gcx;
      long newH = ch * gx.chExtCy / gx.gcy;

      childOff.setAttribute("x", String.valueOf(newX));
      childOff.setAttribute("y", String.valueOf(newY));
      childExt.setAttribute("cx", String.valueOf(newW));
      childExt.setAttribute("cy", String.valueOf(newH));

      // Detach from current parent and append to group's DOM.
      if (child.getParentNode() != null) {
        child.getParentNode().removeChild(child);
      }
      group.appendChild(child);
    } catch (NumberFormatException e) {
      throw new XMLParsingException("Malformed xfrm coordinates", e);
    } catch (Exception e) {
      throw new XMLParsingException("Failed to add to group", e);
    }
  }

  /**
   * Move a grouped child out to the top-level {@code spTree}, applying
   * the group's forward transform so the child's slide-space visual
   * position is preserved.
   */
  public void detachFromGroup(int childSpid) throws XMLParsingException {
    try {
      Element child = findShapeBySpid(childSpid);
      if (child == null) throw new XMLParsingException("Child SPID " + childSpid + " not found");
      Element group = (Element) child.getParentNode();
      if (group == null || !"p:grpSp".equals(group.getTagName())) {
        throw new XMLParsingException("Child SPID " + childSpid + " is not inside a group");
      }
      GroupXfrm gx = readGroupXfrm(group);
      if (gx == null) {
        throw new XMLParsingException("Parent group has no a:xfrm");
      }
      Element childXfrm = (Element) xpath.evaluate(".//a:xfrm", child, XPathConstants.NODE);
      if (childXfrm == null) {
        throw new XMLParsingException("Child SPID " + childSpid + " has no a:xfrm");
      }
      Element childOff = (Element) xpath.evaluate("./a:off", childXfrm, XPathConstants.NODE);
      Element childExt = (Element) xpath.evaluate("./a:ext", childXfrm, XPathConstants.NODE);
      long cx = Long.parseLong(childOff.getAttribute("x"));
      long cy = Long.parseLong(childOff.getAttribute("y"));
      long cw = Long.parseLong(childExt.getAttribute("cx"));
      long ch = Long.parseLong(childExt.getAttribute("cy"));

      long newX = gx.gx + (cx - gx.chOffX) * gx.gcx / gx.chExtCx;
      long newY = gx.gy + (cy - gx.chOffY) * gx.gcy / gx.chExtCy;
      long newW = cw * gx.gcx / gx.chExtCx;
      long newH = ch * gx.gcy / gx.chExtCy;

      childOff.setAttribute("x", String.valueOf(newX));
      childOff.setAttribute("y", String.valueOf(newY));
      childExt.setAttribute("cx", String.valueOf(newW));
      childExt.setAttribute("cy", String.valueOf(newH));

      // Walk up to the spTree and attach the child there.
      Element spTree = (Element) xpath.evaluate(".//p:spTree", document, XPathConstants.NODE);
      if (spTree == null) {
        throw new XMLParsingException("slide has no p:spTree");
      }
      group.removeChild(child);
      spTree.appendChild(child);
    } catch (NumberFormatException e) {
      throw new XMLParsingException("Malformed xfrm coordinates", e);
    } catch (Exception e) {
      throw new XMLParsingException("Failed to detach from group", e);
    }
  }

  /** Snapshot of a group's coordinate system for transform math. */
  private static final class GroupXfrm {
    final long gx, gy, gcx, gcy;
    final long chOffX, chOffY, chExtCx, chExtCy;
    GroupXfrm(long gx, long gy, long gcx, long gcy,
              long chOffX, long chOffY, long chExtCx, long chExtCy) {
      this.gx = gx; this.gy = gy; this.gcx = gcx; this.gcy = gcy;
      this.chOffX = chOffX; this.chOffY = chOffY;
      this.chExtCx = chExtCx; this.chExtCy = chExtCy;
    }
  }

  private GroupXfrm readGroupXfrm(Element group) throws XPathExpressionException {
    String gx = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:off/@x", group, XPathConstants.STRING);
    String gy = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:off/@y", group, XPathConstants.STRING);
    String gcx = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:ext/@cx", group, XPathConstants.STRING);
    String gcy = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:ext/@cy", group, XPathConstants.STRING);
    String chOffX = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:chOff/@x", group, XPathConstants.STRING);
    String chOffY = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:chOff/@y", group, XPathConstants.STRING);
    String chExtCx = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:chExt/@cx", group, XPathConstants.STRING);
    String chExtCy = (String) xpath.evaluate("p:grpSpPr/a:xfrm/a:chExt/@cy", group, XPathConstants.STRING);
    if (gx.isEmpty() || gcx.isEmpty() || chOffX.isEmpty() || chExtCx.isEmpty()) return null;
    long lcx = Long.parseLong(gcx), lcy = Long.parseLong(gcy);
    long lcecx = Long.parseLong(chExtCx), lcecy = Long.parseLong(chExtCy);
    if (lcx == 0 || lcy == 0 || lcecx == 0 || lcecy == 0) return null;
    return new GroupXfrm(
        Long.parseLong(gx), Long.parseLong(gy), lcx, lcy,
        Long.parseLong(chOffX), Long.parseLong(chOffY), lcecx, lcecy);
  }

  /**
   * Toggle the {@code cNvSpPr/@txBox} marker on a shape in place. A
   * value of {@code true} writes {@code txBox="1"}; {@code false}
   * removes the attribute entirely. Every other aspect of the shape
   * (geometry, style, text body, p:style) is preserved.
   */
  public void updateShapeTextBoxFlag(int spid, boolean flag) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }
      Element cNvSpPr = (Element) xpath.evaluate(".//p:cNvSpPr", shape, XPathConstants.NODE);
      if (cNvSpPr == null) {
        throw new XMLParsingException("Shape SPID " + spid + " has no cNvSpPr element");
      }
      if (flag) {
        cNvSpPr.setAttribute("txBox", "1");
      } else if (cNvSpPr.hasAttribute("txBox")) {
        cNvSpPr.removeAttribute("txBox");
      }
    } catch (Exception e) {
      throw new XMLParsingException("Failed to update textbox flag", e);
    }
  }

  /**
   * Rename a shape by setting the {@code cNvPr/@name} attribute.
   * Idempotent: if {@code newName} already matches the stored name,
   * the DOM isn't touched.
   */
  public void updateShapeName(int spid, String newName) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }
      Element cNvPr = (Element) xpath.evaluate(".//*[local-name()='cNvPr']", shape, XPathConstants.NODE);
      if (cNvPr == null) {
        throw new XMLParsingException("Shape SPID " + spid + " has no cNvPr element");
      }
      cNvPr.setAttribute("name", newName != null ? newName : "");
    } catch (Exception e) {
      throw new XMLParsingException("Failed to rename shape", e);
    }
  }

  /**
   * Remove a shape by SPID from the slide.
   */
  public SlideXMLWriter.ShapeRemovalResult removeShapeBySpid(int spid) throws XMLParsingException {
    try {
      Element shapeElement = findShapeBySpid(spid);
      if (shapeElement == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      boolean isPicture = "pic".equals(shapeElement.getLocalName());
      String relationshipId = null;

      if (isPicture) {
        try {
          relationshipId = (String) xpath.evaluate(
              com.excudo.core.utils.XMLConstants.XPATH_PICTURE_BLIP_RELATIONSHIP_ID,
              shapeElement, XPathConstants.STRING);
          if (relationshipId != null && relationshipId.trim().isEmpty()) {
            relationshipId = null;
          }
        } catch (XPathExpressionException e) {
          logger.warn("Could not extract relationship ID from picture {}: {}", spid, e.getMessage());
        }
      }

      shapeElement.getParentNode().removeChild(shapeElement);

      return new SlideXMLWriter.ShapeRemovalResult(true, isPicture, relationshipId, spid);

    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to remove shape with SPID " + spid, e);
    }
  }

  /** The shape's cNvPr id, or null. */
  private static Integer idOf(Element shape) {
    NodeList ids = shape.getElementsByTagNameNS("*", "cNvPr");
    if (ids.getLength() == 0) return null;
    try {
      return Integer.valueOf(((Element) ids.item(0)).getAttribute("id"));
    } catch (NumberFormatException e) {
      return null;
    }
  }

  /**
   * Put a captured shape element back: in place of the shape with its id
   * when that's still on the slide (undo of an edit), or at the top of the
   * slide when it isn't (undo of remove-shape).
   */
  public void restoreShape(org.w3c.dom.Element clonedElement) throws XMLParsingException {
    try {
      Element spTree = (Element) xpath.evaluate(
          "//*[local-name()='spTree']", document, XPathConstants.NODE);
      if (spTree == null) {
        throw new XMLParsingException("Cannot restore shape: spTree not found in document");
      }
      // Import the node into this document (it was cloned from a potentially different parse)
      org.w3c.dom.Node imported = document.importNode(clonedElement, true);
      // A shape that's still here is replaced where it stands, keeping its
      // place in the stack and in its group; only a removed one is appended.
      Element current = idOf(clonedElement) != null ? findShapeBySpid(idOf(clonedElement)) : null;
      if (current != null) {
        current.getParentNode().replaceChild(imported, current);
      } else {
        spTree.appendChild(imported);
      }
    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to restore shape element", e);
    }
  }

  /**
   * Inject a picture shape, allocating SPID from the SPIDManager
   * (mirror of {@link #injectConnectorShape}'s self-allocate contract).
   * Use this from the orchestrator when the caller doesn't already
   * own a SPID; pre-allocated callers (SmartContent) keep using
   * {@link #addPictureShape(int, String, String, ShapeGeometry)}.
   */
  public int injectPictureShape(String name, String relationshipId,
      ShapeGeometry geometry, int slideNumber) throws XMLParsingException {
    int spid = allocateSpid(slideNumber, "picture");
    String resolvedName = (name == null || name.isBlank()) ? "Picture " + spid : name;
    addPictureShape(spid, resolvedName, relationshipId, geometry);
    return spid;
  }

  /**
   * Add a picture shape to the slide with proper OOXML structure
   */
  public void addPictureShape(int spid, String name, String relationshipId, ShapeGeometry geometry) throws XMLParsingException {
    try {
      Element pic = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:pic");

      Element nvPicPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:nvPicPr");
      pic.appendChild(nvPicPr);

      Element cNvPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cNvPr");
      cNvPr.setAttribute("id", String.valueOf(spid));
      cNvPr.setAttribute("name", name);
      nvPicPr.appendChild(cNvPr);

      Element cNvPicPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cNvPicPr");
      nvPicPr.appendChild(cNvPicPr);

      Element picLocks = document.createElementNS(XMLConstants.DRAWING_NS, "a:picLocks");
      picLocks.setAttribute("noChangeAspect", "1");
      cNvPicPr.appendChild(picLocks);

      Element nvPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:nvPr");
      nvPicPr.appendChild(nvPr);

      Element blipFill = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:blipFill");
      pic.appendChild(blipFill);

      Element blip = document.createElementNS(XMLConstants.DRAWING_NS, "a:blip");
      blip.setAttributeNS(XMLConstants.RELATIONSHIPS_NS, "r:embed", relationshipId);
      blipFill.appendChild(blip);

      Element stretch = document.createElementNS(XMLConstants.DRAWING_NS, "a:stretch");
      blipFill.appendChild(stretch);

      Element fillRect = document.createElementNS(XMLConstants.DRAWING_NS, "a:fillRect");
      stretch.appendChild(fillRect);

      ShapeFactory factory = shapeFactoryRegistry.getFactory(SlideShape.ShapeType.RECTANGLE);
      Element spPr = factory.createShapeProperties(document, SlideShape.ShapeType.RECTANGLE, geometry);
      pic.appendChild(spPr);

      shapeTree.appendChild(pic);

    } catch (Exception e) {
      throw new XMLParsingException("Failed to create picture shape: " + e.getMessage(), e);
    }
  }

  /**
   * Update body properties (a:bodyPr) on an existing shape, optionally marking it as a textbox.
   * Creates a minimal txBody if the shape has none.
   */
  public void updateBodyProperties(int spid, BodyProperties bodyProperties, boolean textBox) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      // Find or create txBody
      Element txBody = (Element) xpath.evaluate(".//p:txBody", shape, XPathConstants.NODE);
      if (txBody == null) {
        txBody = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:txBody");
        Element newBodyPr = document.createElementNS(XMLConstants.DRAWING_NS, "a:bodyPr");
        txBody.appendChild(newBodyPr);
        Element lstStyle = document.createElementNS(XMLConstants.DRAWING_NS, "a:lstStyle");
        txBody.appendChild(lstStyle);
        Element p = document.createElementNS(XMLConstants.DRAWING_NS, "a:p");
        txBody.appendChild(p);
        shape.appendChild(txBody);
      }

      // Find or create bodyPr
      Element bodyPr = (Element) xpath.evaluate("./a:bodyPr", txBody, XPathConstants.NODE);
      if (bodyPr == null) {
        bodyPr = document.createElementNS(XMLConstants.DRAWING_NS, "a:bodyPr");
        txBody.insertBefore(bodyPr, txBody.getFirstChild());
      }

      // Only what's given changes. This used to clear bodyPr first, so
      // setting the anchor alone wiped the insets, wrap and autofit.
      if (bodyProperties.getVerticalAlignment() != null) {
        bodyPr.setAttribute("anchor", bodyProperties.getVerticalAlignment());
      }
      if (bodyProperties.getWrap() != null) {
        bodyPr.setAttribute("wrap", bodyProperties.getWrap());
      }
      if (bodyProperties.getVerticalText() != null) {
        bodyPr.setAttribute("vert", bodyProperties.getVerticalText());
      }
      if (bodyProperties.getLeftInset() != null) {
        bodyPr.setAttribute("lIns", String.valueOf(bodyProperties.getLeftInset()));
      }
      if (bodyProperties.getTopInset() != null) {
        bodyPr.setAttribute("tIns", String.valueOf(bodyProperties.getTopInset()));
      }
      if (bodyProperties.getRightInset() != null) {
        bodyPr.setAttribute("rIns", String.valueOf(bodyProperties.getRightInset()));
      }
      if (bodyProperties.getBottomInset() != null) {
        bodyPr.setAttribute("bIns", String.valueOf(bodyProperties.getBottomInset()));
      }
      if (bodyProperties.getNumColumns() != null) {
        bodyPr.setAttribute("numCol", String.valueOf(bodyProperties.getNumColumns()));
      }
      if (bodyProperties.isRtlCol()) {
        bodyPr.setAttribute("rtlCol", "1");
      }

      // Autofit child elements: the new one replaces any other, in the
      // autofit slot (after prstTxWarp, before scene3d and the rest)
      if (bodyProperties.getAutofit() != null) {
        org.w3c.dom.Node slot = null;
        for (org.w3c.dom.Node n = bodyPr.getFirstChild(); n != null; ) {
          org.w3c.dom.Node next = n.getNextSibling();
          String local = n.getLocalName();
          if ("normAutofit".equals(local) || "spAutoFit".equals(local) || "noAutofit".equals(local)) {
            bodyPr.removeChild(n);
          } else if (slot == null && n instanceof Element && !"prstTxWarp".equals(local)) {
            slot = n;
          }
          n = next;
        }
        Element autofit;
        switch (bodyProperties.getAutofit()) {
          case NORMAL:
            Element normAutofit = document.createElementNS(XMLConstants.DRAWING_NS, "a:normAutofit");
            if (bodyProperties.getFontScale() != null) {
              normAutofit.setAttribute("fontScale", String.valueOf(bodyProperties.getFontScale()));
            }
            autofit = normAutofit;
            break;
          case SHAPE:
            autofit = document.createElementNS(XMLConstants.DRAWING_NS, "a:spAutoFit");
            break;
          default:
            autofit = document.createElementNS(XMLConstants.DRAWING_NS, "a:noAutofit");
            break;
        }
        bodyPr.insertBefore(autofit, slot);
      }

      // Set textbox flag on cNvSpPr if requested
      if (textBox) {
        Element cNvSpPr = (Element) xpath.evaluate(".//p:cNvSpPr", shape, XPathConstants.NODE);
        if (cNvSpPr != null) {
          cNvSpPr.setAttribute("txBox", "1");
        }
      }

    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to update body properties", e);
    }
  }

  /**
   * Reorder a shape's z-order position within the shape tree.
   *
   * @param spid The shape SPID to reorder
   * @param operation Z-order operation: BRING_FRONT, SEND_BACK, BRING_FORWARD, SEND_BACKWARD
   */
  public void reorderShape(int spid, String operation) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      Node parent = shape.getParentNode();
      if (parent == null) {
        throw new XMLParsingException("Shape SPID " + spid + " has no parent node");
      }

      // Get ordered list of shape siblings (skip nvGrpSpPr which is always first)
      List<Node> shapeChildren = new java.util.ArrayList<>();
      NodeList children = parent.getChildNodes();
      for (int i = 0; i < children.getLength(); i++) {
        Node child = children.item(i);
        if (child.getNodeType() == Node.ELEMENT_NODE) {
          String localName = child.getLocalName();
          if ("sp".equals(localName) || "pic".equals(localName) ||
              "cxnSp".equals(localName) || "grpSp".equals(localName)) {
            shapeChildren.add(child);
          }
        }
      }

      int currentIndex = shapeChildren.indexOf(shape);
      if (currentIndex < 0) {
        throw new XMLParsingException("Shape SPID " + spid + " not found in shape tree children");
      }

      parent.removeChild(shape);
      shapeChildren.remove(currentIndex);

      int targetIndex;
      switch (operation) {
        case "BRING_FRONT":
          targetIndex = shapeChildren.size();
          break;
        case "SEND_BACK":
          targetIndex = 0;
          break;
        case "BRING_FORWARD":
          targetIndex = Math.min(currentIndex + 1, shapeChildren.size());
          break;
        case "SEND_BACKWARD":
          targetIndex = Math.max(currentIndex - 1, 0);
          break;
        default:
          throw new XMLParsingException("Unknown z-order operation: " + operation);
      }

      if (targetIndex >= shapeChildren.size()) {
        parent.appendChild(shape);
      } else {
        parent.insertBefore(shape, shapeChildren.get(targetIndex));
      }

    } catch (XMLParsingException e) {
      throw e;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to reorder shape SPID " + spid + ": " + e.getMessage(), e);
    }
  }

  // ========== CONNECTOR SHAPES ==========

  /**
   * Inject a connector shape (p:cxnSp) into the slide's shape tree.
   * Connectors use a different OOXML element than regular shapes (p:sp).
   */
  public int injectConnectorShape(String connectorType, ShapeGeometry geometry,
      String headEnd, String tailEnd, String lineColor, String lineStyle,
      Integer startSpid, Integer startIdx, Integer endSpid, Integer endIdx,
      String customPath, int slideNumber) throws XMLParsingException {
    try {
      int spid = allocateSpid(slideNumber, "connector");

      Element cxnSp = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cxnSp");

      // nvCxnSpPr
      Element nvCxnSpPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:nvCxnSpPr");

      Element cNvPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cNvPr");
      cNvPr.setAttribute("id", String.valueOf(spid));
      cNvPr.setAttribute("name", "Connector " + spid);
      nvCxnSpPr.appendChild(cNvPr);

      Element cNvCxnSpPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cNvCxnSpPr");
      if (startSpid != null) {
        Element stCxn = document.createElementNS(XMLConstants.DRAWING_NS, "a:stCxn");
        stCxn.setAttribute("id", String.valueOf(startSpid));
        stCxn.setAttribute("idx", String.valueOf(startIdx != null ? startIdx : 0));
        cNvCxnSpPr.appendChild(stCxn);
      }
      if (endSpid != null) {
        Element endCxn = document.createElementNS(XMLConstants.DRAWING_NS, "a:endCxn");
        endCxn.setAttribute("id", String.valueOf(endSpid));
        endCxn.setAttribute("idx", String.valueOf(endIdx != null ? endIdx : 0));
        cNvCxnSpPr.appendChild(endCxn);
      }
      nvCxnSpPr.appendChild(cNvCxnSpPr);

      Element nvPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:nvPr");
      nvCxnSpPr.appendChild(nvPr);

      cxnSp.appendChild(nvCxnSpPr);

      // spPr
      Element spPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:spPr");

      // Transform -- parse flip flags from customPath prefix "flip:H", "flip:V", "flip:HV"
      boolean flipH = false, flipV = false;
      String effectivePath = customPath;
      if (customPath != null && customPath.startsWith("flip:")) {
        String flipSpec = customPath.substring(5);
        int sepIdx = flipSpec.indexOf(' ');
        String flags = sepIdx >= 0 ? flipSpec.substring(0, sepIdx) : flipSpec;
        effectivePath = sepIdx >= 0 ? flipSpec.substring(sepIdx + 1).trim() : null;
        if (effectivePath != null && effectivePath.isEmpty()) effectivePath = null;
        flipH = flags.contains("H");
        flipV = flags.contains("V");
      }

      Element xfrm = document.createElementNS(XMLConstants.DRAWING_NS, "a:xfrm");
      if (geometry.getRotation() != 0) xfrm.setAttribute("rot", String.valueOf(geometry.getRotation()));
      if (flipH || geometry.isFlipH()) xfrm.setAttribute("flipH", "1");
      if (flipV || geometry.isFlipV()) xfrm.setAttribute("flipV", "1");
      Element off = document.createElementNS(XMLConstants.DRAWING_NS, "a:off");
      off.setAttribute("x", String.valueOf(geometry.getX()));
      off.setAttribute("y", String.valueOf(geometry.getY()));
      xfrm.appendChild(off);
      Element ext = document.createElementNS(XMLConstants.DRAWING_NS, "a:ext");
      boolean freeform = effectivePath != null && !effectivePath.isEmpty();
      // A freeform's path space is its box: at least 1 EMU each way (a straight run is 0 high)
      long cx = freeform ? Math.max(1, geometry.getWidth()) : geometry.getWidth();
      long cy = freeform ? Math.max(1, geometry.getHeight()) : geometry.getHeight();
      ext.setAttribute("cx", String.valueOf(cx));
      ext.setAttribute("cy", String.valueOf(cy));
      xfrm.appendChild(ext);
      spPr.appendChild(xfrm);

      // Geometry
      if (freeform) {
        spPr.appendChild(customGeometry(document, effectivePath, cx, cy));
      } else {
        Element prstGeom = document.createElementNS(XMLConstants.DRAWING_NS, "a:prstGeom");
        String geomType = mapConnectorType(connectorType);
        prstGeom.setAttribute("prst", geomType);
        Element avLst = document.createElementNS(XMLConstants.DRAWING_NS, "a:avLst");
        prstGeom.appendChild(avLst);
        spPr.appendChild(prstGeom);
      }

      // Line properties
      Element ln = document.createElementNS(XMLConstants.DRAWING_NS, "a:ln");

      if (lineColor != null && !lineColor.isEmpty()) {
        Element solidFill = document.createElementNS(XMLConstants.DRAWING_NS, "a:solidFill");
        if (isSchemeColor(lineColor)) {
          Element schemeClr = document.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
          schemeClr.setAttribute("val", lineColor);
          solidFill.appendChild(schemeClr);
        } else {
          Element srgbClr = document.createElementNS(XMLConstants.DRAWING_NS, "a:srgbClr");
          srgbClr.setAttribute("val", lineColor.startsWith("#") ? lineColor.substring(1) : lineColor);
          solidFill.appendChild(srgbClr);
        }
        ln.appendChild(solidFill);
      }

      if ("dash".equals(lineStyle)) {
        Element prstDash = document.createElementNS(XMLConstants.DRAWING_NS, "a:prstDash");
        prstDash.setAttribute("val", "dash");
        ln.appendChild(prstDash);
      }

      if (headEnd != null && !"none".equalsIgnoreCase(headEnd)) {
        Element headEndEl = document.createElementNS(XMLConstants.DRAWING_NS, "a:headEnd");
        headEndEl.setAttribute("type", headEnd);
        ln.appendChild(headEndEl);
      }

      if (tailEnd != null && !"none".equalsIgnoreCase(tailEnd)) {
        Element tailEndEl = document.createElementNS(XMLConstants.DRAWING_NS, "a:tailEnd");
        tailEndEl.setAttribute("type", tailEnd);
        ln.appendChild(tailEndEl);
      }

      if (ln.hasChildNodes()) {
        spPr.appendChild(ln);
      }

      cxnSp.appendChild(spPr);

      // Style (default connector style referencing theme)
      Element style = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:style");
      addStyleRef(style, "a:lnRef", "1", "accent1");
      addStyleRef(style, "a:fillRef", "0", "accent1");
      addStyleRef(style, "a:effectRef", "0", "accent1");
      Element fontRef = document.createElementNS(XMLConstants.DRAWING_NS, "a:fontRef");
      fontRef.setAttribute("idx", "minor");
      Element fontSchemeClr = document.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
      fontSchemeClr.setAttribute("val", "tx1");
      fontRef.appendChild(fontSchemeClr);
      style.appendChild(fontRef);
      cxnSp.appendChild(style);

      if (freeform) {
        // PowerPoint won't open a connector (p:cxnSp) with a custom path: a line
        // along a path of its own is a freeform shape, as PowerPoint writes one
        document.renameNode(cxnSp, XMLConstants.PRESENTATION_NS, "p:sp");
        document.renameNode(nvCxnSpPr, XMLConstants.PRESENTATION_NS, "p:nvSpPr");
        while (cNvCxnSpPr.getFirstChild() != null) cNvCxnSpPr.removeChild(cNvCxnSpPr.getFirstChild());
        document.renameNode(cNvCxnSpPr, XMLConstants.PRESENTATION_NS, "p:cNvSpPr");
        cNvPr.setAttribute("name", "Freeform " + spid);
      }

      shapeTree.appendChild(cxnSp);

      return spid;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to inject connector shape", e);
    }
  }

  private void addStyleRef(Element parent, String refName, String idx, String schemeClrVal) {
    Element ref = document.createElementNS(XMLConstants.DRAWING_NS, refName);
    ref.setAttribute("idx", idx);
    Element schemeClr = document.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
    schemeClr.setAttribute("val", schemeClrVal);
    ref.appendChild(schemeClr);
    parent.appendChild(ref);
  }

  private String mapConnectorType(String type) {
    if (type == null) return "line";
    switch (type.toLowerCase()) {
      case "line": return "line";
      case "straight": return "straightConnector1";
      case "elbow": return "bentConnector3";
      case "curved": return "curvedConnector3";
      default: return "line";
    }
  }

  /** An a:custGeom drawing {@code pathNotation} (M, L, C, Z with EMU points) in a box {@code width} by {@code height}. */
  public static Element customGeometry(Document document, String pathNotation, long width, long height) {
    Element custGeom = createCustomGeometry(document, pathNotation);
    Element path = (Element) custGeom.getElementsByTagNameNS(XMLConstants.DRAWING_NS, "path").item(0);
    path.setAttribute("w", String.valueOf(width));
    path.setAttribute("h", String.valueOf(height));
    return custGeom;
  }

  private static Element createCustomGeometry(Document document, String pathNotation) {
    Element custGeom = document.createElementNS(XMLConstants.DRAWING_NS, "a:custGeom");
    custGeom.appendChild(document.createElementNS(XMLConstants.DRAWING_NS, "a:avLst"));
    custGeom.appendChild(document.createElementNS(XMLConstants.DRAWING_NS, "a:gdLst"));
    custGeom.appendChild(document.createElementNS(XMLConstants.DRAWING_NS, "a:ahLst"));
    custGeom.appendChild(document.createElementNS(XMLConstants.DRAWING_NS, "a:cxnLst"));

    Element rect = document.createElementNS(XMLConstants.DRAWING_NS, "a:rect");
    rect.setAttribute("l", "0");
    rect.setAttribute("t", "0");
    rect.setAttribute("r", "0");
    rect.setAttribute("b", "0");
    custGeom.appendChild(rect);

    Element pathLst = document.createElementNS(XMLConstants.DRAWING_NS, "a:pathLst");
    Element path = document.createElementNS(XMLConstants.DRAWING_NS, "a:path");

    String[] tokens = pathNotation.trim().split("\\s+");
    int i = 0;
    while (i < tokens.length) {
      String cmd = tokens[i].toUpperCase();
      switch (cmd) {
        case "M":
          if (i + 2 < tokens.length) {
            Element moveTo = document.createElementNS(XMLConstants.DRAWING_NS, "a:moveTo");
            Element pt = document.createElementNS(XMLConstants.DRAWING_NS, "a:pt");
            pt.setAttribute("x", tokens[i + 1]);
            pt.setAttribute("y", tokens[i + 2]);
            moveTo.appendChild(pt);
            path.appendChild(moveTo);
            i += 3;
          } else i++;
          break;
        case "L":
          if (i + 2 < tokens.length) {
            Element lnTo = document.createElementNS(XMLConstants.DRAWING_NS, "a:lnTo");
            Element pt = document.createElementNS(XMLConstants.DRAWING_NS, "a:pt");
            pt.setAttribute("x", tokens[i + 1]);
            pt.setAttribute("y", tokens[i + 2]);
            lnTo.appendChild(pt);
            path.appendChild(lnTo);
            i += 3;
          } else i++;
          break;
        case "C":
          if (i + 6 < tokens.length) {
            Element cubicBezTo = document.createElementNS(XMLConstants.DRAWING_NS, "a:cubicBezTo");
            for (int j = 0; j < 3; j++) {
              Element pt = document.createElementNS(XMLConstants.DRAWING_NS, "a:pt");
              pt.setAttribute("x", tokens[i + 1 + j * 2]);
              pt.setAttribute("y", tokens[i + 2 + j * 2]);
              cubicBezTo.appendChild(pt);
            }
            path.appendChild(cubicBezTo);
            i += 7;
          } else i++;
          break;
        default:
          i++;
          break;
      }
    }

    pathLst.appendChild(path);
    custGeom.appendChild(pathLst);
    return custGeom;
  }

  /**
   * Inject a hyperlink action (a:hlinkClick) into a shape's p:cNvPr element.
   * Supports navigation actions and optional embedded sound.
   *
   * @param spid The shape SPID to target
   * @param actionType The action type (nextslide, previousslide, etc.)
   * @param soundRId Relationship ID for embedded audio (null if no sound)
   * @param soundName Display name for the sound file (null if no sound)
   */
  public void injectHyperlink(int spid, String actionType, String soundRId, String soundName) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      // Find cNvPr -- it may be under p:nvSpPr, p:nvPicPr, or p:nvCxnSpPr
      Element cNvPr = (Element) xpath.evaluate(
          ".//*[local-name()='cNvPr']", shape, XPathConstants.NODE);
      if (cNvPr == null) {
        throw new XMLParsingException("No cNvPr found for shape SPID " + spid);
      }

      // Remove existing hlinkClick if any
      NodeList existing = cNvPr.getElementsByTagNameNS(XMLConstants.DRAWING_NS, "hlinkClick");
      while (existing.getLength() > 0) {
        cNvPr.removeChild(existing.item(0));
      }

      // Build action URI
      String actionUri = mapActionType(actionType);

      // Create a:hlinkClick
      Element hlinkClick = document.createElementNS(XMLConstants.DRAWING_NS, "a:hlinkClick");
      hlinkClick.setAttributeNS(XMLConstants.RELATIONSHIPS_NS, "r:id", "");
      if (actionUri != null) {
        hlinkClick.setAttribute("action", actionUri);
      }
      hlinkClick.setAttribute("highlightClick", "1");

      // Add sound if provided
      if (soundRId != null && soundName != null) {
        Element snd = document.createElementNS(XMLConstants.DRAWING_NS, "a:snd");
        snd.setAttributeNS(XMLConstants.RELATIONSHIPS_NS, "r:embed", soundRId);
        snd.setAttribute("name", soundName.contains(".") ? soundName.substring(0, soundName.lastIndexOf('.')) : soundName);
        hlinkClick.appendChild(snd);
      }

      cNvPr.appendChild(hlinkClick);

    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to inject hyperlink on SPID " + spid, e);
    }
  }

  /**
   * Map a user-friendly action type name to the OOXML ppaction:// URI.
   */
  private String mapActionType(String actionType) {
    if (actionType == null) return null;
    switch (actionType.toLowerCase()) {
      case "nextslide": return "ppaction://hlinkshowjump?jump=nextslide";
      case "previousslide": return "ppaction://hlinkshowjump?jump=previousslide";
      case "firstslide": return "ppaction://hlinkshowjump?jump=firstslide";
      case "lastslide": return "ppaction://hlinkshowjump?jump=lastslide";
      case "lastslideviewed": return "ppaction://hlinkshowjump?jump=lastslideviewed";
      case "endshow": return "ppaction://hlinkshowjump?jump=endshow";
      case "noaction": return "ppaction://noaction";
      default: return "ppaction://hlinkshowjump?jump=" + actionType.toLowerCase();
    }
  }

  private static boolean isSchemeColor(String val) {
    return com.excudo.core.model.TextColor.isSchemeName(val);
  }

  // ========== STYLE AND FONT OPERATIONS ==========

  /**
   * Update font properties on all text runs inside a shape.
   * Creates a:rPr elements when runs do not already carry one.
   *
   * @param spid      Shape SPID to modify
   * @param fontProps Map of properties: "family" (String), "size" (int pts),
   *                  "bold" (Boolean), "italic" (Boolean), "underline" (Boolean),
   *                  "color" (String hex or scheme name)
   */
  public void updateShapeTextProperties(int spid, Map<String, Object> fontProps)
      throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      NodeList rPrNodes = (NodeList) xpath.evaluate(".//a:rPr", shape, XPathConstants.NODESET);

      if (rPrNodes.getLength() == 0) {
        NodeList runs = (NodeList) xpath.evaluate(".//a:r", shape, XPathConstants.NODESET);
        for (int i = 0; i < runs.getLength(); i++) {
          Element run = (Element) runs.item(i);
          Element rPr = document.createElementNS(XMLConstants.DRAWING_NS, "a:rPr");
          rPr.setAttribute("lang", "en-US");
          run.insertBefore(rPr, run.getFirstChild());
        }
        rPrNodes = (NodeList) xpath.evaluate(".//a:rPr", shape, XPathConstants.NODESET);
      }

      for (int i = 0; i < rPrNodes.getLength(); i++) {
        Element rPr = (Element) rPrNodes.item(i);
        applyFontPropsToRunPr(rPr, fontProps);
      }

    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to update text properties for SPID " + spid, e);
    }
  }

  private void applyFontPropsToRunPr(Element rPr, Map<String, Object> fontProps) {
    if (fontProps.containsKey("size")) {
      // A FontSize; a bare number is points, as the map has always held
      Object size = fontProps.get("size");
      com.excudo.core.model.units.FontSize fs = size instanceof com.excudo.core.model.units.FontSize f ? f
          : com.excudo.core.model.units.FontSize.points(((Number) size).doubleValue());
      rPr.setAttribute("sz", fs.toOoxml());
    }
    if (fontProps.containsKey("bold")) {
      rPr.setAttribute("b", Boolean.TRUE.equals(fontProps.get("bold")) ? "1" : "0");
    }
    if (fontProps.containsKey("italic")) {
      rPr.setAttribute("i", Boolean.TRUE.equals(fontProps.get("italic")) ? "1" : "0");
    }
    if (fontProps.containsKey("underline")) {
      rPr.setAttribute("u", Boolean.TRUE.equals(fontProps.get("underline")) ? "sng" : "none");
    }
    if (fontProps.containsKey("family")) {
      String family = (String) fontProps.get("family");
      NodeList existingLatin = rPr.getElementsByTagNameNS(XMLConstants.DRAWING_NS, "latin");
      while (existingLatin.getLength() > 0) {
        rPr.removeChild(existingLatin.item(0));
      }
      Element latin = document.createElementNS(XMLConstants.DRAWING_NS, "a:latin");
      latin.setAttribute("typeface", family);
      com.excudo.core.utils.OOXMLAttributeOrder.insertRunProperty(rPr, latin);
    }
    if (fontProps.containsKey("color")) {
      String color = (String) fontProps.get("color");
      // The new fill replaces any fill the run had, of whatever kind
      for (Node n = rPr.getFirstChild(); n != null; ) {
        Node next = n.getNextSibling();
        if (n instanceof Element e && java.util.Set.of("noFill", "solidFill", "gradFill", "blipFill",
            "pattFill", "grpFill").contains(e.getLocalName())) {
          rPr.removeChild(e);
        }
        n = next;
      }
      Element solidFill = document.createElementNS(XMLConstants.DRAWING_NS, "a:solidFill");
      if (isSchemeColor(color)) {
        Element schemeClr = document.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
        schemeClr.setAttribute("val", color);
        solidFill.appendChild(schemeClr);
      } else {
        Element srgbClr = document.createElementNS(XMLConstants.DRAWING_NS, "a:srgbClr");
        srgbClr.setAttribute("val", color.startsWith("#") ? color.substring(1) : color);
        solidFill.appendChild(srgbClr);
      }
      // In schema order: a fill after a:latin is ignored by PowerPoint
      com.excudo.core.utils.OOXMLAttributeOrder.insertRunProperty(rPr, solidFill);
    }
  }

  /**
   * Apply a ShapeStyle (fill, line, theme ref) to an existing shape in-place.
   * Delegates to ShapeStyleXMLWriter.applyStyle() which handles spPr and p:style injection.
   *
   * @param spid  Shape SPID to re-style
   * @param style ShapeStyle to apply
   */
  public void updateShapeStyle(int spid, ShapeStyle style) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }
      boolean hasText = xpath.evaluate(".//a:t", shape, XPathConstants.NODE) != null;
      ShapeStyleXMLWriter.applyStyle(document, shape, style, hasText);
    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to update style for SPID " + spid, e);
    }
  }

  /**
   * Deep-clone a shape, assign it a new SPID, offset its position, and put it on top of the
   * original's siblings. The copy of a shape in a group goes in that group: its position is
   * in the group's coordinates, and would be wrong anywhere else.
   * The new SPID is computed from the highest id already present in the document.
   *
   * @param spid    SPID of the shape to clone
   * @param offsetX Horizontal offset in EMUs applied to the clone's a:off/@x
   * @param offsetY Vertical offset in EMUs applied to the clone's a:off/@y
   * @return The newly allocated SPID for the clone
   */
  public int duplicateShape(int spid, long offsetX, long offsetY) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }

      Element clone = (Element) shape.cloneNode(true);

      int newSpid = computeNextAvailableSpidFromDocument();
      if (spidManager != null) {
        spidManager.registerSpid(newSpid, -1, "duplicated_shape");
      } else {
        nextAvailableSpid = newSpid + 1;
      }

      Element cNvPr = (Element) xpath.evaluate(".//*[local-name()='cNvPr']", clone,
          XPathConstants.NODE);
      if (cNvPr != null) {
        cNvPr.setAttribute("id", String.valueOf(newSpid));
        String existingName = cNvPr.getAttribute("name");
        cNvPr.setAttribute("name", existingName + " Copy");
      }
      // A group's members need ids of their own too: kept, they'd be the original's
      // members a second time, and anything reading the slide by id would take the
      // copy's shapes for the original's
      NodeList ids = clone.getElementsByTagNameNS("*", "cNvPr");
      int next = newSpid;
      for (int i = 0; i < ids.getLength(); i++) {
        Element member = (Element) ids.item(i);
        if (member == cNvPr) continue;
        next++;
        member.setAttribute("id", String.valueOf(next));
        if (spidManager != null) spidManager.registerSpid(next, -1, "duplicated_shape");
      }
      if (spidManager == null) nextAvailableSpid = Math.max(nextAvailableSpid, next + 1);

      Element xfrm = (Element) xpath.evaluate(".//a:xfrm", clone, XPathConstants.NODE);
      if (xfrm != null) {
        Element off = (Element) xpath.evaluate("./a:off", xfrm, XPathConstants.NODE);
        if (off != null) {
          long currentX = 0;
          long currentY = 0;
          String xAttr = off.getAttribute("x");
          String yAttr = off.getAttribute("y");
          if (!xAttr.isEmpty()) {
            try { currentX = Long.parseLong(xAttr); } catch (NumberFormatException ignored) {}
          }
          if (!yAttr.isEmpty()) {
            try { currentY = Long.parseLong(yAttr); } catch (NumberFormatException ignored) {}
          }
          off.setAttribute("x", String.valueOf(currentX + offsetX));
          off.setAttribute("y", String.valueOf(currentY + offsetY));
        }
      }

      shape.getParentNode().appendChild(clone);
      return newSpid;

    } catch (XPathExpressionException e) {
      throw new XMLParsingException("Failed to duplicate shape SPID " + spid, e);
    }
  }

  // ========== GROUP / UNGROUP OPERATIONS ==========

  /**
   * Group the specified shapes into a new p:grpSp element.
   * Computes the bounding box from all child shapes, moves them inside the group,
   * and appends the group to the shape tree.
   *
   * @param spids List of SPIDs to include in the group (must be >= 2)
   * @return The SPID allocated for the new group element
   */
  public int groupShapes(List<Integer> spids) throws XMLParsingException {
    try {
      List<Element> shapes = new java.util.ArrayList<>();
      for (int spid : spids) {
        Element shape = findShapeBySpid(spid);
        if (shape == null) {
          throw new XMLParsingException("Shape with SPID " + spid + " not found");
        }
        shapes.add(shape);
      }
      // Back to front, as they're stacked: they keep that order inside the group
      shapes.sort((a, b) -> a == b ? 0
          : (a.compareDocumentPosition(b) & Node.DOCUMENT_POSITION_FOLLOWING) != 0 ? -1 : 1);

      long minX = Long.MAX_VALUE, minY = Long.MAX_VALUE;
      long maxX = Long.MIN_VALUE, maxY = Long.MIN_VALUE;
      for (Element shape : shapes) {
        Element xfrm = (Element) xpath.evaluate(".//a:xfrm", shape, XPathConstants.NODE);
        if (xfrm != null) {
          Element off = (Element) xpath.evaluate("./a:off", xfrm, XPathConstants.NODE);
          Element ext = (Element) xpath.evaluate("./a:ext", xfrm, XPathConstants.NODE);
          if (off != null && ext != null) {
            long x = Long.parseLong(off.getAttribute("x"));
            long y = Long.parseLong(off.getAttribute("y"));
            long cx = Long.parseLong(ext.getAttribute("cx"));
            long cy = Long.parseLong(ext.getAttribute("cy"));
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            maxX = Math.max(maxX, x + cx);
            maxY = Math.max(maxY, y + cy);
          }
        }
      }
      if (minX == Long.MAX_VALUE) { minX = 0; minY = 0; maxX = 0; maxY = 0; }

      int groupSpid = computeNextAvailableSpidFromDocument();
      if (spidManager != null) {
        spidManager.registerSpid(groupSpid, -1, "group_shape");
      }

      Element grpSp = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:grpSp");

      Element nvGrpSpPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:nvGrpSpPr");
      Element cNvPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cNvPr");
      cNvPr.setAttribute("id", String.valueOf(groupSpid));
      cNvPr.setAttribute("name", "Group " + groupSpid);
      nvGrpSpPr.appendChild(cNvPr);
      Element cNvGrpSpPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:cNvGrpSpPr");
      nvGrpSpPr.appendChild(cNvGrpSpPr);
      Element nvPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:nvPr");
      nvGrpSpPr.appendChild(nvPr);
      grpSp.appendChild(nvGrpSpPr);

      Element grpSpPr = document.createElementNS(XMLConstants.PRESENTATION_NS, "p:grpSpPr");
      Element xfrmEl = document.createElementNS(XMLConstants.DRAWING_NS, "a:xfrm");
      Element grpOff = document.createElementNS(XMLConstants.DRAWING_NS, "a:off");
      grpOff.setAttribute("x", String.valueOf(minX));
      grpOff.setAttribute("y", String.valueOf(minY));
      xfrmEl.appendChild(grpOff);
      Element grpExt = document.createElementNS(XMLConstants.DRAWING_NS, "a:ext");
      grpExt.setAttribute("cx", String.valueOf(maxX - minX));
      grpExt.setAttribute("cy", String.valueOf(maxY - minY));
      xfrmEl.appendChild(grpExt);
      Element chOff = document.createElementNS(XMLConstants.DRAWING_NS, "a:chOff");
      chOff.setAttribute("x", String.valueOf(minX));
      chOff.setAttribute("y", String.valueOf(minY));
      xfrmEl.appendChild(chOff);
      Element chExt = document.createElementNS(XMLConstants.DRAWING_NS, "a:chExt");
      chExt.setAttribute("cx", String.valueOf(maxX - minX));
      chExt.setAttribute("cy", String.valueOf(maxY - minY));
      xfrmEl.appendChild(chExt);
      grpSpPr.appendChild(xfrmEl);
      grpSp.appendChild(grpSpPr);

      // The group stands where its front member stood, as PowerPoint puts it, so
      // what was in front of them all still is. Members of different groups make
      // a group on the slide itself
      Node place = shapes.get(shapes.size() - 1);
      Node home = place.getParentNode();
      if (!shapes.stream().allMatch(e -> e.getParentNode() == home)) {
        while (place.getParentNode() != shapeTree) place = place.getParentNode();
      }
      place.getParentNode().insertBefore(grpSp, place.getNextSibling());
      for (Element shape : shapes) grpSp.appendChild(shape);
      logger.info("Grouped {} shapes into group SPID {}", shapes.size(), groupSpid);
      return groupSpid;

    } catch (XMLParsingException e) {
      throw e;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to group shapes", e);
    }
  }

  /**
   * Dissolve a p:grpSp group shape, promoting all child shapes back into the spTree.
   *
   * @param groupSpid SPID of the p:grpSp element to dissolve
   * @return List of child SPIDs that were promoted out of the group
   */
  public List<Integer> ungroupShape(int groupSpid) throws XMLParsingException {
    try {
      Element grpSp = findShapeBySpid(groupSpid);
      if (grpSp == null) {
        throw new XMLParsingException("Group shape with SPID " + groupSpid + " not found");
      }
      if (!"grpSp".equals(grpSp.getLocalName())) {
        throw new XMLParsingException("Shape SPID " + groupSpid + " is not a group shape (found: " + grpSp.getLocalName() + ")");
      }

      List<Integer> childSpids = new java.util.ArrayList<>();
      List<Element> children = new java.util.ArrayList<>();
      NodeList childNodes = grpSp.getChildNodes();
      for (int i = 0; i < childNodes.getLength(); i++) {
        Node child = childNodes.item(i);
        if (child.getNodeType() == Node.ELEMENT_NODE) {
          String localName = child.getLocalName();
          if ("sp".equals(localName) || "pic".equals(localName) ||
              "cxnSp".equals(localName) || "grpSp".equals(localName)) {
            children.add((Element) child);
            Element childCNvPr = (Element) xpath.evaluate(
                ".//*[local-name()='cNvPr']", child, XPathConstants.NODE);
            if (childCNvPr != null) {
              try {
                childSpids.add(Integer.parseInt(childCNvPr.getAttribute("id")));
              } catch (NumberFormatException ignored) {}
            }
          }
        }
      }

      Node parent = grpSp.getParentNode();
      for (Element child : children) {
        grpSp.removeChild(child);
        parent.insertBefore(child, grpSp);
      }
      parent.removeChild(grpSp);

      logger.info("Ungrouped SPID {} into {} child shapes", groupSpid, childSpids.size());
      return childSpids;

    } catch (XMLParsingException e) {
      throw e;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to ungroup shape SPID " + groupSpid, e);
    }
  }

  // ========== COPY STYLE OPERATIONS ==========

  /**
   * Extract the shape properties element (p:spPr) of the given shape as a deep clone.
   * Returns null if the shape has no spPr.
   *
   * @param spid SPID of the source shape
   * @return Cloned spPr element, or null if not found
   */
  public Element extractShapeStyle(int spid) throws XMLParsingException {
    try {
      Element shape = findShapeBySpid(spid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + spid + " not found");
      }
      Element spPr = (Element) xpath.evaluate("./p:spPr", shape, XPathConstants.NODE);
      if (spPr == null) {
        spPr = (Element) xpath.evaluate("./a:spPr", shape, XPathConstants.NODE);
      }
      return spPr != null ? (Element) spPr.cloneNode(true) : null;
    } catch (XMLParsingException e) {
      throw e;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to extract style from SPID " + spid, e);
    }
  }

  /**
   * Apply a previously extracted spPr style element to the target shape.
   * The target shape's existing geometry (a:xfrm) is preserved.
   *
   * @param targetSpid   SPID of the shape to restyle
   * @param styleElement Cloned spPr element from the source shape
   */
  public void applyShapeStyle(int targetSpid, Element styleElement) throws XMLParsingException {
    if (styleElement == null) return;
    try {
      Element shape = findShapeBySpid(targetSpid);
      if (shape == null) {
        throw new XMLParsingException("Shape with SPID " + targetSpid + " not found");
      }

      Element existingSpPr = (Element) xpath.evaluate("./p:spPr", shape, XPathConstants.NODE);
      if (existingSpPr == null) {
        existingSpPr = (Element) xpath.evaluate("./a:spPr", shape, XPathConstants.NODE);
      }

      Element existingXfrm = null;
      if (existingSpPr != null) {
        existingXfrm = (Element) xpath.evaluate("./a:xfrm", existingSpPr, XPathConstants.NODE);
        if (existingXfrm != null) {
          existingXfrm = (Element) existingXfrm.cloneNode(true);
        }
      }

      Element imported = (Element) document.importNode(styleElement, true);

      if (existingSpPr != null) {
        shape.replaceChild(imported, existingSpPr);
      } else {
        shape.appendChild(imported);
      }

      if (existingXfrm != null) {
        Element newXfrm = (Element) xpath.evaluate("./a:xfrm", imported, XPathConstants.NODE);
        Element importedXfrm = (Element) document.importNode(existingXfrm, true);
        if (newXfrm != null) {
          imported.replaceChild(importedXfrm, newXfrm);
        } else {
          imported.insertBefore(importedXfrm, imported.getFirstChild());
        }
      }

    } catch (XMLParsingException e) {
      throw e;
    } catch (Exception e) {
      throw new XMLParsingException("Failed to apply style to SPID " + targetSpid, e);
    }
  }

  /**
   * Copy the visual style (spPr) from one shape to a list of target shapes.
   * The position and size of each target are preserved.
   *
   * @param sourceSpid  Source shape SPID
   * @param targetSpids List of target shape SPIDs
   */
  public void copyShapeStyle(int sourceSpid, List<Integer> targetSpids) throws XMLParsingException {
    Element styleElement = extractShapeStyle(sourceSpid);
    for (int targetSpid : targetSpids) {
      applyShapeStyle(targetSpid, styleElement != null ? (Element) styleElement.cloneNode(true) : null);
    }
    logger.info("Copied style from SPID {} to {} shapes", sourceSpid, targetSpids.size());
  }

  // ========== PRIVATE HELPERS ==========

  public Element findShapeBySpid(int spid) throws XPathExpressionException {
    // Search all shape types: p:sp, p:pic, p:cxnSp, p:grpSp
    String xpathExpression = String.format(
        com.excudo.core.utils.XMLConstants.XPATH_SHAPE_OR_PICTURE_BY_SPID_TEMPLATE,
        spid, spid);
    Element result = (Element) xpath.evaluate(xpathExpression, document, XPathConstants.NODE);
    if (result != null) return result;
    // Fallback: connector shapes
    String cxnXpath = String.format("//p:cxnSp[p:nvCxnSpPr/p:cNvPr/@id='%d']", spid);
    result = (Element) xpath.evaluate(cxnXpath, document, XPathConstants.NODE);
    if (result != null) return result;
    // Fallback: group shapes
    String grpXpath = String.format("//p:grpSp[p:nvGrpSpPr/p:cNvPr/@id='%d']", spid);
    return (Element) xpath.evaluate(grpXpath, document, XPathConstants.NODE);
  }

  /** The next id for a shape added to this slide; see {@link SPIDManager#nextSpidOnSlide}. */
  private int computeNextAvailableSpidFromDocument() {
    return SPIDManager.nextSpidOnSlide(document);
  }

  private int allocateSpid(int slideNumber, String kind) {
    if (spidManager != null) return spidManager.allocateSpidOnSlide(document, slideNumber, kind);
    int spid = SPIDManager.nextSpidOnSlide(document);
    nextAvailableSpid = spid + 1;
    return spid;
  }

  private int calculateNextSpid() throws XPathExpressionException {
    NodeList spids = (NodeList) xpath.evaluate("//p:cNvPr/@id", document, XPathConstants.NODESET);
    int maxSpid = 0;

    for (int i = 0; i < spids.getLength(); i++) {
      String spidStr = spids.item(i).getTextContent();
      try {
        int spidVal = Integer.parseInt(spidStr);
        maxSpid = Math.max(maxSpid, spidVal);
      } catch (NumberFormatException e) {
        // Skip non-numeric SPIDs
      }
    }

    return maxSpid + 1;
  }

  private void updateShapeTransform(Element shape, ShapeGeometry geometry) throws XPathExpressionException {
    Element xfrm = (Element) xpath.evaluate(".//a:xfrm", shape, XPathConstants.NODE);
    if (xfrm == null) return;

    Element off = (Element) xpath.evaluate("./a:off", xfrm, XPathConstants.NODE);
    if (off != null) {
      off.setAttribute("x", String.valueOf(geometry.getX()));
      off.setAttribute("y", String.valueOf(geometry.getY()));
    }

    Element ext = (Element) xpath.evaluate("./a:ext", xfrm, XPathConstants.NODE);
    if (ext != null) {
      ext.setAttribute("cx", String.valueOf(geometry.getWidth()));
      ext.setAttribute("cy", String.valueOf(geometry.getHeight()));
    }

    // Rotation: write a:rot when the new geometry's rotation differs
    // from the value currently stored on xfrm. The zero case drops the
    // attribute entirely (canonical OOXML form for unrotated shapes).
    int newRot = geometry.getRotation();
    int currentRot = xfrm.hasAttribute("rot")
        ? parseIntOrZero(xfrm.getAttribute("rot"))
        : 0;
    if (newRot != currentRot) {
      if (newRot == 0) {
        xfrm.removeAttribute("rot");
      } else {
        xfrm.setAttribute("rot", String.valueOf(newRot));
      }
    }

    // GROUP shapes: update a:off + a:ext ONLY; leave a:chOff + a:chExt
    // at their original values so OOXML's render pipeline naturally
    // scales children.
    //
    // The old behavior synced chOff -> off and chExt -> ext, which
    // neutralized both the move and the resize: the render formula
    //   slideSpace = off + (childOff - chOff) * (ext / chExt)
    // collapses to childOff whenever chOff==off and chExt==ext, so
    // children stayed pinned at their stored slide-space coordinates
    // regardless of what happened to the group. On resize this was the
    // silent no-op surfaced in beta testing; on move it was latent.
    //
    // With chOff/chExt preserved, the ratio ext/chExt becomes the scale
    // factor applied uniformly to every child's relative position and
    // size. Halving ext halves children's visible sizes AND their gaps
    // within the group -- the canonical proportional-scale semantics.
    //
    // Rotation (a:rot) on the group is untouched; OOXML applies scale
    // in child-space then rotates in slide-space, which is exactly
    // scale-then-rotate composition. Non-uniform scale (sx != sy) is
    // honored in the group's own axes, preserving compositional intent.
  }

  private void addTextToShape(Element shape, String text) {
    boolean isPlaceholder = isPlaceholderShape(shape);
    Element txBody = TextBodyXMLWriter.write(document,
        TextBody.fromPlainText(text, isPlaceholder, isSubtitle(shape)));
    shape.appendChild(txBody);
  }

  /** Give a paragraph a:buNone, replacing any bullet it names, at margin 0. */
  private void switchOffBullet(Element paragraph) {
    String a = "http://schemas.openxmlformats.org/drawingml/2006/main";
    Element pPr = null;
    for (org.w3c.dom.Node n = paragraph.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && "pPr".equals(e.getLocalName())) { pPr = e; break; }
    }
    if (pPr == null) {
      pPr = document.createElementNS(a, "a:pPr");
      paragraph.insertBefore(pPr, paragraph.getFirstChild());
    }
    Element before = null;
    for (org.w3c.dom.Node n = pPr.getFirstChild(); n != null; ) {
      org.w3c.dom.Node next = n.getNextSibling();
      if (n instanceof Element e) {
        String local = e.getLocalName();
        if (java.util.Set.of("buNone", "buAutoNum", "buChar", "buBlip").contains(local)) {
          pPr.removeChild(e);
        } else if (before == null && java.util.Set.of("tabLst", "defRPr", "extLst").contains(local)) {
          before = e;
        }
      }
      n = next;
    }
    pPr.insertBefore(document.createElementNS(a, "a:buNone"), before);
    pPr.setAttribute("marL", "0");
    pPr.setAttribute("indent", "0");
  }

  private boolean isSubtitle(Element shape) {
    try {
      return xpath.evaluate(".//p:ph[@type='subTitle']", shape, XPathConstants.NODE) != null;
    } catch (Exception e) {
      return false;
    }
  }

  private boolean isPlaceholderShape(Element shape) {
    try {
      return xpath.evaluate(".//p:ph", shape, XPathConstants.NODE) != null;
    } catch (Exception e) {
      return false;
    }
  }

  private static int parseIntOrZero(String s) {
    if (s == null || s.isEmpty()) return 0;
    try { return Integer.parseInt(s.trim()); } catch (NumberFormatException e) { return 0; }
  }

}
