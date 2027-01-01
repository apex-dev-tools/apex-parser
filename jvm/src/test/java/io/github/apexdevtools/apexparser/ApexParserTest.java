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
import static org.junit.jupiter.api.Assertions.*;

import io.github.apexdevtools.apexparser.ApexParserFactory.LexerAndParser;
import java.util.List;
import java.util.Map;
import org.antlr.v4.runtime.Token;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class ApexParserTest {

  @Test
  void testBooleanLiteral() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "true"
    );

    ApexParser.LiteralContext context = parserAndCounter.getKey().literal();
    assertNotNull(context);
    assertEquals("true", context.BooleanLiteral().getText());
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @ParameterizedTest
  @ValueSource(strings = { "'test\\x'", "'\\u00'", "'\\u00GG'" })
  void testInvalidStringLiteralIsReportedAndPreservesSurroundingParseTree(
    String literal
  ) {
    String source =
      "public class T { String value = " + literal + "; Integer after = 1; }";
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      source
    );

    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();

    assertNotNull(context);
    assertEquals(1, parserAndCounter.getValue().getNumErrors());
    SyntaxErrorCounter.SyntaxError error = parserAndCounter
      .getValue()
      .getErrors()
      .get(0);
    assertEquals(1, error.line);
    assertEquals(source.indexOf(literal), error.column);
    assertEquals("invalid string literal " + literal, error.msg);
    assertTrue(context.getText().contains("Integerafter=1;"));
  }

  @Test
  void testExpression() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "a * 5"
    );
    ApexParser.ExpressionContext context = parserAndCounter
      .getKey()
      .expression();
    assertTrue(context instanceof ApexParser.Arth1ExpressionContext);
    assertEquals(
      2,
      ((ApexParser.Arth1ExpressionContext) context).expression().size()
    );
  }

  @Test
  void testCoalesceExpression() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "a ?? 5"
    );
    ApexParser.ExpressionContext context = parserAndCounter
      .getKey()
      .expression();
    assertTrue(context instanceof ApexParser.CoalExpressionContext);
    assertEquals(
      2,
      ((ApexParser.CoalExpressionContext) context).expression().size()
    );
  }

  @Test
  void testCoalescePrecedence() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "top ?? 100 - bottom ?? 0"
    );
    ApexParser.ExpressionContext context = parserAndCounter
      .getKey()
      .expression();
    assertTrue(context instanceof ApexParser.CoalExpressionContext);

    List<ApexParser.ExpressionContext> outer = (
      (ApexParser.CoalExpressionContext) context
    ).expression();
    assertEquals(2, outer.size());

    assertTrue(outer.get(0) instanceof ApexParser.CoalExpressionContext);
    List<ApexParser.ExpressionContext> inner = (
      (ApexParser.CoalExpressionContext) outer.get(0)
    ).expression();
    assertEquals(2, inner.size());

    assertTrue(inner.get(0) instanceof ApexParser.PrimaryExpressionContext);
    assertTrue(inner.get(1) instanceof ApexParser.Arth2ExpressionContext);

    assertTrue(outer.get(1) instanceof ApexParser.PrimaryExpressionContext);
  }

  @Test
  void testCoalescePrecedenceBoolean() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "a ?? false || b ?? false"
    );
    ApexParser.ExpressionContext context = parserAndCounter
      .getKey()
      .expression();
    assertTrue(context instanceof ApexParser.CoalExpressionContext);

    List<ApexParser.ExpressionContext> outer = (
      (ApexParser.CoalExpressionContext) context
    ).expression();
    assertEquals(2, outer.size());

    assertTrue(outer.get(0) instanceof ApexParser.CoalExpressionContext);
    List<ApexParser.ExpressionContext> inner = (
      (ApexParser.CoalExpressionContext) outer.get(0)
    ).expression();
    assertEquals(2, inner.size());

    assertTrue(inner.get(0) instanceof ApexParser.PrimaryExpressionContext);
    assertTrue(inner.get(1) instanceof ApexParser.LogOrExpressionContext);

    assertTrue(outer.get(1) instanceof ApexParser.PrimaryExpressionContext);
  }

  @Test
  void testClass() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello {}"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "Integer[][] a = new Integer[][]{};",
      "Integer[][] a = new Integer[][]{ new Integer[]{1} };",
      "Integer[][][] a = new Integer[][][]{};",
    }
  )
  void testNestedArrayInitializer(String declaration) {
    String source =
      "public class A { " + declaration + " void m() { " + declaration + " } }";
    Map.Entry<ApexParser, SyntaxErrorCounter> pair = createParser(source);
    pair.getKey().compilationUnit();
    assertEquals(0, pair.getValue().getNumErrors());
  }

  @Test
  void testEmptyDimensionAfterSizedArray() {
    Map.Entry<ApexParser, SyntaxErrorCounter> pair = createParser(
      "public class A { Integer[][] a = new Integer[2][]; }"
    );
    pair.getKey().compilationUnit();
    assertTrue(pair.getValue().getNumErrors() > 0);
  }

  @Test
  void testCaseInsensitivity() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "Public CLASS Hello {}"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testClassWithError() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello {"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(1, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testClassWithSOQL() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello {\n" +
        "        public void func() {\n" +
        "            List<Account> accounts = [Select Id from Accounts];\n" +
        "        }\n" +
        "    }"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testTrigger() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "trigger test on Account (before update, after update) {}"
    );
    ApexParser.TriggerUnitContext context = parserAndCounter
      .getKey()
      .triggerUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testSemiAllowedAsWhileBody() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "while (x++ < 10 && !(y-- < 0));"
    );
    ApexParser.StatementContext context = parserAndCounter.getKey().statement();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testSemiAllowedAsForBody() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "for(x=0; x<10; x++);"
    );
    ApexParser.StatementContext context = parserAndCounter.getKey().statement();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testSemiDisallowedAsGeneralStatement() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "if (x == 3); else { ; }"
    );
    ApexParser.StatementContext context = parserAndCounter.getKey().statement();
    assertNotNull(context);
    assertEquals(1, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testWhenLiteralParens() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "switch on (x) { \n" +
        "  when 1 { return 1; } \n" +
        "  when ((2)) { return 2; } \n" +
        "  when (3), (4) { return 3; } \n" +
        "}"
    );
    ApexParser.StatementContext context = parserAndCounter.getKey().statement();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testWhenQualifiedEnumValue() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "switch on (x) { \n" +
        "  when MyEnum.A { return 1; } \n" +
        "  when MyClass.MyEnum.B { return 2; } \n" +
        "  when MyEnum.C, MyEnum.D { return 3; } \n" +
        "}"
    );
    ApexParser.StatementContext context = parserAndCounter.getKey().statement();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testWhenLiteralSigns() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "switch on (x) { \n" +
        "  when -1 { return 1; } \n" +
        "  when (+2l) { return 1; } \n" +
        "  when -+-3 { return 3; } \n" +
        "}"
    );
    ApexParser.StatementContext context = parserAndCounter.getKey().statement();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testSoqlModeKeywords() {
    String[] MODES = new String[] { "USER_MODE", "SYSTEM_MODE" };
    for (String mode : MODES) {
      Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
        String.format("SELECT Id FROM Account WITH %s", mode)
      );
      ApexParser.QueryContext context = parserAndCounter.getKey().query();
      assertNotNull(context);
      assertEquals(0, parserAndCounter.getValue().getNumErrors());
    }
  }

  @Test
  void testDmlModeKeywords() {
    String[] MODES = new String[] { "USER", "SYSTEM" };
    for (String mode : MODES) {
      Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
        String.format("insert as %s contact;", mode)
      );
      ApexParser.StatementContext context = parserAndCounter
        .getKey()
        .statement();
      assertNotNull(context);
      assertEquals(0, parserAndCounter.getValue().getNumErrors());
    }
  }

  @Test
  void testDoWhileBlock() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello {{ do { System.debug(''); } while (true); }}"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testDoWhileWithoutBlockFails() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello {{ do System.debug(''); while (true); }}"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(3, parserAndCounter.getValue().getNumErrors());
  }

  // Salesforce Summer '26 multi-line string literals.

  @Test
  void testMultilineStringLiteral() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "'''\nhello\nworld\n'''"
    );
    ApexParser.LiteralContext context = parserAndCounter.getKey().literal();
    assertNotNull(context);
    assertNotNull(context.MultilineStringLiteral());
    assertEquals(
      "'''\nhello\nworld\n'''",
      context.MultilineStringLiteral().getText()
    );
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void testMultilineStringLineEndingsPreserveRawText(String newline) {
    String opening = newline.equals("\r") ? "\n" : newline;
    String body = opening + "Hello" + newline + "  World\\n" + newline;
    String source = "'''" + body + "'''";
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      source
    );
    ApexParser.LiteralContext context = parserAndCounter.getKey().literal();
    assertNotNull(context.MultilineStringLiteral());
    String text = context.MultilineStringLiteral().getText();
    assertEquals(source, text);
    assertEquals(body, text.substring(3, text.length() - 3));
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testMultilineStringInClassBody() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello { String s = '''\n{\n  \"name\": \"John\"\n}'''; }"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @Test
  void testMultilineStringInConcatenation() {
    Map.Entry<ApexParser, SyntaxErrorCounter> parserAndCounter = createParser(
      "public class Hello {{ String s = '''\nab''' + ' middle ' + '''\ncd'''; }}"
    );
    ApexParser.CompilationUnitContext context = parserAndCounter
      .getKey()
      .compilationUnit();
    assertNotNull(context);
    assertEquals(0, parserAndCounter.getValue().getNumErrors());
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void testMultilineContinuationsInLiteralAndClass(String newline) {
    for (String whitespace : new String[] { "", " ", "\t", " \t " }) {
      for (String slashes : new String[] { "\\", "\\\\", "\\\\\\" }) {
        for (boolean repeated : new boolean[] { false, true }) {
          String body =
            "hello " +
            slashes +
            whitespace +
            newline +
            "world" +
            (repeated ? slashes + whitespace + newline : "");
          String opening = newline.equals("\r") ? "\n" : newline;
          String literal = "'''" + opening + body + "'''";
          Map.Entry<LexerAndParser, SyntaxErrorCounter> pair =
            createLexerAndParser(literal);
          ApexParser parser = pair.getKey().getParser();
          ApexParser.LiteralContext context = parser.literal();
          assertEquals(0, pair.getValue().getNumErrors());
          assertEquals(literal, context.MultilineStringLiteral().getText());
          assertEquals(Token.EOF, parser.getCurrentToken().getType());
          Map.Entry<LexerAndParser, SyntaxErrorCounter> unit =
            createLexerAndParser(
              "public class ContinuedMultiline {" +
                newline +
                "    String text = " +
                literal +
                ";" +
                newline +
                "}"
            );
          unit.getKey().getParser().compilationUnit();
          assertEquals(0, unit.getValue().getNumErrors());
          assertEquals(
            Token.EOF,
            unit.getKey().getParser().getCurrentToken().getType()
          );
        }
      }
    }
  }

  @Test
  void testBareCRContinuationWithPlatformValidLFOpening() {
    String source = "'''\nhello \\\rworld'''";
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
      source
    );
    ApexParser parser = pair.getKey().getParser();
    assertEquals(source, parser.literal().MultilineStringLiteral().getText());
    assertEquals(0, pair.getValue().getNumErrors());
    assertEquals(Token.EOF, parser.getCurrentToken().getType());
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "\r",
      "\r ",
      " \n",
      "\t\n",
      " \r\n",
      "\t\r\n",
      " \t \n",
      " \t \r\n",
    }
  )
  void testParserRejectsOpeningWithoutImmediateLFOrCRLF(String opening) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
      "class C { String s = '''" + opening + "hello'''; }"
    );
    pair.getKey().getParser().compilationUnit();
    assertTrue(pair.getValue().getNumErrors() > 0);
  }

  @ParameterizedTest
  @ValueSource(strings = { "s", "S" })
  void testSpaceEscapeParsesInBothForms(String escape) {
    for (String source : new String[] {
      "'hello\\" + escape + "world'",
      "'''\nhello\\" + escape + "\nworld'''",
      "'''\r\nhello\\" + escape + "\r\nworld'''",
    }) {
      Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
        source
      );
      ApexParser parser = pair.getKey().getParser();
      assertEquals(source, parser.literal().getText());
      assertEquals(0, pair.getValue().getNumErrors());
      assertEquals(Token.EOF, parser.getCurrentToken().getType());
      Map.Entry<LexerAndParser, SyntaxErrorCounter> unit = createLexerAndParser(
        "class C { String s = " + source + "; }"
      );
      unit.getKey().getParser().compilationUnit();
      assertEquals(0, unit.getValue().getNumErrors());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = { "\f", "\u000b", "\u0085", "\u2028", "\u2029" })
  void testAdditionalMultilineSeparatorsParseRaw(String separator) {
    for (String whitespace : new String[] { "", " \t" }) {
      for (String following : new String[] { "", "\n", "\r\n" }) {
        String source =
          "'''\nhello \\" + whitespace + separator + following + "world'''";
        Map.Entry<LexerAndParser, SyntaxErrorCounter> pair =
          createLexerAndParser(source);
        ApexParser parser = pair.getKey().getParser();
        assertEquals(
          source,
          parser.literal().MultilineStringLiteral().getText()
        );
        assertEquals(0, pair.getValue().getNumErrors());
        assertEquals(Token.EOF, parser.getCurrentToken().getType());
        Map.Entry<LexerAndParser, SyntaxErrorCounter> unit =
          createLexerAndParser("class C { String s = " + source + "; }");
        unit.getKey().getParser().compilationUnit();
        assertEquals(0, unit.getValue().getNumErrors());
      }
    }
  }
}
