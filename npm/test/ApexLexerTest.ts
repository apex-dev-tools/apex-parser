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
import { CommonTokenStream } from "antlr4";
import {
  createLexer,
  createLexerAndParser,
  invalidStringMessage,
  SyntaxErrorCounter,
} from "./SyntaxErrorCounter.js";
import { CaseInsensitiveInputStream } from "../src/CaseInsensitiveInputStream.js";
import ApexLexer from "../src/antlr/ApexLexer.js";

type ExtCommonTokenStream = CommonTokenStream & {
  // This method is present but not available
  // in antlr4 exported ts types (4.13.2)
  getNumberOfOnChannelTokens(): number;
};

test("Lexer generates tokens", () => {
  const [lexer, errorCounter] = createLexer("public class Hello {}");
  const tokens = new CommonTokenStream(lexer) as ExtCommonTokenStream;
  expect(tokens.getNumberOfOnChannelTokens()).toBe(6);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Case insensitivity", () => {
  const [lexer, errorCounter] = createLexer("public");
  const tokens = new CommonTokenStream(lexer) as ExtCommonTokenStream;
  expect(tokens.getNumberOfOnChannelTokens()).toBe(2);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Case insensitivity (upper case)", () => {
  const [lexer, errorCounter] = createLexer("PUBLIC");
  const tokens = new CommonTokenStream(lexer) as ExtCommonTokenStream;
  expect(tokens.getNumberOfOnChannelTokens()).toBe(2);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Case insensitivity (mixed case)", () => {
  const [lexer, errorCounter] = createLexer("PuBliC");
  const tokens = new CommonTokenStream(lexer) as ExtCommonTokenStream;
  expect(tokens.getNumberOfOnChannelTokens()).toBe(2);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Case insensitivity (deprecated stream)", () => {
  // intentional testing deprecated type backward compat
  const lexer = new ApexLexer(new CaseInsensitiveInputStream("PuBliC"));
  lexer.removeErrorListeners();
  const errorCounter = new SyntaxErrorCounter();
  lexer.addErrorListener(errorCounter);

  const tokens = new CommonTokenStream(lexer) as ExtCommonTokenStream;
  expect(tokens.getNumberOfOnChannelTokens()).toBe(2);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Lexer unicode escapes", () => {
  const [lexer, errorCounter] = createLexer("'Fran\\u00E7ois'");
  const tokens = new CommonTokenStream(lexer) as ExtCommonTokenStream;
  expect(tokens.getNumberOfOnChannelTokens()).toBe(2);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test.each(["'test\\x'", "'\\u00'", "'\\u00GG'"])(
  "Lexer preserves invalid string literal %s as one token",
  literal => {
    const { tokens, errors } = lex(literal);

    expect(errors).toEqual(0);
    expect(tokens.tokens).toHaveLength(2);
    expect(tokens.tokens[0].type).toBe(ApexLexer.InvalidStringLiteral);
    expect(tokens.tokens[0].text).toBe(literal);
  }
);

test("Invalid string literal is reported via createLexerAndParser", () => {
  const { parser, errorCounter } = createLexerAndParser(
    "public class X { String s = '\\q'; }"
  );
  parser.compilationUnit();
  // No lexer error; the parser reports the InvalidStringLiteral token once.
  expect(errorCounter.errors).toEqual([
    { line: 1, column: 28, msg: "invalid string literal '\\q'" },
  ]);
});

// Salesforce Summer '26 multi-line string literals: '''<NL>...'''
// Body must start on a new line after the opening triple quote.

function lex(input: string): { tokens: CommonTokenStream; errors: number } {
  const [lexer, errorCounter] = createLexer(input);
  const tokens = new CommonTokenStream(lexer);
  tokens.fill();
  return { tokens, errors: errorCounter.getNumErrors() };
}

test("Multi-line string: basic body, closing on same line", () => {
  const { tokens, errors } = lex("'''\nhello\nworld'''");
  expect(errors).toEqual(0);
  // 1 MultilineStringLiteral + EOF
  expect((tokens as ExtCommonTokenStream).getNumberOfOnChannelTokens()).toBe(2);
  expect(tokens.tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
});

test.each([
  ["LF", "\n"],
  ["CRLF", "\r\n"],
  ["bare CR", "\r"],
])("Multi-line string: %s preserves raw token and body", (_name, newline) => {
  const opening = newline === "\r" ? "\n" : newline;
  const body = opening + "Hello" + newline + "  World\\n" + newline;
  const source = "'''" + body + "'''";
  const { tokens, errors } = lex(source);
  expect(errors).toEqual(0);
  expect(tokens.tokens.length).toBe(2); // MultilineStringLiteral + EOF
  const literal = tokens.tokens[0];
  expect(literal.type).toBe(ApexLexer.MultilineStringLiteral);
  expect(literal.text).toBe(source);
  // Remove only the delimiters: retain the opening newline and raw escapes.
  expect(literal.text.slice(3, -3)).toBe(body);
});

test("Multi-line string: CRLF line/column tracking", () => {
  const { tokens, errors } = lex("\r\n  '''\r\nHello\r\nWorld\r\n''' x\r\n  y");
  expect(errors).toEqual(0);
  const literal = tokens.tokens[1]; // leading whitespace is on a hidden channel
  expect(literal.type).toBe(ApexLexer.MultilineStringLiteral);
  expect(literal.line).toBe(2);
  expect(literal.column).toBe(2);
  const sameLine = tokens.tokens[3];
  expect(sameLine.text).toBe("x");
  expect(sameLine.line).toBe(5);
  expect(sameLine.column).toBe(4);
  const nextLine = tokens.tokens[5];
  expect(nextLine.text).toBe("y");
  expect(nextLine.line).toBe(6);
  expect(nextLine.column).toBe(2);
});

test("Multi-line string: closing on its own line", () => {
  const { tokens, errors } = lex("'''\nhello\n'''");
  expect(errors).toEqual(0);
  expect(tokens.tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
});

test("Multi-line string: empty body", () => {
  const { tokens, errors } = lex("'''\n'''");
  expect(errors).toEqual(0);
  expect(tokens.tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
});

test("Multi-line string: single and paired quotes inside body are allowed", () => {
  const { tokens, errors } = lex(
    "'''\nit's a 'test' with ''two'' quotes\nend'''"
  );
  expect(errors).toEqual(0);
  expect(tokens.tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
});

test("Multi-line string: escape sequences are honoured", () => {
  // \\'\\'\\' would terminate; \' \' \' should be three escaped quotes.
  const { tokens, errors } = lex("'''\nescaped: \\'\\'\\'\nend'''");
  expect(errors).toEqual(0);
  expect(tokens.tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
});

test("Multi-line string: line/column tracking continues after the literal", () => {
  // Token after a 3-line literal should report line 4.
  const { tokens, errors } = lex("'''\nhello\nworld\n''' x");
  expect(errors).toEqual(0);
  const last = tokens.tokens[tokens.tokens.length - 2]; // skip EOF
  expect(last.text).toBe("x");
  expect(last.line).toBe(4);
});

test("Multi-line string: fallback when newline missing — '''abc''' lexes as 3 string literals", () => {
  // ''' without a following newline must NOT be lexed as a multi-line literal.
  // ANTLR falls back to legacy: '' 'abc' ''. apex-ls relies on this pattern
  // (apex-ls#443) to surface a targeted "did you mean a multi-line string?" diagnostic.
  const { tokens, errors } = lex("'''abc'''");
  expect(errors).toEqual(0);
  expect(tokens.tokens.length).toBe(4); // '', 'abc', '', EOF
  expect(tokens.tokens[0].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[0].text).toBe("''");
  expect(tokens.tokens[1].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[1].text).toBe("'abc'");
  expect(tokens.tokens[2].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[2].text).toBe("''");
});

test("Multi-line string: six-quote sequence falls back to three empty string literals", () => {
  const { tokens, errors } = lex("''''''");
  expect(errors).toEqual(0);
  expect(tokens.tokens.length).toBe(4); // '', '', '', EOF
  expect(tokens.tokens[0].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[0].text).toBe("''");
  expect(tokens.tokens[1].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[1].text).toBe("''");
  expect(tokens.tokens[2].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[2].text).toBe("''");
});

test("Multi-line string: unterminated literal produces a lexer error", () => {
  const { errors } = lex("'''\nnever closed");
  expect(errors).toBeGreaterThan(0);
});

// A triple-quoted source that does not close, or has no line break after its
// opening quotes, forms no multiline token of either kind. Its text is lexed
// some other way, which since #210 can be as single-quoted strings with no
// lexer error, and parsing it then gives a syntax error.
function expectRejectedMultiline(source: string): void {
  const { tokens } = lex(source);
  expect(
    tokens.tokens.every(
      token => token.type !== ApexLexer.MultilineStringLiteral
    )
  ).toBe(true);

  const { parser, errorCounter } = createLexerAndParser(
    "public class C { String s = " + source + "; }"
  );
  parser.compilationUnit();
  expect(errorCounter.getNumErrors()).toBeGreaterThan(0);
}

// A closed multiline literal with a backslash the platform rejects is one
// InvalidMultilineStringLiteral, and the parser reports it once at the literal
// (#211).
function expectInvalidMultiline(source: string): void {
  const { tokens, errors } = lex(source);
  expect(errors).toBe(0);
  expect(tokens.tokens.length).toBe(2);
  expect(tokens.tokens[0].type).toBe(ApexLexer.InvalidMultilineStringLiteral);
  expect(tokens.tokens[0].text).toBe(source);

  const { parser, errorCounter } = createLexerAndParser(
    "public class C { String s = " + source + "; }"
  );
  parser.compilationUnit();
  expect(errorCounter.errors).toEqual([
    { line: 1, column: 28, msg: invalidStringMessage(source) },
  ]);
}

test("Multi-line string: invalid backslash escape is a syntax error", () => {
  // Apex platform rejects '\q' in both single- and triple-quoted strings.
  // A bare backslash in the body must form a valid EscapeSequence.
  expectInvalidMultiline("'''\ninvalid \\q here\n'''");
});

test.each(["\n", "\r\n", "\r"])(
  "Multi-line continuation preserves raw text and source positions: %j",
  newline => {
    for (const whitespace of ["", " ", "\t", " \t "]) {
      for (const count of [1, 2, 3]) {
        // Two backslashes escape each other; three leave a continuation backslash.
        const slashes = "\\".repeat(count);
        const opening = newline === "\r" ? "\n" : newline;
        const source =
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
        const prefix = "\n  ";
        const { tokens, errors } = lex(
          prefix + source + " x" + newline + "  y"
        );
        expect(errors).toBe(0);
        const literal = tokens.tokens[1];
        expect(literal.type).toBe(ApexLexer.MultilineStringLiteral);
        expect(literal.text).toBe(source);
        expect(literal.start).toBe(prefix.length);
        expect(literal.stop).toBe(prefix.length + source.length - 1);
        expect(literal.line).toBe(2);
        expect(literal.column).toBe(2);
        const x = tokens.tokens[3];
        expect(x.type).toBe(ApexLexer.Identifier);
        expect(x.text).toBe("x");
        expect(x.start).toBe(prefix.length + source.length + 1);
        expect(x.stop).toBe(x.start);
        expect(x.line).toBe(newline === "\r" ? 3 : 5);
        const xColumn =
          newline === "\r" ? 17 + 2 * count + 2 * whitespace.length : 4;
        expect(x.column).toBe(xColumn);
        const y = tokens.tokens[5];
        expect(y.text).toBe("y");
        expect(y.start).toBe(x.start + 1 + newline.length + 2);
        expect(y.stop).toBe(y.start);
        expect(y.line).toBe(newline === "\r" ? 3 : 6);
        expect(y.column).toBe(newline === "\r" ? xColumn + 4 : 2);
        expect(tokens.tokens[6].type).toBe(ApexLexer.EOF);
      }
    }
  }
);

test.each(["\n", "\r\n", "\r"])(
  "Ordinary strings retain backslash boundaries before %j",
  newline => {
    // A backslash before a raw line break is not an escape, so the string is
    // an InvalidStringLiteral (#210).
    const invalid = "'hello \\" + newline + "world'";
    const rejected = lex(invalid);
    expect(rejected.errors).toBe(0);
    expect(rejected.tokens.tokens[0].type).toBe(ApexLexer.InvalidStringLiteral);
    expect(rejected.tokens.tokens[0].text).toBe(invalid);

    const source = "'hello \\\\" + newline + "world'";
    const { tokens, errors } = lex(source);
    // A raw line break makes the string a LineBreakStringLiteral (#191).
    expect(errors).toBe(0);
    expect(tokens.tokens[0].type).toBe(ApexLexer.LineBreakStringLiteral);
    expect(tokens.tokens[0].text).toBe(source);
  }
);

test.each([
  "'''\nhello \\\nworld", // Missing closing delimiter after a continuation.
  "'''\nhello \\", // Dangling backslash at EOF.
  "'''hello \\\nworld'''", // Opening newline is still required.
])("Rejected continuation source is a syntax error: %j", source => {
  expectRejectedMultiline(source);
});

test.each([
  "'''\nhello \\\n\\q'''", // Continuation must not admit unknown escapes.
  "'''\nhello \\\\\\q'''", // Escaped backslash followed by an invalid escape.
])("Invalid escape beside a continuation is reported once: %j", source => {
  expectInvalidMultiline(source);
});

test("Multi-line continuation: bare CR body with platform-valid LF opening", () => {
  const source = "'''\nhello \\\rworld'''";
  const { tokens, errors } = lex(source + " x");
  expect(errors).toBe(0);
  expect(tokens.tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
  expect(tokens.tokens[0].text).toBe(source);
  expect(tokens.tokens[2].text).toBe("x");
  expect(tokens.tokens[2].line).toBe(2);
  expect(tokens.tokens[2].column).toBe(17);
  expect(tokens.tokens[2].start).toBe(source.length + 1);
});

test.each([
  "\r",
  "\r ",
  " \n",
  "\t\n",
  " \r\n",
  "\t\r\n",
  " \t \n",
  " \t \r\n",
])("Multiline opening requires immediate LF or CRLF: %j", opening => {
  const { tokens } = lex("'''" + opening + "hello'''");
  expect(
    tokens.tokens.every(
      token => token.type !== ApexLexer.MultilineStringLiteral
    )
  ).toBe(true);
  // Retain legacy StringLiteral fallback; the parser rejects these token sequences.
  expect(tokens.tokens[0].type).toBe(ApexLexer.StringLiteral);
  expect(tokens.tokens[0].text).toBe("''");
});

test.each(["'''\nhello \\ \tx\nworld'''", "'''\nhello \\\u00a0\nworld'''"])(
  "Multiline continuation rejects nontrailing whitespace and NBSP: %j",
  source => {
    expectInvalidMultiline(source);
  }
);

test.each(["\n", "\r\n", "\r"])(
  "Ordinary strings reject spaced continuation before %j",
  newline => {
    // There is no continuation in an ordinary string, so the backslash starts
    // an invalid escape and the string is an InvalidStringLiteral (#210).
    for (const whitespace of [" ", "\t", " \t "]) {
      const source = "'hello \\" + whitespace + newline + "world'";
      const { tokens, errors } = lex(source);
      expect(errors).toBe(0);
      expect(tokens.tokens[0].type).toBe(ApexLexer.InvalidStringLiteral);
      expect(tokens.tokens[0].text).toBe(source);
    }
  }
);

test.each(["s", "S"])(
  "Space escape %s preserves raw ordinary/multiline text",
  escape => {
    const ordinary = "'hello\\" + escape + "world'";
    const inputs = [ordinary];
    for (const newline of ["\n", "\r\n"]) {
      inputs.push("'''" + newline + "hello\\" + escape + newline + "world'''");
    }
    for (const source of inputs) {
      const { tokens, errors } = lex(source + " x");
      expect(errors).toBe(0);
      expect(tokens.tokens[0].type).toBe(
        source === ordinary
          ? ApexLexer.StringLiteral
          : ApexLexer.MultilineStringLiteral
      );
      expect(tokens.tokens[0].text).toBe(source);
      expect(tokens.tokens[0].start).toBe(0);
      expect(tokens.tokens[0].stop).toBe(source.length - 1);
      const x = tokens.tokens[2];
      expect(x.text).toBe("x");
      expect(x.start).toBe(source.length + 1);
      expect(x.line).toBe(source === ordinary ? 1 : 3);
      expect(x.column).toBe(source === ordinary ? source.length + 1 : 9);
    }
  }
);

test.each(["\f", "\u000b", "\u0085", "\u2028", "\u2029"])(
  "Additional multiline separator %j preserves raw text and ANTLR positions",
  separator => {
    for (const whitespace of ["", " \t"]) {
      for (const following of ["", "\n", "\r\n"]) {
        for (const count of [1, 2, 3]) {
          const source =
            "'''\nhello " +
            "\\".repeat(count) +
            whitespace +
            separator +
            following +
            "world'''";
          const prefix = "\n  ";
          const { tokens, errors } = lex(prefix + source + " x\n  y");
          expect(errors).toBe(0);
          const literal = tokens.tokens[1];
          expect(literal.type).toBe(ApexLexer.MultilineStringLiteral);
          expect(literal.text).toBe(source);
          expect(literal.start).toBe(prefix.length);
          expect(literal.stop).toBe(prefix.length + source.length - 1);
          expect(literal.line).toBe(2);
          expect(literal.column).toBe(2);
          const x = tokens.tokens[3];
          expect(x.text).toBe("x");
          expect(x.start).toBe(prefix.length + source.length + 1);
          // Additional platform separators do not change ANTLR's LF-only tracking.
          expect(x.line).toBe(following ? 4 : 3);
          expect(x.column).toBe(following ? 9 : 16 + count + whitespace.length);
          const y = tokens.tokens[5];
          expect(y.text).toBe("y");
          expect(y.line).toBe(x.line + 1);
          expect(y.column).toBe(2);
          expect(y.start).toBe(x.start + 4);
        }
      }
    }
  }
);

// The platform rejects a form feed between tokens, so it is not white space
// here either (#213). The lexer reports it and carries on.
test("Form feed between tokens is a lexer error", () => {
  const source = "public class C { Integer i\f= 1; Integer after = 1; }";
  const { parser, errorCounter } = createLexerAndParser(source);
  const context = parser.compilationUnit();

  expect(errorCounter.errors).toEqual([
    {
      line: 1,
      column: source.indexOf("\f"),
      msg: "token recognition error at: '\f'",
    },
  ]);
  expect(context.getText()).toBe(source.replace(/[\s\f]+/g, "") + "<EOF>");
});

test.each([
  ["at the start of a file", "\fpublic class C { }"],
  ["at the end of a file", "public class C { }\f"],
  ["on a line of its own", "public class C {\n\f\n}"],
])("Form feed %s is a lexer error", (_name, source) => {
  const { errors } = lex(source);

  expect(errors).toBe(1);
});

// A form feed is still part of a string or a comment that holds it, which
// the platform accepts in a string.
test.each([
  ["a string", "String s = 'a\fb';"],
  ["a multiline string", "String s = '''\na\fb''';"],
  ["a block comment", "/* a\fb */ Integer i = 1;"],
  ["a line comment", "Integer i = 1; // a\fb"],
])("Form feed inside %s is not an error", (_name, source) => {
  const { errors } = lex(source);

  expect(errors).toBe(0);
});

test.each([
  ["space", " "],
  ["tab", "\t"],
  ["LF", "\n"],
  ["CRLF", "\r\n"],
  ["CR", "\r"],
])("White space between tokens: %s", (_name, space) => {
  const { tokens, errors } = lex(`Integer${space}i`);

  expect(errors).toBe(0);
  expect(
    tokens.tokens.filter(t => t.channel === ApexLexer.WHITESPACE_CHANNEL)
  ).toHaveLength(1);
});
