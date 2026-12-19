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
import org.antlr.v4.runtime.ParserRuleContext;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// The platform rejects a ''' multiline string literal as a SOQL or SOSL string
// value. It is kept in the tree and reported once by the parser (#192). A
// multiline literal in a query is valid only inside a bind, where it is an
// Apex expression. The platform results behind each case are in that issue.
public class MultilineStringInQueryTest {

  private static final String MULTILINE = "'''\nab'''";
  private static final String MESSAGE =
    "multiline string literal is not allowed in SOQL or SOSL";

  private static String inClass(String body) {
    return "public class T {\n  " + body + "\n  Integer after = 1;\n}";
  }

  private static String inMethod(String statement) {
    return inClass("void m() { " + statement + " }");
  }

  private static String soql(String where) {
    return inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE " + where + " LIMIT 1];"
    );
  }

  private static String sosl(String returning) {
    return inMethod(
      "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING " +
        returning +
        "];"
    );
  }

  static class Collector extends ApexParserBaseListener {

    final List<ApexParser.ValueContext> values = new ArrayList<>();

    @Override
    public void enterValue(ApexParser.ValueContext ctx) {
      values.add(ctx);
    }
  }

  static class Parsed {

    final ParserRuleContext context;
    final List<SyntaxErrorCounter.SyntaxError> errors;

    Parsed(String source, boolean standaloneQuery) {
      Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
        createLexerAndParser(source);
      ApexParser parser = pairAndCounter.getKey().getParser();
      context = standaloneQuery ? parser.query() : parser.compilationUnit();
      errors = pairAndCounter.getValue().getErrors();
    }

    List<String> errorSummaries() {
      return errors
        .stream()
        .map(e -> e.line + ":" + e.column + " " + e.msg)
        .collect(Collectors.toList());
    }
  }

  private static String expectedError(String source, String literal) {
    int index = source.indexOf(literal);
    String before = source.substring(0, index);
    int line =
      (int) before
        .chars()
        .filter(c -> c == '\n')
        .count() + 1;
    int column = index - (before.lastIndexOf('\n') + 1);
    return line + ":" + column + " " + MESSAGE;
  }

  private static String stripped(String text) {
    return text.replaceAll("<EOF>$", "").replaceAll("\\s+", "");
  }

  static Stream<Arguments> reportedCases() {
    List<Arguments> cases = new ArrayList<>(
      Arrays.asList(
        Arguments.of("WHERE =", soql("Name = " + MULTILINE), false),
        Arguments.of("WHERE LIKE", soql("Name LIKE " + MULTILINE), false),
        Arguments.of(
          "WHERE IN list",
          soql("Name IN ('x', " + MULTILINE + ")"),
          false
        ),
        Arguments.of(
          "DISTANCE unit",
          soql("DISTANCE(Loc__c, GEOLOCATION(1, 2), " + MULTILINE + ") < 10"),
          false
        ),
        Arguments.of(
          "FORMULA argument",
          soql("FORMULA(" + MULTILINE + ") = 1"),
          false
        ),
        Arguments.of(
          "SOSL RETURNING WHERE",
          sosl("Account(Id WHERE Name = " + MULTILINE + ")"),
          false
        ),
        Arguments.of(
          "SOSL WITH NETWORK IN",
          sosl("Account WITH NETWORK IN ('a', " + MULTILINE + ")"),
          false
        ),
        Arguments.of(
          "standalone query",
          "SELECT Id FROM Account WHERE Name = " + MULTILINE + " LIMIT 1",
          true
        ),
        Arguments.of(
          "SET OPTIONS dataspace",
          "SELECT Id FROM Account SET OPTIONS (dataspace = " +
            MULTILINE +
            ", honorEmptyStrings = true)",
          true
        )
      )
    );
    for (String option : new String[] {
      "DIVISION",
      "NETWORK",
      "PRICEBOOKID",
      "METADATA",
    }) {
      cases.add(
        Arguments.of(
          "SOSL WITH " + option,
          sosl("Account WITH " + option + " = " + MULTILINE),
          false
        )
      );
    }
    return cases.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("reportedCases")
  void testMultilineStringLiteralIsReported(
    String name,
    String source,
    boolean standaloneQuery
  ) {
    Parsed parsed = new Parsed(source, standaloneQuery);

    assertEquals(
      Collections.singletonList(expectedError(source, MULTILINE)),
      parsed.errorSummaries()
    );

    // Every token, including those after the reported literal, is in the tree.
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  static Stream<Arguments> acceptedCases() {
    return Stream.of(
      Arguments.of("bind in SOQL WHERE", soql("Name = :(" + MULTILINE + ")")),
      Arguments.of(
        "Apex field initializer",
        inClass("String value = " + MULTILINE + ";")
      ),
      Arguments.of(
        "switch when value",
        inMethod("switch on s { when " + MULTILINE + " { } when else { } }")
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("acceptedCases")
  void testMultilineStringLiteralIsAccepted(String name, String source) {
    Parsed parsed = new Parsed(source, false);

    assertEquals(Collections.emptyList(), parsed.errorSummaries());
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testTwoMultilineStringLiteralsReportTwoErrors() {
    String second = "'''\ncd'''";
    String source = soql("Name = " + MULTILINE + " OR Name = " + second);
    Parsed parsed = new Parsed(source, false);

    assertEquals(
      Arrays.asList(
        expectedError(source, MULTILINE),
        expectedError(source, second)
      ),
      parsed.errorSummaries()
    );
  }

  @Test
  void testReportedMultilineStringLiteralIsReadFromValueContext() {
    Parsed parsed = new Parsed(
      "SELECT Id FROM Account WHERE Name = " + MULTILINE,
      true
    );
    Collector collector = new Collector();
    ParseTreeWalker.DEFAULT.walk(collector, parsed.context);

    assertEquals(1, parsed.errors.size());
    assertEquals(1, collector.values.size());
    assertNull(collector.values.get(0).StringLiteral());
    assertEquals(
      MULTILINE,
      collector.values.get(0).MultilineStringLiteral().getText()
    );
  }

  @Test
  void testDeclarationAfterReportedMultilineStringLiteralIsKept() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(soql("Name = " + MULTILINE));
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
    assertEquals(2, body.size());
    assertEquals("Integerafter=1;", body.get(1));
  }
}
