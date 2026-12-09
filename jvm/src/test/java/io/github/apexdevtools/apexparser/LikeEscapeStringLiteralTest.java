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
import static org.junit.jupiter.api.Assertions.assertNull;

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

// A single-quoted string that uses the SOQL LIKE wildcard escapes \_ or \% is
// lexed as a LikeEscapeStringLiteral. The platform accepts it only as the
// pattern of a LIKE comparison, so the parser reports it anywhere else (#182).
// The platform results behind each case are recorded in that issue.
public class LikeEscapeStringLiteralTest {

  private static final String UNDERSCORE = "'a\\_b'";
  private static final String PERCENT = "'a\\%b'";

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

  private static String distance(String unit) {
    return soql("DISTANCE(Loc__c, GEOLOCATION(1, 2), " + unit + ") < 10");
  }

  static class Collector extends ApexParserBaseListener {

    final List<String> likeEscapes = new ArrayList<>();
    final List<ApexParser.ValueContext> values = new ArrayList<>();

    @Override
    public void visitTerminal(TerminalNode node) {
      if (node.getSymbol().getType() == ApexLexer.LikeEscapeStringLiteral) {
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

  static Stream<Arguments> likeEscapeLiterals() {
    return Stream.of(
      Arguments.of("underscore escape", UNDERSCORE),
      Arguments.of("percent escape", PERCENT),
      Arguments.of("escape alone", "'\\_'"),
      Arguments.of("both escapes", "'\\_\\%'"),
      Arguments.of("upper-case escape alongside", "'a\\N\\_b'"),
      Arguments.of("unicode escape alongside", "'a\\u0041\\_b'"),
      Arguments.of("double quote escape alongside", "'a\\\"\\%b'"),
      Arguments.of("escaped backslash before the escape", "'a\\\\\\_b'"),
      Arguments.of("raw line break alongside", "'a\\_\nb'")
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("likeEscapeLiterals")
  void testLexerProducesLikeEscapeStringLiteral(String name, String literal) {
    assertSingleToken(literal, ApexLexer.LikeEscapeStringLiteral);
  }

  static Stream<Arguments> otherLiterals() {
    return Stream.of(
      Arguments.of("plain wildcards", "'a_b%'", ApexLexer.StringLiteral),
      Arguments.of(
        "escaped backslash then underscore",
        "'a\\\\_b'",
        ApexLexer.StringLiteral
      ),
      Arguments.of(
        "invalid escape alongside",
        "'a\\q\\_b'",
        ApexLexer.InvalidStringLiteral
      ),
      Arguments.of(
        "truncated unicode escape alongside",
        "'\\%\\u00'",
        ApexLexer.InvalidStringLiteral
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("otherLiterals")
  void testLexerDoesNotProduceLikeEscapeStringLiteral(
    String name,
    String literal,
    int type
  ) {
    assertSingleToken(literal, type);
  }

  private static void assertSingleToken(String literal, int type) {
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

  private static Arguments accepted(
    String name,
    String source,
    boolean standaloneQuery,
    String... expected
  ) {
    return Arguments.of(name, source, standaloneQuery, Arrays.asList(expected));
  }

  static Stream<Arguments> acceptedCases() {
    return Stream.of(
      accepted(
        "WHERE LIKE, underscore escape",
        soql("Name LIKE " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      accepted(
        "WHERE LIKE, percent escape",
        soql("Name LIKE " + PERCENT),
        false,
        PERCENT
      ),
      accepted(
        "lower-case like",
        soql("Name like " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      accepted(
        "LIKE under NOT",
        soql("(NOT Name LIKE " + UNDERSCORE + ")"),
        false,
        UNDERSCORE
      ),
      accepted(
        "two LIKE patterns",
        soql("Name LIKE " + UNDERSCORE + " AND Name LIKE " + PERCENT),
        false,
        UNDERSCORE,
        PERCENT
      ),
      accepted(
        "HAVING LIKE",
        inMethod(
          "List<AggregateResult> a = [SELECT Name FROM Account GROUP BY Name HAVING Name LIKE " +
            UNDERSCORE +
            "];"
        ),
        false,
        UNDERSCORE
      ),
      accepted(
        "LIKE in a child subquery",
        inMethod(
          "List<Account> a = [SELECT Id, (SELECT Id FROM Contacts WHERE LastName LIKE " +
            UNDERSCORE +
            ") FROM Account];"
        ),
        false,
        UNDERSCORE
      ),
      accepted(
        "LIKE in a semi-join",
        soql(
          "Id IN (SELECT AccountId FROM Contact WHERE LastName LIKE " +
            UNDERSCORE +
            ")"
        ),
        false,
        UNDERSCORE
      ),
      accepted(
        "SOSL RETURNING WHERE LIKE",
        sosl("Account(Id WHERE Name LIKE " + UNDERSCORE + ")"),
        false,
        UNDERSCORE
      ),
      accepted(
        "standalone query",
        "SELECT Id FROM Account WHERE Name LIKE " + UNDERSCORE,
        true,
        UNDERSCORE
      ),
      accepted(
        "block comment before the pattern",
        soql("Name LIKE /* c */ " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      accepted(
        "line comment before the pattern",
        soql("Name LIKE // c\n " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      accepted(
        "upper-case escape alongside",
        soql("Name LIKE 'a\\N\\_b'"),
        false,
        "'a\\N\\_b'"
      ),
      accepted(
        "unicode escape alongside",
        soql("Name LIKE 'a\\u0041\\_b'"),
        false,
        "'a\\u0041\\_b'"
      ),
      accepted(
        "escaped backslash before the escape",
        soql("Name LIKE 'a\\\\\\_b'"),
        false,
        "'a\\\\\\_b'"
      ),
      accepted(
        "raw line break alongside",
        soql("Name LIKE 'a\\_\nb'"),
        false,
        "'a\\_\nb'"
      ),
      // The platform does no escape checking at these four positions.
      accepted("DISTANCE unit", distance(UNDERSCORE), false, UNDERSCORE),
      accepted(
        "SOSL WITH METADATA",
        sosl("Account WITH METADATA = " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      accepted(
        "SOSL WITH NETWORK =",
        sosl("Account WITH NETWORK = " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      accepted(
        "SOSL WITH NETWORK IN",
        sosl("Account WITH NETWORK IN ('a', " + UNDERSCORE + ")"),
        false,
        UNDERSCORE
      ),
      // Unaffected: no LikeEscapeStringLiteral is involved.
      accepted("LIKE with a bind", soql("Name LIKE :pattern"), false),
      accepted("LIKE with plain wildcards", soql("Name LIKE 'a_b%'"), false)
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("acceptedCases")
  void testLikeEscapeStringIsAccepted(
    String name,
    String source,
    boolean standaloneQuery,
    List<String> expected
  ) {
    Parsed parsed = new Parsed(source, standaloneQuery);

    assertEquals(
      Collections.emptyList(),
      parsed.errors
        .stream()
        .map(e -> e.msg)
        .collect(Collectors.toList())
    );
    assertEquals(expected, parsed.collector.likeEscapes);
  }

  static Stream<Arguments> reportedCases() {
    return Stream.of(
      Arguments.of("WHERE =", soql("Name = " + UNDERSCORE), false, UNDERSCORE),
      Arguments.of("WHERE !=", soql("Name != " + PERCENT), false, PERCENT),
      Arguments.of("WHERE >", soql("Name > " + UNDERSCORE), false, UNDERSCORE),
      Arguments.of(
        "WHERE IN list",
        soql("Name IN ('x', " + UNDERSCORE + ")"),
        false,
        UNDERSCORE
      ),
      Arguments.of(
        "WHERE NOT IN list",
        soql("Name NOT IN (" + PERCENT + ")"),
        false,
        PERCENT
      ),
      Arguments.of(
        "= alongside a LIKE",
        soql("Name LIKE " + UNDERSCORE + " OR Name = 'c\\_d'"),
        false,
        "'c\\_d'"
      ),
      Arguments.of(
        "SOSL RETURNING WHERE =",
        sosl("Account(Id WHERE Name = " + PERCENT + ")"),
        false,
        PERCENT
      ),
      Arguments.of(
        "standalone query WHERE =",
        "SELECT Id FROM Account WHERE Name = " + PERCENT,
        true,
        PERCENT
      ),
      Arguments.of(
        "FORMULA",
        soql("FORMULA(" + UNDERSCORE + ") = 1"),
        false,
        UNDERSCORE
      ),
      Arguments.of(
        "SET OPTIONS DATASPACE",
        "SELECT Id FROM Account SET OPTIONS (dataspace = " +
          UNDERSCORE +
          ", honorEmptyStrings = true)",
        true,
        UNDERSCORE
      ),
      Arguments.of(
        "SOSL WITH DIVISION",
        sosl("Account WITH DIVISION = " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      Arguments.of(
        "SOSL WITH PRICEBOOKID",
        sosl("Product2 WITH PRICEBOOKID = " + UNDERSCORE),
        false,
        UNDERSCORE
      ),
      Arguments.of(
        "Apex field initializer",
        inClass("String value = " + UNDERSCORE + ";"),
        false,
        UNDERSCORE
      ),
      Arguments.of(
        "Apex method argument",
        inMethod("System.debug(" + PERCENT + ");"),
        false,
        PERCENT
      ),
      Arguments.of(
        "switch when value",
        inMethod("switch on s { when " + UNDERSCORE + " { } when else { } }"),
        false,
        UNDERSCORE
      ),
      // The literal inside a bind is an Apex string, even after LIKE.
      Arguments.of(
        "bind after LIKE",
        soql("Name LIKE :(" + UNDERSCORE + ")"),
        false,
        UNDERSCORE
      ),
      // Any other bad escape makes the string an InvalidStringLiteral.
      Arguments.of(
        "LIKE pattern with an invalid escape",
        soql("Name LIKE 'a\\q\\_b'"),
        false,
        "'a\\q\\_b'"
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("reportedCases")
  void testLikeEscapeStringIsReported(
    String name,
    String source,
    boolean standaloneQuery,
    String literal
  ) {
    Parsed parsed = new Parsed(source, standaloneQuery);

    assertEquals(1, parsed.errors.size());
    int[] position = positionOf(source, source.lastIndexOf(literal));
    assertEquals(position[0], parsed.errors.get(0).line);
    assertEquals(position[1], parsed.errors.get(0).column);
    assertEquals("invalid string literal " + literal, parsed.errors.get(0).msg);

    // Every token, including those after the reported literal, is in the tree.
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testLikePatternIsReadFromValueContext() {
    Parsed parsed = new Parsed(
      "SELECT Id FROM Account WHERE Name LIKE " +
        UNDERSCORE +
        " AND Type = 'x'",
      true
    );

    assertEquals(0, parsed.errors.size());
    assertEquals(2, parsed.collector.values.size());
    ApexParser.ValueContext pattern = parsed.collector.values.get(0);
    ApexParser.ValueContext plain = parsed.collector.values.get(1);
    assertNull(pattern.StringLiteral());
    assertEquals(UNDERSCORE, pattern.LikeEscapeStringLiteral().getText());
    assertEquals("'x'", plain.StringLiteral().getText());
    assertNull(plain.LikeEscapeStringLiteral());
  }

  @Test
  void testDeclarationAfterReportedLikeEscapeStringIsKept() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(inClass("String value = " + UNDERSCORE + ";"));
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
    assertEquals(
      Arrays.asList("Stringvalue='a\\_b';", "Integerafter=1;"),
      body
    );
  }
}
