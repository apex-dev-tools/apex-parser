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

// The search string of an inline [FIND '...'] is part of the FindLiteral token.
// The platform reads it as a query string value. It accepts the Apex escapes,
// without the space escape, and rejects a backslash before a SOSL reserved
// character (#201). The platform results behind each case are recorded in that
// issue and in the pull request that closed it.

const BS = "\\";
const TAIL = " IN ALL FIELDS RETURNING Account LIMIT 1]";

function inClass(opening: string): string {
  return `public class T {\n  void m() { List<List<SObject>> r = ${opening}${TAIL}; }\n  Integer after = 1;\n}`;
}

function find(text: string): string {
  return `[FIND '${text}'`;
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

function parse(opening: string) {
  const source = inClass(opening);
  const { parser, errorCounter } = createLexerAndParser(source);
  const context = parser.compilationUnit();
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);
  const index = source.indexOf(opening);
  const before = source.substring(0, index);
  const line = before.split("\n").length;
  const column = index - (before.lastIndexOf("\n") + 1);
  return { errors: errorCounter.errors, collector, line, column };
}

// The FindLiteral is kept, the clauses after it are parsed and so is the
// member after the query.
function expectFindLiteral(collector: Collector, opening: string): void {
  expect(collector.sosl.length).toEqual(1);
  const sosl = collector.sosl[0];
  expect(sosl.FindLiteral()?.getText()).toEqual(opening);
  expect(sosl.boundExpression()).toBeNull();
  expect(sosl.soslClauses().getText()).toEqual(
    "INALLFIELDSRETURNINGAccountLIMIT1"
  );
  expect(collector.fields).toEqual(1);
}

const ACCEPTED: [string, string][] = [
  ["no escape", find("acme")],
  ["empty string", find("")],
  ["newline escape", find(`ac${BS}nme`)],
  ["tab escape", find(`ac${BS}tme`)],
  ["carriage return escape", find(`ac${BS}rme`)],
  ["backspace escape", find(`ac${BS}bme`)],
  ["form feed escape", find(`ac${BS}fme`)],
  ["upper case escape", find(`ac${BS}Nme`)],
  ["unicode escape", find(`ac${BS}u0041me`)],
  ["upper case unicode escape", find(`ac${BS}U0041me`)],
  ["unicode escape with upper case digits", find(`ac${BS}u00E9me`)],
  ["escaped double quote", find(`ac${BS}"me`)],
  ["escaped quote", find(`ac${BS}'me`)],
  ["escaped backslash", find(`ac${BS}${BS}me`)],
  ["escaped backslash then ?", find(`ac${BS}${BS}?me`)],
  ["escaped backslash then -", find(`ac${BS}${BS}-me`)],
  ["escaped backslash then s", find(`ac${BS}${BS}sme`)],
  ["no white space before the string", "[FIND'acme'"],
  ["lower case, no white space", "[find'acme'"],
  ["tab before the string", "[FIND\t'acme'"],
  ["line break before the string", "[FIND\n  'acme'"],
  ["white space after the bracket", "[ FIND 'acme'"],
];

test.each(ACCEPTED)("FIND string accepted: %s", (_name, opening) => {
  const { errors, collector } = parse(opening);

  expect(errors).toEqual([]);
  expectFindLiteral(collector, opening);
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

const REJECTED: [string, string][] = [
  ...RESERVED.map((c): [string, string] => [
    `reserved character ${c}`,
    `ac${BS}${c}me`,
  ]),
  ["unknown escape", `ac${BS}qme`],
  ["space escape", `ac${BS}sme`],
  ["upper case space escape", `ac${BS}Sme`],
  ["LIKE escape underscore", `ac${BS}_me`],
  ["LIKE escape percent", `ac${BS}%me`],
  ["truncated unicode escape", `ac${BS}u00`],
  ["unicode escape with a bad digit", `ac${BS}u00zzme`],
  ["two bad escapes", `a${BS}qb${BS}?c`],
  ["good escape then bad escape", `a${BS}nb${BS}?c`],
];

test.each(REJECTED)("FIND string reported: %s", (_name, text) => {
  const opening = find(text);
  const { errors, collector, line, column } = parse(opening);

  // One error, at the FindLiteral token, naming the string and not the
  // bracket and keyword before it.
  expect(errors).toEqual([
    { line, column, msg: `invalid string literal '${text}'` },
  ]);
  expectFindLiteral(collector, opening);
});

const LINE_BREAKS: [string, string][] = [
  ["line break", "ac\nme"],
  ["bad escape and a line break", `a${BS}qc\nme`],
  ["backslash before a line break", `ac${BS}\nme`],
];

// A line break takes precedence over a bad escape, as it does on the platform.
test.each(LINE_BREAKS)("FIND string reported: %s", (_name, text) => {
  const opening = find(text);
  const { errors, collector, line, column } = parse(opening);

  expect(errors).toEqual([
    { line, column, msg: "line breaks are not allowed in string literals" },
  ]);
  expectFindLiteral(collector, opening);
});

const COMMENTS: [string, string][] = [
  ["block comment before the string", "[FIND /* c */ 'acme'"],
  ["line comment before the string", "[FIND // c\n 'acme'"],
  ["block comment after the bracket", "[/* c */FIND 'acme'"],
];

// The platform rejects a comment here. The FindLiteral token does not match,
// so the string is read as a bind with its colon missing.
test.each(COMMENTS)("FIND string rejected: %s", (_name, opening) => {
  const { errors, collector } = parse(opening);

  expect(errors.map(e => e.msg)).toEqual(["missing ':' at ''acme''"]);
  expect(collector.sosl[0].FindLiteral()).toBeNull();
  expect(collector.fields).toEqual(1);
});

test("FIND bind is unaffected", () => {
  const { errors, collector } = parse("[FIND :term");

  expect(errors).toEqual([]);
  expect(collector.sosl[0].FindLiteral()).toBeNull();
  expect(collector.sosl[0].boundExpression()).not.toBeNull();
});

test("FIND string with a rejected escape is one FindLiteral token", () => {
  const [lexer, errorCounter] = createLexer(`[FIND 'ac${BS}?me' IN`);
  const tokens = lexer.getAllTokens().filter(t => t.channel === 0);

  expect(errorCounter.getNumErrors()).toEqual(0);
  expect(tokens.map(t => t.type)).toEqual([
    ApexLexer.FindLiteral,
    ApexLexer.IN,
  ]);
  expect(tokens[0].text).toEqual(`[FIND 'ac${BS}?me'`);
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
