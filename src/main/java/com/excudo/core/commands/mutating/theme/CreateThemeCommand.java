package com.excudo.core.commands.mutating.theme;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.themes.BundledThemes;
import com.excudo.core.themes.ThemeDefinition;
import com.excudo.core.themes.ThemeLoader;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Give the open deck a new theme: from scratch (what PowerPoint gives a blank
 * presentation) or as a copy of a theme in the library, with any colours and
 * fonts given here. In the deck, in memory, undoable like any edit; edit-theme
 * shapes it further and save-theme puts it in the library.
 */
public class CreateThemeCommand implements Command, ReportsNotes {

    static final Parameter<String> ID = Parameter.ofString("id")
        .description("What to call the theme (save-theme saves it under this name)").required().build();
    static final Parameter<String> BASE_THEME = Parameter.ofString("baseTheme")
        .description("A theme in the library to start from; left out, it starts from scratch (PowerPoint's blank "
            + "presentation: Office colours, Aptos fonts, the standard layouts)")
        .required(false).build();
    static final Parameter<String> DISPLAY_NAME = Parameter.ofString("displayName")
        .description("Its display name (default: the id)").required(false).build();
    static final Parameter<String> COLORS = Parameter.ofString("colors")
        .description("Colours to set now, as a JSON object of slot to hex: dk1, lt1, dk2, lt2, accent1-accent6, "
            + "hlink, folHlink, e.g. {\"dk1\":\"0D1117\",\"accent1\":\"58A6FF\"}").required(false).build();
    static final Parameter<String> MAJOR_FONT = Parameter.ofString("majorFont")
        .description("Heading font").required(false).build();
    static final Parameter<String> MINOR_FONT = Parameter.ofString("minorFont")
        .description("Body font").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Give the deck a new theme, from scratch or copied from one in the library")
        .llmEnabled(true)
        .llmDescription("Give the open deck a new theme: from scratch (PowerPoint's blank presentation: Office "
            + "colours, Aptos fonts, the standard layouts), or a copy of a library theme (baseTheme: minimal, excudo, "
            + "corporate, academic, or one saved with save-theme), with colours and fonts set at once. It changes the "
            + "deck in memory like any edit (undo takes it back); adjust it with edit-theme, and save-theme puts it in "
            + "the library for other decks. Slides keep their content and move to the matching new layouts.")
        .parameter(ID).parameter(BASE_THEME).parameter(DISPLAY_NAME).parameter(COLORS)
        .parameter(MAJOR_FONT).parameter(MINOR_FONT)
        .example("create-theme abar-dark --colors {\"dk1\":\"0D1117\",\"lt1\":\"E6EDF3\"} --majorFont Segoe UI")
        .example("create-theme my-theme corporate \"My Custom Theme\"")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(CreateThemeCommand.class);

    private static final List<String> SLOTS = List.of("dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3",
        "accent4", "accent5", "accent6", "hlink", "folHlink");

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new CreateThemeCommand(p.get(ID), p.opt(BASE_THEME).orElse(null), p.opt(DISPLAY_NAME).orElse(null),
            colors(p.opt(COLORS).orElse(null)), p.opt(MAJOR_FONT).orElse(null), p.opt(MINOR_FONT).orElse(null),
            ctx.orchestrator(), ctx.displayOrSilent());
    }

    /** {"dk1":"0D1117"} to slot -> six hex digits, checked. */
    static Map<String, String> colors(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        if (json == null || json.isBlank()) return out;
        com.google.gson.JsonElement parsed;
        try {
            parsed = com.google.gson.JsonParser.parseString(json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("colors must be a JSON object like {\"accent1\":\"58A6FF\"}");
        }
        if (!parsed.isJsonObject()) throw new IllegalArgumentException("colors must be a JSON object like {\"accent1\":\"58A6FF\"}");
        for (var e : parsed.getAsJsonObject().entrySet()) {
            out.put(slot(e.getKey()), hex(e.getValue().getAsString(), e.getKey()));
        }
        return out;
    }

    static String slot(String raw) {
        for (String s : SLOTS) if (s.equalsIgnoreCase(raw.trim())) return s;
        throw new IllegalArgumentException("'" + raw + "' isn't a theme colour slot; they're " + String.join(", ", SLOTS));
    }

    static String hex(String raw, String slot) {
        String v = raw.trim().startsWith("#") ? raw.trim().substring(1) : raw.trim();
        if (!v.matches("[0-9A-Fa-f]{6}")) {
            throw new IllegalArgumentException(slot + " needs six hex digits (e.g. 58A6FF), not '" + raw + "'");
        }
        return v.toUpperCase(java.util.Locale.ROOT);
    }

    private final String id;
    private final String baseTheme;
    private final String displayName;
    private final Map<String, String> colors;
    private final String majorFont;
    private final String minorFont;
    private final PPTXOrchestrator orchestrator;
    private final CommandDisplay display;
    private final List<String> notes = new ArrayList<>();
    private ApplyThemeCommand applied;
    private boolean executed;

    public CreateThemeCommand(String id, String baseTheme, String displayName, Map<String, String> colors,
                              String majorFont, String minorFont, PPTXOrchestrator orchestrator, CommandDisplay display) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("A theme needs an id");
        this.id = id.trim().toLowerCase(java.util.Locale.ROOT);
        this.baseTheme = baseTheme == null || baseTheme.isBlank() ? null : baseTheme.trim();
        this.displayName = displayName;
        this.colors = colors == null ? Map.of() : colors;
        this.majorFont = majorFont;
        this.minorFont = minorFont;
        this.orchestrator = orchestrator;
        this.display = display;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            String name = displayName != null && !displayName.isBlank() ? displayName : id;
            ThemeDefinition start;
            if (baseTheme == null) {
                start = BundledThemes.scratch(id, name);
            } else {
                if (!ThemeLoader.exists(baseTheme)) {
                    throw new IllegalArgumentException("No theme '" + baseTheme + "' in the library. Available: "
                        + ThemeLoader.getAvailableIds() + "; or leave baseTheme out to start from scratch");
                }
                start = ThemeLoader.get(baseTheme).toBuilder().id(id).displayName(name).build();
            }
            ThemeDefinition.Builder b = start.toBuilder();
            if (!colors.isEmpty()) {
                Map<String, String> scheme = new LinkedHashMap<>(start.getColorScheme());
                scheme.putAll(colors);
                b.colorScheme(scheme);
            }
            if (majorFont != null && !majorFont.isBlank()) b.majorFont(majorFont.trim());
            if (minorFont != null && !minorFont.isBlank()) b.minorFont(minorFont.trim());
            ThemeDefinition theme = b.build();

            applied = new ApplyThemeCommand(theme, orchestrator, display);
            applied.execute();
            notes.add("NOTE: create-theme: the deck now has theme " + id + " ("
                + (baseTheme == null ? "from scratch" : "copied from " + baseTheme) + ", fonts " + theme.getMajorFont()
                + " / " + theme.getMinorFont() + "). Adjust it with edit-theme; save-theme " + id
                + " puts it in the library.");
            executed = true;
        } catch (CommandExecutionException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        applied.undo();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed && applied != null && applied.canUndo(); }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Create theme " + id; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
