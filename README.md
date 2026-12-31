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

### What the parser checks

The parser follows Salesforce on a number of rules that are not obvious, most of them about string literals, and reports source that Salesforce rejects. [Syntax Rules the Parser Checks](doc/SyntaxRules.md) is the reference for them. It covers:

- Invalid escapes, `LIKE` escapes, space escapes and raw line breaks in a string, and the positions where each is allowed
- Multiline `'''` literals
- The search string of an inline `FIND`
- Value lists and subqueries in a query condition
- Form feed characters

### SOSL FIND quoting

SOSL FIND uses ' as a quoting character when embedded in Apex, in the API braces are used:

```sosl
Find {something} RETURNING Account
```

To parse the API format there is an alternative parser rule, `soslLiteralAlt`, that you can use instead of `soslLiteral`. See `SOSLParserTest` for some examples of how these differ.

White space around the keyword is optional in the brace form, so `[FIND{something} RETURNING Account]` parses with `soslLiteralAlt` as well.

The escapes each form accepts are listed under [The FIND search string](doc/SyntaxRules.md#the-find-search-string).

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
