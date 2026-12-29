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
import {
  CommonTokenStream,
  ErrorListener,
  type RecognitionException,
  type Recognizer,
  type Token,
} from "antlr4";
import { ApexSyntaxError } from "../src/ApexErrorListener.js";
import { ApexParserFactory } from "../src/ApexParserFactory.js";
import { createLexer, createLexerAndParser } from "./SyntaxErrorCounter.js";

// A syntax error message holds no raw CR, LF or tab (#223). Source text quoted
// in a message has one written as the escape \r, \n or \t, which is how ANTLR
// shows token text in its own parser messages. That covers the invalid string
// literal message, whose token can hold a line break, and the lexer message,
// which the JavaScript runtime leaves raw where the Java one does not. Other
// control characters are left as they are, as ANTLR leaves them. The expected
// messages here are the same in both targets.

const BS = "\\";
const INVALID = "invalid string literal ";

function inClass(body: string): string {
  return `public class T {\n  ${body}\n  Integer after = 1;\n}`;
}

function soql(where: string): string {
  return inClass(
    `List<Account> a = [SELECT Id FROM Account WHERE ${where} LIMIT 1];`
  );
}

function sosl(search: string): string {
  return inClass(
    `List<List<SObject>> r = [FIND ${search} IN ALL FIELDS RETURNING Account];`
  );
}

function messages(source: string): string[] {
  const { parser, errorCounter } = createLexerAndParser(source);
  parser.compilationUnit();
  return errorCounter.errors.map(e => e.msg);
}

// A plain antlr4 listener, which passes each message on as the parser gave it.
// ApexErrorListener escapes every message itself, so it cannot show whether
// the parser did.
class PlainListener extends ErrorListener<Token | number> {
  messages: string[] = [];

  syntaxError(
    recognizer: Recognizer<Token | number>,
    offendingSymbol: Token | number,
    line: number,
    column: number,
    msg: string,
    e: RecognitionException | undefined
  ): void {
    this.messages.push(msg);
  }
}

function lexerMessages(source: string): string[] {
  const [lexer, errorCounter] = createLexer(source);
  new CommonTokenStream(lexer).fill();
  return errorCounter.errors.map(e => e.msg);
}

// [name, source, the one message expected]
const invalidStrings: [string, string, string][] = [
  [
    "LF in a query value",
    soql(`Name = 'a${BS}q\nb'`),
    `${INVALID}'a${BS}q${BS}nb'`,
  ],
  [
    "CR in a query value",
    soql(`Name = 'a${BS}q\rb'`),
    `${INVALID}'a${BS}q${BS}rb'`,
  ],
  [
    "CRLF in a query value",
    soql(`Name = 'a${BS}q\r\nb'`),
    `${INVALID}'a${BS}q${BS}r${BS}nb'`,
  ],
  [
    "backslash before LF in a query value",
    soql(`Name = 'a${BS}\nb'`),
    `${INVALID}'a${BS}${BS}nb'`,
  ],
  [
    "LIKE escape and LF away from LIKE",
    soql(`Name = 'a${BS}_\nb'`),
    `${INVALID}'a${BS}_${BS}nb'`,
  ],
  [
    "space escape and LF in a query value",
    soql(`Name = 'a${BS}s\nb'`),
    `${INVALID}'a${BS}s${BS}nb'`,
  ],
  [
    "tab in an Apex string",
    inClass(`String s = 'a${BS}q\tb';`),
    `${INVALID}'a${BS}q${BS}tb'`,
  ],
  [
    "tab in a FIND search string",
    sosl(`'ac${BS}?\tme'`),
    `${INVALID}'ac${BS}?${BS}tme'`,
  ],
  [
    "multiline literal",
    inClass(`String s = '''\nab${BS}qc''';`),
    `${INVALID}'''${BS}nab${BS}qc'''`,
  ],
  [
    "multiline literal with CRLF, a tab and a second line",
    inClass(`String s = '''\r\n\tab${BS}q\nc''';`),
    `${INVALID}'''${BS}r${BS}n${BS}tab${BS}q${BS}nc'''`,
  ],
  [
    "nothing to escape",
    inClass(`String s = 'a${BS}qb';`),
    `${INVALID}'a${BS}qb'`,
  ],
];

test.each(invalidStrings)(
  "Invalid string literal message is one line: %s",
  (_name, source, message) => {
    expect(messages(source)).toEqual([message]);
  }
);

test("A raw LF and a written escape give the same message", () => {
  // The message cannot tell the two apart, as ANTLR's own messages cannot.
  // The token text in the tree is exact.
  const message = `${INVALID}'a${BS}q${BS}nb'`;
  expect(messages(soql(`Name = 'a${BS}q\nb'`))).toEqual([message]);
  expect(messages(soql(`Name = 'a${BS}q${BS}nb'`))).toEqual([message]);
});

test("Lexer error message is one line", () => {
  // An unclosed string, so the text from its quote to the end of the source
  // matches no token.
  expect(lexerMessages("String s = 'a\n\tb;\r\n}")).toEqual([
    `token recognition error at: ''a${BS}n${BS}tb;${BS}r${BS}n}'`,
  ]);
});

test("ANTLR parser message is not escaped twice", () => {
  // ANTLR has already written the LF in the second string as an escape.
  const source = inClass("String s = 'a\nb' 'c\nd';");
  expect(messages(source)).toEqual([
    "line breaks are not allowed in string literals",
    `extraneous input ''c${BS}nd'' expecting ';'`,
  ]);
});

test("A form feed is left as it is", () => {
  // ANTLR escapes only CR, LF and tab, and the custom message does the same.
  const FF = "\f";
  expect(messages(inClass(`String s = 'a${BS}q${FF}b';`))).toEqual([
    `${INVALID}'a${BS}q${FF}b'`,
  ]);
  expect(lexerMessages(`Integer i${FF}= 1;`)).toEqual([
    `token recognition error at: '${FF}'`,
  ]);
});

test("Parser escapes the invalid string message for a plain listener", () => {
  const source = inClass(`String s = '''\nab${BS}qc''';`);
  const parser = ApexParserFactory.createParser(source);
  const listener = new PlainListener();
  parser.addErrorListener(listener);
  parser.compilationUnit();

  expect(listener.messages).toEqual([`${INVALID}'''${BS}nab${BS}qc'''`]);
});

test("Thrown syntax error has a one line message", () => {
  const source = inClass(`String s = '''\nab${BS}qc''';`);
  const parser = ApexParserFactory.createParser(source, true);

  let thrown: unknown;
  try {
    parser.compilationUnit();
  } catch (ex) {
    thrown = ex;
  }

  expect(thrown).toBeInstanceOf(ApexSyntaxError);
  expect((thrown as ApexSyntaxError).message).toBe(
    `${INVALID}'''${BS}nab${BS}qc'''`
  );
});
