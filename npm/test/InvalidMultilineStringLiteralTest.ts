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
import {
  ApexParserBaseListener,
  ApexParseTreeWalker,
} from "../src/ApexParserFactory.js";
import {
  createLexer,
  createLexerAndParser,
  invalidStringMessage,
} from "./SyntaxErrorCounter.js";

// A ''' multiline literal with a backslash the platform rejects is kept as one
// InvalidMultilineStringLiteral token and reported once by the parser (#211).
// As an Apex string that is an invalid string literal. As a SOQL or SOSL string
// value it is reported as any multiline literal is there. The platform results
// behind the cases are in that issue and in the pull request that closed it.

const BS = "\\";
const BAD = `'''\nab${BS}qc'''`;
const TRUNCATED = `'''\nab${BS}u00'''`;
const LIKE = `'''\nab${BS}_c'''`;
const QUERY_MESSAGE = "multiline string literal is not allowed in SOQL or SOSL";

function inClass(body: string): string {
  return `public class T {\n  ${body}\n  Integer after = 1;\n}`;
}

function inMethod(statement: string): string {
  return inClass(`void m() { ${statement} }`);
}

function soql(where: string): string {
  return inMethod(
    `List<Account> a = [SELECT Id FROM Account WHERE ${where} LIMIT 1];`
  );
}

function sosl(returning: string): string {
  return inMethod(
    `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING ${returning}];`
  );
}

class Collector extends ApexParserBaseListener {
  invalid: string[] = [];
  fields = 0;

  visitTerminal(node: TerminalNode): void {
    if (node.symbol.type === ApexLexer.InvalidMultilineStringLiteral) {
      this.invalid.push(node.getText());
    }
  }

  enterFieldDeclaration(): void {
    this.fields++;
  }
}

function parse(source: string) {
  const { parser, errorCounter } = createLexerAndParser(source);
  const context: ParserRuleContext = parser.compilationUnit();
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);
  return { context, errors: errorCounter.errors, collector };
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

function lex(source: string) {
  const [lexer, errorCounter] = createLexer(source);
  const tokens = new CommonTokenStream(lexer);
  tokens.fill();
  return { tokens: tokens.tokens, errors: errorCounter.getNumErrors() };
}

test.each([
  ["unknown escape", BAD],
  ["backslash before a digit", `'''\nab${BS}0c'''`],
  ["truncated unicode escape", TRUNCATED],
  ["unicode escape with a bad digit", `'''\nab${BS}u00zzc'''`],
  ["LIKE escape underscore", LIKE],
  ["LIKE escape percent", `'''\nab${BS}%c'''`],
  ["CRLF after the opening quotes", `'''\r\nab${BS}qc'''`],
  ["invalid escape after valid ones", `'''\na${BS}nb${BS}sc${BS}qd'''`],
  ["invalid escape on a later line", `'''\nab\ncd${BS}qe\n'''`],
  ["quote in the body", `'''\nit's ${BS}q'''`],
  ["two quotes in the body", `'''\na''b${BS}q'''`],
  ["backslash before a space and text", `'''\nhello ${BS} x\nworld'''`],
  ["invalid escape after a continuation", `'''\nhello ${BS}\n${BS}q'''`],
])("Lexer: %s is one InvalidMultilineStringLiteral", (_name, literal) => {
  const { tokens, errors } = lex(literal);

  expect(errors).toBe(0);
  expect(tokens).toHaveLength(2);
  expect(tokens[0].type).toBe(ApexLexer.InvalidMultilineStringLiteral);
  expect(tokens[0].text).toBe(literal);
});

// The fallback rule matches the same span as MultilineStringLiteral for a
// literal that rule takes, and the first declared wins.
test.each([
  ["no escape", "'''\nabc'''"],
  ["newline escape", `'''\nab${BS}nc'''`],
  ["space escape", `'''\nab${BS}sc'''`],
  ["unicode escape", `'''\nab${BS}u0041c'''`],
  ["escaped backslash then q", `'''\nab${BS}${BS}qc'''`],
  ["escaped quote", `'''\nab${BS}'c'''`],
  ["line continuation", `'''\nab${BS}\nc'''`],
  ["line continuation after spaces", `'''\nab${BS} \t\nc'''`],
  ["quote in the body", "'''\nit's'''"],
])("Lexer: %s stays a MultilineStringLiteral", (_name, literal) => {
  const { tokens, errors } = lex(literal);

  expect(errors).toBe(0);
  expect(tokens).toHaveLength(2);
  expect(tokens[0].type).toBe(ApexLexer.MultilineStringLiteral);
  expect(tokens[0].text).toBe(literal);
});

test("Lexer: an invalid literal ends at its own closing quotes", () => {
  const { tokens, errors } = lex(`${BAD} + '''\nok'''`);

  expect(errors).toBe(0);
  expect(tokens.filter(t => t.channel === 0).map(t => t.type)).toEqual([
    ApexLexer.InvalidMultilineStringLiteral,
    ApexLexer.ADD,
    ApexLexer.MultilineStringLiteral,
    ApexLexer.EOF,
  ]);
  expect(tokens[0].text).toBe(BAD);
});

// A valid literal is not carried on to the closing quotes of a later one by
// the fallback rule.
test("Lexer: a valid literal before an invalid one keeps its own span", () => {
  const valid = "'''\nok'''";
  const { tokens, errors } = lex(`${valid} + 'x${BS}q' + ${BAD}`);

  expect(errors).toBe(0);
  expect(tokens.filter(t => t.channel === 0).map(t => t.type)).toEqual([
    ApexLexer.MultilineStringLiteral,
    ApexLexer.ADD,
    ApexLexer.InvalidStringLiteral,
    ApexLexer.ADD,
    ApexLexer.InvalidMultilineStringLiteral,
    ApexLexer.EOF,
  ]);
  expect(tokens[0].text).toBe(valid);
});

// The opening is the same as for MultilineStringLiteral, so these are still
// not one token.
test.each([
  ["no line break after the opening quotes", `'''ab${BS}qc'''`],
  ["bare CR after the opening quotes", `'''\rab${BS}qc'''`],
  ["no closing quotes", `'''\nab${BS}qc`],
])("Lexer: %s is not an InvalidMultilineStringLiteral", (_name, source) => {
  const { tokens } = lex(source);

  expect(
    tokens.every(t => t.type !== ApexLexer.InvalidMultilineStringLiteral)
  ).toBe(true);
});

// [name, source, the literal that is reported]
type Case = [string, string, string];

const apex: Case[] = [
  ["Apex field initializer", inClass(`String value = ${BAD};`), BAD],
  [
    "Apex field initializer, truncated unicode escape",
    inClass(`String value = ${TRUNCATED};`),
    TRUNCATED,
  ],
  [
    "Apex field initializer, LIKE escape",
    inClass(`String value = ${LIKE};`),
    LIKE,
  ],
  ["method argument", inMethod(`System.debug(${BAD});`), BAD],
  [
    "switch when value",
    inMethod(`switch on s { when ${BAD} { } when else { } }`),
    BAD,
  ],
  ["annotation value", inClass(`@SuppressWarnings(${BAD}) void n() { }`), BAD],
  ["bind in a SOQL WHERE", soql(`Name = :(${BAD})`), BAD],
];

test.each(apex)(
  "Invalid multiline literal is reported as an Apex string: %s",
  (_name, source, literal) => {
    const { context, errors, collector } = parse(source);

    const [line, column] = positionOf(source, source.indexOf(literal));
    expect(errors).toEqual([
      { line, column, msg: invalidStringMessage(literal) },
    ]);
    expect(collector.invalid).toEqual([literal]);

    // Every token, including those after the literal, is in the tree.
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

const query: Case[] = [
  ["WHERE =", soql(`Name = ${BAD}`), BAD],
  ["WHERE LIKE", soql(`Name LIKE ${LIKE}`), LIKE],
  ["WHERE IN list", soql(`Name IN ('x', ${BAD})`), BAD],
  [
    "DISTANCE unit",
    soql(`DISTANCE(Loc__c, GEOLOCATION(1, 2), ${BAD}) < 10`),
    BAD,
  ],
  [
    "FIND search string",
    inMethod(
      `List<List<SObject>> r = [FIND ${BAD} IN ALL FIELDS RETURNING Account];`
    ),
    BAD,
  ],
  ["FORMULA argument", soql(`FORMULA(${BAD}) = 1`), BAD],
  ["SOSL RETURNING WHERE", sosl(`Account(Id WHERE Name = ${BAD})`), BAD],
  ...["DIVISION", "NETWORK", "PRICEBOOKID", "METADATA"].map((option): Case => [
    `SOSL WITH ${option}`,
    sosl(`Account WITH ${option} = ${BAD}`),
    BAD,
  ]),
  ["SOSL WITH NETWORK IN", sosl(`Account WITH NETWORK IN ('a', ${BAD})`), BAD],
];

// A multiline literal is rejected at these positions whatever it holds, so the
// literal is reported once, as a multiline literal, and not for its escape.
test.each(query)(
  "Invalid multiline literal is reported as a query value: %s",
  (_name, source, literal) => {
    const { context, errors, collector } = parse(source);

    const [line, column] = positionOf(source, source.indexOf(literal));
    expect(errors).toEqual([{ line, column, msg: QUERY_MESSAGE }]);
    expect(collector.invalid).toEqual([literal]);
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

test("Declaration after an invalid multiline literal is kept", () => {
  // The class from #211.
  const source = `public class C {\n  String s = '''\nab${BS}qc''';\n  Integer after = 1;\n}`;
  const { errors, collector } = parse(source);

  expect(errors).toEqual([
    { line: 2, column: 13, msg: invalidStringMessage(BAD) },
  ]);
  expect(collector.invalid).toEqual([BAD]);
  expect(collector.fields).toBe(2);
});

test("Two invalid multiline literals are reported separately", () => {
  const second = `'''\ncd${BS}0'''`;
  const source = inClass(`String a = ${BAD};\n  String b = ${second};`);
  const { errors, collector } = parse(source);

  expect(errors.map(e => e.msg)).toEqual([
    invalidStringMessage(BAD),
    invalidStringMessage(second),
  ]);
  expect(collector.invalid).toEqual([BAD, second]);
  expect(collector.fields).toBe(3);
});
