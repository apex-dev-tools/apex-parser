/*
 Copyright (c) 2021 Kevin Jones, All rights reserved.
 Redistribution and use in source and binary forms, with or without
 modification, are permitted provided that the following conditions
 are met:
 1. Redistributions of source code must retain the above copyright
    notice, this list of conditions and the following disclaimer.
 2. Redistributions in binary form must reproduce the above copyright
    notice, this list of conditions and the following disclaimer in the
    documentation and/or other materials provided with the distribution.
 3. The name of the author may not be used to endorse or promote products
    derived from this software without specific prior written permission.
 */
package io.github.apexdevtools.apexparser;

import static io.github.apexdevtools.apexparser.SyntaxErrorCounter.createLexer;
import static io.github.apexdevtools.apexparser.SyntaxErrorCounter.createLexerAndParser;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.apexdevtools.apexparser.ApexParserFactory.LexerAndParser;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// The search string of an inline [FIND '...'] is one of the single-quoted
// string tokens, after LBRACK and FIND. The platform reads it as a query string
// value. It accepts the Apex escapes, without the space escape, and rejects a
// backslash before a SOSL reserved character (#201). It rejects a raw line
// break too. White space and comments can sit before the string (#212). The
// platform results behind each case are recorded in those issues and in the
// pull requests that closed them.
public class FindStringEscapeTest {

  private static final String BS = "\\";
  private static final List<String> RESERVED = Arrays.asList(
    "?",
    "-",
    "+",
    "&",
    "|",
    "!",
    "(",
    ")",
    "{",
    "}",
    "^",
    "~",
    "*",
    ":"
  );
  private static final String TAIL =
    " IN ALL FIELDS RETURNING Account LIMIT 1]";
  private static final String FIND = "[FIND ";
  private static final String LINE_BREAK_MESSAGE =
    "line breaks are not allowed in string literals";
  private static final List<Integer> STRING_TOKENS = Arrays.asList(
    ApexLexer.StringLiteral,
    ApexLexer.LineBreakStringLiteral,
    ApexLexer.InvalidStringLiteral,
    ApexLexer.LikeEscapeStringLiteral,
    ApexLexer.MultilineStringLiteral
  );

  private static String inClass(String query) {
    return (
      "public class T {\n  void m() { List<List<SObject>> r = " +
      query +
      "; }\n  Integer after = 1;\n}"
    );
  }

  private static String quoted(String text) {
    return "'" + text + "'";
  }

  static class Collector extends ApexParserBaseListener {

    final List<ApexParser.SoslLiteralContext> sosl = new ArrayList<>();
    int fields = 0;

    @Override
    public void enterSoslLiteral(ApexParser.SoslLiteralContext ctx) {
      sosl.add(ctx);
    }

    @Override
    public void enterFieldDeclaration(ApexParser.FieldDeclarationContext ctx) {
      fields++;
    }
  }

  // Parses a query that opens with the prefix and then the search string, and
  // gives the position of the string, which is where an error is reported.
  static class Parsed {

    final List<String> errors;
    final Collector collector = new Collector();
    final int line;
    final int column;

    Parsed(String prefix, String literal) {
      this(prefix, literal, TAIL);
    }

    Parsed(String prefix, String literal, String tail) {
      String source = inClass(prefix + literal + tail);
      Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
        source
      );
      ApexParser.CompilationUnitContext context = pair
        .getKey()
        .getParser()
        .compilationUnit();
      ParseTreeWalker.DEFAULT.walk(collector, context);
      errors = pair
        .getValue()
        .getErrors()
        .stream()
        .map(e -> e.line + ":" + e.column + " " + e.msg)
        .collect(Collectors.toList());
      int index = source.indexOf(prefix + literal) + prefix.length();
      String before = source.substring(0, index);
      line = before.split("\n", -1).length;
      column = index - (before.lastIndexOf('\n') + 1);
    }

    String at(String msg) {
      return line + ":" + column + " " + msg;
    }
  }

  // The search string is kept as the one token named, the clauses after it are
  // parsed and so is the member after the query.
  private static void assertFindString(
    Collector collector,
    String literal,
    int type
  ) {
    assertEquals(1, collector.sosl.size());
    ApexParser.SoslLiteralContext sosl = collector.sosl.get(0);
    assertEquals("[", sosl.LBRACK().getText());
    assertEquals("find", sosl.FIND().getText().toLowerCase());
    for (int candidate : STRING_TOKENS) {
      TerminalNode node = sosl.getToken(candidate, 0);
      if (candidate == type) {
        assertNotNull(node);
        assertEquals(literal, node.getText());
      } else {
        assertNull(node);
      }
    }
    assertNull(sosl.boundExpression());
    assertEquals(
      "INALLFIELDSRETURNINGAccountLIMIT1",
      sosl.soslClauses().getText()
    );
    assertEquals(1, collector.fields);
  }

  static Stream<Arguments> accepted() {
    return Stream.of(
      Arguments.of("no escape", "acme"),
      Arguments.of("empty string", ""),
      Arguments.of("newline escape", "ac" + BS + "nme"),
      Arguments.of("tab escape", "ac" + BS + "tme"),
      Arguments.of("carriage return escape", "ac" + BS + "rme"),
      Arguments.of("backspace escape", "ac" + BS + "bme"),
      Arguments.of("form feed escape", "ac" + BS + "fme"),
      Arguments.of("upper case escape", "ac" + BS + "Nme"),
      Arguments.of("unicode escape", "ac" + BS + "u0041me"),
      Arguments.of("upper case unicode escape", "ac" + BS + "U0041me"),
      Arguments.of(
        "unicode escape with upper case digits",
        "ac" + BS + "u00E9me"
      ),
      Arguments.of("escaped double quote", "ac" + BS + "\"me"),
      Arguments.of("escaped quote", "ac" + BS + "'me"),
      Arguments.of("escaped backslash", "ac" + BS + BS + "me"),
      Arguments.of("escaped backslash then ?", "ac" + BS + BS + "?me"),
      Arguments.of("escaped backslash then -", "ac" + BS + BS + "-me"),
      Arguments.of("escaped backslash then s", "ac" + BS + BS + "sme")
    );
  }

  @ParameterizedTest(name = "FIND string accepted: {0}")
  @MethodSource("accepted")
  void testFindStringIsAccepted(String name, String text) {
    Parsed parsed = new Parsed(FIND, quoted(text));

    assertEquals(Collections.emptyList(), parsed.errors);
    assertFindString(parsed.collector, quoted(text), ApexLexer.StringLiteral);
  }

  static Stream<Arguments> openings() {
    return Stream.of(
      Arguments.of("no white space before the string", "[FIND"),
      Arguments.of("lower case, no white space", "[find"),
      Arguments.of("tab before the string", "[FIND\t"),
      Arguments.of("line break before the string", "[FIND\n  "),
      Arguments.of("white space after the bracket", "[ FIND "),
      Arguments.of("block comment before the string", "[FIND /* c */ "),
      Arguments.of("empty block comment and no white space", "[FIND/**/"),
      Arguments.of("line comment before the string", "[FIND // c\n "),
      Arguments.of("block comment after the bracket", "[/* c */FIND "),
      Arguments.of("comment holding a quote", "[FIND /* it's */ "),
      Arguments.of("line comment holding a quote", "[FIND // it's\n ")
    );
  }

  // White space and comments go to their own channels, so the opening is the
  // same three tokens however it is laid out. A class with a comment here
  // compiles on the platform (#212).
  @ParameterizedTest(name = "FIND opening accepted: {0}")
  @MethodSource("openings")
  void testFindOpeningIsAccepted(String name, String prefix) {
    Parsed parsed = new Parsed(prefix, "'acme'");

    assertEquals(Collections.emptyList(), parsed.errors);
    assertFindString(parsed.collector, "'acme'", ApexLexer.StringLiteral);
  }

  @Test
  void testCommentAfterFindStringIsAccepted() {
    Parsed parsed = new Parsed(FIND, "'acme'", " /* c */" + TAIL);

    assertEquals(Collections.emptyList(), parsed.errors);
    assertFindString(parsed.collector, "'acme'", ApexLexer.StringLiteral);
  }

  // The token the lexer forms depends on the escape. A StringLiteral can hold
  // the space escape, which is valid in Apex, so the type alone does not say
  // whether the search string is accepted.
  static Stream<Arguments> rejected() {
    Stream<Arguments> reserved = RESERVED.stream().map(c ->
      Arguments.of(
        "reserved character " + c,
        "ac" + BS + c + "me",
        ApexLexer.InvalidStringLiteral
      )
    );
    Stream<Arguments> others = Stream.of(
      Arguments.of(
        "unknown escape",
        "ac" + BS + "qme",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of("space escape", "ac" + BS + "sme", ApexLexer.StringLiteral),
      Arguments.of(
        "upper case space escape",
        "ac" + BS + "Sme",
        ApexLexer.StringLiteral
      ),
      Arguments.of(
        "LIKE escape underscore",
        "ac" + BS + "_me",
        ApexLexer.LikeEscapeStringLiteral
      ),
      Arguments.of(
        "LIKE escape percent",
        "ac" + BS + "%me",
        ApexLexer.LikeEscapeStringLiteral
      ),
      Arguments.of(
        "truncated unicode escape",
        "ac" + BS + "u00",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "unicode escape with a bad digit",
        "ac" + BS + "u00zzme",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "two bad escapes",
        "a" + BS + "qb" + BS + "?c",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "good escape then bad escape",
        "a" + BS + "nb" + BS + "?c",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "good escape then space escape",
        "a" + BS + "nb" + BS + "sc",
        ApexLexer.StringLiteral
      )
    );
    return Stream.concat(reserved, others);
  }

  @ParameterizedTest(name = "FIND string reported: {0}")
  @MethodSource("rejected")
  void testFindStringIsReported(String name, String text, int type) {
    String literal = quoted(text);
    Parsed parsed = new Parsed(FIND, literal);

    // One error, at the string and not at the bracket before it.
    assertEquals(
      Collections.singletonList(parsed.at("invalid string literal " + literal)),
      parsed.errors
    );
    assertFindString(parsed.collector, literal, type);
  }

  static Stream<Arguments> lineBreaks() {
    return Stream.of(
      Arguments.of("line break", "ac\nme", ApexLexer.LineBreakStringLiteral),
      Arguments.of(
        "carriage return",
        "ac\rme",
        ApexLexer.LineBreakStringLiteral
      ),
      Arguments.of(
        "bad escape and a line break",
        "a" + BS + "qc\nme",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "backslash before a line break",
        "ac" + BS + "\nme",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "space escape and a line break",
        "a" + BS + "sc\nme",
        ApexLexer.LineBreakStringLiteral
      ),
      Arguments.of(
        "LIKE escape and a line break",
        "a" + BS + "_c\nme",
        ApexLexer.LikeEscapeStringLiteral
      )
    );
  }

  // A line break takes precedence over a bad escape, as it does on the platform.
  @ParameterizedTest(name = "FIND string reported: {0}")
  @MethodSource("lineBreaks")
  void testFindStringLineBreakIsReported(String name, String text, int type) {
    String literal = quoted(text);
    Parsed parsed = new Parsed(FIND, literal);

    assertEquals(
      Collections.singletonList(parsed.at(LINE_BREAK_MESSAGE)),
      parsed.errors
    );
    assertFindString(parsed.collector, literal, type);
  }

  // The rules for the string are the same with a comment before it (#212).
  @Test
  void testFindStringAfterCommentIsCheckedTheSameWay() {
    String prefix = "[FIND /* c */ ";

    String good = "'ac" + BS + "nme'";
    Parsed accepted = new Parsed(prefix, good);
    assertEquals(Collections.emptyList(), accepted.errors);
    assertFindString(accepted.collector, good, ApexLexer.StringLiteral);

    String bad = "'ac" + BS + "?me'";
    Parsed escape = new Parsed(prefix, bad);
    assertEquals(
      Collections.singletonList(escape.at("invalid string literal " + bad)),
      escape.errors
    );
    assertFindString(escape.collector, bad, ApexLexer.InvalidStringLiteral);

    String broken = "'ac\nme'";
    Parsed lineBreak = new Parsed(prefix, broken);
    assertEquals(
      Collections.singletonList(lineBreak.at(LINE_BREAK_MESSAGE)),
      lineBreak.errors
    );
    assertFindString(
      lineBreak.collector,
      broken,
      ApexLexer.LineBreakStringLiteral
    );
  }

  // A multiline literal is reported as it is at the other query string
  // positions.
  @Test
  void testFindMultilineStringIsReported() {
    String literal = "'''\nacme'''";
    Parsed parsed = new Parsed(FIND, literal);

    assertEquals(
      Collections.singletonList(
        parsed.at("multiline string literal is not allowed in SOQL or SOSL")
      ),
      parsed.errors
    );
    assertFindString(
      parsed.collector,
      literal,
      ApexLexer.MultilineStringLiteral
    );
  }

  @Test
  void testClassFromTheIssueParsesWithNoError() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
      "public class C {\n  Object o = [FIND /* c */ 'acme' IN ALL FIELDS RETURNING Account];\n}"
    );
    ApexParser.CompilationUnitContext context = pair
      .getKey()
      .getParser()
      .compilationUnit();
    Collector collector = new Collector();
    ParseTreeWalker.DEFAULT.walk(collector, context);

    assertEquals(0, pair.getValue().getNumErrors());
    assertEquals(1, collector.sosl.size());
    assertEquals("'acme'", collector.sosl.get(0).StringLiteral().getText());
    assertEquals(1, collector.fields);
  }

  static Stream<Arguments> binds() {
    return Stream.of(
      Arguments.of("bind", "[FIND :term"),
      Arguments.of("bind after a comment", "[FIND /* c */ :term"),
      Arguments.of("bind to a string in brackets", "[FIND /* c */ :('acme')")
    );
  }

  @ParameterizedTest(name = "FIND {0} is unaffected")
  @MethodSource("binds")
  void testFindBindIsUnaffected(String name, String opening) {
    Parsed parsed = new Parsed(opening, "");

    assertEquals(Collections.emptyList(), parsed.errors);
    assertEquals(1, parsed.collector.sosl.size());
    ApexParser.SoslLiteralContext sosl = parsed.collector.sosl.get(0);
    for (int candidate : STRING_TOKENS) {
      assertNull(sosl.getToken(candidate, 0));
    }
    assertNotNull(sosl.boundExpression());
    assertEquals(1, parsed.collector.fields);
  }

  @Test
  void testFindOpeningIsBracketKeywordAndStringToken() {
    String literal = "'ac" + BS + "?me'";
    Map.Entry<ApexLexer, SyntaxErrorCounter> pair = createLexer(
      "[FIND " + literal + " IN"
    );
    List<? extends Token> tokens = pair
      .getKey()
      .getAllTokens()
      .stream()
      .filter(t -> t.getChannel() == Token.DEFAULT_CHANNEL)
      .collect(Collectors.toList());

    assertEquals(0, pair.getValue().getNumErrors());
    assertEquals(
      Arrays.asList(
        ApexLexer.LBRACK,
        ApexLexer.FIND,
        ApexLexer.InvalidStringLiteral,
        ApexLexer.IN
      ),
      tokens.stream().map(Token::getType).collect(Collectors.toList())
    );
    assertEquals(literal, tokens.get(2).getText());
  }

  // The brace form is the API format and the separate FindLiteralAlt token. The
  // REST search endpoint and Search.query accept a backslash before a reserved
  // character there and reject the Apex escapes, the reverse of the quote form.
  static class ParsedAlt {

    final String opening;
    final ApexParser.SoslLiteralAltContext context;
    final int numErrors;

    ParsedAlt(String term) {
      opening = "[FIND {" + term + "}";
      Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
        opening + " IN ALL FIELDS RETURNING Account(Id) LIMIT 1]"
      );
      context = pair.getKey().getParser().soslLiteralAlt();
      numErrors = pair.getValue().getNumErrors();
    }
  }

  static Stream<Arguments> braceAccepted() {
    Stream<Arguments> escapes = Stream.concat(
      RESERVED.stream(),
      Stream.of("\"", "'", BS)
    ).map(c -> Arguments.of("backslash before " + c, "ac" + BS + c + "me"));
    Stream<Arguments> others = Stream.of(
      Arguments.of("no escape", "acme"),
      Arguments.of("reserved character with no backslash", "ac?me"),
      Arguments.of("raw line break", "ac\nme")
    );
    return Stream.concat(escapes, others);
  }

  @ParameterizedTest(name = "Brace form accepted: {0}")
  @MethodSource("braceAccepted")
  void testBraceFormIsAccepted(String name, String term) {
    ParsedAlt parsed = new ParsedAlt(term);

    assertEquals(0, parsed.numErrors);
    assertEquals(parsed.opening, parsed.context.FindLiteralAlt().getText());
  }

  static Stream<Arguments> braceRejected() {
    return Stream.of(
      Arguments.of("newline escape", "ac" + BS + "nme"),
      Arguments.of("unknown escape", "ac" + BS + "qme"),
      Arguments.of("space escape", "ac" + BS + "sme")
    );
  }

  @ParameterizedTest(name = "Brace form rejected: {0}")
  @MethodSource("braceRejected")
  void testBraceFormIsRejected(String name, String term) {
    ParsedAlt parsed = new ParsedAlt(term);

    assertTrue(parsed.numErrors > 0);
  }
}
