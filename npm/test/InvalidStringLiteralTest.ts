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
import { createLexerAndParser, createParser } from "./SyntaxErrorCounter.js";

// An invalid string literal is kept in the tree as an InvalidStringLiteral
// token and reported once as a syntax error by the parser (#184).

const BAD = "'\\q'";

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
    "SOQL DISTANCE unit",
    inMethod(
      `List<Account> a = [SELECT Id FROM Account WHERE DISTANCE(Loc__c, GEOLOCATION(1, 2), ${BAD}) < 10];`
    ),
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
  ...["DIVISION", "NETWORK", "PRICEBOOKID", "METADATA"].map((option): Case => [
    `SOSL WITH ${option}`,
    inMethod(
      `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH ${option} = ${BAD}];`
    ),
    "compilationUnit",
  ]),
  [
    "SOSL WITH NETWORK IN",
    inMethod(
      `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH NETWORK IN ('a', ${BAD})];`
    ),
    "compilationUnit",
  ],
];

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

// #182: SOQL accepts \_ and \% (LIKE wildcard escapes); Apex strings do not.

const soqlLikeEscapeCases: Case[] = ["'a\\_b'", "'a\\%b'"].flatMap(
  (lit): Case[] => [
    [
      `inline WHERE LIKE ${lit}`,
      inMethod(
        `List<Account> a = [SELECT Id FROM Account WHERE Name LIKE ${lit} LIMIT 1];`
      ),
      "compilationUnit",
    ],
    [
      `inline WHERE = ${lit}`,
      inMethod(
        `List<Account> a = [SELECT Id FROM Account WHERE Name = ${lit}];`
      ),
      "compilationUnit",
    ],
    [
      `inline WHERE IN list ${lit}`,
      inMethod(
        `List<Account> a = [SELECT Id FROM Account WHERE Name IN ('x', ${lit})];`
      ),
      "compilationUnit",
    ],
    [
      `inline subquery WHERE ${lit}`,
      inMethod(
        `List<Account> a = [SELECT Id, (SELECT Id FROM Contacts WHERE Name LIKE ${lit}) FROM Account];`
      ),
      "compilationUnit",
    ],
    [
      `inline FORMULA ${lit}`,
      inMethod(
        `List<Account> a = [SELECT Id FROM Account WHERE FORMULA(${lit}) = 1];`
      ),
      "compilationUnit",
    ],
    [
      `inline DISTANCE unit ${lit}`,
      inMethod(
        `List<Account> a = [SELECT Id FROM Account WHERE DISTANCE(Loc__c, GEOLOCATION(1, 2), ${lit}) < 10];`
      ),
      "compilationUnit",
    ],
    [
      `standalone WHERE LIKE ${lit}`,
      `SELECT Id FROM Account WHERE Name LIKE ${lit}`,
      "query",
    ],
    [
      `standalone DATASPACE ${lit}`,
      `SELECT Id FROM Account SET OPTIONS (dataspace = ${lit})`,
      "query",
    ],
  ]
);

test.each(soqlLikeEscapeCases)(
  "SOQL LIKE escape in %s is not reported",
  (_name, source, rule) => {
    const { context, errorCounter } = parse(source, rule);
    expect(errorCounter.errors).toEqual([]);
    expect(
      context
        .getText()
        .replace(/<EOF>$/, "")
        .replace(/\s+/g, "")
    ).toBe(source.replace(/\s+/g, ""));
  }
);

test("SOQL LIKE escape alongside valid escapes is not reported", () => {
  const { errorCounter } = parse(
    inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\\n\\u0041\\'\\_\\%'];"
    ),
    "compilationUnit"
  );
  expect(errorCounter.errors).toEqual([]);
});

const likeEscapeReportedCases: [
  string,
  string,
  string,
  "compilationUnit" | "query",
][] = [
  ...["'a\\_b'", "'a\\%b'"].flatMap(
    (lit): [string, string, string, "compilationUnit" | "query"][] => [
      [
        `Apex field ${lit}`,
        inClass(`String s = ${lit};`),
        lit,
        "compilationUnit",
      ],
      [
        `Apex bind inside SOQL ${lit}`,
        inMethod(
          `List<Account> a = [SELECT Id FROM Account WHERE Name = :(${lit})];`
        ),
        lit,
        "compilationUnit",
      ],
      [
        `SOSL WITH DIVISION ${lit}`,
        inMethod(
          `List<List<SObject>> r = [FIND 'x' IN ALL FIELDS RETURNING Account WITH DIVISION = ${lit}];`
        ),
        lit,
        "compilationUnit",
      ],
    ]
  ),
  [
    "mixed escape in inline SOQL",
    inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\\q\\_b'];"
    ),
    "'a\\q\\_b'",
    "compilationUnit",
  ],
  [
    "short unicode escape in inline SOQL",
    inMethod(
      "List<Account> a = [SELECT Id FROM Account WHERE Name LIKE 'a\\_\\u00'];"
    ),
    "'a\\_\\u00'",
    "compilationUnit",
  ],
  [
    "mixed escape in standalone SOQL",
    "SELECT Id FROM Account WHERE Name LIKE 'a\\%\\q'",
    "'a\\%\\q'",
    "query",
  ],
];

test.each(likeEscapeReportedCases)(
  "Invalid escape in %s is reported once",
  (_name, source, lit, rule) => {
    const { errorCounter } = parse(source, rule);
    expect(errorCounter.errors).toHaveLength(1);
    const [line, column] = positionOf(source, source.indexOf(lit));
    expect(errorCounter.errors[0]).toMatchObject({ line, column });
    expect(errorCounter.errors[0].msg).toContain(lit);
  }
);
