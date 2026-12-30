# apex-parser

Parser for Salesforce Apex (including triggers and inline SOQL/SOSL). This is based on an [ANTLR4](https://www.antlr.org/) grammar, see [`antlr/BaseApexParser.g4`](./antlr/BaseApexParser.g4). Currently packaged for Java and JavaScript/TypeScript targets.

The packages include ANTLR4 generated types plus optional extras for convenience. The TypeScript package exports type aliases for ANTLR types, while both packages have abstractions like `ApexParserFactory` and `ApexErrorListener`. There are minimal examples below and in the test classes.

The grammar aims to match the platform compiler. Where it deliberately does not, the difference is recorded in [Differences From Salesforce Behaviour](doc/SalesforceDifferences.md).

## Installation

### Maven

```xml
<dependency>
    <groupId>io.github.apex-dev-tools</groupId>
    <artifactId>apex-parser</artifactId>
    <version><!-- version --></version>
</dependency>
```

### NPM

```sh
npm i @apexdevtools/apex-parser
```

The npm package ships multiple JavaScript outputs:

- ESM for modern Node and bundlers, selected by `import`.
- CommonJS for `require`.
- A browser ESM bundle, selected by browser-aware bundlers.
- TypeScript declarations for the root package and exported subpaths.

These are exposed through the package `exports` map, so most consumers should import from the package name rather than from `dist` paths:

```typescript
import { ApexParserFactory } from "@apexdevtools/apex-parser";
```

CommonJS consumers can use `require`:

```javascript
const { ApexParserFactory } = require("@apexdevtools/apex-parser");
```

The browser bundle includes the parser APIs, but excludes Node-only file checking helpers such as `check` and `checkProject`.

## Usage

**Before relying on the parse tree, read [Handling Parse Errors and String Literals](doc/ConsumerGuide.md).** It has worked examples in TypeScript and Java for the two rules below.

- A parse does not throw and always returns a tree. It has failed if an error listener received an error. `createParser` attaches no listener, so use `createLexerAndParser` with an `ApexErrorListener` and check what it received.
- A string in the tree is one of six tokens, `StringLiteral`, `MultilineStringLiteral`, `LineBreakStringLiteral`, `LikeEscapeStringLiteral`, `InvalidStringLiteral` or `InvalidMultilineStringLiteral`. `StringLiteral()` returning null does not mean there is no string, so check all six accessors. When no error was reported, whichever one is present is valid where it sits.

`ApexParser` entry points to access tree:

- `compilationUnit()`, a class file.
- `triggerUnit()`, a trigger file.
- `anonymousUnit()`, an apex script file.
- `query()`, a raw SOQL query.

### Explore Parse Tree (TypeScript)

```typescript
import {
  ApexParserBaseListener,
  ApexParserBaseVisitor,
  ApexParseTreeWalker,
  ApexParserFactory,
} from "@apexdevtools/apex-parser";

const parser = ApexParserFactory.createParser("public class Hello {}");

/*
 * Use a visitor. Return value and manual control.
 */
class Visitor extends ApexParserBaseVisitor<any> {}

const visitor = new Visitor();
visitor.visit(parser.compilationUnit());


/*
 * Or walk with listener. Enter/exit operations - for whole tree.
 */
class Listener extends ApexParserBaseListener {}

const listener = new Listener();
ApexParseTreeWalker.DEFAULT.walk(listener, parser.compilationUnit());
```

This example attaches no error listener, so it cannot tell whether the source was valid. See the next section.

### Capturing syntax errors

Lexer errors are only reported to listeners attached to the lexer, while parser errors are only reported to listeners attached to the parser. To capture both from a single listener, use `createLexerAndParser`, which wires the listener to both:

```typescript
import { ApexParserFactory, ApexErrorListener } from "@apexdevtools/apex-parser";

class MyListener extends ApexErrorListener {
  apexSyntaxError(line: number, column: number, msg: string): void {
    console.log(`${line}:${column} ${msg}`);
  }
}

const { parser } = ApexParserFactory.createLexerAndParser(source, new MyListener());
parser.compilationUnit();
```

The Java API is equivalent:

```java
ApexErrorListener listener = new MyListener();
LexerAndParser pair = ApexParserFactory.createLexerAndParser(
  CharStreams.fromString(source), listener);
pair.getParser().compilationUnit();
```

The parse has failed if the listener received at least one error. The parser still returns a tree in that case. [Detecting a failed parse](doc/ConsumerGuide.md#detecting-a-failed-parse) has a listener that collects the errors, and lists the checks that miss some of them.

### Invalid string literals

A single-quoted string with an invalid escape sequence, such as `'\q'` or `'\u00'`, is lexed as one `InvalidStringLiteral` token instead of failing in the lexer. The parser accepts it at every Apex, SOQL and SOSL string position, so the parse tree is kept past the bad literal, and reports one syntax error per invalid literal, at the literal's line and column, to the parser's error listeners.

The string can also hold a raw CR or LF, and a backslash directly before one counts as an invalid escape. It is still one `InvalidStringLiteral`. As an Apex string the parser then reports `line breaks are not allowed in string literals` in place of `invalid string literal <text>`, since that is what Salesforce reports. As a SOQL or SOSL string value, where a line break is allowed, the report is `invalid string literal <text>` as usual. A raw CR, LF or tab in `<text>` is written as `\r`, `\n` or `\t`, so a line break in the string does not split the message.

At these positions `StringLiteral()` returns null for an invalid literal; the token text is available from `InvalidStringLiteral()`. Consumers that read string values from the tree (for example `LiteralContext`, `WhenLiteralContext`, SOQL `ValueContext` and SOSL `WITH` clauses) need to handle both.

The syntax error is not reported for the `DISTANCE` unit or for the SOSL `WITH METADATA` and `WITH NETWORK` values. Salesforce takes the string as written at these positions and does no escape checking when it compiles the query, so the parser accepts the literal with no error. The token is still an `InvalidStringLiteral` in the tree, for a consumer that wants to flag it. No valid value at these positions contains a backslash, so such a query fails when it runs.

[Reading string literals](doc/ConsumerGuide.md#reading-string-literals) shows how to read this token alongside the other string tokens.

### SOQL LIKE escape string literals

A single-quoted string that uses the SOQL `LIKE` wildcard escapes `\_` or `\%`, and is otherwise valid, is lexed as one `LikeEscapeStringLiteral` token. Salesforce accepts these escapes only in the pattern of a `LIKE` comparison, and the lexer cannot tell where a string appears, so the token is named for what the string contains and the parser decides by position.

- As the value directly after `LIKE`, for example `WHERE Name LIKE 'a\_b%'`, it is accepted with no error.
- At the other Apex, SOQL and SOSL string positions it is reported in the same way as an invalid string literal, with one syntax error at the literal and the parse tree kept. Salesforce rejects it at these positions too.
- The `DISTANCE` unit and the SOSL `WITH METADATA` and `WITH NETWORK` values are the exception, as they are for an invalid string literal. Salesforce does no escape checking there when it compiles, so the token is accepted with no error.

`StringLiteral()` returns null for these strings; the token text is available from `LikeEscapeStringLiteral()`. A consumer that reads `LIKE` patterns from a SOQL `ValueContext` needs to check both. A string that also holds an invalid escape, such as `'a\q\_b'`, is an `InvalidStringLiteral`.

[Reading string literals](doc/ConsumerGuide.md#reading-string-literals) has a helper that checks every string accessor in one call.

### Space escapes in SOQL and SOSL

The `\s` and `\S` space escapes are valid in an Apex string, so a string that uses them is a `StringLiteral`. Salesforce rejects them where it checks the escapes of a SOQL or SOSL string value. The parser follows this at a comparison value in a `WHERE` or `HAVING` condition, including a `LIKE` pattern, at `FORMULA`, at the `SET OPTIONS` `dataspace` value, and at the SOSL `WITH DIVISION` and `WITH PRICEBOOKID` values. At those positions the token stays in the parse tree and the parser reports one syntax error at it, in the same way as an invalid string literal. The token type does not change, so `StringLiteral()` still returns it.

Inside a bind, such as `WHERE Name = :('a\sb')`, the string is an Apex expression and is accepted. The `DISTANCE` unit and the SOSL `WITH METADATA` and `WITH NETWORK` values are not checked, as described under invalid string literals.

Because the token type does not change here, the error is the only sign that the string was rejected. See [Carrying on after errors](doc/ConsumerGuide.md#carrying-on-after-errors).

### Line break string literals

A single-quoted string that holds a raw CR or LF, and is otherwise valid, is lexed as one `LineBreakStringLiteral` token. Salesforce accepts a raw line break in a SOQL or SOSL string value and rejects it in an Apex string. The lexer cannot tell where a string appears, so as with `LikeEscapeStringLiteral` the token is named for what the string contains and the parser decides by position.

- As a SOQL or SOSL string value, for example a `WHERE` comparison value, it is accepted with no error.
- As an Apex string, which includes a `switch` `when` value, an annotation value and a string inside a query bind, the token stays in the parse tree and the parser reports one syntax error at it, `line breaks are not allowed in string literals`.
- The search string of a `FIND '...'` literal is the one query string value where Salesforce rejects a raw line break, and the parser reports the same error at the token. Its escapes are covered under [SOSL FIND search string](#sosl-find-search-string).

This leaves `StringLiteral` as a string that Salesforce accepts in Apex. For a string with a raw line break `StringLiteral()` returns null and the token text is available from `LineBreakStringLiteral()`, so a consumer that reads string values from a SOQL `ValueContext` or a SOSL `WITH` clause needs to check both. A string that holds a line break and a `LIKE` escape is a `LikeEscapeStringLiteral`, and one that holds a line break and an invalid escape is an `InvalidStringLiteral`. As an Apex string either is reported with the same line break error. Only CR and LF count as a line break here. Salesforce treats the other Unicode line terminators as ordinary characters in a string.

This token is unrelated to the triple-quoted `MultilineStringLiteral` described next. [Reading string literals](doc/ConsumerGuide.md#reading-string-literals) has a table of all six string tokens and where each is valid.

### Multiline string source text

Triple-quoted multiline literals require LF or CRLF immediately after the opening
quotes. Within the body, a backslash followed by optional spaces/tabs and then LF,
CRLF, bare CR, FF, VT, U+0085, U+2028, or U+2029 is accepted as a multiline
continuation, including repeated continuations. This follows live API 68.0 probes and Salesforce's
[Multiline String Usage documentation](https://developer.salesforce.com/docs/platform/apex-dev/references/apex-dev/langcon-apex-primitives.html).

Token and parse-tree text retain the delimiters, backslashes, and physical line
endings exactly as written. The parser does not decode runtime string values or
suppress newlines. Source positions follow the existing ANTLR behavior: LF advances
the line number (including within CRLF), while bare CR only advances the column.
Continuations are specific to multiline literals. Both ordinary and multiline
literals accept the platform-supported `\s` and `\S` space escapes. Bare CR remains accepted in the body, but a bare-CR opening is rejected
to match Salesforce; this narrows the previously accepted opening syntax.

Salesforce does not accept a multiline literal as a SOQL or SOSL string value. At
those positions (a comparison value in a SOQL or SOSL condition, the `FORMULA` argument, the `DISTANCE` unit, the `SET OPTIONS` `dataspace` value, the `FIND` search string, and the SOSL `WITH DIVISION`,
`WITH NETWORK`, `WITH PRICEBOOKID` and `WITH METADATA` values) the token stays in
the parse tree and the parser reports one syntax error at it,
`multiline string literal is not allowed in SOQL or SOSL`. Inside a bind, such as
`WHERE Name = :('''...''')`, the literal is an Apex expression and is accepted.

A backslash in a multiline literal has to start one of the Apex escapes or a line continuation. Salesforce rejects any other, such as `\q`, `\_` or a truncated `\u00`, with the error it gives for an ordinary string. Such a literal is lexed as one `InvalidMultilineStringLiteral` token, so that the tree around it is kept, and the parser reports one syntax error at it. As an Apex string that is `invalid string literal <text>`. At the query positions above it is `multiline string literal is not allowed in SOQL or SOSL`, as for any multiline literal. For such a literal `MultilineStringLiteral()` returns null and the token text is available from `InvalidMultilineStringLiteral()`. The opening is the same for both tokens, so a literal with no LF or CRLF after its opening quotes is neither. It is read as separate single-quoted strings and is reported with generic syntax errors.

[Reading string literals](doc/ConsumerGuide.md#reading-string-literals) lists the contexts that carry the two multiline accessors.

### SOSL FIND search string

The search string of an inline `[FIND '...']` is one of the single-quoted string tokens, and it follows the `[` and `FIND` tokens. Salesforce reads the string much as it does a SOQL or SOSL string value. The Apex escapes `\b`, `\t`, `\n`, `\f`, `\r`, `\"`, `\'`, `\\` and `\uXXXX` are accepted. Any other escape is rejected when the query is compiled, which includes the space escape, the `LIKE` escapes and a backslash before a SOSL reserved character such as `\?` or `\-`. A raw CR or LF is rejected as well, which the other query string values allow.

The parser follows this. The string keeps the token type its contents give it, and the parser reports one syntax error at that token, `invalid string literal <text>` for a rejected escape or `line breaks are not allowed in string literals` for a raw CR or LF. The token type alone does not say whether the string was accepted, because a `StringLiteral` can hold the space escape. A `'''` literal, which is either of the two multiline tokens, is reported with `multiline string literal is not allowed in SOQL or SOSL`. The clauses after the string are parsed as normal.

White space and comments can sit between the bracket, `FIND` and the string, as in `[FIND /* c */ 'acme' ...]`. A class written this way compiles on Salesforce. Anonymous Apex rejects a comment in this position, and the parser follows what a class does.

The brace form described next is a single token, `FindLiteralAlt`, which holds the bracket, the keyword and the search term. It has the opposite rule for escapes. There a backslash before a SOSL reserved character is accepted and the Apex escapes are not, which is what the search API does.

### SOSL FIND quoting

SOSL FIND uses ' as a quoting character when embedded in Apex, in the API braces are used:

```sosl
Find {something} RETURNING Account
```

To parse the API format there is an alternative parser rule, `soslLiteralAlt`, that you can use instead of `soslLiteral`. See `SOSLParserTest` for some examples of how these differ.

White space around the keyword is optional in the brace form, so `[FIND{something} RETURNING Account]` parses with `soslLiteralAlt` as well.

### Value lists in a query condition

Salesforce accepts a parenthesised list of values directly after `IN`, `NOT IN`, `INCLUDES` and `EXCLUDES` only. A list after any other comparison operator, as in `WHERE Name = ('a')` or `WHERE Name LIKE ('a%')`, is rejected, and so is a list inside a list, as in `WHERE Name IN (('a'))`. Such a list stays in the parse tree and the parser reports one syntax error at its opening parenthesis, `a list of values is only allowed after IN, NOT IN, INCLUDES or EXCLUDES`. The rest of the query is parsed as normal.

A parenthesised subquery is handled the same way. Salesforce accepts one directly after `IN` and `NOT IN` only, so a subquery after any other operator, as in `WHERE Id = (SELECT AccountId FROM Contact)`, or inside a list, is reported with `a subquery is only allowed after IN or NOT IN`.

### Form feed characters

Salesforce rejects a form feed between tokens, so the lexer does not take one as white space. It is reported as a lexer error, `token recognition error`, and the source around it is still parsed. A form feed inside a string or a comment is part of that token.

## Development

### Prerequisites

- JDK 11+ (for ANTLR tool)
- Maven
- Node.js ^20.19.0, ^22.13.0, or >=24

### Building

The outer package contains scripts to build both distributions:

```shell
# Run once - prepare for dev (installs deps, runs antlr gen)
npm run init

# Run antlr gen, compile and test
npm run build
```

Or you can setup and later build each distribution separately:

```shell
npm run init:npm
npm run build:npm

npm run init:jvm
npm run build:jvm
```

### Testing

#### Unit Tests

More options for testing:

```shell
# From ./npm
npm run build
npm test
# File and test name regex filtering
npm test -- ApexParserTest -t Expression

# From ./jvm
mvn test
```

#### System Tests

The system tests use a collection of sample projects located in the [`apex-samples`](https://github.com/apex-dev-tools/apex-samples) repository. Follow the README instructions in `apex-samples` to checkout the submodules at the version tag used by the [build workflow](.github/workflows/Build.yml). Both packages must be built beforehand, as the js system test spawns the jar as well.

To run the tests:

```shell
# Set SAMPLES env var to samples repo location
export SAMPLES=<abs path to apex-samples>

# From root dir
npm run build
npm run systest
```

System test failures relating to the snapshots may highlight regressions. Though if an error is expected or the samples have changed, instead use `npm run systest:update` to update the snapshots, then commit the changes.

## Source & Licenses

All the source code included uses a 3-clause BSD license. The only third-party component included is the Apex Antlr4 grammar originally from [Tooling-force.com](https://github.com/neowit/tooling-force.com), although this version used is now markedly different from the original.
