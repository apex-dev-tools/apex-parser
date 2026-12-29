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
import java.util.Map;
import org.antlr.v4.runtime.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

public class ApexLexerTest {

  @Test
  void testLexerGeneratesTokens() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
      "public class Hello {}"
    );
    CommonTokenStream tokens = new CommonTokenStream(lexerAndCounter.getKey());
    assertEquals(6, tokens.getNumberOfOnChannelTokens());
    assertEquals(0, lexerAndCounter.getValue().getNumErrors());
  }

  @Test
  void testCaseInsensitivityLowerCase() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
      "public"
    );
    CommonTokenStream tokens = new CommonTokenStream(lexerAndCounter.getKey());
    assertEquals(2, tokens.getNumberOfOnChannelTokens());
    assertEquals(0, lexerAndCounter.getValue().getNumErrors());
  }

  @Test
  void testCaseInsensitivityUpperCase() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
      "PUBLIC"
    );
    CommonTokenStream tokens = new CommonTokenStream(lexerAndCounter.getKey());
    assertEquals(2, tokens.getNumberOfOnChannelTokens());
    assertEquals(0, lexerAndCounter.getValue().getNumErrors());
  }

  @Test
  void testCaseInsensitivityMixedCase() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
      "PuBliC"
    );
    CommonTokenStream tokens = new CommonTokenStream(lexerAndCounter.getKey());
    assertEquals(2, tokens.getNumberOfOnChannelTokens());
    assertEquals(0, lexerAndCounter.getValue().getNumErrors());
  }

  @Test
  @SuppressWarnings("deprecation")
  void testCaseInsensitivityDeprecated() {
    // intentional testing deprecated type backward compat
    ApexLexer lexer = new ApexLexer(
      new CaseInsensitiveInputStream(CharStreams.fromString("PuBliC"))
    );
    lexer.removeErrorListeners();
    SyntaxErrorCounter errorCounter = new SyntaxErrorCounter();
    lexer.addErrorListener(errorCounter);

    CommonTokenStream tokens = new CommonTokenStream(lexer);
    assertEquals(2, tokens.getNumberOfOnChannelTokens());
    assertEquals(0, errorCounter.getNumErrors());
  }

  @Test
  void testLexerUnicodeEscapes() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
      "'Fran\\u00E7ois'"
    );
    CommonTokenStream tokens = new CommonTokenStream(lexerAndCounter.getKey());
    assertEquals(2, tokens.getNumberOfOnChannelTokens());
    assertEquals(0, lexerAndCounter.getValue().getNumErrors());
  }

  @Test
  void testLexerPreservesInvalidStringLiterals() {
    for (String literal : new String[] {
      "'test\\x'",
      "'\\u00'",
      "'\\u00GG'",
    }) {
      Map.Entry<ApexLexer, SyntaxErrorCounter> lexerAndCounter = createLexer(
        literal
      );
      CommonTokenStream tokens = new CommonTokenStream(
        lexerAndCounter.getKey()
      );
      tokens.fill();

      assertEquals(0, lexerAndCounter.getValue().getNumErrors());
      assertEquals(ApexLexer.InvalidStringLiteral, tokens.get(0).getType());
      assertEquals(literal, tokens.get(0).getText());
    }
  }

  @Test
  void testInvalidStringLiteralReportedViaCreateLexerAndParser() {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser("public class X { String s = '\\q'; }");
    pairAndCounter.getKey().getParser().compilationUnit();
    // No lexer error; the parser reports the InvalidStringLiteral token once.
    assertEquals(1, pairAndCounter.getValue().getNumErrors());
    SyntaxErrorCounter.SyntaxError error = pairAndCounter
      .getValue()
      .getErrors()
      .get(0);
    assertEquals(1, error.line);
    assertEquals(28, error.column);
    assertEquals("invalid string literal '\\q'", error.msg);
  }

  // Salesforce Summer '26 multi-line string literals: '''<NL>...'''

  @Test
  void testMultilineStringBasic() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''\nhello\nworld'''"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(2, tokens.getNumberOfOnChannelTokens());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void testMultilineStringLineEndingsPreserveRawText(String newline) {
    String opening = newline.equals("\r") ? "\n" : newline;
    String body = opening + "Hello" + newline + "  World\\n" + newline;
    String source = "'''" + body + "'''";
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source);
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(2, tokens.size()); // MultilineStringLiteral + EOF
    Token literal = tokens.get(0);
    assertEquals(ApexLexer.MultilineStringLiteral, literal.getType());
    assertEquals(source, literal.getText());
    // Remove only the delimiters: retain the opening newline and raw escapes.
    assertEquals(body, literal.getText().substring(3, source.length() - 3));
  }

  @Test
  void testMultilineStringCRLFLineAndColumnTracking() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "\r\n  '''\r\nHello\r\nWorld\r\n''' x\r\n  y"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    Token literal = tokens.get(1); // leading whitespace is on a hidden channel
    assertEquals(ApexLexer.MultilineStringLiteral, literal.getType());
    assertEquals(2, literal.getLine());
    assertEquals(2, literal.getCharPositionInLine());
    Token sameLine = tokens.get(3);
    assertEquals("x", sameLine.getText());
    assertEquals(5, sameLine.getLine());
    assertEquals(4, sameLine.getCharPositionInLine());
    Token nextLine = tokens.get(5);
    assertEquals("y", nextLine.getText());
    assertEquals(6, nextLine.getLine());
    assertEquals(2, nextLine.getCharPositionInLine());
  }

  @Test
  void testMultilineStringClosingOnOwnLine() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''\nhello\n'''"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
  }

  @Test
  void testMultilineStringEmptyBody() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer("'''\n'''");
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
  }

  @Test
  void testMultilineStringInternalQuotes() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''\nit's a 'test' with ''two'' quotes\nend'''"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
  }

  @Test
  void testMultilineStringEscapeSequences() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''\nescaped: \\'\\'\\'\nend'''"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
  }

  @Test
  void testMultilineStringLineTracking() {
    // Token after a 3-line literal should report line 4.
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''\nhello\nworld\n''' x"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    Token last = tokens.get(tokens.size() - 2); // skip EOF
    assertEquals("x", last.getText());
    assertEquals(4, last.getLine());
  }

  @Test
  void testMultilineStringFallbackWhenNewlineMissing() {
    // ''' without a following newline must NOT be lexed as a multi-line literal.
    // ANTLR falls back to legacy: '' 'abc' ''. apex-ls relies on this pattern
    // (apex-ls#443) to surface a targeted "did you mean a multi-line string?" diagnostic.
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer("'''abc'''");
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(4, tokens.size()); // '', 'abc', '', EOF
    assertEquals(ApexLexer.StringLiteral, tokens.get(0).getType());
    assertEquals("''", tokens.get(0).getText());
    assertEquals(ApexLexer.StringLiteral, tokens.get(1).getType());
    assertEquals("'abc'", tokens.get(1).getText());
    assertEquals(ApexLexer.StringLiteral, tokens.get(2).getType());
    assertEquals("''", tokens.get(2).getText());
  }

  @Test
  void testMultilineStringSixQuoteFallback() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer("''''''");
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(4, tokens.size()); // '', '', '', EOF
    assertEquals(ApexLexer.StringLiteral, tokens.get(0).getType());
    assertEquals(ApexLexer.StringLiteral, tokens.get(1).getType());
    assertEquals(ApexLexer.StringLiteral, tokens.get(2).getType());
  }

  @Test
  void testMultilineStringUnterminated() {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''\nnever closed"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertTrue(lc.getValue().getNumErrors() > 0);
  }

  // A triple-quoted source that does not close, or has no line break after
  // its opening quotes, forms no multiline token of either kind. Its text is
  // lexed some other way, which since #210 can be as single-quoted strings
  // with no lexer error, and parsing it then gives a syntax error.
  private static void assertRejectedMultiline(String source) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source);
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    for (Token token : tokens.getTokens()) {
      assertTrue(token.getType() != ApexLexer.MultilineStringLiteral);
    }

    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser("public class C { String s = " + source + "; }");
    pairAndCounter.getKey().getParser().compilationUnit();
    assertTrue(pairAndCounter.getValue().getNumErrors() > 0);
  }

  // A closed multiline literal with a backslash the platform rejects is one
  // InvalidMultilineStringLiteral, and the parser reports it once at the
  // literal (#211).
  private static void assertInvalidMultiline(String source) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source);
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(2, tokens.getTokens().size());
    assertEquals(
      ApexLexer.InvalidMultilineStringLiteral,
      tokens.get(0).getType()
    );
    assertEquals(source, tokens.get(0).getText());

    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser("public class C { String s = " + source + "; }");
    pairAndCounter.getKey().getParser().compilationUnit();
    assertEquals(1, pairAndCounter.getValue().getErrors().size());
    SyntaxErrorCounter.SyntaxError error = pairAndCounter
      .getValue()
      .getErrors()
      .get(0);
    assertEquals(1, error.line);
    assertEquals(28, error.column);
    assertEquals(SyntaxErrorCounter.invalidStringMessage(source), error.msg);
  }

  @Test
  void testMultilineStringInvalidEscape() {
    // Apex platform rejects '\q' in both single- and triple-quoted strings.
    // A bare backslash in the body must form a valid EscapeSequence.
    assertInvalidMultiline("'''\ninvalid \\q here\n'''");
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void testMultilineContinuationsPreserveRawTextAndPositions(String newline) {
    for (String whitespace : new String[] { "", " ", "\t", " \t " }) {
      for (String slashes : new String[] { "\\", "\\\\", "\\\\\\" }) {
        // Two backslashes escape each other; three leave a continuation backslash.
        String opening = newline.equals("\r") ? "\n" : newline;
        String source =
          "'''" +
          opening +
          "Hello " +
          slashes +
          whitespace +
          newline +
          "World" +
          slashes +
          whitespace +
          newline +
          "'''";
        String prefix = "\n  ";
        Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
          prefix + source + " x" + newline + "  y"
        );
        CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
        tokens.fill();
        assertEquals(0, lc.getValue().getNumErrors());
        Token literal = tokens.get(1);
        assertEquals(ApexLexer.MultilineStringLiteral, literal.getType());
        assertEquals(source, literal.getText());
        assertEquals(prefix.length(), literal.getStartIndex());
        assertEquals(
          prefix.length() + source.length() - 1,
          literal.getStopIndex()
        );
        assertEquals(2, literal.getLine());
        assertEquals(2, literal.getCharPositionInLine());
        Token x = tokens.get(3);
        assertEquals(ApexLexer.Identifier, x.getType());
        assertEquals("x", x.getText());
        assertEquals(prefix.length() + source.length() + 1, x.getStartIndex());
        assertEquals(x.getStartIndex(), x.getStopIndex());
        boolean bareCR = newline.equals("\r");
        assertEquals(bareCR ? 3 : 5, x.getLine());
        int xColumn = bareCR
          ? 17 + 2 * slashes.length() + 2 * whitespace.length()
          : 4;
        assertEquals(xColumn, x.getCharPositionInLine());
        Token y = tokens.get(5);
        assertEquals("y", y.getText());
        assertEquals(
          x.getStartIndex() + 1 + newline.length() + 2,
          y.getStartIndex()
        );
        assertEquals(y.getStartIndex(), y.getStopIndex());
        assertEquals(bareCR ? 3 : 6, y.getLine());
        assertEquals(bareCR ? xColumn + 4 : 2, y.getCharPositionInLine());
        assertEquals(Token.EOF, tokens.get(6).getType());
      }
    }
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void testOrdinaryStringBackslashNewlineBoundaries(String newline) {
    // A backslash before a raw line break is not an escape, so the string is
    // an InvalidStringLiteral (#210).
    String invalid = "'hello \\" + newline + "world'";
    Map.Entry<ApexLexer, SyntaxErrorCounter> rejected = createLexer(invalid);
    CommonTokenStream rejectedTokens = new CommonTokenStream(rejected.getKey());
    rejectedTokens.fill();
    assertEquals(0, rejected.getValue().getNumErrors());
    assertEquals(
      ApexLexer.InvalidStringLiteral,
      rejectedTokens.get(0).getType()
    );
    assertEquals(invalid, rejectedTokens.get(0).getText());

    String source = "'hello \\\\" + newline + "world'";
    Map.Entry<ApexLexer, SyntaxErrorCounter> valid = createLexer(source);
    CommonTokenStream tokens = new CommonTokenStream(valid.getKey());
    tokens.fill();
    assertEquals(0, valid.getValue().getNumErrors());
    // A raw line break makes the string a LineBreakStringLiteral (#191).
    assertEquals(ApexLexer.LineBreakStringLiteral, tokens.get(0).getType());
    assertEquals(source, tokens.get(0).getText());
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "'''\nhello \\\nworld", // Missing closing delimiter after a continuation.
      "'''\nhello \\", // Dangling backslash at EOF.
      "'''hello \\\nworld'''", // Opening newline is still required.
    }
  )
  void testRejectedContinuations(String source) {
    assertRejectedMultiline(source);
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "'''\nhello \\\n\\q'''", // Unknown escape after a continuation.
      "'''\nhello \\\\\\q'''", // Escaped backslash then invalid escape.
    }
  )
  void testInvalidEscapeBesideContinuationIsReportedOnce(String source) {
    assertInvalidMultiline(source);
  }

  @Test
  void testBareCRContinuationWithPlatformValidLFOpening() {
    String source = "'''\nhello \\\rworld'''";
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source + " x");
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(ApexLexer.MultilineStringLiteral, tokens.get(0).getType());
    assertEquals(source, tokens.get(0).getText());
    Token x = tokens.get(2);
    assertEquals("x", x.getText());
    assertEquals(2, x.getLine());
    assertEquals(17, x.getCharPositionInLine());
    assertEquals(source.length() + 1, x.getStartIndex());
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
  void testMultilineOpeningRequiresImmediateLFOrCRLF(String opening) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "'''" + opening + "hello'''"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    for (Token token : tokens.getTokens()) {
      assertTrue(token.getType() != ApexLexer.MultilineStringLiteral);
    }
    // Retain legacy StringLiteral fallback; the parser rejects these token sequences.
    assertEquals(ApexLexer.StringLiteral, tokens.get(0).getType());
    assertEquals("''", tokens.get(0).getText());
  }

  @ParameterizedTest
  @ValueSource(
    strings = { "'''\nhello \\ \tx\nworld'''", "'''\nhello \\\u00a0\nworld'''" }
  )
  void testContinuationRejectsNontrailingWhitespaceAndNBSP(String source) {
    assertInvalidMultiline(source);
  }

  @ParameterizedTest
  @ValueSource(strings = { "\n", "\r\n", "\r" })
  void testOrdinaryStringsRejectSpacedContinuation(String newline) {
    // There is no continuation in an ordinary string, so the backslash starts
    // an invalid escape and the string is an InvalidStringLiteral (#210).
    for (String whitespace : new String[] { " ", "\t", " \t " }) {
      String source = "'hello \\" + whitespace + newline + "world'";
      Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source);
      CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
      tokens.fill();
      assertEquals(0, lc.getValue().getNumErrors());
      assertEquals(ApexLexer.InvalidStringLiteral, tokens.get(0).getType());
      assertEquals(source, tokens.get(0).getText());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = { "s", "S" })
  void testSpaceEscapesPreserveRawOrdinaryAndMultilineText(String escape) {
    String ordinary = "'hello\\" + escape + "world'";
    for (String source : new String[] {
      ordinary,
      "'''\nhello\\" + escape + "\nworld'''",
      "'''\r\nhello\\" + escape + "\r\nworld'''",
    }) {
      Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source + " x");
      CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
      tokens.fill();
      assertEquals(0, lc.getValue().getNumErrors());
      boolean single = source.equals(ordinary);
      assertEquals(
        single ? ApexLexer.StringLiteral : ApexLexer.MultilineStringLiteral,
        tokens.get(0).getType()
      );
      assertEquals(source, tokens.get(0).getText());
      assertEquals(0, tokens.get(0).getStartIndex());
      assertEquals(source.length() - 1, tokens.get(0).getStopIndex());
      Token x = tokens.get(2);
      assertEquals("x", x.getText());
      assertEquals(source.length() + 1, x.getStartIndex());
      assertEquals(single ? 1 : 3, x.getLine());
      assertEquals(single ? source.length() + 1 : 9, x.getCharPositionInLine());
    }
  }

  @ParameterizedTest
  @ValueSource(strings = { "\f", "\u000b", "\u0085", "\u2028", "\u2029" })
  void testAdditionalMultilineSeparatorsPreserveRawTextAndPositions(
    String separator
  ) {
    for (String whitespace : new String[] { "", " \t" }) {
      for (String following : new String[] { "", "\n", "\r\n" }) {
        for (String slashes : new String[] { "\\", "\\\\", "\\\\\\" }) {
          String source =
            "'''\nhello " +
            slashes +
            whitespace +
            separator +
            following +
            "world'''";
          String prefix = "\n  ";
          Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
            prefix + source + " x\n  y"
          );
          CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
          tokens.fill();
          assertEquals(0, lc.getValue().getNumErrors());
          Token literal = tokens.get(1);
          assertEquals(ApexLexer.MultilineStringLiteral, literal.getType());
          assertEquals(source, literal.getText());
          assertEquals(prefix.length(), literal.getStartIndex());
          assertEquals(
            prefix.length() + source.length() - 1,
            literal.getStopIndex()
          );
          assertEquals(2, literal.getLine());
          assertEquals(2, literal.getCharPositionInLine());
          Token x = tokens.get(3);
          assertEquals("x", x.getText());
          assertEquals(
            prefix.length() + source.length() + 1,
            x.getStartIndex()
          );
          // Additional platform separators do not change ANTLR's LF-only tracking.
          assertEquals(following.isEmpty() ? 3 : 4, x.getLine());
          assertEquals(
            following.isEmpty()
              ? 16 + slashes.length() + whitespace.length()
              : 9,
            x.getCharPositionInLine()
          );
          Token y = tokens.get(5);
          assertEquals("y", y.getText());
          assertEquals(x.getLine() + 1, y.getLine());
          assertEquals(2, y.getCharPositionInLine());
          assertEquals(x.getStartIndex() + 4, y.getStartIndex());
        }
      }
    }
  }

  private static int lexerErrors(String source) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(source);
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();
    return lc.getValue().getNumErrors();
  }

  // The platform rejects a form feed between tokens, so it is not white space
  // here either (#213). The lexer reports it and carries on.
  @Test
  void testFormFeedBetweenTokensIsLexerError() {
    String source = "public class C { Integer i\f= 1; Integer after = 1; }";
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pairAndCounter =
      createLexerAndParser(source);
    ApexParser.CompilationUnitContext context = pairAndCounter
      .getKey()
      .getParser()
      .compilationUnit();

    assertEquals(1, pairAndCounter.getValue().getErrors().size());
    SyntaxErrorCounter.SyntaxError error = pairAndCounter
      .getValue()
      .getErrors()
      .get(0);
    assertEquals(1, error.line);
    assertEquals(source.indexOf('\f'), error.column);
    assertEquals("token recognition error at: '\f'", error.msg);
    assertEquals(
      source.replaceAll("[\\s\\f]+", "") + "<EOF>",
      context.getText()
    );
  }

  @ParameterizedTest
  @ValueSource(
    strings = {
      "\fpublic class C { }",
      "public class C { }\f",
      "public class C {\n\f\n}",
    }
  )
  void testFormFeedOutsideTokenIsLexerError(String source) {
    assertEquals(1, lexerErrors(source));
  }

  // A form feed is still part of a string or a comment that holds it, which
  // the platform accepts in a string.
  @ParameterizedTest
  @ValueSource(
    strings = {
      "String s = 'a\fb';",
      "String s = \'\'\'\na\fb\'\'\';",
      "/* a\fb */ Integer i = 1;",
      "Integer i = 1; // a\fb",
    }
  )
  void testFormFeedInsideTokenIsNotAnError(String source) {
    assertEquals(0, lexerErrors(source));
  }

  @ParameterizedTest
  @ValueSource(strings = { " ", "\t", "\n", "\r\n", "\r" })
  void testWhiteSpaceBetweenTokens(String space) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> lc = createLexer(
      "Integer" + space + "i"
    );
    CommonTokenStream tokens = new CommonTokenStream(lc.getKey());
    tokens.fill();

    assertEquals(0, lc.getValue().getNumErrors());
    assertEquals(
      1,
      tokens
        .getTokens()
        .stream()
        .filter(t -> t.getChannel() == ApexLexer.WHITESPACE_CHANNEL)
        .count()
    );
  }
}
