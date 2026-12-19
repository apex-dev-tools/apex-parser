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

// The platform accepts a parenthesised list of values directly after IN, NOT
// IN, INCLUDES and EXCLUDES only (#213). After any other comparison operator,
// or inside an accepted list, the list is kept in the tree and reported once
// by the parser. A list inside a reported list is not reported again. A
// parenthesised subquery is treated the same way, and the platform accepts it
// directly after IN and NOT IN only. The platform results behind these cases
// are in that issue and its pull request.

const MESSAGE =
  "a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES";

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

function at(source: string, text: string): { line: number; column: number } {
  const index = source.indexOf(text);
  const before = source.substring(0, index);
  return {
    line: before.split("\n").length,
    column: index - (before.lastIndexOf("\n") + 1),
  };
}

function treeText(context: ParserRuleContext): string {
  return context
    .getText()
    .replace(/<EOF>$/, "")
    .replace(/\s+/g, "");
}

// The source as the tree gives it back, with no comments or white space.
function stripped(source: string): string {
  return source.replace(/\/\*.*?\*\//g, "").replace(/\s+/g, "");
}

// [name, source, entry rule, the list that is reported]
type Reported = [string, string, Rule, string];

const reported: Reported[] = [
  ...["=", "!=", "<>", "<", ">", "<=", ">=", "LIKE", "like"].map(
    (operator): Reported => [
      `after ${operator}`,
      soql(`Name ${operator} ('a')`),
      "compilationUnit",
      "('a')",
    ]
  ),
  ["a number", soql("NumberOfEmployees < (1)"), "compilationUnit", "(1)"],
  ["two values", soql("Name = ('a', 'b')"), "compilationUnit", "('a', 'b')"],
  ["a bind", soql("Name = (:x)"), "compilationUnit", "(:x)"],
  [
    "a comment before the list",
    soql("Name = /* c */ ('a')"),
    "compilationUnit",
    "('a')",
  ],
  [
    "a list holding a list",
    soql("Name = (('a'), 'b')"),
    "compilationUnit",
    "(('a'), 'b')",
  ],
  [
    "a list inside an IN list",
    soql("Name IN (('a'))"),
    "compilationUnit",
    "('a')",
  ],
  [
    "a list after a value in an IN list",
    soql("Name IN ('a', ('b'))"),
    "compilationUnit",
    "('b')",
  ],
  [
    "a list inside a NOT IN list",
    soql("Name NOT IN (('a'), 'b')"),
    "compilationUnit",
    "('a')",
  ],
  [
    "a comment between IN and a list holding a list",
    soql("Name IN /* c */ (('a'))"),
    "compilationUnit",
    "('a')",
  ],
  [
    "lists three deep after IN",
    soql("Name IN ((('a')))"),
    "compilationUnit",
    "(('a'))",
  ],
  [
    "lists three deep after =",
    soql("Name = ((('a')))"),
    "compilationUnit",
    "((('a')))",
  ],
  [
    "after a second condition",
    soql("Id != null AND Name = ('a')"),
    "compilationUnit",
    "('a')",
  ],
  [
    "inside a parenthesised condition",
    soql("(Name = ('a'))"),
    "compilationUnit",
    "('a')",
  ],
  [
    "a date function comparison",
    soql("CALENDAR_YEAR(CreatedDate) = (2020)"),
    "compilationUnit",
    "(2020)",
  ],
  [
    "a FORMULA comparison",
    soql("FORMULA('x') = ('a')"),
    "compilationUnit",
    "('a')",
  ],
  [
    "HAVING",
    inMethod(
      "AggregateResult[] r = [SELECT Name FROM Account GROUP BY Name HAVING COUNT(Id) > (1)];"
    ),
    "compilationUnit",
    "(1)",
  ],
  [
    "SOSL RETURNING WHERE",
    inMethod(
      "List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account(Id WHERE Name = ('a'))];"
    ),
    "compilationUnit",
    "('a')",
  ],
  [
    "standalone query",
    "SELECT Id FROM Account WHERE Name = ('a') LIMIT 1",
    "query",
    "('a')",
  ],
];

test.each(reported)(
  "Value list is reported: %s",
  (_name, source, rule, list) => {
    const { context, errorCounter } = parse(source, rule);

    expect(errorCounter.errors).toEqual([
      { ...at(source, list), msg: MESSAGE },
    ]);

    // Every token, including those after the reported list, is in the tree.
    expect(treeText(context)).toBe(stripped(source));
  }
);

test.each([
  ["IN", soql("Name IN ('a', 'b')")],
  ["in", soql("Name in ('a')")],
  ["NOT IN", soql("Name NOT IN ('a')")],
  ["INCLUDES", soql("Tags__c INCLUDES ('a;b', 'c')")],
  ["EXCLUDES", soql("Tags__c EXCLUDES ('a')")],
  ["a comment before the list", soql("Name IN /* c */ ('a')")],
  ["a line break before the list", soql("Name IN\n('a')")],
  ["IN with a subquery", soql("Id IN (SELECT AccountId FROM Contact)")],
  ["NOT IN with a subquery", soql("Id NOT IN (SELECT AccountId FROM Contact)")],
  [
    "a list inside a subquery",
    soql("Id IN (SELECT AccountId FROM Contact WHERE Name IN ('a'))"),
  ],
  ["IN with a bind", soql("Name IN :names")],
  ["= with a parenthesised bind", soql("Name = :(x)")],
  ["parenthesised conditions", soql("(Name = 'a') AND (Name IN ('b'))")],
])("Value list is accepted: %s", (_name, source) => {
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([]);
  expect(treeText(context)).toBe(stripped(source));
});

const SUBQUERY_MESSAGE = "a subquery is only allowed after IN or NOT IN";
const SUBQUERY = "(SELECT AccountId FROM Contact)";

// [name, condition, the text that starts at the reported parenthesis, message]
test.each([
  ["after =", `Id = ${SUBQUERY}`, SUBQUERY, SUBQUERY_MESSAGE],
  ["after !=", `Id != ${SUBQUERY}`, SUBQUERY, SUBQUERY_MESSAGE],
  ["after LIKE", `Name LIKE ${SUBQUERY}`, SUBQUERY, SUBQUERY_MESSAGE],
  [
    "after INCLUDES",
    `Tags__c INCLUDES ${SUBQUERY}`,
    SUBQUERY,
    SUBQUERY_MESSAGE,
  ],
  ["after a comment", `Id = /* c */ ${SUBQUERY}`, SUBQUERY, SUBQUERY_MESSAGE],
  ["inside an IN list", `Id IN (${SUBQUERY})`, SUBQUERY, SUBQUERY_MESSAGE],
  [
    "after a value in an IN list",
    `Id IN ('a', ${SUBQUERY})`,
    SUBQUERY,
    SUBQUERY_MESSAGE,
  ],
  ["inside a rejected list", `Id = (${SUBQUERY})`, `(${SUBQUERY})`, MESSAGE],
  [
    "two lists deep after IN",
    `Id IN ((${SUBQUERY}))`,
    `(${SUBQUERY})`,
    MESSAGE,
  ],
  [
    "a rejected list inside a subquery",
    "Id IN (SELECT AccountId FROM Contact WHERE Name = ('a'))",
    "('a')",
    MESSAGE,
  ],
])("Subquery is reported once: %s", (_name, condition, text, msg) => {
  const source = soql(condition);
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([{ ...at(source, text), msg }]);
  expect(treeText(context)).toBe(stripped(source));
});

test("Two rejected value lists report two errors", () => {
  const source = soql("Name = ('a') AND Name LIKE ('b')");
  const { errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([
    { ...at(source, "('a')"), msg: MESSAGE },
    { ...at(source, "('b')"), msg: MESSAGE },
  ]);
});

// A LIKE escape is valid only directly after LIKE, so one inside a list is
// reported for the escape as well as the list being reported.
test("A LIKE escape in a rejected list is reported as well", () => {
  const source = soql("Name LIKE ('a\\_b')");
  const { errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors).toEqual([
    { ...at(source, "('a\\_b')"), msg: MESSAGE },
    { ...at(source, "'a\\_b'"), msg: "invalid string literal 'a\\_b'" },
  ]);
});

test("Rejected value list is read from ValueContext", () => {
  const { context, errorCounter } = parse(
    "SELECT Id FROM Account WHERE Name = ('a', 'b')",
    "query"
  );
  const collector = new Collector();
  ApexParseTreeWalker.DEFAULT.walk(collector, context);

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(collector.values).toHaveLength(3);
  expect(collector.values[0].valueList().value_list()).toHaveLength(2);
  expect(collector.values[1].StringLiteral().getText()).toBe("'a'");
  expect(collector.values[2].StringLiteral().getText()).toBe("'b'");
});

test("Declaration after a rejected value list is kept", () => {
  const { parser, errorCounter } = createLexerAndParser(soql("Name = ('a')"));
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
