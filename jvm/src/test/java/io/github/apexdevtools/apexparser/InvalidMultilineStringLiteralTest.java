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
import org.antlr.v4.runtime.Token;
import org.antlr.v4.runtime.tree.ParseTreeWalker;
import org.antlr.v4.runtime.tree.TerminalNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// A ''' multiline literal with a backslash the platform rejects is kept as one
// InvalidMultilineStringLiteral token and reported once by the parser (#211).
// As an Apex string that is an invalid string literal. As a SOQL or SOSL string
// value it is reported as any multiline literal is there. The platform results
// behind the cases are in that issue and in the pull request that closed it.
public class InvalidMultilineStringLiteralTest {

  private static final String BS = "\\";
  private static final String BAD = "'''\nab" + BS + "qc'''";
  private static final String TRUNCATED = "'''\nab" + BS + "u00'''";
  private static final String LIKE = "'''\nab" + BS + "_c'''";
  private static final String QUERY_MESSAGE =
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

    final List<String> invalid = new ArrayList<>();
    int fields = 0;

    @Override
    public void visitTerminal(TerminalNode node) {
      if (
        node.getSymbol().getType() == ApexLexer.InvalidMultilineStringLiteral
      ) {
        invalid.add(node.getText());
      }
    }

    @Override
    public void enterFieldDeclaration(ApexParser.FieldDeclarationContext ctx) {
      fields++;
    }
  }

  static class Parsed {

    final ParserRuleContext context;
    final List<String> errors;
    final Collector collector = new Collector();

    Parsed(String source) {
      Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
        createLexerAndParser(source);
      context = pairAndCounter.getKey().getParser().compilationUnit();
      ParseTreeWalker.DEFAULT.walk(collector, context);
      errors = pairAndCounter
        .getValue()
        .getErrors()
        .stream()
        .map(e -> e.line + ":" + e.column + " " + e.msg)
        .collect(Collectors.toList());
    }
  }

  private static String at(String source, String literal, String msg) {
    int index = source.indexOf(literal);
    String before = source.substring(0, index);
    int line =
      (int) before
        .chars()
        .filter(c -> c == '\n')
        .count() + 1;
    int column = index - (before.lastIndexOf('\n') + 1);
    return line + ":" + column + " " + msg;
  }

  private static String stripped(String text) {
    return text.replaceAll("<EOF>$", "").replaceAll("\\s+", "");
  }

  private static List<Token> lex(String source, int expectedErrors) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source);
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    if (expectedErrors >= 0) {
      assertEquals(expectedErrors, lc.getValue().getNumErrors());
    }
    return tokens.getTokens();
  }

  static Stream<Arguments> invalidLiterals() {
    return Stream.of(
      Arguments.of("unknown escape", BAD),
      Arguments.of("backslash before a digit", "'''\nab" + BS + "0c'''"),
      Arguments.of("truncated unicode escape", TRUNCATED),
      Arguments.of(
        "unicode escape with a bad digit",
        "'''\nab" + BS + "u00zzc'''"
      ),
      Arguments.of("LIKE escape underscore", LIKE),
      Arguments.of("LIKE escape percent", "'''\nab" + BS + "%c'''"),
      Arguments.of("CRLF after the opening quotes", "'''\r\nab" + BS + "qc'''"),
      Arguments.of(
        "invalid escape after valid ones",
        "'''\na" + BS + "nb" + BS + "sc" + BS + "qd'''"
      ),
      Arguments.of(
        "invalid escape on a later line",
        "'''\nab\ncd" + BS + "qe\n'''"
      ),
      Arguments.of("quote in the body", "'''\nit's " + BS + "q'''"),
      Arguments.of("two quotes in the body", "'''\na''b" + BS + "q'''"),
      Arguments.of(
        "backslash before a space and text",
        "'''\nhello " + BS + " x\nworld'''"
      ),
      Arguments.of(
        "invalid escape after a continuation",
        "'''\nhello " + BS + "\n" + BS + "q'''"
      )
    );
  }

  @ParameterizedTest(name = "Lexer: {0} is one InvalidMultilineStringLiteral")
  @MethodSource("invalidLiterals")
  void testLexerGivesOneInvalidToken(String name, String literal) {
    List<Token> tokens = lex(literal, 0);

    assertEquals(2, tokens.size());
    assertEquals(
      ApexLexer.InvalidMultilineStringLiteral,
      tokens.get(0).getType()
    );
    assertEquals(literal, tokens.get(0).getText());
  }

  static Stream<Arguments> validLiterals() {
    return Stream.of(
      Arguments.of("no escape", "'''\nabc'''"),
      Arguments.of("newline escape", "'''\nab" + BS + "nc'''"),
      Arguments.of("space escape", "'''\nab" + BS + "sc'''"),
      Arguments.of("unicode escape", "'''\nab" + BS + "u0041c'''"),
      Arguments.of("escaped backslash then q", "'''\nab" + BS + BS + "qc'''"),
      Arguments.of("escaped quote", "'''\nab" + BS + "'c'''"),
      Arguments.of("line continuation", "'''\nab" + BS + "\nc'''"),
      Arguments.of(
        "line continuation after spaces",
        "'''\nab" + BS + " \t\nc'''"
      ),
      Arguments.of("quote in the body", "'''\nit's'''")
    );
  }

  // The fallback rule matches the same span as MultilineStringLiteral for a
  // literal that rule takes, and the first declared wins.
  @ParameterizedTest(name = "Lexer: {0} stays a MultilineStringLiteral")
  @MethodSource("validLiterals")
  void testValidLiteralKeepsItsToken(String name, String literal) {
    List<Token> tokens = lex(literal, 0);

    assertEquals(2, tokens.size());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
    assertEquals(literal, tokens.get(0).getText());
  }

  @Test
  void testInvalidLiteralEndsAtItsOwnClosingQuotes() {
    List<Token> tokens = lex(BAD + " + '''\nok'''", 0);

    assertEquals(
      Arrays.asList(
        ApexLexer.InvalidMultilineStringLiteral,
        ApexLexer.ADD,
        ApexLexer.MultilineStringLiteral,
        Token.EOF
      ),
      tokens
        .stream()
        .filter(t -> t.getChannel() == Token.DEFAULT_CHANNEL)
        .map(Token::getType)
        .collect(Collectors.toList())
    );
    assertEquals(BAD, tokens.get(0).getText());
  }

  // A valid literal is not carried on to the closing quotes of a later one by
  // the fallback rule.
  @Test
  void testValidLiteralBeforeInvalidOneKeepsItsOwnSpan() {
    String valid = "'''\nok'''";
    List<Token> tokens = lex(valid + " + 'x" + BS + "q' + " + BAD, 0);

    assertEquals(
      Arrays.asList(
        ApexLexer.MultilineStringLiteral,
        ApexLexer.ADD,
        ApexLexer.InvalidStringLiteral,
        ApexLexer.ADD,
        ApexLexer.InvalidMultilineStringLiteral,
        Token.EOF
      ),
      tokens
        .stream()
        .filter(t -> t.getChannel() == Token.DEFAULT_CHANNEL)
        .map(Token::getType)
        .collect(Collectors.toList())
    );
    assertEquals(valid, tokens.get(0).getText());
  }

  static Stream<Arguments> notOneToken() {
    return Stream.of(
      Arguments.of(
        "no line break after the opening quotes",
        "'''ab" + BS + "qc'''"
      ),
      Arguments.of(
        "bare CR after the opening quotes",
        "'''\rab" + BS + "qc'''"
      ),
      Arguments.of("no closing quotes", "'''\nab" + BS + "qc")
    );
  }

  // The opening is the same as for MultilineStringLiteral, so these are still
  // not one token.
  @ParameterizedTest(
    name = "Lexer: {0} is not an InvalidMultilineStringLiteral"
  )
  @MethodSource("notOneToken")
  void testOtherSourcesAreNotTheToken(String name, String source) {
    for (Token token : lex(source, -1)) {
      assertTrue(token.getType() != ApexLexer.InvalidMultilineStringLiteral);
    }
  }

  static Stream<Arguments> apexCases() {
    return Stream.of(
      Arguments.of(
        "Apex field initializer",
        inClass("String value = " + BAD + ";"),
        BAD
      ),
      Arguments.of(
        "Apex field initializer, truncated unicode escape",
        inClass("String value = " + TRUNCATED + ";"),
        TRUNCATED
      ),
      Arguments.of(
        "Apex field initializer, LIKE escape",
        inClass("String value = " + LIKE + ";"),
        LIKE
      ),
      Arguments.of(
        "method argument",
        inMethod("System.debug(" + BAD + ");"),
        BAD
      ),
      Arguments.of(
        "switch when value",
        inMethod("switch on s { when " + BAD + " { } when else { } }"),
        BAD
      ),
      Arguments.of(
        "annotation value",
        inClass("@SuppressWarnings(" + BAD + ") void n() { }"),
        BAD
      ),
      Arguments.of("bind in a SOQL WHERE", soql("Name = :(" + BAD + ")"), BAD)
    );
  }

  @ParameterizedTest(
    name = "Invalid multiline literal is reported as an Apex string: {0}"
  )
  @MethodSource("apexCases")
  void testReportedAsApexString(String name, String source, String literal) {
    Parsed parsed = new Parsed(source);

    assertEquals(
      Collections.singletonList(
        at(source, literal, SyntaxErrorCounter.invalidStringMessage(literal))
      ),
      parsed.errors
    );
    assertEquals(Collections.singletonList(literal), parsed.collector.invalid);

    // Every token, including those after the literal, is in the tree.
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  static Stream<Arguments> queryCases() {
    List<Arguments> cases = new ArrayList<>(
      Arrays.asList(
        Arguments.of("WHERE =", soql("Name = " + BAD), BAD),
        Arguments.of("WHERE LIKE", soql("Name LIKE " + LIKE), LIKE),
        Arguments.of("WHERE IN list", soql("Name IN ('x', " + BAD + ")"), BAD),
        Arguments.of(
          "DISTANCE unit",
          soql("DISTANCE(Loc__c, GEOLOCATION(1, 2), " + BAD + ") < 10"),
          BAD
        ),
        Arguments.of(
          "FIND search string",
          inMethod(
            "List<List<SObject>> r = [FIND " +
              BAD +
              " IN ALL FIELDS RETURNING Account];"
          ),
          BAD
        ),
        Arguments.of("FORMULA argument", soql("FORMULA(" + BAD + ") = 1"), BAD),
        Arguments.of(
          "SOSL RETURNING WHERE",
          sosl("Account(Id WHERE Name = " + BAD + ")"),
          BAD
        ),
        Arguments.of(
          "SOSL WITH NETWORK IN",
          sosl("Account WITH NETWORK IN ('a', " + BAD + ")"),
          BAD
        )
      )
    );
    for (String option : Arrays.asList(
      "DIVISION",
      "NETWORK",
      "PRICEBOOKID",
      "METADATA"
    )) {
      cases.add(
        Arguments.of(
          "SOSL WITH " + option,
          sosl("Account WITH " + option + " = " + BAD),
          BAD
        )
      );
    }
    return cases.stream();
  }

  // A multiline literal is rejected at these positions whatever it holds, so
  // the literal is reported once, as a multiline literal, and not for its
  // escape.
  @ParameterizedTest(
    name = "Invalid multiline literal is reported as a query value: {0}"
  )
  @MethodSource("queryCases")
  void testReportedAsQueryValue(String name, String source, String literal) {
    Parsed parsed = new Parsed(source);

    assertEquals(
      Collections.singletonList(at(source, literal, QUERY_MESSAGE)),
      parsed.errors
    );
    assertEquals(Collections.singletonList(literal), parsed.collector.invalid);
    assertEquals(stripped(source), stripped(parsed.context.getText()));
  }

  @Test
  void testDeclarationAfterInvalidMultilineLiteralIsKept() {
    // The class from #211.
    String source =
      "public class C {\n  String s = '''\nab" +
      BS +
      "qc''';\n  Integer after = 1;\n}";
    Parsed parsed = new Parsed(source);

    assertEquals(
      Collections.singletonList(
        "2:13 " + SyntaxErrorCounter.invalidStringMessage(BAD)
      ),
      parsed.errors
    );
    assertEquals(Collections.singletonList(BAD), parsed.collector.invalid);
    assertEquals(2, parsed.collector.fields);
  }

  @Test
  void testTwoInvalidMultilineLiteralsAreReportedSeparately() {
    String second = "'''\ncd" + BS + "0'''";
    String source = inClass(
      "String a = " + BAD + ";\n  String b = " + second + ";"
    );
    Parsed parsed = new Parsed(source);

    assertEquals(
      Arrays.asList(
        at(source, BAD, SyntaxErrorCounter.invalidStringMessage(BAD)),
        at(source, second, SyntaxErrorCounter.invalidStringMessage(second))
      ),
      parsed.errors
    );
    assertEquals(Arrays.asList(BAD, second), parsed.collector.invalid);
    assertEquals(3, parsed.collector.fields);
  }
}
