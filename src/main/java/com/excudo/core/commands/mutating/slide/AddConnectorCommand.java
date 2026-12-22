package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command for adding connector shapes (p:cxnSp) to slides.
 *
 * Connectors in OOXML use p:cxnSp elements (not p:sp) and can optionally
 * bind to connection points on other shapes via start/end SPID and index.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code add-connector} derives from the class name.
 */
public class AddConnectorCommand extends AbstractCommand 
        implements com.excudo.core.commands.CreatesShapes, com.excudo.core.commands.ReportsNotes {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<String> TYPE = Parameter.ofString("type")
        .description("Connector type: straight, elbow (right angles), curved, routed (right angles round the "
            + "shapes in the way, with rounded corners; needs fromSpid and toSpid); line is a plain line")
        .llmName("connectorType").defaultValue("straight").build();
    static final Parameter<Long> X = Parameter.ofUnit("x")
        .description("Box form (CLI): left edge").required(false).build();
    static final Parameter<Long> Y = Parameter.ofUnit("y")
        .description("Box form (CLI): top edge").required(false).build();
    static final Parameter<Long> WIDTH = Parameter.ofUnit("width")
        .description("Box form (CLI): width").required(false).build();
    static final Parameter<Long> HEIGHT = Parameter.ofUnit("height")
        .description("Box form (CLI): height").required(false).build();
    static final Parameter<Integer> FROM = Parameter.ofInt("from")
        .spid().description("Shape the connector starts at; it leaves the side facing the other shape")
        .llmName("fromSpid").required(false).build();
    static final Parameter<Integer> TO = Parameter.ofInt("to")
        .spid().description("Shape the connector ends at")
        .llmName("toSpid").required(false).build();
    static final Parameter<Long> X1 = Parameter.ofUnit("x1")
        .description("Start point x, when not joining shapes").required(false).build();
    static final Parameter<Long> Y1 = Parameter.ofUnit("y1")
        .description("Start point y").required(false).build();
    static final Parameter<Long> X2 = Parameter.ofUnit("x2")
        .description("End point x").required(false).build();
    static final Parameter<Long> Y2 = Parameter.ofUnit("y2")
        .description("End point y").required(false).build();
    static final Parameter<String> LINE_COLOR = Parameter.ofString("line-color",
            com.excudo.core.commands.ShapeCommandFactory::normalizeColor)
        .description("Line colour: hex (FF0000) or scheme name (accent1)")
        .llmName("lineColor").required(false).build();
    static final Parameter<String> START = Parameter.ofString("start")
        .description("CLI: start binding spid:site").required(false).build();
    static final Parameter<String> END = Parameter.ofString("end")
        .description("CLI: end binding spid:site").required(false).build();
    static final Parameter<Long> CORNER_RADIUS = Parameter.ofUnit("corner-radius")
        .description("routed: how round its corners are (default 12px)").llmName("cornerRadius").required(false).build();
    static final Parameter<Long> CLEARANCE = Parameter.ofUnit("clearance")
        .description("routed: how far it keeps from shapes (default its corner radius)").required(false).build();
    static final Parameter<String> PATH = Parameter.ofString("path")
        .description("Draw the line along this path instead: M x y, then L x y, H x, V y or C x1 y1 x2 y2 x y, "
            + "e.g. M 1in 2in L 4in 2in L 4in 5in. Positions on the slide, with units as x has; no box needed. "
            + "With x and y, measured from there").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Add a connector shape to a slide")
        .llmEnabled(true)
        .llmDescription("Draw a line or arrow. Give fromSpid and toSpid to join two shapes: it runs between "
            + "the sides that face each other and stays attached when they move in PowerPoint. Or give "
            + "x1, y1, x2, y2 for a free line, or path for one with bends of your own. tailEnd \"triangle\" puts an arrowhead at the end. "
            + "Shapes inside groups can be joined too. connectorType routed finds a path of right angles round "
            + "every shape in the way, with rounded corners (cornerRadius): for diagrams whose arrows mustn't "
            + "cross a box. A routed connector is drawn as its own path; move-shape, resize-shape, "
            + "rotate-shape and arrange route it again when a shape it joins changes (PowerPoint itself "
            + "won't move it); a draw animation on it turns to draw the new route from its start.")
        .parameter(SLIDE)
        .parameter(TYPE)
        .parameter(X)
        .parameter(Y)
        .parameter(WIDTH)
        .parameter(HEIGHT)
        .parameter(FROM)
        .parameter(TO)
        .parameter(X1).parameter(Y1).parameter(X2).parameter(Y2)
        .parameter(com.excudo.core.commands.OutlineOptions.HEAD_END)
        .parameter(com.excudo.core.commands.OutlineOptions.TAIL_END)
        .parameter(LINE_COLOR)
        .parameter(com.excudo.core.commands.OutlineOptions.LINE_WIDTH)
        .parameter(com.excudo.core.commands.OutlineOptions.LINE_DASH)
        .parameter(START)
        .parameter(END)
        .parameter(PATH)
        .parameter(CORNER_RADIUS)
        .parameter(CLEARANCE)
        .example("add-connector 1 line 100 100 500 0")
        .example("add-connector 1 routed --from 3 --to 5 --tail-end triangle --corner-radius 12px")
        .example("add-connector 1 line --path \"M 1in 2in L 4in 2in L 4in 5in\" --tail-end triangle")
        .example("add-connector 1 elbow 100 100 500 300 --tail-end triangle")
        .example("add-connector 1 straight --from 3 --to 5 --tail-end triangle")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(AddConnectorCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        String type = p.get(TYPE).toLowerCase();
        if (!java.util.Set.of("line", "straight", "elbow", "curved", "routed").contains(type)) {
            throw new IllegalArgumentException("connectorType must be straight, elbow, curved, routed or line, not '"
                + type + "'");
        }
        Integer from = p.opt(FROM).orElse(null), to = p.opt(TO).orElse(null);
        String path = p.opt(PATH).orElse(null);
        if (path != null) {
            if (type.equals("routed") || from != null || to != null || p.opt(X1).isPresent() || p.opt(X2).isPresent()
                    || p.opt(START).isPresent() || p.opt(END).isPresent()) {
                throw new IllegalArgumentException("a line drawn along a path isn't attached to shapes or routed: give path "
                    + "without fromSpid, toSpid, x1, y1, x2, y2 or connectorType routed, or leave path out");
            }
            com.excudo.core.geometry.DrawnPath drawn = com.excudo.core.geometry.DrawnPath.parse(path,
                p.opt(X).orElse(0L), p.opt(Y).orElse(0L));
            AddConnectorCommand command = lineOf(p, ctx, "line", drawn.box(), null, null, null, null, drawn.path());
            command.noteOtherSize(p.opt(WIDTH).orElse(null), p.opt(HEIGHT).orElse(null));
            return command;
        }
        if (type.equals("routed")) {
            if (from == null || to == null) throw new IllegalArgumentException("a routed connector needs fromSpid and toSpid");
            long radius = p.opt(CORNER_RADIUS).orElse(12 * com.excudo.core.model.units.Emu.PER_PIXEL);
            long clearance = p.opt(CLEARANCE).orElse(Math.max(radius, 6 * com.excudo.core.model.units.Emu.PER_PIXEL));
            Object[] routed = routed(ctx.orchestrator(), p.get(SLIDE), from, to, radius, clearance, null);
            AddConnectorCommand command = lineOf(p, ctx, "line", (ShapeGeometry) routed[0],
                null, null, null, null, (String) routed[1]);
            command.route = new RoutedArrows.Route(from, to, radius, clearance);
            return command;
        }
        com.excudo.core.geometry.ConnectorRoute route;
        if (from != null || to != null) {
            if (from == null || to == null) throw new IllegalArgumentException("give both fromSpid and toSpid");
            route = joining(ctx.orchestrator(), p.get(SLIDE), from, to, !type.equals("straight") && !type.equals("line"));
        } else if (p.opt(X1).isPresent() || p.opt(X2).isPresent()) {
            route = com.excudo.core.geometry.ConnectorRoute.between(
                need(p, X1), need(p, Y1), need(p, X2), need(p, Y2));
        } else {
            ShapeGeometry box = new ShapeGeometry(need(p, X), need(p, Y), need(p, WIDTH), need(p, HEIGHT));
            route = new com.excudo.core.geometry.ConnectorRoute(box, null, null);
        }
        int[] startBind = parseEndpoint(p.opt(START).orElse(null));
        int[] endBind = parseEndpoint(p.opt(END).orElse(null));
        Integer startSpid = from != null ? (route.startSite() != null ? from : null) : (startBind[0] < 0 ? null : startBind[0]);
        Integer startIdx = from != null ? route.startSite() : (startBind[1] < 0 ? null : startBind[1]);
        Integer endSpid = to != null ? (route.endSite() != null ? to : null) : (endBind[0] < 0 ? null : endBind[0]);
        Integer endIdx = to != null ? route.endSite() : (endBind[1] < 0 ? null : endBind[1]);

        return lineOf(p, ctx, type, route.geometry(), startSpid, startIdx, endSpid, endIdx, null);
    }

    /** The command for this line, with the ends, colour, width and dash asked for. */
    private static AddConnectorCommand lineOf(CommandParameters p, CommandContext ctx, String type, ShapeGeometry box,
            Integer startSpid, Integer startIdx, Integer endSpid, Integer endIdx, String path) {
        com.excudo.core.commands.OutlineOptions outline = com.excudo.core.commands.OutlineOptions.from(p);
        AddConnectorCommand command = new AddConnectorCommand(p.get(SLIDE), type, box,
            outline.headEnd(), outline.tailEnd(), p.opt(LINE_COLOR).orElse(null), null,
            startSpid, startIdx, endSpid, endIdx, path, ctx.orchestrator());
        // Width and dash are merged in once the connector exists, as set-style would
        command.outline = new com.excudo.core.commands.OutlineOptions(
            outline.lineWidthEmu(), outline.dash(), null, null, null);
        return command;
    }

    private final java.util.List<String> notes = new java.util.ArrayList<>();

    @Override
    public java.util.List<String> getNotes() {
        return java.util.List.copyOf(notes);
    }

    /** Say so when a width or height was given with a path of another size: the path isn't stretched to it. */
    private void noteOtherSize(Long width, Long height) {
        if (differs(width, geometry.getWidth()) || differs(height, geometry.getHeight())) {
            notes.add("NOTE: the path is " + new com.excudo.core.model.units.Emu(geometry.getWidth()) + " by "
                + new com.excudo.core.model.units.Emu(geometry.getHeight())
                + ", drawn at that size: width and height don't stretch it");
        }
    }

    private static boolean differs(Long given, long drawn) {
        return given != null && Math.abs(given - drawn) > Math.max(given, drawn) / 10;
    }

    private static long need(CommandParameters p, Parameter<Long> param) {
        return p.opt(param).orElseThrow(() -> new IllegalArgumentException(
            "give fromSpid and toSpid, or x1, y1, x2 and y2, or path"));
    }

    /** The route between two top-level shapes on the slide. */
    private static com.excudo.core.geometry.ConnectorRoute joining(PPTXOrchestrator orchestrator, int slide,
            int from, int to, boolean bent) {
        com.excudo.core.model.ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData()
            .orElseThrow(() -> new IllegalArgumentException("Slide " + slide + " not found"));
        com.excudo.core.model.SlideShape a = registry.getShape(from), b = registry.getShape(to);
        if (a == null) throw new IllegalArgumentException("Shape with SPID " + from + " not found");
        if (b == null) throw new IllegalArgumentException("Shape with SPID " + to + " not found");
        // A shape inside a group can be joined: PowerPoint attaches the connector
        // (at the top level) to the grouped shape's own id. The registry gives
        // grouped shapes in slide coordinates, so the route is the same.
        return com.excudo.core.geometry.ConnectorRoute.joining(a.getGeometry(), a.getType().getOoxmlPreset(),
            b.getGeometry(), b.getType().getOoxmlPreset(), bent);
    }

    /**
     * A route of right angles from one shape to another, round the slide's
     * other top-level shapes (connectors and lines don't block), as {box,
     * path in the box's coordinates}. {@code routing} is the arrow being
     * routed again, if any: its old path isn't something to keep clear of.
     */
    static Object[] routed(PPTXOrchestrator orchestrator, int slide, int from, int to, long radius,
                                   long clearance, Integer routing) {
        com.excudo.core.model.ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData()
            .orElseThrow(() -> new IllegalArgumentException("Slide " + slide + " not found"));
        com.excudo.core.model.SlideShape a = registry.getShape(from), b = registry.getShape(to);
        if (a == null) throw new IllegalArgumentException("Shape with SPID " + from + " not found");
        if (b == null) throw new IllegalArgumentException("Shape with SPID " + to + " not found");
        java.util.List<com.excudo.core.geometry.OrthogonalRouter.Box> obstacles = new java.util.ArrayList<>();
        // Where lines already meet shapes, so this one meets them somewhere else
        java.util.List<double[]> taken = new java.util.ArrayList<>();
        // and where they run, so it doesn't run along them
        java.util.List<double[]> runs = new java.util.ArrayList<>();
        for (com.excudo.core.model.SlideShape s : registry.getAllShapes()) {
            if (s == null || s.getGeometry() == null || !MotionPaths.isLine(s)) continue;
            if (routing != null && s.getSpid() == routing) continue;
            try {
                taken.add(MotionPaths.lineStart(orchestrator, slide, s.getSpid(), false));
                taken.add(MotionPaths.lineStart(orchestrator, slide, s.getSpid(), true));
                runs.addAll(straightRuns(s, taken.get(taken.size() - 2), taken.get(taken.size() - 1)));
            } catch (RuntimeException ignored) {
                // A line whose ends can't be worked out takes no points
            }
        }
        for (com.excudo.core.model.SlideShape s : registry.getAllShapes()) {
            if (s == null || s.getGeometry() == null || registry.getParentSpid(s.getSpid()) > 0) continue;
            if (routing != null && s.getSpid() == routing) continue;
            if (s.getType() == com.excudo.core.model.SlideShape.ShapeType.CONNECTION
                    || s.getType() == com.excudo.core.model.SlideShape.ShapeType.LINE
                    || com.excudo.core.model.OpenPaths.isOpenPath(s.getXmlElement())) continue;
            ShapeGeometry g = s.getGeometry();
            if (g.getWidth() <= 0 || g.getHeight() <= 0) continue;
            obstacles.add(box(g));
        }
        java.util.List<double[]> pts = com.excudo.core.geometry.OrthogonalRouter.route(
            box(a.getGeometry()), box(b.getGeometry()), obstacles, clearance, 4.0 * clearance, taken, runs);
        if (pts == null) {
            throw new IllegalArgumentException("No route from SPID " + from + " to SPID " + to
                + " clears the shapes in the way by " + new com.excudo.core.model.units.Emu(clearance)
                + "; give a smaller clearance or make room");
        }
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (double[] pt : pts) {
            minX = Math.min(minX, pt[0]); minY = Math.min(minY, pt[1]);
            maxX = Math.max(maxX, pt[0]); maxY = Math.max(maxY, pt[1]);
        }
        long x = Math.round(minX), y = Math.round(minY);
        ShapeGeometry box = new ShapeGeometry(x, y, Math.round(maxX) - x, Math.round(maxY) - y, 0);
        return new Object[] {box, com.excudo.core.geometry.OrthogonalRouter.path(pts, x, y, radius)};
    }

    /** A line's horizontal and vertical stretches on the slide, as {x1, y1, x2, y2}. */
    private static java.util.List<double[]> straightRuns(com.excudo.core.model.SlideShape line, double[] from, double[] to) {
        java.util.List<double[]> out = new java.util.ArrayList<>();
        if (!com.excudo.core.model.OpenPaths.isOpenPath(line.getXmlElement())) {
            if (from[0] == to[0] || from[1] == to[1]) out.add(new double[] {from[0], from[1], to[0], to[1]});
            return out;
        }
        ShapeGeometry g = line.getGeometry();
        String path = com.excudo.core.model.OpenPaths.pathOf(line.getXmlElement(), g.getWidth(), g.getHeight());
        if (path == null) return out;
        String[] t = path.trim().split("\\s+");
        double x = 0, y = 0;
        for (int i = 0; i < t.length; ) {
            int points = switch (t[i]) { case "M", "L" -> 1; case "C" -> 3; default -> 0; };
            if (points == 0) { i++; continue; }
            double nx = g.getX() + Double.parseDouble(t[i + points * 2 - 1]);
            double ny = g.getY() + Double.parseDouble(t[i + points * 2]);
            if (t[i].equals("L") && (nx == x || ny == y)) out.add(new double[] {x, y, nx, ny});
            x = nx;
            y = ny;
            i += 1 + points * 2;
        }
        return out;
    }

    private static com.excudo.core.geometry.OrthogonalRouter.Box box(ShapeGeometry g) {
        return com.excudo.core.geometry.OrthogonalRouter.Box.of(g.getX(), g.getY(), g.getWidth(), g.getHeight());
    }

    private static int[] parseEndpoint(String binding) {
        if (binding == null || !binding.contains(":")) return new int[]{-1, -1};
        String[] parts = binding.split(":");
        return new int[]{Integer.parseInt(parts[0]), Integer.parseInt(parts[1])};
    }

    /** Width and dash, applied after the connector exists; null for none. */
    private com.excudo.core.commands.OutlineOptions outline;

    /** The whole line, as a cloned connector had it; replaces the one written. Null for none. */
    private com.excudo.core.model.ShapeLine line;

    public void setLine(com.excudo.core.model.ShapeLine line) {
        this.line = line;
    }

    /** A glow to give the connector once made (a slide script's copy of a glowing wire). */
    private com.excudo.core.model.ShapeGlow glow;

    public void setGlow(com.excudo.core.model.ShapeGlow glow) {
        this.glow = glow;
    }

    private final int slideNumber;
    private final String connectorType; // line, straight, elbow, curved
    private final ShapeGeometry geometry;
    private final String headEnd; // none, triangle, arrow, etc.
    private final String tailEnd;
    private final String lineColor; // hex or scheme
    private final String lineStyle; // null/solid/dash
    private final Integer startSpid; // connection start shape
    /** For a routed arrow: what it joins and how. */
    private RoutedArrows.Route route;
    private final Integer startIdx;  // connection point index
    private final Integer endSpid;   // connection end shape
    private final Integer endIdx;
    private final String customPath; // for freeform connectors
    private final PPTXOrchestrator orchestrator;
    private Integer createdSpid = null;

    public AddConnectorCommand(int slideNumber, String connectorType, ShapeGeometry geometry,
                               String headEnd, String tailEnd, String lineColor, String lineStyle,
                               Integer startSpid, Integer startIdx, Integer endSpid, Integer endIdx,
                               String customPath, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (geometry == null) throw new IllegalArgumentException("Geometry cannot be null");
        this.slideNumber = slideNumber;
        this.connectorType = connectorType != null ? connectorType : "line";
        this.geometry = geometry;
        this.headEnd = headEnd;
        this.tailEnd = tailEnd;
        this.lineColor = lineColor;
        this.lineStyle = lineStyle;
        this.startSpid = startSpid;
        this.startIdx = startIdx;
        this.endSpid = endSpid;
        this.endIdx = endIdx;
        this.customPath = customPath;
        this.orchestrator = orchestrator;
    }

    @Override
    protected Undo apply() throws Exception {
        try {
            ExecutionResult<Integer> result = orchestrator.addConnector(slideNumber, connectorType, geometry,
                headEnd, tailEnd, lineColor, lineStyle, startSpid, startIdx, endSpid, endIdx, customPath);
            if (result.isSuccess()) {
                createdSpid = result.getData().orElse(null);
                if (createdSpid != null && route != null) {
                    // What it joins, kept on the arrow so it can be routed again when either shape moves
                    orchestrator.updateShapeName(slideNumber, createdSpid, route.name());
                }
                if (createdSpid != null && (line != null || glow != null || (outline != null && !outline.isEmpty()))) {
                    try {
                        if (line != null) {
                            ExecutionResult<Void> lined = orchestrator.updateShapeLine(slideNumber, createdSpid, line);
                            if (!lined.isSuccess()) throw new IllegalStateException(lined.getMessage());
                        }
                        if (outline != null && !outline.isEmpty()) outline.applyTo(orchestrator, slideNumber, createdSpid);
                        if (glow != null) {
                            org.w3c.dom.Element cxn = orchestrator.getShapeRegistry(slideNumber).getData()
                                .map(r -> r.getShape(createdSpid)).map(com.excudo.core.model.SlideShape::getXmlElement)
                                .orElseThrow(() -> new IllegalStateException("the connector isn't on the slide"));
                            org.w3c.dom.Element spPr = null;
                            for (org.w3c.dom.Node n = cxn.getFirstChild(); n != null; n = n.getNextSibling()) {
                                if (n instanceof org.w3c.dom.Element e && "spPr".equals(e.getLocalName())) spPr = e;
                            }
                            com.excudo.xml.builders.ShapeStyleXMLWriter.writeGlow(cxn.getOwnerDocument(), spPr, glow);
                            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slideNumber));
                        }
                    } catch (RuntimeException e) {
                        orchestrator.removeShape(slideNumber, createdSpid);
                        createdSpid = null;
                        throw new CommandExecutionException(getDescription(), "execute",
                            "Failed to set the line: " + e.getMessage());
                    }
                }
            } else {
                throw new CommandExecutionException(getDescription(), "execute", "Failed: " + result.getMessage());
            }
        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
        return createdSpid != null ? this::revert : null;
    }

    private void revert() {
        try {
            orchestrator.removeShape(slideNumber, createdSpid);
            createdSpid = null;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "undo", e.getMessage(), e);
        }
    }

    @Override
    public String getDescription() {
        return String.format("Add %s connector on slide %d at (%d,%d)", connectorType, slideNumber, geometry.getX(), geometry.getY());
    }

    public Integer getCreatedSpid() { return createdSpid; }

    @Override
    public java.util.List<Integer> getCreatedSpids() {
        return createdSpid == null ? java.util.List.of() : java.util.List.of(createdSpid);
    }
}
