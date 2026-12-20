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

// The platform accepts a parenthesised list of values directly after IN, NOT
// IN, INCLUDES and EXCLUDES only (#213). After any other comparison operator,
// or inside an accepted list, the list is kept in the tree and reported once
// by the parser. A list inside a reported list is not reported again. A
// parenthesised subquery is treated the same way, and the platform accepts it
// directly after IN and NOT IN only. The platform results behind these cases
// are in that issue and its pull request.
public class ValueListOperatorTest {

  private static final String MESSAGE =
    "a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES";
  private static final String SUBQUERY_MESSAGE =
    "a subquery is only allowed after IN or NOT IN";
  private static final String SUBQUERY = "(SELECT AccountId FROM Contact)";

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

  private static String errorAt(String source, String text, String message) {
    int index = source.indexOf(text);
    String before = source.substring(0, index);
    int line =
      (int) before
        .chars()
        .filter(c -> c == '\n')
        .count() + 1;
    int column = index - (before.lastIndexOf('\n') + 1);
    return line + ":" + column + " " + message;
  }

  // The source as the tree gives it back, with no comments or white space.
  private static String stripped(String text) {
    return text
      .replaceAll("<EOF>$", "")
      .replaceAll("/\\*.*?\\*/", "")
      .replaceAll("\\s+", "");
  }

  static Stream<Arguments> reportedCases() {
    List<Arguments> cases = new ArrayList<>();
    for (String operator : Arrays.asList(
      "=",
      "!=",
      "<>",
      "<",
      ">",
      "<=",
      ">=",
      "LIKE",
      "like"
    )) {
      cases.add(
        Arguments.of(
          "after " + operator,
          soql("Name " + operator + " ('a')"),
          false,
          "('a')"
        )
      );
    }
    cases.addAll(
      Arrays.asList(
        Arguments.of("a number", soql("NumberOfEmployees < (1)"), false, "(1)"),
        Arguments.of(
          "two values",
          soql("Name = ('a', 'b')"),
          false,
          "('a', 'b')"
        ),
        Arguments.of("a bind", soql("Name = (:x)"), false, "(:x)"),
        Arguments.of(
          "a comment before the list",
          soql("Name = /* c */ ('a')"),
          false,
          "('a')"
        ),
        Arguments.of(
          "a list holding a list",
          soql("Name = (('a'), 'b')"),
          false,
          "(('a'), 'b')"
        ),
        Arguments.of(
          "a list inside an IN list",
          soql("Name IN (('a'))"),
          false,
          "('a')"
        ),
        Arguments.of(
          "a list after a value in an IN list",
          soql("Name IN ('a', ('b'))"),
          false,
          "('b')"
        ),
        Arguments.of(
          "a list inside a NOT IN list",
          soql("Name NOT IN (('a'), 'b')"),
          false,
          "('a')"
        ),
        Arguments.of(
          "a comment between IN and a list holding a list",
          soql("Name IN /* c */ (('a'))"),
          false,
          "('a')"
        ),
        Arguments.of(
          "lists three deep after IN",
          soql("Name IN ((('a')))"),
          false,
          "(('a'))"
        ),
        Arguments.of(
          "lists three deep after =",
          soql("Name = ((('a')))"),
          false,
          "((('a')))"
        ),
        Arguments.of(
          "after a second condition",
          soql("Id != null AND Name = ('a')"),
          false,
          "('a')"
        ),
        Arguments.of(
          "inside a parenthesised condition",
          soql("(Name = ('a'))"),
          false,
          "('a')"
        ),
        Arguments.of(
          "a date function comparison",
          soql("CALENDAR_YEAR(CreatedDate) = (2020)"),
          false,
          "(2020)"
        ),
        Arguments.of(
          "a FORMULA comparison",
          soql("FORMULA('x') = ('a')"),
          false,
          "('a')"
        ),
        Arguments.of(
          "HAVING",
          inMethod(
            "AggregateResult[] r = [SELECT Name FROM Account GROUP BY Name HAVING COUNT(Id) > (1)];"
          ),
          false,
          "(1)"
        ),
        Arguments.of(
          "SOSL RETURNING WHERE",
          inMethod(
            "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account(Id WHERE Name = ('a'))];"
          ),
          false,
          "('a')"
        ),
        Arguments.of(
          "standalone query",
          "SELECT Id FROM Account WHERE Name = ('a') LIMIT 1",
          true,
          "('a')"
        )
      )
    );
    return cases.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("reportedCases")
  void testValueListIsReported(
    String name,
    String source,
    boolean standaloneQuery,
    String list
  ) {
    Parsed parsed = new Parsed(source, standaloneQuery);

    assertEquals(
      Collections.singletonList(errorAt(source, list, MESSAGE)),
      parsed.errorSummaries()
    );

    // Every token, including those after the reported list, is in the tree.
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  static Stream<Arguments> acceptedCases() {
    return Stream.of(
      Arguments.of("IN", soql("Name IN ('a', 'b')")),
      Arguments.of("in", soql("Name in ('a')")),
      Arguments.of("NOT IN", soql("Name NOT IN ('a')")),
      Arguments.of("INCLUDES", soql("Tags__c INCLUDES ('a;b', 'c')")),
      Arguments.of("EXCLUDES", soql("Tags__c EXCLUDES ('a')")),
      Arguments.of("a comment before the list", soql("Name IN /* c */ ('a')")),
      Arguments.of("a line break before the list", soql("Name IN\n('a')")),
      Arguments.of(
        "IN with a subquery",
        soql("Id IN (SELECT AccountId FROM Contact)")
      ),
      Arguments.of(
        "NOT IN with a subquery",
        soql("Id NOT IN (SELECT AccountId FROM Contact)")
      ),
      Arguments.of(
        "a list inside a subquery",
        soql("Id IN (SELECT AccountId FROM Contact WHERE Name IN ('a'))")
      ),
      Arguments.of("IN with a bind", soql("Name IN :names")),
      Arguments.of("= with a parenthesised bind", soql("Name = :(x)")),
      Arguments.of(
        "parenthesised conditions",
        soql("(Name = 'a') AND (Name IN ('b'))")
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("acceptedCases")
  void testValueListIsAccepted(String name, String source) {
    Parsed parsed = new Parsed(source, false);

    assertEquals(Collections.emptyList(), parsed.errorSummaries());
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  // name, condition, the text that starts at the reported parenthesis, message
  static Stream<Arguments> subqueryCases() {
    return Stream.of(
      Arguments.of("after =", "Id = " + SUBQUERY, SUBQUERY, SUBQUERY_MESSAGE),
      Arguments.of("after !=", "Id != " + SUBQUERY, SUBQUERY, SUBQUERY_MESSAGE),
      Arguments.of(
        "after LIKE",
        "Name LIKE " + SUBQUERY,
        SUBQUERY,
        SUBQUERY_MESSAGE
      ),
      Arguments.of(
        "after INCLUDES",
        "Tags__c INCLUDES " + SUBQUERY,
        SUBQUERY,
        SUBQUERY_MESSAGE
      ),
      Arguments.of(
        "after a comment",
        "Id = /* c */ " + SUBQUERY,
        SUBQUERY,
        SUBQUERY_MESSAGE
      ),
      Arguments.of(
        "inside an IN list",
        "Id IN (" + SUBQUERY + ")",
        SUBQUERY,
        SUBQUERY_MESSAGE
      ),
      Arguments.of(
        "after a value in an IN list",
        "Id IN ('a', " + SUBQUERY + ")",
        SUBQUERY,
        SUBQUERY_MESSAGE
      ),
      Arguments.of(
        "inside a rejected list",
        "Id = (" + SUBQUERY + ")",
        "(" + SUBQUERY + ")",
        MESSAGE
      ),
      Arguments.of(
        "two lists deep after IN",
        "Id IN ((" + SUBQUERY + "))",
        "(" + SUBQUERY + ")",
        MESSAGE
      ),
      Arguments.of(
        "a rejected list inside a subquery",
        "Id IN (SELECT AccountId FROM Contact WHERE Name = ('a'))",
        "('a')",
        MESSAGE
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("subqueryCases")
  void testSubqueryIsReportedOnce(
    String name,
    String condition,
    String text,
    String message
  ) {
    String source = soql(condition);
    Parsed parsed = new Parsed(source, false);

    assertEquals(
      Collections.singletonList(errorAt(source, text, message)),
      parsed.errorSummaries()
    );
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testTwoRejectedValueListsReportTwoErrors() {
    String source = soql("Name = ('a') AND Name LIKE ('b')");
    Parsed parsed = new Parsed(source, false);

    assertEquals(
      Arrays.asList(
        errorAt(source, "('a')", MESSAGE),
        errorAt(source, "('b')", MESSAGE)
      ),
      parsed.errorSummaries()
    );
  }

  // A LIKE escape is valid only directly after LIKE, so one inside a list is
  // reported for the escape as well as the list being reported.
  @Test
  void testLikeEscapeInRejectedListIsReportedAsWell() {
    String source = soql("Name LIKE ('a\\_b')");
    Parsed parsed = new Parsed(source, false);

    assertEquals(
      Arrays.asList(
        errorAt(source, "('a\\_b')", MESSAGE),
        errorAt(source, "'a\\_b'", "invalid string literal 'a\\_b'")
      ),
      parsed.errorSummaries()
    );
  }

  @Test
  void testRejectedValueListIsReadFromValueContext() {
    Parsed parsed = new Parsed(
      "SELECT Id FROM Account WHERE Name = ('a', 'b')",
      true
    );
    Collector collector = new Collector();
    ParseTreeWalker.DEFAULT.walk(collector, parsed.context);

    assertEquals(1, parsed.errors.size());
    assertEquals(3, collector.values.size());
    assertEquals(2, collector.values.get(0).valueList().value().size());
    assertEquals("'a'", collector.values.get(1).StringLiteral().getText());
    assertEquals("'b'", collector.values.get(2).StringLiteral().getText());
  }

  @Test
  void testDeclarationAfterRejectedValueListIsKept() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(soql("Name = ('a')"));
    List<ApexParser.ClassBodyDeclarationContext> body = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit()
      .typeDeclaration()
      .classDeclaration()
      .classBody()
      .classBodyDeclaration();

    assertEquals(1, pairAndCounter.getValue().getNumErrors());
    assertEquals(2, body.size());
    assertEquals("Integerafter=1;", body.get(1).getText());
  }
}
