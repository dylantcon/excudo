package com.excudo.mcp;

import com.excudo.core.llm.LLMToolDefinitions;
import com.excudo.core.llm.LLMToolDefinitions.ToolDefinition;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.utils.ComponentLogger;
import com.excudo.core.utils.Logger;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;

/**
 * Transport-agnostic MCP JSON-RPC 2.0 dispatcher.
 *
 * Given an inbound request, returns the outbound response as a JsonObject
 * (or null for notifications). Does no I/O, no parsing, no serialization
 * of outbound frames -- that's the transport's job. Tool calls are routed
 * through {@link ToolDispatcher} exactly as the old in-engine dispatcher did,
 * so behaviour is byte-identical to the pre-refactor stdio server.
 */
public class MCPProtocolHandler {

    private static final ComponentLogger logger = Logger.getLogger("MCP");
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String PROTOCOL_VERSION = "2024-11-05";
    private static final String SERVER_NAME = "excudo";
    private static final String SERVER_VERSION = "1.0.0";

    /**
     * How to work with the tools, sent at initialize. The built-in agent gets
     * this from its system prompt; an MCP client has only the tool list, and
     * an agent left to that built every slide by hand and never checked one.
     */
    static final String INSTRUCTIONS = String.join("\n",
        "Excudo builds and edits PowerPoint decks. A good way to work:",
        "1. Start with get_presentation_overview and get_available_layouts. Before you first use a "
            + "command in execute_commands, look it up with get_command_schemas: parameter names "
            + "can't be guessed.",
        "2. Send related changes as one execute_commands batch. The result gives the ids of the "
            + "shapes it made, and NOTE or WARNING lines to act on, such as a new shape covering "
            + "another or text that's hard to read. If a batch fails, resume it with just the corrected "
            + "command. The undo tool takes changes back (each command in "
            + "a batch is one), and redo brings them back.",
        "3. After each slide, look at it with render_slide, and run validate_layout to catch text "
            + "that overflows, shapes that collide or run off the slide, and poor contrast. "
            + "render_slide draws every shape at once; on an animated slide, pass clicks (0 for the "
            + "slide as it opens, N for after N clicks) to see it at one point.",
        "4. When several slides share a structure, finish one, then use synthesize_slide_script on "
            + "it and run_slide_script on a new slide with the same layout, changing only what "
            + "differs.",
        "5. Stacking works as in PowerPoint: get_slide_shapes lists shapes back to front, a new "
            + "shape goes on top, and reorder-shape moves one front, back, forward or backward.",
        "6. Text takes markdown: **bold**, *italic*, lines starting \"- \" for bullets. For a colour or "
            + "font per run, use set-text. To walk through code, make it with create_code_box, then one "
            + "highlight-code per click.",
        "7. add-animation takes easing, repeat, autoReverse, textBy (letter or word) and, per effect, "
            + "degrees, scalePercent or color; fill-color-change and line-color-change recolour a "
            + "shape. animationType draw reveals a line or arrow from its start; travel moves a shape to "
            + "another (toSpid) or along a connector or around a shape (alongSpid); shake shakes it; bounce: true "
            + "makes a fly-in or zoom land with a bounce. flow-along sends dots along a connector on a loop. "
            + "set-glow gives a shape or line a "
            + "soft glow; pulse-glow makes it glow on a click, briefly or to stay lit. count-up makes a "
            + "number count to the value its shape shows. set-transition morph glides shapes with the "
            + "same name from the slide before into place.",
        "8. For a design you'll repeat (a tile, a badge, a card), build one, group it, define-component it "
            + "naming what varies, then place-component it wherever it's needed (define it again to change it, "
            + "then update-instances brings the ones already placed up to date). For a slide you'll repeat, "
            + "save-slide-script it naming what varies, then run_slide_script it by name with new values. "
            + "export-library writes components and slide scripts to a library file; import-library brings "
            + "them in from one, or from another deck; remove-from-library takes them out.",
        "9. Sizes and positions take units (\"1in\", \"72pt\"); a bare number is EMU when it's "
            + "10000 or more (914400 EMU = 1 inch), and points below that.",
        "10. Changes stay in memory until a save command; a save that fails fails its batch. A save "
            + "refuses a file someone else changed since this session opened or saved it.");

    private final ToolDispatcher toolDispatcher;

    public MCPProtocolHandler(ToolDispatcher toolDispatcher) {
        this.toolDispatcher = toolDispatcher;
    }

    /**
     * Dispatch a single inbound request. Returns the outbound response,
     * or {@code null} for notifications (e.g., notifications/initialized).
     */
    public JsonObject handleRequest(JsonObject request) {
        String method = request.has("method") ? request.get("method").getAsString() : "";
        JsonElement id = request.get("id"); // null for notifications

        switch (method) {
            case "initialize":
                return buildInitializeResponse(id);

            case "notifications/initialized":
                return null;

            case "tools/list":
                return buildToolsListResponse(id);

            case "tools/call":
                return handleToolsCall(request, id);

            case "ping":
                return JsonRpcFrames.result(id, new JsonObject());

            default:
                return JsonRpcFrames.error(id, JsonRpcFrames.METHOD_NOT_FOUND,
                    "Method not found: " + method);
        }
    }

    private JsonObject buildInitializeResponse(JsonElement id) {
        JsonObject result = new JsonObject();
        result.addProperty("protocolVersion", PROTOCOL_VERSION);

        JsonObject capabilities = new JsonObject();
        capabilities.add("tools", new JsonObject());
        result.add("capabilities", capabilities);

        JsonObject serverInfo = new JsonObject();
        serverInfo.addProperty("name", SERVER_NAME);
        serverInfo.addProperty("version", SERVER_VERSION);
        result.add("serverInfo", serverInfo);
        result.addProperty("instructions", INSTRUCTIONS);

        return JsonRpcFrames.result(id, result);
    }

    private JsonObject buildToolsListResponse(JsonElement id) {
        JsonObject result = new JsonObject();
        JsonArray toolsArray = new JsonArray();

        addTools(toolsArray, LLMToolDefinitions.getCoreTools());
        addTools(toolsArray, LLMToolDefinitions.getDeferredTools());

        result.add("tools", toolsArray);
        return JsonRpcFrames.result(id, result);
    }

    private void addTools(JsonArray array, List<ToolDefinition> tools) {
        for (ToolDefinition td : tools) {
            // fetch_tool_schemas is a lazy-load helper for LLM API flows;
            // MCP declares every schema upfront so it's redundant here.
            if ("fetch_tool_schemas".equals(td.name())) continue;

            JsonObject tool = new JsonObject();
            tool.addProperty("name", td.name());
            tool.addProperty("description", td.description());

            try {
                tool.add("inputSchema", JsonParser.parseString(td.inputSchema()));
            } catch (Exception e) {
                JsonObject emptySchema = new JsonObject();
                emptySchema.addProperty("type", "object");
                tool.add("inputSchema", emptySchema);
            }

            array.add(tool);
        }
    }

    private JsonObject handleToolsCall(JsonObject request, JsonElement id) {
        try {
            JsonObject params = request.getAsJsonObject("params");
            if (params == null) {
                return JsonRpcFrames.error(id, JsonRpcFrames.INVALID_PARAMS, "Missing params");
            }

            String toolName = params.has("name") ? params.get("name").getAsString() : null;
            if (toolName == null || toolName.isEmpty()) {
                return JsonRpcFrames.error(id, JsonRpcFrames.INVALID_PARAMS, "Missing tool name");
            }

            String argsJson = "{}";
            if (params.has("arguments") && !params.get("arguments").isJsonNull()) {
                argsJson = GSON.toJson(params.get("arguments"));
            }

            logger.info("Tool call: {} | args: {}", toolName,
                argsJson.length() > 200 ? argsJson.substring(0, 200) + "..." : argsJson);

            String result = toolDispatcher.dispatch(toolName, argsJson);

            logger.info("Tool result: {}", result != null && result.length() > 200
                ? result.substring(0, 200) + "..." : result);

            // render_slide / render_slides emit a PNG -- inline the bytes
            // as an MCP image content block so clients sandboxed away from
            // the server's filesystem (Claude Desktop via mcp-remote is the
            // canonical case) can actually see the render without having to
            // read a path that doesn't exist on their side. The contact
            // sheet from render_slides is what an agent actually wants for
            // a deck overview, so it has to round-trip the bytes too.
            if ("render_slide".equals(toolName) || "render_slides".equals(toolName)) {
                byte[] bytes = toolDispatcher.getLastRenderBytes();
                if (bytes != null && bytes.length > 0) {
                    return buildToolResultWithImage(id, result, bytes, "image/png");
                }
            }

            return buildToolResult(id, result, false);

        } catch (Exception e) {
            logger.error("Tool call error: {}", e.getMessage());
            return buildToolResult(id, "Error: " + e.getMessage(), true);
        }
    }

    /**
     * Build a tool-call response whose {@code content} array contains
     * both a text block (diagnostics from the tool) and an image block
     * (base64-encoded bytes of the rendered PNG). MCP spec: image
     * blocks have {@code type=image, data=&lt;base64&gt;, mimeType}.
     * Package-private for direct testing.
     */
    JsonObject buildToolResultWithImage(JsonElement id, String text,
                                        byte[] imageBytes, String mimeType) {
        JsonObject result = new JsonObject();
        JsonArray content = new JsonArray();

        JsonObject textBlock = new JsonObject();
        textBlock.addProperty("type", "text");
        textBlock.addProperty("text", text != null ? text : "");
        content.add(textBlock);

        JsonObject imageBlock = new JsonObject();
        imageBlock.addProperty("type", "image");
        imageBlock.addProperty("data", java.util.Base64.getEncoder().encodeToString(imageBytes));
        imageBlock.addProperty("mimeType", mimeType);
        content.add(imageBlock);

        result.add("content", content);
        return JsonRpcFrames.result(id, result);
    }

    private JsonObject buildToolResult(JsonElement id, String text, boolean isError) {
        JsonObject result = new JsonObject();

        JsonArray content = new JsonArray();
        JsonObject textBlock = new JsonObject();
        textBlock.addProperty("type", "text");
        textBlock.addProperty("text", text != null ? text : "");
        content.add(textBlock);

        result.add("content", content);
        if (isError) {
            result.addProperty("isError", true);
        }

        return JsonRpcFrames.result(id, result);
    }
}
