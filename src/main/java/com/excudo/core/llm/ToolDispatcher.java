package com.excudo.core.llm;

import com.excudo.core.commands.readonly.RenderSlideCommand;
import com.excudo.core.commands.mutating.slide.AddShapeCommand;
import com.excudo.core.commands.*;
import com.excudo.core.metrics.LayoutIssue;
import com.excudo.core.metrics.LayoutValidator;
import com.excudo.core.orchestration.*;
import com.excudo.core.results.SlideExecutionResult;
import com.excudo.core.services.ContextService;
import com.excudo.core.model.*;
import com.excudo.core.utils.JsonHelper;
import com.excudo.core.utils.Logger;
import com.excudo.core.utils.ComponentLogger;
import com.google.gson.*;

import java.util.*;

/**
 * Handles tool dispatch for the agentic LLM conversation loop.
 *
 * All tool handler methods, the dispatch switch, the MUTATING_TOOLS set,
 * and the invalidation/orchestrator-update logic live here. This class is
 * a pure delegation target -- it owns no conversation state and has no
 * knowledge of the round-trip loop or token tracking.
 *
 * AgenticLLMService creates one ToolDispatcher instance and delegates all
 * dispatchToolCall() work to it.
 */
public class ToolDispatcher {

    private static final ComponentLogger logger = Logger.llm();
    // disableHtmlEscaping so apostrophes and &/</>  characters in re-
    // serialized user content (array/object params like `content`) don't
    // come out as \u0027 / \u0026 / etc. The default Gson constructor
    // escapes them "for HTML safety", which leaks into our DrawingML
    // output where the downstream reader treats the string as literal.
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private PPTXOrchestrator orchestrator;
    // Not final: updateOrchestrator rebuilds this with a fresh CommandFactory
    // bound to the new orchestrator so commands like RenderSlideCommand (which
    // snapshot the orchestrator in their constructor) don't see the pre-load
    // stale reference.
    private CommandFactory commandFactory;
    private final CommandInvoker commandInvoker;
    private CommandDisplay displayAdapter;
    private boolean presentationCreated = false;

    /**
     * File written by the most recent successful {@code render_slide}
     * invocation, or null. The MCP protocol handler reads this after
     * a dispatch to inline the PNG bytes in the tool-call response so
     * clients sandboxed away from the server's filesystem (e.g. Claude
     * Desktop over mcp-remote) can still see the render.
     */
    private volatile java.io.File lastRenderFile;

    private static final Set<String> MUTATING_TOOLS = Set.of(
        "execute_commands", "create_code_box", "create_diagram",
        "create_slide_from_layout", "inject_icon", "undo", "redo"
    );

    /** Tools that read the open deck, and so have nothing to say before there is one. */
    private static final Set<String> NEEDS_DECK = Set.of(
        "get_slide_shapes", "get_shape_detail", "get_available_layouts", "get_slide_animations",
        "validate_layout", "suggest_layout", "get_shape_style", "get_transition",
        "get_layout_baseline", "get_group_bounds", "synthesize_slide_script"
    );

    private static final String NO_DECK =
        "No presentation loaded. Create one first: execute_commands with "
        + "[{\"type\":\"new\",\"themeId\":\"<id>\"}] (get_presentation_overview lists the themes), "
        + "or load a .pptx.";

    public ToolDispatcher(PPTXOrchestrator orchestrator, CommandFactory commandFactory,
                          CommandInvoker commandInvoker) {
        this.orchestrator = orchestrator;
        this.commandFactory = commandFactory;
        this.commandInvoker = commandInvoker;
    }

    public void setDisplayAdapter(CommandDisplay adapter) {
        this.displayAdapter = adapter;
    }

    public void updateOrchestrator(PPTXOrchestrator newOrch) {
        this.orchestrator = newOrch;
        // Rebuild the factory so every command built afterwards (and every
        // sub-factory inside it) points at the new orchestrator. Without
        // this, commands that snapshot the orchestrator in their ctors
        // (RenderSlideCommand, many others) keep the stale pre-load ref.
        this.commandFactory = new CommandFactory(newOrch);
    }

    /**
     * Sync this dispatcher's local caches to the current active session.
     * Called at the top of every dispatch so a session changed by
     * another engine (GUI Open, console load) is picked up on the next
     * tool call instead of waiting for an explicit updateOrchestrator.
     * No-op when the active orchestrator is already the one we cached.
     */
    private void syncToActiveSession() {
        PPTXOrchestrator active = com.excudo.core.orchestration.SessionManager
            .getInstance().getActiveOrchestrator();
        if (active != null && active != this.orchestrator) {
            updateOrchestrator(active);
        }
    }

    public void setPresentationCreated(boolean created) {
        this.presentationCreated = created;
    }

    public PPTXOrchestrator getOrchestrator() {
        return orchestrator;
    }

    // ------------------------------------------------------------------
    // Tool dispatch
    // ------------------------------------------------------------------

    public String dispatch(String toolName, String toolInput) {
        try {
            // First thing every tool call does: align this dispatcher's
            // cached orchestrator + sub-factories to whatever session is
            // active right now. Covers the MCP-created-deck-then-GUI-
            // edits path that the old updateOrchestrator-on-demand dance
            // missed.
            syncToActiveSession();

            String inputSnippet = toolInput != null
                ? toolInput.substring(0, Math.min(toolInput.length(), 300))
                : "(none)";
            logger.info("TOOL_CALL {} | input: {}", toolName, inputSnippet);

            if (NEEDS_DECK.contains(toolName) && getContextService() == null) {
                logger.info("TOOL_RESULT {} | no presentation", toolName);
                return NO_DECK;
            }

            String inputError = validateToolInput(toolName, toolInput);
            if (inputError != null) {
                logger.info("TOOL_RESULT {} | rejected: {}", toolName, inputError);
                return "Error: " + inputError;
            }

            String result = switch (toolName) {
                case "get_presentation_overview" -> handleGetPresentationOverview();
                case "get_slide_shapes"          -> handleGetSlideShapes(toolInput);
                case "get_shape_detail"          -> handleGetShapeDetail(toolInput);
                case "get_available_layouts"     -> handleGetAvailableLayouts();
                case "list_commands"             -> handleListCommands(toolInput);
                case "get_command_schemas"      -> handleGetCommandSchemas(toolInput);
                case "get_slide_animations"      -> handleGetSlideAnimations(toolInput);
                case "execute_commands"          -> handleExecuteCommands(toolInput);
                case "validate_layout"           -> handleValidateLayout(toolInput);
                case "create_code_box"           -> handleCreateCodeBox(toolInput);
                case "create_diagram"            -> handleCreateDiagram(toolInput);
                case "suggest_layout"            -> handleSuggestLayout(toolInput);
                case "create_slide_from_layout"  -> handleCreateSlideFromLayout(toolInput);
                case "inject_icon"               -> handleInjectIcon(toolInput);
                case "render_slide"              -> handleRenderSlide(toolInput);
                case "render_slides"             -> handleRenderSlides(toolInput);
                case "list_animation_types"      -> handleListAnimationTypes();
                case "list_trigger_types"        -> handleListTriggerTypes();
                case "list_shape_types"          -> handleListShapeTypes();
                case "get_shape_style"           -> handleGetShapeStyle(toolInput);
                case "get_transition"            -> handleGetTransition(toolInput);
                case "get_layout_baseline"       -> handleGetLayoutBaseline(toolInput);
                case "get_group_bounds"          -> handleGetGroupBounds(toolInput);
                case "synthesize_slide_script"   -> handleSynthesizeSlideScript(toolInput);
                case "run_slide_script"          -> handleRunSlideScript(toolInput);
                case "undo"                      -> handleUndoRedo(toolInput, true);
                case "redo"                      -> handleUndoRedo(toolInput, false);
                default -> "Unknown tool: " + toolName;
            };

            // Invalidate cached slide data after mutating tools so subsequent
            // reads (e.g. validate_layout) see the current DOM state.
            invalidateAfterMutation(toolName, toolInput);

            String resultSnippet = result != null
                ? result.substring(0, Math.min(result.length(), 500))
                : "(null)";
            logger.info("TOOL_RESULT {} | output: {}", toolName, resultSnippet);

            return result;
        } catch (Exception e) {
            logger.error("Tool call '{}' failed: {}", toolName, e.getMessage());
            return "Error: " + e.getMessage();
        }
    }

    /**
     * Invalidate ContextService slide cache after a mutating tool call.
     * For tools that target a single slide, only that entry is evicted.
     * For execute_commands (which can touch multiple slides), all entries are evicted.
     */
    private void invalidateAfterMutation(String toolName, String toolInput) {
        if (getContextService() == null || !MUTATING_TOOLS.contains(toolName)) return;

        if ("execute_commands".equals(toolName) || "undo".equals(toolName) || "redo".equals(toolName)) {
            // Commands can target any slide -- evict everything
            getContextService().invalidateAllSlides();
        } else {
            int slideNumber = getToolInputInt(toolInput, "slideNumber");
            if (slideNumber > 0) {
                getContextService().invalidateSlide(slideNumber);
            }
        }
    }

    // ------------------------------------------------------------------
    // Context accessor
    // ------------------------------------------------------------------

    private ContextService getContextService() {
        return orchestrator.getContextService();
    }

    // ------------------------------------------------------------------
    // Context/inspection handlers
    // ------------------------------------------------------------------

    private String handleGetPresentationOverview() {
        if (getContextService() == null) {
            return "No presentation loaded. Use execute_commands with {\"type\":\"new\",\"themeId\":\"<id>\"} to create one.\n"
                + getThemeCatalog();
        }
        try {
            ContextService.PresentationContext ctx = getContextService().getPresentationContext();
            StringBuilder sb = new StringBuilder();
            sb.append("Slides: ").append(ctx.getSlideNumbers().size()).append("\n");
            sb.append("Slide size: ").append(com.excudo.core.model.SlideSize.of(
                orchestrator.getContext().map(c -> c.getDocument()).orElse(null)).describe()).append("\n");
            var library = orchestrator.getContext().map(c -> c.getDocument())
                .map(com.excudo.core.components.LibraryStore::read).orElse(null);
            var components = library == null ? java.util.Map.<String, com.excudo.core.components.ComponentDefinition>of()
                : library.components();
            if (!components.isEmpty()) {
                sb.append("Components (place-component):\n");
                for (var d : components.values()) {
                    sb.append("  ").append(d.name()).append(" - ")
                      .append(new com.excudo.core.model.units.Emu(d.width())).append(" x ")
                      .append(new com.excudo.core.model.units.Emu(d.height()))
                      .append(d.params().isEmpty() ? "" : ", parameters: " + String.join(", ", d.params().keySet()))
                      .append(d.uses().isEmpty() ? "" : ", uses " + String.join(", ", d.uses()))
                      .append("\n");
                }
            }
            if (library != null && !library.scripts().isEmpty()) {
                sb.append("Slide scripts (run_slide_script with name and values):\n");
                for (var s : library.scripts().values()) {
                    sb.append("  ").append(s.name()).append(" - ").append(s.specs().size()).append(" steps")
                      .append(s.params().isEmpty() ? "" : ", parameters: " + String.join(", ", s.params().keySet()))
                      .append(s.uses().isEmpty() ? "" : ", uses " + String.join(", ", s.uses()))
                      .append("\n");
                }
            }
            sb.append("Slide numbers: ").append(ctx.getSlideNumbers()).append("\n");
            // Include layout descriptions inline so the model can pick layouts
            // without needing a separate get_available_layouts call
            sb.append("Layouts (use exact layoutId in create commands):\n");
            try {
                List<LayoutInfo> layouts = getContextService().getAvailableLayoutsDetailed();
                for (LayoutInfo l : layouts) {
                    sb.append("  layoutId=\"").append(l.getLayoutId()).append("\" - ").append(l.getName());
                    sb.append(" (").append(l.getContentPlaceholderCount()).append(" content");
                    if (l.hasTitlePlaceholder()) sb.append("+title");
                    if (l.hasSubtitlePlaceholder()) sb.append("+subtitle");
                    sb.append(")\n");
                }
            } catch (Exception e) {
                sb.append("  ").append(ctx.getAvailableLayouts()).append("\n");
            }
            sb.append(getThemeCatalog());

            for (int slideNum : ctx.getSlideNumbers()) {
                try {
                    ContextService.SlideContext slideCtx = getContextService().getSlideContext(slideNum);
                    String title = "Untitled";
                    for (SlideShape shape : slideCtx.getSlideData().getShapeRegistry().getAllShapes()) {
                        if (shape.getName() != null
                                && shape.getName().toLowerCase().contains("title")
                                && shape.hasText()) {
                            title = shape.getTextContent();
                            break;
                        }
                    }
                    sb.append("Slide ").append(slideNum).append(": ").append(title).append("\n");
                } catch (Exception e) {
                    sb.append("Slide ").append(slideNum).append(": (error reading)\n");
                }
            }
            sb.append('\n');
            sb.append("TIP: to compose a slide that's structurally similar to an existing one, "
                + "use synthesize_slide_script(slideNumber=<source>) to get an indexed list of "
                + "canonical commands + a JSON array, edit the entries that should differ "
                + "(title text, geometry, animation params, etc), then run_slide_script "
                + "(slideNumber=<target>, script=<edited JSON>) to apply. Invariants reproduce "
                + "exactly -- far less agent effort than re-specifying every shape.\n");
            return sb.toString();
        } catch (Exception e) {
            return "Error getting overview: " + e.getMessage();
        }
    }

    private String handleGetSlideShapes(String toolInput) {
        if (getContextService() == null) {
            return "No presentation loaded. Create one first with the 'new-presentation' command.";
        }
        List<Integer> slideNumbers;
        try {
            slideNumbers = resolveSlideNumbers(toolInput);
        } catch (IllegalArgumentException e) {
            return "Error: " + e.getMessage();
        }
        if (slideNumbers.isEmpty()) {
            return "Error: pass either 'slideNumber' (integer) or 'slideNumbers' "
                + "(array of integers, or the string \"all\").";
        }

        StringBuilder sb = new StringBuilder(
            "Shapes are listed back to front: each is drawn over the ones before it.\n");
        for (int slideNumber : slideNumbers) {
            try {
                ContextService.SlideContext slideCtx = getContextService().getSlideContext(slideNumber);
                var registry = slideCtx.getSlideData().getShapeRegistry();
                sb.append("Slide ").append(slideNumber).append(":\n");
                for (SlideShape shape : registry.getAllShapes()) {
                    int depth = registry.getNestingDepth(shape.getSpid());
                    sb.append("  ");
                    for (int i = 0; i < depth; i++) sb.append("  ");
                    sb.append(shape.getSpid()).append(" ");
                    // Display "TEXT_BOX" when the OOXML cNvSpPr/@txBox marker
                    // is set -- preserves the authorial-intent distinction
                    // between a Text Box (Insert -> Text Box) and a styled
                    // rectangle that happens to contain text. Both are
                    // structurally RECTANGLE in the model.
                    sb.append(shape.isTextBox() ? "TEXT_BOX" : shape.getType().toString());
                    if (shape.getName() != null) sb.append(" \"").append(shape.getName()).append("\"");
                    sb.append("\n");
                    // Full paragraph-aware text (bullets and all), indented
                    // under the shape's one-liner. Routed through the single
                    // ShapeTextWriter so this view doesn't silently diverge
                    // from show-slide / show-shape like it used to.
                    if (shape.hasText()) {
                        String nested = (depth <= 0) ? "    " : "    ".repeat(depth + 1);
                        com.excudo.core.model.ShapeTextWriter.writeTo(shape, sb, nested);
                    }
                }
                // Hint that the dump cannot convey: pictorial content. The
                // text-only listing flattens images to "PICTURE" entries with
                // no visual cue; agents have been guessing about theme
                // problems when the missing context was just an image. Tag
                // the slide so the agent knows to call render_slide.
                if (slideHasImageContent(registry)) {
                    sb.append("  NOTE: slide contains image content -- ")
                      .append("call render_slide to see the visual.\n");
                }
            } catch (Exception e) {
                sb.append("Slide ").append(slideNumber).append(":\n");
                sb.append("  Error: ").append(e.getMessage()).append("\n");
            }
        }
        return sb.toString();
    }

    private String handleGetShapeDetail(String toolInput) {
        int slideNumber = getToolInputInt(toolInput, "slideNumber");
        int spid = getToolInputInt(toolInput, "spid");
        try {
            ContextService.SlideContext slideCtx = getContextService().getSlideContext(slideNumber);
            SlideShape shape = slideCtx.getSlideData().getShapeRegistry().getShape(spid);
            if (shape == null) {
                return "Shape SPID " + spid + " not found on slide " + slideNumber;
            }

            StringBuilder sb = new StringBuilder();
            sb.append("Shape Detail - SPID ").append(spid).append(" on slide ").append(slideNumber).append(":\n");
            sb.append("Type: ").append(shape.getType()).append("\n");
            if (shape.getName() != null) sb.append("Name: ").append(shape.getName()).append("\n");
            if (shape.getGeometry() != null) {
                ShapeGeometry g = shape.getGeometry();
                sb.append("Position: x=").append(g.getX()).append(" y=").append(g.getY()).append("\n");
                sb.append("Size: cx=").append(g.getWidth()).append(" cy=").append(g.getHeight()).append("\n");
            }
            if (shape.hasText()) {
                sb.append("Text:\n");
                com.excudo.core.model.ShapeTextWriter.writeTo(shape, sb, "  ");
                appendTextRuns(sb, slideNumber, shape);
            }

            ContextService.AnimationContext animCtx = getContextService().getAnimationContext(slideNumber);
            for (AnimationBinding binding : animCtx.getAnimationBindings()) {
                if (binding.getTargetSpid() == spid) {
                    sb.append("Animation: ").append(binding.getAnimationType())
                      .append(" | Duration: ").append(binding.getDuration()).append("\n");
                }
            }
            return sb.toString();
        } catch (Exception e) {
            return "Error getting shape detail: " + e.getMessage();
        }
    }

    /**
     * Per-run colour, font and size, resolved through placeholder / list-style
     * / theme inheritance, each tagged with where it came from. Default dark
     * text on a dark background went unnoticed because none of this was visible.
     * Consecutive runs with identical properties are merged.
     */
    private void appendTextRuns(StringBuilder sb, int slideNumber, SlideShape shape) {
        if (shape.getXmlElement() == null) return;
        List<com.excudo.core.introspection.TextRunInspector.RunReport> runs;
        try {
            runs = com.excudo.core.introspection.TextRunInspector.inspect(
                orchestrator.getContext().get().getDocument(), slideNumber, shape.getXmlElement(),
                orchestrator.getClrMap());
        } catch (Exception e) {
            sb.append("Text runs: unavailable (").append(e.getMessage()).append(")\n");
            return;
        }
        if (runs.isEmpty()) return;
        sb.append("Text runs (resolved value [where it comes from]):\n");
        int i = 0;
        while (i < runs.size()) {
            var first = runs.get(i);
            StringBuilder text = new StringBuilder(first.text());
            int j = i + 1;
            while (j < runs.size() && runs.get(j).paragraph() == first.paragraph() && sameStyle(runs.get(j), first)) {
                text.append(runs.get(j).text());
                j++;
            }
            String shown = text.toString().strip();
            if (shown.length() > 40) shown = shown.substring(0, 37) + "...";
            sb.append("  p").append(first.paragraph()).append(" \"").append(shown).append("\": ")
              .append("colour ").append(first.color().value()).append(" [").append(first.color().source()).append("]")
              .append(" | font ").append(first.font().value()).append(" [").append(first.font().source()).append("]")
              .append(" | ").append(first.size().value()).append("pt [").append(first.size().source()).append("]");
            if ("true".equals(first.bold().value())) sb.append(" | bold");
            if ("true".equals(first.italic().value())) sb.append(" | italic");
            sb.append("\n");
            i = j;
        }
    }

    /** One line: the distinct resolved text colours on the shape (get_shape_style). */
    private void appendTextColourSummary(StringBuilder sb, int slideNumber, int spid) {
        try {
            SlideShape shape = getContextService().getSlideContext(slideNumber)
                .getSlideData().getShapeRegistry().getShape(spid);
            if (shape == null || shape.getXmlElement() == null) return;
            var runs = com.excudo.core.introspection.TextRunInspector.inspect(
                orchestrator.getContext().get().getDocument(), slideNumber, shape.getXmlElement(),
                orchestrator.getClrMap());
            if (runs.isEmpty()) return;
            java.util.LinkedHashMap<String, String> colours = new java.util.LinkedHashMap<>();
            for (var r : runs) {
                if (!r.text().isBlank()) colours.putIfAbsent(r.color().value(), r.color().source());
            }
            if (colours.isEmpty()) return;
            List<String> parts = new ArrayList<>();
            colours.forEach((c, src) -> parts.add(c + " [" + src + "]"));
            sb.append("  text colour: ").append(String.join(", ", parts))
              .append(" (per run: get_shape_detail)").append('\n');
        } catch (Exception ignored) {
            // Style is still useful without the text summary
        }
    }

    private static boolean sameStyle(com.excudo.core.introspection.TextRunInspector.RunReport a,
                                     com.excudo.core.introspection.TextRunInspector.RunReport b) {
        return a.color().equals(b.color()) && a.font().equals(b.font()) && a.size().equals(b.size())
            && a.bold().equals(b.bold()) && a.italic().equals(b.italic());
    }

    private String getThemeCatalog() {
        try {
            List<com.excudo.core.themes.ThemeDefinition> themes =
                com.excudo.core.themes.ThemeManager.getAvailableThemes();
            StringBuilder sb = new StringBuilder("Themes:\n");
            for (com.excudo.core.themes.ThemeDefinition t : themes) {
                sb.append("  ").append(t.getId()).append(": ");
                sb.append(t.getDisplayName());
                sb.append(" (").append(t.getMajorFont());
                sb.append("/").append(t.getMinorFont()).append(")");
                if (t.isDarkBackground()) sb.append(" [dark]");
                sb.append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "Themes: minimal, corporate, academic, excudo\n";
        }
    }

    /**
     * Parse the {@code commands} argument of {@code get_command_schemas} into
     * a set of command names. Accepts three shapes so we're resilient to MCP
     * client quirks around array serialisation:
     * <ul>
     *   <li>JSON array: {@code ["save","load"]} — the canonical form.</li>
     *   <li>Stringified JSON array: {@code "[\"save\",\"load\"]"} — some MCP
     *       clients flatten arrays to strings before send.</li>
     *   <li>Comma-separated string: {@code "save, load"} — a natural shape
     *       an LLM might emit if confused about JSON boundaries.</li>
     *   <li>Bare string: {@code "save"} — single command.</li>
     * </ul>
     * Returns null when no usable names are found so the caller can treat it
     * as "no filter" (list everything).
     * <p>Package-private for direct unit testing.
     */
    static Set<String> parseRequestedCommands(JsonElement cmds) {
        if (cmds == null || cmds.isJsonNull()) return null;
        Set<String> out = new java.util.LinkedHashSet<>();

        if (cmds.isJsonArray()) {
            for (JsonElement el : cmds.getAsJsonArray()) {
                String s = el.getAsString().trim();
                if (!s.isEmpty()) out.add(s);
            }
            return out.isEmpty() ? null : out;
        }

        if (cmds.isJsonPrimitive()) {
            String s = cmds.getAsString().trim();
            if (s.isEmpty()) return null;

            // Stringified JSON array -- MCP clients sometimes flatten arrays.
            if (s.startsWith("[") && s.endsWith("]")) {
                try {
                    JsonElement parsed = com.google.gson.JsonParser.parseString(s);
                    if (parsed.isJsonArray()) {
                        for (JsonElement el : parsed.getAsJsonArray()) {
                            String name = el.getAsString().trim();
                            if (!name.isEmpty()) out.add(name);
                        }
                        return out.isEmpty() ? null : out;
                    }
                } catch (Exception ignored) {
                    // fall through; treat as literal below
                }
            }

            // Comma-separated
            if (s.contains(",")) {
                for (String part : s.split(",")) {
                    String name = part.trim();
                    if (!name.isEmpty()) out.add(name);
                }
                return out.isEmpty() ? null : out;
            }

            // Single bare name
            out.add(s);
            return out;
        }

        return null;
    }

    /**
     * Return a one-line summary of every LLM-enabled command. Cheap
     * alternative to get_command_schemas for discovery -- the agent can
     * scan the list, pick the 2-3 it needs, then fetch full parameters
     * via get_command_schemas.
     */
    private String handleListCommands(String toolInput) {
        // Dedup via identity -- a single CommandSchema may be registered
        // under multiple keys (e.g. "load" and "open" share one schema).
        java.util.Set<com.excudo.core.parsing.CommandSchema> seen =
            java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        List<com.excudo.core.parsing.CommandSchema> schemas = new ArrayList<>();
        for (com.excudo.core.parsing.CommandSchema s
                : com.excudo.core.parsing.CommandRegistry.getAllSchemas().values()) {
            if (seen.add(s)) schemas.add(s);
        }
        schemas.sort(java.util.Comparator.comparing(com.excudo.core.parsing.CommandSchema::getName));

        StringBuilder sb = new StringBuilder();
        sb.append("AVAILABLE COMMANDS (use with execute_commands, then get_command_schemas for parameters):\n\n");
        int count = 0;
        for (com.excudo.core.parsing.CommandSchema schema : schemas) {
            if (!schema.isLlmEnabled()) continue;
            count++;
            sb.append(schema.getName())
              .append(" — ")
              .append(schema.getDescription() == null ? "" : schema.getDescription())
              .append('\n');
        }
        sb.append('\n').append(count).append(" commands total.\n");
        return sb.toString();
    }

    /**
     * One command's parameter reference as the agent sees it. Shared with
     * arrange-mode memory, which keeps fetched entries across turns.
     */
    public static String formatCommandSchema(com.excudo.core.parsing.CommandSchema schema) {
        StringBuilder sb = new StringBuilder();
        sb.append(schema.getName()).append(":\n");
        for (com.excudo.core.parsing.Parameter<?> p : schema.getParameters()) {
            sb.append("  ").append(p.getEffectiveLlmName());
            sb.append(" (").append(p.getType()).append(")");
            if (p.isRequired()) sb.append(" REQUIRED");
            if (p.getDefaultValue() != null) sb.append(" default=").append(p.getDefaultValue());
            if (p.getValidValues() != null && !p.getValidValues().isEmpty()) {
                sb.append(" values=[").append(String.join("|", p.getValidValues())).append("]");
            }
            if (p.getDescription() != null && !p.getDescription().isEmpty()) {
                sb.append(" -- ").append(p.getDescription());
            }
            sb.append("\n");
        }
        String llmDesc = schema.getLlmDescription();
        if (llmDesc != null && !llmDesc.isEmpty()) {
            sb.append("  NOTE: ").append(llmDesc).append("\n");
        }
        return sb.toString();
    }

    private String handleGetCommandSchemas(String toolInput) {
        try {
            // Check if specific commands were requested (string, array, or omitted)
            Set<String> requested = null;
            if (toolInput != null && !toolInput.isEmpty()) {
                JsonObject input = JsonHelper.parseObject(toolInput);
                if (input.has("commands")) {
                    requested = parseRequestedCommands(input.get("commands"));
                }
            }

            StringBuilder sb = new StringBuilder();
            sb.append("COMMAND REFERENCE (use with execute_commands):\n\n");

            // Dedup same as list_commands (see there for reasoning).
            java.util.Set<com.excudo.core.parsing.CommandSchema> seenSchemas =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            List<com.excudo.core.parsing.CommandSchema> schemas = new ArrayList<>();
            for (com.excudo.core.parsing.CommandSchema s
                    : com.excudo.core.parsing.CommandRegistry.getAllSchemas().values()) {
                if (seenSchemas.add(s)) schemas.add(s);
            }
            schemas.sort(java.util.Comparator.comparing(com.excudo.core.parsing.CommandSchema::getName));

            Set<String> matched = new java.util.LinkedHashSet<>();

            for (com.excudo.core.parsing.CommandSchema schema : schemas) {
                if (!schema.isLlmEnabled()) continue;
                if (requested != null && !requested.contains(schema.getName())) continue;
                matched.add(schema.getName());
                sb.append(formatCommandSchema(schema)).append("\n");
            }

            // If the caller asked for specific names and any didn't match,
            // suggest fuzzy alternatives instead of returning an empty result.
            if (requested != null) {
                Set<String> unmatched = new java.util.LinkedHashSet<>(requested);
                unmatched.removeAll(matched);
                if (!unmatched.isEmpty()) {
                    // A name the agent asks about may actually be a top-level
                    // MCP tool (create_code_box, create_diagram, render_slide,
                    // etc.) rather than an execute_commands subcommand. The
                    // beta logs show the agent stuck in a loop when this
                    // distinction was opaque -- explain it explicitly so the
                    // agent knows to call the tool directly.
                    Set<String> topLevelToolNames = new java.util.HashSet<>();
                    for (var t : LLMToolDefinitions.getCoreTools()) topLevelToolNames.add(t.name());
                    for (var t : LLMToolDefinitions.getDeferredTools()) topLevelToolNames.add(t.name());

                    List<String> allLlmNames = schemas.stream()
                        .filter(com.excudo.core.parsing.CommandSchema::isLlmEnabled)
                        .map(com.excudo.core.parsing.CommandSchema::getName)
                        .toList();
                    sb.append("\nNo commands matched: ")
                      .append(String.join(", ", unmatched)).append("\n");
                    for (String name : unmatched) {
                        // Top-level MCP tool names are spelled with underscores
                        // (create_code_box) but agents sometimes ask in either
                        // form -- normalise dashes to underscores for the lookup.
                        String normalized = name.replace('-', '_');
                        if (topLevelToolNames.contains(normalized)) {
                            sb.append("  '").append(name).append("' is a top-level MCP tool, ")
                              .append("not an execute_commands subcommand. Call ")
                              .append("excudo:").append(normalized).append(" directly.\n");
                            continue;
                        }
                        List<String> suggestions =
                            com.excudo.core.utils.FuzzyMatcher.findTopMatches(name, allLlmNames, 3, 4);
                        if (!suggestions.isEmpty()) {
                            sb.append("  Did you mean for '").append(name).append("': ")
                              .append(String.join(", ", suggestions)).append("?\n");
                        }
                    }
                    sb.append("Call list_commands to see all available commands.\n");
                }
            }

            return sb.toString();
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleGetAvailableLayouts() {
        try {
            List<LayoutInfo> layouts = getContextService().getAvailableLayoutsDetailed();
            if (layouts.isEmpty()) {
                return "No layouts available.";
            }
            StringBuilder sb = new StringBuilder("Available layouts:\n");
            for (LayoutInfo layout : layouts) {
                sb.append("  ").append(layout.getLayoutId())
                  .append(" - ").append(layout.getName()).append("\n");
                // Inline placeholder geometry so agents can pick a layout
                // without instantiating a slide just to inspect its bounds.
                // EMU first (machine-parseable), then a parenthesized
                // inches summary for human reads.
                var geometries = layout.getPlaceholderGeometries();
                if (geometries != null && !geometries.isEmpty()) {
                    // The parser keeps a placeholder with an idx under both its
                    // type and its idx; list it once, by idx.
                    java.util.Set<String> typesWithIdx = new java.util.HashSet<>();
                    for (var g : geometries) {
                        if (!isTypeKeyed(g) && g.getPlaceholderType() != null) {
                            typesWithIdx.add(g.getPlaceholderType());
                        }
                    }
                    for (var g : geometries) {
                        if (isTypeKeyed(g) && typesWithIdx.contains(g.getPlaceholderType())) continue;
                        sb.append("    ");
                        String type = g.getPlaceholderType() != null ? g.getPlaceholderType() : "obj";
                        String label = isTypeKeyed(g) ? type : type + " idx=" + g.getPlaceholderIndex();
                        sb.append(label);
                        // Pad to a roughly consistent column width so the
                        // listing is scannable across layouts.
                        int padTo = 14;
                        for (int i = label.length(); i < padTo; i++) sb.append(' ');
                        sb.append(" @ (").append(g.getX()).append(", ").append(g.getY()).append(") ")
                          .append(g.getWidth()).append("x").append(g.getHeight()).append(" EMU")
                          .append(String.format("  (~%.2fin x ~%.2fin)",
                              new com.excudo.core.model.units.Emu(g.getWidth()).inches(), new com.excudo.core.model.units.Emu(g.getHeight()).inches()))
                          .append('\n');
                    }
                }
            }
            sb.append("Use the layoutId value (e.g. slideLayout1) when creating slides.");
            return sb.toString();
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    /** An entry the parser keyed by type ("type:title") rather than by idx. */
    private static boolean isTypeKeyed(com.excudo.core.model.PlaceholderGeometry g) {
        return g.getPlaceholderIndex() != null && g.getPlaceholderIndex().startsWith("type:");
    }

    private com.excudo.core.introspection.SlideIntrospector introspector() {
        return new com.excudo.core.introspection.SlideIntrospector(orchestrator);
    }

    private String handleGetShapeStyle(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            int spid = JsonHelper.getInt(input, "spid", 0);
            if (slideNumber <= 0 || spid <= 0) {
                return "Error: slideNumber and spid are required positive integers.";
            }
            com.excudo.core.model.ShapeStyle style = introspector().getShapeStyle(slideNumber, spid);
            if (style == null) {
                return "No shape found at slide " + slideNumber + ", SPID " + spid + ".";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Shape style for slide ").append(slideNumber).append(", SPID ").append(spid).append(":\n");
            sb.append("  fill: ").append(formatFill(style.getFill())).append('\n');
            sb.append("  line: ").append(formatLine(style.getLine())).append('\n');
            sb.append("  themeStyle: ").append(formatThemeStyleRef(style.getThemeStyle())).append('\n');
            appendTextColourSummary(sb, slideNumber, spid);
            return sb.toString();
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleGetTransition(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            if (slideNumber <= 0) {
                return "Error: slideNumber is required.";
            }
            com.excudo.core.introspection.TransitionDescriptor t =
                introspector().getTransition(slideNumber);
            if (t == null) {
                return "Slide " + slideNumber + " has no transition (slide, layout, and master all declare none).";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Transition for slide ").append(slideNumber).append(":\n");
            sb.append("  type: ").append(t.type().getUserFriendlyName()).append('\n');
            sb.append("  speed: ").append(t.speed()).append('\n');
            if (t.durationMs() != null) sb.append("  durationMs: ").append(t.durationMs()).append('\n');
            if (t.autoAdvanceMs() != null) sb.append("  autoAdvanceMs: ").append(t.autoAdvanceMs()).append('\n');
            sb.append("  source: ").append(t.source()).append(" (")
              .append(t.source() == com.excudo.core.introspection.TransitionDescriptor.Source.SLIDE
                  ? "explicit override on this slide"
                  : "inherited from " + t.source().name().toLowerCase())
              .append(")\n");
            return sb.toString();
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleGetLayoutBaseline(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            if (slideNumber <= 0) {
                return "Error: slideNumber is required.";
            }
            com.excudo.core.introspection.LayoutBaseline baseline =
                introspector().getLayoutBaseline(slideNumber);
            if (baseline == null) {
                return "No layout baseline resolvable for slide " + slideNumber + ".";
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Layout baseline for slide ").append(slideNumber).append(":\n");
            sb.append("  layout: ").append(baseline.layout().getLayoutId())
              .append(" - ").append(baseline.layout().getName()).append('\n');
            sb.append("  placeholders: ").append(baseline.layout().getPlaceholderGeometries().size()).append('\n');
            sb.append("  masterStyles: ").append(baseline.masterStyles().size())
              .append(" group(s) -- ").append(baseline.masterStyles().keySet()).append('\n');
            sb.append("  colorMap entries: ").append(baseline.colorMap().size()).append('\n');
            sb.append("  backgroundHex: ")
              .append(baseline.backgroundHex() != null ? baseline.backgroundHex() : "(inherited)")
              .append('\n');
            return sb.toString();
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleGetGroupBounds(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            int groupSpid = JsonHelper.getInt(input, "groupSpid", 0);
            if (slideNumber <= 0 || groupSpid <= 0) {
                return "Error: slideNumber and groupSpid are required positive integers.";
            }
            com.excudo.core.model.ShapeGeometry geom =
                introspector().getGroupBounds(slideNumber, groupSpid);
            if (geom == null) {
                return "No group found at slide " + slideNumber + ", SPID " + groupSpid
                    + ". Confirm the SPID targets a GROUP-type shape.";
            }
            return String.format("Group bounds (slide %d, SPID %d): "
                    + "x=%d y=%d w=%d h=%d rot=%d (EMU, 60000ths of a degree)",
                slideNumber, groupSpid,
                geom.getX(), geom.getY(), geom.getWidth(), geom.getHeight(), geom.getRotation());
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleSynthesizeSlideScript(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            if (slideNumber <= 0) {
                return "Error: slideNumber is required (positive integer).";
            }
            com.excudo.core.commands.readonly.SynthesizeSlideScriptCommand cmd =
                new com.excudo.core.commands.readonly.SynthesizeSlideScriptCommand(slideNumber, orchestrator);
            try {
                commandInvoker.executeCommand(cmd);
            } catch (com.excudo.core.commands.CommandExecutionException e) {
                return "Error synthesizing script: " + e.getMessage();
            }
            StringBuilder sb = new StringBuilder();
            sb.append("Synthesized script for slide ").append(slideNumber)
              .append(" (").append(cmd.getSpecCount()).append(" command")
              .append(cmd.getSpecCount() == 1 ? "" : "s").append("):\n");
            sb.append(cmd.getScriptSummary());
            if (!cmd.getWarnings().isEmpty()) {
                sb.append("\nWarnings (deltas the synthesizer couldn't express -- these won't ")
                  .append("round-trip through run_slide_script):\n");
                for (String w : cmd.getWarnings()) sb.append("  - ").append(w).append('\n');
            }
            sb.append("\nJSON for run_slide_script (copy verbatim or edit specific entries):\n");
            sb.append(cmd.getScriptJson());
            sb.append("\n\nWorkflow: to compose a structurally-similar slide, create a fresh ")
              .append("target slide with the same layout, then call run_slide_script on the ")
              .append("target after editing the entries that differ (title text, geometry, ")
              .append("animation params, etc). SPIDs are automatically remapped.");
            return sb.toString();
        } catch (Exception e) {
            return "Error synthesizing script: " + e.getMessage();
        }
    }

    private String handleCreateDiagram(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            String mermaid = JsonHelper.getString(input, "mermaid");
            if (slideNumber <= 0) {
                return "Error: slideNumber is required (positive integer).";
            }
            if (mermaid == null || mermaid.isBlank()) {
                return "Error: 'mermaid' field is required and must contain valid mermaid syntax";
            }
            Long xOrNull = emu(input, "x");
            Long yOrNull = emu(input, "y");
            Long wOrNull = emu(input, "width");
            Long hOrNull = emu(input, "height");

            com.excudo.core.commands.mutating.slide.CreateMermaidDiagramCommand cmd =
                new com.excudo.core.commands.mutating.slide.CreateMermaidDiagramCommand(
                    slideNumber, mermaid, xOrNull, yOrNull, wOrNull, hOrNull, orchestrator);
            try {
                commandInvoker.executeCommand(cmd);
            } catch (com.excudo.core.commands.CommandExecutionException e) {
                return "Error creating mermaid diagram: " + e.getMessage();
            }
            return cmd.getResultSummary();
        } catch (Exception e) {
            return "Error creating mermaid diagram: " + e.getMessage();
        }
    }

    private String handleCreateCodeBox(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            String code = JsonHelper.getString(input, "code");
            String language = JsonHelper.getString(input, "language");
            if (slideNumber <= 0) {
                return "Error: slideNumber is required (positive integer).";
            }
            if (code == null || code.isEmpty()) {
                return "Error: 'code' is required";
            }
            long x = input.has("x") ? emu(input, "x") : 838200L;
            long y = input.has("y") ? emu(input, "y") : 1825625L;
            Long widthOrNull = emu(input, "width");
            Long heightOrNull = emu(input, "height");
            String lineNumberColor = JsonHelper.getString(input, "lineNumberColor");
            Integer fontSize = input.has("fontSize") ? JsonHelper.getInt(input, "fontSize", 12) : null;

            com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand cmd =
                new com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand(
                    slideNumber, code, language, x, y, widthOrNull, heightOrNull,
                    lineNumberColor, orchestrator)
                .withOptions(new com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand.Options(
                    JsonHelper.getString(input, "style"), fontSize, JsonHelper.getString(input, "title")));
            try {
                commandInvoker.executeCommand(cmd);
            } catch (com.excudo.core.commands.CommandExecutionException e) {
                return "Error creating code box: " + e.getMessage();
            }

            Integer groupSpid = cmd.getGroupSpid();
            String langDesc = cmd.getLanguage();
            int lineCount = cmd.getLineCount();
            if (groupSpid != null) {
                StringBuilder made = new StringBuilder("Created code box on slide " + slideNumber
                    + " (group SPID " + groupSpid + ")."
                    + " Language: " + langDesc + ", " + lineCount + " lines."
                    + " Use SPID " + groupSpid + " to move or resize the entire code box,"
                    + " and as targetSpid for highlight-code.");
                for (String w : cmd.getWarnings()) made.append("\nWARNING: ").append(w);
                return made.toString();
            }
            // Grouping failed but the panels exist as siblings.
            java.util.List<Integer> spids = cmd.getAllocatedSpids();
            return "Created code box on slide " + slideNumber
                + ": line numbers (SPID " + spids.get(0) + ") + code (SPID " + spids.get(1) + ")."
                + " Language: " + langDesc + ", " + lineCount + " lines.";
        } catch (Exception e) {
            return "Error creating code box: " + e.getMessage();
        }
    }

    /**
     * Undo (or redo) the last {@code commands} changes, newest first: each
     * command an execute_commands batch ran counts as one, as does a whole
     * run_slide_script or create_code_box. Read-only commands on the way
     * (synthesize, render) are stepped over without counting.
     */
    private String handleUndoRedo(String toolInput, boolean undo) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int wanted = JsonHelper.getInt(input, "commands", 1);
            if (wanted < 1) return "Error: commands is how many to " + (undo ? "undo" : "redo") + ", 1 or more.";
            String verb = undo ? "Undid" : "Redid";
            List<String> done = new ArrayList<>();
            while (done.size() < wanted) {
                Command next = undo ? commandInvoker.peekUndo() : commandInvoker.peekRedo();
                if (next == null) break;
                boolean readOnly = next.getClass().getPackageName().endsWith(".readonly");
                try {
                    if (!(undo ? commandInvoker.undo() : commandInvoker.redo())) break;
                } catch (com.excudo.core.commands.CommandExecutionException e) {
                    return (done.isEmpty() ? "" : verb + " " + done.size() + ": " + String.join("; ", done) + ". Then ")
                        + "couldn't " + (undo ? "undo " : "redo ") + next.getDescription() + ": " + e.getMessage();
                }
                if (!readOnly) done.add(next.getDescription());
            }
            StringBuilder out = new StringBuilder();
            if (done.isEmpty()) out.append("Nothing to ").append(undo ? "undo." : "redo.");
            else out.append(verb).append(' ').append(done.size()).append(done.size() == 1 ? " change: " : " changes: ")
                .append(String.join("; ", done)).append('.');
            if (done.size() > 0 && done.size() < wanted) out.append(" That was all there was.");
            Command after = undo ? commandInvoker.peekUndo() : commandInvoker.peekRedo();
            Command other = undo ? commandInvoker.peekRedo() : commandInvoker.peekUndo();
            if (after != null) out.append("\nNext ").append(undo ? "undo" : "redo").append(": ").append(after.getDescription());
            if (other != null) out.append("\n").append(undo ? "redo" : "undo").append(" would ")
                .append(undo ? "bring back" : "take back").append(": ").append(other.getDescription());
            return out.toString();
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleRunSlideScript(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 0);
            String scriptJson = JsonHelper.getString(input, "script");
            String name = JsonHelper.getString(input, "name");
            if (slideNumber <= 0) {
                return "Error: slideNumber is required (positive integer).";
            }
            boolean hasScript = scriptJson != null && !scriptJson.isBlank();
            boolean hasName = name != null && !name.isBlank();
            if (hasScript == hasName) {
                return "Error: pass either script (a JSON array of CommandSpec objects) or name (a slide script "
                    + "stored with save-slide-script), not " + (hasScript ? "both." : "neither.");
            }
            if (hasName) {
                // A stored script, with values written in
                var doc = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"))
                    .getDocument();
                java.util.Map<String, String> values = new java.util.LinkedHashMap<>();
                if (input.has("values")) {
                    com.google.gson.JsonElement v = input.get("values");
                    if (v.isJsonPrimitive()) v = com.google.gson.JsonParser.parseString(v.getAsString());
                    if (!v.isJsonObject()) return "Error: values must be a JSON object of parameter to value.";
                    v.getAsJsonObject().entrySet().forEach(e -> values.put(e.getKey(), e.getValue().getAsString()));
                }
                scriptJson = com.excudo.core.components.Components.fill(
                    com.excudo.core.components.LibraryStore.script(doc, name), values);
            }
            com.excudo.core.commands.mutating.slide.RunSlideScriptCommand cmd =
                new com.excudo.core.commands.mutating.slide.RunSlideScriptCommand(
                    slideNumber, scriptJson, orchestrator, displayAdapter);
            try {
                commandInvoker.executeCommand(cmd);
            } catch (com.excudo.core.commands.CommandExecutionException e) {
                return "Script run FAILED on slide " + slideNumber + ": " + e.getMessage();
            }
            StringBuilder ran = new StringBuilder("Ran ").append(cmd.getAppliedSpecCount()).append(" spec")
                .append(cmd.getAppliedSpecCount() == 1 ? "" : "s")
                .append(" on slide ").append(slideNumber).append(". All successful (undoable).");
            if (!cmd.getRuntimeWarnings().isEmpty()) {
                for (String w : cmd.getRuntimeWarnings()) ran.append("\nWARNING: ").append(w);
            }
            return ran.toString();
        } catch (Exception e) {
            return "Error running script: " + e.getMessage();
        }
    }

    private String formatFill(com.excudo.core.model.ShapeFill fill) {
        if (fill == null) return "(inherit)";
        return switch (fill.getType()) {
            case SOLID -> "solid " + formatColor(fill.getColor());
            case NO_FILL -> "none";
            case GRADIENT -> "gradient";
        };
    }

    private String formatLine(com.excudo.core.model.ShapeLine line) {
        if (line == null) return "(inherit)";
        StringBuilder sb = new StringBuilder();
        if (line.getWidthEMU() != null && line.getWidthEMU() > 0) {
            sb.append(line.getWidthEMU()).append(" EMU ");
        }
        sb.append(line.getDashStyle() != null ? line.getDashStyle() : "solid");
        if (line.getColor() != null) {
            sb.append(' ').append(formatColor(line.getColor()));
        }
        return sb.toString();
    }

    private String formatColor(com.excudo.core.model.TextColor c) {
        if (c == null) return "(no color)";
        return c.isScheme() ? "scheme:" + c.getSchemeVal() : "#" + c.getHexVal();
    }

    private String formatThemeStyleRef(com.excudo.core.model.ThemeStyleRef ref) {
        if (ref == null) return "(default)";
        if (ref == com.excudo.core.model.ThemeStyleRef.NONE) return "none (text box)";
        return String.format("lnRef idx=%d(%s), fillRef idx=%d(%s), effectRef idx=%d(%s), fontRef idx=%s(%s)",
            ref.getLineRefIdx(), ref.getLineColor(),
            ref.getFillRefIdx(), ref.getFillColor(),
            ref.getEffectRefIdx(), ref.getEffectColor(),
            ref.getFontRefIdx(), ref.getFontColor());
    }

    private String handleListAnimationTypes() {
        StringBuilder sb = new StringBuilder();
        sb.append("Animation effects grouped by category. Use these with the `animation-type` ");
        sb.append("parameter on add-animation.\n\n");

        sb.append("ENTRANCE (reveal content):\n");
        appendAnimationCategory(sb, AnimationType.getEntranceTypes(), false);

        sb.append("\nEMPHASIS (highlight existing content):\n");
        appendAnimationCategory(sb, AnimationType.getEmphasisTypes(), false);

        sb.append("\nEXIT (remove content):\n");
        // Excudo doesn't carry separate FADE_OUT / FLY_OUT enum values --
        // the same effect type is reused with `direction=out` on add-animation.
        // Make that explicit so agents don't read the entrance description
        // and assume the effect always reveals.
        sb.append("  (Same effect names as ENTRANCE; pass direction=out on add-animation ");
        sb.append("to use them as exit animations. The descriptions below apply to the ");
        sb.append("MOTION SHAPE -- direction governs whether the shape reveals or hides.)\n");
        appendAnimationCategory(sb, AnimationType.getExitTypes(), false);

        sb.append("\nMOTION PATHS (move along a path):\n");
        AnimationType[] motions = Arrays.stream(AnimationType.values())
            .filter(AnimationType::isMotionPath)
            .toArray(AnimationType[]::new);
        appendAnimationCategory(sb, motions, false);

        return sb.toString();
    }

    private void appendAnimationCategory(StringBuilder sb, AnimationType[] types, boolean unused) {
        for (AnimationType type : types) {
            sb.append("  ").append(type.getUserFriendlyName());
            String guidance = type.getLlmGuidance();
            if (guidance != null && !guidance.isEmpty()) {
                sb.append(" - ").append(guidance);
            }
            sb.append('\n');
        }
    }

    private String handleListShapeTypes() {
        StringBuilder sb = new StringBuilder();
        sb.append("Shape types valid as the `shape-type` / `shapeType` parameter on add-shape. ");
        sb.append("Each row: enum name -> OOXML preset (or '-' for meta types). ");
        sb.append("TEXT_BOX / TEXTBOX are accepted aliases for a plain RECTANGLE with no fill/line.\n\n");

        // Group by the comments in the SlideShape.ShapeType enum so the
        // listing matches the way agents reason about shape categories
        // (basic shapes, rectangle variants, arrows, flowchart, etc).
        // Keys are stable category labels; values are predicates over the
        // enum constant name.
        java.util.LinkedHashMap<String, java.util.function.Predicate<String>> groups =
            new java.util.LinkedHashMap<>();
        groups.put("Meta", n ->
            n.equals("PLACEHOLDER") || n.equals("PICTURE") || n.equals("GROUP")
                || n.equals("CONNECTION") || n.equals("CUSTOM_GEOMETRY"));
        groups.put("Flowchart", n -> n.startsWith("FLOWCHART_"));
        groups.put("Action buttons", n -> n.startsWith("ACTION_BUTTON_"));
        groups.put("Stars and explosions", n -> n.startsWith("STAR_") || n.startsWith("IRREGULAR_SEAL_"));
        groups.put("Arrow callouts", n -> n.contains("ARROW_CALLOUT"));
        groups.put("Arrows", n -> n.contains("ARROW"));
        groups.put("Other callouts", n -> n.contains("CALLOUT"));
        groups.put("Connectors", n -> n.contains("CONNECTOR"));
        groups.put("Brackets and braces", n -> n.contains("BRACKET") || n.contains("BRACE"));
        groups.put("Math symbols", n -> n.equals("PLUS") || n.equals("MINUS") || n.equals("MULTIPLY")
            || n.equals("DIVIDE") || n.equals("EQUAL") || n.equals("NOT_EQUAL"));

        java.util.Set<SlideShape.ShapeType> categorized = new java.util.HashSet<>();
        for (var entry : groups.entrySet()) {
            java.util.List<SlideShape.ShapeType> hits =
                Arrays.stream(SlideShape.ShapeType.values())
                    .filter(t -> entry.getValue().test(t.name()))
                    .filter(t -> !categorized.contains(t))
                    .toList();
            if (hits.isEmpty()) continue;
            sb.append(entry.getKey()).append(":\n");
            for (SlideShape.ShapeType t : hits) {
                appendShapeTypeRow(sb, t);
                categorized.add(t);
            }
            sb.append('\n');
        }

        // Anything not pulled into a named group lands in "Basic / other".
        java.util.List<SlideShape.ShapeType> rest =
            Arrays.stream(SlideShape.ShapeType.values())
                .filter(t -> !categorized.contains(t))
                .toList();
        if (!rest.isEmpty()) {
            sb.append("Basic shapes / other:\n");
            for (SlideShape.ShapeType t : rest) appendShapeTypeRow(sb, t);
        }

        return sb.toString();
    }

    private static void appendShapeTypeRow(StringBuilder sb, SlideShape.ShapeType t) {
        sb.append("  ").append(t.name());
        String preset = t.getOoxmlPreset();
        sb.append(" -> ").append(preset != null ? preset : "-");
        sb.append('\n');
    }

    private String handleListTriggerTypes() {
        StringBuilder sb = new StringBuilder();
        sb.append("Animation trigger types. Pass one of these as the `animationGroup` parameter on add-animation.\n\n");
        sb.append("  on-click        Fires on the next user click. Each on-click animation advances ");
        sb.append("the click sequence by one. Default for most authored decks.\n");
        sb.append("  with-previous   Fires simultaneously with the preceding animation. No extra click ");
        sb.append("needed. Use for bundling coordinated motion (e.g. a title fading in while a subtitle ");
        sb.append("slides up).\n");
        sb.append("  after-previous  Fires automatically after the preceding animation completes. No ");
        sb.append("extra click needed. Use for sequential reveals where the agent wants pacing without ");
        sb.append("requiring the presenter to click for each step.\n");
        return sb.toString();
    }

    /** Easing, repeat and auto-reverse in add-animation's own terms. */
    private static void appendTiming(StringBuilder sb, AnimationBinding binding) {
        int accel = binding.getAcceleration();
        int decel = binding.getDeceleration();
        if (accel > 0 || decel > 0) {
            String named = accel == 100 && decel == 0 ? "ease-in"
                : accel == 0 && decel == 100 ? "ease-out"
                : accel == 50 && decel == 50 ? "ease-in-out" : null;
            sb.append(" | easing ").append(named != null ? named
                : "accel " + accel + "% decel " + decel + "%");
        }
        if (binding.getRepeatCount() == -1) {
            sb.append(" | repeat until-end");
        } else if (binding.getRepeatCount() > 1) {
            sb.append(" | repeat ").append(binding.getRepeatCount());
        }
        if (binding.isAutoReverse()) sb.append(" | autoReverse");
    }

    /**
     * A position or size as the commands take it: EMU, or with a unit
     * ("1in", "72pt", "96px"); a bare number under 10000 is points. Null if
     * absent.
     */
    private static Long emu(com.google.gson.JsonObject input, String key) {
        if (!input.has(key) || input.get(key).isJsonNull()) return null;
        return com.excudo.core.geometry.UnitParser.parseToEmu(input.get(key).getAsString());
    }

    private String handleGetSlideAnimations(String toolInput) {
        List<Integer> slideNumbers;
        try {
            slideNumbers = resolveSlideNumbers(toolInput);
        } catch (IllegalArgumentException e) {
            return "Error: " + e.getMessage();
        }
        if (slideNumbers.isEmpty()) {
            return "Error: pass either 'slideNumber' (integer) or 'slideNumbers' "
                + "(array of integers, or the string \"all\").";
        }

        StringBuilder sb = new StringBuilder();
        for (int slideNumber : slideNumbers) {
            try {
                ContextService.AnimationContext animCtx = getContextService().getAnimationContext(slideNumber);
                sb.append("Animations on slide ").append(slideNumber).append(":\n");
                if (animCtx.getAnimationBindings().isEmpty()) {
                    sb.append("  (none)\n");
                } else {
                    // Format: id <cTn> | Target SPID <n> | <type> | <trigger> | <duration> [| extras]
                    // The id is what remove-animation / update-animation take.
                    // Trigger comes from animationGroup ("on-click"/"with-previous"/"after-previous").
                    for (AnimationBinding binding : animCtx.getAnimationBindings()) {
                        sb.append("  id ").append(binding.getTimingNodeId() > 0
                            ? String.valueOf(binding.getTimingNodeId()) : "?");
                        sb.append(" | Target SPID ").append(binding.getTargetSpid());
                        sb.append(" | ").append(binding.getAnimationType());
                        if (binding.isExitAnimation()) sb.append(" (exit)");
                        sb.append(" | ").append(binding.getAnimationGroup());
                        if (startsOnSlideOpen(slideNumber, binding.getTimingNodeId())) {
                            sb.append(" (starts when the slide opens)");
                        }
                        sb.append(" | ").append(formatAnimationMs(binding.getDuration()));
                        String delay = binding.getDelay();
                        if (delay != null && !delay.isEmpty() && !"0".equals(delay)
                                && !"indefinite".equals(delay)) {
                            sb.append(" | delay ").append(formatAnimationMs(delay));
                        }
                        if (binding.isParagraphLevelAnimation()) {
                            sb.append(" | ").append(describeParagraphTarget(slideNumber, binding));
                        } else if (binding.isCharacterRangeAnimation()) {
                            sb.append(" | ").append(describeCharacterTarget(slideNumber, binding));
                        }
                        for (Map.Entry<String, String> param : binding.getEffectParams().entrySet()) {
                            String key = param.getKey();
                            if (AnimationBinding.PARAM_DELAY_MS.equals(key)
                                    || AnimationBinding.PARAM_DURATION_MS.equals(key)) continue;
                            if (AnimationBinding.PARAM_TRANSPARENCY.equals(key)) {
                                sb.append(" | transparency ").append(param.getValue()).append("%");
                            } else if (AnimationBinding.PARAM_TEXT_BY.equals(key)) {
                                sb.append(" | textBy ").append("lt".equals(param.getValue()) ? "letter" : "word");
                            } else if (AnimationBinding.PARAM_LINEAR.equals(key)) {
                                sb.append(" | easing linear");
                            } else if (AnimationBinding.PARAM_BOUNCE.equals(key)) {
                                sb.append(" | bounce");
                            } else if (AnimationBinding.PARAM_ROTATION_DEGREES.equals(key)) {
                                sb.append(" | degrees ").append(param.getValue());
                            } else {
                                sb.append(" | ").append(key).append(" ").append(param.getValue());
                            }
                        }
                        appendTiming(sb, binding);
                        sb.append("\n");
                    }
                }
            } catch (Exception e) {
                sb.append("Animations on slide ").append(slideNumber).append(":\n");
                sb.append("  Error: ").append(e.getMessage()).append("\n");
            }
        }
        return sb.toString();
    }

    /**
     * "paragraph 2 \"Second bullet\"" or "paragraphs 0-1 \"First\" / \"Second\"":
     * the 0-based range an animation targets (what add-animation's
     * paragraphStart/paragraphEnd take) plus the text, so the agent can tell
     * which bullets animate without cross-referencing the shape listing.
     */
    private String describeParagraphTarget(int slideNumber, AnimationBinding binding) {
        int start = binding.getParagraphStart();
        int end = binding.getParagraphEnd();
        StringBuilder sb = new StringBuilder(start == end
            ? "paragraph " + start : "paragraphs " + start + "-" + end);
        try {
            SlideShape shape = getContextService().getSlideContext(slideNumber)
                .getSlideData().getShapeRegistry().getShape(binding.getTargetSpid());
            if (shape == null) return sb.toString();
            // OOXML indexing (empty paragraphs count), matching p:pRg
            List<String> paragraphs = shape.getOoxmlParagraphs();
            int count = paragraphs.size();
            if (count == 0) return sb.toString();
            String sep = " ";
            for (int i = start; i <= end && i < count; i++) {
                String text = paragraphs.get(i).strip();
                if (text.isEmpty()) text = "(empty paragraph)";
                if (text.length() > 60) text = text.substring(0, 57) + "...";
                sb.append(sep).append('"').append(text).append('"');
                sep = " / ";
            }
            if (end >= count) sb.append(" (shape has only ").append(count).append(" paragraphs)");
        } catch (Exception e) {
            // Range alone is still useful; text is best-effort
        }
        return sb.toString();
    }

    /**
     * "chars 0-59 = paragraphs 0-1 \"CI pipeline\" / \"Every commit...\"": a
     * character-range target (PowerPoint writes these when an effect is applied
     * to selected text) and the paragraphs it overlaps. A range over several
     * paragraphs is flagged: PowerPoint plays it unreliably (some of the text
     * shows from the start), and the fix is one paragraph-level effect each.
     */
    private String describeCharacterTarget(int slideNumber, AnimationBinding binding) {
        int start = binding.getCharStart();
        int end = binding.getCharEnd();
        StringBuilder sb = new StringBuilder("chars " + start + "-" + end);
        try {
            SlideShape shape = getContextService().getSlideContext(slideNumber)
                .getSlideData().getShapeRegistry().getShape(binding.getTargetSpid());
            if (shape == null) return sb.toString();
            List<String> paragraphs = shape.getOoxmlParagraphs();
            // Paragraph k spans [offset, offset + length]; the break after it counts one char
            List<Integer> covered = new ArrayList<>();
            int offset = 0;
            for (int k = 0; k < paragraphs.size(); k++) {
                int pEnd = offset + paragraphs.get(k).length() + 1;
                if (offset < end && pEnd > start) covered.add(k);
                offset = pEnd;
            }
            if (covered.isEmpty()) return sb.toString();
            int first = covered.get(0);
            int last = covered.get(covered.size() - 1);
            sb.append(" = ").append(first == last ? "paragraph " + first : "paragraphs " + first + "-" + last);
            String sep = " ";
            for (int k : covered) {
                String text = paragraphs.get(k).strip();
                if (text.isEmpty()) text = "(empty paragraph)";
                if (text.length() > 60) text = text.substring(0, 57) + "...";
                sb.append(sep).append('"').append(text).append('"');
                sep = " / ";
            }
            if (first != last) {
                sb.append(" [WARNING: one effect over several paragraphs plays unreliably in ")
                  .append("PowerPoint -- replace it with one paragraph-level effect per paragraph]");
            }
        } catch (Exception e) {
            // Range alone is still useful; text is best-effort
        }
        return sb.toString();
    }

    /** "500" -> "500ms"; "indefinite" is a transparency that changes at once and stays for the rest of the slide. */
    private static String formatAnimationMs(String value) {
        if (value == null || value.isEmpty()) return "0ms";
        if (com.excudo.xml.writers.animations.EmphasisEffectFactory.AT_ONCE.equals(value)) return "at once, and stays";
        return value.chars().allMatch(Character::isDigit) ? value + "ms" : value;
    }

    /**
     * Resolve a slide-set argument from tool input. Accepts:
     * <ul>
     *   <li>{@code slideNumber}: a single integer</li>
     *   <li>{@code slideNumbers}: a JSON array of integers</li>
     *   <li>{@code slideNumbers}: a string in any of these forms:
     *     <ul>
     *       <li>{@code "all"} — every slide in the presentation</li>
     *       <li>{@code "1-10"} — inclusive range</li>
     *       <li>{@code "1,3,5-9,12"} — comma-separated mix of singles and ranges</li>
     *     </ul>
     *   </li>
     * </ul>
     * Returns the resolved slide numbers in caller order (document order for
     * {@code "all"}, range-expanded order otherwise). Empty list when neither
     * key is present.
     *
     * @throws IllegalArgumentException when {@code slideNumbers} is present
     *         but malformed (not an array/string, contains non-integers,
     *         range endpoints reversed or non-numeric, etc).
     */
    private List<Integer> resolveSlideNumbers(String toolInput) {
        JsonObject obj;
        try {
            obj = JsonHelper.parseObject(toolInput);
        } catch (IllegalArgumentException e) {
            return Collections.emptyList();
        }
        JsonElement numbersEl = obj.get("slideNumbers");
        if (numbersEl != null && !numbersEl.isJsonNull()) {
            if (numbersEl.isJsonPrimitive() && numbersEl.getAsJsonPrimitive().isString()) {
                numbersEl = unwrapEncodedJson(numbersEl.getAsString());
            }
            if (numbersEl.isJsonPrimitive() && numbersEl.getAsJsonPrimitive().isString()) {
                return parseSlideNumberString(numbersEl.getAsString());
            }
            if (!numbersEl.isJsonArray()) {
                throw new IllegalArgumentException(
                    "'slideNumbers' must be an array of integers or a string "
                    + "(\"all\", \"1-10\", or \"1,3,5-9\").");
            }
            List<Integer> result = new ArrayList<>();
            for (JsonElement el : numbersEl.getAsJsonArray()) {
                try {
                    result.add(el.getAsInt());
                } catch (Exception e) {
                    throw new IllegalArgumentException(
                        "'slideNumbers' entries must be integers, got: " + el);
                }
            }
            return result;
        }
        JsonElement singleEl = obj.get("slideNumber");
        if (singleEl != null && !singleEl.isJsonNull()) {
            try {
                return List.of(singleEl.getAsInt());
            } catch (Exception e) {
                throw new IllegalArgumentException(
                    "'slideNumber' must be an integer, got: " + singleEl);
            }
        }
        return Collections.emptyList();
    }

    /**
     * A value some clients send JSON-encoded a second time: "\"1-3\"" for
     * "1-3", or "[1,2]" for [1,2]. Returns the decoded value, or the string
     * itself when it isn't encoded JSON.
     */
    private static JsonElement unwrapEncodedJson(String raw) {
        String t = raw.trim();
        if (t.startsWith("\"") || t.startsWith("[")) {
            try {
                JsonElement decoded = com.google.gson.JsonParser.parseString(t);
                if (decoded.isJsonArray()
                        || (decoded.isJsonPrimitive() && decoded.getAsJsonPrimitive().isString())) {
                    return decoded;
                }
            } catch (RuntimeException ignored) {
                // not JSON: parse it as written
            }
        }
        return new com.google.gson.JsonPrimitive(raw);
    }

    /**
     * Parse a string slide-set: {@code "all"}, a single number, an inclusive
     * range like {@code "5-9"}, or a comma-separated mix like
     * {@code "1,3,5-9,12"}. Whitespace tolerated.
     *
     * @throws IllegalArgumentException on any malformed segment so the agent
     *         gets a precise complaint rather than a silent dropped slide.
     */
    private List<Integer> parseSlideNumberString(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException(
                "'slideNumbers' string cannot be empty.");
        }
        String trimmed = raw.trim();
        if ("all".equalsIgnoreCase(trimmed)) {
            return orchestrator.getContext()
                .map(c -> new ArrayList<>(c.getDocument().getSlideNumbers()))
                .orElseGet(ArrayList::new);
        }
        List<Integer> out = new ArrayList<>();
        for (String segment : trimmed.split(",")) {
            String s = segment.trim();
            if (s.isEmpty()) continue;
            int dash = s.indexOf('-');
            if (dash < 0) {
                try {
                    out.add(Integer.parseInt(s));
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(
                        "'slideNumbers' segment must be an integer, got: '" + s + "'");
                }
            } else {
                String startStr = s.substring(0, dash).trim();
                String endStr = s.substring(dash + 1).trim();
                int start, end;
                try {
                    start = Integer.parseInt(startStr);
                    end = Integer.parseInt(endStr);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException(
                        "'slideNumbers' range endpoints must be integers, got: '" + s + "'");
                }
                if (end < start) {
                    throw new IllegalArgumentException(
                        "'slideNumbers' range end must be >= start, got: '" + s + "'");
                }
                for (int i = start; i <= end; i++) out.add(i);
            }
        }
        return out;
    }

    /**
     * True iff the slide carries any pictorial content the agent can't see
     * from the text-only {@code get_slide_shapes} dump. Catches both
     * standalone {@code p:pic} pictures and any shape that uses
     * {@code <a:blipFill>} as its fill (image-filled rectangles, etc).
     *
     * <p>Surface this as a hint so the agent calls {@code render_slide} when
     * it needs to reason about the visual — agents have been suspecting
     * theme breakage when the real issue was an unrendered image.
     */
    private static boolean slideHasImageContent(
            com.excudo.core.model.ShapeRegistry registry) {
        for (SlideShape shape : registry.getAllShapes()) {
            if (shape.getType() == SlideShape.ShapeType.PICTURE) return true;
            org.w3c.dom.Element el = shape.getXmlElement();
            if (el != null && el.getElementsByTagNameNS(
                    "http://schemas.openxmlformats.org/drawingml/2006/main",
                    "blipFill").getLength() > 0) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // Command execution handler
    // ------------------------------------------------------------------

    /**
     * The result of a batch that stopped at a failing command. The commands it
     * already ran are undone, so the slide is as it was before the batch,
     * unless one of them can't be undone (save, new-presentation, load, ...):
     * then they stay applied and are listed, so the agent knows where it is.
     */
    private String batchFailure(int batch, List<RequestSchema.ActionRequest> actions, int alreadyDone, int failedAt, String details,
            List<Command> applied, List<String> appliedNames, Map<Integer, Integer> idsBefore) {
        int total = actions.size();
        // The whole message, not its first line: a refused save lists its reasons on the lines after.
        // (The batch stops at its first failure, so that is the last thing in the details.)
        int at = details.lastIndexOf("FAILED: ");
        String failure = at < 0 ? "" : details.substring(at + "FAILED: ".length()).strip();
        int notRun = total - failedAt;
        String after = notRun == 0 ? "" : notRun == 1 ? "the 1 after it wasn't run" : "the " + notRun + " after it weren't run";
        StringBuilder out = new StringBuilder("FAILED at #").append(failedAt).append(" of ").append(total)
            .append(": ").append(failure).append("\n");

        if (applied.isEmpty() && appliedNames.isEmpty()) {
            batch = keepUnfinished(batch, actions, alreadyDone, failedAt);
            out.append("Nothing was applied").append(after.isEmpty() ? "." : "; " + after + ".");
        } else if (commandInvoker.canRollBack(applied)) {
            try {
                commandInvoker.rollBack(applied);
                deck().ifPresent(d -> com.excudo.xml.writers.SPIDManager.restoreIssued(d, idsBefore));
                batch = keepUnfinished(batch, actions, alreadyDone, failedAt);
                int before = failedAt - 1 - alreadyDone;
                out.append("Nothing was applied: the ").append(before)
                   .append(before == 1 ? " command before it was undone" : " commands before it were undone")
                   .append(after.isEmpty() ? "." : " and " + after + ".");
            } catch (Exception e) {
                unfinished.clear();
                logger.error("Rolling back a failed batch failed: {}", e.getMessage());
                out.append("Undoing the commands before it also failed (").append(e.getMessage())
                   .append("), so some of ").append(String.join(", ", appliedNames))
                   .append(" may still be applied. Check the slide before sending the batch again.");
                return out.toString();
            }
        } else {
            out.append("Kept, because they can't be undone: ").append(String.join(", ", appliedNames)).append("\n");
            for (String line : details.split("\n")) {
                String trimmed = line.trim();
                if (trimmed.startsWith("created ") || trimmed.startsWith("saved ") || trimmed.startsWith("rendered ")) {
                    out.append("  ").append(trimmed).append("\n");
                }
            }
            batch = keepUnfinished(batch, actions, failedAt - 1, failedAt);
            return out.append(howToResume(batch, failedAt)).toString();
        }
        return out.append(' ').append(howToResume(batch, failedAt)).toString();
    }

    private static String howToResume(int batch, int failedAt) {
        return "To carry on, call execute_commands with resume: true, batch: " + batch
            + " and commands holding only the corrected #" + failedAt + "; the rest of the batch is kept and runs with it.";
    }

    /**
     * A batch that failed, kept so the agent can correct one command and
     * carry on instead of sending all of it again.
     *
     * @param done   how many of its first commands are applied and stay so (they couldn't be undone)
     * @param slides the slides it names, as they were when it failed. A change to one of them means ids the
     *               batch counts on may not be what they were; what happens on other slides doesn't matter,
     *               and batches sent side by side are mostly on slides of their own
     */
    private record Unfinished(List<RequestSchema.ActionRequest> actions, int done, int failedAt,
                              Map<Integer, SlideThen> slides, com.excudo.core.model.PPTXDocument deck) {}

    /** A slide at one moment: which it is (its number can come to mean another), what's on it, and its highest id issued. */
    private record SlideThen(org.w3c.dom.Document slide, String xml, Integer issued) {}

    private static final int KEPT_BATCHES = 10;

    /** Failed batches that can be resumed, by the number the agent was given; the oldest go first. */
    private final Map<Integer, Unfinished> unfinished = new java.util.LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Unfinished> eldest) {
            return size() > KEPT_BATCHES;
        }
    };
    private int batchesFailed;

    /** Keep it as {@code batch}, or under a new number when that's 0; gives the number. */
    private int keepUnfinished(int batch, List<RequestSchema.ActionRequest> actions, int done, int failedAt) {
        int number = batch != 0 ? batch : ++batchesFailed;
        unfinished.put(number, new Unfinished(List.copyOf(actions), done, failedAt,
            slidesNow(slidesNamed(actions)), deck().orElse(null)));
        return number;
    }

    private java.util.Optional<com.excudo.core.model.PPTXDocument> deck() {
        return orchestrator.getContext().map(c -> c.getDocument());
    }

    /** These slides as they are; one that doesn't exist (yet) counts as such. */
    private Map<Integer, SlideThen> slidesNow(java.util.Set<Integer> numbers) {
        Map<Integer, SlideThen> now = new java.util.TreeMap<>();
        com.excudo.core.model.PPTXDocument deck = deck().orElse(null);
        Map<Integer, Integer> issued = deck == null ? Map.of() : com.excudo.xml.writers.SPIDManager.issuedOn(deck);
        for (int n : numbers) {
            org.w3c.dom.Document slide = deck != null && deck.hasSlide(n) ? deck.getSlideDocument(n) : null;
            now.put(n, slide == null ? new SlideThen(null, null, null)
                : new SlideThen(slide, com.excudo.core.utils.Dom.toXml(slide.getDocumentElement()), issued.get(n)));
        }
        return now;
    }

    /** Every slide the commands name, whichever of their parameters names it. */
    private static java.util.Set<Integer> slidesNamed(List<RequestSchema.ActionRequest> actions) {
        java.util.Set<Integer> slides = new java.util.TreeSet<>();
        for (RequestSchema.ActionRequest action : actions) {
            com.excudo.core.parsing.CommandSchema schema = com.excudo.core.parsing.CommandRegistry.getSchema(action.getType());
            if (schema == null) continue;
            for (com.excudo.core.parsing.Parameter<?> p : schema.getParameters()) {
                if (p.getType() != com.excudo.core.parsing.Parameter.ParameterType.SLIDE_NUMBER) continue;
                Object n = action.getParameters().get(p.getEffectiveLlmName());
                if (n == null) n = action.getParameters().get(p.getName());
                if (n == null) continue;
                try {
                    slides.add((int) Double.parseDouble(String.valueOf(n).trim()));
                } catch (NumberFormatException ignored) {
                    // not a slide: running the command says so
                }
            }
        }
        return slides;
    }

    /** Why the batch can't be resumed as things stand, or null when it can. */
    private String changedSince(Unfinished batch) {
        if (deck().orElse(null) != batch.deck()) return "another deck has been opened since that batch failed";
        Map<Integer, SlideThen> now = slidesNow(batch.slides().keySet());
        for (Map.Entry<Integer, SlideThen> then : batch.slides().entrySet()) {
            if (!then.getValue().equals(now.get(then.getKey()))) {
                return "slide " + then.getKey() + " has changed since that batch failed, so shape ids it counts on may be different now";
            }
        }
        return null;
    }

    /** The number of the batch meant: the one asked for, or the only one that can be resumed. */
    private int batchToResume(int asked) {
        if (asked != 0) {
            if (!unfinished.containsKey(asked)) {
                throw new IllegalArgumentException("there's no failed batch " + asked + " to resume"
                    + (unfinished.isEmpty() ? "" : " (there's " + unfinished.keySet() + ")") + ". Send the commands without resume.");
            }
            return asked;
        }
        if (unfinished.isEmpty()) {
            throw new IllegalArgumentException("there's no failed batch to resume. Send the commands without resume.");
        }
        List<Integer> can = unfinished.keySet().stream().filter(n -> changedSince(unfinished.get(n)) == null).toList();
        if (can.size() > 1) {
            throw new IllegalArgumentException("more than one failed batch can be resumed. Say which with batch: "
                + can.stream().map(n -> n + " (failed at " + unfinished.get(n).actions().get(unfinished.get(n).failedAt() - 1).getType()
                    + ", #" + unfinished.get(n).failedAt() + ")").collect(java.util.stream.Collectors.joining(", ")) + ".");
        }
        return can.isEmpty() ? java.util.Collections.max(unfinished.keySet()) : can.get(0);
    }

    /**
     * The kept batch with {@code fixes} in place of its command {@code replace}
     * (0: the one that failed). Null fixes run it as it was, for a failure
     * whose cause was outside the batch (a file open elsewhere).
     */
    private List<RequestSchema.ActionRequest> resumed(Unfinished unfinished, List<RequestSchema.ActionRequest> fixes, int replace) {
        String changed = changedSince(unfinished);
        if (changed != null) throw new IllegalArgumentException(changed + ". Send the whole batch again.");
        List<RequestSchema.ActionRequest> actions = new ArrayList<>(unfinished.actions());
        int at = replace == 0 ? unfinished.failedAt() : replace;
        if (at <= unfinished.done() || at > actions.size()) {
            throw new IllegalArgumentException("replace must be " + (unfinished.done() + 1) + " to " + actions.size()
                + (unfinished.done() == 0 ? "." : ": the commands before that are already applied."));
        }
        if (fixes != null) {
            actions.remove(at - 1);
            actions.addAll(at - 1, fixes);
        }
        return actions;
    }

    /**
     * Nearly invisible text (under 2:1 against what's behind it) on the slides
     * a batch names, one line each. Taken before and after a batch, so the
     * result lists only what the batch itself made hard to read: text that
     * was already like that was reported by the batch that made it, and
     * validate_layout lists it all. Milder issues stay in validate_layout.
     */
    private java.util.Set<String> lowContrast(List<RequestSchema.ActionRequest> actions) {
        java.util.Set<String> lines = new java.util.LinkedHashSet<>();
        try {
            var ctx = orchestrator.getContext();
            if (ctx.isEmpty() || ctx.get().getDocument() == null) return lines;
            com.excudo.core.model.PPTXDocument doc = ctx.get().getDocument();
            for (int slide : slidesNamed(actions)) {
                if (!doc.hasSlide(slide)) continue;
                List<SlideShape> shapes = getContextService().getSlideContext(slide)
                    .getSlideData().getShapeRegistry().getAllShapes();
                for (LayoutIssue issue : com.excudo.core.introspection.ContrastChecker.check(
                        doc, slide, shapes, orchestrator.getClrMap())) {
                    if (issue.getType() != LayoutIssue.Type.LOW_CONTRAST) continue;
                    lines.add("contrast, slide " + slide + ": " + issue.getDescription()
                        + (issue.getSuggestion() != null ? " " + issue.getSuggestion() : ""));
                }
            }
        } catch (Exception e) {
            logger.debug("Contrast check around batch skipped: {}", e.getMessage());
        }
        return lines;
    }

    /** "#2 add-shape: spid 4" -- which command (1-based) made which shapes. */
    private static String createdLine(int position, String actionType, List<Integer> spids) {
        StringBuilder line = new StringBuilder("#").append(position).append(' ').append(actionType)
            .append(spids.size() == 1 ? ": spid " : ": spids ");
        for (int i = 0; i < spids.size(); i++) {
            if (i > 0) line.append(", ");
            line.append(spids.get(i));
        }
        return line.toString();
    }

    /** Whether the effect is in a group that begins with the slide (onBegin), not on a click. */
    private boolean startsOnSlideOpen(int slideNumber, int timingNodeId) {
        if (timingNodeId <= 0) return false;
        try {
            org.w3c.dom.NodeList ctns = orchestrator.getContext().get().getDocument()
                .getSlideDocument(slideNumber).getElementsByTagNameNS("*", "cTn");
            for (int i = 0; i < ctns.getLength(); i++) {
                org.w3c.dom.Element cTn = (org.w3c.dom.Element) ctns.item(i);
                if (!String.valueOf(timingNodeId).equals(cTn.getAttribute("id"))) continue;
                // effect cTn -> effect par -> childTnLst -> group cTn -> group par -> childTnLst -> click cTn
                org.w3c.dom.Node n = cTn;
                for (int up = 0; up < 6 && n != null; up++) n = n.getParentNode();
                if (!(n instanceof org.w3c.dom.Element click) || !"cTn".equals(click.getLocalName())) return false;
                org.w3c.dom.NodeList conds = click.getElementsByTagNameNS("*", "cond");
                for (int c = 0; c < conds.getLength(); c++) {
                    org.w3c.dom.Element cond = (org.w3c.dom.Element) conds.item(c);
                    if ("onBegin".equals(cond.getAttribute("evt"))
                            && cond.getParentNode().getParentNode() == click) return true;
                }
                return false;
            }
        } catch (RuntimeException ignored) {}
        return false;
    }

    private String handleExecuteCommands(String toolInput) {
        try {
            JsonObject inputObj = JsonHelper.parseObject(toolInput);
            JsonElement given = inputObj.get("commands");
            // The array itself or, as declared, its JSON text
            String commandsJson = given == null || given.isJsonNull() ? null
                : given.isJsonArray() ? given.toString() : given.getAsString();
            boolean resume = JsonHelper.getBoolean(inputObj, "resume", false);
            if (!resume && (inputObj.has("replace") || inputObj.has("batch"))) return "Error: replace and batch go with resume: true.";

            // The LLM may embed the JSON array directly as the commands value,
            // or the whole toolInput may BE the commands array if the LLM passes it raw.
            if (!resume && (commandsJson == null || commandsJson.isEmpty())) {
                if (toolInput != null && toolInput.trim().startsWith("[")) {
                    commandsJson = toolInput.trim();
                } else {
                    return "Error: No commands provided. Pass a JSON array of command objects in the 'commands' field.";
                }
            }

            // Parse JSON array into ActionRequests and bridge to CommandParameters
            List<RequestSchema.ActionRequest> actions;
            int alreadyDone = 0;
            int batch = 0; // the failed batch this resumes
            if (resume) {
                List<RequestSchema.ActionRequest> fixes = null;
                if (commandsJson != null && !commandsJson.isBlank()) {
                    fixes = parseActionsFromJsonArray(commandsJson);
                    // An empty array leaves the command out; one that couldn't be read mustn't
                    if (fixes.size() != JsonHelper.parseArray(commandsJson).size()) {
                        return "Error: a command in commands has no type. Nothing was run.";
                    }
                }
                batch = batchToResume(JsonHelper.getInt(inputObj, "batch", 0));
                actions = resumed(unfinished.get(batch), fixes, JsonHelper.getInt(inputObj, "replace", 0));
                alreadyDone = unfinished.get(batch).done();
            } else {
                actions = parseActionsFromJsonArray(commandsJson);
                if (actions.isEmpty()) {
                    return "Error: No valid commands parsed from JSON";
                }
            }
            Map<Integer, Integer> idsBefore = deck()
                .map(com.excudo.xml.writers.SPIDManager::issuedOn).orElse(Map.of());

            boolean hasContext = orchestrator.getContext().isPresent();
            java.util.Set<String> contrastBefore = lowContrast(actions);

            int succeeded = 0;
            int failed = 0;
            StringBuilder details = new StringBuilder();
            int position = alreadyDone;
            // A batch applies as a whole: it stops at the first failure and
            // undoes the commands it already ran (see the result below)
            int failedAt = 0;
            List<Command> applied = new ArrayList<>();
            List<String> appliedNames = new ArrayList<>();

            for (RequestSchema.ActionRequest action : actions.subList(alreadyDone, actions.size())) {
                position++;
                try {
                    String actionType = action.getType();
                    boolean isNewCommand = "new-presentation".equals(actionType);
                    // load and open both create context -- they are valid when
                    // no presentation exists yet (initial open) AND when one
                    // already exists (switch to a different file). They must
                    // not be blocked by the no-context gate.
                    boolean isContextCreatingCommand = isNewCommand
                        || "load".equals(actionType);

                    // Block 'new' if already called this session -- prevents reset loops
                    if (isNewCommand && (hasContext || presentationCreated)) {
                        failed++;
                        details.append("FAILED: new-presentation - A presentation already exists. ")
                               .append("Use 'create-slide' to add slides. Use 'delete-slide' to remove slides. ")
                               .append("Do NOT call 'new-presentation' again.\n");
                        failedAt = position;
                        break;
                    }

                    // Block non-context-creating commands when no presentation is loaded
                    if (!hasContext && !isContextCreatingCommand) {
                        failed++;
                        details.append("FAILED: ").append(actionType)
                               .append(" - No presentation loaded. Call 'new-presentation' to create a fresh deck ")
                               .append("or 'load' to open an existing .pptx file.\n");
                        failedAt = position;
                        break;
                    }

                    // Strict-keys validation: reject unknown command type,
                    // non-LLM-enabled commands, and unknown parameter keys.
                    // Catches the silent-accept bug class where
                    // `{"type": "show-shape"}` or `move targetSpid=…` (wrong
                    // alias) used to come back OK and no-op.
                    String strictError = validateActionStrictly(action);
                    if (strictError != null) {
                        failed++;
                        details.append("FAILED: ").append(actionType)
                               .append(" - ").append(strictError).append("\n");
                        failedAt = position;
                        break;
                    }

                    // Pre-validate parameter values against schema constraints
                    String validationError = validateActionParameters(action);
                    if (validationError != null) {
                        failed++;
                        details.append("FAILED: ").append(actionType)
                               .append(" - ").append(validationError).append("\n");
                        failedAt = position;
                        break;
                    }

                    com.excudo.core.parsing.CommandSchema actionSchema =
                        com.excudo.core.parsing.CommandRegistry.getSchema(actionType);
                    com.excudo.core.parsing.CommandParameters parsed =
                        actionSchema.bridgeLlmParams(action.getParameters());
                    Command command = commandFactory.createCommand(parsed, displayAdapter);
                    commandInvoker.executeCommand(command);
                    // Read-only commands (render, inspect) change nothing to undo
                    if (!command.getClass().getPackageName().endsWith(".readonly")) applied.add(command);
                    appliedNames.add("#" + position + " " + actionType);
                    succeeded++;
                    details.append("OK: ").append(actionType).append("\n");
                    if (command instanceof com.excudo.core.commands.CreatesShapes creates
                            && !creates.getCreatedSpids().isEmpty()) {
                        details.append("  created ")
                               .append(createdLine(position, actionType, creates.getCreatedSpids()))
                               .append("\n");
                    }
                    // The id a later effect names to be placed with, after or before this one
                    if (command instanceof com.excudo.core.commands.mutating.slide.AddAnimationCommand added
                            && added.getTimingNodeId() != null) {
                        details.append("  created #").append(position).append(' ').append(actionType)
                               .append(": animation id ").append(added.getTimingNodeId()).append("\n");
                    }
                    if (command instanceof com.excudo.core.commands.ReportsNotes reports) {
                        for (String note : reports.getNotes()) details.append("  ").append(note).append("\n");
                    }

                    // Save and render write external state that stateless
                    // MCP callers need to verify. Pin the resulting file's
                    // absolute path + byte count to the batch output so the
                    // agent can confirm the write landed where they expect.
                    if ("save".equals(actionType) || RenderSlideCommand.NAME.equals(actionType)) {
                        String filename = actionFileParam(action);
                        if (filename != null) {
                            java.io.File f = new java.io.File(filename);
                            if (f.exists() && f.length() > 0) {
                                details.append("  ")
                                    .append("save".equals(actionType) ? "saved " : "rendered ")
                                    .append(f.length())
                                    .append(" bytes to ")
                                    .append(f.getAbsolutePath())
                                    .append("\n");
                            } else {
                                details.append("  WARNING: ").append(actionType)
                                    .append(" reported OK but file ")
                                    .append(filename)
                                    .append(" does not exist or is empty\n");
                            }
                        }
                    }

                    // Any command that creates or swaps context (new, load, open)
                    // creates a fresh session orchestrator that the dispatcher's
                    // orchestrator reference must be resynchronised against --
                    // otherwise subsequent tool calls (render_slide, get_*, etc.)
                    // see the empty pre-load orchestrator and report "No
                    // presentation loaded". Only 'new' also flips
                    // presentationCreated to lock out the reset path.
                    if (isContextCreatingCommand && displayAdapter instanceof CommandSessionContext ctx) {
                        if (isNewCommand) presentationCreated = true;
                        PPTXOrchestrator sessionOrch = ctx.getCurrentOrchestrator();
                        if (sessionOrch != null && sessionOrch != this.orchestrator) {
                            updateOrchestrator(sessionOrch);
                        }
                        hasContext = this.orchestrator.getContext().isPresent();
                    }
                } catch (Exception e) {
                    failed++;
                    details.append("FAILED: ").append(action.getType())
                           .append(" - ").append(e.getMessage()).append("\n");
                    failedAt = position;
                    break;
                }
            }

            if (failed == 0) {
                // Another batch leaves a failed one to be resumed: resumed() refuses if its slides have changed
                unfinished.remove(batch);
                StringBuilder ok = new StringBuilder("OK: ")
                    .append(succeeded).append(" command(s) executed.");
                // Preserve verification lines (saved/rendered + bytes + path)
                // even on fully-successful batches -- stateless MCP agents
                // can't otherwise tell where writes landed.
                for (String line : details.toString().split("\n")) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("saved ")
                            || trimmed.startsWith("rendered ")
                            || trimmed.startsWith("created ")
                            || trimmed.startsWith("NOTE:")
                            || trimmed.startsWith("WARNING:")) {
                        ok.append("\n  ").append(trimmed);
                    }
                }
                for (String line : lowContrast(actions)) {
                    if (!contrastBefore.contains(line)) ok.append("\n  ").append(line);
                }
                return ok.toString();
            } else {
                return batchFailure(batch, actions, alreadyDone, failedAt, details.toString(), applied, appliedNames, idsBefore);
            }
        } catch (Exception e) {
            return "Command execution error: " + e.getMessage();
        }
    }

    /**
     * Pull the file path out of an action's params. save uses "filename",
     * render uses "output" -- both canonical and llm-name variants.
     */
    private static String actionFileParam(RequestSchema.ActionRequest action) {
        java.util.Map<String, Object> p = action.getParameters();
        Object v;
        v = p.get("filename");
        if (v instanceof String s && !s.isEmpty()) return s;
        v = p.get("output");
        if (v instanceof String s && !s.isEmpty()) return s;
        return null;
    }

    /**
     * Validate an action's parameter values against schema constraints (e.g., validValues).
     * Returns an error message if validation fails, or null if the action is valid.
     */
    /**
     * Strict input validation: reject unknown command types, non-LLM-enabled
     * commands, and unknown parameter keys. Returns an error string with a
     * fuzzy-match suggestion when applicable, or null if the action is well-
     * formed enough to bridge.
     *
     * <p>This catches the silent-accept bug class documented in the 2026-04-22
     * beta findings: `{"type":"show-shape"}` and `move {"targetSpid":N}`
     * used to return OK and no-op because show-shape is registered (just not
     * llmEnabled) and unknown keys were passed through to the factory which
     * then read the canonical name and got null.
     */
    /**
     * Required parameters must be present under one of their names, and a
     * parameter must not be given under both names with different values.
     * A missing key used to surface as whatever the command did with the
     * fallback -- e.g. set-font without targetSpid failed with "SPID must be
     * positive".
     */
    private static String validateRequiredAndAliases(String commandName,
            com.excudo.core.parsing.CommandSchema schema, Map<String, Object> params) {
        List<String> missing = new ArrayList<>();
        for (com.excudo.core.parsing.Parameter p : schema.getParameters()) {
            String llm = p.getEffectiveLlmName();
            String canonical = p.getName();
            boolean hasLlm = params.containsKey(llm);
            boolean hasCanonical = !canonical.equals(llm) && params.containsKey(canonical);
            if (hasLlm && hasCanonical
                    && !String.valueOf(params.get(llm)).equals(String.valueOf(params.get(canonical)))) {
                return "'" + commandName + "' got both '" + llm + "' and '" + canonical
                    + "' (two names for the same parameter) with different values; send only '" + llm + "'.";
            }
            if (p.isRequired() && p.getDefaultValue() == null && !hasLlm && !hasCanonical) {
                missing.add("'" + llm + "'" + (p.getDescription() != null && !p.getDescription().isBlank()
                    ? " (" + p.getDescription() + ")" : ""));
            }
        }
        if (missing.isEmpty()) return null;
        return "Missing required parameter" + (missing.size() > 1 ? "s" : "") + " for '" + commandName + "': "
            + String.join(", ", missing) + ". See get_command_schemas.";
    }

    /**
     * Best guess at the parameter a mistyped key meant. Names that start with
     * or contain the key win over edit distance -- plain edit distance offered
     * 'spid' for 'slide' when 'slideNumber' was meant.
     */
    static String suggestKey(String key, java.util.Collection<String> candidates) {
        String k = key.toLowerCase(java.util.Locale.ROOT);
        String best = null;
        for (String c : candidates) {
            String lc = c.toLowerCase(java.util.Locale.ROOT);
            if (lc.equals(k)) return c;
            boolean related = lc.startsWith(k) || k.startsWith(lc) || lc.contains(k) || k.contains(lc);
            if (related && (best == null || Math.abs(c.length() - key.length()) < Math.abs(best.length() - key.length()))) {
                best = c;
            }
        }
        if (best != null) return best;
        return com.excudo.core.utils.FuzzyMatcher.findClosestMatch(key, candidates, 3);
    }

    /** Every tool definition the agent or an MCP client can be given, by name. */
    private static final Map<String, LLMToolDefinitions.ToolDefinition> TOOL_DEFINITIONS = buildToolIndex();

    private static Map<String, LLMToolDefinitions.ToolDefinition> buildToolIndex() {
        Map<String, LLMToolDefinitions.ToolDefinition> index = new HashMap<>();
        for (List<LLMToolDefinitions.ToolDefinition> list : List.of(
                LLMToolDefinitions.getCoreTools(), LLMToolDefinitions.getDeferredTools(),
                LLMToolDefinitions.getContextTools(), LLMToolDefinitions.getSmallModelTools())) {
            for (LLMToolDefinitions.ToolDefinition t : list) index.putIfAbsent(t.name(), t);
        }
        return index;
    }

    /**
     * Check a tool call's input against the tool's declared input schema:
     * unknown keys and missing required keys are rejected with a suggestion.
     * Handlers read inputs with fallbacks (slideNumber defaults to 1), so a
     * misspelled key used to act on slide 1 instead of failing.
     *
     * @return an error message, or null when the input is acceptable
     */
    static String validateToolInput(String toolName, String toolInput) {
        LLMToolDefinitions.ToolDefinition def = TOOL_DEFINITIONS.get(toolName);
        if (def == null) return null; // unknown tools are reported by the dispatch switch
        JsonObject schema;
        try {
            schema = JsonParser.parseString(def.inputSchema()).getAsJsonObject();
        } catch (Exception e) {
            return null;
        }
        JsonObject input;
        if (toolInput == null || toolInput.isBlank()) {
            input = new JsonObject();
        } else {
            try {
                JsonElement parsed = JsonParser.parseString(toolInput);
                if (!parsed.isJsonObject()) return toolName + " expects a JSON object of named parameters.";
                input = parsed.getAsJsonObject();
            } catch (Exception e) {
                return toolName + " input isn't valid JSON: " + e.getMessage();
            }
        }
        Set<String> declared = schema.has("properties")
            ? schema.getAsJsonObject("properties").keySet() : Collections.emptySet();
        List<String> problems = new ArrayList<>();
        for (String key : input.keySet()) {
            if (!declared.contains(key)) {
                String closest = suggestKey(key, declared);
                problems.add("unknown parameter '" + key + "'" + (closest != null ? " (did you mean '" + closest + "'?)" : ""));
            }
        }
        if (schema.has("required")) {
            for (JsonElement r : schema.getAsJsonArray("required")) {
                if (!input.has(r.getAsString())) problems.add("missing required parameter '" + r.getAsString() + "'");
            }
        }
        if (problems.isEmpty()) return null;
        List<String> valid = new ArrayList<>(declared);
        Collections.sort(valid);
        return toolName + ": " + String.join("; ", problems) + ". Valid parameters: "
            + (valid.isEmpty() ? "(none)" : String.join(", ", valid)) + ".";
    }

    static String validateActionStrictly(RequestSchema.ActionRequest action) {
        String actionType = action.getType();
        if (actionType == null || actionType.isBlank()) {
            return "Missing 'type' field on command.";
        }

        // Look up the schema. Unknown action types get a fuzzy "did you mean"
        // suggestion against the LLM-enabled command set.
        com.excudo.core.parsing.CommandSchema schema =
            com.excudo.core.parsing.CommandRegistry.getSchema(actionType);
        if (schema == null) {
            String closest = com.excudo.core.utils.FuzzyMatcher.findClosestMatch(
                actionType, com.excudo.core.parsing.CommandRegistry.getLlmEnabledCommandNames(), 4);
            return "Unknown command type '" + actionType + "'."
                + (closest != null ? " Did you mean '" + closest + "'?" : "")
                + " Use list_commands to see available commands.";
        }
        String commandName = actionType;

        // Reject REPL-only commands. show-shape, show, list, etc. are
        // registered in CommandRegistry for the REPL but aren't llmEnabled,
        // so they shouldn't be callable via execute_commands.
        if ("undo".equals(commandName) || "redo".equals(commandName)) {
            return "'" + commandName + "' is its own tool, not a command: call the " + commandName
                + " tool (after this batch), with commands for how many changes.";
        }
        if (!schema.isLlmEnabled()) {
            return "'" + commandName + "' is a REPL/internal command and is not callable from execute_commands. "
                + "Use a dedicated MCP tool or get_command_schemas to find an LLM-callable equivalent.";
        }

        // Build the set of accepted parameter keys: canonical names + llmName
        // aliases. CommandSchema.bridgeLlmParams will resolve either form.
        Set<String> accepted = new HashSet<>();
        for (com.excudo.core.parsing.Parameter p : schema.getParameters()) {
            accepted.add(p.getName());
            if (p.getLlmName() != null) accepted.add(p.getLlmName());
        }

        Map<String, Object> params = action.getParameters();
        if (params == null) params = Collections.emptyMap();

        List<String> unknownKeys = new ArrayList<>();
        for (String key : params.keySet()) {
            if (!accepted.contains(key)) unknownKeys.add(key);
        }
        if (unknownKeys.isEmpty()) {
            return validateRequiredAndAliases(commandName, schema, params);
        }

        StringBuilder msg = new StringBuilder("Unknown parameter(s) for '")
            .append(commandName).append("':");
        for (String u : unknownKeys) {
            String closest = suggestKey(u, accepted);
            msg.append(" '").append(u).append("'");
            if (closest != null) msg.append(" (did you mean '").append(closest).append("'?)");
            msg.append(",");
        }
        // strip trailing comma
        if (msg.charAt(msg.length() - 1) == ',') msg.setLength(msg.length() - 1);
        msg.append(". Valid keys: ");
        List<String> sorted = new ArrayList<>(accepted);
        Collections.sort(sorted);
        msg.append(String.join(", ", sorted));
        return msg.toString();
    }

    private String validateActionParameters(RequestSchema.ActionRequest action) {
        com.excudo.core.parsing.CommandSchema schema =
            com.excudo.core.parsing.CommandRegistry.getSchema(action.getType());
        if (schema == null) return null;

        Map<String, Object> params = action.getParameters();
        if (params == null) return null;

        for (com.excudo.core.parsing.Parameter p : schema.getParameters()) {
            if (p.getValidValues() == null || p.getValidValues().isEmpty()) continue;

            String llmName = p.getEffectiveLlmName();
            String canonicalName = p.getName();
            Object value = params.containsKey(llmName) ? params.get(llmName) : params.get(canonicalName);
            if (value == null) continue;

            String strValue = String.valueOf(value);
            if (!p.getValidValues().contains(strValue)) {
                return "Invalid value for " + llmName + ": \"" + strValue
                    + "\". Must be one of: " + String.join(", ", p.getValidValues());
            }
        }
        return null;
    }

    /**
     * Parse a JSON array of command objects into ActionRequest list.
     * Handles the flat format: [{"type":"add-shape","slideNumber":1,...}]
     */
    private List<RequestSchema.ActionRequest> parseActionsFromJsonArray(String json) {
        List<RequestSchema.ActionRequest> actions = new ArrayList<>();
        try {
            JsonArray array = JsonHelper.parseArray(json);
            for (JsonElement el : array) {
                if (!el.isJsonObject()) continue;
                JsonObject obj = el.getAsJsonObject();
                RequestSchema.ActionRequest action = parseOneAction(obj);
                if (action != null) actions.add(action);
            }
        } catch (Exception e) {
            logger.error("Failed to parse actions array: {}", e.getMessage());
        }
        return actions;
    }

    /**
     * Parse a single JSON object into an ActionRequest.
     * The "command" field, or failing that "type", names the action; all other
     * fields become parameters. When "command" names it, "type" is a parameter
     * ({"command":"set-transition","type":"fade"}), not a second command name.
     */
    static RequestSchema.ActionRequest parseOneAction(JsonObject obj) {
        String nameKey = obj.has("command") ? "command" : obj.has("type") ? "type" : null;
        if (nameKey == null) return null;
        String type = obj.get(nameKey).getAsString();
        // Accept aliases ("new", "create", ...) and normalize to the canonical name.
        String canonicalType = com.excudo.core.parsing.CommandRegistry.resolveName(type);
        if (canonicalType != null) type = canonicalType;

        Map<String, Object> params = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : obj.entrySet()) {
            String key = entry.getKey();
            if (nameKey.equals(key)) continue;

            JsonElement val = entry.getValue();
            if (val.isJsonPrimitive()) {
                JsonPrimitive prim = val.getAsJsonPrimitive();
                if (prim.isString()) {
                    params.put(key, prim.getAsString());
                } else if (prim.isNumber()) {
                    Number num = prim.getAsNumber();
                    // Preserve integer types for downstream code
                    if (num.doubleValue() == num.longValue()) {
                        params.put(key, num.longValue());
                    } else {
                        params.put(key, num.doubleValue());
                    }
                } else if (prim.isBoolean()) {
                    params.put(key, prim.getAsBoolean());
                }
            } else if (val.isJsonNull()) {
                // skip nulls
            } else {
                // Arrays or objects: store as raw JSON string for downstream
                params.put(key, GSON.toJson(val));
            }
        }

        return new RequestSchema.ActionRequest(type, params, null, null);
    }

    // ------------------------------------------------------------------
    // Layout validation handler
    // ------------------------------------------------------------------

    private String handleValidateLayout(String toolInput) {
        int slideNumber = getToolInputInt(toolInput, "slideNumber");
        try {
            ContextService.SlideContext slideCtx = getContextService().getSlideContext(slideNumber);
            var registry = slideCtx.getSlideData().getShapeRegistry();
            List<SlideShape> shapes = registry.getAllShapes();

            com.excudo.core.model.SlideSize size = com.excudo.core.model.SlideSize.of(
                orchestrator.getContext().map(c -> c.getDocument()).orElse(null));
            LayoutValidator validator = new LayoutValidator(size.width(), size.height());
            List<LayoutIssue> issues = new ArrayList<>(validator.validate(shapes, registry));
            issues.addAll(com.excudo.core.introspection.ContrastChecker.check(
                orchestrator.getContext().get().getDocument(), slideNumber, shapes, orchestrator.getClrMap()));

            if (issues.isEmpty()) {
                return "Slide " + slideNumber + " layout is valid. No issues detected.";
            }

            StringBuilder sb = new StringBuilder();
            sb.append("Slide ").append(slideNumber).append(" has ").append(issues.size()).append(" issue(s):\n");
            for (LayoutIssue issue : issues) {
                sb.append("  [").append(issue.getType()).append("] ").append(issue.getDescription()).append("\n");
                sb.append("    Suggestion: ").append(issue.getSuggestion()).append("\n");
            }
            return sb.toString();
        } catch (Exception e) {
            return "Error validating slide " + slideNumber + ": " + e.getMessage();
        }
    }

    // ------------------------------------------------------------------
    // Layout-first handlers
    // ------------------------------------------------------------------

    private String handleSuggestLayout(String toolInput) {
        try {
            List<String> availableLayouts = List.of();
            try {
                ContextService.PresentationContext ctx = getContextService().getPresentationContext();
                availableLayouts = ctx.getAvailableLayouts();
            } catch (Exception ignored) {}

            return "Available layouts: " + availableLayouts + ". "
                + "To create custom layouts, use execute_commands with: "
                + "1) duplicate-layout to clone an existing layout, "
                + "2) add-placeholder / remove-placeholder to modify placeholders, "
                + "3) create slides from the new layout with create_slide_from_layout.";
        } catch (Exception e) {
            return "Error: " + e.getMessage();
        }
    }

    private String handleCreateSlideFromLayout(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            String layoutName = JsonHelper.getString(input, "layoutName");
            String title = JsonHelper.getString(input, "title");
            int afterSlide = JsonHelper.getInt(input, "afterSlide", 0);

            if (layoutName == null || layoutName.isEmpty()) {
                return "Error: layoutName is required";
            }
            if (title == null) title = "";

            // Resolve layout name to file-level ID (e.g. "Title Slide" -> "slideLayout1")
            String layoutId = resolveLayoutId(layoutName);

            // afterSlide is "insert after this slide number" (0 = beginning)
            // orchestrator.createSlide expects 1-based position
            int position = afterSlide + 1;

            SlideExecutionResult result = orchestrator.createSlide(position, title, layoutId);
            if (result == null) {
                return "Error: createSlide returned null -- orchestrator may not be initialized";
            }
            if (result.isSuccess()) {
                // Same as CreateSlideCommand: let the GUI rebuild its slide list
                com.excudo.core.orchestration.SessionManager.getInstance().firePresentationStructureChanged();
            }

            int newSlideNumber = result.getSlideNumber();
            StringBuilder sb = new StringBuilder();
            sb.append("Created slide ").append(newSlideNumber)
              .append(" from layout '").append(layoutId).append("'");
            if (!title.isEmpty()) {
                sb.append(" with title '").append(title).append("'");
            }
            sb.append(". Use execute_commands to add content.");
            return sb.toString();
        } catch (Exception e) {
            return "Error creating slide from layout: " + e.getMessage();
        }
    }

    /**
     * Resolve a layout name (human-readable or file ID) to a file-level layout ID.
     * Handles: "slideLayout1", "slideLayouts/slideLayout1.xml", "Title Slide", etc.
     */
    private String resolveLayoutId(String layoutName) {
        if (layoutName == null) return null;

        // Strip path prefix and .xml suffix if present
        String cleaned = layoutName;
        if (cleaned.contains("/")) {
            cleaned = cleaned.substring(cleaned.lastIndexOf('/') + 1);
        }
        if (cleaned.endsWith(".xml")) {
            cleaned = cleaned.substring(0, cleaned.length() - 4);
        }

        // If it already looks like a file ID (e.g. "slideLayout1"), use it directly
        if (cleaned.startsWith("slideLayout")) {
            return cleaned;
        }

        // Try to match human-readable name against available layouts
        try {
            List<LayoutInfo> layouts = getContextService().getAvailableLayoutsDetailed();
            for (LayoutInfo layout : layouts) {
                if (layout.getName().equalsIgnoreCase(layoutName)) {
                    return layout.getLayoutId();
                }
            }
            // Partial match fallback (e.g. "Title" matches "Title Slide")
            for (LayoutInfo layout : layouts) {
                if (layout.getName().toLowerCase().contains(layoutName.toLowerCase())
                        || layoutName.toLowerCase().contains(layout.getName().toLowerCase())) {
                    return layout.getLayoutId();
                }
            }
        } catch (Exception e) {
            logger.warn("Failed to resolve layout name '{}': {}", layoutName, e.getMessage());
        }

        // Last resort: return as-is and let the downstream code handle the fallback
        logger.warn("Could not resolve layout name '{}' to a file ID. Passing through as-is (default fallback will apply).", layoutName);
        return layoutName;
    }

    // ------------------------------------------------------------------
    // Icon injection handler
    // ------------------------------------------------------------------

    private String handleInjectIcon(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 1);
            String query = JsonHelper.getString(input, "query");
            String placement = JsonHelper.getString(input, "placement");

            if (query == null || query.isEmpty()) {
                return "Error: query is required";
            }

            Map<String, Object> geometry = null;
            if (placement != null && !placement.isEmpty()) {
                geometry = new HashMap<>();
                geometry.put("placement", placement);
            }

            com.excudo.core.results.ExecutionResult<List<Integer>> result =
                orchestrator.injectEnhancedContent(slideNumber, query, null, geometry);

            if (!result.isSuccess()) {
                return "Error injecting icon: " + result.getMessage();
            }

            List<Integer> spids = result.getData().orElse(List.of());
            if (spids.isEmpty()) {
                return "Icon injected on slide " + slideNumber + " but no SPID returned.";
            }

            int spid = spids.get(0);
            String notes = result.getValidation().getWarnings().stream().map(w -> "\nNOTE: " + w)
                .collect(java.util.stream.Collectors.joining());

            // Read back shape position so LLM can target it for animations
            try {
                var slideDataResult = orchestrator.getSlideData(slideNumber);
                if (slideDataResult.isSuccess()) {
                    com.excudo.core.model.ParsedSlideData slideData = slideDataResult.getData().orElse(null);
                    if (slideData != null) {
                        com.excudo.core.model.SlideShape shape = slideData.getShapeRegistry().getShape(spid);
                        if (shape != null && shape.getGeometry() != null) {
                            com.excudo.core.model.ShapeGeometry g = shape.getGeometry();
                            return "Injected icon '" + query + "' on slide " + slideNumber
                                + " with SPID " + spid
                                + " at position x=" + g.getX() + " y=" + g.getY()
                                + " size " + g.getWidth() + "x" + g.getHeight()
                                + ". You can target SPID " + spid + " for animations." + notes;
                        }
                    }
                }
            } catch (Exception ignored) {}

            return "Injected icon '" + query + "' on slide " + slideNumber
                + " with SPID " + spid + ". You can target SPID " + spid + " for animations." + notes;
        } catch (Exception e) {
            return "Error injecting icon: " + e.getMessage();
        }
    }

    private String handleRenderSlide(String toolInput) {
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int slideNumber = JsonHelper.getInt(input, "slideNumber", 1);
            int width = JsonHelper.getInt(input, "width", 1280);
            int height = JsonHelper.getInt(input, "height", 720);
            String outputArg = JsonHelper.getString(input, "output");
            Integer clicks = input.has("clicks") && !input.get("clicks").isJsonNull()
                ? Integer.valueOf(input.get("clicks").getAsInt()) : null;
            if (clicks != null && clicks < 0) return "Error: clicks can't be negative.";

            var context = orchestrator.getContext()
                .orElseThrow(() -> new IllegalStateException("No presentation loaded"));
            com.excudo.core.model.PPTXDocument doc = context.getDocument();

            // Resolve theme
            com.excudo.core.themes.ThemeDefinition theme = null;
            String themeId = (String) context.getContextData().get("themeId");
            if (themeId != null) {
                try { theme = com.excudo.core.themes.ThemeLoader.get(themeId); } catch (Exception ignored) {}
            }

            // Use the caller's path if provided, otherwise fall back to a temp file.
            // Over MCP the server's temp dir is often invisible to the client, so
            // a caller-specified path is the usual mode -- but the MCP handler
            // also inlines the PNG bytes via getLastRenderBytes(), so even with
            // a server-local temp file the client still sees the image.
            lastRenderFile = null;
            java.io.File outputFile;
            String displayPath;
            if (outputArg != null && !outputArg.isBlank()) {
                outputFile = new java.io.File(outputArg);
                if (outputFile.getParentFile() != null) {
                    outputFile.getParentFile().mkdirs();
                }
                // Report the exact path the caller passed. getAbsolutePath()
                // on Windows prepends the current drive to posix-style paths
                // (e.g. /mnt/foo becomes C-colon-backslash mnt-backslash foo)
                // which is confusing when the caller's environment actually
                // has /mnt available as a real mount. NB: a literal backslash
                // followed by 'u' would parse as a unicode escape, hence the
                // verbose phrasing above.
                displayPath = outputArg;
            } else {
                outputFile = java.io.File.createTempFile(RenderSlideCommand.NAME + slideNumber + "-", ".png");
                displayPath = outputFile.getAbsolutePath();
            }

            com.excudo.core.commands.readonly.RenderSlideCommand.SlideRenderFunction renderFn =
                com.excudo.core.commands.UtilityCommandFactory.getSlideRenderFunction();
            if (renderFn == null) {
                return "Error: Render function not registered. Start from console to enable rendering.";
            }
            java.util.Map<String, String> clrMap = orchestrator.getClrMap();
            String bgHex = orchestrator.getBackgroundColorHex(slideNumber);
            var masterStyles = orchestrator.getMasterStyles();
            java.util.List<String> warnings = renderFn.render(
                doc, slideNumber, outputFile, width, height, theme, clrMap, bgHex, masterStyles, clicks);
            lastRenderFile = outputFile;

            StringBuilder out = new StringBuilder();
            out.append("Rendered slide ").append(slideNumber).append(" to ").append(displayPath)
               .append(" (").append(width).append("x").append(height).append(", ")
               .append(outputFile.length()).append(" bytes)");
            int total = com.excudo.core.introspection.SlideTimeline.of(doc.getSlideDocument(slideNumber)).clicks();
            if (clicks != null) {
                out.append(clicks == 0 ? ", as it opens" : ", after " + Math.min(clicks, total)
                    + (Math.min(clicks, total) == 1 ? " click" : " clicks"));
                out.append(" (the slide has ").append(total).append(total == 1 ? " click)" : " clicks)");
            } else if (total > 0) {
                out.append("\nNOTE: every shape is drawn at once, whatever its animation. The slide has ")
                   .append(total).append(total == 1 ? " click" : " clicks")
                   .append(": pass clicks (0 for the slide as it opens) to see it at one point.");
            }
            if (warnings != null && !warnings.isEmpty()) {
                for (String w : warnings) {
                    out.append("\nNOTE: ").append(w);
                }
            }
            return out.toString();
        } catch (Exception e) {
            return "Error rendering slide: " + e.getMessage();
        }
    }

    private String handleRenderSlides(String toolInput) {
        lastRenderFile = null; // a failed render must not hand back the previous image
        try {
            JsonObject input = JsonHelper.parseObject(toolInput);
            int thumbWidth  = JsonHelper.getInt(input, "thumbWidth",  320);
            int thumbHeight = JsonHelper.getInt(input, "thumbHeight", 180);
            int columns     = JsonHelper.getInt(input, "columns",     3);
            int gutter      = JsonHelper.getInt(input, "gutter",      8);
            String outputArg = JsonHelper.getString(input, "output");

            var context = orchestrator.getContext()
                .orElseThrow(() -> new IllegalStateException("No presentation loaded"));
            com.excudo.core.model.PPTXDocument doc = context.getDocument();

            int[] slideNumbers;
            if (input.has("slideNumbers") && input.get("slideNumbers").isJsonArray()) {
                var arr = input.getAsJsonArray("slideNumbers");
                slideNumbers = new int[arr.size()];
                for (int i = 0; i < arr.size(); i++) {
                    slideNumbers[i] = arr.get(i).getAsInt();
                }
            } else {
                int total = doc.getSlideCount();
                slideNumbers = new int[total];
                for (int i = 0; i < total; i++) slideNumbers[i] = i + 1;
            }
            if (slideNumbers.length == 0) {
                return "Error: presentation has no slides to render.";
            }

            com.excudo.core.themes.ThemeDefinition theme = null;
            String themeId = (String) context.getContextData().get("themeId");
            if (themeId != null) {
                try { theme = com.excudo.core.themes.ThemeLoader.get(themeId); } catch (Exception ignored) {}
            }

            java.io.File outputFile;
            String displayPath;
            if (outputArg != null && !outputArg.isBlank()) {
                outputFile = new java.io.File(outputArg);
                if (outputFile.getParentFile() != null) outputFile.getParentFile().mkdirs();
                displayPath = outputArg;
            } else {
                outputFile = java.io.File.createTempFile("contact-sheet-", ".png");
                displayPath = outputFile.getAbsolutePath();
            }

            java.util.Map<String, String> clrMap = orchestrator.getClrMap();
            var masterStyles = orchestrator.getMasterStyles();
            java.util.function.IntFunction<String> bgPerSlide = orchestrator::getBackgroundColorHex;

            com.excudo.core.commands.UtilityCommandFactory.ContactSheetRenderFunction fn =
                com.excudo.core.commands.UtilityCommandFactory.getContactSheetRenderFunction();
            if (fn == null) {
                return "Error: Contact-sheet render function not registered. Start from console to enable rendering.";
            }
            int[] dims = fn.render(doc, slideNumbers, outputFile,
                thumbWidth, thumbHeight, columns, gutter,
                theme, clrMap, bgPerSlide, masterStyles);
            lastRenderFile = outputFile;

            int sheetW = dims[0];
            int sheetH = dims[1];
            int rows = (slideNumbers.length + Math.max(columns, 1) - 1) / Math.max(columns, 1);
            return String.format(
                "Rendered contact sheet to %s (%d slide%s, %dx%d grid, sheet %dx%d, %d bytes)",
                displayPath, slideNumbers.length, slideNumbers.length == 1 ? "" : "s",
                Math.max(columns, 1), rows, sheetW, sheetH, outputFile.length());
        } catch (Exception e) {
            return "Error rendering contact sheet: " + e.getMessage();
        }
    }

    /**
     * Read the bytes of the most recently rendered PNG, or {@code null}
     * if no render has succeeded since construction. Called by
     * {@code MCPProtocolHandler} after {@code render_slide} to inline
     * the image in the tool-call response.
     */
    public byte[] getLastRenderBytes() {
        java.io.File f = this.lastRenderFile;
        if (f == null || !f.exists()) return null;
        try {
            return java.nio.file.Files.readAllBytes(f.toPath());
        } catch (java.io.IOException e) {
            logger.warn("Failed to read last render file {}: {}", f, e.getMessage());
            return null;
        }
    }

    // ------------------------------------------------------------------
    // JSON extraction helpers
    // ------------------------------------------------------------------

    /**
     * Extract an integer from tool input JSON.
     */
    private int getToolInputInt(String toolInput, String key) {
        try {
            JsonObject obj = JsonHelper.parseObject(toolInput);
            return JsonHelper.getInt(obj, key, 1);
        } catch (Exception e) {
            return 1;
        }
    }
}
