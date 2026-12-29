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

import io.github.apexdevtools.apexparser.ApexParserFactory.LexerAndParser;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.antlr.v4.runtime.CommonTokenStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

// A syntax error message holds no raw CR, LF or tab (#223). Source text quoted
// in a message has one written as the escape \r, \n or \t, which is how ANTLR
// shows token text in its own parser messages. That covers the invalid string
// literal message, whose token can hold a line break, and the lexer message,
// which the JavaScript runtime leaves raw where the Java one does not. Other
// control characters are left as they are, as ANTLR leaves them. The expected
// messages here are the same in both targets.
public class SyntaxErrorMessageTest {

  private static final String BS = "\\";
  private static final String INVALID = "invalid string literal ";

  private static String inClass(String body) {
    return "public class T {\n  " + body + "\n  Integer after = 1;\n}";
  }

  private static String soql(String where) {
    return inClass(
      "List<Account> a = [SELECT Id FROM Account WHERE " + where + " LIMIT 1];"
    );
  }

  private static String sosl(String search) {
    return inClass(
      "List<List<SObject>> r = [FIND " +
        search +
        " IN ALL FIELDS RETURNING Account];"
    );
  }

  private static List<String> messages(String source) {
    Map.Entry<LexerAndParser, SyntaxErrorCounter> pair = createLexerAndParser(
      source
    );
    pair.getKey().getParser().compilationUnit();
    return pair
      .getValue()
      .getErrors()
      .stream()
      .map(e -> e.msg)
      .collect(Collectors.toList());
  }

  private static List<String> lexerMessages(String source) {
    Map.Entry<ApexLexer, SyntaxErrorCounter> pair = createLexer(source);
    new CommonTokenStream(pair.getKey()).fill();
    return pair
      .getValue()
      .getErrors()
      .stream()
      .map(e -> e.msg)
      .collect(Collectors.toList());
  }

  // name, source, the one message expected
  static Stream<Arguments> invalidStrings() {
    return Stream.of(
      Arguments.of(
        "LF in a query value",
        soql("Name = 'a" + BS + "q\nb'"),
        INVALID + "'a" + BS + "q" + BS + "nb'"
      ),
      Arguments.of(
        "CR in a query value",
        soql("Name = 'a" + BS + "q\rb'"),
        INVALID + "'a" + BS + "q" + BS + "rb'"
      ),
      Arguments.of(
        "CRLF in a query value",
        soql("Name = 'a" + BS + "q\r\nb'"),
        INVALID + "'a" + BS + "q" + BS + "r" + BS + "nb'"
      ),
      Arguments.of(
        "backslash before LF in a query value",
        soql("Name = 'a" + BS + "\nb'"),
        INVALID + "'a" + BS + BS + "nb'"
      ),
      Arguments.of(
        "LIKE escape and LF away from LIKE",
        soql("Name = 'a" + BS + "_\nb'"),
        INVALID + "'a" + BS + "_" + BS + "nb'"
      ),
      Arguments.of(
        "space escape and LF in a query value",
        soql("Name = 'a" + BS + "s\nb'"),
        INVALID + "'a" + BS + "s" + BS + "nb'"
      ),
      Arguments.of(
        "tab in an Apex string",
        inClass("String s = 'a" + BS + "q\tb';"),
        INVALID + "'a" + BS + "q" + BS + "tb'"
      ),
      Arguments.of(
        "tab in a FIND search string",
        sosl("'ac" + BS + "?\tme'"),
        INVALID + "'ac" + BS + "?" + BS + "tme'"
      ),
      Arguments.of(
        "multiline literal",
        inClass("String s = '''\nab" + BS + "qc''';"),
        INVALID + "'''" + BS + "nab" + BS + "qc'''"
      ),
      Arguments.of(
        "multiline literal with CRLF, a tab and a second line",
        inClass("String s = '''\r\n\tab" + BS + "q\nc''';"),
        INVALID +
          "'''" +
          BS +
          "r" +
          BS +
          "n" +
          BS +
          "tab" +
          BS +
          "q" +
          BS +
          "nc'''"
      ),
      Arguments.of(
        "nothing to escape",
        inClass("String s = 'a" + BS + "qb';"),
        INVALID + "'a" + BS + "qb'"
      )
    );
  }

  @ParameterizedTest(name = "Invalid string literal message is one line: {0}")
  @MethodSource("invalidStrings")
  void testInvalidStringMessageIsOneLine(
    String name,
    String source,
    String message
  ) {
    assertEquals(Collections.singletonList(message), messages(source));
  }

  @Test
  void testRawLineFeedAndWrittenEscapeGiveTheSameMessage() {
    // The message cannot tell the two apart, as ANTLR's own messages cannot.
    // The token text in the tree is exact.
    String message = INVALID + "'a" + BS + "q" + BS + "nb'";
    assertEquals(
      Collections.singletonList(message),
      messages(soql("Name = 'a" + BS + "q\nb'"))
    );
    assertEquals(
      Collections.singletonList(message),
      messages(soql("Name = 'a" + BS + "q" + BS + "nb'"))
    );
  }

  @Test
  void testLexerErrorMessageIsOneLine() {
    // An unclosed string, so the text from its quote to the end of the source
    // matches no token.
    assertEquals(
      Collections.singletonList(
        "token recognition error at: ''a" +
          BS +
          "n" +
          BS +
          "tb;" +
          BS +
          "r" +
          BS +
          "n}'"
      ),
      lexerMessages("String s = 'a\n\tb;\r\n}")
    );
  }

  @Test
  void testAntlrParserMessageIsNotEscapedTwice() {
    // ANTLR has already written the LF in the second string as an escape.
    String source = inClass("String s = 'a\nb' 'c\nd';");
    assertEquals(
      Arrays.asList(
        "line breaks are not allowed in string literals",
        "extraneous input ''c" + BS + "nd'' expecting ';'"
      ),
      messages(source)
    );
  }

  @Test
  void testFormFeedIsLeftAsItIs() {
    // ANTLR escapes only CR, LF and tab, and the custom message does the same.
    String ff = "\f";
    assertEquals(
      Collections.singletonList(INVALID + "'a" + BS + "q" + ff + "b'"),
      messages(inClass("String s = 'a" + BS + "q" + ff + "b';"))
    );
    assertEquals(
      Collections.singletonList("token recognition error at: '" + ff + "'"),
      lexerMessages("Integer i" + ff + "= 1;")
    );
  }
}
