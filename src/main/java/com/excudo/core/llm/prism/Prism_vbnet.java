package com.excudo.core.llm.prism;

import io.noties.prism4j.Prism4j;

import java.util.regex.Pattern;

import static io.noties.prism4j.Prism4j.grammar;
import static io.noties.prism4j.Prism4j.pattern;
import static io.noties.prism4j.Prism4j.token;

/** Visual Basic .NET. Its keywords are in any case, and a name after a dot never is one (x.Select). */
public class Prism_vbnet {

    private static final String NAME = "[A-Za-z_]\\w*(?:\\.[A-Za-z_]\\w*)*";

    /** Types that are keywords: coloured as such wherever they stand. */
    private static final String BUILT_IN = "(?:Boolean|Byte|Char|Date|Decimal|Double|Integer|Long|Object|SByte|Short|"
        + "Single|String|UInteger|ULong|UShort)\\b";

    private static final String KEYWORDS = "AddHandler|AddressOf|Aggregate|Alias|And|AndAlso|Ansi|As|Ascending|Async|"
        + "Await|By|ByRef|ByVal|Call|Case|Catch|CBool|CByte|CChar|CDate|CDbl|CDec|CInt|Class|CLng|CObj|Const|Continue|"
        + "CSByte|CShort|CSng|CStr|CType|CUInt|CULng|CUShort|Custom|Declare|Default|Delegate|Descending|Dim|DirectCast|"
        + "Distinct|Do|Each|Else|ElseIf|End|EndIf|Enum|Equals|Erase|Error|Event|Exit|Finally|For|Friend|From|Function|"
        + "Get|GetType|GetXMLNamespace|Global|GoTo|Group|Handles|If|Implements|Imports|In|Inherits|Interface|Into|Is|"
        + "IsNot|Iterator|Join|Let|Lib|Like|Loop|Me|Mod|Module|MustInherit|MustOverride|MyBase|MyClass|NameOf|Namespace|"
        + "Narrowing|New|Next|Not|Nothing|NotInheritable|NotOverridable|Of|On|Operator|Option|Optional|Or|Order|OrElse|"
        + "Overloads|Overridable|Overrides|ParamArray|Partial|Preserve|Private|Property|Protected|Public|RaiseEvent|"
        + "ReadOnly|ReDim|RemoveHandler|Resume|Return|Select|Set|Shadows|Shared|Skip|Static|Step|Stop|Structure|Sub|"
        + "SyncLock|Take|Then|Throw|To|Try|TryCast|TypeOf|Until|Using|When|Where|While|Widening|With|WithEvents|"
        + "WriteOnly|Xor|Yield|Boolean|Byte|Char|Date|Decimal|Double|Integer|Long|Object|SByte|Short|Single|String|"
        + "UInteger|ULong|UShort";

    private static Pattern regex(String r) {
        return Pattern.compile(r, Pattern.CASE_INSENSITIVE | Pattern.MULTILINE);
    }

    public static Prism4j.Grammar create(Prism4j prism4j) {
        Prism4j.Grammar dots = grammar("inside", token("punctuation", pattern(regex("\\."))));
        Prism4j.Grammar types = grammar("inside",
            token("keyword", pattern(regex("\\b" + BUILT_IN))),
            token("class-name", pattern(regex(NAME), false, false, null, dots)),
            token("punctuation", pattern(regex(","))));

        return grammar("vbnet",
            // Strings first, so an apostrophe in one doesn't start a comment; a
            // comment's own quotes are safe because both match greedily in order
            token("comment", pattern(regex("(^(?:[^\"'\\r\\n]|\"(?:\"\"|[^\"\\r\\n])*\")*)(?:'|(?<![.\\w])REM\\b).*"), true)),
            token("string", pattern(regex("\\$?\"(?:\"\"|[^\"\\r\\n])*\"c?"))),
            token("preprocessor", pattern(regex("^[ \\t]*#(?:Const|If|ElseIf|Else|End|Region|Disable|Enable|ExternalSource).*"),
                false, false, "property")),
            token("date", pattern(regex("#[ \\t]*\\d[^#\\r\\n]*#"), false, false, "number")),
            token("namespace", pattern(regex("(\\b(?:Imports|Namespace)\\s+)" + NAME), true, false, null, dots)),
            // <TestMethod>, <DataRow(1)>: an attribute opens a line or follows another
            token("annotation", pattern(regex("(^[ \\t]*<)" + NAME), true)),
            // Only these two take a list: in "x As String, ByVal y" a comma ends the type
            token("types",
                pattern(regex("((?<![.\\w])(?:Of|Implements)\\s+)" + NAME + "(?:\\s*,\\s*" + NAME + ")*"), true, false, null, types),
                pattern(regex("((?<![.\\w])(?:As\\s+New|As|New|Inherits|Class|Module|Structure|Interface|Enum)\\s+)" + NAME),
                    true, false, null, types)),
            token("boolean", pattern(regex("(?<![.\\w])(?:True|False)\\b"))),
            token("keyword", pattern(regex("(?<![.\\w])(?:" + KEYWORDS + ")\\b"))),
            token("function", pattern(regex("\\b[A-Za-z_]\\w*(?=\\s*\\()"))),
            token("number", pattern(regex("&H[\\da-f_]+|&[OB][0-7_]+|\\b\\d[\\d_]*(?:\\.\\d+)?(?:e[+-]?\\d+)?(?:US|UI|UL|[SILDFR%@!])?\\b"))),
            token("operator", pattern(regex("<>|<=|>=|:=|<<|>>|[-+*/\\\\^&=<>]=?"))),
            token("punctuation", pattern(regex("[{}()\\[\\].,:?]")))
        );
    }
}
