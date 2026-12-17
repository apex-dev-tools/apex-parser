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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// The search string of an inline [FIND '...'] is part of the FindLiteral token.
// The platform reads it as a query string value. It accepts the Apex escapes,
// without the space escape, and rejects a backslash before a SOSL reserved
// character (#201). The platform results behind each case are recorded in that
// issue and in the pull request that closed it.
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

  private static String inClass(String opening) {
    return (
      "public class T {\n  void m() { List<List<SObject>> r = " +
      opening +
      TAIL +
      "; }\n  Integer after = 1;\n}"
    );
  }

  private static String find(String text) {
    return "[FIND '" + text + "'";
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

  static class Parsed {

    final List<String> errors;
    final Collector collector = new Collector();
    final int line;
    final int column;

    Parsed(String opening) {
      String source = inClass(opening);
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
      int index = source.indexOf(opening);
      String before = source.substring(0, index);
      line = before.split("\n", -1).length;
      column = index - (before.lastIndexOf('\n') + 1);
    }

    String at(String msg) {
      return line + ":" + column + " " + msg;
    }
  }

  // The FindLiteral is kept, the clauses after it are parsed and so is the
  // member after the query.
  private static void assertFindLiteral(Collector collector, String opening) {
    assertEquals(1, collector.sosl.size());
    ApexParser.SoslLiteralContext sosl = collector.sosl.get(0);
    assertEquals(opening, sosl.FindLiteral().getText());
    assertNull(sosl.boundExpression());
    assertEquals(
      "INALLFIELDSRETURNINGAccountLIMIT1",
      sosl.soslClauses().getText()
    );
    assertEquals(1, collector.fields);
  }

  static Stream<Arguments> accepted() {
    return Stream.of(
      Arguments.of("no escape", find("acme")),
      Arguments.of("empty string", find("")),
      Arguments.of("newline escape", find("ac" + BS + "nme")),
      Arguments.of("tab escape", find("ac" + BS + "tme")),
      Arguments.of("carriage return escape", find("ac" + BS + "rme")),
      Arguments.of("backspace escape", find("ac" + BS + "bme")),
      Arguments.of("form feed escape", find("ac" + BS + "fme")),
      Arguments.of("upper case escape", find("ac" + BS + "Nme")),
      Arguments.of("unicode escape", find("ac" + BS + "u0041me")),
      Arguments.of("upper case unicode escape", find("ac" + BS + "U0041me")),
      Arguments.of(
        "unicode escape with upper case digits",
        find("ac" + BS + "u00E9me")
      ),
      Arguments.of("escaped double quote", find("ac" + BS + "\"me")),
      Arguments.of("escaped quote", find("ac" + BS + "'me")),
      Arguments.of("escaped backslash", find("ac" + BS + BS + "me")),
      Arguments.of("escaped backslash then ?", find("ac" + BS + BS + "?me")),
      Arguments.of("escaped backslash then -", find("ac" + BS + BS + "-me")),
      Arguments.of("escaped backslash then s", find("ac" + BS + BS + "sme")),
      Arguments.of("no white space before the string", "[FIND'acme'"),
      Arguments.of("lower case, no white space", "[find'acme'"),
      Arguments.of("tab before the string", "[FIND\t'acme'"),
      Arguments.of("line break before the string", "[FIND\n  'acme'"),
      Arguments.of("white space after the bracket", "[ FIND 'acme'")
    );
  }

  @ParameterizedTest(name = "FIND string accepted: {0}")
  @MethodSource("accepted")
  void testFindStringIsAccepted(String name, String opening) {
    Parsed parsed = new Parsed(opening);

    assertEquals(Collections.emptyList(), parsed.errors);
    assertFindLiteral(parsed.collector, opening);
  }

  static Stream<Arguments> rejected() {
    Stream<Arguments> reserved = RESERVED.stream().map(c ->
      Arguments.of("reserved character " + c, "ac" + BS + c + "me")
    );
    Stream<Arguments> others = Stream.of(
      Arguments.of("unknown escape", "ac" + BS + "qme"),
      Arguments.of("space escape", "ac" + BS + "sme"),
      Arguments.of("upper case space escape", "ac" + BS + "Sme"),
      Arguments.of("LIKE escape underscore", "ac" + BS + "_me"),
      Arguments.of("LIKE escape percent", "ac" + BS + "%me"),
      Arguments.of("truncated unicode escape", "ac" + BS + "u00"),
      Arguments.of("unicode escape with a bad digit", "ac" + BS + "u00zzme"),
      Arguments.of("two bad escapes", "a" + BS + "qb" + BS + "?c"),
      Arguments.of("good escape then bad escape", "a" + BS + "nb" + BS + "?c")
    );
    return Stream.concat(reserved, others);
  }

  @ParameterizedTest(name = "FIND string reported: {0}")
  @MethodSource("rejected")
  void testFindStringIsReported(String name, String text) {
    String opening = find(text);
    Parsed parsed = new Parsed(opening);

    // One error, at the FindLiteral token, naming the string and not the
    // bracket and keyword before it.
    assertEquals(
      Collections.singletonList(
        parsed.at("invalid string literal '" + text + "'")
      ),
      parsed.errors
    );
    assertFindLiteral(parsed.collector, opening);
  }

  static Stream<Arguments> lineBreaks() {
    return Stream.of(
      Arguments.of("line break", "ac\nme"),
      Arguments.of("bad escape and a line break", "a" + BS + "qc\nme"),
      Arguments.of("backslash before a line break", "ac" + BS + "\nme")
    );
  }

  // A line break takes precedence over a bad escape, as it does on the platform.
  @ParameterizedTest(name = "FIND string reported: {0}")
  @MethodSource("lineBreaks")
  void testFindStringLineBreakIsReported(String name, String text) {
    String opening = find(text);
    Parsed parsed = new Parsed(opening);

    assertEquals(
      Collections.singletonList(
        parsed.at("line breaks are not allowed in string literals")
      ),
      parsed.errors
    );
    assertFindLiteral(parsed.collector, opening);
  }

  static Stream<Arguments> comments() {
    return Stream.of(
      Arguments.of("block comment before the string", "[FIND /* c */ 'acme'"),
      Arguments.of("line comment before the string", "[FIND // c\n 'acme'"),
      Arguments.of("block comment after the bracket", "[/* c */FIND 'acme'")
    );
  }

  // The platform rejects a comment here. The FindLiteral token does not match,
  // so the string is read as a bind with its colon missing.
  @ParameterizedTest(name = "FIND string rejected: {0}")
  @MethodSource("comments")
  void testCommentBeforeFindStringIsRejected(String name, String opening) {
    Parsed parsed = new Parsed(opening);

    assertEquals(1, parsed.errors.size());
    assertEquals(
      "missing ':' at ''acme''",
      parsed.errors.get(0).substring(parsed.errors.get(0).indexOf(' ') + 1)
    );
    assertNull(parsed.collector.sosl.get(0).FindLiteral());
    assertEquals(1, parsed.collector.fields);
  }

  @Test
  void testFindBindIsUnaffected() {
    Parsed parsed = new Parsed("[FIND :term");

    assertEquals(Collections.emptyList(), parsed.errors);
    assertNull(parsed.collector.sosl.get(0).FindLiteral());
    assertNotNull(parsed.collector.sosl.get(0).boundExpression());
  }

  @Test
  void testRejectedEscapeIsOneFindLiteralToken() {
    String opening = "[FIND 'ac" + BS + "?me'";
    Map.Entry<ApexLexer, SyntaxErrorCounter> pair = createLexer(
      opening + " IN"
    );
    List<? extends Token> tokens = pair
      .getKey()
      .getAllTokens()
      .stream()
      .filter(t -> t.getChannel() == Token.DEFAULT_CHANNEL)
      .collect(Collectors.toList());

    assertEquals(0, pair.getValue().getNumErrors());
    assertEquals(
      Arrays.asList(ApexLexer.FindLiteral, ApexLexer.IN),
      tokens.stream().map(Token::getType).collect(Collectors.toList())
    );
    assertEquals(opening, tokens.get(0).getText());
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
