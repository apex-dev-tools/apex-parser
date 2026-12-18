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
  createParser,
} from "./SyntaxErrorCounter.js";

// An invalid string literal is kept in the tree as an InvalidStringLiteral
// token and reported once as a syntax error by the parser (#184). The
// exception is the four query positions where the platform does no escape
// checking when it compiles, where the token is accepted with no error (#193).

const BAD = "'\\q'";
const TRUNCATED = "'m\\u00'";

function inClass(body: string): string {
  return `public class T {\n  ${body}\n  Integer after = 1;\n}`;
}

function inMethod(statement: string): string {
  return inClass(`void m() { ${statement} }`);
}

type Case = [string, string, "compilationUnit" | "query"];

const cases: Case[] = [
  [
    "Apex field initializer",
    inClass(`String value = ${BAD};`),
    "compilationUnit",
  ],
  [
    "switch when label",
    inMethod(`switch on s { when ${BAD} { } when else { } }`),
    "compilationUnit",
  ],
  [
    "SOQL WHERE value",
    inMethod(`List<Account> a = [SELECT Id FROM Account WHERE Name = ${BAD}];`),
    "compilationUnit",
  ],
  [
    "SOQL FORMULA",
    inMethod(
      `List<Account> a = [SELECT Id FROM Account WHERE FORMULA(${BAD}) = 1];`
    ),
    "compilationUnit",
  ],
  [
    "SOQL SET OPTIONS DATASPACE",
    `SELECT Id FROM Account SET OPTIONS (dataspace = ${BAD}, honorEmptyStrings = true)`,
    "query",
  ],
  ...["DIVISION", "PRICEBOOKID"].map((option): Case => [
    `SOSL WITH ${option}`,
    inMethod(
      `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH ${option} = ${BAD}];`
    ),
    "compilationUnit",
  ]),
];

// The platform takes the string as written at these positions and compiles
// the query, so the grammar reports nothing. The results are recorded in #193.
const DISTANCE = (unit: string) =>
  `DISTANCE(Loc__c, GEOLOCATION(1, 2), ${unit})`;

const unchecked: [string, (literal: string) => string][] = [
  [
    "SOQL DISTANCE unit in WHERE",
    literal =>
      inMethod(
        `List<Account> a = [SELECT Id FROM Account WHERE ${DISTANCE(literal)} < 10];`
      ),
  ],
  [
    "SOQL DISTANCE unit in the SELECT list",
    literal =>
      inMethod(
        `List<Account> a = [SELECT Id, ${DISTANCE(literal)} d FROM Account];`
      ),
  ],
  [
    "SOQL DISTANCE unit in ORDER BY",
    literal =>
      inMethod(
        `List<Account> a = [SELECT Id FROM Account ORDER BY ${DISTANCE(literal)}];`
      ),
  ],
  [
    "SOSL WITH METADATA",
    literal =>
      inMethod(
        `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH METADATA = ${literal}];`
      ),
  ],
  [
    "SOSL WITH NETWORK =",
    literal =>
      inMethod(
        `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH NETWORK = ${literal}];`
      ),
  ],
  [
    "SOSL WITH NETWORK IN",
    literal =>
      inMethod(
        `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH NETWORK IN ('a', ${literal})];`
      ),
  ],
];

const uncheckedCases: [string, string, string][] = unchecked.flatMap(
  ([name, source]): [string, string, string][] => [
    [`${name}, invalid escape`, source(BAD), BAD],
    [`${name}, truncated unicode escape`, source(TRUNCATED), TRUNCATED],
  ]
);

class InvalidStringCollector extends ApexParserBaseListener {
  invalidStrings: string[] = [];

  visitTerminal(node: TerminalNode): void {
    if (node.symbol.type === ApexLexer.InvalidStringLiteral) {
      this.invalidStrings.push(node.getText());
    }
  }
}

function positionOf(source: string, index: number): [number, number] {
  const before = source.substring(0, index);
  const line = before.split("\n").length;
  return [line, index - (before.lastIndexOf("\n") + 1)];
}

function parse(source: string, rule: "compilationUnit" | "query") {
  const { parser, errorCounter } = createLexerAndParser(source);
  const context: ParserRuleContext =
    rule === "compilationUnit" ? parser.compilationUnit() : parser.query();
  return { context, errorCounter };
}

test.each(cases)(
  "Invalid string literal in %s is reported",
  (_name, source, rule) => {
    const { context, errorCounter } = parse(source, rule);

    expect(errorCounter.errors).toHaveLength(1);
    const [line, column] = positionOf(source, source.indexOf(BAD));
    expect(errorCounter.errors[0]).toMatchObject({ line, column });
    expect(errorCounter.errors[0].msg).toContain(BAD);

    // Every token, including those after the bad literal, is in the tree.
    expect(
      context
        .getText()
        .replace(/<EOF>$/, "")
        .replace(/\s+/g, "")
    ).toBe(source.replace(/\s+/g, ""));
  }
);

test.each(uncheckedCases)(
  "Invalid string literal in %s is not reported",
  (_name, source, literal) => {
    const { context, errorCounter } = parse(source, "compilationUnit");

    expect(errorCounter.errors).toEqual([]);

    // The token keeps its type, so a consumer can still flag it.
    const collector = new InvalidStringCollector();
    ApexParseTreeWalker.DEFAULT.walk(collector, context);
    expect(collector.invalidStrings).toEqual([literal]);

    expect(
      context
        .getText()
        .replace(/<EOF>$/, "")
        .replace(/\s+/g, "")
    ).toBe(source.replace(/\s+/g, ""));
  }
);

test("An unchecked position does not hide an invalid literal elsewhere", () => {
  const source = inMethod(
    `List<Account> a = [SELECT Id FROM Account WHERE ${DISTANCE(TRUNCATED)} < 10 AND Name = ${BAD}];`
  );
  const { errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column])).toEqual([
    positionOf(source, source.indexOf(BAD)),
  ]);
});

test("Declaration after an invalid literal is kept", () => {
  const { parser, errorCounter } = createLexerAndParser(
    inClass(`String value = ${BAD};`)
  );
  const body = parser
    .compilationUnit()
    .typeDeclaration()
    .classDeclaration()
    .classBody()
    .classBodyDeclaration_list();

  expect(errorCounter.getNumErrors()).toBe(1);
  expect(body.map(d => d.getText())).toEqual([
    "Stringvalue='\\q';",
    "Integerafter=1;",
  ]);
});

test("Two invalid literals report two errors", () => {
  const source =
    "public class T {\n  String a = '\\q';\n  String b = 'x\\u00';\n  Integer after = 1;\n}";
  const { context, errorCounter } = parse(source, "compilationUnit");

  expect(errorCounter.errors.map(e => [e.line, e.column])).toEqual([
    positionOf(source, source.indexOf("'\\q'")),
    positionOf(source, source.indexOf("'x\\u00'")),
  ]);
  expect(
    context
      .getText()
      .replace(/<EOF>$/, "")
      .replace(/\s+/g, "")
  ).toBe(source.replace(/\s+/g, ""));
});

test("Parser-only listener sees the invalid literal error", () => {
  // The report comes from the parser, so createParser is enough.
  const [parser, errorCounter] = createParser(
    inClass(`String value = ${BAD};`)
  );
  parser.compilationUnit();
  expect(errorCounter.getNumErrors()).toBe(1);
});

// An InvalidStringLiteral can hold a raw CR or LF as well as its bad escape,
// so a quoted string always forms a token (#210). As an Apex string the
// platform reports the line break. As a query string value, where a line break
// is allowed, it reports the escape, and the positions it does not check
// compile. The platform results behind each case are recorded in that issue.

const LINE_BREAK_MESSAGE = "line breaks are not allowed in string literals";
const BAD_LF = "'a\\q\nb'";
const BACKSLASH_LF = "'a\\\nb'";
const LIKE_BAD_LF = "'a\\_\\q\nb'";
const TRUNCATED_LF = "'a\\u00\nb'";
// A LikeEscapeStringLiteral, which Apex reports in the same way.
const LIKE_LF = "'a\\_\nb'";

function soql(where: string): string {
  return inMethod(`List<Account> a = [SELECT Id FROM Account WHERE ${where}];`);
}

function sosl(withClause: string): string {
  return inMethod(
    `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH ${withClause}];`
  );
}

test.each([
  ["invalid escape then LF", BAD_LF],
  ["invalid escape then bare CR", "'a\\q\rb'"],
  ["invalid escape then CRLF", "'a\\q\r\nb'"],
  ["LF then invalid escape", "'a\nb\\q'"],
  ["backslash before LF", BACKSLASH_LF],
  ["backslash before bare CR", "'a\\\rb'"],
  ["backslash before CRLF", "'a\\\r\nb'"],
  ["backslash and a space before LF", "'a\\ \nb'"],
  ["truncated unicode escape then LF", "'a\\u00\nb'"],
  ["LIKE escape, invalid escape and LF", LIKE_BAD_LF],
])("Lexer: %s is one InvalidStringLiteral", (_name, literal) => {
  const [lexer, errorCounter] = createLexer(literal);
  const tokens = new CommonTokenStream(lexer);
  tokens.fill();

  expect(errorCounter.getNumErrors()).toBe(0);
  expect(tokens.tokens).toHaveLength(2);
  expect(tokens.tokens[0].type).toBe(ApexLexer.InvalidStringLiteral);
  expect(tokens.tokens[0].text).toBe(literal);
});

// [name, source, the literal, the message]
const lineBreakCases: [string, string, string, string][] = [
  [
    "Apex field initializer",
    inClass(`String value = ${BAD_LF};`),
    BAD_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "Apex field initializer, backslash before LF",
    inClass(`String value = ${BACKSLASH_LF};`),
    BACKSLASH_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "Apex field initializer, truncated unicode escape",
    inClass(`String value = ${TRUNCATED_LF};`),
    TRUNCATED_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "Apex field initializer, LIKE escape",
    inClass(`String value = ${LIKE_LF};`),
    LIKE_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "switch when value",
    inMethod(`switch on s { when ${BAD_LF} { } when else { } }`),
    BAD_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "switch when value, LIKE escape",
    inMethod(`switch on s { when ${LIKE_LF} { } when else { } }`),
    LIKE_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "bind in a SOQL WHERE",
    soql(`Name = :(${BAD_LF})`),
    BAD_LF,
    LINE_BREAK_MESSAGE,
  ],
  [
    "SOQL WHERE =",
    soql(`Name = ${BAD_LF}`),
    BAD_LF,
    `invalid string literal ${BAD_LF}`,
  ],
  [
    "SOQL WHERE =, backslash before LF",
    soql(`Name = ${BACKSLASH_LF}`),
    BACKSLASH_LF,
    `invalid string literal ${BACKSLASH_LF}`,
  ],
  [
    "SOQL WHERE =, truncated unicode escape",
    soql(`Name = ${TRUNCATED_LF}`),
    TRUNCATED_LF,
    `invalid string literal ${TRUNCATED_LF}`,
  ],
  [
    "SOSL WITH DIVISION",
    sosl(`DIVISION = ${BAD_LF}`),
    BAD_LF,
    `invalid string literal ${BAD_LF}`,
  ],
  [
    "SOQL WHERE LIKE",
    soql(`Name LIKE ${LIKE_BAD_LF}`),
    LIKE_BAD_LF,
    `invalid string literal ${LIKE_BAD_LF}`,
  ],
];

test.each(lineBreakCases)(
  "Invalid string literal with a line break in %s is reported",
  (_name, source, literal, message) => {
    const { context, errorCounter } = parse(source, "compilationUnit");

    expect(errorCounter.errors).toHaveLength(1);
    const [line, column] = positionOf(source, source.indexOf(literal));
    expect(errorCounter.errors[0]).toEqual({ line, column, msg: message });

    // Every token, including those after the bad literal, is in the tree.
    expect(
      context
        .getText()
        .replace(/<EOF>$/, "")
        .replace(/\s+/g, "")
    ).toBe(source.replace(/\s+/g, ""));
  }
);

const uncheckedLineBreakCases: [string, string, string][] = [
  ["SOQL DISTANCE unit", soql(`${DISTANCE("'m\\q\ni'")} < 10`), "'m\\q\ni'"],
  [
    "SOQL DISTANCE unit, backslash before LF",
    soql(`${DISTANCE("'m\\\ni'")} < 10`),
    "'m\\\ni'",
  ],
  [
    "SOQL DISTANCE unit, truncated unicode escape",
    soql(`${DISTANCE("'m\\u00\ni'")} < 10`),
    "'m\\u00\ni'",
  ],
  ["SOSL WITH METADATA", sosl("METADATA = 'LAB\\q\nELS'"), "'LAB\\q\nELS'"],
  ["SOSL WITH NETWORK =", sosl(`NETWORK = ${BAD_LF}`), BAD_LF],
  ["SOSL WITH NETWORK IN", sosl(`NETWORK IN ('a', ${BAD_LF})`), BAD_LF],
];

test.each(uncheckedLineBreakCases)(
  "Invalid string literal with a line break in %s is not reported",
  (_name, source, literal) => {
    const { context, errorCounter } = parse(source, "compilationUnit");

    expect(errorCounter.errors).toEqual([]);

    const collector = new InvalidStringCollector();
    ApexParseTreeWalker.DEFAULT.walk(collector, context);
    expect(collector.invalidStrings).toEqual([literal]);
  }
);

test("Declaration after an invalid literal with a line break is kept", () => {
  const source =
    "public class C {\n  String s = 'a\\q\nb';\n  Integer after = 1;\n}";
  const { parser, errorCounter } = createLexerAndParser(source);
  const body = parser
    .compilationUnit()
    .typeDeclaration()
    .classDeclaration()
    .classBody()
    .classBodyDeclaration_list();

  expect(errorCounter.errors).toEqual([
    { line: 2, column: 13, msg: LINE_BREAK_MESSAGE },
  ]);
  expect(body.map(d => d.getText())).toEqual([
    "Strings='a\\q\nb';",
    "Integerafter=1;",
  ]);
});
