# Handling Parse Errors and String Literals

This guide is for code that calls the parser and reads the tree. It covers how to tell that a parse has failed and how to read string literals, which can now be any one of six tokens. The examples are in TypeScript with the Java alongside, and both packages behave the same way.

The rules the parser applies to a string at each position are in [Syntax Rules the Parser Checks](SyntaxRules.md).

## The short version

1. A parse does not throw and always returns a tree. It has failed if an error listener received an error, so attach one to both the lexer and the parser with `createLexerAndParser`.
2. A string in the tree is one of six tokens. `StringLiteral()` returning null does not mean there is no string, so check all six accessors.
3. When the listener received nothing, whichever string token is present is one Salesforce compiles at that position. There is no validity decision left to make, only the token to find.

## Detecting a failed parse

`ApexParserFactory.createParser(source)` removes the ANTLR console listener and attaches nothing in its place. An entry point such as `compilationUnit()` then recovers from whatever it meets and returns a tree, with no sign that anything went wrong. That is fine for exploring a tree and not enough for anything that needs to know the source was valid.

Use `createLexerAndParser` with an `ApexErrorListener` instead. The source is valid if the listener has received nothing by the time the entry point returns.

```typescript
import {
  ApexErrorListener,
  ApexParserFactory,
} from "@apexdevtools/apex-parser";

class ErrorCollector extends ApexErrorListener {
  errors: { line: number; column: number; message: string }[] = [];

  apexSyntaxError(line: number, column: number, message: string): void {
    this.errors.push({ line, column, message });
  }
}

const errors = new ErrorCollector();
const { parser } = ApexParserFactory.createLexerAndParser(source, errors);
const tree = parser.compilationUnit();

if (errors.errors.length > 0) {
  // The parse failed. The tree is still there if you want to carry on.
}
```

```java
class ErrorCollector extends ApexErrorListener {
  final List<String> errors = new ArrayList<>();

  @Override
  public void apexSyntaxError(int line, int column, String msg) {
    errors.add(line + ":" + column + " " + msg);
  }
}

ErrorCollector errors = new ErrorCollector();
LexerAndParser pair = ApexParserFactory.createLexerAndParser(
  CharStreams.fromString(source), errors);
ApexParser.CompilationUnitContext tree = pair.getParser().compilationUnit();

boolean failed = !errors.errors.isEmpty();
```

`line` starts at 1 and `column` starts at 0.

A message never holds a raw CR, LF or tab. Where it quotes source text, one in that text is written as `\r`, `\n` or `\t`. Other control characters, such as a form feed, are left as they are, which is what ANTLR does in its own messages.

A message therefore cannot tell a raw line break from a written `\n` escape, so do not take source text from the message. For a parser error, read the exact text from the token in the tree. The text in a `token recognition error` is in no token, so read it from the source at the reported line and column.

### Checks that miss errors

Each of these looks reasonable and lets some invalid source through.

- A listener added to the parser alone. Lexer errors go only to listeners on the lexer, so `public class A { # }` reports nothing.
- `parser.syntaxErrorsCount` in TypeScript, or `getNumberOfSyntaxErrors()` in Java. These count parser errors and miss the same lexer errors.
- Looking for error nodes in the tree. Many errors leave none, and a string literal error never does, because the token is kept in its usual place.
- `createParser(source, true)` in TypeScript. It throws an `ApexSyntaxError` at the first parser error, which suits a quick valid or not check, but it also misses lexer errors and leaves no tree to read. Java has no equivalent.

### String literal errors

A problem with a string is reported by the parser, not the lexer, and the tree is built as normal around it. There is one error for each bad string, at the line and column where the string starts. The message is one of three.

| Message                                                   | Reported for                                                         |
| --------------------------------------------------------- | -------------------------------------------------------------------- |
| `invalid string literal <text>`                           | An escape that is not valid, or not valid at that position           |
| `line breaks are not allowed in string literals`          | A raw CR or LF in an Apex string, or in a `FIND '...'` search string |
| `multiline string literal is not allowed in SOQL or SOSL` | A `'''` literal used as a query string value                         |

`<text>` is the whole token with its quotes. It can run over more than one line, for a `'''` literal or a query value with a raw line break, and the line breaks are then written as escapes, as described under [Detecting a failed parse](#detecting-a-failed-parse). A `'''` literal with a bad escape gives `invalid string literal '''\nab\qc'''`.

This class has two bad strings, one in Apex and one in a query.

```apex
public class Example {
  String a = 'plain';
  String b = 'bad \q escape';
  List<Account> c = [SELECT Id FROM Account WHERE Name LIKE 'a\_b%' AND Type = 'x\_y'];
}
```

The listener receives two errors and the tree still holds all four strings.

```
3:13 invalid string literal 'bad \q escape'
4:79 invalid string literal 'x\_y'
```

## Reading string literals

### The six tokens

The lexer cannot tell where a string sits, so each token is named for what the string contains. The parser then decides by position whether it is allowed there.

| Token                           | Contains                                                                       | In Apex  | As a SOQL or SOSL value                                              |
| ------------------------------- | ------------------------------------------------------------------------------ | -------- | -------------------------------------------------------------------- |
| `StringLiteral`                 | A single-quoted string on one line with valid Apex escapes                     | Valid    | Valid, unless it uses `\s`                                           |
| `MultilineStringLiteral`        | A `'''` literal                                                                | Valid    | Reported                                                             |
| `LineBreakStringLiteral`        | A raw CR or LF                                                                 | Reported | Valid, unless it uses `\s`                                           |
| `LikeEscapeStringLiteral`       | The `LIKE` escapes `\_` or `\%`                                                | Reported | Valid directly after `LIKE`, unless it uses `\s`. Reported elsewhere |
| `InvalidStringLiteral`          | An escape that is valid nowhere, such as `\q` or `\u00`                        | Reported | Reported                                                             |
| `InvalidMultilineStringLiteral` | A `'''` literal with an escape that is not valid in Apex, such as `\q` or `\_` | Reported | Reported                                                             |

A single-quoted string that fits more than one row takes the lowest of the single-quoted rows. A line break together with a `LIKE` escape gives a `LikeEscapeStringLiteral`, and any invalid escape gives an `InvalidStringLiteral`. So an `InvalidStringLiteral` can hold a raw CR or LF as well. In Apex either of these two tokens is reported with the line break message when it holds one, as Salesforce reports it. "In Apex" includes a `switch` `when` value, an annotation value and a string inside a query bind such as `WHERE Name = :('a' + b)`. The `FIND` search string is a SOQL or SOSL value with a rule of its own, which is that a raw CR or LF is reported there too.

A `'''` literal is one of the two multiline tokens whatever else it holds. A backslash in it has to start an Apex escape or a line continuation, and when one does not the literal is an `InvalidMultilineStringLiteral`. In Apex that is reported with `invalid string literal <text>`. As a query value it is reported with the same message as a `MultilineStringLiteral`, since a `'''` literal is not allowed there at all.

The text of a `'''` literal has to start on a new line. One that starts on the same line as the opening `'''` forms neither multiline token. It is read as separate single-quoted strings, the first of them empty, and gives one or more generic syntax errors. A line break in the text is not reported on top of those, and neither is a bad escape when the text holds a line break. There are two exceptions, where `line breaks are not allowed in string literals` can still be reported as well. One is an operand of a `merge` statement. The other is a text that holds an apostrophe, such as `'''say 'hi'⏎ok'''` where `⏎` is a line break, because the apostrophe splits it into different strings.

"Reported" means the parser sends one error to the listener and keeps the token in the tree. That is what makes rule 3 work. If nothing was reported, every string token in the tree is in a "Valid" cell. The one exception is the three unchecked positions described under [Where strings appear](#where-strings-appear).

### Finding the token

`ctx.StringLiteral()` used to be enough. It now returns null for any string the lexer has given one of the other five tokens, and that includes valid ones such as the pattern in `LIKE 'a\_b%'` or a query value that runs over two lines. Code that reads null as "not a string" will quietly skip them, so check all six.

```typescript
import {
  ApexParserBaseListener,
  ApexParseTreeWalker,
  type ApexTerminalNode,
  type LiteralContext,
  type ValueContext,
  type WhenLiteralContext,
} from "@apexdevtools/apex-parser";

type StringContext = LiteralContext | WhenLiteralContext | ValueContext;

function stringToken(ctx: StringContext): ApexTerminalNode | null {
  return (
    ctx.StringLiteral() ??
    ctx.MultilineStringLiteral() ??
    ctx.InvalidMultilineStringLiteral() ??
    ctx.LineBreakStringLiteral() ??
    ctx.LikeEscapeStringLiteral() ??
    ctx.InvalidStringLiteral()
  );
}

class StringCollector extends ApexParserBaseListener {
  apexStrings: string[] = [];
  queryValues: string[] = [];

  enterLiteral(ctx: LiteralContext): void {
    const token = stringToken(ctx);
    if (token) this.apexStrings.push(token.getText());
  }

  enterWhenLiteral(ctx: WhenLiteralContext): void {
    const token = stringToken(ctx);
    if (token) this.apexStrings.push(token.getText());
  }

  enterValue(ctx: ValueContext): void {
    const token = stringToken(ctx);
    if (token) this.queryValues.push(token.getText());
  }
}

const strings = new StringCollector();
ApexParseTreeWalker.DEFAULT.walk(strings, tree);
```

The Java contexts share no interface for these accessors, so pass them to a helper.

```java
class StringCollector extends ApexParserBaseListener {
  final List<String> apexStrings = new ArrayList<>();
  final List<String> queryValues = new ArrayList<>();

  @Override
  public void enterLiteral(ApexParser.LiteralContext ctx) {
    add(apexStrings, ctx.StringLiteral(), ctx.MultilineStringLiteral(),
      ctx.LineBreakStringLiteral(), ctx.LikeEscapeStringLiteral(),
      ctx.InvalidStringLiteral(), ctx.InvalidMultilineStringLiteral());
  }

  @Override
  public void enterWhenLiteral(ApexParser.WhenLiteralContext ctx) {
    add(apexStrings, ctx.StringLiteral(), ctx.MultilineStringLiteral(),
      ctx.LineBreakStringLiteral(), ctx.LikeEscapeStringLiteral(),
      ctx.InvalidStringLiteral(), ctx.InvalidMultilineStringLiteral());
  }

  @Override
  public void enterValue(ApexParser.ValueContext ctx) {
    add(queryValues, ctx.StringLiteral(), ctx.MultilineStringLiteral(),
      ctx.LineBreakStringLiteral(), ctx.LikeEscapeStringLiteral(),
      ctx.InvalidStringLiteral(), ctx.InvalidMultilineStringLiteral());
  }

  private static void add(List<String> into, TerminalNode... candidates) {
    for (TerminalNode node : candidates) {
      if (node != null) into.add(node.getText());
    }
  }
}

StringCollector strings = new StringCollector();
ParseTreeWalker.DEFAULT.walk(strings, tree);
```

For the example class above, both collect `'plain'` and `'bad \q escape'` as Apex strings and `'a\_b%'` and `'x\_y'` as query values.

### Where strings appear

These are the contexts that carry the string accessors.

| Context                       | Position                                                                            | Accessors |
| ----------------------------- | ----------------------------------------------------------------------------------- | --------- |
| `LiteralContext`              | Apex expressions, annotation values, strings inside a query bind                    | All six   |
| `WhenLiteralContext`          | `switch` `when` values                                                              | All six   |
| `ValueContext`                | Comparison values in `WHERE` and `HAVING`, including `LIKE` patterns and `IN` lists | All six   |
| `WhereFieldExpressionContext` | The `FORMULA('...')` argument                                                       | All six   |
| `QueryOptionContext`          | The `SET OPTIONS` `dataspace` value                                                 | All six   |
| `SoqlFunctionContext`         | The `DISTANCE` unit                                                                 | All six   |
| `SoslLiteralContext`          | The `FIND` search string                                                            | All six   |
| `SoslWithClauseContext`       | `WITH DIVISION`, `WITH NETWORK =`, `WITH PRICEBOOKID` and `WITH METADATA` values    | All six   |
| `NetworkListContext`          | `WITH NETWORK IN (...)` values                                                      | All six   |

The `DISTANCE` unit and the `WITH METADATA` and `WITH NETWORK` values are not escape checked, because Salesforce does not check them when it compiles the query. An `InvalidStringLiteral` or a `LikeEscapeStringLiteral` can sit there with no error reported. Such a query compiles and then fails when it runs, so a tool that wants to flag it needs to look at the token type at these positions.

The search string of `[FIND '...' ...]` is one of the six tokens as well, and is read from `SoslLiteralContext`. It has two rules of its own. A raw line break is reported there, where the other query string values allow it, and so is any escape that is not an Apex one. That includes the space escape, so a `StringLiteral` can be the token at a reported search string. The error is at the string token. The rules are under [The FIND search string](SyntaxRules.md#the-find-search-string).

Earlier versions read this string from a `FindLiteral` token, whose text started at the `[`. That token no longer exists. Code that called `SoslLiteralContext.FindLiteral()` needs to read the string accessors, and it no longer has to strip the bracket and keyword from the text.

### Finding strings by token type

If the position does not matter, skip the contexts and filter terminal nodes by token type. This finds every string in the file with one method.

```typescript
import {
  ApexLexer,
  ApexParserBaseListener,
  type ApexTerminalNode,
} from "@apexdevtools/apex-parser";

const STRING_TOKENS = new Set([
  ApexLexer.StringLiteral,
  ApexLexer.MultilineStringLiteral,
  ApexLexer.LineBreakStringLiteral,
  ApexLexer.LikeEscapeStringLiteral,
  ApexLexer.InvalidStringLiteral,
  ApexLexer.InvalidMultilineStringLiteral,
]);

class AllStrings extends ApexParserBaseListener {
  found: { type: string; text: string; line: number; column: number }[] = [];

  visitTerminal(node: ApexTerminalNode): void {
    const token = node.symbol;
    if (STRING_TOKENS.has(token.type)) {
      this.found.push({
        type: ApexLexer.symbolicNames[token.type] ?? "",
        text: node.getText(),
        line: token.line,
        column: token.column,
      });
    }
  }
}
```

For the example class this finds the following.

```
StringLiteral 2:13 'plain'
InvalidStringLiteral 3:13 'bad \q escape'
LikeEscapeStringLiteral 4:60 'a\_b%'
LikeEscapeStringLiteral 4:79 'x\_y'
```

Java is the same shape, with `node.getSymbol().getType()` for the type and `ApexLexer.VOCABULARY.getSymbolicName(type)` for its name. In either language use the `ApexLexer` constants and never a number. The numeric IDs have shifted with each new token.

### Token text

`getText()` returns the string as written in the source, with its quotes and with escapes left as they are. The parser does not decode string values. Removing the quotes and decoding the escapes is left to the consumer, and the escapes allowed differ between an Apex string and a query value.

## Carrying on after errors

A linter or a language server often wants the tree even when the source is invalid. For string errors the tree is complete, so this works well.

The error's line and column are those of the first character of the reported token. In the example above the second error is at 4:79, which is where the second `LikeEscapeStringLiteral` starts, so an error can be matched to its token by position.

The token type alone does not say whether a string was reported. A `LikeEscapeStringLiteral` is valid after `LIKE` and reported elsewhere, and a `StringLiteral` that uses `\s` as a query value is reported while staying a `StringLiteral`. Use the errors to decide, not the type.
