package com.excudo.core.llm;

import com.google.gson.*;
import java.util.*;

/**
 * Defines tools available to the LLM for selective context retrieval.
 *
 * Tools are split into two tiers to minimize per-turn token cost:
 *
 *   CORE tools -- always declared with full JSON schemas in the API request.
 *   These are lightweight query tools the agent uses on almost every turn.
 *
 *   DEFERRED tools -- listed by name+description in the system prompt only.
 *   The agent calls fetch_tool_schemas to retrieve full schemas on demand,
 *   which are then injected into the tools array for subsequent turns.
 *
 * Token savings: ~1.5-2.5K input tokens per turn that does not use deferred
 * tools. Over a 10-turn conversation: 15-25K tokens saved.
 */
public class LLMToolDefinitions {

    private static final Gson GSON = new Gson();

    public record ToolDefinition(String name, String description, String inputSchema) {}

    // ========== CORE TOOLS (always declared) ==========

    private static final String EXECUTE_COMMANDS_INPUT = "{\"type\":\"object\",\"properties\":{"
        + "\"commands\":{\"type\":\"string\",\"description\":\"JSON array of command objects. With resume: only "
        + "what goes in place of the failed command (several, or [] to leave it out; omit to run it as it was).\"},"
        + "\"resume\":{\"type\":\"boolean\",\"description\":\"Run a batch that failed again with its failed "
        + "command corrected. Only while the slides it names haven't changed since; changes to others are fine.\"},"
        + "\"batch\":{\"type\":\"integer\",\"description\":\"With resume: the failed batch's number, from its result. "
        + "Needed when more than one has failed.\"},"
        + "\"replace\":{\"type\":\"integer\",\"description\":\"With resume: the number of the command to replace, "
        + "when the mistake is in one other than the one that failed.\"}}}";

    /**
     * Tools that are always present in the API request with full schemas.
     * These are the lightweight, high-frequency tools the agent calls every session.
     */
    public static List<ToolDefinition> getCoreTools() {
        List<ToolDefinition> tools = new ArrayList<>();

        tools.add(new ToolDefinition(
            "get_presentation_overview",
            "Slide count, titles, layouts, theme. Call first.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "get_slide_shapes",
            "All shapes on one or more slides: SPID, type, name, position, text, "
            + "listed back to front (later shapes are drawn over earlier ones). "
            + "Pass slideNumber for a single slide, or slideNumbers for a batch -- "
            + "either as an array ([1,3,7]), a range string (\"1-10\"), a "
            + "comma-separated mix (\"1,3,5-9,12\"), or \"all\" for the whole deck. "
            + "When a slide contains image content the response appends a NOTE so "
            + "the agent knows to call render_slide for visual context.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"slideNumber\":{\"type\":\"integer\",\"description\":\"Single-slide form.\"},"
            + "\"slideNumbers\":{\"anyOf\":[{\"type\":\"array\",\"items\":{\"type\":\"integer\"}},{\"type\":\"string\"}],\"description\":\"Batch form: integer array, range string \\\"1-10\\\", comma-separated \\\"1,3,5-9\\\", or \\\"all\\\".\"}"
            + "},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "get_available_layouts",
            "Available slide layouts with IDs and names.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "list_commands",
            "One-line summary of every command usable via execute_commands. "
            + "Cheap discovery -- pair with get_command_schemas for full parameter drill-down "
            + "on the 2-3 commands you actually need.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "get_command_schemas",
            "Full parameter reference for one or more execute_commands command types. "
            + "When a name doesn't exist the response includes fuzzy suggestions. "
            + "Call list_commands first for discovery; use this for drill-down.",
            "{\"type\":\"object\",\"properties\":{\"commands\":{\"description\":\"Command name(s) to look up. String, array, or omit for all.\"}},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "execute_commands",
            "Execute a JSON command array. The result names each shape a command created "
            + "(\"created #2 add-shape: spid 7\": the 2nd command added shape 7), ready to style or animate. "
            + "A batch applies as a whole: if a command fails, the ones before it are undone and the rest don't run. "
            + "Then don't send it all again: call with resume: true and just the corrected command. "
            + "It also flags text left nearly invisible (\"contrast, slide N: ...\"), with a fix.",
            EXECUTE_COMMANDS_INPUT
        ));

        tools.add(new ToolDefinition(
            "synthesize_slide_script",
            "Use this to make more slides like one you've finished (same shapes, styling and "
            + "animations, different text), rather than building each by hand. Returns the "
            + "commands that turn the slide's layout into the slide as it is now: a numbered "
            + "summary, then the same commands as a JSON array. Change the entries that should "
            + "differ (text, a colour, a position), create a new slide with the same layout, "
            + "and pass the array to run_slide_script for it. Everything you didn't change "
            + "comes out exactly as on the original. Also a compact way to see how a slide "
            + "was built.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"slideNumber\":{\"type\":\"integer\",\"description\":\"Source slide to synthesize.\"}"
            + "},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "run_slide_script",
            "Build a slide from the JSON array synthesize_slide_script returned, after you've "
            + "changed the entries that should differ. Target a new slide with the same layout "
            + "as the original. Shape ids are reassigned on the new slide, and animations, "
            + "groups and stacking follow them, so leave the ids in the array as they are. If "
            + "any entry fails, the whole run is undone. Or run a slide script stored in the deck "
            + "(save-slide-script) by name, with values for its parameters.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"slideNumber\":{\"type\":\"integer\",\"description\":\"Target slide to apply the script to.\"},"
            + "\"script\":{\"type\":\"string\",\"description\":\"JSON array of CommandSpec objects.\"},"
            + "\"name\":{\"type\":\"string\",\"description\":\"Instead of script: a stored slide script's name.\"},"
            + "\"values\":{\"type\":\"object\",\"description\":\"With name: parameter to value; parameters left "
            + "out keep the values the slide had when it was stored.\"}"
            + "},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "undo",
            "Take back the last changes, newest first. Each command an execute_commands batch ran is one "
            + "change (a batch of 4 is 4), as is a whole run_slide_script, create_code_box or create_diagram. "
            + "Says what it took back and what redo would bring back.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"commands\":{\"type\":\"integer\",\"description\":\"How many changes to take back (default 1).\"}"
            + "}}"
        ));

        tools.add(new ToolDefinition(
            "redo",
            "Bring back changes undo took back, oldest first. Making a new change after undo clears what "
            + "redo could bring back.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"commands\":{\"type\":\"integer\",\"description\":\"How many changes to bring back (default 1).\"}"
            + "}}"
        ));

        tools.add(new ToolDefinition(
            "fetch_tool_schemas",
            "Retrieve full schemas for additional tools listed in DEFERRED TOOLS. Pass tool names to activate them.",
            "{\"type\":\"object\",\"properties\":{\"tool_names\":{\"type\":\"array\",\"items\":{\"type\":\"string\"},\"description\":\"Tool names from DEFERRED TOOLS to retrieve\"}},\"required\":[\"tool_names\"]}"
        ));

        return tools;
    }

    // ========== DEFERRED TOOLS (on-demand schemas) ==========

    /**
     * Tools whose schemas are only sent after the agent explicitly requests them
     * via fetch_tool_schemas. Listed by name+description in the system prompt.
     */
    public static List<ToolDefinition> getDeferredTools() {
        List<ToolDefinition> tools = new ArrayList<>();

        tools.add(new ToolDefinition(
            "get_shape_detail",
            "Full detail for one shape: text, animations, and each text run's colour, font family "
            + "and size as resolved through placeholder / list-style / theme inheritance, with "
            + "where each value comes from.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"},\"spid\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\",\"spid\"]}"
        ));

        tools.add(new ToolDefinition(
            "get_slide_animations",
            "Animation bindings on one or more slides. Each row: animation id (pass it to "
            + "remove-animation / update-animation), target SPID, animation type, trigger "
            + "(on-click/with-previous/after-previous), duration, then any delay, paragraph "
            + "range, and effect parameters (e.g. transparency %). Same slideNumber/slideNumbers "
            + "shape as get_slide_shapes.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"slideNumber\":{\"type\":\"integer\",\"description\":\"Single-slide form.\"},"
            + "\"slideNumbers\":{\"anyOf\":[{\"type\":\"array\",\"items\":{\"type\":\"integer\"}},{\"type\":\"string\"}],\"description\":\"Batch form: integer array, range string \\\"1-10\\\", comma-separated \\\"1,3,5-9\\\", or \\\"all\\\".\"}"
            + "},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "validate_layout",
            "Check slide for text overflow, shape overlap, off-slide, text too small, and text whose "
            + "colour is too close to what's behind it (shape fill, a shape underneath, or the slide "
            + "background), by WCAG contrast ratio.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "create_code_box",
            "Syntax-highlighted code box with line numbers and dark background. Width and height auto-size from content (longest line + line count) by default; pass width/height to fill a layout column or reserve space for future content. Pass lineNumberColor to recolor the gutter to match a theme accent. "
            + "To walk through the code click by click, use highlight-code (execute_commands) on the box's group SPID.",
            "{\"type\":\"object\",\"properties\":"
            + "{\"slideNumber\":{\"type\":\"integer\"},"
            + "\"code\":{\"type\":\"string\"},"
            + "\"language\":{\"type\":\"string\",\"description\":\"What to colour it as: "
            + String.join(", ", com.excudo.core.llm.prism.ExcudoGrammarLocator.names()) + "; text for no colouring.\"},"
            + "\"x\":{\"type\":[\"integer\",\"string\"],\"description\":\"X position: EMU, or with a unit (1in, 72pt, 96px); default 838200\"},"
            + "\"y\":{\"type\":[\"integer\",\"string\"],\"description\":\"Y position: EMU, or with a unit; default 1825625\"},"
            + "\"width\":{\"type\":[\"integer\",\"string\"],\"description\":\"Optional total width: EMU, or with a unit. Default: auto-sized from longest code line + line-number gutter. Pass explicitly to fill a layout column when content is short.\"},"
            + "\"height\":{\"type\":[\"integer\",\"string\"],\"description\":\"Optional height: EMU, or with a unit. Default: auto-sized from line count.\"},"
            + "\"lineNumberColor\":{\"type\":\"string\",\"description\":\"Optional hex color (no leading #) for the line-number gutter. Default: the style's muted gray.\"},"
            + "\"style\":{\"type\":\"string\",\"enum\":[\"zenburn\",\"github-dark\"],\"description\":\"Colours. zenburn (default) on a grey panel; github-dark in a rounded, bordered frame.\"},"
            + "\"fontSize\":{\"type\":\"integer\",\"description\":\"Code size in points, default 12. The box grows to fit.\"},"
            + "\"title\":{\"type\":\"string\",\"description\":\"File path shown in a strip across the top, with three dots, in a rounded frame.\"}"
            + "},\"required\":[\"slideNumber\",\"code\"]}"
        ));

        tools.add(new ToolDefinition(
            "create_diagram",
            "Native OOXML diagram from mermaid syntax. Flowcharts (graph TD) and sequence diagrams.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"},\"mermaid\":{\"type\":\"string\",\"description\":\"Mermaid syntax\"},\"x\":{\"type\":[\"integer\",\"string\"],\"description\":\"EMU, or with a unit (1in, 72pt)\"},\"y\":{\"type\":[\"integer\",\"string\"],\"description\":\"EMU, or with a unit\"},\"width\":{\"type\":[\"integer\",\"string\"],\"description\":\"EMU, or with a unit\"},\"height\":{\"type\":[\"integer\",\"string\"],\"description\":\"EMU, or with a unit\"}},\"required\":[\"slideNumber\",\"mermaid\"]}"
        ));

        tools.add(new ToolDefinition(
            "suggest_layout",
            "Suggest best existing layout match for your needs. Use execute_commands with duplicate-layout/add-placeholder to create custom layouts.",
            "{\"type\":\"object\",\"properties\":{\"layoutName\":{\"type\":\"string\"},\"placeholders\":{\"type\":\"string\"}},\"required\":[\"layoutName\"]}"
        ));

        tools.add(new ToolDefinition(
            "create_slide_from_layout",
            "New slide from existing layout with optional title.",
            "{\"type\":\"object\",\"properties\":{\"layoutName\":{\"type\":\"string\"},\"afterSlide\":{\"type\":\"integer\"},\"title\":{\"type\":\"string\"}},\"required\":[\"layoutName\",\"afterSlide\"]}"
        ));

        tools.add(new ToolDefinition(
            "render_slide",
            "Render a slide to PNG. Pass 'output' to control where the file is written "
            + "(useful when running over MCP where the server's temp dir is invisible to the "
            + "client). If omitted, writes to a server-local temp file. Returns the absolute "
            + "path written. By default every shape is drawn at once, whatever its animation; pass "
            + "'clicks' to see the slide at one point in it.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"slideNumber\":{\"type\":\"integer\"},"
            + "\"width\":{\"type\":\"integer\"},"
            + "\"height\":{\"type\":\"integer\"},"
            + "\"clicks\":{\"type\":\"integer\",\"description\":"
            + "\"Draw the slide as it is after this many clicks: 0 is the slide as it opens, with shapes that "
            + "enter later not yet there; a number past the last click is the end state. Shapes that have "
            + "exited are gone; ones that moved along a path, changed colour, grew, turned or went "
            + "transparent are drawn as that left them.\"},"
            + "\"output\":{\"type\":\"string\",\"description\":"
            + "\"Optional absolute path for the PNG. Server falls back to a temp file if omitted.\"}"
            + "},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "inject_icon",
            "Place an icon on a slide by keyword search. Returns SPID of injected image.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"},\"query\":{\"type\":\"string\"},\"placement\":{\"type\":\"string\",\"description\":\"auto|top-right|top-left|bottom-right|bottom-left\"}},\"required\":[\"slideNumber\",\"query\"]}"
        ));

        tools.add(new ToolDefinition(
            "render_slides",
            "Render multiple slides as a contact sheet PNG (grid of thumbnails). Defaults to "
            + "all slides, 3 columns, 320x180 thumbnails. Useful for 'show me the deck at a glance' "
            + "without N separate render_slide calls.",
            "{\"type\":\"object\",\"properties\":{"
            + "\"slideNumbers\":{\"type\":\"array\",\"items\":{\"type\":\"integer\"},\"description\":\"1-indexed slide numbers to include. Omit for all slides.\"},"
            + "\"thumbWidth\":{\"type\":\"integer\",\"description\":\"Pixel width per thumbnail; default 320\"},"
            + "\"thumbHeight\":{\"type\":\"integer\",\"description\":\"Pixel height per thumbnail; default 180\"},"
            + "\"columns\":{\"type\":\"integer\",\"description\":\"Grid columns; default 3\"},"
            + "\"gutter\":{\"type\":\"integer\",\"description\":\"Pixels of transparent padding between thumbnails; default 8\"},"
            + "\"output\":{\"type\":\"string\",\"description\":\"Optional absolute path. Falls back to a server-local temp file.\"}"
            + "},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "get_shape_style",
            "Typed style (fill, line, themeStyleRef) for one shape. Returns the shape's "
            + "own declared overrides -- what the synthesizer would emit as CommandSpecs to "
            + "reproduce the current styling from the layout baseline.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"},\"spid\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\",\"spid\"]}"
        ));

        tools.add(new ToolDefinition(
            "get_transition",
            "Effective slide transition, resolved through the slide > layout > master "
            + "inheritance chain. Reports the type, speed, duration, auto-advance timer, "
            + "AND which level of the chain declared it (SLIDE override vs. inherited).",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "get_group_bounds",
            "Slide-space bounding box (x, y, width, height in EMU + rotation in 60000ths of a "
            + "degree) for a group shape. Reads the parser's post-transform geometry -- cheap, no "
            + "re-walk of the tree. Use when laying out multi-group compositions without "
            + "instantiating a full get_slide_shapes call.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"},\"groupSpid\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\",\"groupSpid\"]}"
        ));

        tools.add(new ToolDefinition(
            "get_layout_baseline",
            "Layout baseline for a slide: the placeholder geometries, master txStyles, "
            + "color map, and background color that the slide would have if no user edits "
            + "had been applied. The synthesizer diffs current state against this.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "list_animation_types",
            "Available animation effects grouped by category (entrance, emphasis, exit, motion). "
            + "Use to discover valid effect names before calling add-animation via execute_commands.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "list_trigger_types",
            "Available animation trigger types (on-click, with-previous, after-previous) with their "
            + "semantics. Use to pick the right sequencing mode when authoring animations.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "list_shape_types",
            "Every value of the SlideShape.ShapeType enum, grouped by category, valid as the "
            + "shape-type / shapeType parameter on add-shape. Use to discover available autoshape "
            + "presets without guessing names like OVAL (which is ELLIPSE).",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        return tools;
    }

    // ========== COMBINED (backward compat) ==========

    /**
     * All tools -- core + deferred. Retained for backward compatibility.
     */
    public static List<ToolDefinition> getContextTools() {
        List<ToolDefinition> all = new ArrayList<>(getCoreTools());
        all.addAll(getDeferredTools());
        return all;
    }

    // ========== LOOKUP ==========

    /**
     * Look up a tool definition by name across both core and deferred sets.
     * @return the ToolDefinition, or null if not found
     */
    public static ToolDefinition getToolByName(String name) {
        for (ToolDefinition t : getCoreTools()) {
            if (t.name().equals(name)) return t;
        }
        for (ToolDefinition t : getDeferredTools()) {
            if (t.name().equals(name)) return t;
        }
        return null;
    }

    // ========== JSON BUILDERS ==========

    /**
     * Build the tools JSON array containing core tools + any discovered deferred tools.
     *
     * @param activeToolNames set of tool names to include beyond the core set.
     *                        Typically populated by fetch_tool_schemas calls.
     * @return JSON array string for the Anthropic API tools parameter
     */
    public static String buildToolsJson(Set<String> activeToolNames) {
        JsonArray array = new JsonArray();

        // Always include core tools
        for (ToolDefinition tool : getCoreTools()) {
            array.add(toolToJson(tool));
        }

        // Include any deferred tools that have been discovered
        if (activeToolNames != null && !activeToolNames.isEmpty()) {
            for (ToolDefinition tool : getDeferredTools()) {
                if (activeToolNames.contains(tool.name())) {
                    array.add(toolToJson(tool));
                }
            }
        }

        return GSON.toJson(array);
    }

    /**
     * Build the full tools JSON array with ALL tools (core + all deferred).
     * Used for backward compat and the full-fat path.
     */
    public static String toToolsJson() {
        JsonArray array = new JsonArray();
        for (ToolDefinition tool : getContextTools()) {
            array.add(toolToJson(tool));
        }
        return GSON.toJson(array);
    }

    /**
     * Compact deferred tool summary for inclusion in the system prompt.
     * Lists name + one-line description so the agent knows what's available.
     */
    public static String getDeferredToolSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("DEFERRED TOOLS (call fetch_tool_schemas with tool names to activate):\n");
        for (ToolDefinition tool : getDeferredTools()) {
            sb.append("- ").append(tool.name()).append(": ").append(tool.description()).append("\n");
        }
        return sb.toString();
    }

    // ========== SMALL MODEL (unchanged) ==========

    /**
     * Reduced tool set for small/local models (e.g. Ollama with 7-14B params).
     * Small models cannot handle meta-tool patterns, so they get a flat set.
     */
    public static List<ToolDefinition> getSmallModelTools() {
        List<ToolDefinition> tools = new ArrayList<>();

        tools.add(new ToolDefinition(
            "get_presentation_overview",
            "Slide count, titles, layouts, theme.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "get_slide_shapes",
            "All shapes on a slide: SPID, type, name, text.",
            "{\"type\":\"object\",\"properties\":{\"slideNumber\":{\"type\":\"integer\"}},\"required\":[\"slideNumber\"]}"
        ));

        tools.add(new ToolDefinition(
            "get_available_layouts",
            "Available slide layouts with IDs and names.",
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}"
        ));

        tools.add(new ToolDefinition(
            "create_slide_from_layout",
            "New slide from existing layout with optional title.",
            "{\"type\":\"object\",\"properties\":{\"layoutName\":{\"type\":\"string\"},\"afterSlide\":{\"type\":\"integer\"},\"title\":{\"type\":\"string\"}},\"required\":[\"layoutName\",\"afterSlide\"]}"
        ));

        tools.add(new ToolDefinition(
            "execute_commands",
            "Execute a JSON command array. The result names each shape a command created "
            + "(\"created #2 add-shape: spid 7\": the 2nd command added shape 7), ready to style or animate. "
            + "A batch applies as a whole: if a command fails, the ones before it are undone and the rest don't run. "
            + "Then don't send it all again: call with resume: true and just the corrected command. "
            + "It also flags text left nearly invisible (\"contrast, slide N: ...\"), with a fix.",
            EXECUTE_COMMANDS_INPUT
        ));

        return tools;
    }

    /**
     * Build the tools JSON array for small/local models.
     */
    public static String toSmallModelToolsJson() {
        JsonArray array = new JsonArray();
        for (ToolDefinition tool : getSmallModelTools()) {
            array.add(toolToJson(tool));
        }
        return GSON.toJson(array);
    }

    // ========== INTERNAL ==========

    private static JsonObject toolToJson(ToolDefinition tool) {
        JsonObject obj = new JsonObject();
        obj.addProperty("name", tool.name());
        obj.addProperty("description", tool.description());
        obj.add("input_schema", JsonParser.parseString(tool.inputSchema()));
        return obj;
    }
}
