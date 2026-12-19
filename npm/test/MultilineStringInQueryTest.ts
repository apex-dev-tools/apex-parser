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
import { ParserRuleContext } from "antlr4";
import { ValueContext } from "../src/antlr/ApexParser.js";
import {
  ApexParserBaseListener,
  ApexParseTreeWalker,
} from "../src/ApexParserFactory.js";
import { createLexerAndParser } from "./SyntaxErrorCounter.js";

// The platform rejects a ''' multiline string literal as a SOQL or SOSL string
// value. It is kept in the tree and reported once by the parser (#192). A
// multiline literal in a query is valid only inside a bind, where it is an
// Apex expression. The platform results behind each case are in that issue.

const MULTILINE = "'''\nab'''";
const MESSAGE = "multiline string literal is not allowed in SOQL or SOSL";

type Rule = "compilationUnit" | "query";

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
  values: ValueContext[] = [];

  enterValue(ctx: ValueContext): void {
    this.values.push(ctx);
  }
}

function parse(source: string, rule: Rule) {
  const { parser, errorCounter } = createLexerAndParser(source);
  const context: ParserRuleContext =
    rule === "compilationUnit" ? parser.compilationUnit() : parser.query();
  return { context, errorCounter };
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

// [name, source, entry rule, the literal that is reported]
type Reported = [string, string, Rule, string];

const reported: Reported[] = [
  ["WHERE =", soql(`Name = ${MULTILINE}`), "compilationUnit", MULTILINE],
  ["WHERE LIKE", soql(`Name LIKE ${MULTILINE}`), "compilationUnit", MULTILINE],
  [
    "WHERE IN list",
    soql(`Name IN ('x', ${MULTILINE})`),
    "compilationUnit",
    MULTILINE,
  ],
  [
    "DISTANCE unit",
    soql(`DISTANCE(Loc__c, GEOLOCATION(1, 2), ${MULTILINE}) < 10`),
    "compilationUnit",
    MULTILINE,
  ],
  [
    "FORMULA argument",
    soql(`FORMULA(${MULTILINE}) = 1`),
    "compilationUnit",
    MULTILINE,
  ],
  [
    "SOSL RETURNING WHERE",
    sosl(`Account(Id WHERE Name = ${MULTILINE})`),
    "compilationUnit",
    MULTILINE,
  ],
  ...["DIVISION", "NETWORK", "PRICEBOOKID", "METADATA"].map(
    (option): Reported => [
      `SOSL WITH ${option}`,
      sosl(`Account WITH ${option} = ${MULTILINE}`),
      "compilationUnit",
      MULTILINE,
    ]
  ),
  [
    "SOSL WITH NETWORK IN",
    sosl(`Account WITH NETWORK IN ('a', ${MULTILINE})`),
    "compilationUnit",
    MULTILINE,
  ],
  [
    "standalone query",
    `SELECT Id FROM Account WHERE Name = ${MULTILINE} LIMIT 1`,
    "query",
    MULTILINE,
  ],
  [
    "SET OPTIONS dataspace",
    `SELECT Id FROM Account SET OPTIONS (dataspace = ${MULTILINE}, honorEmptyStrings = true)`,
    "query",
    MULTILINE,
  ],
];

test.each(reported)(
  "Multiline string literal is reported: %s",
  (_name, source, rule, literal) => {
    const { context, errorCounter } = parse(source, rule);

    const [line, column] = positionOf(source, source.indexOf(literal));
    expect(errorCounter.errors).toEqual([{ line, column, msg: MESSAGE }]);

    // Every token, including those after the reported literal, is in the tree.
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

test.each([
  ["bind in SOQL WHERE", soql(`Name = :(${MULTILINE})`)],
  ["Apex field initializer", inClass(`String value = ${MULTILINE};`)],
  [
    "switch when value",
    inMethod(`switch on s { when ${MULTILINE} { } when else { } }`),
  ],
])("Multiline string literal is accepted: %s", (_name, source) => {
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([]);
  expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
});

test("Two multiline string literals in a query report two errors", () => {
  const source = soql(`Name = ${MULTILINE} OR Name = '''\ncd'''`);
  const { errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([
    { ...at(source, MULTILINE), msg: MESSAGE },
    { ...at(source, "'''\ncd'''"), msg: MESSAGE },
  ]);
});

test("Reported multiline string literal is read from ValueContext", () => {
  const { context, errorCounter } = parse(
    `SELECT Id FROM Account WHERE Name = ${MULTILINE}`,
    "query"
  );
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(collector.values).toHaveLength(1);
  expect(collector.values[0].StringLiteral()).toBeNull();
  expect(collector.values[0].MultilineStringLiteral().getText()).toBe(
    MULTILINE
  );
});

test("Declaration after a reported multiline string literal is kept", () => {
  const { parser, errorCounter } = createLexerAndParser(
    soql(`Name = ${MULTILINE}`)
  );
  const body = parser
    .compilationUnit()
    .typeDeclaration()
    .classDeclaration()
    .classBody()
    .classBodyDeclaration_list();

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(body).toHaveLength(2);
  expect(body[1].getText()).toBe("Integerafter=1;");
});

function at(source: string, literal: string): { line: number; column: number } {
  const [line, column] = positionOf(source, source.indexOf(literal));
  return { line, column };
}
