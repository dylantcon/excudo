package com.excudo.core.llm;

import com.excudo.core.model.units.FontSize;
import com.excudo.core.llm.prism.ExcudoGrammarLocator;
import com.excudo.core.model.*;
import io.noties.prism4j.Prism4j;

import java.util.*;

/**
 * Static helpers for the code-box compound primitive: token color
 * palette, syntax tokenizer, and the two text-body builders the
 * {@link com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand}
 * consumes during {@code execute()}.
 *
 * <p>Pre-2026-04-24 this was an instance class with a JSON-input
 * {@code createCodeBox(String)} method that did its own orchestration
 * + hand-rolled rollback. The orchestration moved into
 * {@link com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand}
 * (Command-pattern citizen, free undo via CommandInvoker). What's left
 * here is what was always genuinely shared: pure rendering helpers.
 */
public final class CompoundShapeTools {

    // Syntax coloring palette (Zenburn-inspired dark theme)
    private static final String COLOR_KEYWORD    = "DFC47D"; // yellow
    private static final String COLOR_STRING     = "DCA3A3"; // salmon
    private static final String COLOR_COMMENT    = "7F9F7F"; // green-gray
    private static final String COLOR_DEFAULT    = "DCDCCC"; // warm white
    private static final String COLOR_LINE_NUM   = "858585"; // dim gray
    private static final String COLOR_NUMBER     = "8CD0D3"; // cyan
    private static final String COLOR_FUNCTION   = "93E0E3"; // bright cyan
    private static final String COLOR_OPERATOR   = "F0DFAF"; // gold
    private static final String COLOR_BOOLEAN    = "DFC47D"; // yellow (same as keyword)
    private static final String COLOR_BUILTIN    = "EFEF8F"; // bright yellow
    private static final String COLOR_ANNOTATION = "DFAF8F"; // orange
    private static final String COLOR_CLASSNAME  = "7CB8BB"; // teal
    private static final String COLOR_PUNCTUATION = "9F9F9F"; // gray
    private static final String COLOR_TAG        = "93E0E3"; // bright cyan (markup tags)
    private static final String COLOR_ATTR_NAME  = "DFAF8F"; // orange (same as annotation)
    private static final String COLOR_ATTR_VALUE = "DCA3A3"; // salmon (same as string)
    private static final String COLOR_NAMESPACE  = "7CB8BB"; // teal (same as class-name)

    private static final String FONT_MONO = "Consolas";
    private static final FontSize FONT_SIZE_CODE = FontSize.points(12);

    private CompoundShapeTools() {}

    /**
     * A code box's colours: its background, border (null for none), the
     * gutter and title text, and one colour per token type.
     */
    public record Palette(String name, String background, String border, String muted,
                          java.util.function.Function<String, String> tokens) {

        /** The original look: Zenburn on a grey panel. */
        public static final Palette ZENBURN = new Palette("zenburn", "3F3F3F", null, COLOR_LINE_NUM,
            CompoundShapeTools::tokenColor);

        /** GitHub's dark theme (Primer), on its raised surface. */
        public static final Palette GITHUB_DARK = new Palette("github-dark", "161B22", "30363D", "8B949E",
            type -> type == null ? "E6EDF3" : switch (type) {
                case "keyword", "boolean", "operator" -> "FF7B72";
                case "string", "triple-quoted-string", "char", "attr-value", "regex" -> "A5D6FF";
                case "comment", "prolog", "doctype" -> "8B949E";
                case "number", "constant", "attr-name", "property" -> "79C0FF";
                case "function", "method" -> "D2A8FF";
                case "class-name", "generics", "namespace", "builtin", "annotation", "type" -> "FFA657";
                case "tag", "selector" -> "7EE787";
                default -> "E6EDF3";
            });

        public static Palette named(String name) {
            if (name == null || name.isBlank() || name.equalsIgnoreCase("zenburn")) return ZENBURN;
            if (name.equalsIgnoreCase("github-dark")) return GITHUB_DARK;
            throw new IllegalArgumentException("Unknown code style '" + name + "'. Use zenburn or github-dark");
        }

        public String token(String type) {
            return tokens.apply(type);
        }
    }

    // ------------------------------------------------------------------
    // Code body builders
    // ------------------------------------------------------------------

    public static TextBody buildLineNumberBody(int lineCount, BodyProperties bodyProps) {
        return buildLineNumberBody(lineCount, bodyProps, null);
    }

    /**
     * Build the line-number gutter text body, optionally with a caller-
     * supplied color (hex without leading #). When {@code overrideColor}
     * is null, falls back to the default {@link #COLOR_LINE_NUM} (dim gray).
     */
    public static TextBody buildLineNumberBody(int lineCount, BodyProperties bodyProps,
                                               String overrideColor) {
        return buildLineNumberBody(lineCount, bodyProps, overrideColor, Palette.ZENBURN, FONT_SIZE_CODE);
    }

    /** The gutter in a palette and size (hundredths of a point). */
    public static TextBody buildLineNumberBody(int lineCount, BodyProperties bodyProps,
                                               String overrideColor, Palette palette, FontSize fontSize) {
        String color = overrideColor != null && !overrideColor.isBlank()
            ? overrideColor : palette.muted();
        TextBody.Builder builder = TextBody.builder().bodyProperties(bodyProps);
        for (int i = 1; i <= lineCount; i++) {
            builder.addParagraph(fixedPitch(TextParagraph.builder())
                .alignment("r")
                .addRun(TextRun.builder(String.valueOf(i))
                    .fontSize(fontSize)
                    .fontFamily(FONT_MONO)
                    .hexColor(color)
                    .build())
                .build());
        }
        return builder.build();
    }

    public static TextBody buildCodeBody(String[] lines, String language, BodyProperties bodyProps) {
        return buildCodeBody(lines, language, bodyProps, Palette.ZENBURN, FONT_SIZE_CODE);
    }

    /** The code, syntax-coloured in a palette, at a size (hundredths of a point). */
    public static TextBody buildCodeBody(String[] lines, String language, BodyProperties bodyProps,
                                         Palette palette, FontSize fontSize) {
        TextBody.Builder builder = TextBody.builder().bodyProperties(bodyProps);
        List<List<Token>> tokenizedLines = CodeTokenizer.tokenize(
            String.join("\n", lines), language);
        for (List<Token> lineTokens : tokenizedLines) {
            TextParagraph.Builder paraBuilder = fixedPitch(TextParagraph.builder()).alignment("l");
            if (lineTokens.isEmpty()) {
                paraBuilder.addRun(TextRun.builder(" ")
                    .fontSize(fontSize)
                    .fontFamily(FONT_MONO)
                    .hexColor(palette.token(null))
                    .build());
            } else {
                for (Token token : lineTokens) {
                    paraBuilder.addRun(TextRun.builder(token.text())
                        .fontSize(fontSize)
                        .fontFamily(FONT_MONO)
                        .hexColor(palette.token(token.type()))
                        .build());
                }
            }
            builder.addParagraph(paraBuilder.build());
        }
        return builder.build();
    }

    /**
     * Single spacing and no space between paragraphs, whatever the theme says,
     * so line n sits at a known height: PowerPoint pitches single-spaced lines
     * at 1.2 times the font size (see TextMeasurer.SINGLE_LINE_PITCH).
     */
    private static TextParagraph.Builder fixedPitch(TextParagraph.Builder paragraph) {
        return paragraph.lineSpacing(100000).spaceBefore(0).spaceAfter(0);
    }

    static String tokenColor(String type) {
        if (type == null) return COLOR_DEFAULT;
        return switch (type) {
            case "keyword"            -> COLOR_KEYWORD;
            case "string",
                 "triple-quoted-string" -> COLOR_STRING;
            case "comment"            -> COLOR_COMMENT;
            case "number"             -> COLOR_NUMBER;
            case "function"           -> COLOR_FUNCTION;
            case "operator"           -> COLOR_OPERATOR;
            case "boolean"            -> COLOR_BOOLEAN;
            case "builtin"            -> COLOR_BUILTIN;
            case "annotation"         -> COLOR_ANNOTATION;
            case "class-name",
                 "generics"           -> COLOR_CLASSNAME;
            case "punctuation"        -> COLOR_PUNCTUATION;
            case "tag"                -> COLOR_TAG;
            case "attr-name"          -> COLOR_ATTR_NAME;
            case "attr-value"         -> COLOR_ATTR_VALUE;
            case "namespace"          -> COLOR_NAMESPACE;
            default                   -> COLOR_DEFAULT;
        };
    }

    // ------------------------------------------------------------------
    // Syntax tokenizer (Prism4j-backed)
    // ------------------------------------------------------------------

    public record Token(String text, String type) {}

    public static final class CodeTokenizer {

        private static final Prism4j PRISM = new Prism4j(new ExcudoGrammarLocator());

        /**
         * Tokenize source code and return per-line token lists.
         * Falls back to plain DEFAULT tokens if the language has no grammar.
         */
        public static List<List<Token>> tokenize(String code, String language) {
            String lang = language != null ? language.toLowerCase() : "text";
            Prism4j.Grammar grammar = PRISM.grammar(lang);

            if (grammar == null) {
                // Unknown language -- split into lines, each as a single DEFAULT token
                return plainTokenize(code);
            }

            List<Prism4j.Node> nodes = PRISM.tokenize(code, grammar);
            List<List<Token>> lines = new ArrayList<>();
            lines.add(new ArrayList<>());
            flattenNodes(nodes, null, lines);
            return lines;
        }

        /**
         * Tokenize a single line (convenience for tests).
         */
        public static List<Token> tokenizeLine(String line, String language) {
            List<List<Token>> result = tokenize(line, language);
            return result.isEmpty() ? List.of() : result.get(0);
        }

        private static void flattenNodes(List<? extends Prism4j.Node> nodes,
                                          String parentType,
                                          List<List<Token>> lines) {
            for (Prism4j.Node node : nodes) {
                if (node instanceof Prism4j.Text text) {
                    appendText(text.literal(), parentType, lines);
                } else if (node instanceof Prism4j.Syntax syntax) {
                    // Use the syntax's own type, or alias if present
                    String type = syntax.alias() != null ? syntax.alias() : syntax.type();
                    flattenNodes(syntax.children(), type, lines);
                }
            }
        }

        private static void appendText(String text, String type, List<List<Token>> lines) {
            // Split on newlines to maintain per-line structure
            String[] parts = text.split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    lines.add(new ArrayList<>()); // new line
                }
                String part = parts[i];
                if (!part.isEmpty()) {
                    lines.get(lines.size() - 1).add(new Token(part, type));
                }
            }
        }

        private static List<List<Token>> plainTokenize(String code) {
            List<List<Token>> lines = new ArrayList<>();
            for (String line : code.split("\n", -1)) {
                List<Token> tokens = new ArrayList<>();
                if (!line.isEmpty()) {
                    tokens.add(new Token(line, null));
                }
                lines.add(tokens);
            }
            return lines;
        }
    }

}
