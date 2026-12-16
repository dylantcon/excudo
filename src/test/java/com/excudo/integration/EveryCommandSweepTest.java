package com.excudo.integration;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CommandFactory;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.core.parsing.CommandLineParser;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandRegistry;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.test.utils.CheckingInvoker;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.*;

/**
 * Every command an agent can call, run with each example from its own help on
 * a deck with something to work on, through the checking invoker: a command
 * that does something must be undoable, its result must be valid OOXML, and
 * undo and redo must put the deck back exactly. A refusal (an error saying
 * what's wrong) is fine; a crash, a missing undo, or a broken file is not.
 *
 * <p>Commands that work on files or sessions (save, load, export, the theme
 * library) are left out: they aren't undone by design, and their examples
 * name relative files that would land in the working directory.
 */
public class EveryCommandSweepTest {

    @Test
    public void everyCommandsExamplesLeaveTheDeckWholeAndUndoable() {
        List<String> problems = new ArrayList<>();
        Map<String, String> outcomes = new TreeMap<>();
        for (Map.Entry<String, CommandSchema> e : new TreeMap<>(CommandRegistry.getAllSchemas()).entrySet()) {
            CommandSchema schema = e.getValue();
            if (!schema.isLlmEnabled()) continue;
            for (String example : schema.getExamples()) {
                String result = attempt(e.getKey(), example);
                outcomes.put(example, result);
                if (result.startsWith("PROBLEM")) problems.add(example + " -> " + result);
            }
        }
        // Commands whose own examples name things this deck doesn't have (slide 3, shape 12):
        // run each once in a scenario built for it, so every command is checked, not just refused
        for (String[] scenario : SCENARIOS) {
            String result = scenario(scenario);
            outcomes.put("[scenario] " + scenario[scenario.length - 1], result);
            if (!result.equals("ran")) problems.add("[scenario] " + scenario[scenario.length - 1] + " -> " + result);
        }
        StringBuilder report = new StringBuilder();
        long ran = outcomes.values().stream().filter(r -> r.equals("ran")).count();
        long refused = outcomes.values().stream().filter(r -> r.startsWith("refused")).count();
        long skipped = outcomes.values().stream().filter(r -> r.startsWith("skipped")).count();
        report.append("ran ").append(ran).append(", refused ").append(refused).append(", skipped ").append(skipped)
            .append(", problems ").append(problems.size()).append('\n');
        outcomes.forEach((ex, r) -> report.append("  ").append(r.startsWith("ran") ? "ok      " : r.startsWith("skipped")
            ? "skip    " : r.startsWith("refused") ? "refused " : "PROBLEM ").append(ex).append(r.startsWith("ran") ? "" : "  : " + r)
            .append('\n'));
        System.out.println(report);
        // Kept for reading: which examples ran, and why the others didn't
        try {
            java.nio.file.Files.writeString(java.nio.file.Path.of("build", "sweep-report.txt"), report.toString());
        } catch (java.io.IOException ignored) {
            // the report is a convenience; the assertion below is the test
        }
        assertTrue("\n" + String.join("\n", problems) + "\n\n" + report, problems.isEmpty());
    }

    /**
     * Setup steps (tool calls as "tool:json", or batch commands as JSON), then
     * the command checked, as a command line. {id} is the last shape a setup step
     * made; {anim} the first animation on slide 1.
     */
    private static final String[][] SCENARIOS = {
        {"{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"6,7\"}", "add-to-group 1 --group {id} --child 5"},
        {"{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"6,7\"}", "ungroup 1 {id}"},
        {"{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"5,6,7\"}", "detach-from-group 1 7"},
        {"clear-slide-content 1"},
        {"clear-slide-content 1 animations"},
        {"delete-slide 2"},
        {"move-slide 2 1"},
        {"remove-animation 1 {anim}"},
        {"update-animation 1 {anim} duration 1000"},
        {"dim 1 4 25"},
        {"flow-along 1 9"},
        {"{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"textBox\",\"x\":\"1in\",\"y\":\"6in\","
            + "\"width\":\"2in\",\"height\":\"0.5in\",\"text\":\"42\"}", "count-up 1 {id}"},
        {"create_code_box:{\"slideNumber\":2,\"code\":\"int a = 1;\\nint b = 2;\\nint c = 3;\",\"language\":\"java\"}",
            "highlight-code 2 {id} 1-2"},
        {"{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"6,7\"}", "define-component 1 {id} tile"},
        {"{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"6,7\"}",
            "{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":{id},\"name\":\"tile\"}",
            "place-component 2 tile --x 1in --y 1in"},
        {"{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"6,7\"}",
            "{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":{id},\"name\":\"tile\"}",
            "remove-from-library tile"},
        {"save-slide-script 1 map"},
        {"{\"type\":\"enhanced-content\",\"slideNumber\":1,\"iconKeyword\":\"rocket\"}", "recolor-icon 1 {id} accent1"},
        {"media:ppt/media/image1.png", "add-picture 1 ppt/media/image1.png 1in 1in 2in 2in"},
        {"add-placeholder slideLayout2 --type pic --idx 9 --x 838200 --y 1825625 --cx 4838700 --cy 4351338"},
    };

    private String scenario(String[] steps) {
        PPTXOrchestratorImpl orchestrator;
        try {
            orchestrator = deck();
        } catch (Exception e) {
            return "PROBLEM (no deck): " + oneLine(e);
        }
        var plain = new com.excudo.core.llm.ToolDispatcher(orchestrator, new CommandFactory(orchestrator),
            new com.excudo.core.commands.CommandInvoker());
        String id = null;
        for (int i = 0; i < steps.length - 1; i++) {
            String step = id == null ? steps[i] : steps[i].replace("{id}", id);
            String out;
            if (step.startsWith("media:")) {
                try {
                    var img = new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var png = new java.io.ByteArrayOutputStream();
                    javax.imageio.ImageIO.write(img, "png", png);
                    var media = new com.excudo.core.model.MediaElement(step.substring(6), "image/png", png.toByteArray());
                    var doc = orchestrator.getContext().get().getDocument();
                    doc.putMediaPart(media);
                    doc.getContentTypes().ensureMediaType(media);
                } catch (Exception e) {
                    return "PROBLEM (setup " + step + "): " + oneLine(e);
                }
                continue;
            } else if (step.contains(":{") && !step.startsWith("{")) {
                int c = step.indexOf(':');
                out = plain.dispatch(step.substring(0, c), step.substring(c + 1));
            } else {
                com.google.gson.JsonObject in = new com.google.gson.JsonObject();
                in.addProperty("commands", "[" + step + "]");
                out = plain.dispatch("execute_commands", in.toString());
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)spids? (\\d+)|SPID (\\d+)").matcher(out);
            if (out.startsWith("Error") || out.contains("FAILED")) return "PROBLEM (setup " + step + "): " + oneLine(new Exception(out));
            if (m.find()) id = m.group(1) != null ? m.group(1) : m.group(2);
        }
        String line = steps[steps.length - 1];
        if (id != null) line = line.replace("{id}", id);
        if (line.contains("{anim}")) line = line.replace("{anim}", firstAnimation(orchestrator));
        String[] tokens = CommandLineParser.parseCommand(line);
        Command command;
        try {
            CommandParameters params = CommandRegistry.getSchema(tokens[0]).parse(Arrays.copyOfRange(tokens, 1, tokens.length));
            command = new CommandFactory(orchestrator).createCommand(params, null);
        } catch (Exception e) {
            return "PROBLEM (doesn't build): " + oneLine(e) + where(e);
        }
        try {
            new CheckingInvoker(orchestrator).executeCommand(command);
        } catch (AssertionError e) {
            return "PROBLEM (the checking invoker): " + oneLine(e);
        } catch (RuntimeException e) {
            return "PROBLEM (" + e.getClass().getSimpleName() + "): " + oneLine(e) + where(e);
        }
        if (!command.isExecuted()) return "PROBLEM: didn't execute";
        if (!command.getClass().getPackageName().endsWith(".readonly") && !command.canUndo()) {
            return "PROBLEM: did something but can't be undone";
        }
        return "ran";
    }

    /** The timing node id of the first effect on slide 1. */
    private static String firstAnimation(PPTXOrchestratorImpl o) {
        var ctns = o.getContext().get().getDocument().getSlideDocument(1).getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < ctns.getLength(); i++) {
            var c = (org.w3c.dom.Element) ctns.item(i);
            if (c.hasAttribute("presetClass")) return c.getAttribute("id");
        }
        return "0";
    }

    private String attempt(String name, String example) {
        Command command;
        PPTXOrchestratorImpl orchestrator;
        CheckingInvoker invoker;
        try {
            orchestrator = deck();
            invoker = new CheckingInvoker(orchestrator);
            String[] tokens = CommandLineParser.parseCommand(example);
            CommandSchema schema = CommandRegistry.getSchema(name);
            CommandParameters params = schema.parse(Arrays.copyOfRange(tokens, 1, tokens.length));
            command = new CommandFactory(orchestrator).createCommand(params, null);
        } catch (com.excudo.core.parsing.CommandParseException e) {
            // Whatever the deck, an example in a command's own help must at least parse:
            // an agent copies it
            return "PROBLEM (its own help example doesn't parse): " + oneLine(e);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return "refused (doesn't build here): " + oneLine(e);
        } catch (Exception | AssertionError e) {
            return "PROBLEM (crashed building it): " + e.getClass().getSimpleName() + ": " + oneLine(e) + where(e);
        }
        if (command == null) return "refused: no command built";
        String pkg = command.getClass().getPackageName();
        if (pkg.endsWith(".meta")) return "skipped: file or session command";
        boolean readOnly = pkg.endsWith(".readonly");
        try {
            invoker.executeCommand(command);
        } catch (AssertionError e) {
            return "PROBLEM (the checking invoker): " + oneLine(e);
        } catch (CommandExecutionException | IllegalArgumentException | IllegalStateException
                 | UnsupportedOperationException e) {
            // Undo and redo are the harness's, after the command worked: a failure there is never a refusal
            if (String.valueOf(e.getMessage()).contains("during undo") || String.valueOf(e.getMessage()).contains("Redo failed")) {
                return "PROBLEM (undo or redo failed): " + oneLine(e);
            }
            return "refused: " + oneLine(e);
        } catch (RuntimeException e) {
            return "PROBLEM (crashed): " + e.getClass().getSimpleName() + ": " + oneLine(e) + where(e);
        }
        if (!command.isExecuted()) return "refused: didn't execute";
        if (!readOnly && !command.canUndo()) return "PROBLEM: did something but can't be undone";
        return "ran";
    }

    /** Where a crash happened: the top few frames in Excudo's own code. */
    private static String where(Throwable e) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        for (StackTraceElement f : e.getStackTrace()) {
            if (!f.getClassName().startsWith("com.excudo") || f.getClassName().contains("EveryCommandSweepTest")) continue;
            sb.append(n == 0 ? " at " : " <- ").append(f.getClassName().replaceAll(".*\\.", "")).append('.')
                .append(f.getMethodName()).append(':').append(f.getLineNumber());
            if (++n == 3) break;
        }
        return sb.toString();
    }

    private static String oneLine(Throwable e) {
        String m = String.valueOf(e.getMessage());
        Throwable c = e.getCause();
        if (c != null && c.getMessage() != null && !m.contains(c.getMessage())) m += " <- " + c.getMessage();
        m = m.replaceAll("\\s+", " ");
        return m.length() > 1400 ? m.substring(0, 1400) + "..." : m;
    }

    /**
     * A deck with something for examples to work on: shapes with ids 2 to 9 on
     * slide 1 (text, a group, a connector, an animation), and a second slide.
     */
    private static PPTXOrchestratorImpl deck() throws Exception {
        PPTXOrchestratorImpl o = new PPTXOrchestratorImpl();
        o.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        o.createSlide(1, "First", "slideLayout2");
        o.createSlide(2, "Second", "slideLayout2");
        var d = new com.excudo.core.llm.ToolDispatcher(o, new CommandFactory(o), new com.excudo.core.commands.CommandInvoker());
        com.google.gson.JsonObject in = new com.google.gson.JsonObject();
        in.addProperty("commands", "["
            + shape(1, 1, "Alpha") + "," + shape(1, 3.5, "Beta") + "," + shape(1, 6, "Gamma") + ","
            + shape(1, 8.5, "Delta") + ","
            + "{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"textBox\",\"x\":\"1in\",\"y\":\"5in\",\"width\":\"4in\","
            + "\"height\":\"0.5in\",\"text\":\"**Bold** and plain\"},"
            + "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":4,\"animationType\":\"fade\"},"
            + "{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"straight\",\"fromSpid\":4,\"toSpid\":5,"
            + "\"tailEnd\":\"triangle\"},"
            + shape(2, 1, "Other") + "]");
        String out = d.dispatch("execute_commands", in.toString());
        if (!out.startsWith("OK")) throw new IllegalStateException("couldn't build the sweep deck: " + out);
        return o;
    }

    private static String shape(int slide, double x, String text) {
        return "{\"type\":\"add-shape\",\"slideNumber\":" + slide + ",\"shapeType\":\"roundRect\",\"x\":\"" + x
            + "in\",\"y\":\"2in\",\"width\":\"2in\",\"height\":\"1in\",\"fillColor\":\"accent1\",\"text\":\"" + text + "\"}";
    }
}
