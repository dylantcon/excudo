package com.excudo.core.synthesis.spec;

import com.excudo.core.introspection.TransitionDescriptor;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeStyle;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.TextBody;
import com.excudo.core.model.TransitionType;

import java.util.List;
import java.util.Objects;

/**
 * Sealed interface for the v1 {@code CommandSpec} vocabulary -- the
 * immutable value nodes of a {@link com.excudo.core.synthesis.CommandScript}
 * DAG. Each record below is a pure, hashable, JSON-serializable
 * description of one canonical Command; the
 * {@link SpecToCommandMapper} turns each spec into a concrete
 * {@code Command} instance at script-run time.
 *
 * <p><b>Why records, not Commands?</b> Live Command instances carry a
 * {@code PPTXOrchestrator} reference and aren't safe to compare, hash,
 * or serialize. Specs are pure data -- you can write them to disk,
 * hash them into a set, compute a DAG diff, ship them over the wire,
 * all without touching the document.
 *
 * <p><b>v1 vocabulary (14 specs):</b>
 * <ul>
 *   <li>Shapes: {@link AddShapeSpec}, {@link RemoveShapeSpec},
 *       {@link MoveSpec}, {@link ResizeSpec}, {@link RotateSpec},
 *       {@link SetTextSpec}, {@link SetShapeStyleSpec},
 *       {@link ReorderSpec}</li>
 *   <li>Animations: {@link AddAnimationSpec}, {@link RemoveAnimationSpec}</li>
 *   <li>Transitions: {@link SetTransitionSpec}, {@link ClearTransitionSpec}</li>
 *   <li>Groups: {@link CreateGroupSpec}, {@link UngroupSpec}</li>
 * </ul>
 *
 * <p><b>Deferred for v2:</b> {@code SetAnimationTimingSpec} (timing-only
 * updates to existing animations -- currently the synthesizer emits
 * remove+add when timing changes, mirroring what the writer does today)
 * and {@code SetShapeFontOverrideSpec} (run-level font deviations --
 * requires TextRun-level addressability not yet in the command surface).
 * Both are tracked in the plan's follow-up backlog.
 */
public sealed interface CommandSpec permits
        CommandSpec.AddShapeSpec,
        CommandSpec.RemoveShapeSpec,
        CommandSpec.MoveSpec,
        CommandSpec.ResizeSpec,
        CommandSpec.RotateSpec,
        CommandSpec.RenameShapeSpec,
        CommandSpec.SetTextBoxFlagSpec,
        CommandSpec.SetRunFormatSpec,
        CommandSpec.SetTextSpec,
        CommandSpec.SetShapeStyleSpec,
        CommandSpec.ReorderSpec,
        CommandSpec.AddAnimationSpec,
        CommandSpec.RemoveAnimationSpec,
        CommandSpec.SetAnimationTimingSpec,
        CommandSpec.SetTransitionSpec,
        CommandSpec.ClearTransitionSpec,
        CommandSpec.CreateGroupSpec,
        CommandSpec.UngroupSpec,
        CommandSpec.AddToGroupSpec,
        CommandSpec.DetachFromGroupSpec,
        CommandSpec.CreateCodeBoxSpec,
        CommandSpec.CreateDiagramSpec,
        CommandSpec.AddConnectorSpec,
        CommandSpec.AddPictureSpec,
        CommandSpec.PlaceComponentSpec,
        CommandSpec.SetShapeTagsSpec {

    /** Slide number this spec targets. Every spec carries it, so the
     *  DAG's node-to-slide mapping is self-contained. */
    int slideNumber();

    // ============================================================
    // Shapes
    // ============================================================

    /**
     * Create a new shape on a slide. Carries the add-time plain text
     * {@code text} plus the add-time {@code alignment} -- both match
     * {@code AddShapeCommand}'s parameter surface. Richer typed text
     * (multiple paragraphs, formatting runs) must be applied via a
     * follow-up {@link SetTextSpec} with a DAG edge depending on this
     * add; the synthesizer materializes that edge automatically. The
     * {@code style} and {@code name} are nullable and mean "use the
     * default" when null.
     *
     * <p>{@code sourceSpidHint} carries the SPID of the shape as it
     * existed in the source {@link com.excudo.core.synthesis.SlideState}
     * the synthesizer was diffing. Nullable because manually-constructed
     * specs won't have one. When non-null, the
     * {@link com.excudo.core.synthesis.SpecRewriter} uses it to record
     * "source SPID X maps to the fresh SPID this spec just allocated"
     * -- which in turn lets downstream specs that reference SPID X on
     * the source slide (animation targets, group children, etc.) get
     * rewritten to the post-add target SPID before execution.
     */
    record AddShapeSpec(
            int slideNumber,
            SlideShape.ShapeType shapeType,
            ShapeGeometry geometry,
            String text,
            String name,
            ShapeStyle style,
            String alignment,
            boolean isTextBox,
            Integer sourceSpidHint) implements CommandSpec {
        public AddShapeSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(shapeType, "shapeType");
            Objects.requireNonNull(geometry, "geometry");
        }

        /** Convenience constructor for callers that don't have a source
         *  SPID to thread through (manual tests, ad-hoc builders). */
        public AddShapeSpec(int slideNumber,
                SlideShape.ShapeType shapeType,
                ShapeGeometry geometry,
                String text,
                String name,
                ShapeStyle style,
                String alignment,
                boolean isTextBox) {
            this(slideNumber, shapeType, geometry, text, name, style, alignment, isTextBox, null);
        }
    }

    record RemoveShapeSpec(int slideNumber, int spid) implements CommandSpec {
        public RemoveShapeSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
        }
    }

    /** Change a shape's position (off). Size + rotation preserved. */
    record MoveSpec(int slideNumber, int spid, long newX, long newY) implements CommandSpec {
        public MoveSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
        }
    }

    /** Change a shape's size (ext). Position + rotation preserved. */
    record ResizeSpec(int slideNumber, int spid, long newWidth, long newHeight) implements CommandSpec {
        public ResizeSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
            if (newWidth < 0 || newHeight < 0) {
                throw new IllegalArgumentException("size must be non-negative");
            }
        }
    }

    /** Change a shape's rotation in degrees (the ShapeGeometry convention,
     *  not OOXML's 60000ths-of-degree raw form). */
    record RotateSpec(int slideNumber, int spid, double newRotationDegrees) implements CommandSpec {
        public RotateSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
        }
    }

    /** Rename a shape's {@code cNvPr/@name}. */
    /**
     * Give a shape exactly these shape tags (PowerPoint's Shape.Tags): what
     * Excudo records on a shape (a component instance's identity, a dim
     * level) and what add-ins keep there, so a copy keeps them. Empty
     * removes them all.
     */
    record SetShapeTagsSpec(int slideNumber, int spid, java.util.Map<String, String> tags) implements CommandSpec {
        public SetShapeTagsSpec {
            validateSlide(slideNumber);
            tags = tags == null ? java.util.Map.of()
                : java.util.Collections.unmodifiableMap(new java.util.TreeMap<>(tags));
        }
    }

    record RenameShapeSpec(int slideNumber, int spid, String newName) implements CommandSpec {
        public RenameShapeSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
            Objects.requireNonNull(newName, "newName");
        }
    }

    /** Toggle {@code cNvSpPr/@txBox} in place. Keeps the shape's SPID
     *  stable so downstream refs (animations, group children) don't
     *  need re-mapping. */
    record SetTextBoxFlagSpec(int slideNumber, int spid, boolean flag) implements CommandSpec {
        public SetTextBoxFlagSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
        }
    }

    /** Replace one text run's formatting inside a shape's txBody in
     *  place, scoped by (paragraph index, run index). Emitted by the
     *  synthesizer when a {@link SetTextSpec} would rewrite the whole
     *  body just to tweak one run's formatting. */
    record SetRunFormatSpec(
            int slideNumber,
            int spid,
            int paragraphIdx,
            int runIdx,
            com.excudo.core.model.TextRun newRun) implements CommandSpec {
        public SetRunFormatSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
            if (paragraphIdx < 0 || runIdx < 0) {
                throw new IllegalArgumentException("paragraph + run indices must be non-negative");
            }
            Objects.requireNonNull(newRun, "newRun");
        }
    }

    /**
     * Replace the full {@link TextBody} of a shape. The synthesizer
     * always emits this as a full replacement (not prepend/append): the
     * state diff works on the whole text body, so the minimum spec is
     * always the complete desired value. User-facing prepend/append
     * lives on {@code edit-content} at the command surface; the
     * synthesizer produces only REPLACE-equivalent specs.
     */
    record SetTextSpec(int slideNumber, int spid, TextBody textBody) implements CommandSpec {
        public SetTextSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
            Objects.requireNonNull(textBody, "textBody");
        }
    }

    /** Idempotent full style set. The differ decomposes to this when
     *  any of fill / line / themeStyleRef differs -- one spec, not three. */
    record SetShapeStyleSpec(int slideNumber, int spid, ShapeStyle style) implements CommandSpec {
        public SetShapeStyleSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
            Objects.requireNonNull(style, "style");
        }
    }

    /** Reorder a shape's z-order. Uses the existing {@code reorder}
     *  command's vocabulary. */
    record ReorderSpec(int slideNumber, int spid, Direction direction) implements CommandSpec {
        public enum Direction { FRONT, BACK, FORWARD, BACKWARD }
        public ReorderSpec {
            validateSlide(slideNumber);
            validateSpid(spid);
            Objects.requireNonNull(direction, "direction");
        }
    }

    // ============================================================
    // Animations
    // ============================================================

    /** Add an animation. The {@link AnimationBinding} carries the full
     *  effect + timing configuration. */
    record AddAnimationSpec(int slideNumber, AnimationBinding binding) implements CommandSpec {
        public AddAnimationSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(binding, "binding");
        }
    }

    /** Remove an animation by its timing-node cTn id (the same handle
     *  {@code orchestrator.removeAnimation} expects). */
    record RemoveAnimationSpec(int slideNumber, int timingNodeId) implements CommandSpec {
        public RemoveAnimationSpec {
            validateSlide(slideNumber);
            if (timingNodeId <= 0) {
                throw new IllegalArgumentException("timingNodeId must be positive");
            }
        }
    }

    /**
     * Update an existing animation's timing fields in place. Scoped by
     * the target animation's {@code cTn} id. Fields set to {@code null}
     * are left unchanged -- allowing a narrow duration-only update
     * without re-specifying delay.
     */
    record SetAnimationTimingSpec(
            int slideNumber,
            int timingNodeId,
            String newDuration,
            String newDelay) implements CommandSpec {
        public SetAnimationTimingSpec {
            validateSlide(slideNumber);
            if (timingNodeId <= 0) {
                throw new IllegalArgumentException("timingNodeId must be positive");
            }
        }
    }

    // ============================================================
    // Transitions
    // ============================================================

    /** Set an explicit slide-level transition. Inheritance is handled
     *  on the read side ({@link TransitionDescriptor#source()}); this
     *  spec always writes at the slide level. */
    record SetTransitionSpec(
            int slideNumber,
            TransitionType transitionType,
            String speed,
            Integer autoAdvanceMs,
            Integer durationMs) implements CommandSpec {
        public SetTransitionSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(transitionType, "transitionType");
            if (speed == null || speed.isBlank()) speed = "med";
        }

        /** Without a length: the transition's default (only Morph takes one). */
        public SetTransitionSpec(int slideNumber, TransitionType transitionType, String speed, Integer autoAdvanceMs) {
            this(slideNumber, transitionType, speed, autoAdvanceMs, null);
        }
    }

    /** Remove any slide-level transition override; the slide will
     *  inherit from its layout (or master) afterward. */
    record ClearTransitionSpec(int slideNumber) implements CommandSpec {
        public ClearTransitionSpec {
            validateSlide(slideNumber);
        }
    }

    // ============================================================
    // Groups
    // ============================================================

    /** Create a group containing the named existing children. The
     *  synthesizer materializes DAG edges from this spec to each
     *  child's {@link AddShapeSpec}. */
    record CreateGroupSpec(
            int slideNumber,
            List<Integer> childSpids,
            String groupName,
            Integer sourceSpidHint) implements CommandSpec {

        /** Without the source group's SPID: nothing later in the script can refer to it. */
        public CreateGroupSpec(int slideNumber, List<Integer> childSpids, String groupName) {
            this(slideNumber, childSpids, groupName, null);
        }

        public CreateGroupSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(childSpids, "childSpids");
            if (childSpids.isEmpty()) {
                throw new IllegalArgumentException("CreateGroupSpec needs at least one child SPID");
            }
            childSpids = List.copyOf(childSpids);
        }
    }

    /** Dissolve an existing group, leaving its children in the slide's
     *  top-level z-order. */
    record UngroupSpec(int slideNumber, int groupSpid) implements CommandSpec {
        public UngroupSpec {
            validateSlide(slideNumber);
            validateSpid(groupSpid);
        }
    }

    /** Move an existing top-level shape into an existing group while
     *  preserving visual position via the inverse coordinate transform. */
    record AddToGroupSpec(int slideNumber, int groupSpid, int childSpid) implements CommandSpec {
        public AddToGroupSpec {
            validateSlide(slideNumber);
            validateSpid(groupSpid);
            validateSpid(childSpid);
            if (groupSpid == childSpid) {
                throw new IllegalArgumentException("group and child SPIDs must differ");
            }
        }
    }

    /** Move a grouped child out to top-level, preserving visual position. */
    record DetachFromGroupSpec(int slideNumber, int childSpid) implements CommandSpec {
        public DetachFromGroupSpec {
            validateSlide(slideNumber);
            validateSpid(childSpid);
        }
    }

    // ============================================================
    // Compound primitives
    // ============================================================

    /**
     * Re-create a syntax-highlighted code box as a single high-level
     * spec. Synthesizer emits this when it sees a GROUP shape tagged with
     * {@code excudo:code_box_v1:<language>} -- without it, a single code
     * box decomposes into AddShape × 2 + CreateGroup + SetText × N, and
     * editing {@code code} would require the LLM to hand-rebuild the
     * syntax-highlight run tree.
     *
     * <p>{@code lineNumberColor} is nullable; null means the default
     * dim-gray gutter color. {@code width} / {@code height} are nullable
     * for the auto-size path the runtime command supports (auto-fit to
     * longest line + line count); a non-null value pins the dimension.
     *
     * <p>{@code sourceSpidHint} mirrors {@link AddShapeSpec#sourceSpidHint}
     * -- the GROUP's source-slide SPID gets remapped to the freshly
     * allocated SPID on execute, so downstream specs that reference the
     * group (animations, reorders) continue to point at the right shape.
     */
    record CreateCodeBoxSpec(
            int slideNumber,
            String language,
            String code,
            long x,
            long y,
            Long width,
            Long height,
            String lineNumberColor,
            Integer sourceSpidHint,
            com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand.Options options) implements CommandSpec {
        public CreateCodeBoxSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(code, "code");
            if (code.isEmpty()) {
                throw new IllegalArgumentException("code cannot be empty");
            }
            if (language == null || language.isBlank()) language = "text";
        }

        /** In the default style, size and no title. */
        public CreateCodeBoxSpec(int slideNumber, String language, String code, long x, long y,
                Long width, Long height, String lineNumberColor, Integer sourceSpidHint) {
            this(slideNumber, language, code, x, y, width, height, lineNumberColor, sourceSpidHint, null);
        }
    }

    /**
     * Re-create a mermaid diagram (flowchart or sequence) as a single
     * high-level spec. Synthesizer emits this when it sees a GROUP shape
     * tagged with {@code excudo:diagram_v1:<base64-source>} -- without
     * it, a diagram decomposes into dozens of AddShape specs (one per
     * node + one per connector + one per label). Editing the diagram
     * topology would require the LLM to redo the layout math by hand.
     *
     * <p>{@code mermaidSource} is the original mermaid text. {@code x},
     * {@code y}, {@code width}, {@code height} are nullable for the
     * runtime command's default-content-area behaviour.
     *
     * <p>{@code sourceSpidHint} mirrors {@link CreateCodeBoxSpec}'s --
     * the source-slide group SPID gets remapped to the freshly allocated
     * SPID on execute so downstream specs that target the diagram
     * (animations, reorders) continue to work post-replay.
     */
    /**
     * Place a component (define-component) at (x, y) with these values: an
     * instance synthesis met still as it was placed, collapsed to the one
     * step that makes it, the way a code box is. {@code sourceSpidHint} is
     * the instance group's SPID, remapped like a code box's so effects on
     * the instance follow it.
     */
    record PlaceComponentSpec(
            int slideNumber,
            String componentName,
            long x,
            long y,
            java.util.Map<String, String> values,
            Integer sourceSpidHint) implements CommandSpec {
        public PlaceComponentSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(componentName, "componentName");
            values = values == null ? java.util.Map.of()
                : java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(values));
        }
    }

    record CreateDiagramSpec(
            int slideNumber,
            String mermaidSource,
            Long x,
            Long y,
            Long width,
            Long height,
            Integer sourceSpidHint) implements CommandSpec {
        public CreateDiagramSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(mermaidSource, "mermaidSource");
            if (mermaidSource.isBlank()) {
                throw new IllegalArgumentException("mermaidSource cannot be blank");
            }
        }
    }

    // ============================================================
    // Connectors
    // ============================================================

    /**
     * Re-create a connector ({@code <p:cxnSp>}) including its endpoint
     * bindings. Mirrors {@code AddConnectorCommand}'s parameter surface:
     * the preset family ({@code connectorType}), the geometry, the
     * arrowhead types, the line color override, and the two endpoint
     * SPID + index pairs. Either endpoint may be null when the connector
     * floats untethered.
     *
     * <p>{@code sourceSpidHint} works like
     * {@link AddShapeSpec#sourceSpidHint}: the connector's source-slide
     * SPID is remapped to its allocated post-add SPID so downstream
     * specs (animation targets, reorder calls) referencing the
     * source-slide SPID rewrite cleanly. Endpoint SPIDs (startSpid,
     * endSpid) are remapped by {@link com.excudo.core.synthesis.SpecRewriter}
     * via the same spidMap, so a connector bound to a freshly added
     * shape resolves to its allocated SPID at execute time.
     */
    record AddConnectorSpec(
            int slideNumber,
            String connectorType,
            ShapeGeometry geometry,
            String headEnd,
            String tailEnd,
            String lineColor,
            Integer startSpid,
            Integer startIdx,
            Integer endSpid,
            Integer endIdx,
            String customPath,
            String name,
            Integer sourceSpidHint,
            com.excudo.core.model.ShapeLine line,
            com.excudo.core.model.ShapeGlow glow) implements CommandSpec {
        public AddConnectorSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(geometry, "geometry");
            if (connectorType == null || connectorType.isBlank()) connectorType = "line";
        }

        /** Without the full line (width, dash, opacity): just its colour and ends. */
        public AddConnectorSpec(int slideNumber, String connectorType, ShapeGeometry geometry,
                String headEnd, String tailEnd, String lineColor, Integer startSpid, Integer startIdx,
                Integer endSpid, Integer endIdx, String customPath, String name, Integer sourceSpidHint) {
            this(slideNumber, connectorType, geometry, headEnd, tailEnd, lineColor, startSpid, startIdx,
                endSpid, endIdx, customPath, name, sourceSpidHint, null, null);
        }

        /** With the full line, no glow. */
        public AddConnectorSpec(int slideNumber, String connectorType, ShapeGeometry geometry,
                String headEnd, String tailEnd, String lineColor, Integer startSpid, Integer startIdx,
                Integer endSpid, Integer endIdx, String customPath, String name, Integer sourceSpidHint,
                com.excudo.core.model.ShapeLine line) {
            this(slideNumber, connectorType, geometry, headEnd, tailEnd, lineColor, startSpid, startIdx,
                endSpid, endIdx, customPath, name, sourceSpidHint, line, null);
        }

        /** A copy on another slide or with other endpoints, keeping everything else. */
        public AddConnectorSpec with(int slide, Integer startSpid, Integer endSpid) {
            return new AddConnectorSpec(slide, connectorType, geometry, headEnd, tailEnd, lineColor,
                startSpid, startIdx, endSpid, endIdx, customPath, name, sourceSpidHint, line, glow);
        }
    }

    // ============================================================
    // Pictures
    // ============================================================

    /**
     * Recreate an embedded picture ({@code <p:pic>}) on a target slide.
     * The {@code blipRef.mediaPartName} is the in-deck OPC path of the
     * media bytes ({@link com.excudo.core.model.PPTXDocument#getMediaPart}
     * key); the runner allocates a fresh slide-local rId in the target
     * slide's .rels pointing at the same part. Cross-deck application
     * requires the media part to be transferred separately -- the apply
     * path fails loudly if the part is absent, never silently rebuilds
     * an empty frame.
     *
     * <p>{@code sourceSpidHint} mirrors {@link AddShapeSpec#sourceSpidHint}:
     * the source-slide SPID gets remapped to the freshly allocated SPID
     * via {@link com.excudo.core.synthesis.SpecRewriter} so downstream
     * specs (animation targets, reorders, connector endpoints) that
     * reference this picture's source SPID resolve to the new one.
     */
    record AddPictureSpec(
            int slideNumber,
            com.excudo.core.model.BlipRef blipRef,
            ShapeGeometry geometry,
            String name,
            Integer sourceSpidHint) implements CommandSpec {
        public AddPictureSpec {
            validateSlide(slideNumber);
            Objects.requireNonNull(blipRef, "blipRef");
            Objects.requireNonNull(geometry, "geometry");
        }
    }

    // ============================================================
    // Invariants shared across specs
    // ============================================================

    private static void validateSlide(int slideNumber) {
        if (slideNumber < 1) {
            throw new IllegalArgumentException("slideNumber must be >= 1");
        }
    }

    private static void validateSpid(int spid) {
        if (spid <= 0) {
            throw new IllegalArgumentException("spid must be > 0");
        }
    }
}
