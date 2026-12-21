package com.excudo.xml.writers.animations;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import com.excudo.core.model.AnimationType;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.ShapeGeometry;

import java.util.ArrayList;
import java.util.List;

/**
 * Factory for emphasis animations that use p:animEffect and/or p:animScale patterns.
 * Handles TRANSPARENCY and PULSE, which use fundamentally different OOXML structures
 * from the p:animClr-based emphasis animations in ColorAnimationFactory.
 *
 * TRANSPARENCY (oracle slide 115, presetID=9, presetClass=emph):
 *   p:set[style.opacity = "0.75", dur=indefinite]
 *   p:animEffect[filter="image", prLst="opacity: 0.75", rctx="IE" on cBhvr, dur=indefinite]
 *   Outer cTn has no fill attribute.
 *   Given a duration it is one p:anim easing style.opacity, held: see createTransparencyElements.
 *
 * PULSE (oracle slide 89, presetID=26, presetClass=emph):
 *   p:animEffect[transition="out", filter="fade", tmFilter="0, 0; .2, .5; .8, .5; 1, 0"]
 *   p:animScale[autoRev="1", by x=105000 y=105000]
 *   Outer cTn has fill="hold".
 *
 * OOXML Pattern: p:set + p:animEffect (or) p:animEffect + p:animScale
 */
public class EmphasisEffectFactory extends AbstractAnimationFactory {

    private static final AnimationType[] SUPPORTED_ANIMATIONS = {
        AnimationType.TRANSPARENCY,
        AnimationType.PULSE
    };

    @Override
    public List<Element> createAnimationElements(Document document, AnimationBinding binding, ShapeGeometry geometry) {
        List<Element> elements = new ArrayList<>();

        AnimationType type = binding.getAnimationType();
        if (type == AnimationType.TRANSPARENCY) {
            createTransparencyElements(document, binding, elements);
        } else if (type == AnimationType.PULSE) {
            createPulseElements(document, binding, elements);
        }

        return elements;
    }

    /**
     * Create TRANSPARENCY emphasis elements.
     *
     * <p>Without a duration, PowerPoint's own: p:set (style.opacity) + p:animEffect
     * (filter="image", prLst, rctx="IE"), both dur="indefinite". The shape goes
     * see-through at once and stays so for the rest of the slide.
     *
     * <p>PowerPoint's own with a duration is see-through for that long and then
     * solid again, which is no use for dimming. So a duration here is the time
     * the shape takes to get there: one p:anim easing style.opacity to its value,
     * held. It has an end value and no start, so it goes from whatever the shape
     * is at (a start of solid makes a shape that's already dim flash first).
     */
    private void createTransparencyElements(Document document, AnimationBinding binding, List<Element> elements) {
        // effectParams carry transparency (PowerPoint's 25/50/75/100% menu);
        // OOXML stores the resulting opacity. Default 25% -> opacity 0.75.
        String opacity = toOoxmlOpacity(binding.getEffectParam(AnimationBinding.PARAM_TRANSPARENCY));
        String easeMs = easeMs(binding);
        if (easeMs != null) {
            elements.add(easedOpacity(document, opacityBehaviour(document,
                createCommonBehavior(document, binding, "0", easeMs)), opacity));
            return;
        }

        // 1. p:set for style.opacity
        Element set = document.createElementNS(PRESENTATION_NS, "p:set");
        set.appendChild(opacityBehaviour(document, createCommonBehaviorForSet(document, binding, "0", AT_ONCE)));

        Element to = document.createElementNS(PRESENTATION_NS, "p:to");
        set.appendChild(to);
        Element strVal = document.createElementNS(PRESENTATION_NS, "p:strVal");
        strVal.setAttribute("val", opacity);
        to.appendChild(strVal);

        elements.add(set);

        // 2. p:animEffect with filter="image" and prLst
        Element animEffect = document.createElementNS(PRESENTATION_NS, "p:animEffect");
        animEffect.setAttribute("filter", "image");
        animEffect.setAttribute("prLst", "opacity: " + opacity);

        Element effectCBhvr = createCommonBehaviorNoFill(document, binding, "0", AT_ONCE);
        effectCBhvr.setAttribute("rctx", "IE");
        animEffect.appendChild(effectCBhvr);

        elements.add(animEffect);
    }

    /** A transparency's duration when it changes at once, as PowerPoint writes it. */
    public static final String AT_ONCE = "indefinite";

    /** The time a transparency takes to get to its opacity, or null when it's to change at once. */
    private static String easeMs(AnimationBinding binding) {
        String ms = binding.getDuration();
        return ms != null && ms.matches("[1-9]\\d*") ? ms : null;
    }

    private static final String OPACITY = "style.opacity";

    /** Point a p:cBhvr at the shape's opacity. */
    private static Element opacityBehaviour(Document document, Element cBhvr) {
        Element attrNameLst = document.createElementNS(PRESENTATION_NS, "p:attrNameLst");
        Element attrName = document.createElementNS(PRESENTATION_NS, "p:attrName");
        attrName.setTextContent(OPACITY);
        attrNameLst.appendChild(attrName);
        cBhvr.appendChild(attrNameLst);
        return cBhvr;
    }

    /** A p:anim that takes the opacity to a value over its behaviour's duration, from wherever it is. */
    private static Element easedOpacity(Document document, Element opacityBehaviour, String opacity) {
        Element anim = document.createElementNS(PRESENTATION_NS, "p:anim");
        anim.setAttribute("to", opacity);
        anim.setAttribute("calcmode", "lin");
        anim.setAttribute("valueType", "num");
        anim.appendChild(opacityBehaviour);
        return anim;
    }

    /** The part of an effect that sets the opacity, a p:set or a p:anim, or null if it has none. */
    private static Element opacityChange(Element effect) {
        for (String kind : new String[] {"set", "anim"}) {
            org.w3c.dom.NodeList all = effect.getElementsByTagNameNS(PRESENTATION_NS, kind);
            for (int i = 0; i < all.getLength(); i++) {
                Element attribute = com.excudo.core.utils.Dom.descendant((Element) all.item(i), "attrName");
                if (attribute != null && OPACITY.equals(attribute.getTextContent().trim())) return (Element) all.item(i);
            }
        }
        return null;
    }

    /** The opacity an effect leaves its shape at ("0.25"), or null if it doesn't change it. */
    public static String opacityOf(Element effect) {
        Element change = opacityChange(effect);
        if (change == null) return null;
        if (change.hasAttribute("to")) return change.getAttribute("to");
        Element value = com.excudo.core.utils.Dom.descendant(change, "strVal");
        return value == null ? null : value.getAttribute("val");
    }

    /** Change the opacity a transparency effect goes to. False if the effect isn't one. */
    public static boolean setOpacity(Element effect, String opacity) {
        Element change = opacityChange(effect);
        if (change == null) return false;
        if (change.hasAttribute("to")) {
            change.setAttribute("to", opacity);
            return true;
        }
        Element value = com.excudo.core.utils.Dom.descendant(change, "strVal");
        if (value == null) return false;
        value.setAttribute("val", opacity);
        org.w3c.dom.NodeList effects = effect.getElementsByTagNameNS(PRESENTATION_NS, "animEffect");
        for (int i = 0; i < effects.getLength(); i++) {
            Element image = (Element) effects.item(i);
            if ("image".equals(image.getAttribute("filter"))) image.setAttribute("prLst", "opacity: " + opacity);
        }
        return true;
    }

    /**
     * Give a transparency effect a time to get to its opacity. One that changes
     * at once is rewritten as the ease; one that eases already just takes the time.
     * False if the effect isn't a transparency.
     */
    public static boolean setEase(Element effect, String ms) {
        Element change = opacityChange(effect);
        if (change == null) return false;
        Element cBhvr = com.excudo.core.utils.Dom.child(change, "cBhvr");
        Element cTn = cBhvr == null ? null : com.excudo.core.utils.Dom.child(cBhvr, "cTn");
        if (cTn == null) return false;
        if ("set".equals(change.getLocalName())) {
            String opacity = opacityOf(effect);
            Element behaviours = (Element) change.getParentNode();
            while (behaviours.getFirstChild() != null) behaviours.removeChild(behaviours.getFirstChild());
            while (cTn.getFirstChild() != null) cTn.removeChild(cTn.getFirstChild());
            behaviours.appendChild(easedOpacity(effect.getOwnerDocument(), cBhvr, opacity));
        }
        cTn.setAttribute("dur", ms);
        cTn.setAttribute("fill", "hold");
        effect.setAttribute("fill", "hold");
        return true;
    }

    /** Transparency percentage (null = default 25) to the OOXML opacity string. */
    static String toOoxmlOpacity(String transparencyParam) {
        int transparencyPct = 25;
        if (transparencyParam != null) {
            try { transparencyPct = Integer.parseInt(transparencyParam.trim()); } catch (NumberFormatException ignored) {}
        }
        transparencyPct = Math.max(0, Math.min(100, transparencyPct));
        return formatOpacity(100 - transparencyPct);
    }

    /** Opacity percent as an OOXML opacity string: 75 -> "0.75", 50 -> "0.50". */
    public static String formatOpacity(int opacityPct) {
        return String.format(java.util.Locale.ROOT, "%.2f", opacityPct / 100.0);
    }

    /**
     * Create PULSE emphasis elements.
     * Oracle: p:animEffect (fade + tmFilter) + p:animScale (autoRev, by 105000x105000)
     */
    private void createPulseElements(Document document, AnimationBinding binding, List<Element> elements) {
        String duration = binding.getDuration();

        // 1. p:animEffect with transition="out", filter="fade", and timing filter
        Element animEffect = document.createElementNS(PRESENTATION_NS, "p:animEffect");
        animEffect.setAttribute("transition", "out");
        animEffect.setAttribute("filter", "fade");

        Element effectCBhvr = createCommonBehaviorNoFill(document, binding, "0", duration);
        animEffect.appendChild(effectCBhvr);

        // Set tmFilter on inner cTn for the opacity pulse curve
        Element effectCTn = (Element) effectCBhvr.getFirstChild();
        effectCTn.setAttribute("tmFilter", "0, 0; .2, .5; .8, .5; 1, 0");

        elements.add(animEffect);

        // 2. p:animScale with autoRev for size pulse (105% scale bounce)
        Element animScale = document.createElementNS(PRESENTATION_NS, "p:animScale");

        // Half duration since autoRev doubles the effective time
        String halfDuration = calculateHalfDuration(duration);
        Element scaleCBhvr = createCommonBehavior(document, binding, "0", halfDuration);
        animScale.appendChild(scaleCBhvr);

        // Set autoRev and fill=hold on inner cTn
        Element scaleCTn = (Element) scaleCBhvr.getFirstChild();
        scaleCTn.setAttribute("autoRev", "1");
        scaleCTn.setAttribute("fill", "hold");

        // Read scalePercent from effectParams, default 105
        int scalePct = 105;
        String scaleParam = binding.getEffectParam(AnimationBinding.PARAM_SCALE_PERCENT);
        if (scaleParam != null) {
            try { scalePct = Integer.parseInt(scaleParam); } catch (NumberFormatException ignored) {}
        }
        String scaleVal = com.excudo.core.model.units.Percent.of(scalePct).toOoxml();

        Element by = document.createElementNS(PRESENTATION_NS, "p:by");
        by.setAttribute("x", scaleVal);
        by.setAttribute("y", scaleVal);
        animScale.appendChild(by);

        elements.add(animScale);
    }

    @Override
    public AnimationType[] getSupportedAnimationTypes() {
        return SUPPORTED_ANIMATIONS.clone();
    }

    /**
     * The outer node's fill:
     * - TRANSPARENCY as PowerPoint writes it: none (oracle slides 115-118)
     * - TRANSPARENCY eased over a time: fill="hold", or the shape is solid again when the time is up
     * - PULSE: fill="hold" (oracle slide 89) -- default from parent
     */
    @Override
    protected String getOuterFill(AnimationBinding binding) {
        if (binding.getAnimationType() == AnimationType.TRANSPARENCY && easeMs(binding) == null) {
            return null;
        }
        return super.getOuterFill(binding);
    }

    @Override
    public String getOoxmlPattern() {
        return "p:animEffect + p:animScale (or) p:set + p:animEffect";
    }

    @Override
    public boolean supportsAnimationType(AnimationType animationType) {
        return switch (animationType) {
            case TRANSPARENCY, PULSE -> true;
            default -> false;
        };
    }
}
