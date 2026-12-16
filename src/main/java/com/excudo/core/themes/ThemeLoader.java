package com.excudo.core.themes;

import com.excudo.core.themes.LayoutDefinition.LayoutType;
import com.excudo.core.utils.ComponentLogger;
import com.excudo.core.utils.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.stream.Stream;

/**
 * Loads theme definitions from JSON files on disk.
 *
 * Theme storage layout:
 *   themes/builtin/        -- built-in themes, tracked in git with the code
 *   ~/.excudo/themes/      -- the user's own library (save-theme), outside the
 *                             code; -Dexcudo.themes.dir or EXCUDO_THEMES_DIR
 *                             put it elsewhere
 *
 * JSON format maps directly to ThemeDefinition builder fields.
 * Themes are identified by filename (without .json extension).
 */
public final class ThemeLoader {

    private static final ComponentLogger logger = Logger.console();

    private static File projectRoot;

    /** Where the user's own themes live: never in the code's checkout. */
    public static File customDir() {
        String dir = System.getProperty("excudo.themes.dir");
        if (dir == null || dir.isBlank()) dir = System.getenv("EXCUDO_THEMES_DIR");
        if (dir == null || dir.isBlank()) dir = System.getProperty("user.home") + File.separator + ".excudo"
            + File.separator + "themes";
        return new File(dir);
    }
    private static final Map<String, ThemeDefinition> loadedThemes = new LinkedHashMap<>();
    private static boolean initialized = false;

    private ThemeLoader() {}

    /**
     * Initialize the loader by discovering the project root and loading all themes.
     * The project root is found by walking up from the current working directory
     * until we find a themes/ directory.
     */
    public static synchronized void initialize() {
        projectRoot = findProjectRoot();
        reload();
    }

    /**
     * Initialize with an explicit project root (for testing).
     */
    public static synchronized void initialize(File root) {
        projectRoot = root;
        reload();
    }

    /**
     * Reload all themes from disk.
     */
    public static synchronized void reload() {
        loadedThemes.clear();

        File builtinDir = projectRoot == null ? null : new File(projectRoot, "themes/builtin");
        File customDir = customDir();

        // Load builtin themes first (lower priority)
        if (builtinDir == null) {
            logger.warn("ThemeLoader: project root not set, using hardcoded fallback");
            loadedThemes.putAll(BundledThemes.getHardcodedThemes());
        } else if (builtinDir.isDirectory()) {
            loadThemesFromDirectory(builtinDir, true);
        } else {
            logger.warn("ThemeLoader: builtin themes directory not found at " + builtinDir.getAbsolutePath()
                    + " -- falling back to hardcoded themes");
            loadedThemes.putAll(BundledThemes.getHardcodedThemes());
        }

        // Load custom themes (higher priority, can override builtin)
        if (customDir.isDirectory()) {
            loadThemesFromDirectory(customDir, false);
        }

        initialized = true;
        logger.info("ThemeLoader: loaded " + loadedThemes.size() + " themes"
                + " (" + countBuiltin() + " builtin, " + (loadedThemes.size() - countBuiltin()) + " custom)");
    }

    public static ThemeDefinition get(String id) {
        ensureInitialized();
        ThemeDefinition theme = loadedThemes.get(id.toLowerCase());
        if (theme == null) {
            throw new IllegalArgumentException("Unknown theme: '" + id + "'. Available: " + getAvailableIds());
        }
        return theme;
    }

    public static List<ThemeDefinition> getAll() {
        ensureInitialized();
        return new ArrayList<>(loadedThemes.values());
    }

    public static List<String> getAvailableIds() {
        ensureInitialized();
        return new ArrayList<>(loadedThemes.keySet());
    }

    public static boolean exists(String id) {
        ensureInitialized();
        return loadedThemes.containsKey(id.toLowerCase());
    }

    /**
     * Save a theme definition to the custom themes directory.
     */
    public static void saveCustomTheme(ThemeDefinition theme) throws IOException {
        File customDir = customDir();
        if (!customDir.exists()) {
            customDir.mkdirs();
        }
        File themeFile = new File(customDir, theme.getId() + ".json");
        String json = ThemeJsonSerializer.serialize(theme);
        Files.writeString(themeFile.toPath(), json);
        loadedThemes.put(theme.getId(), theme);
        logger.info("Saved custom theme: " + theme.getId() + " -> " + themeFile.getAbsolutePath());
    }

    /**
     * Delete a custom theme. Refuses to delete builtin themes.
     */
    public static boolean deleteCustomTheme(String id) {
        File customFile = new File(customDir(), id.toLowerCase() + ".json");
        if (customFile.exists() && customFile.delete()) {
            // Only remove from cache if it was a custom theme (not shadowing builtin)
            File builtinFile = projectRoot == null ? null : new File(projectRoot, "themes/builtin/" + id.toLowerCase() + ".json");
            if (builtinFile != null && builtinFile.exists()) {
                // Reload to restore builtin version
                reload();
            } else {
                loadedThemes.remove(id.toLowerCase());
            }
            logger.info("Deleted custom theme: " + id);
            return true;
        }
        return false;
    }

    public static boolean isCustomTheme(String id) {
        return new File(customDir(), id.toLowerCase() + ".json").exists();
    }

    // ========== Private Helpers ==========

    private static void ensureInitialized() {
        if (!initialized) {
            initialize();
        }
    }

    private static void loadThemesFromDirectory(File dir, boolean builtin) {
        File[] jsonFiles = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (jsonFiles == null) return;

        Arrays.sort(jsonFiles, Comparator.comparing(File::getName));

        for (File jsonFile : jsonFiles) {
            try {
                String content = Files.readString(jsonFile.toPath());
                ThemeDefinition theme = ThemeJsonSerializer.deserialize(content);
                loadedThemes.put(theme.getId(), theme);
            } catch (Exception e) {
                logger.warn("ThemeLoader: failed to load " + jsonFile.getName() + ": " + e.getMessage());
            }
        }
    }

    private static long countBuiltin() {
        if (projectRoot == null) return loadedThemes.size();
        File builtinDir = new File(projectRoot, "themes/builtin");
        File[] files = builtinDir.listFiles((d, name) -> name.endsWith(".json"));
        return files != null ? files.length : 0;
    }

    private static File findProjectRoot() {
        // Try CWD first
        File cwd = new File(System.getProperty("user.dir"));
        if (new File(cwd, "themes").isDirectory()) return cwd;

        // Walk up from CWD
        File parent = cwd.getParentFile();
        while (parent != null) {
            if (new File(parent, "themes").isDirectory()) return parent;
            parent = parent.getParentFile();
        }

        // Fallback: try relative to this class's location via CLAUDE.md presence
        File classDir = cwd;
        if (new File(classDir, "CLAUDE.md").exists()) return classDir;

        return null;
    }
}
