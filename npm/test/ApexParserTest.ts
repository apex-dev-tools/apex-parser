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
import {
  LiteralContext,
  Arth1ExpressionContext,
  CompilationUnitContext,
  StatementContext,
  TriggerUnitContext,
  QueryContext,
  CoalExpressionContext,
  PrimaryExpressionContext,
  Arth2ExpressionContext,
  LogOrExpressionContext,
} from "../src/antlr/ApexParser.js";
import {
  ApexSyntaxError,
  ThrowingErrorListener,
} from "../src/ApexErrorListener.js";
import { ApexParserFactory } from "../src/ApexParserFactory.js";
import { createParser, createLexerAndParser } from "./SyntaxErrorCounter.js";

test("Boolean Literal", () => {
  const [parser, errorCounter] = createParser("true");
  const context = parser.literal();

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context).toBeInstanceOf(LiteralContext);
  expect(context.BooleanLiteral()).toBeTruthy();
  expect(context.BooleanLiteral().getText()).toBe("true");
});

test.each([
  "Integer[][] a = new Integer[][]{};",
  "Integer[][] a = new Integer[][]{ new Integer[]{1} };",
  "Integer[][][] a = new Integer[][][]{};",
])("Nested array initializer: %s", declaration => {
  const [parser, errorCounter] = createParser(
    `public class A { ${declaration} void m() { ${declaration} } }`
  );
  parser.compilationUnit();
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Empty dimension after a sized array", () => {
  const [parser, errorCounter] = createParser(
    "public class A { Integer[][] a = new Integer[2][]; }"
  );
  parser.compilationUnit();
  expect(errorCounter.getNumErrors()).toBeGreaterThan(0);
});

test("Expression", () => {
  const [parser, errorCounter] = createParser("a * 5");
  const context = parser.expression();

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context).toBeInstanceOf(Arth1ExpressionContext);
  const arthExpression = context as Arth1ExpressionContext;
  expect(arthExpression.expression_list().length).toBe(2);
});

test("Coalesce Expression", () => {
  const [parser, errorCounter] = createParser("a ?? 5");
  const context = parser.expression();

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context).toBeInstanceOf(CoalExpressionContext);
  const coalExpression = context as CoalExpressionContext;
  expect(coalExpression.expression_list().length).toBe(2);
});

test("Coalesce Precedence - Arithmetic", () => {
  // Based on the example in release notes / docs
  // should NOT evaluate to (top ?? 100) - (bottom ?? 0) as you want
  //
  // left assoc  =   (top ?? (100 - bottom)) ?? 0
  // right assoc =   top ?? ((100 - bottom) ?? 0)
  const [parser, errorCounter] = createParser("top ?? 100 - bottom ?? 0");
  const context = parser.expression();

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context).toBeInstanceOf(CoalExpressionContext);
  const outer = (context as CoalExpressionContext).expression_list();
  expect(outer.length).toBe(2);
  expect(outer[0]).toBeInstanceOf(CoalExpressionContext);

  const inner = (outer[0] as CoalExpressionContext).expression_list(); // top ?? 100 - bottom
  expect(inner.length).toBe(2);
  expect(inner[0]).toBeInstanceOf(PrimaryExpressionContext); // top
  expect(inner[1]).toBeInstanceOf(Arth2ExpressionContext); // 100 - bottom

  expect(outer[1]).toBeInstanceOf(PrimaryExpressionContext); // 0
});

test("Coalesce Precedence - Boolean", () => {
  // This is more nonsense but using a much lower precedence op
  // should NOT evaluate to (a ?? false) || (b ?? false)
  const [parser, errorCounter] = createParser("a ?? false || b ?? false");
  const context = parser.expression();

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context).toBeInstanceOf(CoalExpressionContext);
  const outer = (context as CoalExpressionContext).expression_list();
  expect(outer.length).toBe(2);
  expect(outer[0]).toBeInstanceOf(CoalExpressionContext);

  const inner = (outer[0] as CoalExpressionContext).expression_list(); // a ?? false || b
  expect(inner.length).toBe(2);
  expect(inner[0]).toBeInstanceOf(PrimaryExpressionContext); // a
  expect(inner[1]).toBeInstanceOf(LogOrExpressionContext); // false || b

  expect(outer[1]).toBeInstanceOf(PrimaryExpressionContext); // false
});

test("Compilation Unit", () => {
  const [parser, errorCounter] = createParser("public class Hello {}");

  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Compilation Unit (case insensitive)", () => {
  const [parser, errorCounter] = createParser("Public CLASS Hello {}");

  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Compilation Unit (bug test)", () => {
  const [parser, errorCounter] = createParser(`public class Hello {
        public testMethod void func() {
            System.runAs(u) {
            }
        }
    }`);
  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Compilation Unit (inline SOQL)", () => {
  const [parser, errorCounter] = createParser(`public class Hello {
        public void func() {
            List<Account> accounts = [Select Id from Accounts];
        }
    }`);
  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Compilation Unit (throwing errors)", () => {
  const [parser] = createParser("public class Hello {");

  parser.removeErrorListeners();
  parser.addErrorListener(ThrowingErrorListener.INSTANCE);

  let thrown: unknown;
  try {
    parser.compilationUnit();
  } catch (ex) {
    thrown = ex;
  }

  expect(thrown).toBeInstanceOf(ApexSyntaxError);
  const error = thrown as ApexSyntaxError;
  expect(error.name).toEqual("ApexSyntaxError");
  expect(error.message).toMatch(/^mismatched input '<EOF>' expecting /);
  expect(error.line).toEqual(1);
  expect(error.column).toEqual(20);
  expect(String(error)).toEqual(`ApexSyntaxError: ${error.message}`);
});

test("Compilation Unit (throwOnFirstError keeps the message)", () => {
  const parser = ApexParserFactory.createParser(
    "public class Hello { void m() { foo( } }",
    true
  );

  let thrown: unknown;
  try {
    parser.compilationUnit();
  } catch (ex) {
    thrown = ex;
  }

  expect(thrown).toBeInstanceOf(ApexSyntaxError);
  const error = thrown as ApexSyntaxError;
  expect(error.message).toEqual("missing ';' at '('");
  expect(error.line).toEqual(1);
  expect(error.column).toEqual(35);
  expect(error.stack?.split("\n")[0]).toEqual(
    "ApexSyntaxError: missing ';' at '('"
  );
});

test("Trigger Unit", () => {
  const [parser, errorCounter] = createParser(
    "trigger test on Account (before update, after update) {}"
  );
  const context = parser.triggerUnit();

  expect(context).toBeInstanceOf(TriggerUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testSemiAllowedAsWhileBody", () => {
  const [parser, errorCounter] = createParser(
    "while (x++ < 10 && !(y-- < 0));"
  );

  const context = parser.statement();

  expect(context).toBeInstanceOf(StatementContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testSemiAllowedAsForBody", () => {
  const [parser, errorCounter] = createParser("for(x=0; x<10; x++);");

  const context = parser.statement();

  expect(context).toBeInstanceOf(StatementContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testSemiDisallowedAsGeneralStatement", () => {
  const [parser, errorCounter] = createParser("if (x == 3); else { ; }");

  const context = parser.statement();

  expect(context).toBeInstanceOf(StatementContext);
  expect(errorCounter.getNumErrors()).toEqual(1);
});

test("testWhenLiteralParens", () => {
  const [parser, errorCounter] = createParser(`
    switch on (x) {
        when 1 { return 1; }
        when ((2)) { return 2; }
        when (3), (4) { return 3; }
     }`);

  const context = parser.statement();

  expect(context).toBeInstanceOf(StatementContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testWhenLiteralParens", () => {
  const [parser, errorCounter] = createParser(`
      switch on (x) {
          when 1 { return 1; }
          when ((2)) { return 2; }
          when (3), (4) { return 3; }
       }`);

  const context = parser.statement();

  expect(context).toBeInstanceOf(StatementContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testWhenQualifiedEnumValue", () => {
  const [parser, errorCounter] = createParser(`
      switch on (x) {
          when MyEnum.A { return 1; }
          when MyClass.MyEnum.B { return 2; }
          when MyEnum.C, MyEnum.D { return 3; }
       }`);

  const context = parser.statement();

  expect(context).toBeInstanceOf(StatementContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testSoqlModeKeywords", () => {
  const MODES = ["USER_MODE", "SYSTEM_MODE"];
  for (const mode of MODES) {
    const [parser, errorCounter] = createParser(
      `SELECT Id FROM Account WITH ${mode}`
    );
    const context = parser.query();

    expect(context).toBeInstanceOf(QueryContext);
    expect(errorCounter.getNumErrors()).toEqual(0);
  }
});

test("testDmlModeKeywords", () => {
  const MODES = ["USER", "SYSTEM"];
  for (const mode of MODES) {
    const [parser, errorCounter] = createParser(`insert as ${mode} contact;`);
    const context = parser.statement();

    expect(context).toBeInstanceOf(StatementContext);
    expect(errorCounter.getNumErrors()).toEqual(0);
  }
});

test("testDoWhileBlock", () => {
  const [parser, errorCounter] = createParser(
    "public class Hello {{ do { System.debug(''); } while (true); }}"
  );

  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("testDoWhileWithoutBlockFails", () => {
  const [parser, errorCounter] = createParser(
    "public class Hello {{ do System.debug(''); while (true); }}"
  );

  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(3);
});

// Salesforce Summer '26 multi-line string literals.

test("Multiline String Literal", () => {
  const [parser, errorCounter] = createParser("'''\nhello\nworld\n'''");
  const context = parser.literal();

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context).toBeInstanceOf(LiteralContext);
  expect(context.MultilineStringLiteral()).toBeTruthy();
  expect(context.MultilineStringLiteral().getText()).toBe(
    "'''\nhello\nworld\n'''"
  );
});

test.each([
  ["LF", "\n"],
  ["CRLF", "\r\n"],
  ["bare CR", "\r"],
])("Multiline String Literal: %s preserves raw text", (_name, newline) => {
  const opening = newline === "\r" ? "\n" : newline;
  const body = opening + "Hello" + newline + "  World\\n" + newline;
  const source = "'''" + body + "'''";
  const [parser, errorCounter] = createParser(source);
  const context = parser.literal();
  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(context.MultilineStringLiteral()).toBeTruthy();
  const text = context.MultilineStringLiteral().getText();
  expect(text).toBe(source);
  expect(text.slice(3, -3)).toBe(body);
});

test.each(["'test\\x'", "'\\u00'", "'\\u00GG'"])(
  "Invalid string literal %s is reported and preserves the surrounding parse tree",
  literal => {
    const source = `public class T { String value = ${literal}; Integer after = 1; }`;
    const [parser, errorCounter] = createParser(source);

    const context = parser.compilationUnit();

    expect(context).toBeInstanceOf(CompilationUnitContext);
    expect(errorCounter.errors).toEqual([
      {
        line: 1,
        column: source.indexOf(literal),
        msg: `invalid string literal ${literal}`,
      },
    ]);
    expect(context.getText()).toContain("Integerafter=1;");
  }
);

test("Multiline String Literal in class body", () => {
  const [parser, errorCounter] = createParser(
    "public class Hello { String s = '''\n{\n  \"name\": \"John\"\n}'''; }"
  );

  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test("Multiline String Literal in concatenation", () => {
  const [parser, errorCounter] = createParser(
    "public class Hello {{ String s = '''\nab''' + ' middle ' + '''\ncd'''; }}"
  );

  const context = parser.compilationUnit();

  expect(context).toBeInstanceOf(CompilationUnitContext);
  expect(errorCounter.getNumErrors()).toEqual(0);
});

test.each(["\n", "\r\n", "\r"])(
  "Multiline continuations parse as raw literals and in classes: %j",
  newline => {
    for (const whitespace of ["", " ", "\t", " \t "]) {
      for (const count of [1, 2, 3]) {
        for (const repeated of [false, true]) {
          const slashes = "\\".repeat(count);
          const body =
            "hello " +
            slashes +
            whitespace +
            newline +
            "world" +
            (repeated ? slashes + whitespace + newline : "");
          const opening = newline === "\r" ? "\n" : newline;
          const literal = "'''" + opening + body + "'''";
          const { parser, errorCounter } = createLexerAndParser(literal);
          const context = parser.literal();
          expect(errorCounter.getNumErrors()).toBe(0);
          expect(context.MultilineStringLiteral().getText()).toBe(literal);
          expect(parser.getCurrentToken().type).toBe(-1);
          const unit = createLexerAndParser(
            "public class ContinuedMultiline {" +
              newline +
              "    String text = " +
              literal +
              ";" +
              newline +
              "}"
          );
          unit.parser.compilationUnit();
          expect(unit.errorCounter.getNumErrors()).toBe(0);
          expect(unit.parser.getCurrentToken().type).toBe(-1);
        }
      }
    }
  }
);

test("Multiline bare CR continuation parses with platform-valid LF opening", () => {
  const source = "'''\nhello \\\rworld'''";
  const { parser, errorCounter } = createLexerAndParser(source);
  expect(parser.literal().MultilineStringLiteral().getText()).toBe(source);
  expect(errorCounter.getNumErrors()).toBe(0);
  expect(parser.getCurrentToken().type).toBe(-1);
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
])(
  "Parser rejects multiline opening without immediate LF/CRLF: %j",
  opening => {
    const { parser, errorCounter } = createLexerAndParser(
      "class C { String s = '''" + opening + "hello'''; }"
    );
    parser.compilationUnit();
    expect(errorCounter.getNumErrors()).toBeGreaterThan(0);
  }
);

test.each(["s", "S"])(
  "Space escape %s parses in both literal forms",
  escape => {
    for (const source of [
      "'hello\\" + escape + "world'",
      "'''\nhello\\" + escape + "\nworld'''",
      "'''\r\nhello\\" + escape + "\r\nworld'''",
    ]) {
      const { parser, errorCounter } = createLexerAndParser(source);
      expect(parser.literal().getText()).toBe(source);
      expect(errorCounter.getNumErrors()).toBe(0);
      expect(parser.getCurrentToken().type).toBe(-1);
      const unit = createLexerAndParser(
        "class C { String s = " + source + "; }"
      );
      unit.parser.compilationUnit();
      expect(unit.errorCounter.getNumErrors()).toBe(0);
    }
  }
);

test.each(["\f", "\u000b", "\u0085", "\u2028", "\u2029"])(
  "Additional multiline separator %j parses raw",
  separator => {
    for (const whitespace of ["", " \t"]) {
      for (const following of ["", "\n", "\r\n"]) {
        const source =
          "'''\nhello \\" + whitespace + separator + following + "world'''";
        const { parser, errorCounter } = createLexerAndParser(source);
        expect(parser.literal().MultilineStringLiteral().getText()).toBe(
          source
        );
        expect(errorCounter.getNumErrors()).toBe(0);
        expect(parser.getCurrentToken().type).toBe(-1);
        const unit = createLexerAndParser(
          "class C { String s = " + source + "; }"
        );
        unit.parser.compilationUnit();
        expect(unit.errorCounter.getNumErrors()).toBe(0);
      }
    }
  }
);
