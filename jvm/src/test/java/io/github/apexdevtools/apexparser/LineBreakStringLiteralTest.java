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
import static org.junit.jupiter.api.Assertions.assertFalse;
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
import org.antlr.v4.runtime.CommonTokenStream;
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

// A single-quoted string that holds a raw CR or LF is lexed as a
// LineBreakStringLiteral. The platform accepts it as a SOQL or SOSL string
// value and rejects it as an Apex string, so the parser reports it at the Apex
// positions (#191). The platform results behind each case are recorded in that
// issue and in the pull request that closed it.
public class LineBreakStringLiteralTest {

  private static final String LF = "'a\nb'";
  private static final String CR = "'a\rb'";
  private static final String CRLF = "'a\r\nb'";
  private static final String MESSAGE =
    "line breaks are not allowed in string literals";

  private static String inClass(String body) {
    return "public class T {\n  " + body + "\n  Integer after = 1;\n}";
  }

  private static String inMethod(String statement) {
    return inClass("void m() { " + statement + " }");
  }

  private static String soql(String where) {
    return inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE " + where + "];"
    );
  }

  private static String sosl(String returning) {
    return inMethod(
      "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING " +
        returning +
        "];"
    );
  }

  private static String find(String opening) {
    return inMethod(
      "List<List<SObject>> r = " +
        opening +
        " IN ALL FIELDS RETURNING Account];"
    );
  }

  static class Collector extends ApexParserBaseListener {

    final List<String> lineBreaks = new ArrayList<>();
    final List<String> likeEscapes = new ArrayList<>();
    final List<ApexParser.ValueContext> values = new ArrayList<>();

    @Override
    public void visitTerminal(TerminalNode node) {
      int type = node.getSymbol().getType();
      if (type == ApexLexer.LineBreakStringLiteral) {
        lineBreaks.add(node.getText());
      } else if (type == ApexLexer.LikeEscapeStringLiteral) {
        likeEscapes.add(node.getText());
      }
    }

    @Override
    public void enterValue(ApexParser.ValueContext ctx) {
      values.add(ctx);
    }
  }

  static class Parsed {

    final ParserRuleContext context;
    final List<SyntaxErrorCounter.SyntaxError> errors;
    final Collector collector = new Collector();

    Parsed(String source, boolean standaloneQuery) {
      Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
        createLexerAndParser(source);
      ApexParser parser = pairAndCounter.getKey().getParser();
      context = standaloneQuery ? parser.query() : parser.compilationUnit();
      errors = pairAndCounter.getValue().getErrors();
      ParseTreeWalker.DEFAULT.walk(collector, context);
    }
  }

  private static int[] positionOf(String source, int index) {
    String before = source.substring(0, index);
    int line =
      (int) before
        .chars()
        .filter(c -> c == '\n')
        .count() + 1;
    return new int[] { line, index - (before.lastIndexOf('\n') + 1) };
  }

  private static String stripped(String text) {
    return text.replaceAll("<EOF>$", "").replaceAll("\\s+", "");
  }

  private static String raw(int codePoint) {
    return "'a" + (char) codePoint + "b'";
  }

  static Stream<Arguments> literals() {
    return Stream.of(
      Arguments.of("LF", LF, ApexLexer.LineBreakStringLiteral),
      Arguments.of("bare CR", CR, ApexLexer.LineBreakStringLiteral),
      Arguments.of("CRLF", CRLF, ApexLexer.LineBreakStringLiteral),
      Arguments.of(
        "line break alone",
        "'\n'",
        ApexLexer.LineBreakStringLiteral
      ),
      Arguments.of(
        "two line breaks",
        "'a\nb\nc'",
        ApexLexer.LineBreakStringLiteral
      ),
      Arguments.of(
        "escape alongside",
        "'a\\t\nb'",
        ApexLexer.LineBreakStringLiteral
      ),
      Arguments.of(
        "escaped backslash before the line break",
        "'a\\\\\nb'",
        ApexLexer.LineBreakStringLiteral
      ),
      // Valid nowhere: Apex rejects the line break and SOQL rejects \s (#183).
      Arguments.of(
        "space escape alongside",
        "'a\\s\nb'",
        ApexLexer.LineBreakStringLiteral
      ),
      Arguments.of(
        "LIKE escape alongside",
        "'a\\_\nb'",
        ApexLexer.LikeEscapeStringLiteral
      ),
      Arguments.of("no line break", "'ab'", ApexLexer.StringLiteral),
      Arguments.of("line feed escape", "'a\\nb'", ApexLexer.StringLiteral),
      // The platform treats these as ordinary characters in an Apex string.
      Arguments.of("raw U+0085", raw(0x85), ApexLexer.StringLiteral),
      Arguments.of("raw U+2028", raw(0x2028), ApexLexer.StringLiteral),
      Arguments.of("raw U+2029", raw(0x2029), ApexLexer.StringLiteral)
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("literals")
  void testLexerProducesOneTokenOfTheExpectedType(
    String name,
    String literal,
    int type
  ) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
      literal
    );
    CommonTokenStream tokens = new CommonTokenStream(lexerAndCounter.getKey());
    tokens.fill();

    assertEquals(0, lexerAndCounter.getValue().getNumErrors());
    assertEquals(2, tokens.size());
    assertEquals(type, tokens.get(0).getType());
    assertEquals(literal, tokens.get(0).getText());
  }

  // name, source, the text the error is reported at
  static Stream<Arguments> reported() {
    return Stream.of(
      Arguments.of(
        "Apex field initializer, LF",
        inClass("String value = " + LF + ";"),
        LF
      ),
      Arguments.of(
        "Apex field initializer, bare CR",
        inClass("String value = " + CR + ";"),
        CR
      ),
      Arguments.of(
        "Apex field initializer, CRLF",
        inClass("String value = " + CRLF + ";"),
        CRLF
      ),
      Arguments.of(
        "switch when value",
        inMethod("switch on s { when " + LF + " { } when else { } }"),
        LF
      ),
      Arguments.of(
        "annotation value",
        inClass("@SuppressWarnings(" + LF + ") void n() { }"),
        LF
      ),
      Arguments.of("bind in a SOQL WHERE", soql("Name = :(" + LF + ")"), LF),
      Arguments.of("FIND string, LF", find("[FIND 'ac\nme'"), "'ac\nme'"),
      Arguments.of("FIND string, bare CR", find("[FIND 'ac\rme'"), "'ac\rme'")
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("reported")
  void testLineBreakStringIsReported(String name, String source, String at) {
    Parsed parsed = new Parsed(source, false);

    assertEquals(1, parsed.errors.size());
    int[] position = positionOf(source, source.indexOf(at));
    assertEquals(position[0], parsed.errors.get(0).line);
    assertEquals(position[1], parsed.errors.get(0).column);
    assertEquals(MESSAGE, parsed.errors.get(0).msg);

    // Every token, including those after the literal, is in the tree.
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  private static Arguments accepted(
    String name,
    String source,
    boolean standaloneQuery,
    String... lineBreaks
  ) {
    return Arguments.of(
      name,
      source,
      standaloneQuery,
      Arrays.asList(lineBreaks)
    );
  }

  static Stream<Arguments> acceptedCases() {
    return Stream.of(
      accepted("WHERE =, LF", soql("Name = " + LF), false, LF),
      accepted("WHERE =, bare CR", soql("Name = " + CR), false, CR),
      accepted("WHERE =, CRLF", soql("Name = " + CRLF), false, CRLF),
      accepted("WHERE IN list", soql("Name IN ('x', " + LF + ")"), false, LF),
      accepted("WHERE LIKE", soql("Name LIKE " + LF), false, LF),
      accepted(
        "HAVING",
        inMethod(
          "List<AggregateResult> a = [SELECT Name FROM Account GROUP BY Name HAVING Name = " +
            LF +
            "];"
        ),
        false,
        LF
      ),
      accepted(
        "standalone query WHERE =",
        "SELECT Id FROM Account WHERE Name = " + LF,
        true,
        LF
      ),
      accepted(
        "SOSL RETURNING WHERE =",
        sosl("Account(Id WHERE Name = " + LF + ")"),
        false,
        LF
      ),
      accepted(
        "SOSL RETURNING WHERE LIKE",
        sosl("Account(Id WHERE Name LIKE " + LF + ")"),
        false,
        LF
      ),
      accepted(
        "DISTANCE unit",
        soql("DISTANCE(Loc__c, GEOLOCATION(1, 2), " + LF + ") < 10"),
        false,
        LF
      ),
      accepted("FORMULA", soql("FORMULA(" + LF + ") = 1"), false, LF),
      accepted(
        "SET OPTIONS DATASPACE",
        "SELECT Id FROM Account SET OPTIONS (dataspace = " +
          LF +
          ", honorEmptyStrings = true)",
        true,
        LF
      ),
      accepted(
        "SOSL WITH DIVISION",
        sosl("Account WITH DIVISION = " + LF),
        false,
        LF
      ),
      accepted(
        "SOSL WITH METADATA",
        sosl("Account WITH METADATA = " + LF),
        false,
        LF
      ),
      accepted(
        "SOSL WITH NETWORK =",
        sosl("Account WITH NETWORK = " + LF),
        false,
        LF
      ),
      accepted(
        "SOSL WITH NETWORK IN",
        sosl("Account WITH NETWORK IN ('a', " + LF + ")"),
        false,
        LF
      ),
      // White space before the FIND string is not part of the string.
      accepted(
        "line break between FIND and its string",
        find("[FIND\n  'acme'"),
        false
      ),
      accepted(
        "line break between the bracket and FIND",
        find("[\n  FIND 'acme'"),
        false
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("acceptedCases")
  void testLineBreakStringIsAccepted(
    String name,
    String source,
    boolean standaloneQuery,
    List<String> expected
  ) {
    Parsed parsed = new Parsed(source, standaloneQuery);

    assertEquals(Collections.emptyList(), parsed.errors);
    assertEquals(expected, parsed.collector.lineBreaks);
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testLikePatternWithEscapeAndLineBreakIsAccepted() {
    String literal = "'a\\_\nb'";
    Parsed parsed = new Parsed(soql("Name LIKE " + literal), false);

    assertEquals(Collections.emptyList(), parsed.errors);
    assertEquals(Collections.emptyList(), parsed.collector.lineBreaks);
    assertEquals(Arrays.asList(literal), parsed.collector.likeEscapes);
  }

  @Test
  void testValueContextExposesLineBreakStringLiteral() {
    Parsed parsed = new Parsed(soql("Name = " + LF), false);

    assertEquals(1, parsed.collector.values.size());
    ApexParser.ValueContext value = parsed.collector.values.get(0);
    assertNull(value.StringLiteral());
    assertEquals(LF, value.LineBreakStringLiteral().getText());
  }

  @Test
  void testTwoLineBreakStringsInApexReportTwoErrors() {
    String source = inClass(
      "String a = " + LF + ";\n  String b = " + CRLF + ";"
    );
    Parsed parsed = new Parsed(source, false);

    assertEquals(2, parsed.errors.size());
    int[] first = positionOf(source, source.indexOf(LF));
    int[] second = positionOf(source, source.indexOf(CRLF));
    assertEquals(first[0], parsed.errors.get(0).line);
    assertEquals(first[1], parsed.errors.get(0).column);
    assertEquals(MESSAGE, parsed.errors.get(0).msg);
    assertEquals(second[0], parsed.errors.get(1).line);
    assertEquals(second[1], parsed.errors.get(1).column);
    assertEquals(MESSAGE, parsed.errors.get(1).msg);
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testQueryValueDoesNotHideLineBreakStringInApex() {
    String source = inMethod(
      "String s = " +
        CR +
        "; List<Account> a = [SELECT Id FROM Account WHERE Name = " +
        LF +
        "];"
    );
    Parsed parsed = new Parsed(source, false);

    assertEquals(1, parsed.errors.size());
    int[] position = positionOf(source, source.indexOf(CR));
    assertEquals(position[0], parsed.errors.get(0).line);
    assertEquals(position[1], parsed.errors.get(0).column);
    assertEquals(Arrays.asList(CR, LF), parsed.collector.lineBreaks);
  }

  @Test
  void testDeclarationAfterLineBreakStringIsKept() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(inClass("String value = " + LF + ";"));
    List<String> body = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit()
      .typeDeclaration()
      .classDeclaration()
      .classBody()
      .classBodyDeclaration()
      .stream()
      .map(ParserRuleContext::getText)
      .collect(Collectors.toList());

    assertEquals(1, pairAndCounter.getValue().getNumErrors());
    assertEquals(Arrays.asList("Stringvalue='a\nb';", "Integerafter=1;"), body);
  }

  // A ''' literal whose text starts on the opening line is no token of its own.
  // It is read as '' then the text as a single-quoted string (#229). Salesforce
  // reports one error at the text, that it was expecting a line break there.
  // name, source, the text token, whether its escape is reported
  static Stream<Arguments> malformedMultilineLiterals() {
    return Stream.of(
      malformed("local variable", "String s = ", LF, ";", false),
      malformed("local variable, bare CR", "String s = ", CR, ";", false),
      malformed("local variable, CRLF", "String s = ", CRLF, ";", false),
      malformed("return", "return ", LF, ";", false),
      malformed("assignment", "s = ", LF, ";", false),
      malformed("method argument", "g(1, ", LF, ");", false),
      Arguments.of(
        "field initializer",
        inClass("String s = ''" + LF + "'';"),
        LF,
        false
      ),
      malformed(
        "switch when value",
        "switch on s { when ",
        LF,
        " { } }",
        false
      ),
      Arguments.of("query bind", soql("Name = :(''" + LF + "'')"), LF, false),
      malformed("one line", "String s = ", "'ab'", ";", false),
      malformed(
        "spaces before the line break",
        "String s = ",
        "'  \nab'",
        ";",
        false
      ),
      malformed(
        "invalid escape, one line",
        "String s = ",
        "'a\\qb'",
        ";",
        true
      ),
      malformed("invalid escape, LF", "String s = ", "'a\\q\nb'", ";", false),
      malformed("LIKE escape, LF", "String s = ", "'a\\_\nb'", ";", false),
      // Valid in a ''' literal once its opening is fixed.
      malformed("continuation", "String s = ", "'a\\\nb'", ";", false),
      malformed("continuation, CRLF", "String s = ", "'a\\\r\nb'", ";", false),
      malformed(
        "continuation, spaces and tab",
        "String s = ",
        "'a\\ \t\nb'",
        ";",
        false
      ),
      malformed(
        "continuation at the end",
        "String s = ",
        "'a\\\n'",
        ";",
        false
      ),
      Arguments.of("unclosed", inMethod("String s = '''a\nb;"), "'a\nb;", false)
    );
  }

  private static Arguments malformed(
    String name,
    String before,
    String text,
    String after,
    boolean escapeReported
  ) {
    return Arguments.of(
      name,
      inMethod(before + "''" + text + "''" + after),
      text,
      escapeReported
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("malformedMultilineLiterals")
  void testMalformedMultilineLiteralIsNotReportedForItsLineBreak(
    String name,
    String source,
    String text,
    boolean escapeReported
  ) {
    Parsed parsed = new Parsed(source, false);
    int[] position = positionOf(source, source.indexOf("''" + text) + 2);

    assertTrue(parsed.errors.stream().noneMatch(e -> e.msg.equals(MESSAGE)));
    // The syntax error at the text.
    assertTrue(
      parsed.errors
        .stream()
        .anyMatch(
          e ->
            e.line == position[0] &&
            e.column == position[1] &&
            !e.msg.startsWith("invalid string literal")
        )
    );
    assertEquals(
      escapeReported ? 1 : 0,
      parsed.errors
        .stream()
        .filter(e -> e.msg.startsWith("invalid string literal"))
        .count()
    );
  }

  static Stream<Arguments> mergeOperands() {
    return Stream.of(
      Arguments.of("after an unrelated error", "x y z; ", LF, ""),
      Arguments.of("invalid escape", "", "'a\\q\nb'", ""),
      Arguments.of("closed literal", "", LF, "''")
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("mergeOperands")
  void testLineBreakInMergeOperandIsStillReported(
    String name,
    String before,
    String text,
    String close
  ) {
    String source = inMethod(before + "merge ''" + text + close + ";");
    Parsed parsed = new Parsed(source, false);
    int[] position = positionOf(source, source.indexOf(text));

    assertTrue(
      parsed.errors
        .stream()
        .anyMatch(
          e ->
            e.line == position[0] &&
            e.column == position[1] &&
            e.msg.equals(MESSAGE)
        )
    );
  }

  @Test
  void testMalformedMultilineLiteralInStatementGivesOnlyTheSyntaxErrors() {
    Parsed parsed = new Parsed(
      "class A {\n  void f() {\n    String s = '''abc\ndef''';\n  }\n}",
      false
    );

    assertEquals(
      Arrays.asList(
        "3:17 missing ';' at ''abc\\ndef''",
        "4:4 extraneous input '''' expecting ';'"
      ),
      parsed.errors
        .stream()
        .map(e -> e.line + ":" + e.column + " " + e.msg)
        .collect(Collectors.toList())
    );
  }

  static Stream<Arguments> afterEmptyString() {
    return Stream.of(
      Arguments.of("argument list", "g('', " + LF + ");"),
      Arguments.of("argument list, no space", "g(''," + LF + ");"),
      Arguments.of("list initializer", "l = new List<String>{''," + LF + "};"),
      Arguments.of("concatenation", "s = ''+" + LF + ";"),
      Arguments.of("next statement", "s = '';t = " + LF + ";"),
      // The only rule that takes two expressions in a row, so there is no other
      // error to rely on.
      Arguments.of("merge operands", "merge ''" + LF + ";"),
      Arguments.of(
        "merge operands, access level",
        "merge as user ''" + LF + ";"
      ),
      Arguments.of(
        "merge operand, longer expression",
        "merge a + ''" + LF + " + b;"
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("afterEmptyString")
  void testLineBreakStringAfterEmptyStringIsStillReported(
    String name,
    String statement
  ) {
    String source = inMethod(statement);
    Parsed parsed = new Parsed(source, false);

    assertEquals(1, parsed.errors.size());
    int[] position = positionOf(source, source.indexOf(LF));
    assertEquals(position[0], parsed.errors.get(0).line);
    assertEquals(position[1], parsed.errors.get(0).column);
    assertEquals(MESSAGE, parsed.errors.get(0).msg);
  }

  @ParameterizedTest
  @ValueSource(strings = { " ", "\n", "/**/" })
  void testEmptyStringAndSeparateStringIsStillASyntaxError(String separator) {
    Parsed parsed = new Parsed(
      inMethod("String s = ''" + separator + LF + ";"),
      false
    );

    assertFalse(parsed.errors.isEmpty());
  }
}
