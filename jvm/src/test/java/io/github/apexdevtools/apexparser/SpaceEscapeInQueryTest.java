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

// The space escape is valid in an Apex string, so the lexer takes it in a
// StringLiteral. The platform rejects it where it checks the escapes of a SOQL
// or SOSL string value, so the parser reports it at those positions (#183).
// The platform results behind each case are recorded in that issue and in the
// pull request that closed it.
public class SpaceEscapeInQueryTest {

  private static final String LOWER = "'a\\sb'";
  private static final String UPPER = "'a\\Sb'";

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

  // name, source, standalone query, the literal that is reported
  static Stream<Arguments> reported() {
    return Stream.of(
      Arguments.of("WHERE =", soql("Name = " + LOWER), false, LOWER),
      Arguments.of(
        "WHERE =, upper case",
        soql("Name = " + UPPER),
        false,
        UPPER
      ),
      Arguments.of("WHERE !=", soql("Name != " + LOWER), false, LOWER),
      Arguments.of(
        "WHERE IN list",
        soql("Name IN ('x', " + LOWER + ")"),
        false,
        LOWER
      ),
      Arguments.of("WHERE LIKE", soql("Name LIKE " + LOWER), false, LOWER),
      Arguments.of(
        "WHERE LIKE, upper case",
        soql("Name LIKE " + UPPER),
        false,
        UPPER
      ),
      Arguments.of(
        "HAVING",
        inMethod(
          "List<AggregateResult> a = [SELECT Name FROM Account GROUP BY Name HAVING Name = " +
            LOWER +
            "];"
        ),
        false,
        LOWER
      ),
      Arguments.of(
        "standalone query WHERE =",
        "SELECT Id FROM Account WHERE Name = " + LOWER,
        true,
        LOWER
      ),
      Arguments.of(
        "SOSL RETURNING WHERE =",
        sosl("Account(Id WHERE Name = " + LOWER + ")"),
        false,
        LOWER
      ),
      Arguments.of(
        "SOSL RETURNING WHERE LIKE",
        sosl("Account(Id WHERE Name LIKE " + LOWER + ")"),
        false,
        LOWER
      ),
      Arguments.of("FORMULA", soql("FORMULA(" + LOWER + ") = 1"), false, LOWER),
      Arguments.of(
        "SET OPTIONS DATASPACE",
        "SELECT Id FROM Account SET OPTIONS (dataspace = " +
          LOWER +
          ", honorEmptyStrings = true)",
        true,
        LOWER
      ),
      Arguments.of(
        "SOSL WITH DIVISION",
        sosl("Account WITH DIVISION = " + LOWER),
        false,
        LOWER
      ),
      Arguments.of(
        "SOSL WITH PRICEBOOKID",
        sosl("Product2 WITH PRICEBOOKID = " + LOWER),
        false,
        LOWER
      ),
      // The other string tokens a query value can be.
      Arguments.of(
        "LIKE pattern with a LIKE escape too",
        soql("Name LIKE 'a\\s\\_b'"),
        false,
        "'a\\s\\_b'"
      ),
      Arguments.of(
        "WHERE = with a line break too",
        soql("Name = 'a\\s\nb'"),
        false,
        "'a\\s\nb'"
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("reported")
  void testSpaceEscapeIsReported(
    String name,
    String source,
    boolean standaloneQuery,
    String literal
  ) {
    Parsed parsed = new Parsed(source, standaloneQuery);

    assertEquals(1, parsed.errors.size());
    int[] position = positionOf(source, source.indexOf(literal));
    assertEquals(position[0], parsed.errors.get(0).line);
    assertEquals(position[1], parsed.errors.get(0).column);
    assertEquals(
      SyntaxErrorCounter.invalidStringMessage(literal),
      parsed.errors.get(0).msg
    );

    // Every token, including those after the literal, is in the tree.
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  static Stream<Arguments> accepted() {
    return Stream.of(
      Arguments.of(
        "Apex field initializer",
        inClass("String value = " + LOWER + ";")
      ),
      Arguments.of(
        "switch when value",
        inMethod("switch on s { when " + LOWER + " { } when else { } }")
      ),
      Arguments.of("bind in a SOQL WHERE", soql("Name = :(" + LOWER + ")")),
      // An escaped backslash followed by the letter s is not the space escape.
      Arguments.of("escaped backslash then s", soql("Name = 'a\\\\sb'")),
      Arguments.of(
        "escaped backslash then s in a LIKE",
        soql("Name LIKE 'a\\\\sb'")
      ),
      // The platform does no escape checking at these four positions.
      Arguments.of(
        "DISTANCE unit",
        soql("DISTANCE(Loc__c, GEOLOCATION(1, 2), " + LOWER + ") < 10")
      ),
      Arguments.of(
        "SOSL WITH METADATA",
        sosl("Account WITH METADATA = " + LOWER)
      ),
      Arguments.of(
        "SOSL WITH NETWORK =",
        sosl("Account WITH NETWORK = " + LOWER)
      ),
      Arguments.of(
        "SOSL WITH NETWORK IN",
        sosl("Account WITH NETWORK IN ('a', " + LOWER + ")")
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("accepted")
  void testSpaceEscapeIsAccepted(String name, String source) {
    Parsed parsed = new Parsed(source, false);

    assertEquals(Collections.emptyList(), parsed.errors);
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testReportedValueIsStillAStringLiteral() {
    Parsed parsed = new Parsed(soql("Name = " + LOWER), false);

    assertEquals(1, parsed.collector.values.size());
    ApexParser.ValueContext value = parsed.collector.values.get(0);
    assertEquals(LOWER, value.StringLiteral().getText());
    assertNull(value.InvalidStringLiteral());
  }

  @Test
  void testTwoQueryValuesWithSpaceEscapeReportTwoErrors() {
    String source = soql("Name = " + LOWER + " OR Name LIKE " + UPPER);
    Parsed parsed = new Parsed(source, false);

    assertEquals(2, parsed.errors.size());
    int[] first = positionOf(source, source.indexOf(LOWER));
    int[] second = positionOf(source, source.indexOf(UPPER));
    assertEquals(first[0], parsed.errors.get(0).line);
    assertEquals(first[1], parsed.errors.get(0).column);
    assertEquals(second[0], parsed.errors.get(1).line);
    assertEquals(second[1], parsed.errors.get(1).column);
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testApexStringAlongsideQueryValueIsNotReported() {
    String source = inMethod(
      "String s = " +
        UPPER +
        "; List<Account> a = [SELECT Id FROM Account WHERE Name = " +
        LOWER +
        "];"
    );
    Parsed parsed = new Parsed(source, false);

    assertEquals(1, parsed.errors.size());
    int[] position = positionOf(source, source.indexOf(LOWER));
    assertEquals(position[0], parsed.errors.get(0).line);
    assertEquals(position[1], parsed.errors.get(0).column);
  }

  @Test
  void testDeclarationAfterReportedQueryIsKept() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(
        inClass(
          "List<Account> a = [SELECT Id FROM Account WHERE Name = " +
            LOWER +
            "];"
        )
      );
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
      Arrays.asList(
        "List<Account>a=[SELECTIdFROMAccountWHEREName='a\\sb'];",
        "Integerafter=1;"
      ),
      body
    );
  }
}
