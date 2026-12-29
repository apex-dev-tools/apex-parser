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
import static io.github.apexdevtools.apexparser.SyntaxErrorCounter.createParser;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.apexdevtools.apexparser.ApexParserFactory.LexerAndParser;
import java.util.ArrayList;
import java.util.Arrays;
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

// An invalid string literal is kept in the tree as an InvalidStringLiteral
// token and reported once as a syntax error by the parser (#184). The
// exception is the four query positions where the platform does no escape
// checking when it compiles, where the token is accepted with no error (#193).
public class InvalidStringLiteralTest {

  private static final String BAD = "'\\q'";
  private static final String TRUNCATED = "'m\\u00'";

  private static String inClass(String body) {
    return "public class T {\n  " + body + "\n  Integer after = 1;\n}";
  }

  private static String inMethod(String statement) {
    return inClass("void m() { " + statement + " }");
  }

  static Stream<Arguments> cases() {
    List<Arguments> cases = new ArrayList<>(
      Arrays.asList(
        Arguments.of(
          "Apex field initializer",
          inClass("String value = " + BAD + ";"),
          false
        ),
        Arguments.of(
          "switch when label",
          inMethod("switch on s { when " + BAD + " { } when else { } }"),
          false
        ),
        Arguments.of(
          "SOQL WHERE value",
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE Name = " +
              BAD +
              "];"
          ),
          false
        ),
        Arguments.of(
          "SOQL FORMULA",
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE FORMULA(" +
              BAD +
              ") = 1];"
          ),
          false
        ),
        Arguments.of(
          "SOQL SET OPTIONS DATASPACE",
          "SELECT Id FROM Account SET OPTIONS (dataspace = " +
            BAD +
            ", honorEmptyStrings = true)",
          true
        )
      )
    );
    for (String option : new String[] { "DIVISION", "PRICEBOOKID" }) {
      cases.add(
        Arguments.of(
          "SOSL WITH " + option,
          inMethod(
            "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH " +
              option +
              " = " +
              BAD +
              "];"
          ),
          false
        )
      );
    }
    return cases.stream();
  }

  private static String distance(String unit) {
    return "DISTANCE(Loc__c, GEOLOCATION(1, 2), " + unit + ")";
  }

  private static String sosl(String with) {
    return inMethod(
      "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH " +
        with +
        "];"
    );
  }

  // The platform takes the string as written at these positions and compiles
  // the query, so the grammar reports nothing. The results are recorded in #193.
  static Stream<Arguments> uncheckedCases() {
    List<Arguments> cases = new ArrayList<>();
    for (String literal : new String[] { BAD, TRUNCATED }) {
      String kind = literal.equals(BAD)
        ? ", invalid escape"
        : ", truncated unicode escape";
      cases.add(
        Arguments.of(
          "SOQL DISTANCE unit in WHERE" + kind,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE " +
              distance(literal) +
              " < 10];"
          ),
          literal
        )
      );
      cases.add(
        Arguments.of(
          "SOQL DISTANCE unit in the SELECT list" + kind,
          inMethod(
            "List<Account> a = [SELECT Id, " +
              distance(literal) +
              " d FROM Account];"
          ),
          literal
        )
      );
      cases.add(
        Arguments.of(
          "SOQL DISTANCE unit in ORDER BY" + kind,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account ORDER BY " +
              distance(literal) +
              "];"
          ),
          literal
        )
      );
      cases.add(
        Arguments.of(
          "SOSL WITH METADATA" + kind,
          sosl("METADATA = " + literal),
          literal
        )
      );
      cases.add(
        Arguments.of(
          "SOSL WITH NETWORK =" + kind,
          sosl("NETWORK = " + literal),
          literal
        )
      );
      cases.add(
        Arguments.of(
          "SOSL WITH NETWORK IN" + kind,
          sosl("NETWORK IN ('a', " + literal + ")"),
          literal
        )
      );
    }
    return cases.stream();
  }

  static class InvalidStringCollector extends ApexParserBaseListener {

    final List<String> invalidStrings = new ArrayList<>();

    @Override
    public void visitTerminal(TerminalNode node) {
      if (node.getSymbol().getType() == ApexLexer.InvalidStringLiteral) {
        invalidStrings.add(node.getText());
      }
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

  @ParameterizedTest(name = "{0}")
  @MethodSource("cases")
  void testInvalidStringLiteralIsReported(
    String name,
    String source,
    boolean standaloneQuery
  ) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ApexParser parser = pairAndCounter.getKey().getParser();
    ParserRuleContext context = standaloneQuery
      ? parser.query()
      : parser.compilationUnit();
    List<SyntaxErrorCounter.SyntaxError> errors = pairAndCounter
      .getValue()
      .getErrors();

    assertEquals(1, errors.size());
    int[] position = positionOf(source, source.indexOf(BAD));
    assertEquals(position[0], errors.get(0).line);
    assertEquals(position[1], errors.get(0).column);
    assertTrue(errors.get(0).msg.contains(BAD));

    // Every token, including those after the bad literal, is in the tree.
    assertEquals(stripped(source), stripped(context.getText()));
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("uncheckedCases")
  void testInvalidStringLiteralIsNotReported(
    String name,
    String source,
    String literal
  ) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ParserRuleContext context = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit();

    assertEquals(0, pairAndCounter.getValue().getNumErrors());

    // The token keeps its type, so a consumer can still flag it.
    InvalidStringCollector collector = new InvalidStringCollector();
    ParseTreeWalker.DEFAULT.walk(collector, context);
    assertEquals(Arrays.asList(literal), collector.invalidStrings);

    assertEquals(stripped(source), stripped(context.getText()));
  }

  @Test
  void testUncheckedPositionDoesNotHideInvalidLiteralElsewhere() {
    String source = inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE " +
        distance(TRUNCATED) +
        " < 10 AND Name = " +
        BAD +
        "];"
    );
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    pairAndCounter.getKey().getParser().compilationUnit();
    List<SyntaxErrorCounter.SyntaxError> errors = pairAndCounter
      .getValue()
      .getErrors();

    assertEquals(1, errors.size());
    int[] position = positionOf(source, source.indexOf(BAD));
    assertEquals(position[0], errors.get(0).line);
    assertEquals(position[1], errors.get(0).column);
  }

  @Test
  void testDeclarationAfterInvalidLiteralIsKept() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(inClass("String value = " + BAD + ";"));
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
    assertEquals(Arrays.asList("Stringvalue='\\q';", "Integerafter=1;"), body);
  }

  @Test
  void testTwoInvalidLiteralsReportTwoErrors() {
    String source =
      "public class T {\n  String a = '\\q';\n  String b = 'x\\u00';\n  Integer after = 1;\n}";
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ParserRuleContext context = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit();
    List<SyntaxErrorCounter.SyntaxError> errors = pairAndCounter
      .getValue()
      .getErrors();

    assertEquals(2, errors.size());
    int[] first = positionOf(source, source.indexOf("'\\q'"));
    int[] second = positionOf(source, source.indexOf("'x\\u00'"));
    assertEquals(first[0], errors.get(0).line);
    assertEquals(first[1], errors.get(0).column);
    assertEquals(second[0], errors.get(1).line);
    assertEquals(second[1], errors.get(1).column);
    assertEquals(stripped(source), stripped(context.getText()));
  }

  @Test
  void testParserOnlyListenerSeesInvalidLiteralError() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      inClass("String value = " + BAD + ";")
    );
    parserAndCounter.getKey().compilationUnit();
    assertEquals(1, parserAndCounter.getValue().getNumErrors());
  }

  // An InvalidStringLiteral can hold a raw CR or LF as well as its bad escape,
  // so a quoted string always forms a token (#210). As an Apex string the
  // platform reports the line break. As a query string value, where a line
  // break is allowed, it reports the escape, and the positions it does not
  // check compile. The platform results behind each case are recorded in that
  // issue.

  private static final String LINE_BREAK_MESSAGE =
    "line breaks are not allowed in string literals";
  private static final String BAD_LF = "'a\\q\nb'";
  private static final String BACKSLASH_LF = "'a\\\nb'";
  private static final String LIKE_BAD_LF = "'a\\_\\q\nb'";
  private static final String TRUNCATED_LF = "'a\\u00\nb'";
  // A LikeEscapeStringLiteral, which Apex reports in the same way.
  private static final String LIKE_LF = "'a\\_\nb'";

  private static String soql(String where) {
    return inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE " + where + "];"
    );
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "'a\\q\nb'", // Invalid escape then LF.
      "'a\\q\rb'", // Invalid escape then bare CR.
      "'a\\q\r\nb'", // Invalid escape then CRLF.
      "'a\nb\\q'", // LF then invalid escape.
      "'a\\\nb'", // Backslash before LF.
      "'a\\\rb'", // Backslash before bare CR.
      "'a\\\r\nb'", // Backslash before CRLF.
      "'a\\ \nb'", // Backslash and a space before LF.
      "'a\\u00\nb'", // Truncated unicode escape then LF.
      "'a\\_\\q\nb'", // LIKE escape, invalid escape and LF.
    }
  )
  void testLexerTakesLineBreakInInvalidStringLiteral(String literal) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(literal);
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();

    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(2, tokens.size());
    assertEquals(ApexLexer.InvalidStringLiteral, tokens.get(0).getType());
    assertEquals(literal, tokens.get(0).getText());
  }

  static Stream<Arguments> lineBreakCases() {
    return Stream.of(
      Arguments.of(
        "Apex field initializer",
        inClass("String value = " + BAD_LF + ";"),
        BAD_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "Apex field initializer, backslash before LF",
        inClass("String value = " + BACKSLASH_LF + ";"),
        BACKSLASH_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "Apex field initializer, truncated unicode escape",
        inClass("String value = " + TRUNCATED_LF + ";"),
        TRUNCATED_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "Apex field initializer, LIKE escape",
        inClass("String value = " + LIKE_LF + ";"),
        LIKE_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "switch when value",
        inMethod("switch on s { when " + BAD_LF + " { } when else { } }"),
        BAD_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "switch when value, LIKE escape",
        inMethod("switch on s { when " + LIKE_LF + " { } when else { } }"),
        LIKE_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "bind in a SOQL WHERE",
        soql("Name = :(" + BAD_LF + ")"),
        BAD_LF,
        LINE_BREAK_MESSAGE
      ),
      Arguments.of(
        "SOQL WHERE =",
        soql("Name = " + BAD_LF),
        BAD_LF,
        SyntaxErrorCounter.invalidStringMessage(BAD_LF)
      ),
      Arguments.of(
        "SOQL WHERE =, backslash before LF",
        soql("Name = " + BACKSLASH_LF),
        BACKSLASH_LF,
        SyntaxErrorCounter.invalidStringMessage(BACKSLASH_LF)
      ),
      Arguments.of(
        "SOQL WHERE =, truncated unicode escape",
        soql("Name = " + TRUNCATED_LF),
        TRUNCATED_LF,
        SyntaxErrorCounter.invalidStringMessage(TRUNCATED_LF)
      ),
      Arguments.of(
        "SOSL WITH DIVISION",
        sosl("DIVISION = " + BAD_LF),
        BAD_LF,
        SyntaxErrorCounter.invalidStringMessage(BAD_LF)
      ),
      Arguments.of(
        "SOQL WHERE LIKE",
        soql("Name LIKE " + LIKE_BAD_LF),
        LIKE_BAD_LF,
        SyntaxErrorCounter.invalidStringMessage(LIKE_BAD_LF)
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("lineBreakCases")
  void testInvalidStringLiteralWithLineBreakIsReported(
    String name,
    String source,
    String literal,
    String message
  ) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ParserRuleContext context = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit();
    List<SyntaxErrorCounter.SyntaxError> errors = pairAndCounter
      .getValue()
      .getErrors();

    assertEquals(1, errors.size());
    int[] position = positionOf(source, source.indexOf(literal));
    assertEquals(position[0], errors.get(0).line);
    assertEquals(position[1], errors.get(0).column);
    assertEquals(message, errors.get(0).msg);

    // Every token, including those after the bad literal, is in the tree.
    assertEquals(stripped(source), stripped(context.getText()));
  }

  static Stream<Arguments> uncheckedLineBreakCases() {
    return Stream.of(
      Arguments.of(
        "SOQL DISTANCE unit",
        soql(distance("'m\\q\ni'") + " < 10"),
        "'m\\q\ni'"
      ),
      Arguments.of(
        "SOQL DISTANCE unit, backslash before LF",
        soql(distance("'m\\\ni'") + " < 10"),
        "'m\\\ni'"
      ),
      Arguments.of(
        "SOQL DISTANCE unit, truncated unicode escape",
        soql(distance("'m\\u00\ni'") + " < 10"),
        "'m\\u00\ni'"
      ),
      Arguments.of(
        "SOSL WITH METADATA",
        sosl("METADATA = 'LAB\\q\nELS'"),
        "'LAB\\q\nELS'"
      ),
      Arguments.of("SOSL WITH NETWORK =", sosl("NETWORK = " + BAD_LF), BAD_LF),
      Arguments.of(
        "SOSL WITH NETWORK IN",
        sosl("NETWORK IN ('a', " + BAD_LF + ")"),
        BAD_LF
      )
    );
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("uncheckedLineBreakCases")
  void testInvalidStringLiteralWithLineBreakIsNotReported(
    String name,
    String source,
    String literal
  ) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ParserRuleContext context = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit();

    assertEquals(0, pairAndCounter.getValue().getNumErrors());

    InvalidStringCollector collector = new InvalidStringCollector();
    ParseTreeWalker.DEFAULT.walk(collector, context);
    assertEquals(Arrays.asList(literal), collector.invalidStrings);
  }

  @Test
  void testDeclarationAfterInvalidLiteralWithLineBreakIsKept() {
    String source =
      "public class C {\n  String s = 'a\\q\nb';\n  Integer after = 1;\n}";
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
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
    List<SyntaxErrorCounter.SyntaxError> errors = pairAndCounter
      .getValue()
      .getErrors();

    assertEquals(1, errors.size());
    assertEquals(2, errors.get(0).line);
    assertEquals(13, errors.get(0).column);
    assertEquals(LINE_BREAK_MESSAGE, errors.get(0).msg);
    assertEquals(Arrays.asList("Strings='a\\q\nb';", "Integerafter=1;"), body);
  }
}
