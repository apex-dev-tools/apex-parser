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
import ApexLexer from "../src/antlr/ApexLexer.js";
import { SoslLiteralContext } from "../src/antlr/ApexParser.js";
import {
  ApexParserBaseListener,
  ApexParseTreeWalker,
} from "../src/ApexParserFactory.js";
import { createLexer, createLexerAndParser } from "./SyntaxErrorCounter.js";

// The search string of an inline [FIND '...'] is one of the single-quoted
// string tokens, after LBRACK and FIND. The platform reads it as a query string
// value. It accepts the Apex escapes, without the space escape, and rejects a
// backslash before a SOSL reserved character (#201). It rejects a raw line
// break too. White space and comments can sit before the string (#212). The
// platform results behind each case are recorded in those issues and in the
// pull requests that closed them.

const BS = "\\";
const TAIL = " IN ALL FIELDS RETURNING Account LIMIT 1]";
const FIND = "[FIND ";
const LINE_BREAK_MESSAGE = "line breaks are not allowed in string literals";

type StringToken =
  | "StringLiteral"
  | "LineBreakStringLiteral"
  | "InvalidStringLiteral"
  | "LikeEscapeStringLiteral"
  | "MultilineStringLiteral";

const STRING_TOKENS: StringToken[] = [
  "StringLiteral",
  "LineBreakStringLiteral",
  "InvalidStringLiteral",
  "LikeEscapeStringLiteral",
  "MultilineStringLiteral",
];

function inClass(query: string): string {
  return `public class T {\n  void m() { List<List<SObject>> r = ${query}; }\n  Integer after = 1;\n}`;
}

function quoted(text: string): string {
  return `'${text}'`;
}

class Collector extends ApexParserBaseListener {
  sosl: SoslLiteralContext[] = [];
  fields = 0;

  enterSoslLiteral(ctx: SoslLiteralContext): void {
    this.sosl.push(ctx);
  }

  enterFieldDeclaration(): void {
    this.fields++;
  }
}

// Parses a query that opens with the prefix and then the search string, and
// gives the position of the string, which is where an error is reported.
function parse(prefix: string, literal: string, tail = TAIL) {
  const source = inClass(prefix + literal + tail);
  const { parser, errorCounter } = createLexerAndParser(source);
  const context = parser.compilationUnit();
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);
  const index = source.indexOf(prefix + literal) + prefix.length;
  const before = source.substring(0, index);
  const line = before.split("\n").length;
  const column = index - (before.lastIndexOf("\n") + 1);
  return { errors: errorCounter.errors, collector, line, column };
}

// The search string is kept as the one token named, the clauses after it are
// parsed and so is the member after the query.
function expectFindString(
  collector: Collector,
  literal: string,
  token: StringToken
): void {
  expect(collector.sosl.length).toEqual(1);
  const sosl = collector.sosl[0];
  expect(sosl.LBRACK().getText()).toEqual("[");
  expect(sosl.FIND().getText().toLowerCase()).toEqual("find");
  for (const name of STRING_TOKENS) {
    const node = sosl[name]();
    if (name === token) expect(node?.getText()).toEqual(literal);
    else expect(node).toBeNull();
  }
  expect(sosl.boundExpression()).toBeNull();
  expect(sosl.soslClauses().getText()).toEqual(
    "INALLFIELDSRETURNINGAccountLIMIT1"
  );
  expect(collector.fields).toEqual(1);
}

const ACCEPTED: [string, string][] = [
  ["no escape", "acme"],
  ["empty string", ""],
  ["newline escape", `ac${BS}nme`],
  ["tab escape", `ac${BS}tme`],
  ["carriage return escape", `ac${BS}rme`],
  ["backspace escape", `ac${BS}bme`],
  ["form feed escape", `ac${BS}fme`],
  ["upper case escape", `ac${BS}Nme`],
  ["unicode escape", `ac${BS}u0041me`],
  ["upper case unicode escape", `ac${BS}U0041me`],
  ["unicode escape with upper case digits", `ac${BS}u00E9me`],
  ["escaped double quote", `ac${BS}"me`],
  ["escaped quote", `ac${BS}'me`],
  ["escaped backslash", `ac${BS}${BS}me`],
  ["escaped backslash then ?", `ac${BS}${BS}?me`],
  ["escaped backslash then -", `ac${BS}${BS}-me`],
  ["escaped backslash then s", `ac${BS}${BS}sme`],
];

test.each(ACCEPTED)("FIND string accepted: %s", (_name, text) => {
  const { errors, collector } = parse(FIND, quoted(text));

  expect(errors).toEqual([]);
  expectFindString(collector, quoted(text), "StringLiteral");
});

const OPENINGS: [string, string][] = [
  ["no white space before the string", "[FIND"],
  ["lower case, no white space", "[find"],
  ["tab before the string", "[FIND\t"],
  ["line break before the string", "[FIND\n  "],
  ["white space after the bracket", "[ FIND "],
  ["block comment before the string", "[FIND /* c */ "],
  ["empty block comment and no white space", "[FIND/**/"],
  ["line comment before the string", "[FIND // c\n "],
  ["block comment after the bracket", "[/* c */FIND "],
  ["comment holding a quote", "[FIND /* it's */ "],
  ["line comment holding a quote", "[FIND // it's\n "],
];

// White space and comments go to their own channels, so the opening is the
// same three tokens however it is laid out. A class with a comment here
// compiles on the platform (#212).
test.each(OPENINGS)("FIND opening accepted: %s", (_name, prefix) => {
  const { errors, collector } = parse(prefix, "'acme'");

  expect(errors).toEqual([]);
  expectFindString(collector, "'acme'", "StringLiteral");
});

test("Comment after the FIND string is accepted", () => {
  const { errors, collector } = parse(FIND, "'acme'", ` /* c */${TAIL}`);

  expect(errors).toEqual([]);
  expectFindString(collector, "'acme'", "StringLiteral");
});

const RESERVED = [
  "?",
  "-",
  "+",
  "&",
  "|",
  "!",
  "(",
  ")",
  "{",
  "}",
  "^",
  "~",
  "*",
  ":",
];

// The token the lexer forms depends on the escape. A StringLiteral can hold the
// space escape, which is valid in Apex, so the type alone does not say whether
// the search string is accepted.
const REJECTED: [string, string, StringToken][] = [
  ...RESERVED.map((c): [string, string, StringToken] => [
    `reserved character ${c}`,
    `ac${BS}${c}me`,
    "InvalidStringLiteral",
  ]),
  ["unknown escape", `ac${BS}qme`, "InvalidStringLiteral"],
  ["space escape", `ac${BS}sme`, "StringLiteral"],
  ["upper case space escape", `ac${BS}Sme`, "StringLiteral"],
  ["LIKE escape underscore", `ac${BS}_me`, "LikeEscapeStringLiteral"],
  ["LIKE escape percent", `ac${BS}%me`, "LikeEscapeStringLiteral"],
  ["truncated unicode escape", `ac${BS}u00`, "InvalidStringLiteral"],
  ["unicode escape with a bad digit", `ac${BS}u00zzme`, "InvalidStringLiteral"],
  ["two bad escapes", `a${BS}qb${BS}?c`, "InvalidStringLiteral"],
  ["good escape then bad escape", `a${BS}nb${BS}?c`, "InvalidStringLiteral"],
  ["good escape then space escape", `a${BS}nb${BS}sc`, "StringLiteral"],
];

test.each(REJECTED)("FIND string reported: %s", (_name, text, token) => {
  const literal = quoted(text);
  const { errors, collector, line, column } = parse(FIND, literal);

  // One error, at the string and not at the bracket before it.
  expect(errors).toEqual([
    { line, column, msg: `invalid string literal ${literal}` },
  ]);
  expectFindString(collector, literal, token);
});

const LINE_BREAKS: [string, string, StringToken][] = [
  ["line break", "ac\nme", "LineBreakStringLiteral"],
  ["carriage return", "ac\rme", "LineBreakStringLiteral"],
  ["bad escape and a line break", `a${BS}qc\nme`, "InvalidStringLiteral"],
  ["backslash before a line break", `ac${BS}\nme`, "InvalidStringLiteral"],
  ["space escape and a line break", `a${BS}sc\nme`, "LineBreakStringLiteral"],
  ["LIKE escape and a line break", `a${BS}_c\nme`, "LikeEscapeStringLiteral"],
];

// A line break takes precedence over a bad escape, as it does on the platform.
test.each(LINE_BREAKS)("FIND string reported: %s", (_name, text, token) => {
  const literal = quoted(text);
  const { errors, collector, line, column } = parse(FIND, literal);

  expect(errors).toEqual([{ line, column, msg: LINE_BREAK_MESSAGE }]);
  expectFindString(collector, literal, token);
});

// The rules for the string are the same with a comment before it (#212).
test("FIND string after a comment is checked the same way", () => {
  const prefix = "[FIND /* c */ ";

  const accepted = parse(prefix, `'ac${BS}nme'`);
  expect(accepted.errors).toEqual([]);
  expectFindString(accepted.collector, `'ac${BS}nme'`, "StringLiteral");

  const escape = parse(prefix, `'ac${BS}?me'`);
  expect(escape.errors).toEqual([
    {
      line: escape.line,
      column: escape.column,
      msg: `invalid string literal 'ac${BS}?me'`,
    },
  ]);
  expectFindString(escape.collector, `'ac${BS}?me'`, "InvalidStringLiteral");

  const lineBreak = parse(prefix, "'ac\nme'");
  expect(lineBreak.errors).toEqual([
    {
      line: lineBreak.line,
      column: lineBreak.column,
      msg: LINE_BREAK_MESSAGE,
    },
  ]);
  expectFindString(lineBreak.collector, "'ac\nme'", "LineBreakStringLiteral");
});

// A multiline literal is reported as it is at the other query string positions.
test("FIND string reported: multiline literal", () => {
  const literal = "'''\nacme'''";
  const { errors, collector, line, column } = parse(FIND, literal);

  expect(errors).toEqual([
    {
      line,
      column,
      msg: "multiline string literal is not allowed in SOQL or SOSL",
    },
  ]);
  expectFindString(collector, literal, "MultilineStringLiteral");
});

test("Class from the issue parses with no error", () => {
  const { parser, errorCounter } = createLexerAndParser(
    "public class C {\n  Object o = [FIND /* c */ 'acme' IN ALL FIELDS RETURNING Account];\n}"
  );
  const context = parser.compilationUnit();
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);

  expect(errorCounter.errors).toEqual([]);
  expect(collector.sosl.length).toEqual(1);
  expect(collector.sosl[0].StringLiteral()?.getText()).toEqual("'acme'");
  expect(collector.fields).toEqual(1);
});

const BINDS: [string, string][] = [
  ["bind", "[FIND :term"],
  ["bind after a comment", "[FIND /* c */ :term"],
  ["bind to a string in brackets", "[FIND /* c */ :('acme')"],
];

test.each(BINDS)("FIND %s is unaffected", (_name, opening) => {
  const { errors, collector } = parse(opening, "");

  expect(errors).toEqual([]);
  expect(collector.sosl.length).toEqual(1);
  const sosl = collector.sosl[0];
  for (const name of STRING_TOKENS) expect(sosl[name]()).toBeNull();
  expect(sosl.boundExpression()).not.toBeNull();
  expect(collector.fields).toEqual(1);
});

test("FIND opening is a bracket, a keyword and a string token", () => {
  const [lexer, errorCounter] = createLexer(`[FIND 'ac${BS}?me' IN`);
  const tokens = lexer.getAllTokens().filter(t => t.channel === 0);

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(tokens.map(t => t.type)).toEqual([
    ApexLexer.LBRACK,
    ApexLexer.FIND,
    ApexLexer.InvalidStringLiteral,
    ApexLexer.IN,
  ]);
  expect(tokens[2].text).toEqual(`'ac${BS}?me'`);
});

// The brace form is the API format and the separate FindLiteralAlt token. The
// REST search endpoint and Search.query accept a backslash before a reserved
// character there and reject the Apex escapes, the reverse of the quote form.
function parseAlt(term: string) {
  const opening = `[FIND {${term}}`;
  const { parser, errorCounter } = createLexerAndParser(
    `${opening} IN ALL FIELDS RETURNING Account(Id) LIMIT 1]`
  );
  const context = parser.soslLiteralAlt();
  return { opening, context, errors: errorCounter.errors };
}

const BRACE_ACCEPTED: [string, string][] = [
  ...[...RESERVED, '"', "'", BS].map((c): [string, string] => [
    `backslash before ${c}`,
    `ac${BS}${c}me`,
  ]),
  ["no escape", "acme"],
  ["reserved character with no backslash", "ac?me"],
  ["raw line break", "ac\nme"],
];

test.each(BRACE_ACCEPTED)("Brace form accepted: %s", (_name, term) => {
  const { opening, context, errors } = parseAlt(term);

  expect(errors).toEqual([]);
  expect(context.FindLiteralAlt().getText()).toEqual(opening);
});

const BRACE_REJECTED: [string, string][] = [
  ["newline escape", `ac${BS}nme`],
  ["unknown escape", `ac${BS}qme`],
  ["space escape", `ac${BS}sme`],
];

test.each(BRACE_REJECTED)("Brace form rejected: %s", (_name, term) => {
  const { errors } = parseAlt(term);

  expect(errors.length).toBeGreaterThan(0);
});
