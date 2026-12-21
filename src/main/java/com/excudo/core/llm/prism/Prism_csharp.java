package com.excudo.core.llm.prism;

import io.noties.prism4j.Prism4j;

import java.util.regex.Pattern;

import static io.noties.prism4j.Prism4j.grammar;
import static io.noties.prism4j.Prism4j.pattern;
import static io.noties.prism4j.Prism4j.token;

/**
 * C#. A type is told from a property or a constant by where it stands (after
 * new, before a name, with type arguments, in a base list), since both are
 * written alike; a bare Name.Member stays plain, as it could be either.
 *
 * <p>A pattern with lookbehind leaves its first group out of the token, for
 * the rules after it: so the base list is found by the whole declaration
 * before it, and that is then coloured on its own.
 */
public class Prism_csharp {

    private static final String BUILT_IN = "\\b(?:bool|byte|char|decimal|double|dynamic|float|int|long|nint|nuint|object|"
        + "sbyte|short|string|uint|ulong|ushort|void|class|struct|notnull|unmanaged|new|in|out)\\b";

    /** Type arguments, nested up to three deep. */
    private static final String ARGS = args(args(args("")));
    private static final String NAME = "[A-Z]\\w*(?:\\.[A-Z]\\w*)*";
    private static final String TYPE = NAME + "(?:" + ARGS + ")?";
    private static final String DECLARES = "\\b(?:class|struct|interface|enum|record(?:\\s+(?:struct|class))?)\\s+";
    /** Words that can follow a value, so what's before them isn't a type being given a name. */
    private static final String AFTER_VALUE = "(?:is|as|switch|and|or|when|with|in|on|equals|by|into|select|where|join|"
        + "orderby|ascending|descending|let|from|group)\\b";

    private static final String KEYWORDS = "abstract|add|alias|and|as|ascending|async|await|base|bool|break|byte|case|"
        + "catch|char|checked|class|const|continue|decimal|default|delegate|descending|do|double|dynamic|else|enum|event|"
        + "explicit|extern|finally|fixed|float|for|foreach|from|get|global|goto|group|if|implicit|in|int|interface|"
        + "internal|into|is|join|let|lock|long|nameof|namespace|new|nint|not|notnull|nuint|null|object|operator|or|"
        + "orderby|out|override|params|partial|private|protected|public|readonly|ref|remove|return|sbyte|sealed|select|"
        + "set|short|sizeof|stackalloc|static|string|struct|switch|this|throw|try|typeof|uint|ulong|unchecked|unmanaged|"
        + "unsafe|ushort|using|value|var|virtual|void|volatile|where|while|yield"
        // Ordinary names elsewhere, so only where they can't be one. (The end of the
        // text counts: the type after it is already a token of its own.)
        + "|record(?=\\s+(?:(?:struct|class)\\b|[A-Z]|\\z))|init(?=\\s*(?:[;{]|=>))|required(?=\\s+(?:[\\w<]|\\z))"
        + "|with(?=\\s*\\{)|when(?=\\s+[\\w(!])|file(?=\\s+(?:class|struct|interface|enum|record|sealed|static|abstract)\\b)";

    private static String args(String inner) {
        return "<(?:[\\w\\s,.?\\[\\]]" + (inner.isEmpty() ? "" : "|" + inner) + ")*>";
    }

    private static Pattern regex(String r) {
        return Pattern.compile(r, Pattern.MULTILINE);
    }

    public static Prism4j.Grammar create(Prism4j prism4j) {
        Prism4j.Grammar types = grammar("inside",
            token("keyword", pattern(regex(BUILT_IN))),
            token("class-name", pattern(regex("[A-Za-z_]\\w*"))),
            token("punctuation", pattern(regex("[<>\\[\\](),.?]"))));
        Prism4j.Grammar dots = grammar("inside", token("punctuation", pattern(regex("\\."))));

        return grammar("csharp",
            token("comment",
                pattern(regex("(^|[^\\\\])/\\*[\\s\\S]*?(?:\\*/|\\z)"), true, true),
                pattern(regex("(^|[^\\\\:])//.*"), true, true)),
            token("string",
                pattern(regex("\\$*\"{3,}[\\s\\S]*?\"{3,}"), false, true),
                pattern(regex("(?:@\\$?|\\$@)\"(?:\"\"|[^\"])*\""), false, true),
                pattern(regex("\\$?\"(?:\\\\.|[^\"\\\\\\r\\n])*\""), false, true),
                pattern(regex("'(?:\\\\.|[^'\\\\\\r\\n])+'"), false, true)),
            token("preprocessor", pattern(regex("^[ \\t]*#.*"), false, false, "property")),
            token("namespace", pattern(regex("(\\b(?:namespace|using(?:\\s+static)?)\\s+)" + NAME + "(?=\\s*[;{])"),
                true, false, null, dots)),
            token("types",
                // class Bill(int id) : Entity(id), IFoo<Bar>
                pattern(regex("(" + DECLARES + TYPE + "(?:\\s*\\((?:[^()]|\\([^()]*\\))*\\))?\\s*:\\s*)" + TYPE
                    + "(?:\\s*,\\s*" + TYPE + ")*"), true, false, null, types),
                // where T : class, IFoo<T>, new()
                pattern(regex("(\\bwhere\\s+\\w+\\s*:\\s*)[\\w.?]+(?:" + ARGS + ")?(?:\\s*,\\s*[\\w.?]+(?:" + ARGS + ")?)*"),
                    true, false, null, types),
                pattern(regex("(" + DECLARES + "|\\bnew\\s+|\\b(?:is|as)\\s+(?:not\\s+)?|\\b(?:typeof|default)\\s*\\(\\s*|"
                    + "\\bcatch\\s*\\(\\s*)" + TYPE), true, false, null, types),
                // A cast: (DateOnly?)due
                pattern(regex("(\\()" + TYPE + "(?:\\?|\\[\\])*(?=\\)[\\w(])"), true, false, null, types)),
            token("generic-method", pattern(regex("\\b\\w+" + ARGS + "\\s*(?=\\()"), false, false, null,
                grammar("inside",
                    token("function", pattern(regex("\\A\\w+"))),
                    token("keyword", pattern(regex(BUILT_IN))),
                    token("class-name", pattern(regex("[A-Za-z_]\\w*"))),
                    token("punctuation", pattern(regex("[<>\\[\\],.?]")))))),
            token("named-types",
                pattern(regex("(?<![\\w.])" + NAME + ARGS), false, false, null, types),
                // A type and the name it's given: BillType type, BillId? other, Bill[] all
                pattern(regex("(?<![\\w.])" + NAME + "(?=(?:\\?|\\[[,\\s]*\\])*[ \\t]+(?!" + AFTER_VALUE + ")[A-Za-z_@])"),
                    false, false, null, types),
                // [Fact], [Domain, Contracts]
                pattern(regex("(\\[\\s*)" + NAME + "(?:\\s*,\\s*" + NAME + ")*(?=\\s*(?:,\\s*)?[\\](])"), true, false, null, types),
                // What a member is asked of, when it starts with a capital: Math.Max, BillType.Recurring.
                // Only the first name: in DateTime.Now.AddDays, Now is a member. (A property that starts
                // a chain, Items.Count, is coloured as a type too: the text alone can't tell them apart.)
                pattern(regex("(?<![\\w.])[A-Z]\\w*(?=\\.[A-Za-z_])"), false, false, null, types)),
            token("boolean", pattern(regex("(?<![.\\w])(?:true|false)\\b"))),
            token("keyword", pattern(regex("(?<![.\\w@])(?:" + KEYWORDS + ")\\b"))),
            token("function", pattern(regex("\\b\\w+(?=\\()"))),
            token("number", pattern(Pattern.compile("\\b0x[\\da-f_]+[ul]*|\\b0b[01_]+[ul]*|\\b\\d[\\d_]*(?:\\.\\d+)?(?:e[-+]?\\d+)?[fdmul]*\\b",
                Pattern.CASE_INSENSITIVE))),
            token("operator", pattern(regex("--?|\\+\\+?|!=?|=>|<=?|>=?|==?|&&?|\\|\\|?|\\?\\??|\\*|/|~|\\^|%"))),
            token("punctuation", pattern(regex("[{}\\[\\];(),.:]")))
        );
    }
}
