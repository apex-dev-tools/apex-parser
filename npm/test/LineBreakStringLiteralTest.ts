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
import { CommonTokenStream, ParserRuleContext, TerminalNode } from "antlr4";
import ApexLexer from "../src/antlr/ApexLexer.js";
import { ValueContext } from "../src/antlr/ApexParser.js";
import {
  ApexParserBaseListener,
  ApexParseTreeWalker,
} from "../src/ApexParserFactory.js";
import { createLexer, createLexerAndParser } from "./SyntaxErrorCounter.js";

// A single-quoted string that holds a raw CR or LF is lexed as a
// LineBreakStringLiteral. The platform accepts it as a SOQL or SOSL string
// value and rejects it as an Apex string, so the parser reports it at the Apex
// positions (#191). The platform results behind each case are recorded in that
// issue and in the pull request that closed it.

const LF = "'a\nb'";
const CR = "'a\rb'";
const CRLF = "'a\r\nb'";
const MESSAGE = "line breaks are not allowed in string literals";

type Rule = "compilationUnit" | "query";

function inClass(body: string): string {
  return `public class T {\n  ${body}\n  Integer after = 1;\n}`;
}

function inMethod(statement: string): string {
  return inClass(`void m() { ${statement} }`);
}

function soql(where: string): string {
  return inMethod(`List<Account> a = [SELECT Id FROM Account WHERE ${where}];`);
}

function sosl(returning: string): string {
  return inMethod(
    `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING ${returning}];`
  );
}

function find(opening: string): string {
  return inMethod(
    `List<List<SObject>> r = ${opening} IN ALL FIELDS RETURNING Account];`
  );
}

class Collector extends ApexParserBaseListener {
  lineBreaks: string[] = [];
  likeEscapes: string[] = [];
  values: ValueContext[] = [];

  visitTerminal(node: TerminalNode): void {
    if (node.symbol.type === ApexLexer.LineBreakStringLiteral) {
      this.lineBreaks.push(node.getText());
    } else if (node.symbol.type === ApexLexer.LikeEscapeStringLiteral) {
      this.likeEscapes.push(node.getText());
    }
  }

  enterValue(ctx: ValueContext): void {
    this.values.push(ctx);
  }
}

function parse(source: string, rule: Rule) {
  const { parser, errorCounter } = createLexerAndParser(source);
  const context: ParserRuleContext =
    rule === "compilationUnit" ? parser.compilationUnit() : parser.query();
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);
  return { context, errorCounter, collector };
}

function positionOf(source: string, index: number): [number, number] {
  const before = source.substring(0, index);
  const line = before.split("\n").length;
  return [line, index - (before.lastIndexOf("\n") + 1)];
}

function treeText(context: ParserRuleContext): string {
  return context
    .getText()
    .replace(/<EOF>$/, "")
    .replace(/\s+/g, "");
}

test.each([
  ["LF", LF, ApexLexer.LineBreakStringLiteral],
  ["bare CR", CR, ApexLexer.LineBreakStringLiteral],
  ["CRLF", CRLF, ApexLexer.LineBreakStringLiteral],
  ["line break alone", "'\n'", ApexLexer.LineBreakStringLiteral],
  ["two line breaks", "'a\nb\nc'", ApexLexer.LineBreakStringLiteral],
  ["escape alongside", "'a\\t\nb'", ApexLexer.LineBreakStringLiteral],
  [
    "escaped backslash before the line break",
    "'a\\\\\nb'",
    ApexLexer.LineBreakStringLiteral,
  ],
  // Valid nowhere: Apex rejects the line break and SOQL rejects \s (#183).
  ["space escape alongside", "'a\\s\nb'", ApexLexer.LineBreakStringLiteral],
  ["LIKE escape alongside", "'a\\_\nb'", ApexLexer.LikeEscapeStringLiteral],
  ["no line break", "'ab'", ApexLexer.StringLiteral],
  ["line feed escape", "'a\\nb'", ApexLexer.StringLiteral],
  // The platform treats these as ordinary characters in an Apex string.
  ["raw U+0085", "'a\u0085b'", ApexLexer.StringLiteral],
  ["raw U+2028", "'a\u2028b'", ApexLexer.StringLiteral],
  ["raw U+2029", "'a\u2029b'", ApexLexer.StringLiteral],
])("Lexer: %s is one token of the expected type", (_name, literal, type) => {
  const [lexer, errorCounter] = createLexer(literal);
  const tokens = new CommonTokenStream(lexer);
  tokens.fill();

  expect(errorCounter.getNumErrors()).toBe(0);
  expect(tokens.tokens).toHaveLength(2);
  expect(tokens.tokens[0].type).toBe(type);
  expect(tokens.tokens[0].text).toBe(literal);
});

// [name, source, the text the error is reported at]
type Reported = [string, string, string];

const reported: Reported[] = [
  ["Apex field initializer, LF", inClass(`String value = ${LF};`), LF],
  ["Apex field initializer, bare CR", inClass(`String value = ${CR};`), CR],
  ["Apex field initializer, CRLF", inClass(`String value = ${CRLF};`), CRLF],
  [
    "switch when value",
    inMethod(`switch on s { when ${LF} { } when else { } }`),
    LF,
  ],
  ["annotation value", inClass(`@SuppressWarnings(${LF}) void n() { }`), LF],
  ["bind in a SOQL WHERE", soql(`Name = :(${LF})`), LF],
  ["FIND string, LF", find("[FIND 'ac\nme'"), "'ac\nme'"],
  ["FIND string, bare CR", find("[FIND 'ac\rme'"), "'ac\rme'"],
];

test.each(reported)(
  "Line break string is reported: %s",
  (_name, source, at) => {
    const { context, errorCounter } = parse(source, "compilationUnit");

    expect(errorCounter.errors).toHaveLength(1);
    const [line, column] = positionOf(source, source.indexOf(at));
    expect(errorCounter.errors[0]).toMatchObject({ line, column });
    expect(errorCounter.errors[0].msg).toBe(MESSAGE);

    // Every token, including those after the literal, is in the tree.
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

// [name, source, entry rule, the LineBreakStringLiteral tokens in the tree]
type Accepted = [string, string, Rule, string[]];

const accepted: Accepted[] = [
  ["WHERE =, LF", soql(`Name = ${LF}`), "compilationUnit", [LF]],
  ["WHERE =, bare CR", soql(`Name = ${CR}`), "compilationUnit", [CR]],
  ["WHERE =, CRLF", soql(`Name = ${CRLF}`), "compilationUnit", [CRLF]],
  ["WHERE IN list", soql(`Name IN ('x', ${LF})`), "compilationUnit", [LF]],
  ["WHERE LIKE", soql(`Name LIKE ${LF}`), "compilationUnit", [LF]],
  [
    "HAVING",
    inMethod(
      `List<AggregateResult> a = [SELECT Name FROM Account GROUP BY Name HAVING Name = ${LF}];`
    ),
    "compilationUnit",
    [LF],
  ],
  [
    "standalone query WHERE =",
    `SELECT Id FROM Account WHERE Name = ${LF}`,
    "query",
    [LF],
  ],
  [
    "SOSL RETURNING WHERE =",
    sosl(`Account(Id WHERE Name = ${LF})`),
    "compilationUnit",
    [LF],
  ],
  [
    "SOSL RETURNING WHERE LIKE",
    sosl(`Account(Id WHERE Name LIKE ${LF})`),
    "compilationUnit",
    [LF],
  ],
  [
    "DISTANCE unit",
    soql(`DISTANCE(Loc__c, GEOLOCATION(1, 2), ${LF}) < 10`),
    "compilationUnit",
    [LF],
  ],
  ["FORMULA", soql(`FORMULA(${LF}) = 1`), "compilationUnit", [LF]],
  [
    "SET OPTIONS DATASPACE",
    `SELECT Id FROM Account SET OPTIONS (dataspace = ${LF}, honorEmptyStrings = true)`,
    "query",
    [LF],
  ],
  [
    "SOSL WITH DIVISION",
    sosl(`Account WITH DIVISION = ${LF}`),
    "compilationUnit",
    [LF],
  ],
  [
    "SOSL WITH METADATA",
    sosl(`Account WITH METADATA = ${LF}`),
    "compilationUnit",
    [LF],
  ],
  [
    "SOSL WITH NETWORK =",
    sosl(`Account WITH NETWORK = ${LF}`),
    "compilationUnit",
    [LF],
  ],
  [
    "SOSL WITH NETWORK IN",
    sosl(`Account WITH NETWORK IN ('a', ${LF})`),
    "compilationUnit",
    [LF],
  ],
  // White space before the FIND string is not part of the string.
  [
    "line break between FIND and its string",
    find("[FIND\n  'acme'"),
    "compilationUnit",
    [],
  ],
  [
    "line break between the bracket and FIND",
    find("[\n  FIND 'acme'"),
    "compilationUnit",
    [],
  ],
];

test.each(accepted)(
  "Line break string is accepted: %s",
  (_name, source, rule, expected) => {
    const { context, errorCounter, collector } = parse(source, rule);

    expect(errorCounter.errors).toEqual([]);
    expect(collector.lineBreaks).toEqual(expected);
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

test("LIKE pattern with an escape and a line break is accepted", () => {
  const literal = "'a\\_\nb'";
  const { errorCounter, collector } = parse(
    soql(`Name LIKE ${literal}`),
    "compilationUnit"
  );

  expect(errorCounter.errors).toEqual([]);
  expect(collector.lineBreaks).toEqual([]);
  expect(collector.likeEscapes).toEqual([literal]);
});

test("ValueContext exposes the literal through LineBreakStringLiteral()", () => {
  const { collector } = parse(soql(`Name = ${LF}`), "compilationUnit");

  expect(collector.values).toHaveLength(1);
  expect(collector.values[0].StringLiteral()).toBeNull();
  expect(collector.values[0].LineBreakStringLiteral().getText()).toBe(LF);
});

test("Two line break strings in Apex report two errors", () => {
  const source = inClass(`String a = ${LF};\n  String b = ${CRLF};`);
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column, e.msg])).toEqual([
    [...positionOf(source, source.indexOf(LF)), MESSAGE],
    [...positionOf(source, source.indexOf(CRLF)), MESSAGE],
  ]);
  expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
});

test("A query value does not hide a line break string in Apex", () => {
  const source = inMethod(
    `String s = ${CR}; List<Account> a = [SELECT Id FROM Account WHERE Name = ${LF}];`
  );
  const { errorCounter, collector } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column])).toEqual([
    positionOf(source, source.indexOf(CR)),
  ]);
  expect(collector.lineBreaks).toEqual([CR, LF]);
});

test("Declaration after a line break string is kept", () => {
  const { parser, errorCounter } = createLexerAndParser(
    inClass(`String value = ${LF};`)
  );
  const body = parser
    .compilationUnit()
    .typeDeclaration()
    .classDeclaration()
    .classBody()
    .classBodyDeclaration_list();

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(body.map(d => d.getText())).toEqual([
    "Stringvalue='a\nb';",
    "Integerafter=1;",
  ]);
});

// A ''' literal whose text starts on the opening line is no token of its own.
// It is read as '' then the text as a single-quoted string (#229). Salesforce
// reports one error at the text, that it was expecting a line break there.
// [name, source, the text token, whether its escape is reported]
type Malformed = [string, string, string, boolean];

const malformed: Malformed[] = [
  ["local variable", inMethod(`String s = ''${LF}'';`), LF, false],
  ["local variable, bare CR", inMethod(`String s = ''${CR}'';`), CR, false],
  ["local variable, CRLF", inMethod(`String s = ''${CRLF}'';`), CRLF, false],
  ["return", inMethod(`return ''${LF}'';`), LF, false],
  ["assignment", inMethod(`s = ''${LF}'';`), LF, false],
  ["method argument", inMethod(`g(1, ''${LF}'');`), LF, false],
  ["field initializer", inClass(`String s = ''${LF}'';`), LF, false],
  [
    "switch when value",
    inMethod(`switch on s { when ''${LF}'' { } }`),
    LF,
    false,
  ],
  ["query bind", soql(`Name = :(''${LF}'')`), LF, false],
  ["one line", inMethod("String s = '''ab''';"), "'ab'", false],
  [
    "spaces before the line break",
    inMethod("String s = '''  \nab''';"),
    "'  \nab'",
    false,
  ],
  [
    "invalid escape, one line",
    inMethod("String s = '''a\\qb''';"),
    "'a\\qb'",
    true,
  ],
  [
    "invalid escape, LF",
    inMethod("String s = '''a\\q\nb''';"),
    "'a\\q\nb'",
    false,
  ],
  [
    "LIKE escape, LF",
    inMethod("String s = '''a\\_\nb''';"),
    "'a\\_\nb'",
    false,
  ],
  // Valid in a ''' literal once its opening is fixed.
  ["continuation", inMethod("String s = '''a\\\nb''';"), "'a\\\nb'", false],
  [
    "continuation, CRLF",
    inMethod("String s = '''a\\\r\nb''';"),
    "'a\\\r\nb'",
    false,
  ],
  [
    "continuation, spaces and tab",
    inMethod("String s = '''a\\ \t\nb''';"),
    "'a\\ \t\nb'",
    false,
  ],
  [
    "continuation at the end",
    inMethod("String s = '''a\\\n''';"),
    "'a\\\n'",
    false,
  ],
  ["unclosed", inMethod("String s = '''a\nb;"), "'a\nb;", false],
];

test.each(malformed)(
  "Malformed ''' literal is not reported for its line break: %s",
  (_name, source, text, escapeReported) => {
    const { errorCounter } = parse(source, "compilationUnit");
    const [line, column] = positionOf(source, source.indexOf(`''${text}`) + 2);
    const messages = errorCounter.errors.map(e => e.msg);

    expect(messages).not.toContain(MESSAGE);
    // The syntax error at the text.
    expect(
      errorCounter.errors.filter(
        e =>
          e.line === line &&
          e.column === column &&
          !e.msg.startsWith("invalid string literal")
      ).length
    ).toBeGreaterThan(0);
    expect(
      messages.filter(m => m.startsWith("invalid string literal"))
    ).toHaveLength(escapeReported ? 1 : 0);
  }
);

test.each([
  ["after an unrelated error", "x y z; ", LF, ""],
  ["invalid escape", "", "'a\\q\nb'", ""],
  ["closed literal", "", LF, "''"],
])(
  "Line break in a merge operand is still reported: %s",
  (_name, before, text, close) => {
    const source = inMethod(`${before}merge ''${text}${close};`);
    const { errorCounter } = parse(source, "compilationUnit");

    expect(
      errorCounter.errors.map(e => [e.line, e.column, e.msg])
    ).toContainEqual([...positionOf(source, source.indexOf(text)), MESSAGE]);
  }
);

test("Malformed ''' literal in a statement gives only the syntax errors", () => {
  const source =
    "class A {\n  void f() {\n    String s = '''abc\ndef''';\n  }\n}";
  const { errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column, e.msg])).toEqual([
    [3, 17, "missing ';' at ''abc\\ndef''"],
    [4, 4, "extraneous input '''' expecting ';'"],
  ]);
});

test.each([
  ["argument list", inMethod(`g('', ${LF});`)],
  ["argument list, no space", inMethod(`g('',${LF});`)],
  ["list initializer", inMethod(`l = new List<String>{'',${LF}};`)],
  ["concatenation", inMethod(`s = ''+${LF};`)],
  ["next statement", inMethod(`s = '';t = ${LF};`)],
  // The only rule that takes two expressions in a row, so there is no other
  // error to rely on.
  ["merge operands", inMethod(`merge ''${LF};`)],
  ["merge operands, access level", inMethod(`merge as user ''${LF};`)],
  ["merge operand, longer expression", inMethod(`merge a + ''${LF} + b;`)],
])(
  "Line break string after an empty string is still reported: %s",
  (_name, source) => {
    const { errorCounter } = parse(source, "compilationUnit");

    expect(errorCounter.errors.map(e => [e.line, e.column, e.msg])).toEqual([
      [...positionOf(source, source.indexOf(LF)), MESSAGE],
    ]);
  }
);

test.each([
  ["space", " "],
  ["line break", "\n"],
  ["comment", "/**/"],
])(
  "Empty string and a separate string is still a syntax error: %s between",
  (_name, separator) => {
    const source = inMethod(`String s = ''${separator}${LF};`);
    const { errorCounter } = parse(source, "compilationUnit");

    expect(errorCounter.getNumErrors()).toBeGreaterThan(0);
  }
);
