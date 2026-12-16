package com.excudo.core.commands;

import com.excudo.core.commands.readonly.ShowThemeCommand;

import com.excudo.core.themes.BundledThemes;
import com.excudo.core.themes.ThemeDefinition;
import com.excudo.core.themes.ThemeJsonSerializer;
import com.excudo.core.themes.ThemeLoader;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import static org.junit.Assert.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Tests for theme CRUD commands: show-theme, create-theme, edit-theme, delete-theme.
 */
public class ThemeCRUDCommandsTest {

    private File tempDir;
    private File themesDir;
    private TestDisplay display;

    @Before
    public void setUp() throws IOException {
        tempDir = Files.createTempDirectory("theme-crud-test").toFile();
        new File(tempDir, "themes/builtin").mkdirs();
        // Write minimal theme JSON for testing
        String minimalJson = ThemeJsonSerializer.serialize(BundledThemes.get("minimal"));
        Files.writeString(new File(tempDir, "themes/builtin/minimal.json").toPath(), minimalJson);
        String corpJson = ThemeJsonSerializer.serialize(BundledThemes.get("corporate"));
        Files.writeString(new File(tempDir, "themes/builtin/corporate.json").toPath(), corpJson);
        themesDir = new File(tempDir, "library");
        System.setProperty("excudo.themes.dir", themesDir.getPath());
        ThemeLoader.initialize(tempDir);
        display = new TestDisplay();
    }

    @After
    public void tearDown() {
        System.clearProperty("excudo.themes.dir");
        ThemeLoader.initialize(); // Restore real project root
        deleteRecursive(tempDir);
    }

    @Test
    public void showTheme_displaysAllFields() {
        ShowThemeCommand cmd = new ShowThemeCommand("minimal", display);
        cmd.execute();
        assertTrue(cmd.isExecuted());
        String output = display.getAllMessages();
        assertTrue(output.contains("Minimal"));
        assertTrue(output.contains("Inter"));
        assertTrue(output.contains("dk1"));
        assertTrue(output.contains("slideLayout1"));
    }

    @Test
    public void showTheme_unknownTheme_showsError() {
        ShowThemeCommand cmd = new ShowThemeCommand("nonexistent", display);
        cmd.execute();
        assertTrue(display.hasError());
    }

    // ========== The deck's theme (create-theme, edit-theme): in memory, undoable ==========

    @Test
    public void createTheme_fromScratchIsPowerPointsBlankTheme() {
        String out = run("{\"type\":\"create-theme\",\"id\":\"my-theme\"}");
        assertTrue(out, out.contains("the deck now has theme my-theme (from scratch"));
        String theme = deckTheme();
        assertTrue(theme, theme.contains("156082") && theme.contains("Aptos"));
        assertFalse("nothing written to the library", ThemeLoader.exists("my-theme"));
    }

    @Test
    public void createTheme_copiesALibraryThemeWithChanges() {
        String out = run("{\"type\":\"create-theme\",\"id\":\"mine\",\"baseTheme\":\"corporate\","
            + "\"colors\":\"{\\\"accent1\\\":\\\"FF5733\\\"}\",\"majorFont\":\"Georgia\"}");
        assertTrue(out, out.contains("copied from corporate"));
        String theme = deckTheme();
        assertTrue(theme, theme.contains("FF5733") && theme.contains("Georgia"));
        assertFalse(ThemeLoader.exists("mine"));
        assertTrue(run("{\"type\":\"create-theme\",\"id\":\"x\",\"baseTheme\":\"nope\"}")
            .contains("No theme 'nope' in the library"));
        assertTrue(run("{\"type\":\"create-theme\",\"id\":\"x\",\"colors\":\"{\\\"accent9\\\":\\\"FF5733\\\"}\"}")
            .contains("'accent9' isn't a theme colour slot"));
    }

    @Test
    public void editTheme_changesTheDecksThemeInMemory() {
        String out = run("{\"type\":\"edit-theme\",\"property\":\"color.accent1\",\"value\":\"#ff5733\"}");
        assertTrue(out, out.startsWith("OK"));
        assertTrue(deckTheme().contains("FF5733"));
        run("{\"type\":\"edit-theme\",\"property\":\"majorFont\",\"value\":\"Georgia\"}");
        assertTrue(deckTheme().contains("Georgia"));
        assertTrue(new File(themesDir, "excudo.json").exists() == false);
        String old = run("{\"type\":\"edit-theme\",\"themeId\":\"excudo\",\"property\":\"color.accent1\",\"value\":\"58A6FF\"}");
        assertTrue("the old form explains the new one: " + old, old.contains("edit-theme now edits the open deck's theme"));
        assertTrue(run("{\"type\":\"edit-theme\",\"property\":\"color.accent1\",\"value\":\"red\"}")
            .contains("needs six hex digits"));
    }

    // ========== The library (save-theme, delete-theme): files, not undone ==========

    @Test
    public void saveTheme_putsTheDecksThemeInTheLibrary() {
        run("{\"type\":\"create-theme\",\"id\":\"abar\",\"colors\":\"{\\\"accent1\\\":\\\"58A6FF\\\"}\"}");
        String out = run("{\"type\":\"save-theme\",\"themeId\":\"abar\"}");
        assertTrue(out, out.contains("save-theme: saved the deck's theme as abar"));
        assertTrue(new File(themesDir, "abar.json").exists());
        ThemeDefinition saved = ThemeLoader.get("abar");
        assertEquals("58A6FF", saved.getColorScheme().get("accent1"));
        assertEquals("Aptos Display", saved.getMajorFont());
        assertEquals(BundledThemes.createDefaultLayouts().size(), saved.getLayouts().size());

        assertTrue(run("{\"type\":\"save-theme\",\"themeId\":\"abar\"}").contains("already has 'abar'; pass overwrite true"));
        assertTrue(run("{\"type\":\"save-theme\",\"themeId\":\"abar\",\"overwrite\":true}").startsWith("OK"));
        assertTrue(run("{\"type\":\"save-theme\",\"themeId\":\"minimal\"}").contains("'minimal' is a built-in theme"));

        // Another deck takes it on
        newDeck();
        assertTrue(run("{\"type\":\"apply-theme\",\"themeId\":\"abar\"}").startsWith("OK"));
        assertTrue(deckTheme().contains("58A6FF"));
    }

    @Test
    public void deleteTheme_removesALibraryThemeOnly() {
        run("{\"type\":\"save-theme\",\"themeId\":\"gone\"}");
        assertTrue(ThemeLoader.exists("gone"));
        assertTrue(run("{\"type\":\"delete-theme\",\"themeId\":\"gone\"}").contains("removed gone from the library"));
        assertFalse(ThemeLoader.exists("gone"));
        assertTrue(run("{\"type\":\"delete-theme\",\"themeId\":\"minimal\"}").contains("is built in"));
        assertTrue(run("{\"type\":\"delete-theme\",\"themeId\":\"never\"}").contains("No theme 'never'"));
    }

    // ========== Helpers ==========

    private com.excudo.core.orchestration.PPTXOrchestratorImpl orchestrator;
    private com.excudo.core.llm.ToolDispatcher dispatcher;

    private void newDeck() {
        try {
            orchestrator = new com.excudo.core.orchestration.PPTXOrchestratorImpl();
            orchestrator.initialize(com.excudo.core.orchestration.PresentationScaffolder.scaffoldDocument("minimal"));
            orchestrator.createSlide(1, "Theme", "slideLayout1");
            dispatcher = new com.excudo.core.llm.ToolDispatcher(orchestrator, new CommandFactory(orchestrator),
                new com.excudo.test.utils.CheckingInvoker(orchestrator));
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private String run(String command) {
        if (dispatcher == null) newDeck();
        com.google.gson.JsonObject input = new com.google.gson.JsonObject();
        input.addProperty("commands", "[" + command + "]");
        return dispatcher.dispatch("execute_commands", input.toString());
    }

    private String deckTheme() {
        try {
            var t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            java.io.StringWriter w = new java.io.StringWriter();
            t.transform(new javax.xml.transform.dom.DOMSource(orchestrator.getContext().get().getDocument()
                .getXmlPart("ppt/theme/theme1.xml")), new javax.xml.transform.stream.StreamResult(w));
            return w.toString();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    // Test display helper
    private static class TestDisplay implements CommandDisplay {
        private final List<String> messages = new ArrayList<>();
        private final List<String> errors = new ArrayList<>();
        private final List<String> successes = new ArrayList<>();

        @Override public void displayMessage(String message) { messages.add(message); }
        @Override public void displayError(String message) { errors.add(message); }
        @Override public void displaySuccess(String message) { successes.add(message); }

        boolean hasError() { return !errors.isEmpty(); }
        String getLastError() { return errors.isEmpty() ? "" : errors.get(errors.size() - 1); }
        String getAllMessages() {
            StringBuilder sb = new StringBuilder();
            messages.forEach(m -> sb.append(m).append("\n"));
            successes.forEach(m -> sb.append(m).append("\n"));
            return sb.toString();
        }
        void clear() { messages.clear(); errors.clear(); successes.clear(); }
    }

    private static void deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        file.delete();
    }
}
