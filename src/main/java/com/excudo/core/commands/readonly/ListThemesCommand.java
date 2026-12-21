package com.excudo.core.commands.readonly;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.themes.ThemeLoader;
import com.excudo.core.themes.ThemeDefinition;

import java.util.List;
import java.util.Map;

/**
 * GoF Command for listing available bundled themes.
 * Displays theme names, color palette, and font families.
 */
public class ListThemesCommand extends AbstractCommand {

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("List available bundled themes")
        .example("list-themes")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(ListThemesCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new ListThemesCommand(ctx.requireDisplay());
    }

    private final CommandDisplay display;

    public ListThemesCommand(CommandDisplay display) {
        if (display == null) {
            throw new IllegalArgumentException("CommandDisplay cannot be null");
        }
        this.display = display;
    }

    @Override
    protected Undo apply() throws Exception {
        try {
            List<ThemeDefinition> themes = ThemeLoader.getAll();

            display.displayMessage("");
            display.displayMessage("Available Themes:");
            display.displayMessage("");

            for (ThemeDefinition theme : themes) {
                display.displayMessage("  " + theme.getId() + " - " + theme.getDisplayName());
                display.displayMessage("    Fonts: " + theme.getMajorFont() + " (headings), " + theme.getMinorFont() + " (body)");

                Map<String, String> colors = theme.getColorScheme();
                StringBuilder palette = new StringBuilder("    Colors: ");
                String[] preview = {"dk1", "lt1", "accent1", "accent2", "accent3", "accent4"};
                for (String key : preview) {
                    String hex = colors.getOrDefault(key, "------");
                    palette.append(key).append("=#").append(hex).append(" ");
                }
                display.displayMessage(palette.toString().trim());

                // Per-theme layout names
                List<com.excudo.core.themes.LayoutDefinition> layouts = theme.getLayouts();
                StringBuilder layoutNames = new StringBuilder("    Layouts (" + layouts.size() + "): ");
                for (int i = 0; i < layouts.size(); i++) {
                    if (i > 0) layoutNames.append(", ");
                    layoutNames.append(layouts.get(i).getMatchingName());
                }
                display.displayMessage(layoutNames.toString());
                display.displayMessage("");
            }

            display.displayMessage("Usage: apply-theme <themeId>");
            display.displayMessage("Example: apply-theme minimal");

        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute",
                    "Failed to list themes: " + e.getMessage(), e);
        }
        return null;
    }

    @Override
    public String getDescription() {
        return "List Themes";
    }
}
