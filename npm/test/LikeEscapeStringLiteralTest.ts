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

// A single-quoted string that uses the SOQL LIKE wildcard escapes \_ or \% is
// lexed as a LikeEscapeStringLiteral. The platform accepts it only as the
// pattern of a LIKE comparison, so the parser reports it anywhere else (#182).
// The platform results behind each case are recorded in that issue.

const UNDERSCORE = "'a\\_b'";
const PERCENT = "'a\\%b'";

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

function distance(unit: string): string {
  return soql(`DISTANCE(Loc__c, GEOLOCATION(1, 2), ${unit}) < 10`);
}

class Collector extends ApexParserBaseListener {
  likeEscapes: string[] = [];
  values: ValueContext[] = [];

  visitTerminal(node: TerminalNode): void {
    if (node.symbol.type === ApexLexer.LikeEscapeStringLiteral) {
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
  ["underscore escape", UNDERSCORE],
  ["percent escape", PERCENT],
  ["escape alone", "'\\_'"],
  ["both escapes", "'\\_\\%'"],
  ["upper-case escape alongside", "'a\\N\\_b'"],
  ["unicode escape alongside", "'a\\u0041\\_b'"],
  ["double quote escape alongside", "'a\\\"\\%b'"],
  ["escaped backslash before the escape", "'a\\\\\\_b'"],
  ["raw line break alongside", "'a\\_\nb'"],
])("Lexer: %s is one LikeEscapeStringLiteral", (_name, literal) => {
  const [lexer, errorCounter] = createLexer(literal);
  const tokens = new CommonTokenStream(lexer);
  tokens.fill();

  expect(errorCounter.getNumErrors()).toBe(0);
  expect(tokens.tokens).toHaveLength(2);
  expect(tokens.tokens[0].type).toBe(ApexLexer.LikeEscapeStringLiteral);
  expect(tokens.tokens[0].text).toBe(literal);
});

test.each([
  ["plain wildcards", "'a_b%'", ApexLexer.StringLiteral],
  ["escaped backslash then underscore", "'a\\\\_b'", ApexLexer.StringLiteral],
  ["invalid escape alongside", "'a\\q\\_b'", ApexLexer.InvalidStringLiteral],
  [
    "truncated unicode escape alongside",
    "'\\%\\u00'",
    ApexLexer.InvalidStringLiteral,
  ],
])("Lexer: %s is not a LikeEscapeStringLiteral", (_name, literal, type) => {
  const [lexer, errorCounter] = createLexer(literal);
  const tokens = new CommonTokenStream(lexer);
  tokens.fill();

  expect(errorCounter.getNumErrors()).toBe(0);
  expect(tokens.tokens).toHaveLength(2);
  expect(tokens.tokens[0].type).toBe(type);
  expect(tokens.tokens[0].text).toBe(literal);
});

// [name, source, entry rule, LikeEscapeStringLiteral tokens expected in the tree]
type Accepted = [string, string, Rule, string[]];

const accepted: Accepted[] = [
  [
    "WHERE LIKE, underscore escape",
    soql(`Name LIKE ${UNDERSCORE}`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "WHERE LIKE, percent escape",
    soql(`Name LIKE ${PERCENT}`),
    "compilationUnit",
    [PERCENT],
  ],
  [
    "lower-case like",
    soql(`Name like ${UNDERSCORE}`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "LIKE under NOT",
    soql(`(NOT Name LIKE ${UNDERSCORE})`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "two LIKE patterns",
    soql(`Name LIKE ${UNDERSCORE} AND Name LIKE ${PERCENT}`),
    "compilationUnit",
    [UNDERSCORE, PERCENT],
  ],
  [
    "HAVING LIKE",
    inMethod(
      `List<AggregateResult> a = [SELECT Name FROM Account GROUP BY Name HAVING Name LIKE ${UNDERSCORE}];`
    ),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "LIKE in a child subquery",
    inMethod(
      `List<Account> a = [SELECT Id, (SELECT Id FROM Contacts WHERE LastName LIKE ${UNDERSCORE}) FROM Account];`
    ),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "LIKE in a semi-join",
    soql(
      `Id IN (SELECT AccountId FROM Contact WHERE LastName LIKE ${UNDERSCORE})`
    ),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "SOSL RETURNING WHERE LIKE",
    sosl(`Account(Id WHERE Name LIKE ${UNDERSCORE})`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "standalone query",
    `SELECT Id FROM Account WHERE Name LIKE ${UNDERSCORE}`,
    "query",
    [UNDERSCORE],
  ],
  [
    "block comment before the pattern",
    soql(`Name LIKE /* c */ ${UNDERSCORE}`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "line comment before the pattern",
    soql(`Name LIKE // c\n ${UNDERSCORE}`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "upper-case escape alongside",
    soql("Name LIKE 'a\\N\\_b'"),
    "compilationUnit",
    ["'a\\N\\_b'"],
  ],
  [
    "unicode escape alongside",
    soql("Name LIKE 'a\\u0041\\_b'"),
    "compilationUnit",
    ["'a\\u0041\\_b'"],
  ],
  [
    "escaped backslash before the escape",
    soql("Name LIKE 'a\\\\\\_b'"),
    "compilationUnit",
    ["'a\\\\\\_b'"],
  ],
  [
    "raw line break alongside",
    soql("Name LIKE 'a\\_\nb'"),
    "compilationUnit",
    ["'a\\_\nb'"],
  ],
  // The platform does no escape checking at these four positions.
  ["DISTANCE unit", distance(UNDERSCORE), "compilationUnit", [UNDERSCORE]],
  [
    "SOSL WITH METADATA",
    sosl(`Account WITH METADATA = ${UNDERSCORE}`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "SOSL WITH NETWORK =",
    sosl(`Account WITH NETWORK = ${UNDERSCORE}`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  [
    "SOSL WITH NETWORK IN",
    sosl(`Account WITH NETWORK IN ('a', ${UNDERSCORE})`),
    "compilationUnit",
    [UNDERSCORE],
  ],
  // Unaffected: no LikeEscapeStringLiteral is involved.
  ["LIKE with a bind", soql("Name LIKE :pattern"), "compilationUnit", []],
  [
    "LIKE with plain wildcards",
    soql("Name LIKE 'a_b%'"),
    "compilationUnit",
    [],
  ],
];

test.each(accepted)(
  "LIKE escape string is accepted: %s",
  (_name, source, rule, expected) => {
    const { errorCounter, collector } = parse(source, rule);

    expect(errorCounter.errors).toEqual([]);
    expect(collector.likeEscapes).toEqual(expected);
  }
);

// [name, source, entry rule, the literal that is reported]
type Reported = [string, string, Rule, string];

const reported: Reported[] = [
  ["WHERE =", soql(`Name = ${UNDERSCORE}`), "compilationUnit", UNDERSCORE],
  ["WHERE !=", soql(`Name != ${PERCENT}`), "compilationUnit", PERCENT],
  ["WHERE >", soql(`Name > ${UNDERSCORE}`), "compilationUnit", UNDERSCORE],
  [
    "WHERE IN list",
    soql(`Name IN ('x', ${UNDERSCORE})`),
    "compilationUnit",
    UNDERSCORE,
  ],
  [
    "WHERE NOT IN list",
    soql(`Name NOT IN (${PERCENT})`),
    "compilationUnit",
    PERCENT,
  ],
  [
    "= alongside a LIKE",
    soql(`Name LIKE ${UNDERSCORE} OR Name = 'c\\_d'`),
    "compilationUnit",
    "'c\\_d'",
  ],
  [
    "SOSL RETURNING WHERE =",
    sosl(`Account(Id WHERE Name = ${PERCENT})`),
    "compilationUnit",
    PERCENT,
  ],
  [
    "standalone query WHERE =",
    `SELECT Id FROM Account WHERE Name = ${PERCENT}`,
    "query",
    PERCENT,
  ],
  [
    "FORMULA",
    soql(`FORMULA(${UNDERSCORE}) = 1`),
    "compilationUnit",
    UNDERSCORE,
  ],
  [
    "SET OPTIONS DATASPACE",
    `SELECT Id FROM Account SET OPTIONS (dataspace = ${UNDERSCORE}, honorEmptyStrings = true)`,
    "query",
    UNDERSCORE,
  ],
  [
    "SOSL WITH DIVISION",
    sosl(`Account WITH DIVISION = ${UNDERSCORE}`),
    "compilationUnit",
    UNDERSCORE,
  ],
  [
    "SOSL WITH PRICEBOOKID",
    sosl(`Product2 WITH PRICEBOOKID = ${UNDERSCORE}`),
    "compilationUnit",
    UNDERSCORE,
  ],
  [
    "Apex field initializer",
    inClass(`String value = ${UNDERSCORE};`),
    "compilationUnit",
    UNDERSCORE,
  ],
  [
    "Apex method argument",
    inMethod(`System.debug(${PERCENT});`),
    "compilationUnit",
    PERCENT,
  ],
  [
    "switch when value",
    inMethod(`switch on s { when ${UNDERSCORE} { } when else { } }`),
    "compilationUnit",
    UNDERSCORE,
  ],
  // The literal inside a bind is an Apex string, even after LIKE.
  [
    "bind after LIKE",
    soql(`Name LIKE :(${UNDERSCORE})`),
    "compilationUnit",
    UNDERSCORE,
  ],
  // Any other bad escape makes the string an InvalidStringLiteral.
  [
    "LIKE pattern with an invalid escape",
    soql("Name LIKE 'a\\q\\_b'"),
    "compilationUnit",
    "'a\\q\\_b'",
  ],
];

test.each(reported)(
  "LIKE escape string is reported: %s",
  (_name, source, rule, literal) => {
    const { context, errorCounter } = parse(source, rule);

    const [line, column] = positionOf(source, source.lastIndexOf(literal));
    expect(errorCounter.errors).toEqual([
      { line, column, msg: `invalid string literal ${literal}` },
    ]);

    // Every token, including those after the reported literal, is in the tree.
    expect(treeText(context)).toBe(source.replace(/\s+/g, ""));
  }
);

test("LIKE pattern is read from ValueContext.LikeEscapeStringLiteral()", () => {
  const { errorCounter, collector } = parse(
    `SELECT Id FROM Account WHERE Name LIKE ${UNDERSCORE} AND Type = 'x'`,
    "query"
  );

  expect(errorCounter.errors).toEqual([]);
  expect(collector.values).toHaveLength(2);
  const [pattern, plain] = collector.values;
  expect(pattern.StringLiteral()).toBeNull();
  expect(pattern.LikeEscapeStringLiteral().getText()).toBe(UNDERSCORE);
  expect(plain.StringLiteral().getText()).toBe("'x'");
  expect(plain.LikeEscapeStringLiteral()).toBeNull();
});

test("Declaration after a reported LIKE escape string is kept", () => {
  const { parser, errorCounter } = createLexerAndParser(
    inClass(`String value = ${UNDERSCORE};`)
  );
  const body = parser
    .compilationUnit()
    .typeDeclaration()
    .classDeclaration()
    .classBody()
    .classBodyDeclaration_list();

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(body.map(d => d.getText())).toEqual([
    "Stringvalue='a\\_b';",
    "Integerafter=1;",
  ]);
});
