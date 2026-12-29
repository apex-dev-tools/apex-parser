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
import {
  createLexerAndParser,
  invalidStringMessage,
} from "./SyntaxErrorCounter.js";

// The space escape is valid in an Apex string, so the lexer takes it in a
// StringLiteral. The platform rejects it where it checks the escapes of a SOQL
// or SOSL string value, so the parser reports it at those positions (#183).
// The platform results behind each case are recorded in that issue and in the
// pull request that closed it.

const LOWER = "'a\\sb'";
const UPPER = "'a\\Sb'";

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

// [name, source, entry rule, the literal that is reported]
type Reported = [string, string, Rule, string];

const reported: Reported[] = [
  ["WHERE =", soql(`Name = ${LOWER}`), "compilationUnit", LOWER],
  ["WHERE =, upper case", soql(`Name = ${UPPER}`), "compilationUnit", UPPER],
  ["WHERE !=", soql(`Name != ${LOWER}`), "compilationUnit", LOWER],
  ["WHERE IN list", soql(`Name IN ('x', ${LOWER})`), "compilationUnit", LOWER],
  ["WHERE LIKE", soql(`Name LIKE ${LOWER}`), "compilationUnit", LOWER],
  [
    "WHERE LIKE, upper case",
    soql(`Name LIKE ${UPPER}`),
    "compilationUnit",
    UPPER,
  ],
  [
    "HAVING",
    inMethod(
      `List<AggregateResult> a = [SELECT Name FROM Account GROUP BY Name HAVING Name = ${LOWER}];`
    ),
    "compilationUnit",
    LOWER,
  ],
  [
    "standalone query WHERE =",
    `SELECT Id FROM Account WHERE Name = ${LOWER}`,
    "query",
    LOWER,
  ],
  [
    "SOSL RETURNING WHERE =",
    sosl(`Account(Id WHERE Name = ${LOWER})`),
    "compilationUnit",
    LOWER,
  ],
  [
    "SOSL RETURNING WHERE LIKE",
    sosl(`Account(Id WHERE Name LIKE ${LOWER})`),
    "compilationUnit",
    LOWER,
  ],
  ["FORMULA", soql(`FORMULA(${LOWER}) = 1`), "compilationUnit", LOWER],
  [
    "SET OPTIONS DATASPACE",
    `SELECT Id FROM Account SET OPTIONS (dataspace = ${LOWER}, honorEmptyStrings = true)`,
    "query",
    LOWER,
  ],
  [
    "SOSL WITH DIVISION",
    sosl(`Account WITH DIVISION = ${LOWER}`),
    "compilationUnit",
    LOWER,
  ],
  [
    "SOSL WITH PRICEBOOKID",
    sosl(`Product2 WITH PRICEBOOKID = ${LOWER}`),
    "compilationUnit",
    LOWER,
  ],
  // The other string tokens a query value can be.
  [
    "LIKE pattern with a LIKE escape too",
    soql("Name LIKE 'a\\s\\_b'"),
    "compilationUnit",
    "'a\\s\\_b'",
  ],
  [
    "WHERE = with a line break too",
    soql("Name = 'a\\s\nb'"),
    "compilationUnit",
    "'a\\s\nb'",
  ],
];

test.each(reported)(
  "Space escape is reported: %s",
  (_name, source, rule, literal) => {
    const { context, errorCounter } = parse(source, rule);

    expect(errorCounter.errors).toHaveLength(1);
    const [line, column] = positionOf(source, source.indexOf(literal));
    expect(errorCounter.errors[0]).toMatchObject({ line, column });
    expect(errorCounter.errors[0].msg).toBe(invalidStringMessage(literal));

    // Every token, including those after the literal, is in the tree.
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

// [name, source]
const accepted: [string, string][] = [
  ["Apex field initializer", inClass(`String value = ${LOWER};`)],
  [
    "switch when value",
    inMethod(`switch on s { when ${LOWER} { } when else { } }`),
  ],
  ["bind in a SOQL WHERE", soql(`Name = :(${LOWER})`)],
  // An escaped backslash followed by the letter s is not the space escape.
  ["escaped backslash then s", soql("Name = 'a\\\\sb'")],
  ["escaped backslash then s in a LIKE", soql("Name LIKE 'a\\\\sb'")],
  // The platform does no escape checking at these four positions.
  ["DISTANCE unit", soql(`DISTANCE(Loc__c, GEOLOCATION(1, 2), ${LOWER}) < 10`)],
  ["SOSL WITH METADATA", sosl(`Account WITH METADATA = ${LOWER}`)],
  ["SOSL WITH NETWORK =", sosl(`Account WITH NETWORK = ${LOWER}`)],
  ["SOSL WITH NETWORK IN", sosl(`Account WITH NETWORK IN ('a', ${LOWER})`)],
];

test.each(accepted)("Space escape is accepted: %s", (_name, source) => {
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([]);
  expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
});

test("A reported value is still a StringLiteral in the tree", () => {
  const { collector } = parse(soql(`Name = ${LOWER}`), "compilationUnit");

  expect(collector.values).toHaveLength(1);
  expect(collector.values[0].StringLiteral().getText()).toBe(LOWER);
  expect(collector.values[0].InvalidStringLiteral()).toBeNull();
});

test("Two query values with the space escape report two errors", () => {
  const source = soql(`Name = ${LOWER} OR Name LIKE ${UPPER}`);
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column])).toEqual([
    positionOf(source, source.indexOf(LOWER)),
    positionOf(source, source.indexOf(UPPER)),
  ]);
  expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
});

test("An Apex string alongside a query value is not reported", () => {
  const source = inMethod(
    `String s = ${UPPER}; List<Account> a = [SELECT Id FROM Account WHERE Name = ${LOWER}];`
  );
  const { errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column])).toEqual([
    positionOf(source, source.indexOf(LOWER)),
  ]);
});

test("Declaration after a reported query is kept", () => {
  const { parser, errorCounter } = createLexerAndParser(
    inClass(`List<Account> a = [SELECT Id FROM Account WHERE Name = ${LOWER}];`)
  );
  const body = parser
    .compilationUnit()
    .typeDeclaration()
    .classDeclaration()
    .classBody()
    .classBodyDeclaration_list();

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(body.map(d => d.getText())).toEqual([
    "List<Account>a=[SELECTIdFROMAccountWHEREName='a\\sb'];",
    "Integerafter=1;",
  ]);
});
