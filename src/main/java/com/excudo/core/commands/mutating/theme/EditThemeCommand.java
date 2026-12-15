package com.excudo.core.commands.mutating.theme;

import com.excudo.core.commands.meta.UndoCommand;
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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * GoF Command for editing theme properties (colors, fonts, displayName).
 * Refuses to edit builtin themes directly.
 */
public class EditThemeCommand implements Command {

    static final Parameter<String> THEME_ID = Parameter.ofString("themeId")
        .description("Theme ID to edit").required().build();
    static final Parameter<String> PROPERTY = Parameter.ofString("property")
        .description("Property to edit (color.<name>, majorFont, minorFont, displayName)")
        .required().build();
    static final Parameter<String> VALUE = Parameter.ofString("value")
        .description("New value").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Edit a custom theme property")
        .llmEnabled(true)
        .llmDescription("Set one colour or font of a custom theme (create-theme makes one). property: "
            + "color.dk1 (main text on light, background on dark), color.lt1, color.dk2, color.lt2, "
            + "color.accent1 to color.accent6, color.hlink, color.folHlink; majorFont (headings), minorFont (body); "
            + "displayName. value: six hex digits for a colour, a font family name for a font. "
            + "apply-theme afterwards to use it.")
        .parameter(THEME_ID).parameter(PROPERTY).parameter(VALUE)
        .example("edit-theme my-theme color.accent1 FF5733")
        .example("edit-theme my-theme majorFont Georgia")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(EditThemeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new EditThemeCommand(p.get(THEME_ID), p.get(PROPERTY), p.get(VALUE),
            ctx.displayOrSilent());
    }


    private final String themeId;
    private final String property;
    private final String value;
    private final CommandDisplay display;
    private boolean executed = false;

    public EditThemeCommand(String themeId, String property, String value, CommandDisplay display) {
        if (themeId == null || themeId.isBlank()) {
            throw new IllegalArgumentException("Theme ID must not be empty");
        }
        if (property == null || property.isBlank()) {
            throw new IllegalArgumentException("Property must not be empty");
        }
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Value must not be empty");
        }
        if (display == null) {
            throw new IllegalArgumentException("CommandDisplay cannot be null");
        }
        this.themeId = themeId.toLowerCase();
        this.property = property;
        this.value = value;
        this.display = display;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }

        try {
            if (!ThemeLoader.exists(themeId)) {
                throw new CommandExecutionException(getDescription(), "execute",
                        "Unknown theme: '" + themeId + "'. Available: " + ThemeLoader.getAvailableIds());
            }

            if (!ThemeLoader.isCustomTheme(themeId)) {
                throw new CommandExecutionException(getDescription(), "execute",
                        "Theme '" + themeId + "' is builtin. Use 'create-theme' to make a custom copy first.");
            }

            ThemeDefinition theme = ThemeLoader.get(themeId);
            ThemeDefinition.Builder builder = theme.toBuilder();

            if (property.startsWith("color.")) {
                String colorName = property.substring(6);
                Map<String, String> colors = new LinkedHashMap<>(theme.getColorScheme());
                if (!colors.containsKey(colorName)) {
                    throw new CommandExecutionException(getDescription(), "execute",
                            "Unknown color name: '" + colorName + "'. Valid: " + colors.keySet());
                }
                if (!value.matches("[0-9A-Fa-f]{6}")) {
                    throw new CommandExecutionException(getDescription(), "execute",
                            "Color value must be 6-digit hex (e.g., FF5733). Got: " + value);
                }
                colors.put(colorName, value.toUpperCase());
                builder.colorScheme(colors);
                display.displaySuccess("Set " + themeId + " " + colorName + " = #" + value.toUpperCase());
            } else if ("majorFont".equals(property)) {
                builder.majorFont(value);
                display.displaySuccess("Set " + themeId + " majorFont = " + value);
            } else if ("minorFont".equals(property)) {
                builder.minorFont(value);
                display.displaySuccess("Set " + themeId + " minorFont = " + value);
            } else if ("displayName".equals(property)) {
                builder.displayName(value);
                display.displaySuccess("Set " + themeId + " displayName = " + value);
            } else {
                throw new CommandExecutionException(getDescription(), "execute",
                        "Unknown property: '" + property
                        + "'. Supported: color.<name>, majorFont, minorFont, displayName");
            }

            ThemeDefinition updated = builder.build();
            ThemeLoader.saveCustomTheme(updated);

            executed = true;

        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute",
                    "Failed to edit theme: " + e.getMessage(), e);
        }
    }

    @Override
    public void undo() {
        throw new CommandExecutionException(getDescription(), UndoCommand.NAME,
                "Undo not supported for theme editing");
    }

    @Override
    public boolean canUndo() {
        return false;
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }

    @Override
    public String getDescription() {
        return "Edit theme '" + themeId + "' " + property + "=" + value;
    }
}
