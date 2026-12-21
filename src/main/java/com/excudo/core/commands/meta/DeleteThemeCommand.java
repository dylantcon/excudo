package com.excudo.core.commands.meta;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.themes.ThemeLoader;

import java.util.ArrayList;
import java.util.List;

/**
 * Remove a theme from the library (~/.excudo/themes). Built-in themes can't
 * be removed. A file operation, like save-theme: not undone.
 */
public class DeleteThemeCommand extends AbstractCommand implements ReportsNotes {

    static final Parameter<String> THEME_ID = Parameter.ofString("themeId")
        .description("The library theme to remove").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Remove a theme from the library")
        .llmEnabled(true)
        .llmDescription("Remove a theme that save-theme put in the library. Built-in themes can't be removed. "
            + "Decks already using it keep their theme. This changes the library on disk, so undo doesn't bring it back.")
        .parameter(THEME_ID)
        .example("delete-theme my-theme")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(DeleteThemeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new DeleteThemeCommand(p.get(THEME_ID));
    }

    private final String themeId;
    private final List<String> notes = new ArrayList<>();

    public DeleteThemeCommand(String themeId) {
        if (themeId == null || themeId.isBlank()) throw new IllegalArgumentException("Name the theme to remove");
        this.themeId = themeId.trim().toLowerCase(java.util.Locale.ROOT);
    }

    @Override
    protected Undo apply() throws Exception {
        if (!ThemeLoader.exists(themeId)) {
            throw new CommandExecutionException(getDescription(), "execute",
                "No theme '" + themeId + "' in the library. It has: " + ThemeLoader.getAvailableIds());
        }
        if (!ThemeLoader.isCustomTheme(themeId)) {
            throw new CommandExecutionException(getDescription(), "execute",
                "'" + themeId + "' is built in, so it can't be removed");
        }
        if (!ThemeLoader.deleteCustomTheme(themeId)) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Couldn't remove " + new java.io.File(ThemeLoader.customDir(), themeId + ".json"));
        }
        notes.add("NOTE: delete-theme: removed " + themeId + " from the library.");
        return null;
    }

    @Override public String getDescription() { return "Delete theme " + themeId; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
