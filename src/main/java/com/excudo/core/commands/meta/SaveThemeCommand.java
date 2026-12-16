package com.excudo.core.commands.meta;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.themes.DeckThemeReader;
import com.excudo.core.themes.ThemeLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Put the open deck's theme in the library (~/.excudo/themes), so other decks
 * can start from it (new-presentation, create-theme baseTheme) or take it on
 * (apply-theme). A file operation, like export-library: not undone, and it
 * won't replace a theme already there unless told to.
 */
public class SaveThemeCommand implements Command, ReportsNotes {

    static final Parameter<String> THEME_ID = Parameter.ofString("themeId")
        .description("The name to save it under").required().build();
    static final Parameter<Boolean> OVERWRITE = Parameter.ofBool("overwrite")
        .description("Replace a library theme of that name").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Save the deck's theme to the library")
        .llmEnabled(true)
        .llmDescription("Put the open deck's theme (its colours, fonts, text styles and layouts) in the library "
            + "under a name, for other decks: new-presentation themeId, create-theme baseTheme, apply-theme. Refuses "
            + "a built-in name, and a name already in the library unless overwrite is true. It writes the library on "
            + "disk, so undo doesn't take it back.")
        .parameter(THEME_ID).parameter(OVERWRITE)
        .example("save-theme abar-dark")
        .example("save-theme abar-dark --overwrite true")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SaveThemeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SaveThemeCommand(p.get(THEME_ID), p.opt(OVERWRITE).orElse(false), ctx.orchestrator());
    }

    private final String themeId;
    private final boolean overwrite;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private boolean executed;

    public SaveThemeCommand(String themeId, boolean overwrite, PPTXOrchestrator orchestrator) {
        if (themeId == null || themeId.isBlank()) throw new IllegalArgumentException("Name the theme");
        String id = themeId.trim().toLowerCase(java.util.Locale.ROOT);
        if (!id.matches("[a-z0-9][a-z0-9_-]*")) {
            throw new IllegalArgumentException("A theme name is letters, digits, - and _ (it's the file name), not '"
                + themeId + "'");
        }
        this.themeId = id;
        this.overwrite = overwrite;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            if (ThemeLoader.exists(themeId) && !ThemeLoader.isCustomTheme(themeId)) {
                throw new IllegalArgumentException("'" + themeId + "' is a built-in theme; save under another name");
            }
            if (ThemeLoader.isCustomTheme(themeId) && !overwrite) {
                throw new IllegalArgumentException("The library already has '" + themeId
                    + "'; pass overwrite true to replace it, or pick another name");
            }
            DeckThemeReader.Result read = DeckThemeReader.read(ctx.getDocument(), orchestrator.getMasterStyles(), themeId);
            ThemeLoader.saveCustomTheme(read.theme());
            notes.add("NOTE: save-theme: saved the deck's theme as " + themeId + " ("
                + read.theme().getLayouts().size() + " layouts) to " + new java.io.File(ThemeLoader.customDir(),
                themeId + ".json") + ".");
            for (String n : read.notes()) notes.add("WARNING: save-theme: " + n + ".");
            executed = true;
        } catch (RuntimeException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (java.io.IOException e) {
            throw new CommandExecutionException(getDescription(), "execute", "Couldn't write the theme: " + e.getMessage(), e);
        }
    }

    /** Writing the library isn't undone, as with save and export-library. */
    @Override public void undo() { throw new CommandExecutionException(getDescription(), "undo", "Saving a theme can't be undone"); }
    @Override public boolean canUndo() { return false; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Save theme " + themeId; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
