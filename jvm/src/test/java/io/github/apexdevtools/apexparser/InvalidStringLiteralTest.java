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
import org.antlr.v4.runtime.ParserRuleContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// An invalid string literal is kept in the tree as an InvalidStringLiteral
// token and reported once as a syntax error by the parser (#184).
public class InvalidStringLiteralTest {

  private static final String BAD = "'\\q'";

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
          "SOQL DISTANCE unit",
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE DISTANCE(Loc__c, GEOLOCATION(1, 2), " +
              BAD +
              ") < 10];"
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
        ),
        Arguments.of(
          "SOSL WITH NETWORK IN",
          inMethod(
            "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH NETWORK IN ('a', " +
              BAD +
              ")];"
          ),
          false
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

  // #182: SOQL accepts \_ and \% (LIKE wildcard escapes); Apex strings do not.

  static Stream<Arguments> soqlLikeEscapeCases() {
    List<Arguments> cases = new ArrayList<>();
    for (String lit : new String[] { "'a\\_b'", "'a\\%b'" }) {
      cases.add(
        Arguments.of(
          "inline WHERE LIKE " + lit,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE " +
              lit +
              " LIMIT 1];"
          ),
          false
        )
      );
      cases.add(
        Arguments.of(
          "inline WHERE = " + lit,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE Name = " +
              lit +
              "];"
          ),
          false
        )
      );
      cases.add(
        Arguments.of(
          "inline WHERE IN list " + lit,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE Name IN ('x', " +
              lit +
              ")];"
          ),
          false
        )
      );
      cases.add(
        Arguments.of(
          "inline subquery WHERE " + lit,
          inMethod(
            "List<Account> a = [SELECT Id, (SELECT Id FROM Contacts WHERE Name LIKE " +
              lit +
              ") FROM Account];"
          ),
          false
        )
      );
      cases.add(
        Arguments.of(
          "inline FORMULA " + lit,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE FORMULA(" +
              lit +
              ") = 1];"
          ),
          false
        )
      );
      cases.add(
        Arguments.of(
          "inline DISTANCE unit " + lit,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE DISTANCE(Loc__c, GEOLOCATION(1, 2), " +
              lit +
              ") < 10];"
          ),
          false
        )
      );
      cases.add(
        Arguments.of(
          "standalone WHERE LIKE " + lit,
          "SELECT Id FROM Account WHERE Name LIKE " + lit,
          true
        )
      );
      cases.add(
        Arguments.of(
          "standalone DATASPACE " + lit,
          "SELECT Id FROM Account SET OPTIONS (dataspace = " + lit + ")",
          true
        )
      );
    }
    return cases.stream();
  }

  private static ParserRuleContext parse(
    LexerAndParser pair,
    boolean standaloneQuery
  ) {
    ApexParser parser = pair.getParser();
    return standaloneQuery ? parser.query() : parser.compilationUnit();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("soqlLikeEscapeCases")
  void testSoqlLikeEscapeIsNotReported(
    String name,
    String source,
    boolean standaloneQuery
  ) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ParserRuleContext context = parse(pairAndCounter.getKey(), standaloneQuery);
    assertEquals(0, pairAndCounter.getValue().getErrors().size());
    assertEquals(stripped(source), stripped(context.getText()));
  }

  @Test
  void testSoqlLikeEscapeAlongsideValidEscapesIsNotReported() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(
        inMethod(
          "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\\n\\u0041\\'\\_\\%'];"
        )
      );
    parse(pairAndCounter.getKey(), false);
    assertEquals(0, pairAndCounter.getValue().getErrors().size());
  }

  static Stream<Arguments> likeEscapeReportedCases() {
    List<Arguments> cases = new ArrayList<>();
    for (String lit : new String[] { "'a\\_b'", "'a\\%b'" }) {
      cases.add(
        Arguments.of(
          "Apex field " + lit,
          inClass("String s = " + lit + ";"),
          lit,
          false
        )
      );
      cases.add(
        Arguments.of(
          "Apex bind inside SOQL " + lit,
          inMethod(
            "List<Account> a = [SELECT Id FROM Account WHERE Name = :(" +
              lit +
              ")];"
          ),
          lit,
          false
        )
      );
      cases.add(
        Arguments.of(
          "SOSL WITH DIVISION " + lit,
          inMethod(
            "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH DIVISION = " +
              lit +
              "];"
          ),
          lit,
          false
        )
      );
    }
    cases.add(
      Arguments.of(
        "mixed escape in inline SOQL",
        inMethod(
          "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\\q\\_b'];"
        ),
        "'a\\q\\_b'",
        false
      )
    );
    cases.add(
      Arguments.of(
        "short unicode escape in inline SOQL",
        inMethod(
          "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\\_\\u00'];"
        ),
        "'a\\_\\u00'",
        false
      )
    );
    cases.add(
      Arguments.of(
        "mixed escape in standalone SOQL",
        "SELECT Id FROM Account WHERE Name LIKE 'a\\%\\q'",
        "'a\\%\\q'",
        true
      )
    );
    return cases.stream();
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("likeEscapeReportedCases")
  void testInvalidEscapeIsReportedOnce(
    String name,
    String source,
    String lit,
    boolean standaloneQuery
  ) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    parse(pairAndCounter.getKey(), standaloneQuery);
    List<SyntaxErrorCounter.SyntaxError> errors = pairAndCounter
      .getValue()
      .getErrors();
    assertEquals(1, errors.size());
    int[] position = positionOf(source, source.indexOf(lit));
    assertEquals(position[0], errors.get(0).line);
    assertEquals(position[1], errors.get(0).column);
    assertTrue(errors.get(0).msg.contains(lit));
  }
}
