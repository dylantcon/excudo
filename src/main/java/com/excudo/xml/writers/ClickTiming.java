package com.excudo.xml.writers;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

/**
 * When the effects of one click start.
 *
 * <p>A click is a row of blocks. PowerPoint starts each block when the one
 * before it has ended, and writes that time, counted from the click, as the
 * block's delay: an after-previous effect opens a block, and the with-previous
 * effects following it are in there with it. The times are plain numbers in
 * the file, so they have to be worked out again whenever an effect in the
 * click is added, changed or removed.
 */
final class ClickTiming {

  private ClickTiming() {}

  /** Put the click's effects in the blocks they belong to, and set when each block starts. */
  static void settle(Element clickPar) {
    Element list = child(child(clickPar, "cTn"), "childTnLst");
    if (list == null) return;
    Element before = null;
    long start = 0;
    for (Element block : children(list, "par")) {
      Element effects = child(child(block, "cTn"), "childTnLst");
      if (effects == null) continue;
      // One led by a with-previous effect (the after-previous one it was with
      // has gone, or it was never put there) is part of the block before
      Element lead = child(child(effects, "par"), "cTn");
      if (before != null && lead != null && "withEffect".equals(lead.getAttribute("nodeType"))) {
        while (effects.getFirstChild() != null) before.appendChild(effects.getFirstChild());
        list.removeChild(block);
        continue;
      }
      before = effects;
    }
    for (Element block : children(list, "par")) {
      Element cTn = child(block, "cTn");
      Element cond = child(child(cTn, "stCondLst"), "cond");
      Element effects = child(cTn, "childTnLst");
      if (cond == null || effects == null) continue;
      cond.setAttribute("delay", Long.toString(start));
      long longest = 0;
      for (Element effect : children(effects, "par")) longest = Math.max(longest, end(child(effect, "cTn")));
      start += longest;
    }
  }

  /** How long after its block starts an effect ends, in milliseconds. */
  private static long end(Element cTn) {
    if (cTn == null) return 0;
    long delay = number(child(child(cTn, "stCondLst"), "cond"), "delay");
    long once = number(cTn, "dur");
    for (Node n = child(cTn, "childTnLst") == null ? null : child(cTn, "childTnLst").getFirstChild(); n != null; n = n.getNextSibling()) {
      if (!(n instanceof Element behaviour)) continue;
      Element inner = first(behaviour, "cTn");
      // A set that shows or hides is an instant, though it's written as 1 ms
      boolean instant = "set".equals(behaviour.getLocalName()) && number(inner, "dur") <= 1;
      once = Math.max(once, instant ? Math.max(0, end(inner) - 1) : end(inner));
    }
    // Played by letter or word, PowerPoint does count an instant effect's 1 ms
    if (once == 0 && child(cTn, "iterate") != null) once = 1;
    once += spread(cTn, once);
    if ("1".equals(cTn.getAttribute("autoRev")) || "true".equals(cTn.getAttribute("autoRev"))) once *= 2;
    if (cTn.hasAttribute("repeatDur") && number(cTn, "repeatDur") > 0) {
      once = number(cTn, "repeatDur");
    } else if (number(cTn, "repeatCount") > 0) {
      once = once * number(cTn, "repeatCount") / 1000;
    } // one repeating until the slide ends has no end: what follows comes after its first round
    return delay + once;
  }

  /** For text played by letter or word: how long after the first one the last one starts. */
  private static long spread(Element cTn, long once) {
    Element iterate = child(cTn, "iterate");
    if (iterate == null) return 0;
    Element target = first(cTn, "spTgt");
    String text = target == null ? "" : text(target);
    int parts = "lt".equals(iterate.getAttribute("type")) ? text.replaceAll("\\s+", "").length()
        : "wd".equals(iterate.getAttribute("type")) && !text.isBlank() ? text.trim().split("\\s+").length : 1;
    Element apart = child(iterate, "tmAbs");
    double gap = apart != null ? number(apart, "val") : once * number(child(iterate, "tmPct"), "val") / 100000.0;
    return Math.round(Math.max(0, parts - 1) * gap);
  }

  /** The text an effect plays: its shape's, or the paragraphs of it the target names. */
  private static String text(Element target) {
    Element range = first(target, "pRg");
    NodeList names = target.getOwnerDocument().getElementsByTagNameNS("*", "cNvPr");
    for (int i = 0; i < names.getLength(); i++) {
      Element name = (Element) names.item(i);
      if (!name.getAttribute("id").equals(target.getAttribute("spid"))) continue;
      Element body = child((Element) name.getParentNode().getParentNode(), "txBody");
      if (body == null) return "";
      StringBuilder out = new StringBuilder();
      List<Element> paragraphs = children(body, "p");
      for (int p = 0; p < paragraphs.size(); p++) {
        if (range != null && (p < number(range, "st") || p > number(range, "end"))) continue;
        NodeList runs = paragraphs.get(p).getElementsByTagNameNS("*", "t");
        for (int r = 0; r < runs.getLength(); r++) out.append(runs.item(r).getTextContent());
        out.append('\n');
      }
      return out.toString();
    }
    return "";
  }

  /** The attribute as a number, or 0 when it's missing or a word such as "indefinite". */
  private static long number(Element e, String attribute) {
    String v = e == null ? "" : e.getAttribute(attribute);
    return v.matches("\\d{1,15}") ? Long.parseLong(v) : 0;
  }

  private static Element child(Element parent, String name) {
    if (parent == null) return null;
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && name.equals(e.getLocalName())) return e;
    }
    return null;
  }

  private static List<Element> children(Element parent, String name) {
    List<Element> out = new ArrayList<>();
    for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
      if (n instanceof Element e && name.equals(e.getLocalName())) out.add(e);
    }
    return out;
  }

  private static Element first(Element under, String name) {
    return (Element) under.getElementsByTagNameNS("*", name).item(0);
  }
}
