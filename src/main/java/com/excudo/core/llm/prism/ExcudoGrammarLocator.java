package com.excudo.core.llm.prism;

import io.noties.prism4j.GrammarLocator;
import io.noties.prism4j.Prism4j;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Manual GrammarLocator for Prism4j. Maps language names and aliases
 * to their grammar factories. No annotation processing needed.
 */
public class ExcudoGrammarLocator implements GrammarLocator {

    /** Every language there's a grammar for; the only list. */
    private static final Map<String, Function<Prism4j, Prism4j.Grammar>> GRAMMARS = new TreeMap<>();
    private static final Map<String, String> ALIASES = new HashMap<>();

    static {
        GRAMMARS.put("clike", Prism_clike::create);
        GRAMMARS.put("c", Prism_c::create);
        GRAMMARS.put("cpp", Prism_cpp::create);
        GRAMMARS.put("csharp", Prism_csharp::create);
        GRAMMARS.put("java", Prism_java::create);
        GRAMMARS.put("javascript", Prism_javascript::create);
        GRAMMARS.put("python", Prism_python::create);
        GRAMMARS.put("go", Prism_go::create);
        GRAMMARS.put("kotlin", Prism_kotlin::create);
        GRAMMARS.put("swift", Prism_swift::create);
        GRAMMARS.put("scala", Prism_scala::create);
        GRAMMARS.put("dart", Prism_dart::create);
        GRAMMARS.put("json", Prism_json::create);
        GRAMMARS.put("yaml", Prism_yaml::create);
        GRAMMARS.put("sql", Prism_sql::create);
        GRAMMARS.put("css", Prism_css::create);
        GRAMMARS.put("markup", Prism_markup::create);
        GRAMMARS.put("markdown", Prism_markdown::create);
        GRAMMARS.put("latex", Prism_latex::create);
        GRAMMARS.put("groovy", Prism_groovy::create);
        GRAMMARS.put("makefile", Prism_makefile::create);
        GRAMMARS.put("clojure", Prism_clojure::create);
        GRAMMARS.put("brainfuck", Prism_brainfuck::create);
        GRAMMARS.put("git", Prism_git::create);
        GRAMMARS.put("vbnet", Prism_vbnet::create);

        ALIASES.put("py", "python");
        ALIASES.put("js", "javascript");
        ALIASES.put("ts", "javascript");
        ALIASES.put("typescript", "javascript");
        ALIASES.put("c++", "cpp");
        ALIASES.put("cs", "csharp");
        ALIASES.put("xml", "markup");
        ALIASES.put("html", "markup");
        ALIASES.put("svg", "markup");
        ALIASES.put("kt", "kotlin");
        ALIASES.put("yml", "yaml");
        ALIASES.put("tex", "latex");
        ALIASES.put("md", "markdown");
        ALIASES.put("vb", "vbnet");
        ALIASES.put("vb.net", "vbnet");
        ALIASES.put("visualbasic", "vbnet");
        ALIASES.put("c#", "csharp");
    }

    /** Whether code in this language gets coloured, by its name or an alias. */
    public static boolean knows(String language) {
        return language != null && GRAMMARS.containsKey(resolve(language));
    }

    private static String resolve(String language) {
        String l = language.trim().toLowerCase(java.util.Locale.ROOT);
        return ALIASES.getOrDefault(l, l);
    }

    @Override
    public Prism4j.Grammar grammar(Prism4j prism4j, String language) {
        Function<Prism4j, Prism4j.Grammar> create = GRAMMARS.get(resolve(language));
        return create == null ? null : create.apply(prism4j);
    }

    @Override
    public Set<String> languages() {
        return names();
    }

    /** The languages' names, in alphabetical order. */
    public static Set<String> names() {
        return java.util.Collections.unmodifiableSet(GRAMMARS.keySet());
    }
}
