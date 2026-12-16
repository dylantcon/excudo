package com.excudo.core.commands.mutating.theme;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Change one colour or font of the open deck's theme, in memory: the theme
 * part its slide masters use. Every slide drawn from the theme follows. Undo
 * puts the theme back; save writes it with the deck; save-theme puts it in the
 * library.
 */
public class EditThemeCommand implements Command, ReportsNotes {

    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";

    static final Parameter<String> PROPERTY = Parameter.ofString("property")
        .description("color.<slot> (dk1, lt1, dk2, lt2, accent1-accent6, hlink, folHlink), majorFont, minorFont "
            + "or displayName").required().build();
    static final Parameter<String> VALUE = Parameter.ofString("value")
        .description("Six hex digits for a colour, a font family for a font, any text for the name").required().build();
    static final Parameter<String> THEME_ID = Parameter.ofString("themeId")
        .description("No longer used: edit-theme edits the open deck's theme").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Change a colour or font of the deck's theme")
        .llmEnabled(true)
        .llmDescription("Change one colour or font of the open deck's theme, in memory: every slide drawn from it "
            + "follows. property: color.dk1 (main text on light, background on dark), color.lt1, color.dk2, "
            + "color.lt2, color.accent1 to color.accent6, color.hlink, color.folHlink; majorFont (headings), "
            + "minorFont (body); displayName. value: six hex digits for a colour, a font family name for a font. "
            + "Undo takes it back; save-theme puts the theme in the library for other decks.")
        .parameter(PROPERTY).parameter(VALUE).parameter(THEME_ID)
        .example("edit-theme color.accent1 FF5733")
        .example("edit-theme majorFont Georgia")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(EditThemeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        if (p.opt(THEME_ID).isPresent()) {
            throw new IllegalArgumentException("edit-theme now edits the open deck's theme, in memory, so it takes no "
                + "themeId. To change a library theme: apply-theme it, edit-theme, then save-theme it again "
                + "(overwrite true).");
        }
        return new EditThemeCommand(p.get(PROPERTY), p.get(VALUE), ctx.orchestrator());
    }

    private final String property;
    private final String value;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private PartSnapshot before;
    private boolean executed;

    public EditThemeCommand(String property, String value, PPTXOrchestrator orchestrator) {
        if (property == null || property.isBlank()) throw new IllegalArgumentException("Name a property to change");
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Give a value");
        this.property = property.trim();
        this.value = value.trim();
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            PPTXDocument doc = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"))
                .getDocument();
            Set<String> themes = mastersThemes(doc);
            if (themes.isEmpty()) throw new IllegalArgumentException("The deck's masters have no theme to edit");
            // Checked before anything changes
            String slot = null, hex = null, fontKind = null;
            if (property.toLowerCase(java.util.Locale.ROOT).startsWith("color.")) {
                slot = CreateThemeCommand.slot(property.substring(6));
                hex = CreateThemeCommand.hex(value, slot);
            } else if (property.equalsIgnoreCase("majorFont") || property.equalsIgnoreCase("minorFont")) {
                fontKind = property.equalsIgnoreCase("majorFont") ? "majorFont" : "minorFont";
            } else if (!property.equalsIgnoreCase("displayName")) {
                throw new IllegalArgumentException("Unknown property '" + property
                    + "': use color.<slot>, majorFont, minorFont or displayName");
            }
            before = PartSnapshot.of(doc, themes::contains);
            for (String part : themes) {
                Document theme = doc.getXmlPart(part);
                Element root = theme.getDocumentElement();
                if (slot != null) {
                    Element el = first(first(root, "clrScheme"), slot);
                    if (el == null) throw new IllegalStateException(part + " has no " + slot + " colour");
                    while (el.getFirstChild() != null) el.removeChild(el.getFirstChild());
                    Element srgb = theme.createElementNS(A, "a:srgbClr");
                    srgb.setAttribute("val", hex);
                    el.appendChild(srgb);
                } else if (fontKind != null) {
                    Element latin = first(first(first(root, "fontScheme"), fontKind), "latin");
                    if (latin == null) throw new IllegalStateException(part + " has no " + fontKind);
                    latin.setAttribute("typeface", value);
                } else {
                    root.setAttribute("name", value);
                }
                // A theme part changing tells the deck to restyle what's drawn from it
                doc.markDirty(part);
            }
            notes.add("NOTE: edit-theme: " + property + " = " + (hex != null ? hex : value) + " in the deck's theme.");
            executed = true;
        } catch (RuntimeException e) {
            if (before != null) before.restore();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** The theme parts the deck's slide masters use. */
    private static Set<String> mastersThemes(PPTXDocument doc) {
        Set<String> out = new TreeSet<>();
        for (String part : doc.getPartNamesByPrefix("ppt/slideMasters/_rels/")) {
            Document rels = doc.getXmlPart(part);
            if (rels == null) continue;
            NodeList rs = rels.getElementsByTagNameNS("*", "Relationship");
            for (int i = 0; i < rs.getLength(); i++) {
                Element r = (Element) rs.item(i);
                if (r.getAttribute("Type").endsWith("/theme")) {
                    String target = r.getAttribute("Target").replaceFirst("^\\.\\./", "");
                    out.add("ppt/" + target);
                }
            }
        }
        out.removeIf(p -> doc.getXmlPart(p) == null);
        return out;
    }

    private static Element first(Element parent, String local) {
        if (parent == null) return null;
        NodeList l = parent.getElementsByTagNameNS(A, local);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        before.restore();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Edit theme " + property + " = " + value; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
